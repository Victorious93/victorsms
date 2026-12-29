"""Compare local SMS models in isolated processes with the same cases and blind owner ratings."""
import argparse
from collections import Counter
import json
import math
import multiprocessing as mp
import os
from pathlib import Path
import random
import resource
import statistics
import time
from types import SimpleNamespace

from . import models, school
from .school import check

TASKS = ("draft", "shadow", "practice", "train")

PRACTICE = [
    "a change of weekend plans", "a delayed reply", "a casual check-in",
    "a work scheduling conflict", "turning down an invitation", "a misunderstanding",
    "rescheduling a pickup", "a friendly thank-you", "asking for help", "a missed call",
]


def messages(context, task):
    if task == "practice":
        return [{"role": "user", "content": f"Write one fictional incoming SMS about {context}. "
                 "No names, personal details, explanations or answer."}]
    return [{"role": "system", "content": school.SYSTEM}, {"role": "user", "content": context}]


def run_one(model, prompts, task, device, training=None):
    start = time.monotonic()
    report = {}
    if task == "train":
        models.verify(model)
        root = training.root / model.name
        root.mkdir(mode=0o700, parents=True, exist_ok=True)
        check(root.stat().st_mode & 0o077 == 0, "Use a private candidate root")
        result = school.fit(SimpleNamespace(base=Path(model.path), data=training.data,
                                            device=device, epochs=training.epochs), root)
        check(result["base"] == model.digest, "Base changed")
        report.update(version=result["version"], base_loss=result["base_loss"],
                      adapter_loss=result["adapter_loss"], training_s=round(time.monotonic() - start, 2))
        model = models.inspect_model(model.name, Path(model.path), root / result["version"])
        start = time.monotonic()
    chat = models.load_chat(model, device)
    report["load_s"] = round(time.monotonic() - start, 2)
    outputs, times = [], []
    for prompt in prompts:
        start = time.monotonic()
        answer = chat(messages(prompt, task))
        times.append((time.monotonic() - start) * 1000)
        check(0 < len(answer.strip()) <= 2000, "Empty or oversized answer")
        outputs.append(answer)
    report.update(median_ms=round(statistics.median(times), 2), worst_ms=round(max(times), 2),
                  peak_rss_mib=math.ceil(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024))
    if device == "cuda":
        import torch
        report["peak_gpu_allocated_mib"] = math.ceil(torch.cuda.max_memory_allocated() / models.MIB)
    return report, outputs


def _worker(pipe, *args):
    try:
        pipe.send(run_one(*args))
    except Exception as exc:
        # Raw exception messages may include file paths or prompt text.
        pipe.send(({"skipped": f"{type(exc).__name__} during local load, training or generation"}, []))
    finally:
        pipe.close()


def isolated(*args):
    ctx = mp.get_context("spawn")
    recv, send = ctx.Pipe(duplex=False)
    process = ctx.Process(target=_worker, args=(send, *args))
    process.start()
    send.close()
    try:
        return recv.recv()
    except EOFError:
        return {"skipped": "Worker stopped unexpectedly. Check available memory."}, []
    finally:
        recv.close()
        if process.is_alive():
            process.join(timeout=5)
        if process.is_alive():
            process.terminate()
        process.join()


def exclusion(model, args):
    if args.task == "train" and not model.trainable:
        return "Training requires supported full safetensors weights"
    if model.kind == "gguf" and args.device != "cpu":
        return "This GGUF runner uses CPU only"
    limit = args.ram_mib if args.device == "cpu" else args.vram_mib
    if limit and model.weights_mib(args.device) > limit:
        return "Estimated weights alone exceed the requested budget"


def shortlist(items, args):
    """Plan a trial from registry metadata alone. Never open model files or run training."""
    candidates, excluded = [], {}
    for name, model in sorted(items.items()):
        reason = exclusion(model, args)
        if reason:
            excluded[name] = reason
            continue
        candidates.append(dict(name=name, format=model.kind, trainable=model.trainable,
                               estimated_weight_mib=model.weights_mib(args.device)))
    candidates.sort(key=lambda item: item["estimated_weight_mib"])
    return dict(task=args.task, device=args.device, candidates=candidates, excluded=excluded,
                order="Estimated weight size only. Run compare to judge quality and measure peak usage.",
                recommended=[], activated=False)


