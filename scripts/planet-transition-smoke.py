#!/usr/bin/env python3
"""Issue #39's live acceptance rig for the planet transition prototype (ADR-0163).

Modes (each in a fresh world under run/, judged afterwards by scripts/planet-transition-judge.py):

  --round-trip    a dedicated server and TWO real clients under Xvfb. A two-deck powered hull with two chests is
                  built in voidcraft:space and flown twice through Earth's approach: space -> capture (native move to
                  the Overworld) -> upper orbit -> atmosphere -> surface (ordinary physics to terrain contact) ->
                  climb -> release (native move back to space at Earth's current pose). Round 1 carries both
                  players; round 2 leaves B behind in space for the descent and on the surface for the ascent, and A
                  logs out aboard on the surface and logs back in after the ascent, to be placed aboard in space.
  --fault-matrix  headless: at every named fault point the server is killed with SIGKILL mid-transfer and booted
                  again; recovery must settle one owner, or quarantine, with one hull and the cargo exactly once.
  --boot-guard    headless: corrupt and newer-schema journals keep the world closed and byte-for-byte intact.
  --production    Issue #41 (ADR-0170): a dedicated server and TWO real clients. Earth binds itself; every crossing is
                  asked for through the hull's own Helm station (`planet request`, a server seat submitting the same
                  nav.planet_transition a seated pilot presses): refusals by name (out of range, autopilot engaged,
                  wrong region, a duplicate press), an orbital insertion from 150 km out carrying a pig, a world
                  armour stand and a shipyard armour stand, the surface leg, a leave-orbit release, a cancel, and an
                  automatic release by climbing. PlanetA is the crew; PlanetB stays out of it as an observer.

Every server, client and witness line goes to build/reports/runtime/planet-transition/. Do not run other Gradle work
meanwhile: the client witness is copied into the source tree for the run and removed on exit.
Since ADR-0181 (2026-12-23) ENTER ORBIT no longer inserts a hull: it flies an interception and the body's capture line
must reach her. The insertion steps of this script (`--production`) were written for insertion and have not been re-run against
it; `scripts/planet-intercept-live.py` is the live acceptance of orbit entry. The other steps are unchanged.
"""

from __future__ import annotations

import argparse
import math
import os
import re
import shutil
import signal
import subprocess
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from planet_live import ROOT, RUN, Server, free_port  # noqa: E402

REPORT = ROOT / "build/reports/runtime/planet-transition"
WITNESS_SRC = ROOT / "verification/issue-39-planets/runtime/PlanetClientWitness.java.txt"
WITNESS_DST = ROOT / "modules/voidcraft-adapter-vs-client/src/main/java/dev/voidcraft/adapter/vs/client/PlanetClientWitness.java"
CLIENT_BOOT = ROOT / "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
REGISTER = "        dev.voidcraft.adapter.vs.client.PlanetClientWitness.register();"
SPACE = "execute in voidcraft:space run "
FAULT_POINTS = ["ADMITTED", "PREPARING", "FENCED", "CHECKPOINTING", "INTENT_DURABLE", "INVOKING", "RECONCILING",
                "DESTINATION_READY", "SAVED", "TERMINAL", "SAVE_PARTIAL"]
ENDED = r"PLANET planet transfer (\d+) (DESCEND|ASCEND) ended (\w+)"


def record(line: str) -> None:
    REPORT.mkdir(parents=True, exist_ok=True)
    with (REPORT / "rig.txt").open("a", encoding="utf-8") as handle:
        handle.write(line + "\n")
    print(line, flush=True)


# ------------------------------------------------------------------------------------------------------------------
# witness installation
# ------------------------------------------------------------------------------------------------------------------

class Witness:
    def __enter__(self):
        text = CLIENT_BOOT.read_text()
        if REGISTER in text or WITNESS_DST.exists():
            raise SystemExit("FAIL: a planet witness is still installed; restore it first")
        self.before = text
        shutil.copyfile(WITNESS_SRC, WITNESS_DST)
        marker = "    public void onInitializeClient() {\n"
        CLIENT_BOOT.write_text(text.replace(marker, marker + REGISTER + "\n", 1))
        return self

    def __exit__(self, *exc):
        WITNESS_DST.unlink(missing_ok=True)
        CLIENT_BOOT.write_text(self.before)
        record("witness restored")


