#!/usr/bin/env python3
"""ADR-0171 Amendment 3's judge: did the player stay aboard after an arrival and an emergency drop-out?

Reads the server log capture.sh wrote. Each reading is marked "MEASURE <label> <seconds>" ... "MEASURED <label>
<seconds>" and holds the player's position (`data get entity <player> Pos`) and the hull's (`inspect flight`'s line 9,
"9 pose: at (x, y, z)"). PASS/FAIL per assertion; exits 1 when any fails.
"""
import math
import re
import sys

ABOARD_METRES = 30.0  # the Endeavour is about 40 m long; her bridge stands about 10 m from her anchor
DRIFT_METRES = 3.0  # how far the player may move against her hull between the 1 s and 15 s readings

server = open(sys.argv[1], encoding="utf-8", errors="replace").read()
failed = 0


def check(name, ok, detail=""):
    global failed
    failed += 0 if ok else 1
    print(f"{'PASS' if ok else 'FAIL'} {name}{': ' + detail if detail else ''}")


NUMBER = r"(-?[0-9.]+(?:E-?[0-9]+)?)"
readings = {}
for match in re.finditer(r"MEASURE (\w+) (\d+)\n(.*?)MEASURED \1 \2", server, re.S):
    label, at, body = match.group(1), int(match.group(2)), match.group(3)
    pos = re.search(r"has the following entity data: \[" + NUMBER + r"d, " + NUMBER + r"d, " + NUMBER + r"d\]", body)
    pose = re.search(r"9 pose: at \(" + NUMBER + r", " + NUMBER + r", " + NUMBER + r"\)", body)
    if pos and pose:
        p = tuple(float(v) for v in pos.groups())
        h = tuple(float(v) for v in pose.groups())
        readings.setdefault(label, {})[at] = (p, h, math.dist(p, h))

check("the hull was spawned and the player joined", "VISUALS-WITNESS JOINED" in open(sys.argv[2], errors="replace")
      .read() if len(sys.argv) > 2 else True)
check("she arrived at Alpha Centauri", "WARP-ARRIVE ship=" in server)
drop = re.search(r"WARP-DROPOUT ship=(\S+) request=2\b", server)
aborted = False
if drop:
    ship = re.escape(drop.group(1))
    departure = re.search(rf"WARP-DEPART ship={ship} request=2\b", server[:drop.start()])
    if departure:
        flying = server[departure.end():drop.start()]
        aborted = re.search(rf"WARP-COMMAND ship={ship} intent=ABORT actor=\S+ state=TRANSIT answer=NONE\b",
                            flying) is not None
check("she dropped out on ABORT", aborted)
moves = list(re.finditer(r"WARP-MOVE ship=(\S+) request=(\d+) into=(corridor|lane) .*", server))
ships = []
for request, event in (("1", "ARRIVE"), ("2", "DROPOUT")):
    end = re.search(rf"WARP-{event} ship=(\S+) request={request}\b", server)
    if end:
        ships.append(end.group(1))
    path = [move.group(3) for move in moves if end and move.group(1) == end.group(1)
            and move.group(2) == request and move.start() < end.start()]
    check(f"request {request} carried the same ship into the corridor and back to the lane",
          path == ["corridor", "lane"], str(path))
check("both jumps used the same hull", len(ships) == 2 and ships[0] == ships[1], str(ships))
for move in moves:
    line = move.group()
    riders = re.search(r"riders=(\d+)", line)
    velocity = re.search(r"velocity=WorldVector\[x=" + NUMBER + r", y=" + NUMBER + r", z=" + NUMBER + r"\]", line)
    speed = math.dist([float(v) for v in velocity.groups()], [0, 0, 0]) if velocity else float("nan")
    check(f"a crewed hull was put at her {move.group(3)} point at rest", riders is not None and int(riders.group(1)) > 0
          and speed == 0.0, line.split("WARP-MOVE ")[1])
check("the player was never killed", not re.search(r"WarpWitness (died|was slain|was killed|suffocated|fell from|fell out of the world|drowned|froze|blew up|was blown)", server))
for label in ("sol", "arrival", "dropout"):
    got = readings.get(label, {})
    check(f"{label}: three readings of player and hull", sorted(got) == [1, 5, 15], str(sorted(got)))
    for at, (p, h, d) in sorted(got.items()):
        check(f"{label} +{at}s: the player is aboard", d <= ABOARD_METRES,
              f"{d:.1f} m from her anchor; player ({p[0]:.1f}, {p[1]:.1f}, {p[2]:.1f})"
              f" hull ({h[0]:.1f}, {h[1]:.1f}, {h[2]:.1f})")
    if 1 in got and 15 in got:
        # The bridge is stationary during each set of readings. Equal radii can hide a jump across it.
        offsets = [tuple(a - b for a, b in zip(got[t][0], got[t][1])) for t in (1, 5, 15) if t in got]
        drift = max(math.dist(offsets[0], offset) for offset in offsets[1:])
        check(f"{label}: the player stays with her over 14 s", drift <= DRIFT_METRES, f"moved {drift:.2f} m against"
              " her hull")
print(f"{'ALL PASS' if failed == 0 else f'{failed} FAILED'}")
sys.exit(1 if failed else 0)
