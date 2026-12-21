"""Verify the final range digest against a stable, single-ship saved block census."""
import hashlib
import json
import sys


def check(rows, ship, cells):
    last = None
    for row in rows:
        if row["type"] == "blocks" and row["ship"] == ship:
            last = row
    if not last or not last["fullCensus"]:
        raise ValueError("no final whole-hull census")
    occupied = {}
    for line in cells:
        xyz, state = line.rstrip("\r\n").split("=", 1)
        x, y, z = map(int, xyz.split(","))
        # BlockPos natural order is Y, Z, X. Match toShortString and keep all state properties.
        key = (y, z, x)
        if key in occupied:
            raise ValueError(f"duplicate position {xyz}")
        occupied[key] = f"{x}, {y}, {z}={state}\n"
    if len(occupied) != last["count"]:
        raise ValueError("saved and recorded counts differ")
    digest = hashlib.sha256()
    for key in sorted(occupied):
        digest.update(occupied[key].encode("utf-8"))
    if digest.hexdigest() != last["digest"]:
        raise ValueError(f"saved digest {digest.hexdigest()} differs from recorded {last['digest']}")
    return digest.hexdigest()


if __name__ == "__main__":
    report, number, saved = sys.argv[1:]
    with open(report, encoding="utf-8") as events, open(saved, encoding="utf-8") as cells:
        print(check(map(json.loads, events), int(number), cells))