class Client:
    def __init__(self, name: str, display: str, port: int):
        self.name, self.display, self.port = name, display, port
        self.log = REPORT / f"client-{name}.log"
        self.xvfb = None
        self.process = None

    def start(self) -> None:
        game = RUN / f"planet-{self.name}"
        game.mkdir(parents=True, exist_ok=True)
        (game / "options.txt").write_text("renderDistance:6\nmaxFps:20\npauseOnLostFocus:false\nonboardAccessibility:false\n"
                                          "tutorialStep:none\nnarrator:0\nsoundCategory_master:0.0\n")
        self.xvfb = subprocess.Popen(["Xvfb", self.display, "-screen", "0", "854x480x24", "-nolisten", "tcp"],
                                     stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
        time.sleep(2)
        env = dict(os.environ, DISPLAY=self.display)
        handle = self.log.open("a", encoding="utf-8")
        handle.write(f"\n==== CLIENT-START {self.name} {time.strftime('%H:%M:%S')}\n")
        handle.flush()
        self.process = subprocess.Popen(
            ["./gradlew", "runClient", "--no-daemon", "--offline", "--console=plain",
             f"--args=--gameDir {game} --width 854 --height 480 --username {self.name} "
             f"--quickPlayMultiplayer 127.0.0.1:{self.port}"],
            cwd=ROOT, env=env, stdout=handle, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
            start_new_session=True)

    def stop(self) -> None:
        if self.process and self.process.poll() is None:
            os.killpg(os.getpgid(self.process.pid), signal.SIGTERM)
            try:
                self.process.wait(60)
            except subprocess.TimeoutExpired:
                os.killpg(os.getpgid(self.process.pid), signal.SIGKILL)
        if self.xvfb and self.xvfb.poll() is None:
            self.xvfb.terminate()
        with self.log.open("a", encoding="utf-8") as handle:
            handle.write(f"==== CLIENT-STOP {self.name} {time.strftime('%H:%M:%S')}\n")

    def last(self, pattern: str) -> re.Match | None:
        found = None
        for line in self.log.read_text(errors="replace").splitlines():
            m = re.search(pattern, line)
            if m:
                found = m
        return found


# ------------------------------------------------------------------------------------------------------------------
# shared server steps
# ------------------------------------------------------------------------------------------------------------------

class Rig:
    def __init__(self, server: Server):
        self.s = server
        self.ship = ""
        self.anchor = (0, 0, 0)          # shipyard cell of the plate's centre block
        self.world_anchor = (0.0, 0.0, 0.0)

    def boot(self) -> None:
        self.s.start()
        if not self.s.wait(r"For help, type|VOIDCRAFT_PLANET_STARTUP_REFUSED", 1200):
            raise SystemExit("FAIL: server did not boot")

    def say(self, text: str) -> None:
        self.s.send(f"say PLANETRIG {text}")
        record(f"PHASE {text}")

    def reply(self, command: str, pattern: str, timeout: float = 20) -> re.Match | None:
        return self.s.ask(command, pattern, timeout)

    def build_hull(self) -> None:
        self.reply(SPACE + "forceload add -16 -16 16 16", r"Marked|already", 30)
        self.reply(SPACE + "voidcraftdev ship spawnfixture 0 100 0", r"assembled|refus|rror", 90)
        time.sleep(15)
        found = self.reply("voidcraftdev ship list", r"active ships: ship#(\d+)", 60)
        if not found:
            raise SystemExit("FAIL: no ship assembled")
        self.ship = found.group(1)
        frame = self.reply("voidcraftdev inspect ship " + self.ship,
                           r"modelAnchor=ModelPoint\[x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\], "
                           r"worldAnchor=WorldPoint\[x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\]", 30)
        model = [float(frame.group(i)) for i in (1, 2, 3)]
        self.world_anchor = tuple(float(frame.group(i)) for i in (4, 5, 6))
        ax, ay, az = math.floor(model[0]), math.floor(model[1]), math.floor(model[2])
        self.model = model
        self.anchor = (ax, ay, az)
        record(f"SHIP {self.ship} plate={ax},{ay},{az} model={model} world={self.world_anchor}")
        self.reply(SPACE + f"forceload add {ax - 24} {az - 24} {ax + 24} {az + 24}", r"Marked|already", 30)
        time.sleep(3)
        deck1 = ay + 1
        run = ["voidcraft:reactor_core", "voidcraft:power_conduit", "voidcraft:power_breaker", "voidcraft:power_conduit",
               "voidcraft:power_storage", "voidcraft:power_conduit", "voidcraft:power_consumer"]
        for i, block in enumerate(run):
            self.s.send(SPACE + f"setblock {ax - 3 + i} {deck1} {az - 2} {block}")
        for dx in (-3, 3):
            for dz in (-3, 3):
                self.s.send(SPACE + f"fill {ax + dx} {deck1} {az + dz} {ax + dx} {deck1 + 2} {az + dz} minecraft:iron_block")
        self.s.send(SPACE + f"fill {ax - 3} {deck1 + 3} {az - 3} {ax + 3} {deck1 + 3} {az + 3} minecraft:iron_block")
        self.s.send(SPACE + f"setblock {ax + 2} {deck1} {az + 2} minecraft:chest"
                    + "{Items:[{Slot:0b,id:\"minecraft:diamond\",Count:13b}]}")
        self.s.send(SPACE + f"setblock {ax} {deck1 + 4} {az} minecraft:chest"
                    + "{Items:[{Slot:4b,id:\"minecraft:iron_ingot\",Count:5b}]}")
        time.sleep(12)
        self.power("built")

    def deck2_world(self, dx: float = 1.5, dz: float = -1.5) -> tuple[float, float, float]:
        ax, ay, az = self.anchor
        # Standing on deck 2's floor (cell y = plate + 4), offset from the plate centre; unrotated at spawn.
        wx, wy, wz = self.world_anchor
        mx, my, mz = self.model
        return (wx + (ax + dx + 0.5) - mx, wy + (ay + 5) - my, wz + (az + dz + 0.5) - mz)

    def power(self, label: str) -> None:
        mark = self.s.mark()
        self.s.send("voidcraftdev inspect power " + self.ship)
        time.sleep(3)
        lines = [l for l in self.s.lines[mark:] if "network" in l.lower() or "stored" in l.lower()]
        record(f"POWER {label} " + " || ".join(l.split("] ", 2)[-1] for l in lines[:4]))

    def where(self, label: str) -> str:
        found = self.reply("voidcraftdev planet where " + self.ship, r"ship \d+ epoch (\d+) in ([a-z_:]+) at (.*)", 20)
        if not found:
            record(f"WHERE {label} unreadable")
            return ""
        record(f"WHERE {label} epoch={found.group(1)} dim={found.group(2)} at={found.group(3)}")
        return found.group(2)

    def census(self, label: str, dimension: str) -> None:
        """Counts the cargo by NBT, from the server's own world, in whichever dimension the hull is."""
        ax, ay, az = self.anchor
        for name, cell in (("diamond", (ax + 2, ay + 1, az + 2)), ("iron", (ax, ay + 5, az))):
            for dim in ("voidcraft:space", "minecraft:overworld"):
                found = self.reply(f"execute in {dim} run data get block {cell[0]} {cell[1]} {cell[2]} Items",
                                   r"has the following block data: (.*)|is not a block entity|not loaded|"
                                   r"Cannot|Could not", 10)
                text = found.group(0) if found else "no reply"
                record(f"CARGO {label} {name} {dim} {text[:200]}")
        count = self.reply("voidcraftdev ship list", r"active ships: (.*)", 20)
        record(f"SHIPS {label} {count.group(1) if count else 'none'} (hull now in {dimension})")

    def inventory(self, label: str, player: str) -> None:
        found = self.reply(f"data get entity {player} Inventory", r"has the following entity data: (.*)|No entity", 10)
        record(f"INVENTORY {label} {player} {found.group(0)[:300] if found else 'no reply'}")

    def park(self, face: str, u: float, v: float, height: float, velocity: str = "") -> None:
        found = self.reply(f"voidcraftdev planet park {self.ship} {face} {u} {v} {height} {velocity}".strip(),
                           r"parked ship .*|planet: .*", 20)
        record(f"PARK {found.group(0) if found else 'no reply'}")

    def transfer(self, trigger: str, label: str, timeout: float = 180) -> str:
        mark = self.s.mark()
        self.s.send(trigger)
        found = self.s.wait(ENDED + r"|QUARANTINE|could not be contained|hull refused|stood down|refuses rather",
                            timeout, mark)
        outcome = found.group(0) if found else "TIMEOUT"
        record(f"TRANSFER {label} {outcome}")
        if "ended DESTINATION" not in outcome:
            # A crossing that did not happen leaves the rest of the choreography meaningless: stop, and let the
            # judge fail every assertion that depended on it.
            raise SystemExit(f"FAIL {label}: {outcome}")
        return outcome

    def status(self, label: str) -> None:
        mark = self.s.mark()
        self.s.send("voidcraftdev planet status")
        time.sleep(3)
        for line in self.s.lines[mark:mark + 6]:
            record(f"STATUS {label} {line.split('] ', 2)[-1]}")


def joined(server: Server, name: str, timeout: float, since: int = 0) -> bool:
    return bool(server.wait(rf"{name} joined the game", timeout, since))


def touchdown(rig: Rig, timeout: float = 60) -> None:
    """Terrain contact by ordinary physics: the hull's height stops changing near the flat world's ground."""
    last = None
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        found = rig.reply("voidcraftdev planet where " + rig.ship, r"surface address .* height=([-0-9.E]+)", 10)
        if found:
            height = float(found.group(1))
            if last is not None and abs(height - last) < 0.05 and height < -100:
                record(f"TOUCHDOWN height={height}")
                return
            last = height
        time.sleep(2)
    record(f"TOUCHDOWN not reached (last height {last})")


# ------------------------------------------------------------------------------------------------------------------
# modes
# ------------------------------------------------------------------------------------------------------------------

def round_trip() -> int:
    port = free_port()
    server = Server("voidcraft-planet-roundtrip", REPORT / "server.log", port)
    server.write_properties(fresh=True)
    for name in ("PlanetA", "PlanetB"):
        shutil.rmtree(RUN / f"planet-{name}", ignore_errors=True)
    rig = Rig(server)
    a, b = Client("PlanetA", ":86", port), Client("PlanetB", ":85", port)
    with Witness():
        try:
            rig.boot()
            rig.build_hull()
            rig.reply("voidcraftdev planet bind-earth", r"Earth bound.*", 20)
            for client in (a, b):
                client.start()
                if not joined(server, client.name, 900):
                    record(f"FAIL client {client.name} did not join")
                    return 2
            time.sleep(20)
            gifts = {"PlanetA": "minecraft:emerald 7", "PlanetB": "minecraft:gold_ingot 5"}
            for name, gift in gifts.items():
                server.send(f"gamemode creative {name}")
                server.send(f"clear {name}")
                server.send(f"give {name} {gift}")
            time.sleep(3)

            # ---- round 1: both aboard for the whole round trip -------------------------------------------------
            # A crewed hull is never moved by the fixture: a client standing aboard drags its own player by the
            # teleport. Crew step off (and wait out VS's 25-tick drag), the hull is parked, then they board.
            decks = {"PlanetA": "1 4.5 -1", "PlanetB": "-1 4.5 1"}

            def board() -> None:
                for name, offset in decks.items():
                    record("BOARD " + (rig.reply(f"voidcraftdev planet board {rig.ship} {name} {offset}",
                                                 r"boarded .*|planet: .*", 20) or re.match("x", "x")).group(0))

            def step_off(dimension: str, x: float, y: float, z: float) -> None:
                for i, name in enumerate(decks):
                    server.send(f"execute in {dimension} run tp {name} {x + 40 + 3 * i} {y} {z}")
                time.sleep(4)

            def surface_point() -> tuple[float, float, float] | None:
                found = rig.reply("voidcraftdev planet where " + rig.ship,
                                  r"at WorldPoint\[x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\]", 20)
                return tuple(float(found.group(i)) for i in (1, 2, 3)) if found else None

            rig.say("round1-board")
            for i, name in enumerate(decks):
                server.send(SPACE + f"tp {name} {3 * i} 140 40")
            time.sleep(4)
            for name in gifts:
                rig.inventory("before", name)
            rig.census("before", "voidcraft:space")
            rig.power("before")
            rig.park("POS_Y", 0, 0, 46_600, "0 -30 0 0 0.02 0")
            time.sleep(1)
            board()
            time.sleep(2)
            rig.say("round1-descend")
            rig.transfer(f"voidcraftdev planet approach {rig.ship}", "round1-descend")
            time.sleep(10)
            dim = rig.where("round1-captured")
            rig.census("round1-captured", dim)
            rig.power("round1-captured")
            rig.status("round1-captured")
            for name in gifts:
                rig.inventory("round1-captured", name)
            rig.say("round1-atmosphere")
            point = surface_point()
            step_off("minecraft:overworld", point[0], -59, point[2])
            rig.park("POS_Y", 400, -300, 3_000)
            time.sleep(6)
            rig.park("POS_Y", 400, -300, 80)
            rig.say("round1-surface")
            touchdown(rig)
            rig.where("round1-landed")
            board()
            time.sleep(6)
            rig.say("round1-ascend")
            point = surface_point()
            step_off("minecraft:overworld", point[0], point[1], point[2])
            # 48 m under the release height at +50 m/s: Overworld gravity still carries her ~125 m up, past it.
            rig.park("POS_Y", 400, -300, 46_480, "0 50 0")
            mark = server.mark()
            time.sleep(0.2)
            board()
            ended = server.wait(ENDED + r"|QUARANTINE|stood down|hull refused|refuses rather", 180, mark)
            record(f"TRANSFER round1-ascend {ended.group(0) if ended else 'TIMEOUT'}")
            if not ended or "ended DESTINATION" not in ended.group(0):
                raise SystemExit("FAIL round1-ascend did not cross")
            time.sleep(10)
            dim = rig.where("round1-released")
            rig.census("round1-released", dim)
            rig.power("round1-released")
            for name in gifts:
                rig.inventory("round1-released", name)

            # ---- round 2: B left behind in space, then on the surface; A logs out aboard and back in ------------
            rig.say("round2-b-stays-in-space")
            point = surface_point()
            step_off("voidcraft:space", point[0], point[1], point[2])
            server.send(SPACE + "tp PlanetB 0 140 40")
            rig.park("POS_Y", 0, 0, 46_600, "0 -30 0 0 0.02 0")
            time.sleep(1)
            record("BOARD " + (rig.reply(f"voidcraftdev planet board {rig.ship} PlanetA {decks['PlanetA']}",
                                         r"boarded .*|planet: .*", 20) or re.match("x", "x")).group(0))
            time.sleep(2)
            rig.say("round2-descend")
            rig.transfer(f"voidcraftdev planet approach {rig.ship}", "round2-descend")
            time.sleep(10)
            rig.where("round2-captured")
            point = surface_point()
            server.send(f"execute in minecraft:overworld run tp PlanetA {point[0] + 40} -59 {point[2]}")
            time.sleep(4)
            rig.park("POS_Y", -200, 500, 80)
            touchdown(rig)
            record("BOARD " + (rig.reply(f"voidcraftdev planet board {rig.ship} PlanetA {decks['PlanetA']}",
                                         r"boarded .*|planet: .*", 20) or re.match("x", "x")).group(0))
            point = surface_point()
            rig.say("round2-b-goes-to-the-surface")
            server.send(f"execute in minecraft:overworld run tp PlanetB {point[0] + 30} {point[1] + 2} {point[2]}")
            time.sleep(15)
            rig.say("round2-a-logs-out-aboard")
            a.stop()
            server.wait(r"PlanetA left the game", 60)
            time.sleep(5)
            rig.say("round2-ascend-without-a")
            rig.transfer(f"voidcraftdev planet park {rig.ship} POS_Y -200 500 46600 0 20 0", "round2-ascend")
            time.sleep(10)
            rig.where("round2-released")
            rig.status("round2-released")
            rig.say("round2-a-logs-back-in")
            rejoin = server.mark()
            a.start()
            if not joined(server, a.name, 900, rejoin):
                record("FAIL client PlanetA did not rejoin")
            time.sleep(25)
            for name in gifts:
                rig.inventory("end", name)
            dim = rig.where("end")
            rig.census("end", dim)
            rig.power("end")
            rig.status("end")
            rig.say("done")
            time.sleep(5)
        finally:
            for client in (a, b):
                client.stop()
            record(f"server exit {server.stop()}")
    return 0


PROD_ENTITIES = {
    # name: (uuid int array, entity, deck offset dx, dz, shipyard?)
    "item": ("[I;41,0,0,1]", "minecraft:item", -1.5, -2.5, False),
    "stand": ("[I;41,0,0,2]", "minecraft:armor_stand", -2.5, -2.5, False),
    "yard": ("[I;41,0,0,3]", "minecraft:armor_stand", -2.5, 2.5, True),
}
PROD_UUIDS = {"item": "00000029-0000-0000-0000-000000000001", "stand": "00000029-0000-0000-0000-000000000002",
              "yard": "00000029-0000-0000-0000-000000000003"}
REQUEST = r"PLANET-REQUEST request (\S+) \S+ ship \d+ by (\S+): (.*)"


def production() -> int:
    port = free_port()
    server = Server("voidcraft-planet-production", REPORT / "server.log", port)
    server.write_properties(fresh=True)
    for name in ("PlanetA", "PlanetB"):
        shutil.rmtree(RUN / f"planet-{name}", ignore_errors=True)
    rig = Rig(server)
    a, b = Client("PlanetA", ":86", port), Client("PlanetB", ":85", port)
    with Witness():
        try:
            rig.boot()
            time.sleep(5)
            rig.status("autobind")
            rig.build_hull()
            ax, ay, az = rig.anchor
            # The hull's own Helm: the station every request is pressed at (a server seat, as automation presses).
            server.send(SPACE + f"setblock {ax - 2} {ay + 1} {az + 1} voidcraft:helm_console")
            time.sleep(8)
            for client in (a, b):
                client.start()
                if not joined(server, client.name, 900):
                    record(f"FAIL client {client.name} did not join")
                    return 2
            time.sleep(20)
            gifts = {"PlanetA": "minecraft:emerald 7", "PlanetB": "minecraft:gold_ingot 5"}
            for name, gift in gifts.items():
                server.send(f"gamemode creative {name}")
                server.send(f"clear {name}")
                server.send(f"give {name} {gift}")
            time.sleep(3)
            for name in gifts:
                rig.inventory("before", name)
            rig.census("before", "voidcraft:space")

            def request(intent: str, label: str, pattern: str = REQUEST, timeout: float = 30) -> str:
                mark = server.mark()
                reply = rig.reply(f"voidcraftdev planet request {rig.ship} {intent}", r"ACCEPTED .*|refused.*|planet: .*",
                                  20)
                answered = server.wait(pattern, timeout, mark)
                text = answered.group(0) if answered else "no answer"
                record(f"REQUEST {label} submit={reply.group(0)[:160] if reply else 'no reply'} answer={text[:300]}")
                return text

            def anchor_now() -> tuple[float, float, float] | None:
                found = rig.reply("voidcraftdev planet where " + rig.ship,
                                  r"at WorldPoint\[x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\]", 20)
                return tuple(float(found.group(i)) for i in (1, 2, 3)) if found else None

            def deck(dx: float, dz: float, at: tuple[float, float, float]) -> tuple[float, float, float]:
                mx, my, mz = rig.model
                return (at[0] + (ax + dx + 0.5) - mx, at[1] + (ay + 5) - my, at[2] + (az + dz + 0.5) - mz)

            def board_a(dimension: str) -> None:
                # Survival first: spectator to creative keeps her flying, and a flying player does not fall with the hull.
                server.send("gamemode survival PlanetA")
                server.send("gamemode creative PlanetA")
                record("BOARD " + (rig.reply(f"voidcraftdev planet board {rig.ship} PlanetA 1 4.5 -1",
                                             r"boarded .*|planet: .*", 20) or re.match("x", "x")).group(0))

            def entities(label: str) -> None:
                # A UUID selector searches every world; `distance=0..` keeps the test to the dimension it runs in.
                for name, (uuid_array, _, _, _, _) in PROD_ENTITIES.items():
                    found = []
                    for dim in ("voidcraft:space", "minecraft:overworld"):
                        test = rig.reply(f"execute in {dim} positioned 0 0 0 if entity @e[nbt={{UUID:{uuid_array}}},"
                                         f"distance=0..]", r"Test passed, count: (\d+)|Test failed", 10)
                        if test and test.group(1):
                            found.append(f"{dim}x{test.group(1)}")
                    pos = rig.reply(f"data get entity {PROD_UUIDS[name]} Pos",
                                    r"has the following entity data: (.*)|No entity", 6)
                    record(f"ENTITY {label} {name} in={','.join(found) or 'none'} "
                           f"pos={pos.group(0)[:120] if pos else 'none'}")

            def observer_near(dimension: str, at: tuple[float, float, float]) -> None:
                server.send(f"execute in {dimension} run tp PlanetB {at[0] + 60} {at[1]} {at[2]}")
                time.sleep(3)

            def off(dimension: str, at: tuple[float, float, float]) -> None:
                # Spectator while stepped off: a player leaving a falling hull keeps her speed, and creative falls
                # through a chunk that has not loaded yet.
                server.send("gamemode spectator PlanetA")
                server.send(f"execute in {dimension} run tp PlanetA {at[0] + 40} {at[1]} {at[2]}")
                time.sleep(4)

            server.send(SPACE + "tp PlanetA 0 140 40")
            server.send(SPACE + "tp PlanetB 6 140 40")
            time.sleep(4)
            rig.say("prod-admin")
            mark = server.mark()
            server.send("vcadmin planet status")
            server.send(f"vcadmin planet compat {rig.ship}")
            time.sleep(4)
            for line in server.lines[mark:mark + 30]:
                if "requests " in line or "compatibility for ship" in line or " KEYED" in line or "BLOCKS" in line \
                        or "DERIVED" in line or "BLOCKS_WHILE" in line:
                    record("ADMIN " + line.split("] ", 2)[-1])

            # ---- refusals by name ----------------------------------------------------------------------------------
            rig.say("prod-out-of-range")
            rig.park("POS_Y", 1000, -2000, 400_000)
            time.sleep(3)
            board_a("voidcraft:space")
            request("enter-orbit", "out-of-range")
            off("voidcraft:space", anchor_now())
            # More passengers than a crossing carries: 65 armour stands in her shipyard cells. (An engaged autopilot
            # cannot be probed from here: the server seat that presses the request takes the Helm lease, and a lease
            # handover disengages the autopilot by design; the autopilot participant is unit-tested.)
            rig.say("prod-crowd")
            rig.park("POS_Y", 1000, -2000, 150_000)
            time.sleep(3)
            for i in range(65):
                server.send(SPACE + f"summon minecraft:armor_stand {ax - 2 + (i % 5) * 0.9} {ay + 5} "
                            f"{az - 2 + (i // 5) * 0.3} {{Tags:[\"crowd\"],NoGravity:1b,Invisible:1b}}")
            time.sleep(3)
            request("enter-orbit", "crowd")
            server.send(SPACE + "kill @e[tag=crowd]")
            time.sleep(3)

            # ---- orbital insertion with passengers -----------------------------------------------------------------
            rig.say("prod-insertion")
            # Turning at 0.01 rad/s but not translating: floating passengers stay in her envelope while the rig
            # samples them, and the turn still has to survive the crossing.
            rig.park("POS_Y", 1000, -2000, 150_000, "0 0 0 0 0.01 0")
            time.sleep(3)
            at = anchor_now()
            for name, (uuid, kind, dx, dz, yard) in PROD_ENTITIES.items():
                if yard:
                    x, y, z = ax + dx + 0.5 - 0.5, ay + 5, az + dz + 0.5 - 0.5
                else:
                    x, y, z = deck(dx, dz, at)
                extra = (',Item:{id:"minecraft:stone",Count:1b},PickupDelay:32767,Age:-32768'
                         if kind == "minecraft:item" else ",NoAI:1b,PersistenceRequired:1b")
                server.send(SPACE + f"summon {kind} {x} {y} {z} {{UUID:{uuid},NoGravity:1b,Invulnerable:1b{extra}}}")
            time.sleep(2)
            observer_near("voidcraft:space", at)
            entities("before-insertion")
            rig.inventory("before-insertion", "PlanetA")
            # Boarded last: a player standing aboard a hull in space is not held to it for long.
            board_a("voidcraft:space")
            mark = server.mark()
            first = request("enter-orbit", "insertion")
            # A second press while the first is in hand: answered by name, never a second crossing.
            request("enter-orbit", "second-press")
            ended = server.wait(ENDED + r"|QUARANTINE|could not be contained", 240, mark)
            record(f"TRANSFER insertion {ended.group(0) if ended else 'TIMEOUT'}")
            if not ended or "ended DESTINATION" not in ended.group(0):
                raise SystemExit("FAIL insertion did not cross")
            time.sleep(12)
            dim = rig.where("inserted")
            found = rig.reply("voidcraftdev planet where " + rig.ship, r"surface address .* height=([-0-9.E]+)", 20)
            record(f"HEIGHT inserted {found.group(1) if found else 'unreadable'}")
            rig.census("inserted", dim)
            entities("inserted")
            rig.inventory("inserted", "PlanetA")
            rig.power("inserted")
            rig.status("inserted")

            # ---- the surface leg, by ordinary flight after the fixture parks her lower -----------------------------
            rig.say("prod-surface")
            off("minecraft:overworld", (0, -59, 0))
            rig.park("POS_Y", 1400, -2300, 3_000)
            time.sleep(6)
            rig.park("POS_Y", 1400, -2300, 80)
            touchdown(rig)
            rig.where("landed")
            request("leave-orbit", "wrong-region")

            # ---- leave orbit from upper orbit ----------------------------------------------------------------------
            rig.say("prod-leave")
            rig.park("POS_Y", 1400, -2300, 30_000, "0 0 0")
            # Boarded the moment before the press: on the Overworld leg she free-falls, and a player is not held to a
            # falling hull for long (ADR-0163's rig boards 0.2 s before its ascent for the same reason).
            mark = server.mark()
            board_a("minecraft:overworld")
            request("leave-orbit", "leave")
            ended = server.wait(ENDED + r"|QUARANTINE|could not be contained", 240, mark)
            record(f"TRANSFER leave {ended.group(0) if ended else 'TIMEOUT'}")
            if not ended or "ended DESTINATION" not in ended.group(0):
                raise SystemExit("FAIL leave did not cross")
            time.sleep(12)
            dim = rig.where("left")
            rig.census("left", dim)
            entities("left")
            rig.inventory("left", "PlanetA")

            # ---- cancel before the native move ---------------------------------------------------------------------
            rig.say("prod-cancel")
            at = anchor_now()
            off("voidcraft:space", at)
            rig.park("POS_Y", -3000, 500, 120_000)
            time.sleep(3)
            mark = server.mark()
            rig.reply(f"voidcraftdev planet request {rig.ship} enter-orbit", r"ACCEPTED .*|refused.*", 20)
            rig.reply(f"voidcraftdev planet request {rig.ship} cancel", r"ACCEPTED .*|refused.*", 20)
            ended = server.wait(ENDED + r"|cancelled by .* during the survey|withdrawn before it began", 120, mark)
            record(f"TRANSFER cancel {ended.group(0) if ended else 'TIMEOUT'}")
            time.sleep(5)
            rig.where("cancelled")

            # ---- an automatic release by climbing past the release height ------------------------------------------
            rig.say("prod-climb")
            rig.park("POS_Y", -3000, 500, 120_000)
            time.sleep(3)
            mark = server.mark()
            request("enter-orbit", "climb-insertion")
            ended = server.wait(ENDED + r"|QUARANTINE", 240, mark)
            record(f"TRANSFER climb-insertion {ended.group(0) if ended else 'TIMEOUT'}")
            time.sleep(10)
            mark = server.mark()
            rig.park("POS_Y", -3000, 500, 46_480, "0 50 0")
            ended = server.wait(ENDED + r"|QUARANTINE", 240, mark)
            record(f"TRANSFER climb-release {ended.group(0) if ended else 'TIMEOUT'}")
            auto = server.wait(r"PLANET-REQUEST request leave-orbit \S+ ship \d+ by release-height: (.*)", 1, mark)
            record(f"AUTO climb {auto.group(0) if auto else 'none'}")
            time.sleep(10)
            dim = rig.where("end")
            rig.census("end", dim)
            entities("end")
            for name in gifts:
                rig.inventory("end", name)
            rig.status("end")
            rig.say("done")
            time.sleep(5)
        finally:
            for client in (a, b):
                client.stop()
            record(f"server exit {server.stop()}")
    return 0


def fault_matrix(points: list[str]) -> int:
    world = "voidcraft-planet-faults"
    log = REPORT / "faults.log"
    server = Server(world, log, free_port())
    server.write_properties(fresh=True)
    rig = Rig(server)
    rig.boot()
    rig.build_hull()
    rig.reply("voidcraftdev planet bind-earth", r"Earth bound.*", 20)
    # Issue #41: a passenger in her shipyard cells, which every crossing carries and every recovery must leave once.
    ax, ay, az = rig.anchor
    server.send(SPACE + f"summon minecraft:armor_stand {ax - 2} {ay + 5} {az + 3} "
                "{UUID:[I;41,0,0,9],NoGravity:1b,Invulnerable:1b}")
    time.sleep(2)
    rig.census("baseline", "voidcraft:space")
    passenger(rig, "baseline")
    rig_state.update(ship=rig.ship, anchor=rig.anchor, model=rig.model)
    server.ask("save-all flush", r"Saved the game", 60)
    record(f"server exit {server.stop()}")
    for point in points:
        record(f"FAULT {point} begin")
        port = free_port()
        faulted = Server(world, log, port, ["-Dvoidcraft.planet.faultPause=" + point])
        faulted.write_properties(fresh=False)
        rig = Rig(faulted)
        rig.ship, rig.anchor, rig.model = rig_state["ship"], rig_state["anchor"], rig_state["model"]
        rig.boot()
        if faulted.wait(r"VOIDCRAFT_PLANET_STARTUP_REFUSED", 1):
            record(f"FAULT {point} world refused to start before the run")
            faulted.kill()
            break
        time.sleep(20)
        dim = rig.where(f"{point}-before")
        faulted.ask("save-all flush", r"Saved the game", 60)
        mark = faulted.mark()
        if dim == "voidcraft:space":
            rig.park("POS_Y", 0, 0, 46_600, "0 -80 0")
            faulted.send(f"voidcraftdev planet approach {rig.ship}")
        else:
            faulted.send(f"voidcraftdev planet approach {rig.ship}")
            time.sleep(2)
            rig.park("POS_Y", 0, 0, 46_600, "0 20 0")
        reached = faulted.wait(r"PLANET-FAULT-POINT (\w+)", 120, mark)
        record(f"FAULT {point} reached={reached.group(1) if reached else 'NO'}")
        faulted.kill()
        record(f"FAULT {point} killed with SIGKILL")
        recovered = Server(world, log, port)
        recovered.write_properties(fresh=False)
        rig = Rig(recovered)
        rig.ship, rig.anchor, rig.model = rig_state["ship"], rig_state["anchor"], rig_state["model"]
        recovered.start()
        booted = recovered.wait(r"For help, type|VOIDCRAFT_PLANET_STARTUP_REFUSED|Planet startup", 1200)
        settled = recovered.wait(ENDED + r"|QUARANTINE|could not be contained|stopping the server", 240)
        record(f"FAULT {point} recovery={settled.group(0) if settled else 'none'}")
        stopped = recovered.wait(r"stopping the server with every file kept", 10)
        if recovered.alive() and not stopped:
            time.sleep(10)
            dim = rig.where(f"{point}-after")
            rig.census(f"{point}-after", dim)
            passenger(rig, f"{point}-after")
            rig.status(f"{point}-after")
            if dim == "minecraft:overworld":
                # A hull proved in the Overworld arrives ~40 km up; land her before the next point's boot.
                rig.park("POS_Y", 0, 0, 80)
                time.sleep(25)
                recovered.ask("save-all flush", r"Saved the game", 60)
            record(f"server exit {recovered.stop()}")
        else:
            recovered.process.wait(120)
            record(f"FAULT {point} server stopped itself")
            guard = Server(world, log, port)
            guard.write_properties(fresh=False)
            guard.start()
            refused = guard.wait(r"VOIDCRAFT_PLANET_STARTUP_REFUSED.*", 1200)
            record(f"FAULT {point} next boot={refused.group(0)[:300] if refused else 'opened'}")
            guard.kill() if guard.alive() else None
            break
    return 0


rig_state: dict = {}


def passenger(rig: Rig, label: str) -> None:
    """Counts the shipyard passenger in each dimension (a UUID test limited to that dimension)."""
    found = []
    for dim in ("voidcraft:space", "minecraft:overworld"):
        test = rig.reply(f"execute in {dim} positioned 0 0 0 if entity @e[nbt={{UUID:[I;41,0,0,9]}},distance=0..]",
                         r"Test passed, count: (\d+)|Test failed", 10)
        found.append(f"{dim}={test.group(1) if test and test.group(1) else 0}")
    record(f"PASSENGER {label} " + " ".join(found))


def boot_guard() -> int:
    world = "voidcraft-planet-guard"
    log = REPORT / "guard.log"
    server = Server(world, log, free_port())
    server.write_properties(fresh=True)
    rig = Rig(server)
    rig.boot()
    record(f"server exit {server.stop()}")
    journal = RUN / world / "voidcraft/planets/journal.dat"
    journal.parent.mkdir(parents=True, exist_ok=True)
    for label, payload in (("corrupt", b"not a planet journal at all"),
                           ("newer", None)):
        if payload is None:
            # A well-formed frame of a newer schema: the journal's magic, version 2, length and SHA-256.
            import hashlib
            import struct
            body = b"from a newer Voidcraft build"
            payload = struct.pack(">iii", 0x56504A31, 2, len(body)) + hashlib.sha256(body).digest() + body
        journal.write_bytes(payload)
        before = journal.read_bytes()
        guard = Server(world, log, free_port())
        guard.write_properties(fresh=False)
        guard.start()
        refused = guard.wait(r"VOIDCRAFT_PLANET_STARTUP_REFUSED.*|For help, type", 1200)
        record(f"GUARD {label} {refused.group(0)[:300] if refused else 'no result'}")
        if guard.alive():
            guard.stop()
        record(f"GUARD {label} bytes-unchanged={journal.read_bytes() == before}")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--round-trip", action="store_true")
    parser.add_argument("--fault-matrix", nargs="*", metavar="POINT")
    parser.add_argument("--boot-guard", action="store_true")
    parser.add_argument("--production", action="store_true")
    args = parser.parse_args()
    REPORT.mkdir(parents=True, exist_ok=True)
    status = 0
    if args.round_trip:
        status |= round_trip()
    if args.fault_matrix is not None:
        status |= fault_matrix(args.fault_matrix or FAULT_POINTS)
    if args.boot_guard:
        status |= boot_guard()
    if args.production:
        status |= production()
    return status


if __name__ == "__main__":
    sys.exit(main())
