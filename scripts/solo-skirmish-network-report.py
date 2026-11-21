#!/usr/bin/env python3
"""Summarize the temporary Solo Skirmish probe's per-observer payload events."""

import argparse
import json
import math
import re
from pathlib import Path


EVENT = re.compile(r"SKIRMISH-NET tick=(\d+) observer=(\S+) channel=(\S+) bytes=(\d+)")
PROBE_LINE = re.compile(r"^\[(\d\d):(\d\d):(\d\d)\] \[[^\]]+\] "
                        r"\(voidcraft/skirmish-network-probe\) (.*)$")
MARKER = re.compile(r"SKIRMISH-NET-MARKER window=\S+ tick=(\d+)$")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    parser.add_argument("--observer", required=True)
    parser.add_argument("--start-tick", type=int, required=True)
    parser.add_argument("--end-tick", type=int, required=True, help="exclusive")
    parser.add_argument("--seconds", type=float, required=True, help="elapsed wall seconds")
    parser.add_argument("--start-clock", help="first wall-clock second, HH:MM:SS, for per-second p95")
    parser.add_argument("--include-join", action="store_true", help="the window starts with the observer joining")
    args = parser.parse_args()
    if args.end_tick <= args.start_tick or not math.isfinite(args.seconds) or not 0 < args.seconds <= 86400:
        parser.error("tick interval and wall duration must be positive")
    if args.end_tick - args.start_tick > 1_000_000:
        parser.error("tick span exceeds 1000000")
    ticks = [0] * (args.end_tick - args.start_tick)
    seconds = None
    if args.start_clock:
        try:
            hour, minute, second = map(int, args.start_clock.split(":"))
            if not (0 <= hour < 24 and 0 <= minute < 60 and 0 <= second < 60):
                raise ValueError
        except ValueError:
            parser.error("start clock must be HH:MM:SS")
        start = hour * 3600 + minute * 60 + second
        seconds = [0] * math.ceil(args.seconds)
    packets = 0
    active = False
    overflow = False
    observer_seen = False
    joins = []
    disconnects = []
    markers = []
    first_event = None
    join = re.compile(r"^\[\d\d:\d\d:\d\d\] \[[^\]]+\] \(Minecraft\) "
                      + re.escape(args.observer) + r" joined the game$")
    disconnect = re.compile(r"^\[\d\d:\d\d:\d\d\] \[[^\]]+\] \(Minecraft\) "
                            + re.escape(args.observer) + r" lost connection:")
    with args.log.open(encoding="utf-8", errors="replace") as stream:
        for index, line in enumerate(stream):
            line = line.rstrip("\r\n")
            if join.search(line):
                joins.append(index)
            if disconnect.search(line):
                disconnects.append(index)
            probe = PROBE_LINE.fullmatch(line)
            if not probe:
                continue
            body = probe.group(4)
            if body == "SKIRMISH-NET-PROBE-ACTIVE":
                active = True
            if body == "SKIRMISH-NET-PROBE-OVERFLOW":
                overflow = True
            hour, minute, second = map(int, probe.groups()[:3])
            wall = hour * 3600 + minute * 60 + second
            marker = MARKER.fullmatch(body)
            if marker:
                markers.append((int(marker.group(1)), index, wall))
            match = EVENT.fullmatch(body)
            if not match:
                continue
            tick, observer, channel, size = match.groups()
            tick = int(tick)
            observer_seen |= observer == args.observer
            if observer == args.observer and tick == args.start_tick and first_event is None:
                first_event = (index, wall)
            if (observer == args.observer and channel.startswith("voidcraft:")
                    and args.start_tick <= tick < args.end_tick):
                ticks[tick - args.start_tick] += int(size)
                packets += 1
                if seconds is not None:
                    offset = (wall - start) % 86400
                    if offset >= len(seconds):
                        parser.error("network event falls outside the stated wall interval")
                    seconds[offset] += int(size)
    if not active:
        parser.error("network probe marker missing")
    if overflow:
        parser.error("network probe overflow; payload evidence is incomplete")
    if not joins or not observer_seen:
        parser.error("observer join or observer probe events missing")
    before = [(index, wall) for tick, index, wall in markers if tick == args.start_tick]
    after = [(index, wall) for tick, index, wall in markers if tick == args.end_tick]
    if not after:
        parser.error("window markers do not cover the tick interval")
    end_index, end_wall = min(after)
    if args.include_join:
        if first_event is None:
            parser.error("join-window first event is missing")
        start_index, start_wall = first_event
        if not any(start_index <= index < end_index for index in joins):
            parser.error("observer join is not inside the join window")
    else:
        if not before:
            parser.error("window start marker missing")
        start_index, start_wall = max((item for item in before if item[0] < end_index), default=(-1, -1))
        if start_index < 0:
            parser.error("window markers are out of order")
        prior = [index for index in joins if index < start_index]
        if not prior or any(max(prior) < index < start_index for index in disconnects):
            parser.error("observer was not connected at the start marker")
    if any(start_index < index < end_index for index in disconnects):
        parser.error("observer disconnected inside the window")
    duration = (end_wall - start_wall) % 86400
    if duration == 0 or abs(args.seconds - duration) > 1:
        parser.error("duration does not match the window's log timestamps")
    if seconds is not None and start != start_wall:
        parser.error("start clock does not match the window's log timestamp")
    total = sum(ticks)
    ordered = sorted(ticks)
    report = {
        "observer": args.observer,
        "ticks": len(ticks),
        "packets": packets,
        "total_payload_bytes": total,
        "mean_kib_per_second": total / 1024 / args.seconds,
        "p95_tick_bytes": ordered[math.ceil(len(ordered) * .95) - 1],
        "max_tick_bytes": max(ticks),
    }
    if seconds is not None:
        ordered_seconds = sorted(seconds)
        report["p95_kib_per_second"] = ordered_seconds[math.ceil(len(seconds) * .95) - 1] / 1024
    print(json.dumps(report, sort_keys=True))


if __name__ == "__main__":
    main()
