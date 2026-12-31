#!/usr/bin/env python3
"""ADR-0170 Amendment 1's live acceptance: all three Endeavours to space and back, flown, with two real clients.

A dedicated server (developer flag on, for the spawn and the server-seat Helm only) and TWO real clients under Xvfb
(PlanetA on :86, PlanetB on :85). Earth binds itself. For each of the Endeavour, Endeavour 2 and Endeavour 3, spawned
on the Overworld's ground with `ship spawn`:

  1. a chest of a known count is set in an empty cell of her bridge, and both players are put aboard on her bridge;
  2. the ASCENT is flown at full power (ADR-0064 Amendment 1, the Endeavours' fit-out): the Helm's lever at 100% and
     Up held through a server seat (`voidcraftdev helm`, the stick a console key holds), to the release height, where the runtime asks
     for her release by itself (`release-height`) and she crosses into space by one native move. No fixture moves her;
  3. in space, `planet request <ship> enter-orbit` (the server seat at her Helm submitting
     voidcraft:nav.planet_transition, the command a seated pilot's `/helm orbit enter` submits) inserts her into upper
     orbit by one native move;
  4. the DESCENT is flown in Fine Hover (full power's Down is a free fall): Down held from 44 km on the clear-air
     corridor to terrain contact, then All Stop.

A spawned ship is a developer fixture its spawn run removes when the server stops, so persistence is not read back
after a clean restart here: `--faults` kills an Endeavour mid-crossing with SIGKILL and judges what the next boot
recovers from disk.

Every stage records where she is, how fast she climbs or sinks and what the Helm allows (`inspect flight` line 1a's
climbLimit and line 9's velocity), where both players are, both players' inventories, the chest's contents in each
dimension, and her power networks. scripts/endeavour-planet-judge.py decides every assertion from the server's own
replies and log and the clients' witness lines. Evidence goes to build/reports/runtime/endeavour-planet/.

  python3 scripts/endeavour-planet-smoke.py [--ships endeavour,endeavour2,endeavour3]

Run nothing else under Gradle meanwhile: the client witness is copied into the source tree for the run and removed on
exit.
Since ADR-0181 (2026-12-23) ENTER ORBIT no longer inserts a hull: it flies an interception and the body's capture line
must reach her. The insertion steps of this script (`each Endeavour's insertion`) were written for insertion and have not been re-run against
it; `scripts/planet-intercept-live.py` is the live acceptance of orbit entry. The other steps are unchanged.
"""

from __future__ import annotations

import argparse
import importlib.util
import math
import re
import shutil
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from planet_live import RUN, ROOT, Server, free_port  # noqa: E402

_spec = importlib.util.spec_from_file_location("planet_smoke", Path(__file__).resolve().parent
                                               / "planet-transition-smoke.py")
smoke = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(smoke)

REPORT = ROOT / "build/reports/runtime/endeavour-planet"
smoke.REPORT = REPORT  # the witness, clients and record() write here
record = smoke.record
OVERWORLD = "minecraft:overworld"
SPACE = "voidcraft:space"
ENDED = r"PLANET planet transfer (\d+) (DESCEND|ASCEND) ended (\w+)"
KINDS = {"endeavour": ("Endeavour", 13), "endeavour2": ("Endeavour 2", 21), "endeavour3": ("Endeavour 3", 34)}
# Blueprint cells on her bridge deck (floor y = 1): consoles stand at y = 2 along x = -5..5, z = 11..16.
BRIDGE = [(0, 2, 14), (1, 2, 14), (-1, 2, 14), (0, 2, 15), (1, 2, 13), (-1, 2, 13), (3, 2, 14), (-3, 2, 14),
          (0, 2, 10), (1, 2, 10), (-1, 2, 10), (3, 2, 10), (-3, 2, 10)]
WORLD_ANCHOR = r"at WorldPoint\[x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\]"


