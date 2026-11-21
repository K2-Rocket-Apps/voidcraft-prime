#!/usr/bin/env python3
"""Judge authoritative collision-range JSONL. Missing/incomplete/overflowed evidence fails closed.

Until A1 supplies native contacts, contact is explicitly a proximity + velocity-response proxy.
Tolerance is max(0.75 m/s, 10% of commanded speed); no statement about backend correctness follows.
"""
import argparse
import json
import math
import pathlib
import statistics
import sys


def judge(rows):
    checks = []

    def check(name, value):
        checks.append((name, bool(value)))

    try:
        start, end = rows[0], rows[-1]
        check("complete recording", start["type"] == "start" and end["type"] == "end"
              and end.get("reason", "complete") == "complete" and end["ticks"] == start["ticks"]
              and sum(r["type"] == "start" for r in rows) == 1
              and sum(r["type"] == "end" for r in rows) == 1)
        check("no telemetry lost", end["dropped"] == 0 and end["writerDropped"] == 0)
        expected = start["bodies"]
        schema = start.get("schema", 1)
        check("supported recording schema", type(schema) is int and schema in (1, 2, 3))
        if schema >= 3:
            check("no engine contact telemetry lost", end.get("contactsDropped") == 0)
            recorded = {f"ship#{ship}" for ship in start["bodies"]}
            contact_rows = [r for r in rows if r["type"] == "contact"]
            check("engine contact rows are well formed and name a recorded body", all(
                r.get("phase") in ("start", "persist", "end") and (r.get("a") in recorded or r.get("b") in recorded)
                and isinstance(r.get("pointCount"), int) and isinstance(r.get("points"), list)
                and len(r["points"]) <= min(16, r["pointCount"])
                and all(math.isfinite(x) for p in r["points"] for key in ("position", "normal", "velocity")
                        for x in p[key]) and all(math.isfinite(p["separation"]) for p in r["points"])
                for r in contact_rows))
        check("one or two distinct bodies", 1 <= len(expected) <= 2 and len(set(expected)) == len(expected))
        physics = {ship: [r for r in rows if r["type"] == "physics" and r["ship"] == ship] for ship in expected}
        blocks = {ship: [r for r in rows if r["type"] == "blocks" and r["ship"] == ship] for ship in expected}
        for ship in expected:
            samples = physics[ship]
            check(f"ship {ship} physics advances", len(samples) >= 2
                  and all(a["step"] + 1 == b["step"] for a, b in zip(samples, samples[1:])))
            observed_ticks = sorted({r["tick"] for r in samples})
            # Game ticks can catch up rapidly after a stall. Schema 2 measures real capture time;
            # old recordings retain their conservative game-clock verdict, never an inferred timestamp.
            if schema >= 2:
                elapsed = end.get("elapsedNanos")
                times = [r.get("elapsedNanos") for r in samples]
                valid_times = type(elapsed) is int and elapsed > 0 and bool(times) and all(
                    type(t) is int and 0 <= t <= elapsed for t in times)
                covered = valid_times and times[0] <= 1_000_000_000 and times[-1] >= elapsed - 1_000_000_000
                covered = covered and all(0 < b - a <= 2_000_000_000 for a, b in zip(times, times[1:]))
            else:
                covered = bool(observed_ticks) and observed_ticks[0] <= 20 and observed_ticks[-1] >= start["ticks"] - 20
                covered = covered and all(0 < b - a <= 40 for a, b in zip(observed_ticks, observed_ticks[1:]))
            check(f"ship {ship} physics covers recording", covered)
            check(f"ship {ship} finite physics", all(
                all(math.isfinite(x) for key in ("position", "velocity", "spin", "bounds") for x in r[key])
                and math.isfinite(r["mass"]) and r["mass"] > 0 for r in samples))
            check(f"ship {ship} block census every tick", [r["tick"] for r in blocks[ship]]
                  == list(range(1, start["ticks"] + 1)))
            check(f"ship {ship} block census valid", all(isinstance(r["count"], int) and r["count"] >= 0
                  and isinstance(r["digest"], str) and bool(r["digest"]) for r in blocks[ship]))
        measured = None
        first = physics[expected[0]]
        kind = start["case"]
        if kind in ("rest", "miss") and any(r["type"] == "witnessStats" for r in rows):
            check("rest and miss emit no validated collision witnesses", not any(
                r["type"] == "collisionWitness" and r.get("classification") == "VALIDATED" for r in rows))
        if kind == "rest":
            check("rest spans at least 10000 ticks", start["ticks"] >= 10000)
            for ship in expected:
                census = blocks[ship]
                check(f"ship {ship} resting blocks unchanged", bool(census)
                      and len({(r["count"], r["digest"]) for r in census}) == 1 and census[0]["count"] > 0)
                check(f"ship {ship} remains at rest", bool(physics[ship]) and max(
                    math.dist(r["velocity"], [0, 0, 0]) for r in physics[ship]) <= 0.5)
        elif kind == "drop":
            check("dropped ship actually descends", max(r["position"][1] for r in first)
                  - min(r["position"][1] for r in first) >= 1)
            check("drop settles with support", len(first) >= 60 and all(
                math.dist(r["velocity"], [0, 0, 0]) <= 0.5 for r in first[-60:])
                and max(r["position"][1] for r in first[-60:])
                - min(r["position"][1] for r in first[-60:]) <= 0.15
                and all(abs(r["bounds"][1] - start["plane"]) <= 1.0 for r in first[-60:]))
        elif kind == "miss":
            check("miss has two bodies", len(expected) == 2)
            other = physics.get(expected[-1], [])
            separated = bool(first and other)
            peers = {r["globalStep"]: r for r in other}
            common = {r["globalStep"] for r in first} & peers.keys()
            for sample in first:
                peer = peers.get(sample["globalStep"])
                margin = 0
                if peer is None:
                    if not common or min(common) < sample["globalStep"] < max(common):
                        separated = False
                        continue
                    # Selection/drain can bisect the first or last callback's per-body publications.
                    # Use its nearest complete peer with conservative motion padding; never ignore it.
                    peer = min(other, key=lambda r: abs(r["globalStep"] - sample["globalStep"]))
                    dt = abs(peer["globalStep"] - sample["globalStep"]) * max(
                        sample.get("deltaSeconds", 1 / 60), peer.get("deltaSeconds", 1 / 60))
                    for body in (sample, peer):
                        radius = math.dist(body["bounds"][:3], body["bounds"][3:]) / 2
                        margin += dt * (math.dist(body["velocity"], [0, 0, 0])
                                        + radius * math.dist(body["spin"], [0, 0, 0]))
                a, b = sample["bounds"], peer["bounds"]
                separated &= any(a[i + 3] + margin < b[i] or b[i + 3] + margin < a[i] for i in range(3))
            check("miss courses never overlap", separated)
            check("miss ship traverses target", bool(first) and math.dist(first[0]["position"], first[-1]["position"])
                  >= 10 and min(r["position"][2] for r in first) < other[0]["position"][2]
                  < max(r["position"][2] for r in first))
            for ship in expected:
                check(f"ship {ship} miss changes no blocks", len({(r["count"], r["digest"])
                      for r in blocks[ship]}) == 1)
        elif kind == "speed":
            axis = {"x": 0, "y": 1, "z": 2}[start["axis"]]
            sign = start["direction"]
            contact = []
            for i in range(1, len(first)):
                before, after = first[i - 1], first[i]
                front = before["bounds"][axis + (3 if sign > 0 else 0)]
                near = abs(front - start["plane"]) <= 4
                previous_normal_speed = before["velocity"][axis] * sign
                if len(expected) == 2:
                    other = physics[expected[1]]
                    peer = next((r for r in other if r["globalStep"] == before["globalStep"]), None)
                    near = peer is not None and abs(front - peer["bounds"][axis + (0 if sign > 0 else 3)]) <= 4
                    if peer is not None:
                        # VS responds at a small positive separation (0.012 m in the live 45-degree fixture).
                        # Require transverse proximity within 5 cm, rather than requiring penetration.
                        near &= all(before["bounds"][j] <= peer["bounds"][j + 3] + .05
                                    and peer["bounds"][j] <= before["bounds"][j + 3] + .05
                                    for j in range(3) if j != axis)
                response = after["velocity"][axis] * sign <= previous_normal_speed * 0.8
                if near and response and previous_normal_speed > 0.1:
                    contact.append(math.dist(before["velocity"], [0, 0, 0]))
            check("contact proxy observed near target with physical response", bool(contact))
            if contact:
                measured = contact[0]
                tolerance = max(0.75, start["speed"] * 0.1)
                check("measured contact speed matches command", abs(measured - start["speed"]) <= tolerance)
        else:
            check("known judged case", False)
        return {"passed": bool(checks) and all(v for _, v in checks), "checks": checks, "case": kind,
                "commanded": start["speed"], "measured": measured,
                "meanRecorderMs": end["costNanos"] / max(1, end["ticks"]) / 1e6}
    except (KeyError, IndexError, TypeError, ValueError, OverflowError) as error:
        checks.append((f"well-formed complete evidence ({error})", False))
        return {"passed": False, "checks": checks}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("reports", nargs="+", type=pathlib.Path)
    parser.add_argument("--repetitions", type=int, default=1)
    args = parser.parse_args()
    passed = True
    values = {}
    for path in args.reports:
        try:
            with path.open(encoding="utf-8") as file:
                rows = [json.loads(line) for line in file]
            result = judge(rows)
        except (OSError, json.JSONDecodeError) as error:
            result = {"passed": False, "checks": [(str(error), False)]}
        print(path)
        for name, ok in result["checks"]:
            print(f"{'PASS' if ok else 'FAIL'} {name}")
        if "case" in result:
            key = (result["case"], result["commanded"])
            values.setdefault(key, []).append(result.get("measured"))
            print(f"recorder mean: {result['meanRecorderMs']:.6f} ms/game tick")
        passed &= result["passed"]
    for key, samples in sorted(values.items()):
        ok = len(samples) >= args.repetitions
        print(f"{'PASS' if ok else 'FAIL'} repetitions {key}: {len(samples)} of {args.repetitions}")
        passed &= ok
        measured = [x for x in samples if x is not None]
        if measured:
            print(f"commanded={key[1]} measured={measured} mean={statistics.mean(measured):.6f}"
                  f" variance={statistics.pvariance(measured):.9f} spread={max(measured)-min(measured):.6f} m/s")
    return 0 if passed else 1


if __name__ == "__main__":
    sys.exit(main())
