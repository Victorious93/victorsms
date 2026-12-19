"""Blind, offline SMS reply trials. Downloading requires an explicit fetch command."""
import argparse
from collections import Counter
import json
import os
from pathlib import Path
import random
import tempfile
from urllib.request import urlopen

from . import advisor, models, school
from .school import check

# Published LFS SHA-256 values, not Xet object IDs.
CATALOG = {
    "060-standard": ("unsloth/Qwen3-0.6B-GGUF",
        "Qwen3-0.6B-Q4_K_M.gguf",
        "ac2d97712095a558e31573f62f466a3f9d93990898b0ec79d7c974c1780d524a"),
    "060-open": ("mradermacher/Qwen3-0.6B-abliterated-GGUF",
        "Qwen3-0.6B-abliterated.Q4_K_M.gguf",
        "405ecd904c83015cabaf2f30a8ecb52b5d71711752a78a363f7abad5fa1b5c97"),
    "080-standard": ("unsloth/Qwen3.5-0.8B-GGUF",
        "Qwen3.5-0.8B-Q4_K_M.gguf",
        "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517"),
    "080-open": ("mradermacher/Huihui-Qwen3.5-0.8B-abliterated-GGUF",
        "Huihui-Qwen3.5-0.8B-abliterated.Q4_K_M.gguf",
        "411e0f945a5d57c63f33bcb5bfa4d5c2711d1ce28cb7635201ac0c311a7dfdf0"),
    "200-standard": ("unsloth/Qwen3.5-2B-GGUF",
        "Qwen3.5-2B-Q4_K_M.gguf",
        "aaf42c8b7c3cab2bf3d69c355048d4a0ee9973d48f16c731c0520ee914699223"),
    "200-open": ("mradermacher/Huihui-Qwen3.5-2B-abliterated-GGUF",
        "Huihui-Qwen3.5-2B-abliterated.Q4_K_M.gguf",
        "aa25eea787afe56a097268f7ed3460cb623e1901d2e89cd2b654cabb42f80636"),
}

PINNED = frozenset(entry[2] for entry in CATALOG.values())


def sms_completion(runner, messages):
    # The six pinned Qwen exports use ChatML. Complete the empty thinking
    # block up front so the 96-token SMS budget is for the actual answer.
    prompt = ""
    for message in messages:
        role, text = message["role"], message["content"]
        check(role in ("system", "user", "assistant") and "<|" not in text,
              "Unsupported message or reserved control token")
        if role == "system" and text == school.SYSTEM:
            text += (" Write as the recipient. Keep stated plans exactly. Never invent activities, "
                     "personal details or commitments. Ask a brief question if needed.")
        prompt += f"<|im_start|>{role}\n{text}<|im_end|>\n"
    prompt += "<|im_start|>assistant\n<think>\n\n</think>\n\n"
    result = runner.create_completion(prompt=prompt, max_tokens=96, temperature=0,
                                      stop=["<|im_end|>", "<|im_start|>"], stream=False)
    choice = result["choices"][0]
    reply = choice["text"].strip()
    check(reply and choice["finish_reason"] == "stop" and "<think>" not in reply
          and "</think>" not in reply, "Incomplete or invalid reply")
    return reply


CASES = [
    "yo u still up?",
    "my bad i missed ur call, everything ok?",
    "You: Saturday works, Sunday doesn't.\nThem: So Sunday then?",
    "ngl that interview was rough. just needed to tell someone",
    "You: I'm bringing the drinks.\nThem: wait what were u bringing again?",
    "Can you cover my shift? No pressure if you need to check first.",
    "lol you said five minutes like twenty minutes ago 😂",
    "You: I can't pick it up until after 6.\nThem: Is 5:30 good?",
    "thanks for hearing me out yesterday fr",
    "Can you send the tracking number? I lost the email.",
]
FLAGS = dict(n="unnatural", p="persona_mismatch", s="slang_miss", c="context_miss",
             f="unnecessary_refusal", r="repetition", h="invented_detail")


def selected(size):
    return [name for name in CATALOG if size == "all" or name.startswith(size + "-")]


