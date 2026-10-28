#!/usr/bin/env python3
"""Decides scripts/space-hold-smoke.sh from the server's own output: PASS/FAIL per assertion.

Each `say SPACEHOLD <ship> <phase>` marker is followed by that ship's `inspect flight`; the judge reads the
`1a nav:` line (env=) and the `9 pose:` line (position and velocity) that come after each marker.

Usage: space-hold-judge.py <server log> <screenshot dir> <ship> [<ship> ...]
"""

import os
import re
import sys

MARK = re.compile(r"\[Server\] SPACEHOLD (\w+) (\w+)")
SHIP = re.compile(r"\[Server\] SPACEHOLD SHIP (\w+) (\d+)")
NAV = re.compile(r"1a nav: .* env=(\w+)")
POSE = re.compile(r"9 pose: at \(([-0-9.]+), ([-0-9.]+), ([-0-9.]+)\).*\| v \(([-+0-9.]+), ([-+0-9.]+), ([-+0-9.]+)\) m/s")

REST_SPEED = 0.10
HOLD_DRIFT = 0.5
MOVING = 1.0


def read(log):
    """Returns {(ship, phase): {"env": str, "y": float, "vy": float, "speed": float}} and the spawned ships."""
    samples = {}
    spawned = {}
    current = None
    with open(log, encoding="utf-8", errors="replace") as lines:
        for line in lines:
            ship = SHIP.search(line)
            if ship:
                spawned[ship.group(1)] = ship.group(2)
                continue
            mark = MARK.search(line)
            if mark and mark.group(1) not in ("SHIP", "SHOT", "NOSHOT", "NOSPAWN", "NOCLIENT", "SETTLED", "UNSETTLED"):
                current = (mark.group(1), mark.group(2))
                samples[current] = {}
                continue
            if current is None:
                continue
            nav = NAV.search(line)
            if nav:
                samples[current]["env"] = nav.group(1)
            pose = POSE.search(line)
            if pose and "y" not in samples[current]:
                vx, vy, vz = (float(pose.group(i)) for i in (4, 5, 6))
                samples[current].update(y=float(pose.group(2)), vy=vy, speed=(vx * vx + vy * vy + vz * vz) ** 0.5)
    return samples, spawned


def main():
    log, shots, ships = sys.argv[1], sys.argv[2], sys.argv[3:]
    samples, spawned = read(log)
    text = open(log, encoding="utf-8", errors="replace").read()
    failures = 0

    def check(name, ok, detail):
        nonlocal failures
        print(("PASS " if ok else "FAIL ") + name + " -- " + detail)
        if not ok:
            failures += 1

    check("the real client joined", "SpaceHold joined the game" in text, "SpaceHold joined the game")
    for ship in ships:
        check(ship + " was built in voidcraft:space", ship in spawned, "ship#" + spawned.get(ship, "?"))
        if ship not in spawned:
            continue
        check(ship + " was held by the physics engine before she was flown",
              re.search(r"\[Server\] SPACEHOLD SETTLED " + ship + r"\b", text) is not None,
              "SPACEHOLD SETTLED " + ship)
        s = {phase: samples.get((ship, phase), {}) for phase in
             ("rest", "climbing", "held1", "held2", "sinking", "lowheld1", "lowheld2")}
        if any("y" not in v for v in s.values()):
            check(ship + " answered every inspect flight", False,
                  "missing " + ", ".join(p for p, v in s.items() if "y" not in v))
            continue
        envs = {v.get("env") for v in s.values()}
        check(ship + " is flown as SPACE", envs == {"SPACE"}, "env=" + ",".join(sorted(str(e) for e in envs)))
        check(ship + " Up climbs", s["climbing"]["vy"] > MOVING and s["climbing"]["y"] > s["rest"]["y"],
              "vy=%+.3f m/s, y %.2f -> %.2f" % (s["climbing"]["vy"], s["rest"]["y"], s["climbing"]["y"]))
        check(ship + " All Stop brings her to rest", abs(s["held1"]["vy"]) < REST_SPEED,
              "vy=%+.3f m/s, speed %.3f m/s" % (s["held1"]["vy"], s["held1"]["speed"]))
        drift = abs(s["held2"]["y"] - s["held1"]["y"])
        check(ship + " and she stays there", drift < HOLD_DRIFT and s["held2"]["speed"] < REST_SPEED,
              "moved %.3f m in 6 s, speed %.3f m/s at y=%.2f" % (drift, s["held2"]["speed"], s["held2"]["y"]))
        check(ship + " Down sinks her", s["sinking"]["vy"] < -MOVING,
              "vy=%+.3f m/s" % s["sinking"]["vy"])
        low_drift = abs(s["lowheld2"]["y"] - s["lowheld1"]["y"])
        check(ship + " All Stop holds her again, lower",
              s["lowheld2"]["speed"] < REST_SPEED and low_drift < HOLD_DRIFT
              and s["lowheld2"]["y"] < s["held2"]["y"] - MOVING,
              "y %.2f -> %.2f, moved %.3f m in 6 s, speed %.3f m/s"
              % (s["held2"]["y"], s["lowheld2"]["y"], low_drift, s["lowheld2"]["speed"]))
        for tag in (ship + "-held", ship + "-low-held"):
            path = os.path.join(shots, tag + ".png")
            check("the client's frame " + tag + " was captured",
                  os.path.isfile(path) and os.path.getsize(path) > 5000,
                  path + (" (%d bytes)" % os.path.getsize(path) if os.path.isfile(path) else " missing"))
    print("VERDICT " + ("PASS" if failures == 0 else "FAIL (%d)" % failures))
    return 0 if failures == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