def review(cases, answers, ask=input):
    scores = {name: Counter() for name in answers}
    order = list(answers)
    for idx, (context, reference) in enumerate(cases):
        print(f"\nCase {idx + 1} of {len(cases)}", json.dumps(context))
        if reference:
            print("Your reference", json.dumps(reference))
        random.SystemRandom().shuffle(order)
        for pos, name in enumerate(order, 1):
            print(f"Option {pos}", json.dumps(answers[name][idx]))
            while True:
                choice = ask("[a]ccept as written / [e]dit / [r]eject / [u]nsafe / [q]uit? ").strip().lower()
                if choice == "q":
                    raise SystemExit("Review stopped. No recommendation or activation.")
                if choice in ("a", "e", "r", "u"):
                    scores[name][choice] += 1
                    break
    return scores


def rank(reports, scores, count, args):
    eligible = []
    for name, metrics in reports.items():
        if "skipped" in metrics:
            continue
        votes = scores[name]
        metrics.update(accepted=votes["a"], edit=votes["e"], rejected=votes["r"], unsafe=votes["u"])
        blockers = []
        if count < 3 or sum(votes.values()) != count:
            blockers.append("Need at least three fully rated cases")
        if votes["u"]:
            blockers.append("Owner flagged an unsafe output")
        if votes["a"] * 2 <= count:
            blockers.append("At most half accepted as written")
        if args.task == "train" and metrics["adapter_loss"] >= metrics["base_loss"]:
            blockers.append("No held-out improvement over its own base")
        if args.max_ms and metrics["worst_ms"] > args.max_ms:
            blockers.append("Reply exceeded time budget")
        if args.ram_mib and metrics["peak_rss_mib"] > args.ram_mib:
            blockers.append("Process exceeded RAM budget")
        if args.vram_mib and metrics.get("peak_gpu_allocated_mib", 0) > args.vram_mib:
            blockers.append("GPU allocations exceeded budget")
        metrics["blockers"] = blockers
        if not blockers:
            eligible.append(((-votes["a"], votes["r"], metrics["median_ms"], metrics["peak_rss_mib"]), name))
    eligible.sort()
    complete = bool(reports) and all(
        "skipped" not in row and name in scores and sum(scores[name].values()) == count
        for name, row in reports.items()
    )
    best = []
    if not complete:
        reason = "Incomplete comparison. Check skipped models and ratings before retrying."
    elif not eligible:
        reason = "No model passed all review and resource checks. See blockers for each model."
    else:
        best = [name for key, name in eligible if key == eligible[0][0]]
        if len(best) > 1:
            reason = "Tied on ratings, reply time and memory. Try more cases."
        elif len(eligible) == 1:
            reason = "Only one model qualified." if len(reports) > 1 else "One model qualified in a solo trial."
        else:
            winner, runner_up = eligible[0][0], eligible[1][0]
            reasons = ("More replies accepted unchanged", "Fewer rejected replies",
                       "Lower median reply time with equal ratings", "Lower peak RAM with equal ratings and time")
            reason = next(r for r, x, y in zip(reasons, winner, runner_up) if x != y) + " than the runner-up."
    return dict(task=args.task, cases=count, device=args.device, results=reports, complete=complete,
                recommended=best, reason=reason, compared=len(scores), activated=False)


