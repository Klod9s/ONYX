"""Measure a fixed game scene over ADB, then compare matched runs on the same device."""
import argparse
import json
import re
import statistics
import subprocess
import time
from pathlib import Path

APP = "com.onyx.perfmonitor"
SF = "surfaceflinger"
HELPERS = {"root": {"onyx_root_helper"}, "shizuku": {APP + ":onyx"},
           "wadb": {"onyx_wadb_helper", "onyx_wadb_offline"}, "android": set()}


def seconds(value):
    days, _, clock = value.rpartition("-")
    parts = list(map(int, clock.split(":")))
    if len(parts) not in (2, 3):
        raise ValueError(value)
    return int(days or 0) * 86400 + sum(n * 60**i for i, n in enumerate(reversed(parts)))


def parse(text, mode):
    processes = {}
    names = {APP, SF} | HELPERS[mode]
    for line in text.splitlines():
        row = line.split()
        if len(row) != 4 or not row[0].isdigit():
            continue
        pid, cpu, rss, name = row
        name = name.rsplit("/", 1)[-1]
        if name in names:
            processes[int(pid)] = (name, seconds(cpu), int(rss))
    battery = re.search(r"(?im)^\s*Charge counter:\s*(\d+)\s*$", text)
    status = re.search(r"(?im)^\s*status:\s*(\d+)\s*$", text)
    power = re.findall(r"(?im)^\s*\w+ powered:\s*(true|false)\s*$", text)
    discharging = status and status[1] == "3" and "true" not in [s.lower() for s in power]
    charge = int(battery[1]) if battery and discharging and int(battery[1]) > 0 else None
    return processes, charge


def summarize(samples, mode):
    elapsed = samples[-1][0] - samples[0][0]
    if elapsed <= 0:
        raise ValueError("No elapsed time")
    result = {"elapsed_s": round(elapsed, 2), "samples": len(samples), "mode": mode}
    charges = [s[2] for s in samples]
    valid = None not in charges and charges[0] > charges[-1]
    result["device_mAh_per_h"] = (charges[0]-charges[-1])*3.6/elapsed if valid else None
    groups = {"app": {APP}, "sf": {SF}, "helper": HELPERS[mode]}
    for label, names in groups.items():
        if not names:
            continue
        rows = [{pid: row for pid, row in processes.items() if row[0] in names}
                for _, processes, _ in samples]
        stable = bool(rows[0]) and all(r.keys() == rows[0].keys() for r in rows)
        cpu = [sum(row[1] for row in r.values()) for r in rows]
        stable = stable and all(a <= b for a, b in zip(cpu, cpu[1:]))
        rss = [sum(row[2] for row in r.values()) / 1024 for r in rows]
        result[label + "_cpu_pct_one_core"] = 100*(cpu[-1]-cpu[0])/elapsed if stable else None
        result[label + "_median_rss_MiB"] = statistics.median(rss) if stable else None
    return result


def measure(args):
    if args.out.exists():
        raise SystemExit("Choose a new output filename for each run")
    adb = ["adb"] + (["-s", args.serial] if args.serial else [])
    samples = []
    while True:
        raw = subprocess.check_output(adb + ["shell", "ps -A -o PID,TIME,RSS,NAME; dumpsys battery"],
                                      text=True, timeout=15)
        processes, charge = parse(raw, args.mode)
        if not any(row[0] == APP for row in processes.values()):
            raise SystemExit("ONYX process unavailable. Check the overlay and device ps support.")
        samples.append((time.monotonic(), processes, charge))
        left = args.minutes * 60 - (samples[-1][0] - samples[0][0])
        if left <= 0:
            break
        time.sleep(min(30, left))
    result = summarize(samples, args.mode)
    with args.out.open("x", encoding="utf-8") as stream:
        stream.write(json.dumps(result, indent=2) + "\n")
    print(json.dumps(result, indent=2))


def compare(before, after):
    if before["mode"] != after["mode"] or abs(before["elapsed_s"]-after["elapsed_s"]) > 5:
        raise SystemExit("Match access mode and run duration")
    for key in before:
        if key in ("mode", "elapsed_s", "samples"):
            continue
        a, b = before[key], after[key]
        change = "N/A" if a is None or b is None else f"{b-a:+.3f}"
        print(f"{key:28} {change}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    actions = parser.add_subparsers(dest="action", required=True)
    run = actions.add_parser("measure")
    run.add_argument("mode", choices=HELPERS)
    run.add_argument("out", type=Path)
    run.add_argument("--serial")
    run.add_argument("--minutes", type=int, default=20)
    diff = actions.add_parser("compare")
    diff.add_argument("before", type=Path)
    diff.add_argument("after", type=Path)
    args = parser.parse_args()
    if args.action == "compare":
        compare(*(json.loads(p.read_text(encoding="utf-8")) for p in (args.before, args.after)))
    elif args.minutes < 1:
        parser.error("Use at least one minute")
    else:
        measure(args)
