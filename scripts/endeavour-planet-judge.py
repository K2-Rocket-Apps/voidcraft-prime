#!/usr/bin/env python3
"""Judges ADR-0170 Amendment 1's Endeavour run (scripts/endeavour-planet-smoke.py) from its raw evidence.

It reads build/reports/runtime/endeavour-planet/{rig.txt,server.log,client-PlanetA.log,client-PlanetB.log} and prints
PASS/FAIL per assertion. The rig's own lines are only the server's replies it recorded verbatim; every outcome is
decided from those replies, the server's log (PLANET-EVIDENCE, PLANET-REQUEST, the native move lines) and each
client's witness lines.

  python3 scripts/endeavour-planet-judge.py [dir]           the two-client round trips and the restart
  python3 scripts/endeavour-planet-judge.py faults [dir]    `endeavour-planet-smoke.py --faults`

Exit status is non-zero when any assertion fails or any evidence file is missing.
"""

from __future__ import annotations

import math
import re
import sys
from pathlib import Path

DEFAULT = Path(__file__).resolve().parent.parent / "build/reports/runtime/endeavour-planet"
FLOOR_Y = 320 + 256          # the Overworld's clear-air floor
RELEASE_Y = 64 + 46_528      # ADR-0163 D3's release height over the surface datum
results: list[bool] = []


def check(ok: bool, name: str, detail: str = "") -> bool:
    results.append(bool(ok))
    print(f"{'PASS' if ok else 'FAIL'} {name}" + (f" -- {detail}" if detail else ""))
    return bool(ok)


def read(path: Path) -> list[str]:
    if not path.exists():
        check(False, f"evidence file {path.name} exists")
        return []
    return path.read_text(encoding="utf-8", errors="replace").splitlines()


def point(text: str) -> tuple[float, float, float] | None:
    m = re.search(r"([-0-9.Ee]+),([-0-9.Ee]+),([-0-9.Ee]+)", text)
    return tuple(float(m.group(i)) for i in (1, 2, 3)) if m else None


def distance(p, q) -> float:
    return math.sqrt(sum((a - b) ** 2 for a, b in zip(p, q)))


def diamonds(text: str) -> int:
    if "has the following block data" not in text:
        return 0
    return sum(int(a or b) for a, b in re.findall(r"count: (\d+)|Count: (\d+)b", text))


def judge_faults(directory: Path) -> int:
    """`--faults`: at each stage an Endeavour killed mid-crossing recovers to one owner, block for block."""
    rig = read(directory / "faults-rig.txt")
    log = read(directory / "faults.log")
    if not rig:
        return 1
    head = next((l for l in rig if l.startswith("FAULTRIG ship ")), "")
    m = re.search(r"ship#(\d+) .*diamonds=(\d+)", head)
    check(bool(m), "the fault rig spawned an Endeavour and set her chest", head[:160])
    if not m:
        return 1
    number, expected = m.group(1), int(m.group(2))
    points = [re.match(r"FAULT (\w+) from=", l).group(1) for l in rig if re.match(r"FAULT \w+ from=", l)]
    check(len(points) >= 6, "every fault point was run", str(points))
    for point in points:
        reached = next((l for l in rig if l.startswith(f"FAULT {point} from=")), "")
        check(f"reached={point}" in reached, f"[{point}] the crossing stopped at that durable stage and was killed",
              reached[len("FAULT "):])
        recovery = next((l for l in rig if l.startswith(f"FAULT {point} recovery=")), "")
        check("ended SOURCE" in recovery or "ended DESTINATION" in recovery,
              f"[{point}] recovery proved one owner and settled it", recovery[len("FAULT "):][:160])
        where = next((l for l in rig if l.startswith(f"FAULT {point} where ")), "")
        dim = re.search(r"dim=(\S+)", where)
        box = {d: diamonds(l) for l in rig for d in ("minecraft:overworld", "voidcraft:space")
               if l.startswith(f"FAULT {point} cargo {d} ")}
        other = "voidcraft:space" if dim and dim.group(1) == "minecraft:overworld" else "minecraft:overworld"
        check(dim is not None and box.get(dim.group(1)) == expected and box.get(other) == 0,
              f"[{point}] the hull and her chest are in exactly one world afterwards", f"{where[6:]} {box}")
        listed = next((l for l in rig if l.startswith(f"FAULT {point} ships ")), "")
        check(listed.count("ship#") == 1 and f"ship#{number}" in listed, f"[{point}] one ship, the same identity",
              listed[len("FAULT "):][:120])
    check(not any("QUARANTINE" in l and "PLANET" in l for l in log), "no fault point quarantined the world")
    failed = results.count(False)
    print(f"{len(results) - failed}/{len(results)} assertions passed")
    return 1 if failed else 0


