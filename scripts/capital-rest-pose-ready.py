#!/usr/bin/env python3
"""Return success once two held-hull probes show a caught-up, stable physics pose.

The server can say "is yours" before the Valkyrien Skies physics thread has
consumed the latest actuator frame. Its transform is then an old spawn frame
even when it reports static=true and zero speed. The numbered console markers
make each probe's published/consumed versions and pose unambiguous in the log.
"""

import math
import re
import sys
from pathlib import Path


MARKER = re.compile(r"MARKER-physics-probe-(\d+)")
PUBLISHED = re.compile(r"\b5 published:v(\d+)")
CONSUMED = re.compile(r"\b6 physics consumed:.*\bframe=v(\d+)")
STATIC = re.compile(r"\b7 body: static=(true|false)")
POSE = re.compile(r"\b9 pose: at \(([-\d.]+), ([-\d.]+), ([-\d.]+)\)")


def latest(pattern, lines):
    matches = [match for line in lines if (match := pattern.search(line))]
    return matches[-1] if matches else None


def probe(lines):
    published = latest(PUBLISHED, lines)
    consumed = latest(CONSUMED, lines)
    static = latest(STATIC, lines)
    pose = latest(POSE, lines)
    if not all((published, consumed, static, pose)):
        return None
    return (int(published.group(1)), int(consumed.group(1)),
            static.group(1) == "true", tuple(float(pose.group(i)) for i in range(1, 4)))


def synchronized(sample):
    return sample is not None and sample[2] and sample[1] >= sample[0]


def ready(log, expected_probe):
    probes = {}
    segment = []
    for line in log.splitlines():
        segment.append(line)
        marker = MARKER.search(line)
        if marker:
            probes[int(marker.group(1))] = probe(segment)
            segment = []
    previous = probes.get(expected_probe - 1)
    current = probes.get(expected_probe)
    return (synchronized(previous) and synchronized(current)
            and math.dist(previous[3], current[3]) <= 0.1)


if __name__ == "__main__":
    if len(sys.argv) != 3:
        raise SystemExit("usage: capital-rest-pose-ready.py <server-log> <probe-number>")
    raise SystemExit(0 if ready(Path(sys.argv[1]).read_text(errors="replace"), int(sys.argv[2])) else 1)
