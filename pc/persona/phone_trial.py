"""Sample a local Android chat app during a manual trial over authorized wireless ADB."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import time

from .victorchat import CATALOG, CASES, check


def snapshot(battery, memory):
    def field(key):
        match = re.search(r"^\s*" + re.escape(key) + r":\s*(-?\d+)\s*$", battery, re.M)
        return int(match[1]) if match else None
    check(re.search(r"^\s*USB powered: false\s*$", battery, re.M)
          and not re.search(r"powered:\s*true", battery, re.I)
          and field("status") == 3, "Use a discharging phone on wireless ADB")
    pss = re.search(r"TOTAL PSS:\s*(\d+)", memory)
    check(pss, "No TOTAL PSS found. Check the package and running process")
    return dict(pss_kib=int(pss[1]), charge_uah=field("Charge counter"),
                temperature_tenths_c=field("temperature"), level=field("level"))


def summarize(samples):
    start, end = samples[0], samples[-1]
    before, after = start["charge_uah"], end["charge_uah"]
    drop = before - after if before and after and 0 < after < before < 2147483647 else None
    return dict(start=start, end=end, samples=len(samples), device_charge_drop_uah=drop,
                peak_sampled_pss_kib=max(row["pss_kib"] for row in samples))


def main():
    os.umask(0o077)
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("package")
    p.add_argument("model", choices=CATALOG)
    p.add_argument("report", type=Path)
    p.add_argument("--seconds", type=int, default=300)
    args = p.parse_args()
    check(re.fullmatch(r"[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+", args.package),
          "Invalid Android package")
    check(30 <= args.seconds <= 3600, "Choose 30 to 3600 seconds")

    def dump(*parts):
        return subprocess.check_output(["adb", "shell", "dumpsys", *parts], text=True, timeout=15)

    for i, case in enumerate(CASES, 1):
        print(i, json.dumps(case))
    input("Load the named model in your local chat app. Press Enter to start manual prompts. ")
    start = time.monotonic()
    samples = []
    while True:
        samples.append(snapshot(dump("battery"), dump("meminfo", args.package)))
        remaining = args.seconds - (time.monotonic() - start)
        if remaining <= 0:
            break
        time.sleep(min(10, remaining))
    data = summarize(samples)
    data.update(user_selected_model=args.model, elapsed_s=round(time.monotonic() - start, 2))
    with args.report.open("x") as stream:
        json.dump(data, stream, indent=2)
    print(data)


if __name__ == "__main__":
    main()