def main() -> int:
    if len(sys.argv) > 1 and sys.argv[1] == "faults":
        return judge_faults(Path(sys.argv[2]) if len(sys.argv) > 2 else DEFAULT)
    directory = Path(sys.argv[1]) if len(sys.argv) > 1 else DEFAULT
    rig = read(directory / "rig.txt")
    server = read(directory / "server.log")
    clients = {name: read(directory / f"client-{name}.log") for name in ("PlanetA", "PlanetB")}
    if not rig or not server:
        return 1

    ships = {}
    for line in rig:
        m = re.match(r"SHIP (\S+) ship#(\d+) name=(.*?) origin=", line)
        if m:
            ships[m.group(1)] = m.group(2)
    check(len(ships) == 3 and len(set(ships.values())) == 3, "all three Endeavours were spawned on the Overworld",
          str(ships))
    check(any(l.startswith("AUTOBIND Earth bound") for l in rig), "Earth bound itself (no bind-earth typed)")

    inventories: dict[str, set[str]] = {}
    for line in rig:
        m = re.match(r"INVENTORY (\S+) (PlanetA|PlanetB) (.*)", line)
        if m:
            inventories.setdefault(m.group(2), set()).add(m.group(3))
    for name, seen in inventories.items():
        check(len(seen) == 1 and "none" not in seen,
              f"{name}'s inventory is the same at every stage of every crossing", f"{len(seen)} distinct")

    native = [l for l in server if "planet native transfer ship=" in l]
    evidence = [l for l in server if "PLANET-EVIDENCE" in l]
    costs = [l for l in server if "PLANET-COST" in l]

    for kind, number in ships.items():
        label = f"[{kind}]"
        mine = [l for l in rig if f" {kind} " in l or l.startswith(f"PHASE {kind}")]
        expected = int(re.search(r"diamonds=(\d+)", next((l for l in mine if l.startswith("CHEST")), "diamonds=0"))
                       .group(1))
        check(expected > 0 and sum(l.startswith(f"STAND {kind} ") for l in rig) >= 2,
              f"{label} a chest and two standing cells were found on her bridge")
        check(sum(l.startswith(f"BOARD {kind} ") and "boarded" in l for l in rig) == 2,
              f"{label} both players were put aboard on her bridge")

        anchors = {}
        for line in rig:
            m = re.match(rf"WHERE {kind} (\S+) epoch=(\d+) dim=(\S+) at=(.*)", line)
            if m:
                anchors[m.group(1)] = (m.group(3), point(m.group(4)), int(m.group(2)))

        engines = {m.group(1) for l in rig for m in [re.match(rf"FIELD {kind} ground \S+ held=(\d+)", l)] if m}

        rested = {m.group(1) for l in rig for m in [re.match(rf"REST {kind} (\S+) speed=", l)] if m}

        def aboard(stage: str, dim: str) -> None:
            where = anchors.get(stage)
            for name in ("PlanetA", "PlanetB"):
                field = next((l for l in rig if l.startswith(f"FIELD {kind} {stage} {name} ")), "")
                held = re.search(r"held=(\S+)", field)
                check(held is not None and len(engines) == 1 and held.group(1) in engines,
                      f"{label} {name} is held by her own artificial gravity at '{stage}'",
                      field[len("FIELD "):] + f" (her engine id {sorted(engines)})")
                crew = next((l for l in rig if l.startswith(f"CREW {kind} {stage} {name} ")), "")
                at = point(crew.split("pos=", 1)[1]) if "pos=" in crew else None
                # Positions are read one command after another: compared only where she is at rest (REST) or on
                # the ground; under way the FIELD check above decides.
                still = stage in rested or stage == "ground"
                ok = where is not None and where[0] == dim and f"dim={dim}" in crew and at is not None \
                    and (not still or distance(at, where[1]) < 40)
                check(ok, f"{label} {name} is in {dim}" + (" beside her anchor" if still else "") + f" at '{stage}'",
                      f"{crew[len('CREW '):][:120]} vs anchor {where[1] if where else None}")

        aboard("ground", "minecraft:overworld")

        def samples(stage: str) -> list[tuple[float, float, float]]:
            out = []
            for line in rig:
                m = re.match(rf"FLIGHT {kind} {stage} t=([0-9.]+) y=([-0-9.]+) vy=([-+0-9.]+) limit=([0-9.]+)", line)
                if m:
                    out.append((float(m.group(2)), float(m.group(3)), float(m.group(4))))
            return out

        ascent = samples("ascent")
        low = [s for s in ascent if s[0] < FLOOR_Y - 30]
        high = [s for s in ascent if s[0] > FLOOR_Y + 20_000]
        check(bool(low) and all(abs(s[2] - 10.0) < 1e-6 for s in low) and all(s[1] <= 11 for s in low),
              f"{label} below the clear-air floor the Helm allows 10 m/s and she climbs no faster",
              f"{len(low)} samples, fastest {max((s[1] for s in low), default=0):.1f}")
        check(bool(high) and max(s[1] for s in high) > 150 and max(s[2] for s in high) == 200.0,
              f"{label} high in clear air she climbs at up to the corridor's 200 m/s, flown by her own Helm",
              f"fastest {max((s[1] for s in ascent), default=0):.1f} m/s, highest sample y={max((s[0] for s in ascent), default=0):.0f}")
        transfer = next((l for l in rig if l.startswith(f"TRANSFER {kind} ascent ")), "")
        seconds = re.search(r"after (\d+)s", transfer)
        check("ended DESTINATION" in transfer and seconds and int(seconds.group(1)) < 900,
              f"{label} the flown ascent reached space by itself in minutes", transfer[len("TRANSFER "):])
        auto = next((l for l in server if f"PLANET-REQUEST request leave-orbit" in l and f" ship {number} by release-height: accepted" in l), "")
        check("by release-height: accepted" in auto, f"{label} the runtime asked for her release at the release height",
              auto[:160])

        aboard("space", "voidcraft:space")
        space_cargo = {d: diamonds(l) for l in rig for d in ("minecraft:overworld", "voidcraft:space")
                       if l.startswith(f"CARGO {kind} space {d} ")}
        check(space_cargo.get("voidcraft:space") == expected and space_cargo.get("minecraft:overworld") == 0,
              f"{label} in space the chest holds its {expected} diamonds exactly once", str(space_cargo))

        request = next((l for l in rig if l.startswith(f"REQUEST {kind} enter-orbit ")), "")
        check("ACCEPTED voidcraft:nav.planet_transition" in request,
              f"{label} enter-orbit was pressed through her Helm station", request[len("REQUEST "):][:140])
        insertion = next((l for l in rig if l.startswith(f"TRANSFER {kind} insertion ")), "")
        check("ended DESTINATION" in insertion, f"{label} she was inserted into upper orbit", insertion[9:])
        inserted = anchors.get("inserted")
        height = inserted[1][1] - 64 if inserted else None
        check(inserted is not None and inserted[0] == "minecraft:overworld" and 23_200 <= height < 46_528,
              f"{label} the insertion put her in upper orbit", f"chart height {height}")
        aboard("inserted", "minecraft:overworld")

        descent = samples("descent")
        clear = [s for s in descent if s[0] > FLOOR_Y + 20_000]
        near = [s for s in descent if s[0] < FLOOR_Y - 30]
        check(bool(clear) and min(s[1] for s in clear) < -150,
              f"{label} in clear air she sinks at up to the corridor's 200 m/s",
              f"fastest {min((s[1] for s in descent), default=0):.1f} m/s")
        check(bool(near) and all(s[1] >= -12.5 and abs(s[2] - 10.0) < 1e-6 for s in near),
              f"{label} below the floor she sinks at the terrain layer's 10 m/s (never faster than 12.5)",
              f"{len(near)} samples, fastest {min((s[1] for s in near), default=0):.1f}")
        touch = next((l for l in rig if l.startswith(f"TOUCHDOWN {kind} ")), "")
        y = re.search(r"y=([-0-9.]+)", touch)
        landed = anchors.get("landed")
        check(y is not None and landed is not None and landed[0] == "minecraft:overworld" and landed[1][1] < 40,
              f"{label} she touched down on the ground by ordinary physics, flown", touch[len("TOUCHDOWN "):])
        aboard("landed", "minecraft:overworld")
        land_cargo = {d: diamonds(l) for l in rig for d in ("minecraft:overworld", "voidcraft:space")
                      if l.startswith(f"CARGO {kind} landed {d} ")}
        check(land_cargo.get("minecraft:overworld") == expected and land_cargo.get("voidcraft:space") == 0,
              f"{label} landed, the chest holds its {expected} diamonds exactly once", str(land_cargo))

        networks = {m.group(1): int(m.group(2)) for l in rig
                    for m in [re.match(rf"POWER {kind} (\S+) networks=(\d+)", l)] if m}
        check(len(networks) == 3 and len(set(networks.values())) == 1 and min(networks.values()) > 0,
              f"{label} her power networks are the same on the ground, in space and landed", str(networks))

        moves = [l for l in native if f"ship=ship#{number} " in l]
        check(len(moves) == 2, f"{label} two crossings, by exactly two native moves", f"{len(moves)} moves")
        proofs = []
        for line in evidence:
            if "engine=DESTINATION storage=DESTINATION" not in line:
                continue
            proofs.append(line)
        # Each ship's two transfers are the transfers whose native move named her, in order.
        mine_ev = []
        for move in moves:
            index = server.index(move)
            nxt = next((l for l in server[index:] if "PLANET-EVIDENCE" in l), "")
            mine_ev.append(nxt)
        blocks = [re.search(r"destinationBlocks=(\d+)", l) for l in mine_ev]
        counts = [int(m.group(1)) for m in blocks if m]
        check(len(mine_ev) == 2 and all("engine=DESTINATION storage=DESTINATION sourceBlocks=0" in l
                                        and "cargo=true roster=true" in l for l in mine_ev)
              and all(re.search(r"generations=\{components=\d+, power=\d+, cargo=\d+\}", l) for l in mine_ev),
              f"{label} each crossing proved one owner, digest-verified components, power and cargo, and the crew",
              " / ".join(l.split("PLANET-EVIDENCE ", 1)[-1][:110] for l in mine_ev))
        check(len(counts) == 2 and counts[0] == counts[1] and 2_000 < counts[0] <= 4_096,
              f"{label} the same hull, block for block, inside the crossing's hull limit", str(counts))
        holds = [l for l in server if f"PLANET-CREW-HOLD ship={number} " in l]
        check(len(holds) == 2 and all("crew=2 settled=true released=true" in l for l in holds),
              f"{label} at each crossing she was held still until both players' clients were back aboard, then let go",
              " / ".join(l.split("PLANET-CREW-HOLD ", 1)[-1] for l in holds))
        lets = [l.split("let go ", 1)[-1] for l in server if f"planet crew hold ship=ship#{number} let go" in l]
        speeds = []
        for line in lets:
            v = re.search(r"velocity=\(\s*([-0-9.E+]+)\s+([-0-9.E+]+)\s+([-0-9.E+]+)\)", line)
            speeds.append(math.sqrt(sum(float(v.group(i)) ** 2 for i in (1, 2, 3))) if v else -1)
        check(len(lets) == 2 and all("restored=true" in l for l in lets) and all(s > 1 for s in speeds),
              f"{label} each time she was let go, the velocity she arrived with was given back",
              " / ".join(f"{s:.1f} m/s" for s in speeds))
        epochs = sorted({v[2] for v in anchors.values()})
        check(len(epochs) >= 3, f"{label} one ship identity, a new epoch at each crossing", str(epochs))

    held_dup = [l for c in clients.values() for l in c if "|DUP|" in l]
    check(not held_dup, "no client ever held one ship twice", f"{len(held_dup)} lines")
    for name, lines in clients.items():
        check(bool(lines) and not any("already loaded ship" in l for l in lines),
              f"{name}'s client logged no duplicate ship create")
        phases = {m.group(1) for l in lines for m in [re.search(r"PLANET-CLIENT .*phase=(\w+)", l)] if m}
        check({"SURVEYING", "PREPARING", "ARRIVED", "RETURNED"} <= phases,
              f"{name}'s client was shown each crossing's progress from the server's records", str(sorted(phases)))
    check(not any("QUARANTINE" in l and "PLANET" in l for l in server), "nothing was quarantined")
    end = next((l for l in rig if l.startswith("SHIPS end ")), "")
    check(all(f"ship#{n}" in end for n in ships.values()), "every Endeavour still stands at the end", end[:200])

    restart = [l for l in rig if l.startswith("RESTART ")]
    if restart:
        listed = next((l for l in restart if l.startswith("RESTART ships ")), "")
        check(all(f"ship#{n}" in listed for n in ships.values()), "after a clean restart every Endeavour is loaded",
              listed[:200])
        for kind, number in ships.items():
            where = next((l for l in restart if l.startswith(f"RESTART where {kind} ")), "")
            check("dim=minecraft:overworld" in where, f"[{kind}] after the restart she is still on the Overworld",
                  where[len("RESTART where "):][:120])
            box = {d: diamonds(l) for l in restart for d in ("minecraft:overworld", "voidcraft:space")
                   if l.startswith(f"RESTART cargo {kind} {d} ")}
            expected = int(re.search(r"diamonds=(\d+)", next((l for l in rig if l.startswith(f"CHEST {kind} ")),
                                                             "diamonds=0")).group(1))
            check(box.get("minecraft:overworld") == expected and box.get("voidcraft:space") == 0,
                  f"[{kind}] after the restart the chest still holds its {expected} diamonds, once", str(box))
    else:
        check(False, "the rig restarted the server and read every Endeavour back")

    for line in costs:
        print("  measured " + line.split("PLANET-COST ", 1)[-1][:200])
    failed = results.count(False)
    print(f"{len(results) - failed}/{len(results)} assertions passed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
