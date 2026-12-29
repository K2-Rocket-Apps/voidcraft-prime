#!/usr/bin/env python3
"""ADR-0181's live acceptance: a physically flown orbit entry at Earth, Luna and Mars, with two real clients.

A dedicated server (developer flag on, for the spawn, the rig placement and the server-seat Helm) and TWO real clients
under Xvfb: PlanetA (the crew, aboard) on :86 and PlanetB (a spectator chase camera) on :85. Earth binds itself; Luna
and Mars are bound with `planet bind`. For each body:

  1. an Endeavour is spawned in voidcraft:space and set at rest by `planet ahead` where the body's centre will be in
     `--lead` seconds, a few kilometres OUTSIDE its capture line, sideways. Left alone the body passes her by;
  2. PlanetA is boarded on her bridge; `planet request <ship> enter-orbit` (the server seat at her Helm submitting
     voidcraft:nav.planet_transition, what a seated pilot's `/helm orbit enter` submits) is accepted and engages the
     INTERCEPT autopilot;
  3. every few seconds the rig records where she is (`planet where`), how fast she moves (`inspect flight`), her power
     (`inspect power`), the server's PLANET-INTERCEPT solve, and PlanetB is put 70 m behind her looking at the body;
     both clients photograph the scene, looking at the body's centre as the server last logged it;
  4. the crossing must happen by itself, only when the capture line reaches her: `DESCEND ended DESTINATION`, with
     her arrival height, her crew in the surface world and PlanetA's inventory unchanged.

Then (unless --no-refusals): a plate with a Helm console and NO engines is set ahead of Earth and its request must be
refused INCAPABLE; and a second Endeavour has every engine and thruster block removed in the middle of her approach,
which must end the approach by name (INCAPABLE) and leave her in space.

scripts/planet-intercept-judge.py decides every assertion from the server's own replies and log and the clients'
witness lines. Evidence goes to build/reports/runtime/planet-intercept/ (screenshots under its shots/ directory).

  python3 scripts/planet-intercept-live.py [--bodies earth,luna,mars] [--no-refusals]

Run nothing else under Gradle meanwhile: the client witness is copied into the source tree for the run and removed on
exit.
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

REPORT = ROOT / "build/reports/runtime/planet-intercept"
smoke.REPORT = REPORT
smoke.WITNESS_SRC = ROOT / "verification/planet-intercept/InterceptClientWitness.java.txt"
def record(line: str) -> None:
    """The shared smoke's record, with no trailing whitespace: the evidence is committed and CI runs git diff --check."""
    smoke.record(line.rstrip())
SPACE = "voidcraft:space"
SPACE_RUN = "execute in voidcraft:space run "
# Per body: seconds until the body's centre reaches the spot, and metres outside its capture line she is set.
BASE_X = 700_000  # 0.7 Gm out: clear of the Sun's heat, which kills a reactor at x = 0 (the scorched case)
BODIES = {"earth": (240, 3_000), "luna": (120, 1_200), "mars": (240, 3_000)}
SURFACE = {"earth": "minecraft:overworld", "luna": "voidcraft:luna", "mars": "voidcraft:mars"}
BRIDGE = [(0, 2, 14), (1, 2, 14), (-1, 2, 14), (0, 2, 15), (1, 2, 13), (-1, 2, 13), (3, 2, 14), (-3, 2, 14),
          (0, 2, 10), (1, 2, 10), (-1, 2, 10), (3, 2, 10), (-3, 2, 10)]
WORLD_ANCHOR = r"at WorldPoint\[x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\]"
INTERCEPT = (r"PLANET-INTERCEPT ship=(\d+) body=\S+ verdict=(\w+) boundaryM=(-?\d+) closingMps=(-?\d+) "
             r"relativeMps=(-?\d+) etaS=(-?\d+) accel=([0-9.]+) aim=(\S+) flying=(\w+) at=(\S+) speedMps=([0-9.]+) "
             r"bodyAt=(\S+)")