class Ship:
    def __init__(self, kind: str, number: str, origin: tuple[int, int, int]):
        self.kind, self.number, self.origin = kind, number, origin
        self.name, self.diamonds = KINDS[kind]
        self.model = (0.0, 0.0, 0.0)
        self.world = (0.0, 0.0, 0.0)
        self.chest = None
        self.landed = None
        self.stands: list[tuple[float, float, float]] = []

    def yard(self, cell: tuple[int, int, int]) -> tuple[int, int, int]:
        """A blueprint cell in her shipyard, from the pose she was spawned in (unrotated, as the spawn builds)."""
        return tuple(math.floor(self.model[i] + self.origin[i] + cell[i] + 0.5 - self.world[i]) for i in range(3))

    def local(self, cell: tuple[int, int, int]) -> tuple[float, float, float]:
        """A blueprint cell's floor centre as a ship-local offset from her model anchor (for `planet board`)."""
        yard = self.yard(cell)
        return (yard[0] + 0.5 - self.model[0], yard[1] - self.model[1], yard[2] + 0.5 - self.model[2])


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--ships", default="endeavour,endeavour2,endeavour3")
    parser.add_argument("--stage-timeout", type=float, default=1200)
    parser.add_argument("--faults", nargs="?", const=",".join(FAULT_POINTS), default=None,
                        help="headless: SIGKILL an Endeavour at each of these stages (default: six) instead")
    parser.add_argument("--fault-ship", default="endeavour2")
    args = parser.parse_args()
    kinds = [k for k in args.ships.split(",") if k]
    if args.faults is not None:
        REPORT.mkdir(parents=True, exist_ok=True)
        (REPORT / "faults.log").unlink(missing_ok=True)
        (REPORT / "faults-rig.txt").unlink(missing_ok=True)
        global record

        def fault_record(line: str) -> None:
            with (REPORT / "faults-rig.txt").open("a", encoding="utf-8") as handle:
                handle.write(line + "\n")
            print(line, flush=True)
        record = fault_record
        return faults(args.fault_ship, [p for p in args.faults.split(",") if p])
    shutil.rmtree(REPORT, ignore_errors=True)
    REPORT.mkdir(parents=True, exist_ok=True)
    port = free_port()
    server = Server("voidcraft-endeavour-planet", REPORT / "server.log", port)
    server.write_properties(fresh=True)
    for name in ("PlanetA", "PlanetB"):
        shutil.rmtree(RUN / f"planet-{name}", ignore_errors=True)
    a, b = smoke.Client("PlanetA", ":86", port), smoke.Client("PlanetB", ":85", port)
    players = ("PlanetA", "PlanetB")

    def reply(command: str, pattern: str, timeout: float = 20):
        return server.ask(command, pattern, timeout)

    def say(text: str) -> None:
        server.send(f"say ENDEAVOURRIG {text}")
        record(f"PHASE {text}")

    def where(ship: Ship, label: str) -> tuple[str, tuple[float, float, float] | None]:
        found = reply("voidcraftdev planet where " + ship.number, r"ship \d+ epoch (\d+) in ([a-z_:]+) " + WORLD_ANCHOR)
        if not found:
            record(f"WHERE {ship.kind} {label} unreadable")
            return "", None
        at = tuple(float(found.group(i)) for i in (3, 4, 5))
        record(f"WHERE {ship.kind} {label} epoch={found.group(1)} dim={found.group(2)} at={at[0]:.1f},{at[1]:.1f},"
               f"{at[2]:.1f}")
        return found.group(2), at

    def flight(ship: Ship, label: str) -> None:
        mark = server.mark()
        server.send("voidcraftdev inspect flight " + ship.number)
        time.sleep(2.5)
        nav = pose = ""
        for line in server.lines[mark:mark + 40]:
            if "1a nav:" in line:
                nav = line.split("1a nav: ", 1)[1]
            if " 9 pose:" in line:
                pose = line.split("9 pose: ", 1)[1]
        limit = re.search(r"climbLimit=([0-9.]+)m/s", nav)
        vy = re.search(r"\| v \(([-+0-9.]+), ([-+0-9.]+), ([-+0-9.]+)\) m/s", pose)
        at = re.search(r"at \(([-0-9.]+), ([-0-9.]+), ([-0-9.]+)\)", pose)
        mode = re.search(r"vertical=(\w+)", nav)
        record(f"FLIGHT {ship.kind} {label} mode={mode.group(1) if mode else '?'} t={time.monotonic():.1f} "
               f"y={at.group(2) if at else '?'} "
               f"vy={vy.group(2) if vy else '?'} limit={limit.group(1) if limit else '?'} "
               f"env={re.search(r'env=(\w+)', nav).group(1) if 'env=' in nav else '?'}")

    def settle(ship: Ship, label: str, timeout: float = 60) -> None:
        """All Stop and wait for her to come to rest, so a crew check reads her and her crew at one moment."""
        reply(f"voidcraftdev helm {ship.number} stop", r".*")
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            mark = server.mark()
            server.send("voidcraftdev inspect flight " + ship.number)
            time.sleep(2.5)
            pose = next((l for l in server.lines[mark:mark + 40] if " 9 pose:" in l), "")
            v = re.search(r"\| v \(([-+0-9.]+), ([-+0-9.]+), ([-+0-9.]+)\) m/s", pose)
            speed = math.sqrt(sum(float(v.group(i)) ** 2 for i in (1, 2, 3))) if v else None
            if speed is not None and speed < 1.0:
                record(f"REST {ship.kind} {label} speed={speed:.2f}")
                return
            time.sleep(3)
        record(f"REST {ship.kind} {label} not reached")

    def crew(ship: Ship, label: str) -> None:
        mark = server.mark()
        server.send("voidcraftdev gravity")
        time.sleep(2)
        for line in server.lines[mark:mark + 12]:
            m = re.search(r"  (PlanetA|PlanetB): held=(\S+) settled=(\S+)", line)
            if m:
                record(f"FIELD {ship.kind} {label} {m.group(1)} held={m.group(2)} settled={m.group(3)}")
        for name in players:
            dims = []
            for dim in (OVERWORLD, SPACE):
                test = reply(f"execute in {dim} if entity @a[name={name},distance=0..]",
                             r"Test passed|Test failed", 8)
                if test and "passed" in test.group(0):
                    dims.append(dim)
            pos = reply(f"data get entity {name} Pos", r"has the following entity data: \[([-0-9.]+)d, ([-0-9.]+)d, "
                                                      r"([-0-9.]+)d\]|No entity", 8)
            text = f"{pos.group(1)},{pos.group(2)},{pos.group(3)}" if pos and pos.group(1) else "none"
            record(f"CREW {ship.kind} {label} {name} dim={','.join(dims) or 'none'} pos={text}")

    def inventory(label: str) -> None:
        for name in players:
            found = reply(f"data get entity {name} Inventory", r"has the following entity data: (.*)|No entity", 10)
            record(f"INVENTORY {label} {name} {found.group(1)[:400] if found and found.group(1) else 'none'}")

    def cargo(ship: Ship, label: str) -> None:
        x, y, z = ship.chest
        for dim in (OVERWORLD, SPACE):
            found = reply(f"execute in {dim} run data get block {x} {y} {z} Items",
                          r"has the following block data: (.*)|is not a block entity|not loaded|Cannot|Could not", 10)
            record(f"CARGO {ship.kind} {label} {dim} {found.group(0)[:240] if found else 'no reply'}")

    def power(ship: Ship, label: str) -> None:
        mark = server.mark()
        server.send("voidcraftdev inspect power " + ship.number)
        time.sleep(3)
        lines = [l.split("] ", 2)[-1] for l in server.lines[mark:mark + 60] if "network" in l.lower()]
        record(f"POWER {ship.kind} {label} networks={len(lines)} " + " || ".join(lines[:3])[:600])

    def board(ship: Ship) -> None:
        for name, stand in zip(players, ship.stands):
            # Survival first: spectator or a flying creative player is not held to a hull.
            server.send(f"gamemode survival {name}")
            server.send(f"gamemode creative {name}")
            found = reply(f"voidcraftdev planet board {ship.number} {name} {stand[0]:.2f} {stand[1] + 0.05:.2f} "
                          f"{stand[2]:.2f}", r"boarded .*|planet: .*", 20)
            record(f"BOARD {ship.kind} {name} {found.group(0) if found else 'no reply'}")
        time.sleep(4)

    def ended(mark: int, direction: str, timeout: float):
        return server.wait(rf"PLANET planet transfer \d+ {direction} ended \w+|QUARANTINE|could not be contained",
                           timeout, mark)

    with smoke.Witness():
        try:
            server.start()
            if not server.wait(r"For help, type|VOIDCRAFT_PLANET_STARTUP_REFUSED", 1500):
                record("FAIL server did not boot")
                return 2
            for _ in range(40):
                bound = reply("vcadmin planet status", r"Earth bound: revision \d+", 6)
                if bound:
                    record("AUTOBIND " + bound.group(0))
                    break
                time.sleep(3)

            ships: list[Ship] = []
            for i, kind in enumerate(kinds):
                x = i * 400
                reply(f"forceload add {x - 48} -16 {x + 48} 112", r"Marked|already", 60)
                time.sleep(3)
                mark = server.mark()
                server.send(f"voidcraftdev ship spawn {kind} {x} -60 0")
                built = server.wait(r"spawned as ship#(\d+) at cell\((-?\d+), (-?\d+), (-?\d+)\).*|refus.*", 1200,
                                    mark)
                if not built or not built.group(1):
                    record(f"FAIL spawn {kind}: {built.group(0) if built else 'timeout'}")
                    return 2
                ship = Ship(kind, built.group(1), tuple(int(built.group(i)) for i in (2, 3, 4)))
                time.sleep(8)
                frame = reply("voidcraftdev inspect ship " + ship.number,
                              r"modelAnchor=ModelPoint\[x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\], "
                              r"worldAnchor=WorldPoint\[x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\]", 30)
                ship.model = tuple(float(frame.group(i)) for i in (1, 2, 3))
                ship.world = tuple(float(frame.group(i)) for i in (4, 5, 6))
                record(f"SHIP {kind} ship#{ship.number} name={ship.name} origin={ship.origin} model={ship.model} "
                       f"world={ship.world}")
                # A chest in the first empty bridge cell, then two standing cells (air at feet and head, deck below).
                for cell in BRIDGE:
                    yx, yy, yz = ship.yard(cell)
                    feet = reply(f"execute in {OVERWORLD} if block {yx} {yy} {yz} minecraft:air", r"Test \w+", 8)
                    head = reply(f"execute in {OVERWORLD} if block {yx} {yy + 1} {yz} minecraft:air", r"Test \w+", 8)
                    floor = reply(f"execute in {OVERWORLD} unless block {yx} {yy - 1} {yz} minecraft:air",
                                  r"Test \w+", 8)
                    if not (feet and "passed" in feet.group(0) and head and "passed" in head.group(0)):
                        continue
                    if ship.chest is None:
                        server.send(f"execute in {OVERWORLD} run setblock {yx} {yy} {yz} minecraft:chest"
                                    + "{Items:[{Slot:3b,id:\"minecraft:diamond\",Count:" + str(ship.diamonds) + "b}]}")
                        ship.chest = (yx, yy, yz)
                        record(f"CHEST {kind} cell={cell} yard={ship.chest} diamonds={ship.diamonds}")
                    elif floor and "passed" in floor.group(0) and len(ship.stands) < 2:
                        ship.stands.append(ship.local(cell))
                        record(f"STAND {kind} cell={cell} local={ship.stands[-1]}")
                if ship.chest is None or len(ship.stands) < 2:
                    record(f"FAIL {kind}: no empty bridge cells for the chest and two players")
                    return 2
                ships.append(ship)

            for client in (a, b):
                client.start()
                if not smoke.joined(server, client.name, 900):
                    record(f"FAIL client {client.name} did not join")
                    return 2
            time.sleep(20)
            gifts = {"PlanetA": "minecraft:emerald 7", "PlanetB": "minecraft:gold_ingot 5"}
            for name, gift in gifts.items():
                server.send(f"gamemode creative {name}")
                server.send(f"clear {name}")
                server.send(f"give {name} {gift}")
            time.sleep(3)
            inventory("start")

            for ship in ships:
                say(f"{ship.kind}-board")
                where(ship, "ground")
                cargo(ship, "ground")
                power(ship, "ground")
                board(ship)
                crew(ship, "ground")

                # ---- the ascent, flown -----------------------------------------------------------------------------
                say(f"{ship.kind}-ascent")
                mark = server.mark()
                record("HELM " + str((reply(f"voidcraftdev helm {ship.number} throttle 100", r".*throttle.*|.*refus.*")
                                      or re.match("x", "x")).group(0))[:200])
                record("HELM " + str((reply(f"voidcraftdev helm {ship.number} vertical full", r".*")
                                      or re.match("x", "x")).group(0))[:200])
                record("HELM " + str((reply(f"voidcraftdev helm {ship.number} up", r".*") or re.match("x", "x"))
                                     .group(0))[:200])
                started = time.monotonic()
                done = None
                while time.monotonic() - started < args.stage_timeout:
                    flight(ship, "ascent")
                    done = ended(mark, "ASCEND", 0.1)
                    if done:
                        break
                    if int(time.monotonic() - started) % 60 < 10:
                        crew(ship, "ascent")  # under way: the FIELD lines decide, positions are read in turn
                    time.sleep(6)
                if not done:
                    done = ended(mark, "ASCEND", 5)
                record(f"TRANSFER {ship.kind} ascent {done.group(0) if done else 'TIMEOUT'} "
                       f"after {time.monotonic() - started:.0f}s")
                auto = server.wait(rf"PLANET-REQUEST request leave-orbit \S+ ship {ship.number} by release-height: (.*)",
                                   1, mark)
                record(f"AUTO {ship.kind} {auto.group(0) if auto else 'none'}")
                if not done or "ended DESTINATION" not in done.group(0):
                    record(f"FAIL {ship.kind} did not reach space")
                    return 2
                # Earth moves about 7.8 km/s through space and a released hull does not carry that (ADR-0163 D4), so
                # she is out of the 290 km rendezvous range within a minute: check her quickly, then ask at once.
                # Under way the crew are judged by her field (FIELD), not by positions read one after another.
                time.sleep(8)
                flight(ship, "space")
                where(ship, "space")
                crew(ship, "space")
                cargo(ship, "space")
                power(ship, "space")
                inventory(f"{ship.kind}-space")

                # ---- orbital insertion, requested through her Helm ------------------------------------------------
                say(f"{ship.kind}-insertion")
                mark = server.mark()
                submitted = reply(f"voidcraftdev planet request {ship.number} enter-orbit",
                                  r"ACCEPTED .*|refused.*|planet: .*", 20)
                record(f"REQUEST {ship.kind} enter-orbit {submitted.group(0)[:200] if submitted else 'no reply'}")
                done = ended(mark, "DESCEND", 300)
                record(f"TRANSFER {ship.kind} insertion {done.group(0) if done else 'TIMEOUT'}")
                if not done or "ended DESTINATION" not in done.group(0):
                    record(f"FAIL {ship.kind} was not inserted")
                    return 2
                time.sleep(8)
                flight(ship, "inserted")
                settle(ship, "inserted")
                where(ship, "inserted")
                crew(ship, "inserted")
                cargo(ship, "inserted")

                # ---- the descent, flown ---------------------------------------------------------------------------
                # Full power's Down is a free fall (ADR-0064 Amendment 1): the descent is flown in Fine Hover, whose
                # clear-air corridor brings her down from 44 km and lands her at 10 m/s (ADR-0170 Amendment 1).
                say(f"{ship.kind}-descent")
                record("HELM " + str((reply(f"voidcraftdev helm {ship.number} vertical fine", r".*")
                                      or re.match("x", "x")).group(0))[:200])
                reply(f"voidcraftdev helm {ship.number} down", r".*")
                started = time.monotonic()
                last, still = None, 0
                while time.monotonic() - started < args.stage_timeout:
                    flight(ship, "descent")
                    dim, at = where(ship, "descent")
                    if at and last and abs(at[1] - last) < 0.3 and at[1] < 40:
                        still += 1
                        if still >= 2:
                            break
                    else:
                        still = 0
                    last = at[1] if at else last
                    if int(time.monotonic() - started) % 60 < 10:
                        crew(ship, "descent")
                    time.sleep(6)
                record(f"TOUCHDOWN {ship.kind} y={last} after {time.monotonic() - started:.0f}s")
                settle(ship, "landed")
                _, ship.landed = where(ship, "landed")
                flight(ship, "landed")
                crew(ship, "landed")
                cargo(ship, "landed")
                inventory(f"{ship.kind}-landed")
                power(ship, "landed")
                for name in players:
                    server.send(f"gamemode spectator {name}")
                    server.send(f"execute in {OVERWORLD} run tp {name} {int(ship.origin[0])} 20 -40")
                time.sleep(4)

            say("end")
            count = reply("voidcraftdev ship list", r"active ships: (.*)", 20)
            record(f"SHIPS end {count.group(1) if count else 'none'}")
            mark = server.mark()
            server.send("vcadmin planet status")
            time.sleep(4)
            for line in server.lines[mark:mark + 40]:
                record("STATUS " + line.split("] ", 2)[-1][:300])
            say("done")
            time.sleep(5)
        finally:
            for client in (a, b):
                client.stop()
            record(f"server exit {server.stop()}")

    return 0


