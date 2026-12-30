"""Local, owner-reviewed SMS LoRA experiments. No SMS or cloud client."""
import argparse
import gc
import hashlib
import json
import math
import os
from pathlib import Path
import random
import re
import tempfile
import uuid

os.environ.update(HF_HUB_OFFLINE="1", HF_HUB_DISABLE_TELEMETRY="1")
SYSTEM = "Draft one short reply in my texting style. Return only the reply text."


def check(condition, reason):
    if not condition:
        raise ValueError(reason)


def dataset(path):
    return parse_dataset(path.read_text())


def parse_dataset(text):
    groups, seen, splits = {}, {}, {"train": [], "exam": []}
    for number, line in enumerate(text.splitlines(), 1):
        error = f"Invalid or unapproved example on line {number}"
        try:
            row = json.loads(line)
        except ValueError:
            raise ValueError(error) from None
        check(isinstance(row, dict) and set(row) == {
            "approved", "conversation", "split", "context", "reply"
        } and row["approved"] is True, error)
        for key in ("conversation", "context", "reply", "split"):
            check(isinstance(row[key], str) and 0 < len(row[key].strip()) <= 2000, error)
        split = row["split"]
        group = row["conversation"].strip().casefold()
        check(split in splits and groups.setdefault(group, split) == split, error)
        pair = (row["context"].strip(), row["reply"].strip())
        for field, value in enumerate(pair):
            key = field, " ".join(value.casefold().split())
            check(seen.setdefault(key, split) == split, f"Repeated context or reply across splits at {number}")
        check(pair not in splits[split], f"Duplicate example at {number}")
        splits[split].append(pair)
    check(all(splits.values()), "Both train and exam are required")
    return splits


def fingerprint(directory, adapter=False):
    digest = hashlib.sha256()
    files = ["adapter_config.json", "adapter_model.safetensors"] if adapter else [
        p.name for p in directory.iterdir()
        if p.suffix in {".safetensors", ".json", ".model", ".jinja", ".txt"}
    ]
    check(any(x.endswith(".safetensors") for x in files), "Local safetensors required")
    for name in sorted(files):
        with (directory / name).open("rb") as stream:
            digest.update(name.encode() + b"\0" + hashlib.file_digest(stream, "sha256").digest())
    return digest.hexdigest()


TRAINABLE = {"qwen2", "llama", "qwen3", "qwen3_5", "qwen3_5_text"}


def chat_ids(tokenizer, messages, generate=True):
    return tokenizer.apply_chat_template(messages, tokenize=True, return_dict=False,
                                         enable_thinking=False, add_generation_prompt=generate)


def prompt(tokenizer, context):
    messages = [{"role": "system", "content": SYSTEM}, {"role": "user", "content": context}]
    return chat_ids(tokenizer, messages)


def encode(tokenizer, pair):
    context, reply = pair
    prefix = prompt(tokenizer, context)
    ids = chat_ids(tokenizer, [
        {"role": "system", "content": SYSTEM}, {"role": "user", "content": context},
        {"role": "assistant", "content": reply}
    ], generate=False)
    check(prefix and ids[:len(prefix)] == prefix and len(prefix) < len(ids) <= 512,
          "Unsupported chat template or example over 512 tokens")
    return ids, [-100] * len(prefix) + ids[len(prefix):]


def load(base, device):
    from transformers import AutoModelForCausalLM, AutoTokenizer
    config = json.loads((base / "config.json").read_text())
    kind = config.get("model_type")
    check(kind in TRAINABLE and not config.get("quantization_config"),
          "Expected supported unquantized chat weights")
    loader = AutoModelForCausalLM
    extra = {}
    if kind in ("qwen3_5", "qwen3_5_text"):
        from transformers import Qwen3_5ForCausalLM, Qwen3_5TextConfig
        loader = Qwen3_5ForCausalLM
        extra["config"] = Qwen3_5TextConfig.from_pretrained(base, local_files_only=True)
    tokenizer = AutoTokenizer.from_pretrained(base, local_files_only=True, trust_remote_code=False)
    model, info = loader.from_pretrained(
        base, local_files_only=True, trust_remote_code=False, use_safetensors=True,
        dtype="float32" if device == "cpu" else "float16", output_loading_info=True, **extra)
    check(not info["missing_keys"] and not info["mismatched_keys"],
          "Checkpoint has missing or mismatched weights")
    return tokenizer, model.to(device)


def loss(model, example):
    import torch
    ids, labels = example
    return model(input_ids=torch.tensor([ids], device=model.device),
                 labels=torch.tensor([labels], device=model.device), use_cache=False).loss


def exam_id(rows):
    # Preserve the exact approved contexts and replies, independent of file order.
    payload = json.dumps(sorted(rows), separators=(",", ":")).encode()
    return hashlib.sha256(payload).hexdigest()


