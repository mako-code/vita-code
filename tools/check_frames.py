"""Compare two AndroidX Macrobenchmark JSON reports from the same device and workload."""
import argparse
from itertools import groupby
import json
import math
from pathlib import Path

WORKLOADS = ("scrollThreads", "scrollConversation", "openAndCloseThread", "switchTabs")


def samples(report, name):
    matches = [b for b in report["benchmarks"] if b["name"] == name]
    if len(matches) != 1:
        raise ValueError(f"{name} must appear exactly once")
    benchmark = matches[0]
    metrics = benchmark["sampledMetrics"]
    cpu = metrics["frameDurationCpuMs"]["runs"]
    overruns = metrics["frameOverrunMs"]["runs"]
    if len(cpu) < 2 or len(cpu) != len(overruns):
        raise ValueError(f"{name} needs at least two paired runs")
    for durations, deadlines in zip(cpu, overruns):
        if len(durations) < 100 or len(durations) != len(deadlines):
            raise ValueError(f"{name} needs 100 or more paired frames per run")
        if not all(math.isfinite(x) and x >= 0 for x in durations) or not all(map(math.isfinite, deadlines)):
            raise ValueError(f"{name} has invalid timings")
    times = sorted(x for run in cpu for x in run)
    late = sum(x > 0 for run in overruns for x in run)
    longest = max((sum(1 for _ in group) for run in overruns
                   for missed, group in groupby(run, lambda x: x > 0) if missed), default=0)
    return len(cpu), longest, times[math.ceil(0.95 * len(times)) - 1], 100 * late / len(times)


def compare(before, after, workloads):
    a, b = before["context"], after["context"]
    if a["build"]["fingerprint"] != b["build"]["fingerprint"] or a["compilationMode"] != b["compilationMode"]:
        raise ValueError("Use the same device build and compilation mode")
    failed = False
    for name in workloads:
        n, prior_streak, cpu, late = samples(before, name)
        count, streak, now, missed = samples(after, name)
        if count != n:
            raise ValueError(f"{name} iteration counts differ")
        worse = now > cpu * 1.10 + 0.5 or missed > late + 2 or streak > prior_streak + 3
        print(f"{name}  CPU p95 {cpu:.2f} → {now:.2f} ms  missed {late:.2f}% → {missed:.2f}%  "
              f"longest miss streak {prior_streak} → {streak}  "
              + ("REGRESSION" if worse else "OK"))
        failed |= worse
    return failed


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("baseline", type=Path)
    parser.add_argument("candidate", type=Path)
    parser.add_argument("--only", choices=WORKLOADS, action="append", help="Limit a diagnostic run to one workload")
    args = parser.parse_args()
    try:
        raise SystemExit(int(compare(json.loads(args.baseline.read_text()), json.loads(args.candidate.read_text()),
                                     args.only or WORKLOADS)))
    except (OSError, KeyError, TypeError, ValueError) as error:
        parser.error(str(error))