FAULT_POINTS = ["PREPARING", "INTENT_DURABLE", "INVOKING", "RECONCILING", "DESTINATION_READY", "SAVED"]


def faults(kind: str, points: list[str]) -> int:
    """Headless: an Endeavour killed with SIGKILL at each durable stage of a production crossing, and recovered."""
    world = "voidcraft-endeavour-faults"
    log = REPORT / "faults.log"
    server = Server(world, log, free_port())
    server.write_properties(fresh=True)
    server.start()
    if not server.wait(r"For help, type", 1500):
        record("FAULTRIG did not boot")
        return 2
    server.ask("forceload add -48 -16 48 112", r"Marked|already", 60)
    time.sleep(3)
    mark = server.mark()
    server.send(f"voidcraftdev ship spawn {kind} 0 -60 0")
    built = server.wait(r"spawned as ship#(\d+) at cell\((-?\d+), (-?\d+), (-?\d+)\)", 1200, mark)
    if not built:
        record("FAULTRIG spawn failed")
        return 2
    ship = Ship(kind, built.group(1), tuple(int(built.group(i)) for i in (2, 3, 4)))
    time.sleep(8)
    frame = server.ask("voidcraftdev inspect ship " + ship.number,
                       r"modelAnchor=ModelPoint\[x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\], "
                       r"worldAnchor=WorldPoint\[x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\]", 30)
    ship.model = tuple(float(frame.group(i)) for i in (1, 2, 3))
    ship.world = tuple(float(frame.group(i)) for i in (4, 5, 6))
    yx, yy, yz = ship.yard(BRIDGE[0])
    server.send(f"execute in {OVERWORLD} run setblock {yx} {yy} {yz} minecraft:chest"
                + "{Items:[{Slot:3b,id:\"minecraft:diamond\",Count:" + str(ship.diamonds) + "b}]}")
    ship.chest = (yx, yy, yz)
    record(f"FAULTRIG ship {kind} ship#{ship.number} chest={ship.chest} diamonds={ship.diamonds}")
    server.ask("save-all flush", r"Saved the game", 60)
    # Killed, not stopped: a clean stop gives a spawned ship back with the rest of her spawn's resources.
    server.kill()
    record("FAULTRIG server killed after a flushed save, so the spawned hull stays a saved ship")
    mx, mz = int(ship.model[0]), int(ship.model[2])
    yard = f"forceload add {mx - 40} {mz - 40} {mx + 40} {mz + 40}"

    def hold_yard(s: Server) -> None:
        # Valkyrien Skies loads a ship while her own shipyard chunks are loaded (ADR-0163's fault matrix does this).
        for dim in (OVERWORLD, SPACE):
            s.ask(f"execute in {dim} run {yard}", r"Marked|already|loaded", 30)
        time.sleep(15)

    def census(s: Server, label: str) -> None:
        at = s.ask("voidcraftdev planet where " + ship.number, r"ship \d+ epoch (\d+) in ([a-z_:]+) " + WORLD_ANCHOR, 20)
        record(f"FAULT {label} where " + (f"dim={at.group(2)} y={at.group(4)}" if at else "unreadable"))
        for dim in (OVERWORLD, SPACE):
            box = s.ask(f"execute in {dim} run data get block {yx} {yy} {yz} Items",
                        r"has the following block data: (.*)|is not a block entity|not loaded|Cannot|Could not", 10)
            record(f"FAULT {label} cargo {dim} {box.group(0)[:240] if box else 'no reply'}")
        listed = s.ask("voidcraftdev ship list", r"active ships: (.*)", 20)
        record(f"FAULT {label} ships {listed.group(1) if listed else 'none'}")

    for point in points:
        port = free_port()
        faulted = Server(world, log, port, ["-Dvoidcraft.planet.faultPause=" + point])
        faulted.write_properties(fresh=False)
        faulted.start()
        if not faulted.wait(r"For help, type|VOIDCRAFT_PLANET_STARTUP_REFUSED", 1500) \
                or faulted.wait(r"VOIDCRAFT_PLANET_STARTUP_REFUSED", 1):
            record(f"FAULT {point} world refused to start before the run")
            faulted.kill()
            break
        hold_yard(faulted)
        at = faulted.ask("voidcraftdev planet where " + ship.number, r"ship \d+ epoch \d+ in ([a-z_:]+)", 20)
        dim = at.group(1) if at else ""
        faulted.ask("save-all flush", r"Saved the game", 60)
        mark = faulted.mark()
        if dim == SPACE:
            faulted.ask(f"voidcraftdev planet request {ship.number} enter-orbit", r"ACCEPTED .*|refused.*", 20)
        else:
            # Above the release height: the production runtime asks for her release by itself on its next sweep.
            # (Parked below it climbing, a freshly booted Helm's altitude hold could brake her short of it.)
            faulted.ask(f"voidcraftdev planet park {ship.number} POS_Y 0 0 46560 0 0 0", r"parked ship .*|planet: .*", 20)
        reached = faulted.wait(r"PLANET-FAULT-POINT (\w+)", 180, mark)
        record(f"FAULT {point} from={dim} reached={reached.group(1) if reached else 'NO'}")
        faulted.kill()
        record(f"FAULT {point} killed with SIGKILL")
        recovered = Server(world, log, port)
        recovered.write_properties(fresh=False)
        recovered.start()
        recovered.wait(r"For help, type|VOIDCRAFT_PLANET_STARTUP_REFUSED", 1500)
        settled = recovered.wait(ENDED + r"|QUARANTINE|could not be contained|stopping the server", 300)
        record(f"FAULT {point} recovery={settled.group(0) if settled else 'none'}")
        if not recovered.alive() or recovered.wait(r"stopping the server with every file kept", 5):
            record(f"FAULT {point} server stopped itself")
            break
        hold_yard(recovered)
        census(recovered, point)
        at = recovered.ask("voidcraftdev planet where " + ship.number, r"ship \d+ epoch \d+ in ([a-z_:]+) "
                           + WORLD_ANCHOR, 20)
        if at and at.group(1) == OVERWORLD and float(at.group(3)) > 200:
            # Proved high in the Overworld with nobody at her Helm she would fall 46 km into the ground before the
            # next point (as #39's fault matrix found): set her down first, by the fixture.
            recovered.ask(f"voidcraftdev planet park {ship.number} POS_Y 0 0 80", r"parked ship .*|planet: .*", 20)
            time.sleep(25)
            record(f"FAULT {point} landed her before the next point")
        recovered.ask("save-all flush", r"Saved the game", 60)
        recovered.kill()
        record(f"FAULT {point} server killed after a flushed save")
    return 0


if __name__ == "__main__":
    sys.exit(main())