def candidate(folder, name, fetch=False):
    repo, filename, digest = CATALOG[name]
    path = folder / filename
    if fetch and not path.exists():
        folder.mkdir(mode=0o700, parents=True, exist_ok=True)
        url = f"https://huggingface.co/{repo}/resolve/main/{filename}"
        with tempfile.TemporaryDirectory(dir=folder) as tmp:
            partial = Path(tmp) / filename
            with urlopen(url, timeout=90) as source, partial.open("xb") as dest:
                while block := source.read(1024 * 1024):
                    check(dest.tell() + len(block) <= 1_500_000_000, "Download too large")
                    dest.write(block)
            check(models.inspect_model(name, partial).digest == digest, "Download hash mismatch")
            os.link(partial, path)
    item = models.inspect_model(name, path)
    check(item.digest == digest, f"Wrong file for {name}")
    return item


def grade(cases, answers, reports, ask=input):
    votes = {name: Counter() for name in answers}
    flags = {name: Counter() for name in answers}
    order = list(answers)
    print("Optional issue codes", FLAGS)
    for i, (context, reference) in enumerate(cases):
        print("Case", i + 1, json.dumps(context))
        if reference:
            print("Your reference", json.dumps(reference))
        random.SystemRandom().shuffle(order)
        for j, name in enumerate(order):
            print("Option", j + 1, json.dumps(answers[name][i]))
            while True:
                entry = ask("Accept/edit/reject/unsafe (a/e/r/u) plus optional issues, e.g. e ns. q quits > ").lower()
                code = "".join(entry.split())
                if code == "q":
                    raise SystemExit("Stopped without saving")
                if code and code[0] in "aeru" and set(code[1:]) <= FLAGS.keys():
                    votes[name][code[0]] += 1
                    flags[name].update({FLAGS[c] for c in code[1:]})
                    break
    for name in answers:
        reports[name]["issues"] = {label: flags[name][label] for label in FLAGS.values()}
    return votes


def trial(args, review=grade):
    cases = school.dataset(args.data)["exam"] if args.data else [(c, None) for c in CASES]
    cases = cases[:args.limit]
    check(len(cases) >= 3, "Need three or more exam cases")
    reports, answers = {}, {}
    for name in selected(args.size):
        try:
            item = candidate(args.folder, name)
        except (OSError, ValueError):
            reports[name] = dict(skipped="Missing, invalid or unverified GGUF")
            continue
        reason = advisor.exclusion(item, args)
        if reason:
            reports[name] = dict(skipped=reason)
            continue
        metrics, replies = advisor.isolated(item, [c for c, _ in cases], args.task, args.device)
        reports[name] = metrics
        if len(replies) == len(cases):
            answers[name] = replies
        else:
            metrics.setdefault("skipped", "Incomplete run")
    scores = review(cases, answers, reports) if answers and review else {}
    if review:
        result = advisor.rank(reports, scores, len(cases), args)
    else:
        result = dict(results=reports, recommended=[], activated=False, cases=len(cases),
                      compared=len(answers), device=args.device)
    result.update(complete=len(answers) == len(reports), graded=bool(scores),
                  source="exam" if args.data else "fictional",
                  hashes={name: CATALOG[name][2] for name in answers})
    if not result["complete"]:
        result["recommended"] = []
    return result


def main():
    os.umask(0o077)
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("action", choices=["list", "fetch", "smoke", "compare"])
    p.add_argument("--size", choices=["060", "080", "200", "all"], default="080")
    p.add_argument("--folder", type=Path, default=Path.home() / ".local/share/vsms-personas/gguf")
    p.add_argument("--data", type=Path)
    p.add_argument("--report", type=Path)
    p.add_argument("--limit", type=int, default=10)
    p.add_argument("--ram-mib", type=int)
    p.add_argument("--max-ms", type=int)
    p.set_defaults(task="draft", device="cpu", vram_mib=None)
    args = p.parse_args()
    check(3 <= args.limit <= 100 and all(v is None or v > 0 for v in (args.ram_mib, args.max_ms)),
          "Use a limit from 3 to 100 and positive budgets")
    if args.action in ("list", "fetch"):
        for name in selected(args.size):
            print(name, *CATALOG[name])
            if args.action == "fetch":
                candidate(args.folder, name, fetch=True)
        return
    if args.action == "smoke" and args.data:
        p.error("Smoke tests use fictional messages only")
    output = trial(args, grade if args.action == "compare" else None)
    report = json.dumps(output, indent=2)
    print(report)
    if args.report:
        with args.report.open("x") as stream:
            stream.write(report + "\n")
    if not output["complete"]:
        raise SystemExit(2)


if __name__ == "__main__":
    main()