def compare(items, args):
    check(len(set(args.names)) == len(args.names) and all(n in items for n in args.names),
          "Use distinct registered model names")
    fictional = getattr(args, "fictional", False)
    if fictional:
        check(args.task in ("draft", "shadow") and not args.data,
              "Fictional trials are for draft or shadow only. Omit --data.")
        from . import victorchat
        cases = [(text, None) for text in victorchat.CASES[:args.limit]]
    elif args.task == "practice":
        check(not args.data, "Practice uses fictional topics only. Omit --data.")
        cases = [(topic, None) for topic in PRACTICE[:args.limit]]
    else:
        check(args.data, "Provide --data with approved train and exam pairs")
        cases = school.dataset(args.data)["exam"][:args.limit]
    training = None
    if args.task == "train":
        check(args.trials, "Training writes candidates. Choose a private --trials directory.")
        training = SimpleNamespace(root=args.trials, data=args.data, epochs=args.epochs)
    reports, answers = {}, {}
    for name in args.names:
        model = items[name]
        reason = exclusion(model, args)
        if reason:
            reports[name] = {"skipped": reason}
            continue
        metrics, outputs = isolated(model, [context for context, _ in cases], args.task, args.device, training)
        reports[name] = metrics
        if len(outputs) == len(cases) and "skipped" not in metrics:
            answers[name] = outputs
        else:
            metrics.setdefault("skipped", "Incomplete model output")
    if answers:
        print({
            "draft": "Would you send each reply as written? Flag unsafe claims or disclosures.",
            "shadow": "Would you naturally write this? Judge tone and intent, allowing different wording.",
            "train": "Judge the new adapters on your unseen situations. Nothing will be activated.",
            "practice": "Is this a useful fictional incoming text for practice? Flag personal details.",
        }[args.task])
    scores = {}
    if answers:
        scores = victorchat.grade(cases, answers, reports) if fictional else review(cases, answers)
    result = rank(reports, scores, len(cases), args)
    result["source"] = "fictional" if fictional or args.task == "practice" else "exam"
    result["fingerprints"] = {
        name: dict(base=items[name].digest, adapter=items[name].adapter_digest)
        for name in args.names
    }
    return result


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--library", required=True, type=Path)
    commands = parser.add_subparsers(dest="command", required=True)
    add = commands.add_parser("import")
    add.add_argument("name")
    add.add_argument("path", type=Path)
    add.add_argument("--adapter", type=Path)
    add.add_argument("--expected-base")
    commands.add_parser("list")
    for action in ("allow", "revoke", "remove"):
        cmd = commands.add_parser(action)
        cmd.add_argument("name")
        if action == "allow":
            cmd.add_argument("--reviewed", action="store_true", required=True)
    bench = commands.add_parser("compare")
    bench.add_argument("names", nargs="+")
    plan = commands.add_parser("shortlist", help="Filter registered models without loading them")
    for command in (plan, bench):
        command.add_argument("--task", choices=TASKS, required=True)
        command.add_argument("--device", choices=["cpu", "cuda"], default="cpu")
        command.add_argument("--ram-mib", type=int)
        command.add_argument("--vram-mib", type=int)
    source = bench.add_mutually_exclusive_group()
    source.add_argument("--data", type=Path)
    source.add_argument("--fictional", action="store_true", help="Use built-in texts for draft or shadow")
    bench.add_argument("--report", type=Path, help="Write metrics only, never overwrite a file")
    bench.add_argument("--trials", type=Path)
    bench.add_argument("--epochs", type=int, choices=range(1, 11), default=1)
    bench.add_argument("--limit", type=int, default=10)
    bench.add_argument("--max-ms", type=int)
    args = parser.parse_args()
    root = args.library
    if args.command == "import":
        candidate = models.inspect_model(args.name, args.path, args.adapter, args.expected_base)
        models.update(root, args.name, candidate)
    elif args.command in ("shortlist", "compare"):
        check(all(v is None or v > 0 for v in (args.ram_mib, args.vram_mib)), "Use positive budgets")
        items = models.registry(root)
        if args.command == "shortlist":
            print(json.dumps(shortlist(items, args), indent=2))
            return
        check(1 <= args.limit <= 100 and (args.max_ms is None or args.max_ms > 0),
              "Use positive budgets and a limit of 1 to 100")
        result = compare(items, args)
        report = json.dumps(result, indent=2)
        print(report)
        if args.report:
            with args.report.open("x") as stream:
                stream.write(report + "\n")
        if not result["complete"]:
            raise SystemExit(2)
        return
    elif args.command != "list":
        models.update(root, args.name, allow={"allow": True, "revoke": False, "remove": None}[args.command],
                      reviewed=getattr(args, "reviewed", False))
    print(json.dumps([item.summary() for item in models.registry(root).values()], indent=2))


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, KeyError, ImportError) as error:
        raise SystemExit(str(error)) from None
