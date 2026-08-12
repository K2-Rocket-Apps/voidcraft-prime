#!/usr/bin/env python3
"""Small read-only queries the scenario driver needs while a run is in flight.

The driver has to know which ship the assembler created, how heavy it is before
it can choose a force, and which shipyard blocks it occupies before it can cut
it in half. Those are questions about the run so far, not judgements about it:
nothing here decides whether a run passed. That is the checker's job, and the
checker is a tested Java tool the root build runs over the committed evidence.

Usage: evidence_query.py <evidence-jsonl> <ship-id|ship-mass|ship-aabb>
Prints the answer on one line, or nothing at all when it is not known yet.
"""

import json
import sys


def read_records(path):
    records = []
    try:
        with open(path, "r", encoding="utf-8") as handle:
            for line in handle:
                line = line.strip()
                if not line:
                    continue
                try:
                    records.append(json.loads(line))
                except ValueError:
                    # A record still being appended is not a corrupt file; the
                    # next poll will see it whole.
                    continue
    except FileNotFoundError:
        return []
    return records


def latest_ship(records):
    latest = None
    for record in records:
        if record.get("event") != "ship-world":
            continue
        for ship in record.get("ships") or []:
            latest = ship
    return latest


def main():
    if len(sys.argv) != 3:
        print(__doc__.strip(), file=sys.stderr)
        return 2

    records = read_records(sys.argv[1])
    query = sys.argv[2]

    if query == "ship-id":
        ship = latest_ship(records)
        if ship is not None:
            print(ship["shipId"])
        return 0

    if query == "ship-mass":
        mass = None
        for record in records:
            if record.get("event") == "physics-sample" and record.get("mass") is not None:
                mass = record["mass"]
        if mass is not None:
            print(mass)
        return 0

    if query == "ship-aabb":
        ship = latest_ship(records)
        box = None if ship is None else ship.get("shipAabb")
        if box:
            print(" ".join(str(int(value)) for value in box))
        return 0

    print("unknown query " + query, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main())