def reply_losses(model, exam, guard):
    import torch
    model.eval()
    values = []
    with torch.no_grad():
        for row in exam:
            guard()
            value = loss(model, row).item()
            check(math.isfinite(value), "Non-finite evaluation loss")
            values.append(value)
    return values


def evaluate(model, exam, guard):
    result = sum(reply_losses(model, exam, guard)) / len(exam)
    check(math.isfinite(result), "Non-finite evaluation loss")
    return result


def fit(args, root, *, guard=lambda final=False: None, snapshot=None, job=None):
    import torch
    from peft import LoraConfig, get_peft_model, PeftModel
    torch.manual_seed(17)
    rng = random.Random(17)
    splits = dataset(args.data) if snapshot is None else snapshot
    guard()
    identity = fingerprint(args.base)
    guard()
    tokenizer, base = load(args.base, args.device)
    train, exam = [], []
    for name, rows in (("train", train), ("exam", exam)):
        for pair in splits[name]:
            guard()
            rows.append(encode(tokenizer, pair))
    baseline = evaluate(base, exam, guard)
    model = get_peft_model(base, LoraConfig(task_type="CAUSAL_LM", r=8, lora_alpha=16,
                                           target_modules=["q_proj", "v_proj"]))
    params = [p for p in model.parameters() if p.requires_grad]
    optimizer = torch.optim.AdamW(params, lr=2e-4)
    model.train()
    for _ in range(args.epochs):
        rng.shuffle(train)
        for row in train:
            guard()
            optimizer.zero_grad(set_to_none=True)
            loss(model, row).backward()
            torch.nn.utils.clip_grad_norm_(params, 1.0, error_if_nonfinite=True)
            optimizer.step()
    score = evaluate(model, exam, guard)
    version = uuid.uuid4().hex
    with tempfile.TemporaryDirectory(dir=root) as tmp:
        folder = Path(tmp) / "adapter"
        model.save_pretrained(folder, safe_serialization=True, save_embedding_layers=False)
        del model, base, params, optimizer
        gc.collect()
        guard()
        _, bare = load(args.base, args.device)
        restored = PeftModel.from_pretrained(bare, folder, local_files_only=True)
        verified = evaluate(restored, exam, guard)
        check(math.isclose(score, verified, rel_tol=1e-4), "Reload changed exam loss")
        report = dict(version=version, base=identity, adapter=fingerprint(folder, True),
                      train=len(train), exam=len(exam), epochs=args.epochs,
                      exam_id=exam_id(splits["exam"]), base_loss=baseline, adapter_loss=verified)
        if job is not None:
            report["idle_job"] = job
        (folder / "report.json").write_text(json.dumps(report, indent=2))
        guard(final=True)
        folder.rename(root / version)
    return report


def resolve(root, version, base):
    check(re.fullmatch("[0-9a-f]{32}", version), "Invalid candidate ID")
    folder = root / version
    report = json.loads((folder / "report.json").read_text())
    check(report["version"] == version and report["base"] == fingerprint(base)
          and report["adapter"] == fingerprint(folder, True), "Wrong base or changed adapter")
    return folder, report


def compare(root, args):
    """Score one challenger against the current selection, without writing either."""
    from peft import PeftModel

    pointer = root / "selection.json"

    def active():
        return json.loads(pointer.read_text())["active"] if pointer.exists() else None

    current = active()
    check(current != args.version, "Already active")
    pairs = dataset(args.data)["exam"]
    identity = exam_id(pairs)

    def verified(version):
        folder, report = resolve(root, version, args.base)
        check(report.get("exam_id") == identity, "Missing or different held-out exam. Use matching training runs.")
        return folder

    challenger = verified(args.version)
    incumbent = verified(current) if current else None

    def score(folder):
        tokenizer, model = load(args.base, args.device)
        if folder:
            model = PeftModel.from_pretrained(model, folder, local_files_only=True)
        rows = (encode(tokenizer, pair) for pair in pairs)
        return reply_losses(model, rows, lambda: None)

    before = score(incumbent)
    gc.collect()
    after = score(challenger)
    check(active() == current, "Active selection changed. Compare again.")
    wins = sum(a < b for a, b in zip(after, before))
    ties = sum(a == b for a, b in zip(after, before))
    return dict(active=current or "base", candidate=args.version, exam=len(pairs),
                active_loss=sum(before) / len(pairs), candidate_loss=sum(after) / len(pairs),
                candidate_wins=wins, ties=ties, active_wins=len(pairs) - wins - ties)


