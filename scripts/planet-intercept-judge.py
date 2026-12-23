#!/usr/bin/env python3
"""Judges ADR-0181's live run (scripts/planet-intercept-live.py) from its raw evidence.

It reads <dir>/{rig.txt,server.log,client-PlanetA.log,client-PlanetB.log} and prints PASS/FAIL per assertion. The
rig's lines are the server's own replies, recorded verbatim with the rig's monotonic clock; the server's log gives every
PLANET-INTERCEPT solve and PLANET transfer line, and each client's witness logs where its player was and every
screenshot it took.

  python3 scripts/planet-intercept-judge.py [dir] [--bodies earth,luna,mars] [--refusals]

Exit status is non-zero when any assertion fails or any evidence file is missing.
"""

from __future__ import annotations

import argparse
import math
import re
import sys
from pathlib import Path

DEFAULT = Path(__file__).resolve().parent.parent / "build/reports/runtime/planet-intercept"
SURFACE = {"earth": "minecraft:overworld", "luna": "voidcraft:luna", "mars": "voidcraft:mars"}
CREW_ENVELOPE = 250.0        # m/s: ADR-0079's crew envelope, which INTERCEPT's cruise stays well under
results: list[bool] = []


def check(ok: bool, name: str, detail: str = "") -> bool:
    results.append(bool(ok))
    print((f"{'PASS' if ok else 'FAIL'} {name}" + (f" -- {detail}" if detail else "")).rstrip())
    return bool(ok)


def read(path: Path) -> list[str]:
    if not path.exists():
        check(False, f"evidence file {path.name} exists")
        return []
    return path.read_text(encoding="utf-8", errors="replace").splitlines()


def section(rig: list[str], body: str) -> list[str]:
    """The rig's lines from this body's spawn to the next phase."""
    out, inside = [], False
    for line in rig:
        if line.startswith("PHASE "):
            inside = line == f"PHASE {body}-spawn" or (inside and line.startswith(f"PHASE {body}-"))
        if inside:
            out.append(line)
    return out


def triple(text: str) -> tuple[float, float, float]:
    x, y, z = (float(v) for v in text.split(","))
    return x, y, z


