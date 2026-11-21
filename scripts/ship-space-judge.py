#!/usr/bin/env python3
"""Judges scripts/ship-space-smoke.sh (Issue #745) from the server's own log: PASS/FAIL per assertion."""

import math
import re
import sys

ENTITY = r"ShipSpace has the following entity data: "


def section(log, start, end):
    """The log between `SHIPSPACE MARK start` and the next `SHIPSPACE MARK` (or `end`)."""
    begin = log.find(f"SHIPSPACE MARK {start}")
    if begin < 0:
        return ""
    stop = log.find("SHIPSPACE MARK", begin + 1)
    return log[begin:stop if stop >= 0 else len(log)]


def pose(text):
    match = re.search(r"pose: at \((-?[\d.]+), (-?[\d.]+), (-?[\d.]+)\)", text)
    return tuple(float(v) for v in match.groups()) if match else None


def position(text):
    match = re.search(ENTITY + r"\[(-?[\d.E-]+)d, (-?[\d.E-]+)d, (-?[\d.E-]+)d\]", text)
    return tuple(float(v) for v in match.groups()) if match else None


def dimension(text):
    match = re.search(ENTITY + r'"([a-z_:]+)"', text)
    return match.group(1) if match else None


def health(text):
    match = re.search(ENTITY + r"(-?[\d.]+)f", text)
    return float(match.group(1)) if match else None


def distance(a, b):
    return math.dist(a, b)


def main():
    log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
    target = tuple(float(v) for v in sys.argv[2].split())
    results = []

    def check(name, ok, detail):
        results.append(ok)
        print(f"{'PASS' if ok else 'FAIL'}: {name} ({detail})")

    carried = re.search(r"SHIPSPACE SHIP carried (\d+)", log)
    check("a fixture plate was assembled in the Overworld", carried is not None, "ship id" if carried else "none")
    check("the client joined", "ShipSpace joined the game" in log and "SHIPSPACE NOCLIENT" not in log, "join line")

    ship_before = pose(section(log, "before", None))
    sample_before = section(log, "before-player", None)
    player_before = position(sample_before)
    hp_before = health(sample_before)
    check("before: the ship's pose and the player's position were read", ship_before is not None and player_before
          is not None, f"ship {ship_before}, player {player_before}")

    sent = re.search(r"sending ship=(\d+) from=\S+ to=voidcraft:space .* riders=(\d+)", log)
    check("the send left with one player aboard", sent is not None and sent.group(2) == "1",
          sent.group(0) if sent else "no send line")
    status = section(log, "carried-status", None)
    arrived = re.search(r"ship (\d+) arrived in voidcraft:space .* (\d+) player\(s\) put back aboard", status)
    check("status: she arrived and one player was put back", arrived is not None and arrived.group(2) == "1",
          arrived.group(0) if arrived else status.strip()[-200:])
    ship_after = pose(section(log, "after", None))
    check("the same ship id answers in space", ship_after is not None and carried is not None
          and arrived is not None and arrived.group(1) == carried.group(1), f"pose {ship_after}")

    samples = [section(log, f"after{i}", None) for i in (1, 2, 3)]
    dims = [dimension(s) for s in samples]
    positions = [position(s) for s in samples]
    check("the player is in voidcraft:space", all(d == "voidcraft:space" for d in dims), f"{dims}")
    if ship_before and player_before and ship_after and positions[0]:
        offset_before = tuple(p - s for p, s in zip(player_before, ship_before))
        offset_after = tuple(p - s for p, s in zip(positions[0], ship_after))
        drift = distance(offset_before, offset_after)
        check("the player stands where they stood on her deck (1.5 m)", drift <= 1.5,
              f"offset before {tuple(round(v, 2) for v in offset_before)}, after "
              f"{tuple(round(v, 2) for v in offset_after)}, {drift:.2f} m")
    else:
        check("the player stands where they stood on her deck (1.5 m)", False, "positions missing")
    if all(positions):
        spread = max(distance(positions[0], p) for p in positions)
        check("the player is not flung (3 m over 6 s)", spread <= 3.0, f"{spread:.2f} m")
    else:
        check("the player is not flung (3 m over 6 s)", False, f"{positions}")
    hp_after = health(samples[-1])
    after_send = log[sent.start():] if sent else ""
    death = re.search(r"\(Minecraft\) death\.\S+", after_send)
    check("the player did not die and kept their health", death is None and hp_before is not None
          and hp_after is not None and hp_after >= hp_before,
          f"{hp_before} -> {hp_after}" + (f", {death.group(0)}" if death else ""))

    back_status = section(log, "back-status", None)
    back = re.search(r"ship (\d+) arrived in minecraft:overworld .* (\d+) player\(s\) put back aboard", back_status)
    check("back: she returned to the Overworld with the player", back is not None and back.group(2) == "1",
          back.group(0) if back else back_status.strip()[-200:])
    back_pose = pose(section(log, "back-pose", None))
    check("back: she is where she left (1 m)", back_pose is not None and ship_before is not None
          and distance(back_pose, ship_before) <= 1.0, f"{back_pose} vs {ship_before}")
    back_samples = [section(log, f"back{i}", None) for i in (1, 2)]
    back_positions = [position(b) for b in back_samples]
    if back_pose and player_before and back_positions[0] and ship_before:
        drift = distance(tuple(p - s for p, s in zip(player_before, ship_before)),
                         tuple(p - s for p, s in zip(back_positions[0], back_pose)))
        check("back: the player is in the Overworld on her deck (1.5 m), not flung",
              all(dimension(b) == "minecraft:overworld" for b in back_samples) and drift <= 1.5
              and back_positions[1] is not None and distance(back_positions[0], back_positions[1]) <= 3.0,
              f"{[dimension(b) for b in back_samples]}, {drift:.2f} m")
    else:
        check("back: the player is in the Overworld on her deck (1.5 m), not flung", False, f"{back_positions}")

    console = re.search(r"SHIPSPACE SHIP console (\d+)", log)
    console_status = section(log, "console-status", None)
    check("console: an uncrewed ship arrived", console is not None and re.search(
        rf"ship {console.group(1) if console else 'x'} arrived in voidcraft:space .* 0 player\(s\)", console_status)
          is not None, console_status.strip()[-200:])
    console_pose = pose(section(log, "console-pose", None))
    check("console: her pose is at the named point (1 m)", console_pose is not None
          and distance(console_pose, target) <= 1.0, f"{console_pose} vs {target}")

    again = section(log, "refused-again", None)
    check("refused: a ship already in space", "already in voidcraft:space" in again, again.strip()[-160:])
    here = section(log, "refused-here", None)
    check("refused: here from the console", "'here' requires a player source" in here, here.strip()[-160:])

    home = section(log, "home-status", None)
    check("home: the uncrewed ship returned to the Overworld", console is not None and re.search(
        rf"ship {console.group(1) if console else 'x'} arrived in minecraft:overworld", home) is not None,
          home.strip()[-200:])
    home_pose = pose(section(log, "home-pose", None))
    check("home: she is near where she left (fixture plate at x 40)", home_pose is not None
          and abs(home_pose[0] - 40.5) <= 1.0 and abs(home_pose[2] - 8.5) <= 1.0, f"{home_pose}")

    passed = sum(results)
    print(f"{passed}/{len(results)} assertions passed")
    return 0 if passed == len(results) else 1


if __name__ == "__main__":
    sys.exit(main())