class Ship:
    def __init__(self, number: str, origin: tuple[int, int, int]):
        self.number, self.origin = number, origin
        self.model = (0.0, 0.0, 0.0)
        self.world = (0.0, 0.0, 0.0)
        self.stand: tuple[float, float, float] | None = None

    def yard(self, cell: tuple[int, int, int]) -> tuple[int, int, int]:
        return tuple(math.floor(self.model[i] + self.origin[i] + cell[i] + 0.5 - self.world[i]) for i in range(3))

    def local(self, cell: tuple[int, int, int]) -> tuple[float, float, float]:
        yard = self.yard(cell)
        return (yard[0] + 0.5 - self.model[0], yard[1] - self.model[1], yard[2] + 0.5 - self.model[2])


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--bodies", default="earth,luna,mars")
    parser.add_argument("--no-refusals", action="store_true")
    parser.add_argument("--shot-every", type=float, default=30)
    args = parser.parse_args()
    bodies = [b for b in args.bodies.split(",") if b]
    shutil.rmtree(REPORT, ignore_errors=True)
    (REPORT / "shots").mkdir(parents=True, exist_ok=True)
    port = free_port()
    server = Server("voidcraft-planet-intercept", REPORT / "server.log", port)
    server.write_properties(fresh=True)
    for name in ("PlanetA", "PlanetB"):
        shutil.rmtree(RUN / f"planet-{name}", ignore_errors=True)
    a, b = smoke.Client("PlanetA", ":86", port), smoke.Client("PlanetB", ":85", port)

    def reply(command: str, pattern: str, timeout: float = 20):
        return server.ask(command, pattern, timeout)

    def say(text: str) -> None:
        server.send(f"say INTERCEPTRIG {text}")
        record(f"PHASE {text}")

    def where(ship: Ship, label: str) -> tuple[str, tuple[float, float, float] | None]:
        found = reply("voidcraftdev planet where " + ship.number, r"ship \d+ epoch (\d+) in ([a-z_:]+) " + WORLD_ANCHOR)
        if not found:
            record(f"WHERE {label} unreadable")
            return "", None
        at = tuple(float(found.group(i)) for i in (3, 4, 5))
        record(f"WHERE {label} ship={ship.number} epoch={found.group(1)} dim={found.group(2)} "
               f"at={at[0]:.1f},{at[1]:.1f},{at[2]:.1f} t={time.monotonic():.1f}")
        return found.group(2), at

    def flight(ship: Ship, label: str) -> None:
        mark = server.mark()
        server.send("voidcraftdev inspect flight " + ship.number)
        time.sleep(2)
        nav = pose = ""
        for line in server.lines[mark:mark + 40]:
            if "1a nav:" in line:
                nav = line.split("1a nav: ", 1)[1]
            if " 9 pose:" in line:
                pose = line.split("9 pose: ", 1)[1]
        v = re.search(r"\| v \(([-+0-9.]+), ([-+0-9.]+), ([-+0-9.]+)\) m/s", pose)
        speed = math.sqrt(sum(float(v.group(i)) ** 2 for i in (1, 2, 3))) if v else -1
        mode = re.search(r"autopilot=(\w+)|mode=(\w+)", nav)
        record(f"FLIGHT {label} ship={ship.number} speed={speed:.1f} t={time.monotonic():.1f} nav={nav[:220]}")

    def power(ship: Ship, label: str) -> None:
        mark = server.mark()
        server.send("voidcraftdev inspect power " + ship.number)
        time.sleep(2.5)
        lines = [l.split("] ", 2)[-1] for l in server.lines[mark:mark + 60]
                 if "network" in l.lower() or "stored" in l.lower() or "served" in l.lower()]
        record(f"POWER {label} ship={ship.number} " + " || ".join(lines[:4])[:700])

    def inventory(label: str, name: str) -> None:
        found = reply(f"data get entity {name} Inventory", r"has the following entity data: (.*)|No entity", 10)
        record(f"INVENTORY {label} {name} {found.group(1)[:300] if found and found.group(1) else 'none'}")

    def crew(label: str, name: str = "PlanetA") -> None:
        dims = []
        for dim in ("minecraft:overworld", "voidcraft:luna", "voidcraft:mars", SPACE):
            test = reply(f"execute in {dim} if entity @a[name={name},distance=0..]", r"Test passed|Test failed", 8)
            if test and "passed" in test.group(0):
                dims.append(dim)
        pos = reply(f"data get entity {name} Pos", r"has the following entity data: \[([-0-9.]+)d, ([-0-9.]+)d, "
                                                  r"([-0-9.]+)d\]|No entity", 8)
        text = f"{pos.group(1)},{pos.group(2)},{pos.group(3)}" if pos and pos.group(1) else "none"
        record(f"CREW {label} {name} dim={','.join(dims) or 'none'} pos={text}")

    def last_intercept(ship: Ship, since: int) -> re.Match | None:
        found = None
        for line in server.lines[since:]:
            m = re.search(INTERCEPT, line)
            if m and m.group(1) == ship.number:
                found = m
        return found

    def shoot(client: smoke.Client, name: str, target: str, third: bool = False) -> None:
        request = RUN / f"planet-{client.name}" / "intercept-shot.txt"
        x, y, z = target.split(",")
        request.write_text(f"{name} {x} {y} {z}{' third' if third else ''}\n")

    def spawn(x: int) -> Ship | None:
        reply(SPACE_RUN + f"forceload add {x - 48} -48 {x + 48} 112", r"Marked|already", 60)
        time.sleep(3)
        mark = server.mark()
        server.send(SPACE_RUN + f"voidcraftdev ship spawn endeavour {x} 100 0")
        built = server.wait(r"spawned as ship#(\d+) at cell\((-?\d+), (-?\d+), (-?\d+)\).*|refus.*", 1200, mark)
        if not built or not built.group(1):
            record(f"FAIL spawn: {built.group(0) if built else 'timeout'}")
            return None
        ship = Ship(built.group(1), tuple(int(built.group(i)) for i in (2, 3, 4)))
        time.sleep(8)
        frame = reply("voidcraftdev inspect ship " + ship.number,
                      r"modelAnchor=ModelPoint\[x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\], "
                      r"worldAnchor=WorldPoint\[x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\]", 30)
        ship.model = tuple(float(frame.group(i)) for i in (1, 2, 3))
        ship.world = tuple(float(frame.group(i)) for i in (4, 5, 6))
        for cell in BRIDGE:
            yx, yy, yz = ship.yard(cell)
            feet = reply(SPACE_RUN.replace(" run ", " ") + f"if block {yx} {yy} {yz} minecraft:air", r"Test \w+", 8)
            head = reply(SPACE_RUN.replace(" run ", " ") + f"if block {yx} {yy + 1} {yz} minecraft:air", r"Test \w+", 8)
            floor = reply(SPACE_RUN.replace(" run ", " ") + f"unless block {yx} {yy - 1} {yz} minecraft:air",
                          r"Test \w+", 8)
            if all(t and "passed" in t.group(0) for t in (feet, head, floor)):
                ship.stand = ship.local(cell)
                break
        record(f"SHIP ship#{ship.number} origin={ship.origin} model={ship.model} world={ship.world} "
               f"stand={ship.stand}")
        return ship

    def board(ship: Ship) -> None:
        server.send("gamemode survival PlanetA")
        server.send("gamemode creative PlanetA")
        s = ship.stand or (0.0, 3.0, 0.0)
        found = reply(f"voidcraftdev planet board {ship.number} PlanetA {s[0]:.2f} {s[1] + 0.05:.2f} {s[2]:.2f}",
                      r"boarded .*|planet: .*", 20)
        record(f"BOARD ship#{ship.number} PlanetA {found.group(0) if found else 'no reply'}")
        time.sleep(4)

    def ahead(ship: Ship, body: str, seconds: float, outside: float) -> bool:
        found = reply(f"voidcraftdev planet ahead {ship.number} {seconds} {outside} body={body}",
                      r"ahead: .*|planet: .*", 20)
        record(f"AHEAD {body} {found.group(0) if found else 'no reply'}")
        time.sleep(4)
        return bool(found and found.group(0).startswith("ahead:"))

    def request(ship: Ship, label: str, body: str = "earth") -> str:
        mark = server.mark()
        # The body is named on every request: without it the command means Earth (found live: Luna's first run asked
        # for Earth and flew towards it).
        submitted = reply(f"voidcraftdev planet request {ship.number} enter-orbit body={body}",
                          r"ACCEPTED .*|refused.*|planet: .*", 20)
        answered = server.wait(r"PLANET-REQUEST .*", 30, mark)
        text = answered.group(0) if answered else "no answer"
        record(f"REQUEST {label} submit={submitted.group(0)[:160] if submitted else 'no reply'} answer={text[:300]}")
        return text

    def fly(ship: Ship, body: str, label: str, timeout: float, damage_after: float | None = None) -> str:
        """Samples her flight until the crossing ends (or the approach does), photographing every shot_every s."""
        mark = server.mark()
        started = time.monotonic()
        shots = 0
        last_shot = -1e9
        damaged = False
        while time.monotonic() - started < timeout:
            ended = server.wait(rf"PLANET planet transfer \d+ DESCEND ended \w+|QUARANTINE|"
                                rf"PLANET-INTERCEPT ship={ship.number} body=\S+ request=\d+ ended .*", 0.1, mark)
            if ended:
                record(f"END {label} {ended.group(0)[:300]} after={time.monotonic() - started:.0f}s")
                return ended.group(0)
            where(ship, label)
            flight(ship, label)
            m = last_intercept(ship, mark)
            if m:
                record(f"SOLVE {label} verdict={m.group(2)} boundaryM={m.group(3)} closingMps={m.group(4)} "
                       f"relativeMps={m.group(5)} etaS={m.group(6)} accel={m.group(7)} flying={m.group(9)} "
                       f"at={m.group(10)} speed={m.group(11)} bodyAt={m.group(12)}")
                if time.monotonic() - last_shot >= args.shot_every:
                    ax, ay, az = (float(v) for v in m.group(10).split(","))
                    bx, by, bz = (float(v) for v in m.group(12).split(","))
                    d = math.sqrt((bx - ax) ** 2 + (bz - az) ** 2) or 1.0
                    ux, uz = (bx - ax) / d, (bz - az) / d
                    server.send(SPACE_RUN + f"tp PlanetB {ax - 70 * ux:.1f} {ay + 18:.1f} {az - 70 * uz:.1f}")
                    time.sleep(2)
                    shoot(a, f"{body}-A-{shots:02d}", m.group(12))
                    shoot(b, f"{body}-B-{shots:02d}", m.group(12))
                    last_shot = time.monotonic()
                    shots += 1
            if shots % 2 == 0:
                power(ship, label)
            if damage_after is not None and not damaged and time.monotonic() - started >= damage_after:
                destroy_engines(ship, label)
                damaged = True
            time.sleep(3)
        record(f"END {label} TIMEOUT after={time.monotonic() - started:.0f}s")
        return "TIMEOUT"

    def destroy_engines(ship: Ship, label: str) -> None:
        cells = []
        for kind in ("voidcraft:thruster/main_engine", "voidcraft:thruster/maneuvering", "voidcraft:thruster/lift_engine"):
            mark = server.mark()
            server.send(f"voidcraftdev inspect component {ship.number} {kind}")
            time.sleep(2.5)
            for line in server.lines[mark:mark + 200]:
                m = re.search(r"at=\((-?\d+),(-?\d+),(-?\d+)\)", line)
                if m and kind.split("/")[1] in line:
                    cells.append(tuple(int(m.group(i)) for i in (1, 2, 3)))
        for x, y, z in cells:
            server.send(SPACE_RUN + f"setblock {x} {y} {z} minecraft:air destroy")
        record(f"DAMAGE {label} ship={ship.number} engine and thruster blocks destroyed={len(cells)}")
        time.sleep(3)
        mark = server.mark()
        server.send(f"voidcraftdev inspect component {ship.number} voidcraft:thruster/main_engine")
        time.sleep(2.5)
        left = next((l for l in server.lines[mark:mark + 10] if "live=" in l), "")
        record(f"DAMAGE {label} after: {left.split('] ', 2)[-1][:200]}")

    def collect_shots() -> None:
        for client in (a, b):
            folder = RUN / f"planet-{client.name}" / "screenshots"
            if folder.exists():
                for png in folder.glob("*.png"):
                    shutil.copyfile(png, REPORT / "shots" / png.name)

    with smoke.Witness():
        try:
            server.start()
            if not server.wait(r"For help, type|VOIDCRAFT_PLANET_STARTUP_REFUSED", 1500):
                record("FAIL server did not boot")
                return 2
            for _ in range(40):
                bound = reply("vcadmin planet status", r"Earth bound: revision \d+|bindings [1-9]", 6)
                if bound:
                    record("AUTOBIND " + bound.group(0))
                    break
                time.sleep(3)
            for body in ("luna", "mars"):
                if body in bodies:
                    found = reply(f"voidcraftdev planet bind {body}", r".*bound.*|planet: .*", 30)
                    record(f"BIND {body} {found.group(0) if found else 'no reply'}")

            for client in (a, b):
                client.start()
                if not smoke.joined(server, client.name, 900):
                    record(f"FAIL client {client.name} did not join")
                    return 2
            time.sleep(20)
            server.send("gamemode creative PlanetA")
            server.send("clear PlanetA")
            server.send("give PlanetA minecraft:emerald 7")
            server.send("gamemode spectator PlanetB")
            time.sleep(3)

            for i, body in enumerate(bodies):
                seconds, outside = BODIES[body]
                say(f"{body}-spawn")
                server.send(SPACE_RUN + f"tp PlanetA {BASE_X + i * 600} 160 160")
                server.send(SPACE_RUN + f"tp PlanetB {BASE_X + i * 600 + 6} 160 160")
                time.sleep(4)
                ship = spawn(BASE_X + i * 600)
                if not ship:
                    return 2
                server.send("clear PlanetA")
                server.send(f"give PlanetA minecraft:emerald {7 + i}")
                server.send("gamemode spectator PlanetA")
                if not ahead(ship, body, seconds, outside):
                    record(f"FAIL {body}: could not set her ahead")
                    return 2
                dim, at = where(ship, f"{body}-set")
                server.send(SPACE_RUN + f"tp PlanetA {at[0]:.1f} {at[1] + 30:.1f} {at[2] + 90:.1f}")
                server.send(SPACE_RUN + f"tp PlanetB {at[0] + 60:.1f} {at[1] + 30:.1f} {at[2] + 90:.1f}")
                time.sleep(10)
                board(ship)
                inventory(f"{body}-before", "PlanetA")
                power(ship, f"{body}-before")
                flight(ship, f"{body}-before")
                say(f"{body}-request")
                answer = request(ship, body, body)
                if "accepted" not in answer.lower():
                    record(f"FAIL {body}: the entry was not accepted")
                    continue
                outcome = fly(ship, body, f"{body}-approach", seconds + 300)
                time.sleep(8)
                dim, at = where(ship, f"{body}-arrived")
                flight(ship, f"{body}-arrived")
                crew(f"{body}-arrived")
                inventory(f"{body}-after", "PlanetA")
                power(ship, f"{body}-arrived")
                if dim and dim != SPACE:
                    server.send(f"execute in {dim} run tp PlanetB {at[0] + 40:.1f} {at[1] + 10:.1f} {at[2]:.1f}")
                    time.sleep(6)
                    shoot(a, f"{body}-A-arrived", f"{at[0]:.1f},{at[1] - 2000:.1f},{at[2]:.1f}")
                    shoot(b, f"{body}-B-arrived", f"{at[0]:.1f},{at[1]:.1f},{at[2]:.1f}")
                    time.sleep(6)
                record(f"OUTCOME {body} {outcome[:200]}")
                # Off her, back to space for the next body.
                server.send("gamemode spectator PlanetA")
                server.send(SPACE_RUN + f"tp PlanetA {BASE_X + (i + 1) * 600} 160 160")
                server.send(SPACE_RUN + f"tp PlanetB {BASE_X + (i + 1) * 600 + 6} 160 160")
                time.sleep(6)

            if not args.no_refusals:
                # ---- a plate with a Helm and no engines cannot fly it ---------------------------------------------
                say("incapable")
                x = BASE_X + len(bodies) * 600 + 600
                reply(SPACE_RUN + f"forceload add {x - 24} -24 {x + 24} 24", r"Marked|already", 30)
                time.sleep(2)
                server.send(SPACE_RUN + f"voidcraftdev ship spawnfixture {x} 100 0")
                time.sleep(15)
                listing = reply("voidcraftdev ship list", r"active ships: (.*)", 20)
                ids = sorted(int(n) for n in re.findall(r"ship#(\d+)", listing.group(1) if listing else ""))
                plate = Ship(str(ids[-1]) if ids else "0", (0, 0, 0))
                frame = reply("voidcraftdev inspect ship " + plate.number,
                              r"modelAnchor=ModelPoint\[x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\]", 30)
                if frame:
                    mx, my, mz = (math.floor(float(frame.group(i))) for i in (1, 2, 3))
                    server.send(SPACE_RUN + f"setblock {mx - 2} {my + 1} {mz + 1} voidcraft:helm_console")
                    time.sleep(8)
                mark = server.mark()
                server.send(f"voidcraftdev inspect component {plate.number}")
                time.sleep(3)
                engines = sum(1 for l in server.lines[mark:mark + 300] if "thruster/" in l)
                record(f"PLATE ship#{plate.number} thruster components={engines}")
                ahead(plate, "earth", 240, 3_000)
                request(plate, "incapable")
                time.sleep(5)
                where(plate, "incapable-after")

                # ---- an Endeavour parked beside the Sun: its heat strikes her reactor, and she cannot fly it ----
                say("scorched")
                server.send(SPACE_RUN + "tp PlanetA 0 160 160")
                time.sleep(4)
                scorched = spawn(0)
                if scorched:
                    server.send("gamemode spectator PlanetA")
                    time.sleep(20)
                    mark = server.mark()
                    server.send("voidcraftdev inspect power " + scorched.number)
                    time.sleep(3)
                    net = next((l.split("] ", 2)[-1] for l in server.lines[mark:mark + 20] if "power-net#" in l), "")
                    record(f"POWER scorched ship={scorched.number} {net[:200]}")
                    heat = sum(1 for l in server.lines if f"heat struck" in l and f"ship {scorched.number}" in l)
                    record(f"HEAT scorched ship={scorched.number} strikes={heat}")
                    request(scorched, "scorched")
                    where(scorched, "scorched-after")
                    server.send(SPACE_RUN + f"tp PlanetA {x} 160 160")

                # ---- an Endeavour whose engines are destroyed mid-approach ----------------------------------------
                say("damage")
                x += 600
                server.send(SPACE_RUN + f"tp PlanetA {x} 160 160")
                time.sleep(4)
                ship = spawn(x)
                if ship:
                    server.send("gamemode spectator PlanetA")
                    ahead(ship, "earth", 300, 3_000)
                    power(ship, "damage-before")
                    answer = request(ship, "damage")
                    if "accepted" in answer.lower():
                        outcome = fly(ship, "earth", "damage-approach", 600, damage_after=30)
                        record(f"OUTCOME damage {outcome[:200]}")
                        where(ship, "damage-after")
                        power(ship, "damage-after")

            mark = server.mark()
            server.send("voidcraftdev planet status")
            time.sleep(3)
            for line in server.lines[mark:mark + 40]:
                record("STATUS " + line.split("] ", 2)[-1])
            time.sleep(5)
            collect_shots()
            return 0
        finally:
            for client in (a, b):
                client.stop()
            server.stop()
            collect_shots()


if __name__ == "__main__":
    sys.exit(main())