def judge_body(body: str, rig: list[str], server: list[str], clients: dict[str, list[str]], folder: Path) -> None:
    lines = section(rig, body)
    check(bool(lines), f"{body}: the rig ran it")
    if not lines:
        return
    ship = next((m.group(1) for l in lines if (m := re.match(r"SHIP ship#(\d+)", l))), None)
    check(ship is not None, f"{body}: an Endeavour was spawned in space", ship or "")
    ahead = next((l for l in lines if l.startswith("AHEAD ")), "")
    check(" ahead: ship " in ahead, f"{body}: set at rest outside the capture line on the body's track", ahead[6:160])
    request = next((l for l in lines if l.startswith("REQUEST ")), "")
    check("accepted" in request.lower() and "refused" not in request.lower(),
          f"{body}: ENTER ORBIT accepted from the Helm seat", request[8:260])
    key = "sol/earth" if body == "earth" else f"sol/{'earth/' if body == 'luna' else ''}{body}"
    check(f"enter-orbit {key} " in request, f"{body}: the request named {key}, not another body", request[8:200])

    # Every solve the server made for her during the approach.
    solves = [m for l in server if (m := re.search(
        rf"PLANET-INTERCEPT ship={ship} body={re.escape(key)} verdict=(\w+) boundaryM=(-?\d+) closingMps=(-?\d+) "
        rf"relativeMps=(-?\d+) etaS=(-?\d+) accel=([0-9.]+) aim=\S+ flying=(\w+) at=(\S+) speedMps=([0-9.]+) "
        rf"bodyAt=(\S+)", l))]
    check(len(solves) >= 5, f"{body}: the interception was re-solved as the body moved", f"{len(solves)} solves")
    if not solves:
        return
    accel = max(float(m.group(6)) for m in solves)
    check(accel > 0.05, f"{body}: solved against her own thrust", f"capability up to {accel:.2f} m/s^2")
    flying = sum(1 for m in solves if m.group(7) == "true")
    check(flying >= len(solves) // 2, f"{body}: the autopilot flew the solved aim", f"{flying}/{len(solves)} flying")
    speeds = [float(m.group(9)) for m in solves]
    check(max(speeds) > 5.0, f"{body}: she accelerated from rest on her engines", f"peak {max(speeds):.1f} m/s")
    check(max(speeds) <= CREW_ENVELOPE, f"{body}: never beyond the crew envelope", f"peak {max(speeds):.1f} m/s")
    start, end = triple(solves[0].group(8)), triple(solves[-1].group(8))
    travelled = math.dist(start, end)
    check(travelled > 200.0, f"{body}: she travelled under her own power", f"{travelled:.0f} m between solves")
    body_moved = math.dist(triple(solves[0].group(10)), triple(solves[-1].group(10)))
    check(body_moved > travelled, f"{body}: the body moved further than she did (it came to her)",
          f"body {body_moved:.0f} m, ship {travelled:.0f} m")
    boundaries = [int(m.group(2)) for m in solves]
    check(min(boundaries) < boundaries[0], f"{body}: the capture line closed on her",
          f"{boundaries[0]} m -> {min(boundaries)} m")

    # No artificial movement: between samples she never moved faster than she was flying.
    wheres = [(float(m.group(5)), triple(m.group(4)), m.group(3)) for l in lines if (m := re.match(
        r"WHERE \S+ ship=(\d+) epoch=(\d+) dim=(\S+) at=(\S+) t=([0-9.]+)", l))]
    space = [w for w in wheres if w[2] == "voidcraft:space"]
    jumps = []
    for (t0, p0, _), (t1, p1, _) in zip(space, space[1:]):
        if t1 > t0:
            jumps.append(math.dist(p0, p1) / (t1 - t0))
    worst = max(jumps, default=0.0)
    check(len(space) >= 3 and worst <= CREW_ENVELOPE, f"{body}: no instantaneous relocation in space",
          f"{len(space)} samples, fastest {worst:.1f} m/s between them")

    # Power: her network served her engines all through the approach. Voidcraft's power model charges an operational
    # actuator a fixed draw (Issue #271) whether or not it fires, so the burn does not change the figure; what is
    # asserted is that generation and the allocation to her consumers held from the request to the crossing.
    start = next((i for i, l in enumerate(server) if f"INTERCEPTRIG {body}-request" in l), None)
    stop = next((i for i, l in enumerate(server) if start is not None and i > start
                 and re.search(r"DESCEND ended|PLANET-INTERCEPT .* ended", l)), len(server))
    nets = [m for l in server[start or 0:stop] if (m := re.search(r"power-net#\d+:.*gen=(\d+):.*alloc=g(\d+)/c(\d+)/", l))]
    served = [m for m in nets if int(m.group(1)) > 0 and int(m.group(3)) > 0]
    check(start is not None and len(nets) >= 2 and len(served) == len(nets),
          f"{body}: her engines were served by her power network throughout the approach",
          f"{len(served)}/{len(nets)} reads with generation and consumers served"
          + (f", e.g. gen={nets[0].group(1)} W, {nets[0].group(3)} W of {nets[0].group(2)} W allocated" if nets else ""))

    # The crossing: made by the capture boundary, not by a timer, and only once.
    end_line = next((l for l in lines if l.startswith(f"END {body}-approach")), "")
    check("DESCEND ended DESTINATION" in end_line, f"{body}: the handoff completed", end_line[4:200])
    arrived = next((w for w in wheres if w[2] != "voidcraft:space"), None)
    check(arrived is not None and arrived[2] == SURFACE[body], f"{body}: she arrived in {SURFACE[body]}",
          arrived[2] if arrived else "never left space")
    # Moved inside the capture line (not before it), from where she was: her arrival chart height is under the
    # capture height, and above the low-orbit line, by no more than the body's sweep in the transfer's own time.
    radius = next((float(m.group(1)) for l in server if (m := re.search(
        rf"autobind: {'Earth' if body == 'earth' else body} bound: revision \d+, half-extent (\d+) m", l))), 0.0)
    capture = 46_400 * radius / 145_000
    low = 23_200 * radius / 145_000
    cost = next((m for l in server if (m := re.search(r"PLANET-COST transfer=\d+ direction=DESCEND "
                                                    r"outcome=DESTINATION admitToInvokeTicks=(\d+)", l))), None)
    height = arrived[1][1] - 64 if arrived else -1.0
    check(low < height <= capture, f"{body}: handed over inside the capture line, from her own pose",
          f"chart height {height:.0f} m against a capture line at {capture:.0f} m"
          + (f", {cost.group(1)} ticks from admission to the native move" if cost else ""))
    moves = [l for l in server if "planet native transfer ship=ship#" + str(ship) + " " in l]
    check(len(moves) == 1, f"{body}: one native move", f"{len(moves)} logged")
    crew = next((l for l in lines if l.startswith(f"CREW {body}-arrived")), "")
    check(f"dim={SURFACE[body]}" in crew, f"{body}: her crew arrived with her", crew[5:200])
    before = next((l for l in lines if l.startswith(f"INVENTORY {body}-before")), "x")
    after = next((l for l in lines if l.startswith(f"INVENTORY {body}-after")), "y")
    check(before.split(" ", 3)[-1] == after.split(" ", 3)[-1], f"{body}: her crew's inventory unchanged",
          after.split(" ", 3)[-1][:120])

    # Real clients: the crew's client was taken to the surface world, and both took pictures of the approach.
    a = clients.get("PlanetA", [])
    check(any(f"dim={SURFACE[body]}" in l for l in a), f"{body}: PlanetA's client is in {SURFACE[body]}")
    for name, log in clients.items():
        shots = [l for l in log if f"PLANETCLIENT shot {body}-" in l]
        files = list((folder / "shots").glob(f"{body}-{name[-1]}-*.png"))
        check(len(shots) >= 2 and len(files) >= 2, f"{body}: {name}'s client photographed the approach",
              f"{len(shots)} shots logged, {len(files)} files")


def judge_refusals(rig: list[str], server: list[str]) -> None:
    incapable = next((l for l in rig if l.startswith("REQUEST incapable")), "")
    check("INCAPABLE" in incapable, "a hull with no engines is refused INCAPABLE", incapable[18:260])
    plate = next((l for l in rig if l.startswith("PLATE ")), "")
    check("thruster components=0" in plate, "the refused hull really had no thrusters", plate)
    after = next((l for l in rig if l.startswith("WHERE incapable-after")), "")
    check("dim=voidcraft:space" in after, "the refused hull stayed in space", after[6:120])
    scorched = next((l for l in rig if l.startswith("REQUEST scorched")), "")
    heat = next((l for l in rig if l.startswith("HEAT scorched")), "")
    power = next((l for l in rig if l.startswith("POWER scorched")), "")
    strikes = re.search(r"strikes=(\d+)", heat)
    check(strikes is not None and int(strikes.group(1)) > 0, "the Sun's heat struck a hull parked beside it", heat)
    check("gen=0:" in power, "her generation was lost to it", power[15:160])
    check("INCAPABLE" in scorched, "and her entry was refused INCAPABLE", scorched[17:260])
    damage = next((l for l in rig if l.startswith("REQUEST damage")), "")
    check("accepted" in damage.lower(), "the damaged-hull case started an approach", damage[15:200])
    destroyed = next((l for l in rig if l.startswith("DAMAGE damage-approach ship=")), "")
    count = re.search(r"destroyed=(\d+)", destroyed)
    check(count is not None and int(count.group(1)) > 0, "her engines were destroyed mid-approach", destroyed[7:160])
    end = next((l for l in rig if l.startswith("END damage-approach")), "")
    check("INCAPABLE" in end or "NO_THRUST" in end.upper() or "ended" in end and "DESTINATION" not in end,
          "the approach ended by name when she lost her engines", end[4:260])
    left = next((l for l in rig if l.startswith("WHERE damage-after")), "")
    check("dim=voidcraft:space" in left, "the crippled hull was not carried into orbit", left[6:120])


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("dir", nargs="?", default=str(DEFAULT))
    parser.add_argument("--bodies", default="earth,luna,mars")
    parser.add_argument("--refusals", action="store_true")
    args = parser.parse_args()
    folder = Path(args.dir)
    rig = read(folder / "rig.txt")
    server = read(folder / "server.log")
    clients = {name: read(folder / f"client-{name}.log") for name in ("PlanetA", "PlanetB")}
    for body in [b for b in args.bodies.split(",") if b]:
        judge_body(body, rig, server, clients, folder)
    if args.refusals:
        judge_refusals(rig, server)
    failed = results.count(False)
    print(f"{len(results) - failed}/{len(results)} passed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
