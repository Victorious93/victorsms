"""Run a single opt-in idle training check on Linux. Never select a model."""
import argparse
import fcntl
import hashlib
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import time

from . import school


class Deferred(Exception):
    """A future timer tick can safely retry."""


def idle_seconds():
    try:
        result = subprocess.run(
            ["loginctl", "show-user", str(os.getuid()), "-p", "Sessions",
             "-p", "IdleHint", "-p", "IdleSinceHintMonotonic"],
            check=True, text=True, capture_output=True, timeout=5)
        props = dict(line.split("=", 1) for line in result.stdout.splitlines())
        since = int(props["IdleSinceHintMonotonic"]) / 1_000_000
        if not props["Sessions"].strip() or since <= 0:
            return None
        if props["IdleHint"] == "no":
            return 0
        if props["IdleHint"] == "yes" and since <= time.monotonic():
            return int(time.monotonic() - since)
    except (OSError, subprocess.SubprocessError, ValueError, KeyError, OverflowError):
        pass
    return None


def reports(root):
    for path in sorted(root.glob("*/report.json"), key=lambda p: p.stat().st_mtime, reverse=True):
        if re.fullmatch(r"[0-9a-f]{32}", path.parent.name):
            yield json.loads(path.read_text())


def status(root):
    pointer = root / "selection.json"
    active = json.loads(pointer.read_text())["active"] if pointer.exists() else None
    versions = [{key: row[key] for key in ("version", "train", "exam", "base_loss", "adapter_loss")}
                for row in reports(root)]
    return {"active": active, "versions_newest_first": versions}


def require_idle(root, seconds):
    duration = idle_seconds()
    if duration is None:
        raise Deferred("idle_unknown")
    if duration < seconds:
        raise Deferred("user_active")
    marker = root / ".draft-activity"
    if marker.exists():
        with marker.open("rb") as stream:
            try:
                fcntl.flock(stream, fcntl.LOCK_EX | fcntl.LOCK_NB)
            except BlockingIOError:
                raise Deferred("draft_running") from None
            if time.time() - os.fstat(stream.fileno()).st_mtime < seconds:
                raise Deferred("recent_draft")


def signature(path):
    info = path.stat()
    return info.st_dev, info.st_ino, info.st_mtime_ns, info.st_size, info.st_ctime_ns


def attempt(args):
    root = args.root
    with (root / ".idle.lock").open("a") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise Deferred("worker_busy") from None
        require_idle(root, args.seconds)
        source = signature(args.data)
        with args.data.open("rb") as file:
            info = os.fstat(file.fileno())
            school.check(stat.S_ISREG(info.st_mode) and info.st_uid == os.getuid()
                         and not info.st_mode & 0o077, "Expected private owner dataset")
            fcntl.flock(file, fcntl.LOCK_SH | fcntl.LOCK_NB)
            raw = file.read(16 * 1024 * 1024 + 1)
        school.check(len(raw) <= 16 * 1024 * 1024, "Dataset too large")
        snapshot = school.parse_dataset(raw.decode("utf-8"))
        if len(snapshot["train"]) < args.min_train or len(snapshot["exam"]) < args.min_exam:
            raise Deferred("insufficient_examples")
        # Deduplicate within a root dedicated to one immutable base checkpoint.
        key = json.dumps([str(args.base.resolve(strict=True)), args.epochs,
                          hashlib.sha256(raw).hexdigest()])
        job = hashlib.sha256(key.encode()).hexdigest()
        if any(r.get("idle_job") == job for r in reports(root)):
            raise Deferred("already_trained")
        next_check = 0.0

        def guard(final=False):
            nonlocal next_check
            if not args.data.exists() or signature(args.data) != source:
                raise Deferred("dataset_changed")
            if final or time.monotonic() >= next_check:
                require_idle(root, args.seconds)
                next_check = time.monotonic() + 5

        result = school.fit(args, root, guard=guard, snapshot=snapshot, job=job)
        return {"status": "review_required", **result}


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", type=Path, required=True)
    sub = parser.add_subparsers(dest="action", required=True)
    sub.add_parser("status")
    run = sub.add_parser("run")
    run.add_argument("--data", required=True, type=Path)
    run.add_argument("--base", required=True, type=Path)
    run.add_argument("--device", choices=["cpu", "cuda"], default="cpu")
    run.add_argument("--epochs", type=int, choices=range(1, 11), default=1)
    run.add_argument("--seconds", type=int, default=900)
    run.add_argument("--min-train", type=int, default=30)
    run.add_argument("--min-exam", type=int, default=10)
    args = parser.parse_args()
    try:
        args.root.mkdir(mode=0o700, exist_ok=True, parents=True)
        school.check(not args.root.stat().st_mode & 0o077, "Private registry required")
        if args.action == "status":
            result = status(args.root)
        else:
            school.check(min(args.seconds, args.min_train, args.min_exam) > 0, "Positive limits required")
            result = attempt(args)
    except Deferred as reason:
        result = {"status": str(reason)}
    except Exception as error:
        print(json.dumps({"status": "failed", "category": type(error).__name__}))
        raise SystemExit(1) from None
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