def select(root, args):
    import fcntl
    pointer = root / "selection.json"
    with (root / ".lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        state = json.loads(pointer.read_text()) if pointer.exists() else {"active": None, "history": []}
        history = state["history"]
        if args.command == "rollback":
            check(history, "No previous selection")
            version = history.pop()
            if version:
                resolve(root, version, args.base)
        else:
            version = args.version
            _, report = resolve(root, version, args.base)
            check(args.reviewed and report["adapter_loss"] < report["base_loss"],
                  "Manual review and lower held-out loss required")
            check(version != state["active"], "Already active")
            if state["active"]:
                resolve(root, state["active"], args.base)
            history.append(state["active"])
        state["active"] = version
        with tempfile.NamedTemporaryFile(mode="w", dir=root, delete=False) as temp:
            json.dump(state, temp)
        os.replace(temp.name, pointer)
        return state


def draft(root, args):
    import torch
    from peft import PeftModel
    version = args.version
    if version == "active":
        version = json.loads((root / "selection.json").read_text())["active"] or "base"
    folder = resolve(root, version, args.base)[0] if version != "base" else None
    tokenizer, model = load(args.base, args.device)
    if folder:
        model = PeftModel.from_pretrained(model, folder, local_files_only=True)
    context = input("Context: ").strip()
    check(context, "Empty context")
    ids = prompt(tokenizer, context)
    check(len(ids) <= 512, "Context too long")
    model.eval()
    with torch.no_grad():
        output = model.generate(input_ids=torch.tensor([ids], device=model.device),
                                attention_mask=torch.ones((1, len(ids)), device=model.device, dtype=torch.long),
                                do_sample=False, max_new_tokens=96, pad_token_id=tokenizer.eos_token_id)
    return dict(version=version, draft=tokenizer.decode(output[0, len(ids):], skip_special_tokens=True))


def practice(args):
    """Teacher supplies fictional prompts only. The owner writes the target."""
    import fcntl
    import torch
    tokenizer, teacher = load(args.base, args.device)
    ids = chat_ids(tokenizer, [{"role": "user", "content":
        "Write one short fictional incoming SMS about everyday plans. "
        "Vary the scenario. No names, contact information, explanations or reply."}])
    teacher.eval()
    with torch.no_grad():
        sample = teacher.generate(input_ids=torch.tensor([ids], device=teacher.device),
                                  attention_mask=torch.ones((1, len(ids)), device=teacher.device, dtype=torch.long),
                                  do_sample=True, max_new_tokens=64, pad_token_id=tokenizer.eos_token_id)
    context = tokenizer.decode(sample[0, len(ids):], skip_special_tokens=True).strip()
    check(0 < len(context) <= 2000, "Teacher returned no usable example")
    print("Fictional SMS:", json.dumps(context))
    reply = input("Your reply (blank skips): ").strip()
    if not reply or input("Save this pair for " + args.split + "? Type YES: ") != "YES":
        return {"saved": False}
    check(len(reply) <= 2000, "Reply too long")
    row = dict(approved=True, conversation=uuid.uuid4().hex, split=args.split,
               context=context, reply=reply)
    with args.data.open("a+") as stream:
        fcntl.flock(stream, fcntl.LOCK_EX)
        check(os.fstat(stream.fileno()).st_mode & 0o077 == 0, "Use a private dataset (mode 600)")
        stream.seek(0)
        prior = stream.read()
        for line in prior.splitlines():
            other = json.loads(line)
            for key in ("context", "reply"):
                check(" ".join(row[key].casefold().split()) != " ".join(other[key].casefold().split()),
                      "Repeated context or reply. Skipping.")
        if prior and not prior.endswith("\n"):
            stream.write("\n")
        stream.write(json.dumps(row) + "\n")
        stream.flush()
    return {"saved": True, "split": args.split}


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", type=Path, required=True)
    parser.add_argument("--base", type=Path, required=True)
    parser.add_argument("--device", choices=["cpu", "cuda"], default="cpu")
    commands = parser.add_subparsers(dest="command", required=True)
    tutor = commands.add_parser("practice")
    tutor.add_argument("data", type=Path)
    tutor.add_argument("--split", choices=["train", "exam"], required=True)
    train = commands.add_parser("train")
    train.add_argument("data", type=Path)
    train.add_argument("--epochs", type=int, choices=range(1, 11), default=1)
    commands.add_parser("draft").add_argument("--version", default="active")
    comparison = commands.add_parser("compare")
    comparison.add_argument("version")
    comparison.add_argument("data", type=Path)
    promote = commands.add_parser("promote")
    promote.add_argument("version")
    promote.add_argument("--reviewed", action="store_true")
    commands.add_parser("rollback")
    args = parser.parse_args()
    args.base = args.base.resolve(strict=True)
    root = args.root
    root.mkdir(parents=True, exist_ok=True, mode=0o700)
    check(root.stat().st_mode & 0o077 == 0, "Use a private directory (mode 700)")
    action = {"compare": lambda: compare(root, args),
              "practice": lambda: practice(args), "train": lambda: fit(args, root), "draft": lambda: draft(root, args)}
    print(json.dumps(action.get(args.command, lambda: select(root, args))(), indent=2))


if __name__ == "__main__":
    main()
