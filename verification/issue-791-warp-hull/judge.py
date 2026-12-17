#!/usr/bin/env python3
"""Judge the two-observer Endeavour warp trace emitted by the live witness."""

import argparse
import math
import re
from pathlib import Path

from PIL import Image

STAMP = r"^\[(\d\d):(\d\d):(\d\d)\]"
POINT = r"([-\d.E]+), y=([-\d.E]+), z=([-\d.E]+)"
CENSUS = re.compile(r"ship=(\d+) active=(\d+) sections=(\d+) blocks=(\d+) digest=([\da-f]+)")
BOX = re.compile(
    r"worldBox=([-\d.]+),([-\d.]+),([-\d.]+)\.\.([-\d.]+),([-\d.]+),([-\d.]+)"
)
NETWORK = re.compile(r"network=\(([-\d.E]+),([-\d.E]+),([-\d.E]+)\)")
MESHES = re.compile(r"meshReady=(\d+)")
RENDER = re.compile(r"render=\(([-\d.E]+),([-\d.E]+),([-\d.E]+)\)")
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


def complete_meshes(line):
    match = MESHES.search(line)
    return match and int(match.group(1)) == EXPECTED[1]


def external_hull(report, player, label):
    """Measure the textured hull against the clear sky in the controlled exterior camera frame."""
    shot = report / player / "screenshots" / f"shipcols-{label}-{player}.png"
    if not shot.is_file():
        return False
    with Image.open(shot) as loaded:
        image = loaded.convert("RGB")
        width, height = image.size
        sky_pixels, sky = max(image.getcolors(width * height))
        if sky_pixels < width * height / 2:
            return False
        crop = image.crop((width // 4, height // 4, 3 * width // 4, 3 * height // 4))
        foreground = {color: count for count, color in crop.getcolors(crop.width * crop.height)
                      if max(abs(pixel - backdrop) for pixel, backdrop in zip(color, sky)) >= 18}
        coverage = sum(foreground.values()) / (crop.width * crop.height)
        return 0.10 <= coverage <= 0.75 and len(foreground) >= 200


def judge(report, *, baseline=False):
    marks = ("WARP-ARRIVE ", "WARP-HULL-REWATCH ", "WARP-HULL-LATE-JOIN ")
    arrivals = [line for line in relevant(report / "server.log", "ship=ship#")
                if any(mark in line for mark in marks)]
    server = relevant(report / "server.log", "SHIPCOLS-SERVER t=")
    if not arrivals:
        raise ValueError("the server recorded no warp arrival")
    expected = (2, 1, 1)
    seen = tuple(sum(mark in line for line in arrivals) for mark in marks)
    success = baseline or seen == expected
    if not success:
        print(f"FAIL incomplete trace (warp, rewatch, late join) {seen}, expected {expected}")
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
        late_join = "WARP-HULL-LATE-JOIN " in arrival
        observers = ("WarpA", "WarpLate") if late_join else ("WarpA", "WarpB")
        for player in observers:
            continuing_observer = late_join and player == "WarpA"
            trace = relevant(report / f"{player}.log", "SHIPCOLS-CLIENT t=")
            samples = []
            for line in trace:
                match = CENSUS.search(line)
                feet = re.search(r"feet=\(([^,]+), ([^,]+), ([^)]+)\)", line)
                far_from_deck = feet and math.dist(tuple(map(float, feet.groups())), target) > 30
                on_view = is_arrival or far_from_deck
                if match and on_view and near(feet, target) and BOX.search(line) and 0 <= seconds(line) - start <= 14:
                    samples.append((line, match))
            # The framebuffer verifies exterior draws when the latest sampled render event is empty.
            label = "rewatch" if "WARP-HULL-REWATCH " in arrival else "late-join"
            shot = [line for line in relevant(report / f"{player}.log", f"SHIPCOLS-SHOT label={label} ")
                    if 0 <= seconds(line) - start <= 14]
            exterior_frame = not is_arrival and not baseline and shot and external_hull(report, player, label)
            complete = [
                (line, match) for line, match in samples
                if tuple(map(int, match.groups()[1:4])) == EXPECTED
                and match.group(5) in expected_rows.get(match.group(1), ())
                and (near(DRAW.search(line), target)
                     or ((exterior_frame or continuing_observer) and complete_meshes(line)))
                and (baseline or near(RENDER.search(line), target, 8))
                and math.dist(centre(BOX.search(line)), centres[match.group(1)]) < 8
            ]
            late = [(line, match) for line, match in samples if seconds(line) - start >= 10]
            passed = bool(complete) and bool(late) and all(
                tuple(map(int, match.groups()[1:4])) == EXPECTED
                and (not continuing_observer or complete_meshes(line))
                for line, match in late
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
                if continuing_observer:
                    print(f"PASS {player} retained complete blocks and meshes during late join | {example}")
                else:
                    visual = " (exterior framebuffer)" if exterior_frame and not near(DRAW.search(example), target) else ""
                    print(f"PASS {player} recovered after {seconds(example) - start}s{visual} | {example}")
            else:
                print(f"FAIL {player} complete blocks and rendered sections within 14s | "
                      f"{samples[-1][0] if samples else 'no observer at the arrival point'}")
    return success


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("report", type=Path)
    parser.add_argument("--baseline", action="store_true", help="read the earlier capture before network pose logging")
    options = parser.parse_args()
    raise SystemExit(not judge(options.report, baseline=options.baseline))
