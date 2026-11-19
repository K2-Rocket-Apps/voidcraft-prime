#!/usr/bin/env python3
"""Correlate timestamped slow-tick witnesses with overlapping G1 pauses."""

import argparse
import bisect
import datetime
import json
import re


PREFIX = re.compile(r"^\[\d\d:\d\d:\d\d\] \[[^\]]+\] "
                    r"\(voidcraft/skirmish-network-probe\) (.*)$")
TICK = re.compile(r"SKIRMISH-SLOW-TICK tick=(\d+) start_ms=(\d+) end_ms=(\d+) duration_ms=([\d.]+)$")
GC = re.compile(r"^\[([^\]]+)\].*?GC\((\d+)\) Pause .*? ([\d.]+)ms$")
GC_TIMESTAMP = re.compile(r"^\[([^\]]+)\]")
WHOLE_RUN = re.compile(r"^\[\d\d:\d\d:\d\d\] \[[^\]]+\] \(voidcraft/combat-tick-probe\) "
                       r"COMBATTICK whole-run .* over1000ms=(\d+)$")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("server_log")
    parser.add_argument("gc_log")
    args = parser.parse_args()
    ticks, active, whole_runs = [], False, []
    with open(args.server_log, encoding="utf-8", errors="replace") as source:
        for line in source:
            line = line.rstrip("\r\n")
            whole = WHOLE_RUN.fullmatch(line)
            if whole:
                whole_runs.append(int(whole.group(1)))
            match = PREFIX.fullmatch(line)
            if not match:
                continue
            text = match.group(1)
            if text == "SKIRMISH-SLOW-TICK-PROBE-ACTIVE":
                active = True
            if text == "SKIRMISH-SLOW-TICK-PROBE-OVERFLOW":
                parser.error("slow tick probe overflow")
            entry = TICK.fullmatch(text)
            if entry:
                tick, start, end, duration = entry.groups()
                ticks.append({"tick": int(tick), "start_ms": int(start), "end_ms": int(end),
                              "duration_ms": float(duration)})
                if len(ticks) > 10_000:
                    parser.error("slow tick record limit exceeded")
    if not active:
        parser.error("slow tick probe marker missing")
    if len(whole_runs) != 1 or whole_runs[0] != len(ticks):
        parser.error("slow tick count does not match one complete combat-probe whole-run report")
    previous = None
    for tick in ticks:
        if tick["end_ms"] < tick["start_ms"] or tick["duration_ms"] <= 1000:
            parser.error("invalid slow tick interval")
        if abs((tick["end_ms"] - tick["start_ms"]) - tick["duration_ms"]) > 5:
            parser.error("wall clock and monotonic tick duration differ by more than 5 ms")
        if previous and (tick["tick"] <= previous["tick"] or tick["start_ms"] < previous["end_ms"]):
            parser.error("duplicate, out-of-order, or overlapping slow tick records")
        previous = tick
    pauses = []
    first, last, g1 = None, None, False
    with open(args.gc_log, encoding="utf-8", errors="replace") as source:
        for line in source:
            line = line.rstrip("\r\n")
            stamp = GC_TIMESTAMP.match(line)
            if stamp:
                try:
                    when = datetime.datetime.strptime(stamp.group(1), "%Y-%m-%dT%H:%M:%S.%f%z").timestamp() * 1000
                except ValueError:
                    parser.error("invalid G1 log timestamp")
                first = when if first is None else min(first, when)
                last = when if last is None else max(last, when)
                g1 |= "Using G1" in line
            match = GC.fullmatch(line)
            if match:
                stamp, number, duration = match.groups()
                end = datetime.datetime.strptime(stamp, "%Y-%m-%dT%H:%M:%S.%f%z").timestamp() * 1000
                pauses.append((end - float(duration), end, int(number)))
                if len(pauses) > 100_000:
                    parser.error("G1 pause record limit exceeded")
    if not g1 or first is None or last is None:
        parser.error("G1 startup marker or log timestamps missing")
    if any(tick["start_ms"] < first or tick["end_ms"] > last for tick in ticks):
        parser.error("G1 log does not cover every slow tick")
    pauses.sort()
    # G1 log timestamps have millisecond resolution, so adjacent pauses can appear to overlap
    # by up to one millisecond even when the collector serialized them.
    if any(pauses[i][0] < pauses[i - 1][1] - 1 or pauses[i][1] < pauses[i - 1][1]
           for i in range(1, len(pauses))):
        parser.error("overlapping G1 pause records")
    pause_ends = [end for _, end, _ in pauses]
    for tick in ticks:
        matches, uncertain = [], []
        # Six milliseconds is an operational tolerance (5 ms plus 1 ms timestamp rounding),
        # not a proven bound on OS scheduling or a compensating wall-clock adjustment.
        index = bisect.bisect_left(pause_ends, tick["start_ms"] - 6)
        while index < len(pauses) and pauses[index][0] <= tick["end_ms"] + 6:
            start, end, number = pauses[index]
            if start < tick["end_ms"] - 6 and end > tick["start_ms"] + 6:
                matches.append(number)
            else:
                uncertain.append(number)
            index += 1
        tick["overlapping_gc_ids"] = matches
        tick["boundary_uncertain_gc_ids"] = uncertain
    print(json.dumps({"slow_ticks": ticks, "gc_pause_count": len(pauses),
                      "assumed_boundary_tolerance_ms": 6}, sort_keys=True))


if __name__ == "__main__":
    main()
