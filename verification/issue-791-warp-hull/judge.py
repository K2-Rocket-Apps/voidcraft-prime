#!/usr/bin/env python3
"""Judge the two-observer Endeavour warp trace emitted by the live witness."""

import argparse
import math
import re
from pathlib import Path

STAMP = r"^\[(\d\d):(\d\d):(\d\d)\]"
POINT = r"([-\d.E]+), y=([-\d.E]+), z=([-\d.E]+)"
CENSUS = re.compile(r"ship=(\d+) active=(\d+) sections=(\d+) blocks=(\d+) digest=([\da-f]+)")
BOX = re.compile(
    r"worldBox=([-\d.]+),([-\d.]+),([-\d.]+)\.\.([-\d.]+),([-\d.]+),([-\d.]+)"
)
NETWORK = re.compile(r"network=\(([-\d.E]+),([-\d.E]+),([-\d.E]+)\)")
DRAW = re.compile(r"meshReady=[1-9]\d* draw=[1-9]\d*@(-?\d+),(-?\d+),(-?\d+)")
EXPECTED = (20, 8, 2436)


def centre(box):
    parts = tuple(map(float, box.groups()))
    return tuple((a + b) / 2 for a, b in zip(parts[:3], parts[3:]))


def near(match, target, range_metres=60):
    return match and math.dist(tuple(map(float, match.groups())), target) < range_metres


def seconds(line):
    hours, minutes, seconds = map(int, re.match(STAMP, line).groups())
    return hours * 3600 + minutes * 60 + seconds


def relevant(path, keyword):
    return [line for line in path.read_text(encoding="utf-8", errors="replace").splitlines()
            if keyword in line and re.match(STAMP, line)]


def judge(report):
    marks = ("WARP-ARRIVE ", "WARP-HULL-REWATCH ", "WARP-HULL-LATE-JOIN ")
    arrivals = [line for line in relevant(report / "server.log", "ship=ship#")
                if any(mark in line for mark in marks)]
    server = relevant(report / "server.log", "SHIPCOLS-SERVER t=")
    if not arrivals:
        raise ValueError("the server recorded no warp arrival")
    success = True
    for arrival in arrivals:
        print(arrival)
        start = seconds(arrival)
        target = tuple(map(float, re.search(r"at=WorldPoint\[x=" + POINT, arrival).groups()))
        expected_rows = {}
        centres = {}
        for line in server:
            match = CENSUS.search(line)
            box = BOX.search(line)
            if not match or not box or not 0 <= seconds(line) - start <= 14 or math.dist(centre(box), target) >= 60:
                continue
            if tuple(map(int, match.groups()[1:4])) == EXPECTED and line.count("=20", line.index("observers=")) == 2:
                expected_rows.setdefault(match.group(1), set()).add(match.group(5))
                centres[match.group(1)] = centre(box)
        is_arrival = "WARP-ARRIVE " in arrival
        observers = ("WarpA", "WarpLate") if "WARP-HULL-LATE-JOIN " in arrival else ("WarpA", "WarpB")
        for player in observers:
            trace = relevant(report / f"{player}.log", "SHIPCOLS-CLIENT t=")
            samples = []
            for line in trace:
                match = CENSUS.search(line)
                feet = re.search(r"feet=\(([^,]+), ([^,]+), ([^)]+)\)", line)
                far_from_deck = feet and math.dist(tuple(map(float, feet.groups())), target) > 30
                on_view = is_arrival or far_from_deck
                if match and on_view and near(feet, target) and BOX.search(line) and 0 <= seconds(line) - start <= 14:
                    samples.append((line, match))
            complete = [
                (line, match) for line, match in samples
                if tuple(map(int, match.groups()[1:4])) == EXPECTED
                and match.group(5) in expected_rows.get(match.group(1), ())
                and near(DRAW.search(line), target)
                and math.dist(centre(BOX.search(line)), centres[match.group(1)]) < 8
            ]
            late = [(line, match) for line, match in samples if seconds(line) - start >= 10]
            passed = bool(complete) and bool(late) and all(
                tuple(map(int, match.groups()[1:4])) == EXPECTED for line, match in late
            )
            if is_arrival and samples:
                # Early captured traces did not yet report the consumed network transform.
                # The current witness waits for that transform before judging where VS placed the hull.
                landed = [(line, match) for line, match in samples
                          if "network=" not in line or near(NETWORK.search(line), target, 8)]
                line, first = landed[0] if landed else samples[0]
                ship = first.group(1)
                snapped = bool(landed) and ship in centres and math.dist(centre(BOX.search(line)), centres[ship]) < 8
                success &= snapped
                print(f"{'PASS' if snapped else 'FAIL'} {player} first arrival pose | {line}")
            success &= passed
            if passed:
                example = complete[0][0]
                print(f"PASS {player} recovered after {seconds(example) - start}s | {example}")
            else:
                print(f"FAIL {player} complete blocks and rendered sections within 14s | "
                      f"{samples[-1][0] if samples else 'no observer at the arrival point'}")
    return success


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("report", type=Path)
    raise SystemExit(not judge(parser.parse_args().report))
