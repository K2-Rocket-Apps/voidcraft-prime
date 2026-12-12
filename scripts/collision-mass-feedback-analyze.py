#!/usr/bin/env python3
"""Issue #666 (B8): what the engine does to a body's motion when its blocks are removed under it.

Reads the collision range's recordings for the b8-* cases (scripts/collision-range-smoke.sh b8-...), finds every
carve and the physics step at which the engine's published mass changed, and prints one Markdown table row per
removal: mass, speed, linear momentum and angular speed just before and just after, and the anchor's position jump
measured against the displacement its own velocity predicts. Usage:

    python3 scripts/collision-mass-feedback-analyze.py build/reports/runtime/collision-range/feasibility-<tag>.json

Exits non-zero when a recording or a carve's mass change is missing, so an incomplete run cannot print a table.
"""
import json
import math
import pathlib
import sys


def norm(v):
    return math.sqrt(sum(c * c for c in v))


def rows(path):
    with open(path) as handle:
        for line in handle:
            line = line.strip()
            if line:
                yield json.loads(line)


def analyse(label, path):
    physics, carves = [], []
    for row in rows(path):
        if row.get("type") == "physics":
            physics.append(row)
        elif row.get("type") == "carve":
            carves.append(row)
    physics.sort(key=lambda r: r["step"])
    out = []
    for carve in carves:
        before = [r for r in physics if r["tick"] <= carve["tick"]]
        if not before:
            raise SystemExit(f"{label}: no physics step before the carve at tick {carve['tick']}")
        reference = before[-1]
        changed = next((r for r in physics if r["step"] > reference["step"]
                        and abs(r["mass"] - reference["mass"]) > 1e-6), None)
        if changed is None:
            out.append((label, carve, reference, None, None, None))
            continue
        index = physics.index(changed)
        prior = physics[index - 1]
        later = physics[min(index + 3, len(physics) - 1)]
        dt = changed["deltaSeconds"] or 1 / 60
        predicted = [p + v * dt for p, v in zip(prior["position"], prior["velocity"])]
        jump = norm([a - b for a, b in zip(changed["position"], predicted)])
        out.append((label, carve, prior, changed, later, jump))
    return out


def main():
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    manifest = pathlib.Path(sys.argv[1])
    head = json.loads(manifest.read_text())
    cases = [c for c in head["cases"] if c["label"].startswith("b8-")]
    if not cases:
        raise SystemExit("no b8-* cases in " + str(manifest))
    print("| case | removed | step | mass kg before -> after | speed m/s before -> after (+3 steps) "
          "| momentum kg m/s before -> after | spin rad/s before -> after | position jump m |")
    print("|---|---:|---:|---|---|---|---|---:|")
    missing = 0
    for case in cases:
        path = manifest.parent / case["report"]
        if not path.is_file():
            raise SystemExit("missing recording " + str(path))
        for label, carve, prior, changed, later, jump in analyse(case["label"], path):
            if changed is None:
                missing += 1
                print(f"| {label} | {carve['removed']} ({carve['face']}) | - | {prior['mass']:.0f} -> unchanged "
                      "| - | - | - | - |")
                continue
            sp, sc, sl = norm(prior["velocity"]), norm(changed["velocity"]), norm(later["velocity"])
            print(f"| {label} | {carve['removed']} ({carve['face']}) | {changed['step']} "
                  f"| {prior['mass']:.0f} -> {changed['mass']:.0f} | {sp:.4f} -> {sc:.4f} ({sl:.4f}) "
                  f"| {prior['mass'] * sp:.1f} -> {changed['mass'] * sc:.1f} "
                  f"| {norm(prior['spin']):.5f} -> {norm(changed['spin']):.5f} | {jump:.4f} |")
    if missing:
        raise SystemExit(f"{missing} removal(s) never changed the engine's published mass within the recording")


if __name__ == "__main__":
    main()
