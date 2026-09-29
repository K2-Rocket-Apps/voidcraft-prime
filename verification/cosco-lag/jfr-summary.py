#!/usr/bin/env python3
"""Summarise a client Java Flight Recording from verification/cosco-lag/capture.sh.

Usage: jfr-summary.py lag.jfr [--thread "Render thread"] [--from EPOCH_MS] [--to EPOCH_MS] [--top N]

Prints, for the samples of one thread inside an optional wall-clock window (the harness logs every
phase's epochMs):
  - the frames most often at the top of the stack (where the thread's own time went);
  - the Voidcraft, Valkyrien Skies and Minecraft frames most often anywhere on the stack
    (which calls the time was spent under);
  - every garbage collection pause of 20 ms or more, which stops every thread including the
    render thread.

It streams `jfr print` text output line by line, so a long recording never has to fit in memory.
"""
import argparse
import collections
import datetime
import os
import re
import subprocess
import sys

TIME = re.compile(r"startTime = (\d\d):(\d\d):(\d\d)\.(\d{3})(?: \((\d{4})-(\d\d)-(\d\d)\))?")
START = re.compile(r"Start: (\d{4})-(\d\d)-(\d\d)")
# jfr print omits the date from a timestamp on the recording's own start day; that day is read from
# jfr summary. A recording that runs past midnight UTC is not handled.
DAY = [None]
THREAD = re.compile(r'(?:sampledThread|eventThread) = "([^"]*)"')
DURATION = re.compile(r"(duration|longestPause|sumOfPauses) = ([\d.]+) (ms|s|us)")
GC_NAME = re.compile(r'name = "([^"]*)"')
GC_CAUSE = re.compile(r'cause = "([^"]*)"')
INTERESTING = ("dev.voidcraft.", "org.valkyrienskies.", "net.minecraft.", "com.mojang.")


def epoch_ms(match):
    hh, mm, ss, ms = (int(g) for g in match.groups()[:4])
    y, mo, d = (int(g) for g in match.groups()[4:]) if match.group(5) else DAY[0]
    moment = datetime.datetime(y, mo, d, hh, mm, ss, ms * 1000, tzinfo=datetime.timezone.utc)
    return int(moment.timestamp() * 1000)


def to_ms(value, unit):
    value = float(value)
    return value * 1000 if unit == "s" else value / 1000 if unit == "us" else value


def jfr_tool():
    return os.path.join(os.environ["JAVA_HOME"], "bin", "jfr") if os.environ.get("JAVA_HOME") else "jfr"


def jfr_lines(path, events, depth):
    process = subprocess.Popen([jfr_tool(), "print", "--stack-depth", str(depth), "--events", events, path],
                               stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, errors="replace")
    yield from process.stdout
    process.wait()


def frame_name(line):
    line = line.strip()
    line = re.sub(r"\s+line: \d+.*$", "", line)
    return line


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("recording")
    parser.add_argument("--thread", default="Render thread")
    parser.add_argument("--from", dest="start", type=int, default=0)
    parser.add_argument("--to", dest="end", type=int, default=1 << 62)
    parser.add_argument("--top", type=int, default=25)
    parser.add_argument("--depth", type=int, default=48)
    args = parser.parse_args()
    for line in subprocess.run([jfr_tool(), "summary", args.recording], capture_output=True, text=True).stdout.splitlines():
        found = START.search(line)
        if found:
            DAY[0] = tuple(int(g) for g in found.groups())
            break

    self_counts = collections.Counter()
    inclusive = collections.Counter()
    samples = 0
    event = None
    for raw in jfr_lines(args.recording, "jdk.ExecutionSample", args.depth):
        line = raw.rstrip("\n")
        if line.startswith("jdk.ExecutionSample {"):
            event = {"stack": []}
            continue
        if event is None:
            continue
        if line == "}":
            if (event.get("thread") == args.thread and args.start <= event.get("time", 0) <= args.end
                    and event["stack"]):
                samples += 1
                self_counts[event["stack"][0]] += 1
                for name in set(event["stack"]):
                    if name.startswith(INTERESTING):
                        inclusive[name] += 1
            event = None
            continue
        match = TIME.search(line)
        if match and "time" not in event:
            event["time"] = epoch_ms(match)
            continue
        match = THREAD.search(line)
        if match and "thread" not in event:
            event["thread"] = match.group(1)
            continue
        stripped = line.strip()
        if stripped and not stripped.startswith(("stackTrace", "state", "]", "...")) and "=" not in stripped:
            event["stack"].append(frame_name(stripped))

    print(f"thread '{args.thread}': {samples} samples in the window")
    if samples:
        print(f"\ntop {args.top} frames on top of the stack (self time):")
        for name, count in self_counts.most_common(args.top):
            print(f"  {100.0 * count / samples:5.1f}%  {name}")
        print(f"\ntop {args.top} Voidcraft / Valkyrien Skies / Minecraft frames anywhere on the stack:")
        for name, count in inclusive.most_common(args.top):
            print(f"  {100.0 * count / samples:5.1f}%  {name}")

    print("\ngarbage collection pauses of 20 ms or more in the window:")
    pauses = 0
    event = None
    for raw in jfr_lines(args.recording, "jdk.GarbageCollection", 1):
        line = raw.rstrip("\n")
        if line.startswith("jdk.GarbageCollection {"):
            event = {}
            continue
        if event is None:
            continue
        if line == "}":
            longest = event.get("longestPause", 0)
            if args.start <= event.get("time", 0) <= args.end and longest >= 20:
                pauses += 1
                print(f"  epochMs={event.get('time')} {event.get('name', '?')} ({event.get('cause', '?')}): "
                      f"longest pause {longest:.0f} ms, total {event.get('sumOfPauses', 0):.0f} ms")
            event = None
            continue
        match = TIME.search(line)
        if match and "time" not in event:
            event["time"] = epoch_ms(match)
        for key, value, unit in DURATION.findall(line):
            event[key] = to_ms(value, unit)
        match = GC_NAME.search(line)
        if match:
            event["name"] = match.group(1)
        match = GC_CAUSE.search(line)
        if match:
            event["cause"] = match.group(1)
    if pauses == 0:
        print("  none")
    return 0


if __name__ == "__main__":
    sys.exit(main())
