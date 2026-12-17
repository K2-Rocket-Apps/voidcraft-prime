#!/usr/bin/env python3
"""Drive real developer commands and retain raw server records. Judge in a separate process."""
import contextlib
import json
import math
import os
import pathlib
import re
import shutil
import socket
import subprocess
import sys
import threading
import time
from collections import defaultdict

ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT = ROOT / "build/reports/runtime/collision-range"
RUN = ROOT / "run"
CASES = ["drop", "rest", "miss", "speed5", "speed10", "speed30", "speed100", "speed300", "commands"]
# Issue #644 (A1, ADR-0166): feasibility cases. Raw evidence only; collision-feasibility-analyze.py reads them.
A1_CASES = ["a1-ground", "a1-slide", "a1-wall", "a1-thin", "a1-overworld-wall", "a1-ships", "a1-ship-speed",
            "a1-blocks", "a1-unloaded", "a1-endeavour", "a1-strake", "a1-speed-limit", "a1-ship-speed-waited"]


A2_CASES = ["a2-wall", "a2-ships", "a2-thin", "a2-ground", "a2-timescale"]
# Issue #647 (A4): the real backend's witnesses feeding the contact episode book, no production damage.
A4_CASES = ["a4-ground", "a4-ships"]
# Issue #666 (B8): blocks removed from a coasting ship and from a ship resting on the ground, measured step by step.
# Issue #650 (B3): each ground contact named by the classifier, judged from the live inspector.
B3_CASES = ["b3-drop-stone-10", "b3-drop-stone-30", "b3-drop-stone-100", "b3-drop-dirt-30", "b3-drop-slab-10",
            "b3-overhang-30", "b3-ramp-20", "b3-lateral-100"]
B3_EXPECT = {"b3-drop-stone-10": ("FLOOR_IMPACT", "RIGID"), "b3-drop-stone-30": ("FLOOR_IMPACT", "RIGID"),
             "b3-drop-stone-100": ("FLOOR_IMPACT", "RIGID"), "b3-drop-dirt-30": ("FLOOR_IMPACT", "SOFT"),
             "b3-drop-slab-10": ("FLOOR_IMPACT", "PARTIAL"), "b3-overhang-30": ("OVERHEAD_IMPACT", "RIGID"),
             "b3-ramp-20": ("SLOPE_IMPACT", "RIGID"), "b3-lateral-100": (None, None)}
B8_CASES = [f"b8-{mode}-{kind}" for mode in ("coast", "contact") for kind in ("strake", "endeavour")]
# Issue #651 (B4): the first live ground-crash damage. A hull dropped onto a pad with shipTerrainDamage on and a
# calibration configured must lose blocks through P7/P8; a slow drop must lose none. The whole run is configured with
# the gate on when any B4 case is named, so every ground case in that run can damage.
B4_CASES = ["b4-drop-stone-10", "b4-drop-stone-40", "b4-drop-stone-80", "b4-drop-dirt-40", "b4-drop-stone-1"]
# What each drop must leave: "crushed" cells destroyed, "dented" work committed to the keel without a destroyed cell
# (Issue #677/D1: 10 m/s onto stone strains and dents plate, it does not punch it out), "none" nothing destroyed.
B4_EXPECT_DAMAGE = {"b4-drop-stone-1": "none", "b4-drop-stone-10": "dented"}
# CollisionGate.IMPLEMENTED: the gates a stock server has on.
IMPLEMENTED_GATES = ["gate.shipTerrainDamage", "gate.shipShipDamage", "gate.scrapeDamage", "gate.structuralShock",
                     "gate.crewEffects", "gate.kineticShields"]
B4_CONFIG = ("version=1\ncaps.max_impact_speed=300\ngate.shipTerrainDamage=true\ncalibration.version=1\n"
             "calibration.eu_per_rate=1\ncalibration.joules_per_rate=1000\n")
# Issue #669 (C2): the first live ram. A plate hull runs into a second hull at rest in space with shipShipDamage on:
# two plate hulls must both commit work in the same slices; plate into belt armor must put more on the plate; a 2 m/s
# touch must commit nothing.
# Real hulls (#651, #669): an Endeavour and a Strake built by `ship spawn`, shields stood down (`collide shields`).
B4_HULL_CASES = ["b4-bedrock-strake-80", "b4-hull-endeavour-40", "b4-hull-strake-40"]
C2_HULL_CASES = ["c2-hull-endeavour-10", "c2-hull-endeavour-30", "c2-hull-endeavour-100"]
C2_CASES = ["c2-ram-plate-40", "c2-ram-armor-40", "c2-ram-plate-2", "c2-ram-claimed-40"]
# Issue #676 (C9): a hull dropped onto stone and then driven along it: the slide must wear the keel (scrapes > 0 and
# committed work), and the same hull resting afterwards must commit nothing more.
# 12 m/s: plate on stone loses about 7 m/s^2 to friction, so she stops in about 10 m, inside the 33 m pad. At 30 m/s
# (the first live run, 2026-12-12) she left the pad after 16 m and fell to the superflat floor below.
C9_CASES = ["c9-slide-stone-12"]
# Issue #676 (C9): a plate hull passed at 60 degrees across a second plate hull at rest in space: the oblique contact
# slides, and both flanks must wear through the scrape path (scrapes > 0, work on both hulls).
C9_SHIP_CASES = ["c9-graze-ships-30"]
C9_CONFIG = B4_CONFIG.replace("gate.shipTerrainDamage=true\n", "gate.shipTerrainDamage=true\ngate.scrapeDamage=true\n")
# Issue #679 (D3): a plate hull with a main engine on its deck dropped onto stone with structuralShock on: the landing's
# shock must cost the engine health (a "shock voidcraft:main_engine" outcome whose components fall) and the slice must
# still conserve its work. The engine block stays: shock never removes a block.
D3_CASES = ["d3-drop-engine-40"]
# Issue #681 (D5): the real camera client stands on an Endeavour's bridge, held by her field, while she is dropped
# onto the ground at about 40 m/s: the server must assess that player once for the pulse and apply a tier.
D5_CASES = ["d5-crew-endeavour-40"]
# Blueprint cells on her bridge deck (floor y = 1), as scripts/endeavour-planet-smoke.py stands players on them.
ENDEAVOUR_BRIDGE = [(0, 2, 14), (1, 2, 14), (-1, 2, 14), (0, 2, 15), (1, 2, 13), (-1, 2, 13), (3, 2, 14),
                    (-3, 2, 14), (0, 2, 10), (1, 2, 10), (-1, 2, 10), (3, 2, 10), (-3, 2, 10)]
D3_CONFIG = B4_CONFIG.replace("gate.shipTerrainDamage=true\n",
                              "gate.shipTerrainDamage=true\ngate.structuralShock=true\n")
C2_CONFIG = B4_CONFIG.replace("gate.shipTerrainDamage=true\n", "gate.shipTerrainDamage=true\ngate.shipShipDamage=true\n")


def range_heap(cases):
    # Follow the dedicated capital-hull harness for the flagship and the simultaneous two-capital case.
    if any("-cosco-" in case or "-tempest-" in case for case in cases):
        return ["-Dvoidcraft.runHeap=6G"]
    return []


class Server:
    def __init__(self, log, cases=()):
        self.lines = []
        self.condition = threading.Condition()
        self.process = subprocess.Popen(["./gradlew", "runServer", "--no-daemon", "--console=plain",
                                         "-Dvoidcraft.devCommands=true", *range_heap(cases)], cwd=ROOT, stdin=subprocess.PIPE,
                                        stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)

        def collect():
            with log.open("w", encoding="utf-8") as output:
                for line in self.process.stdout:
                    output.write(line)
                    output.flush()
                    with self.condition:
                        self.lines.append(line)
                        self.condition.notify_all()
        threading.Thread(target=collect, daemon=True).start()

    def command(self, text):
        offset = len(self.lines)
        self.process.stdin.write(text + "\n")
        self.process.stdin.flush()
        return offset

    def wait(self, pattern, offset=0, timeout=120, camera=None):
        deadline = time.monotonic() + timeout
        with self.condition:
            while time.monotonic() < deadline:
                for line in self.lines[offset:]:
                    found = re.search(pattern, line)
                    if found:
                        return found
                if self.process.poll() is not None:
                    raise RuntimeError("server exited before " + pattern)
                if camera is not None and camera.poll() is not None:
                    raise RuntimeError(f"camera exited before joining, see {CAMERA_LOG}")
                self.condition.wait(min(1, max(0, deadline - time.monotonic())))
        raise TimeoutError("server did not report " + pattern)

    def collide(self, request, dimension="voidcraft:space", expect=None):
        offset = self.command(f"execute in {dimension} run voidcraftdev collide {request}")
        if expect:
            return self.wait(expect, offset)
        return offset

    def hull(self, material="hull_plate", z=0, dimension="voidcraft:space", x=0, y=80):
        offset = len(self.lines)
        engine = self.collide(f"hull {material} {x} {y} {z}", dimension,
                              r"collision hull engine=(\d+) material=")[1]
        # Retain the whole response window: a delayed status reply must not be discarded by the next poll.
        # A discovered handle is not ACTIVE yet. Await the lifecycle event, giving the game tick room to run.
        deadline = time.monotonic() + 120
        while time.monotonic() < deadline:
            self.collide("status", dimension)
            try:
                match = self.wait(r"collision hull engine=" + re.escape(engine) + r" ship=ship#(\d+)",
                                  offset, timeout=1)
            except TimeoutError:
                continue
            ship = match[1]
            self.wait(r"lifecycle ship " + ship + r" ACTIVE", offset, timeout=120)
            return ship
        raise TimeoutError("fixture hull did not become a Voidcraft ship")

    def record(self, request, ticks, dimension="voidcraft:space"):
        self.collide(f"record {ticks}", dimension, r"collision recording duration=")
        offset = self.collide(request, dimension)
        report = self.wait(r"collision started report=(range-[\w-]+\.jsonl)", offset)[1]
        self.wait(r"COLLISION-REPORT .*" + re.escape(report) + r" reason=complete", offset,
                  timeout=max(180, ticks / 20 * 3))
        path = OUT / report
        if not path.is_file():
            raise RuntimeError("server reported an absent recording: " + str(path))
        return path


ENDEAVOUR_SHIPS = ("pair", "parked", "offset", "stern", "strake", "glance", "rotate", "shield", "polarized")
ENDEAVOUR_CASES = [f"endeavour-{mode}-{v}" for mode in (*ENDEAVOUR_SHIPS, "cliff", "wall", "mountain")
                   for v in (2, 5, 10, 30, 50, 60, 100, 200, 300)]


QUALIFICATION_SPEEDS = (2, 5, 10, 30, 50, 100, 200, 300)
QUALIFICATION_CASES = [
    f"qualify-{mode}-{kind}-{v}" for v in QUALIFICATION_SPEEDS for kind in ("endeavour", "strake", "tempest")
    for mode in ("belly", "direct", "overhead", "glance", "rotate", "intercept") if mode != "intercept"
    or kind == "tempest"
] + [f"qualify-belly-cosco-{v}" for v in QUALIFICATION_SPEEDS] + [
    f"qualify-{mode}-{kind}-{v}" for v in (30, 50, 100) for kind in ("endeavour", "strake")
    for mode in ("nose", "tail")]


def drop_approach(speed):
    # Set an initial condition, never the outcome. The trace still has to confirm the actual impact speed.
    height = min(20, speed**2 / (2 * 9.81))
    return height, -math.sqrt(max(0, speed**2 - 2 * 9.81 * height))


def pitch_launch(ship, point, mode, speed, half_length, plane):
    # In space, allow a second to pitch a quarter turn on approach. The measured normal decides what struck.
    x, y, z = point
    spin = math.pi / 2 if mode == "nose" else -math.pi / 2
    return f"ram {ship} {x} {plane} {z} {speed} offset 0 {plane + half_length + speed - y} 0 spin {spin} 0 0"


def vertical_contact(mode, hit):
    axis, direction = {"belly": ("y", 1), "overhead": ("y", -1), "nose": ("z", -1), "tail": ("z", 1)}[mode]
    return (hit["worldNormal"]["y"] * (-1 if mode == "overhead" else 1) > .9
            and hit["bodyA"]["modelNormal"][axis] * direction > .9)


def scrape_trail(trace):
    """A moving track on one side of one episode, separate from a normal crush or refused slip quote."""
    contacts = defaultdict(set)
    for row in trace:
        if row["type"] == "crush" and row["scrape"] and row["spent"] > 0:
            for c in row["destroyed"]:
                contacts[row["ship"], row["episode"]].add((row["tick"], tuple(c[k] for k in "xyz")))
    return any(len({t for t, c in trail}) > 1 and len({c for t, c in trail}) > 1 for trail in contacts.values())


def qualification_settled(ledger, spent):
    released = ledger["released"]
    return (not ledger["pending"] and not ledger["reserved"] and ledger["consumed"] == spent
            and ledger["generated"] == spent + sum(released.values())
            and not any(released.get(key) for key in ("expired", "refused", "backpressure")))


def valid_census(row):
    if not 0 < row["regionCells"] <= 729 or not row["regionDigest"]:
        return False
    if row.get("fullCensus", True):
        return row["count"] >= 0 and bool(row["digest"])
    return row["count"] == -1 and not row["digest"]


def qualification_result(case, trace, current):
    _, mode, kind, speed = case.split("-")
    speed = int(speed)
    start, end = trace[0], trace[-1]
    ships = start["bodies"]
    problems = []
    if (end["type"] != "end" or end["reason"] != "complete" or end["ticks"] != start["ticks"]
            or any(end[k] for k in ("dropped", "contactsDropped", "writerDropped"))
            or any(r["ringDropped"] for r in trace if r["type"] == "witnessStats")):
        problems.append("incomplete range recording")
    times = sorted(r["wholeNs"] / 1e6 for r in trace if r["type"] == "timing")
    if len(times) < start["ticks"] - 1:
        problems.append("incomplete whole-server timings")
    stats = {f"p{p}": times[math.ceil(len(times)*p/100)-1] for p in (50, 95, 99)} if times else {}
    if times:
        stats["max"] = times[-1]
    bodies = {}
    for ship in ships:
        motion = [r for r in trace if r["type"] == "physics" and r["ship"] == ship]
        if not motion or any(b["step"] != a["step"] + 1 for a, b in zip(motion, motion[1:])):
            problems.append(f"missing physics steps on ship {ship}")
        blocks = [r for r in trace if r["type"] == "blocks" and r["ship"] == ship]
        if len(blocks) != start["ticks"] or any(not valid_census(r) for r in blocks):
            problems.append(f"incomplete block samples on ship {ship}")
        damage = [r for r in trace if r["type"] == "crush" and r["ship"] == ship]
        bodies[ship] = dict(normal_failures(trace, ship), massKg=motion[0]["mass"] if motion else None,
                            wholeCensus=bool(blocks and blocks[0].get("fullCensus", True)),
                            disabled=len({c["key"] for r in damage for c in r["components"] if c["after"] == 0}),
                            scrapeJ=sum(r["spent"] for r in damage if r["scrape"]))
    hits = [r for r in trace if r["type"] == "collisionWitness" and r["classification"] == "VALIDATED"
            and [r["ship"]] + ([r["shipB"]] if r.get("shipB") is not None else []) == ships]
    vertical = mode in ("belly", "overhead", "nose", "tail")
    if len(ships) != (1 if vertical else 2) or not hits:
        problems.append("no validated witness for requested bodies")
    elif vertical and not vertical_contact(mode, hits[0]):
        problems.append("wrong vertical contact face")
    elif mode in ("belly", "overhead", "direct", "intercept"):
        if abs(hits[0]["closingSpeed"] - speed) > speed * (.15 if mode == "belly" else .03):
            problems.append("measured closing speed differs from target")
    spent = defaultdict(int)
    for row in trace:
        if row["type"] == "crush":
            spent[row["episode"]] += row["spent"]
    if speed == 2 and sum(spent.values()):
        problems.append("gentle contact did damage")
    if speed >= 30:
        if not spent or any(not body["normalWork"] or body["normalTicks"] < 2 for body in bodies.values()):
            problems.append("no progressive primary damage")
        if mode in ("belly", "overhead") and any(b["normalLayers"] < 2 for b in bodies.values()):
            problems.append("single-layer vertical failure")
        if mode == "glance" and not scrape_trail(trace):
            problems.append("missing paid moving shear track")
    for episode in set(spent) | set(current):
        if episode not in current or not qualification_settled(current[episode], spent[episode]):
            problems.append(f"missing, unresolved or mismatched work for {episode}")
    return dict(case=case, closing=hits[0]["closingSpeed"] if hits else None, wholeMs=stats,
                bodies=bodies, episodes=current, problems=problems)


def qualify_case(server, case, evidence):
    """Default-gate full-size launches. Keep all simulation on, including real drydock release."""
    _, mode, kind, value = case.split("-")
    speed = int(value)
    ground = mode == "belly"
    dimension = "minecraft:overworld" if ground else "voidcraft:space"
    prefix = f"execute in {dimension} run "
    pair = mode in ("direct", "intercept", "glance", "rotate")
    server.command(prefix + "tp CollisionPilot -40 90 240")
    if kind == "cosco":
        offset = server.command("voidcraftdev scenario sandbox ship cosco 0 -60 0")
        ship = server.wait(r"ship (\d+) to /voidcraftdev", offset, timeout=1800)[1]
    else:
        ship = spawned_in(server, kind, 0, -60 if ground else 40, 250, dimension)
    ships = [ship]
    if pair:
        gap = {"tempest": 390, "strake": 180, "endeavour": 96}[kind]
        target = "endeavour" if mode == "intercept" else kind
        server.command(prefix + f"tp CollisionPilot -40 90 {250 + gap}")
        ships.append(spawned_in(server, target, 0, 40, 250 + gap, dimension))
    time.sleep(8)

    def where(key):
        offset = server.collide(f"where {key}", dimension)
        match = server.wait(r"collision where ship=\S+ at (-?[\d.]+) (-?[\d.]+) (-?[\d.]+)", offset)
        return tuple(map(float, match.groups()))

    for key in ships:
        shields_down(server, key, dimension)
        if kind == "tempest" and (mode != "intercept" or key == ship):
            server.command(f"voidcraftdev helm {key} up")
            time.sleep(5)
        server.command(f"voidcraftdev helm {key} idle")
        if not ground:
            raise_by = 180 - where(key)[1]
            server.collide(f"target {key} raise {raise_by:.4f}", dimension, r"collision target=")
        for view in ("component", "power", "flight"):
            server.command(f"voidcraftdev inspect {view} {key}")
    time.sleep(2)
    x, y, z = where(ship)
    cx, cy, cz = x, (-45 if ground else y), z
    seconds = 5
    fill = None
    if ground:
        height, velocity = drop_approach(speed)
        launch = f"drop {ship} {height} {velocity}"
    elif pair:
        server.collide(f"target {ships[1]} opposing 0", dimension, r"collision target=")
        tx, ty, tz = where(ships[1])
        cx, cy, cz = tx, ty, tz
        seconds = math.dist((x, y, z), (tx, ty, tz)) / speed
        launch = f"ram {ship} {ships[1]} {speed}"
        if mode == "glance":
            launch = f"graze {ship} {ships[1]} {speed} 45"
        elif mode == "rotate":
            launch += " spin 0 0.18 0"
    else:
        # The disposable space pad is clear of the assembly site. Fill within vanilla's 32,768-cell limit.
        if mode == "overhead":
            cy = 250
            launch = f"ram {ship} {x} {cy} {z} {speed}"
            seconds = (cy - y) / speed
        else:
            cy = 110
            length = 24 if kind == "endeavour" else 53
            launch = pitch_launch(ship, (x, y, z), mode, speed, length, cy)
        top = cy + 8 if mode == "overhead" else cy - 8
        fill = prefix + f"fill {round(x)-29} {cy} {round(z)-29} {round(x)+29} {top} {round(z)+29}"
        server.wait("Successfully filled", server.command(fill + " minecraft:stone"))
    near = f"{cx-50} {cy+15} {cz-5}"
    if os.environ.get("COLLISION_CLIENT") == "1":
        server.command(prefix + f"tp CollisionCamera {cx-75} {cy+20} {cz-30} facing {cx} {cy} {cz}")
        time.sleep(4)
    prior = episodes(server)
    ticks = math.ceil(20 * seconds) + (800 if speed >= 100 or kind in ("tempest", "cosco") else 250)
    a1_record(server, evidence, case, launch, ticks, dimension, pilot=near)
    current = {k: v for k, v in episodes(server).items() if k not in prior and v["a"] == f"ship#{ship}"}
    server.command("voidcraftdev collision stats")
    for key in ships:
        for view in ("collision", "component", "power", "flight"):
            server.command(f"voidcraftdev inspect {view} {key}")
    path = OUT / evidence[-1]["report"]
    trace = [json.loads(line) for line in path.read_text().splitlines()]
    result = qualification_result(case, trace, current)
    if trace[0]["command"] != launch or trace[0]["bodies"] != list(map(int, ships)):
        result["problems"].append("recording does not match requested launch")
    evidence[-1]["qualification"] = result
    print("QUALIFICATION", json.dumps(result), flush=True)
    time.sleep(2)
    server.command("voidcraftdev scenario stop" if kind == "cosco" else "voidcraftdev ship despawn all")
    time.sleep(4)
    if fill:
        server.wait("Successfully filled|No blocks were filled",
                    server.command(fill + " minecraft:air replace minecraft:stone"))


def main():
    cases = sys.argv[1:] or CASES
    known = QUALIFICATION_CASES + ENDEAVOUR_CASES + CASES + A1_CASES + A2_CASES + A4_CASES + B3_CASES + B4_CASES + D3_CASES + B8_CASES \
        + C2_CASES + C9_CASES + C9_SHIP_CASES + B4_HULL_CASES + C2_HULL_CASES + D5_CASES
    if any(case not in known for case in cases):
        raise ValueError("cases: " + " ".join(known))
    repeats = int(os.environ.get("COLLISION_REPEATS", "3"))
    if not 1 <= repeats <= 3:
        raise ValueError("COLLISION_REPEATS must be 1..3")
    OUT.mkdir(parents=True, exist_ok=True)
    RUN.mkdir(exist_ok=True)
    tag = str(time.time_ns())
    log = OUT / f"server-{tag}.log"
    metadata = {"commit": os.environ.get("COLLISION_SOURCE_COMMIT") or
                subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip(),
                "cases": cases, "repeats": repeats, "host": socket.gethostname(),
                "java": subprocess.check_output(["java", "-version"], stderr=subprocess.STDOUT, text=True),
                "backendConfig": (RUN / "config/valkyrienskies/vs_core_server.json").read_text()
                if (RUN / "config/valkyrienskies/vs_core_server.json").exists() else "engine default"}
    (OUT / f"environment-{tag}.json").write_text(json.dumps(metadata, indent=2) + "\n")
    core = RUN / "config/valkyrienskies/vs-core-server.toml"
    collision_config = RUN / "config/voidcraft-collision.properties"
    paths = [RUN / "server.properties", RUN / "config/voidcraft-server.json", RUN / "eula.txt", core, collision_config]
    backups = {p: p.read_bytes() if p.exists() else None for p in paths}
    backend = os.environ.get("COLLISION_BACKEND")
    if backend:
        # #644: run the same cases on another of the pinned engine's backends; the file is restored on exit.
        if backend not in ("KRUNCH_CLASSIC", "KRUNCH_PHYSX", "KRUNCH_JOLT") or not core.exists():
            raise ValueError("COLLISION_BACKEND must name a pinned backend, after one boot has written " + str(core))
        text, count = re.subn(r'physicsBackend = "[A-Z_]+"', f'physicsBackend = "{backend}"', core.read_text())
        if count != 1:
            raise RuntimeError("cannot find physicsBackend in " + str(core))
        core.write_text(text)
    server = None
    recorder = None
    children = []
    reports = []
    evidence = []
    try:
        with socket.socket() as probe:
            probe.bind(("127.0.0.1", 0))
            port = probe.getsockname()[1]
        world = f"voidcraft-collision-{tag}"
        (RUN / "eula.txt").write_text("eula=true\n")
        (RUN / "config").mkdir(exist_ok=True)
        # Every gate a selected case needs, together: a mixed run (live run 48946904584) wrote only the first family's
        # file, so D3 ran without structuralShock and its shock could never happen.
        gates = []
        if any(case in B4_CASES + B4_HULL_CASES + C2_CASES + C2_HULL_CASES + C9_CASES + C9_SHIP_CASES + D3_CASES
               + D5_CASES for case in cases):
            gates.append("gate.shipTerrainDamage=true")
        if any(case in C2_CASES + C2_HULL_CASES + C9_SHIP_CASES for case in cases):
            gates.append("gate.shipShipDamage=true")
        if any(case in C9_CASES + C9_SHIP_CASES for case in cases):
            gates.append("gate.scrapeDamage=true")
        if any(case in D3_CASES for case in cases):
            gates.append("gate.structuralShock=true")
        if any(case in D5_CASES for case in cases):
            gates.append("gate.crewEffects=true")
        # Every implemented gate is on by default since 2026-12-12 (owner decision D-18), so each case names the
        # gates it measures and switches the rest off explicitly.
        named = {line.split("=")[0] for line in gates}
        offs = [f"{key}=false" for key in IMPLEMENTED_GATES if key not in named]
        if any(case in QUALIFICATION_CASES for case in cases):
            if not all(case in QUALIFICATION_CASES for case in cases):
                raise ValueError("run full-hull qualification separately with default gates")
            collision_config.write_text("version=1\n")
        elif any(case in ENDEAVOUR_CASES for case in cases):
            if not all(case in ENDEAVOUR_CASES for case in cases):
                raise ValueError("run Endeavour measurements separately with default gates")
            collision_config.write_text("version=1\n")
        elif gates:
            collision_config.write_text(B4_CONFIG.replace("gate.shipTerrainDamage=true\n",
                                                          "\n".join(gates + offs) + "\n"))
        elif any(case in A2_CASES + A4_CASES for case in cases):
            collision_config.write_text("version=1\ncaps.max_impact_speed=300\n" + "\n".join(offs) + "\n")
        else:
            # A6/A1/B3/B8 measure motion and contacts only: no collision may change a hull.
            collision_config.write_text("version=1\n" + "\n".join(offs) + "\n")
        # #644: COLLISION_WORLD_RESIDENCY=false turns off Voidcraft's own world-chunk tickets (ADR-0030), so a hull can
        # reach terrain nobody holds loaded. Default: as shipped.
        residency = os.environ.get("COLLISION_WORLD_RESIDENCY", "true")
        if residency not in ("true", "false"):
            raise ValueError("COLLISION_WORLD_RESIDENCY must be true or false")
        (RUN / "config/voidcraft-server.json").write_text(
            '{"schema":1,"profile":"development","devCommands":true,"vs":{"worldResidency":' + residency + '}}\n')
        natural = any(case.startswith("endeavour-mountain-") for case in cases)
        if natural and not all(case.startswith("endeavour-mountain-") for case in cases):
            raise ValueError("natural mountain cases need a separate generated overworld")
        terrain = "normal" if natural else "flat"
        (RUN / "server.properties").write_text(
            f"level-name={world}\nlevel-seed=659\nlevel-type=minecraft\\:{terrain}\ngenerate-structures=false\n"
            f"server-ip=127.0.0.1\nserver-port={port}\nonline-mode=false\nenforce-secure-profile=false\n"
            "view-distance=8\nsimulation-distance=8\nmax-players=2\nspawn-protection=0\n"
            "spawn-npcs=false\nspawn-animals=false\nspawn-monsters=false\nsync-chunk-writes=false\n")
        MANIFEST.update(path=OUT / f"feasibility-{tag}.json",
                        head={"environment": f"environment-{tag}.json", "serverLog": log.name})
        if "b4-bedrock-strake-80" in cases:
            if len(cases) != 1:
                raise ValueError("run the two-unit bedrock slice test separately")
            os.environ["COLLISION_RANGE_SMALL_SLICES"] = "1"
        server = Server(log, cases)
        server.world_dir = RUN / world
        server.wait("For help, type", timeout=900)
        metadata["backendConfig"] = {p.name: p.read_text() for p in (RUN / "config/valkyrienskies").glob("*.toml")
                                     if p.name in ("vs-core-server.toml", "valkyrienskies-server.toml")}
        (OUT / f"environment-{tag}.json").write_text(json.dumps(metadata, indent=2) + "\n")
        participant_log = (OUT / f"participant-{tag}.log").open("w")
        children.append(subprocess.Popen([sys.executable, "-u", "scripts/collision-range-participant.py", str(port)],
                                         cwd=ROOT, stdout=participant_log, stderr=subprocess.STDOUT))
        server.wait("CollisionPilot joined the game", timeout=90)
        server.command("gamemode spectator CollisionPilot")
        server.command("gamerule doDaylightCycle false")
        server.command("time set 1000")
        if os.environ.get("COLLISION_CLIENT") == "1":
            if not shutil.which("Xvfb"):
                raise RuntimeError("COLLISION_CLIENT=1 requires Xvfb")
            display = next(f":{i}" for i in range(101, 150) if not pathlib.Path(f"/tmp/.X11-unix/X{i}").exists())
            children.append(subprocess.Popen(["Xvfb", display, "-screen", "0", "1280x720x24", "-nolisten", "tcp"],
                                             stdout=(OUT / f"xvfb-{tag}.log").open("w"), stderr=subprocess.STDOUT))
            camera = RUN / "collision-camera"
            camera.mkdir(exist_ok=True)
            (camera / "options.txt").write_text("onboardAccessibility:false\npauseOnLostFocus:false\nrenderDistance:8\n"
                                               "tutorialStep:none\nshowSubtitles:true\njoinedFirstServer:true\nchatVisibility:2\n"
                                               "skipMultiplayerWarning:true\n")
            env = dict(os.environ, DISPLAY=display)
            children.append(subprocess.Popen(["./gradlew", "runClient", "--no-daemon", "--console=plain",
                                               "--args=--gameDir " + str(camera) + " --username CollisionCamera"
                                               f" --quickPlayMultiplayer 127.0.0.1:{port}"], cwd=ROOT, env=env,
                                              stdout=(OUT / f"camera-{tag}.log").open("w"), stderr=subprocess.STDOUT))
            global CAMERA_LOG
            CAMERA_LOG = OUT / f"camera-{tag}.log"
            server.wait("CollisionCamera joined the game", timeout=900, camera=children[-1])
            server.command("gamemode spectator CollisionCamera")
            if os.environ.get("COLLISION_VIDEO") == "1":
                time.sleep(15)  # let the client finish loading terrain before the first frame
                recorder = FrameRecorder(display, OUT / f"crashes-{tag}.mp4", OUT / f"ffmpeg-{tag}.log")
                print("CAMERA START", time.time(), flush=True)
        for repeat in range(repeats):
            for case in cases:
                print(f"RUN {case} repeat={repeat + 1}/{repeats}", flush=True)
                server.collide("reset", expect=r"collision reset .*remaining=0")
                dimension = "minecraft:overworld" if case in ("drop", "rest") else "voidcraft:space"
                server.command(f"execute in {dimension} run tp CollisionPilot 0 90 20")
                if os.environ.get("COLLISION_CLIENT") == "1" and case not in ENDEAVOUR_CASES:
                    server.command(f"execute in {CAMERA_DIMENSION.get(case, dimension)} run tp CollisionCamera "
                                   + CAMERA_POSE.get(case, "20 90 -20 45 15"))
                if case in QUALIFICATION_CASES:
                    qualify_case(server, case, evidence)
                elif case in ENDEAVOUR_CASES:
                    endeavour_case(server, case, evidence)
                elif case.startswith("a1-"):
                    feasibility(server, case, evidence)
                elif case in A2_CASES:
                    a2_witness_cases(server, case, evidence)
                elif case in A4_CASES:
                    a4_episode_cases(server, case, evidence, RUN / world / "voidcraft" / "collision")
                elif case in B3_CASES:
                    b3_ground_cases(server, case, evidence)
                elif case in B8_CASES:
                    b8_mass_cases(server, case, evidence)
                elif case in C9_CASES:
                    c9_slide_cases(server, case, evidence)
                elif case in C9_SHIP_CASES:
                    c9_graze_cases(server, case, evidence)
                elif case in B4_CASES:
                    b4_crash_cases(server, case, evidence)
                elif case in B4_HULL_CASES:
                    b4_hull_cases(server, case, evidence)
                elif case in C2_HULL_CASES:
                    c2_hull_cases(server, case, evidence)
                elif case in D3_CASES:
                    d3_shock_cases(server, case, evidence)
                elif case in D5_CASES:
                    d5_crew_cases(server, case, evidence)
                elif case in C2_CASES:
                    c2_ram_cases(server, case, evidence)
                elif case in ("drop", "rest"):
                    server.collide("fixture stone 0 80 0", dimension, r"collision fixture=stone")
                    ship = server.hull(dimension=dimension, y=100)
                    reports.append(server.record(f"drop {ship} 10", 300, dimension))
                    if case == "rest":
                        reports.append(server.record(f"rest {ship}", 10000, dimension))
                elif case == "miss":
                    ship = server.hull()
                    target = server.hull(z=40)
                    server.collide(f"target {target} stationary 0", expect=r"collision target=")
                    reports.append(server.record(f"ram {ship} {target} 10 offset 12 0 0", 200))
                elif case.startswith("speed"):
                    speed = int(case[5:])
                    server.collide("fixture wall 0 72 48", expect=r"collision fixture=wall")
                    ship = server.hull()
                    reports.append(server.record(f"ram {ship} 0 80 48 {speed}", int(4400 / speed) + 240))
                elif case == "commands":
                    command_checks(server)
                if children[0].poll() is not None:
                    raise RuntimeError("physics activation participant exited")
                if os.environ.get("COLLISION_CLIENT") == "1":
                    frames = OUT / f"camera-{tag}"
                    frames.mkdir(exist_ok=True)
                    grab_still(display, frames / f"{case}-{repeat + 1}.png")
        server.collide("reset", expect=r"collision reset .*remaining=0")
        server.command("stop")
        if server.process.wait(timeout=120) != 0:
            raise RuntimeError("dedicated server shutdown failed")
        if evidence:
            manifest = OUT / f"feasibility-{tag}.json"
            manifest.write_text(json.dumps({"environment": f"environment-{tag}.json", "serverLog": log.name,
                                            "cases": evidence}, indent=2) + "\n")
            print("FEASIBILITY-MANIFEST " + str(manifest), flush=True)
        if any(case in ENDEAVOUR_CASES for case in cases):
            analyzer = ROOT / "verification/endeavour-collisions/measure.py"
            with (OUT / f"endeavour-{tag}.json").open("w") as result:
                return subprocess.run([sys.executable, str(analyzer), str(manifest), "--check", "--acceptance"],
                                      stdout=result).returncode
        if any(case in QUALIFICATION_CASES for case in cases):
            return int(any(row["qualification"]["problems"] for row in evidence))
        a2 = [row for row in evidence if row["label"].startswith("a2-")]
        witnesses_passed = judge_witnesses(a2) if a2 else True
        b3 = [row for row in evidence if row["label"] in B3_CASES and "ground" in row]
        if b3:
            witnesses_passed = judge_ground(b3) and witnesses_passed
        b4 = [row for row in evidence if row["label"] in B4_CASES + B4_HULL_CASES and "committed" in row]
        if b4:
            witnesses_passed = judge_crashes(b4) and witnesses_passed
        d3 = [row for row in evidence if row["label"] in D3_CASES and "shocks" in row]
        if d3:
            witnesses_passed = judge_shocks(d3) and witnesses_passed
        d5 = [row for row in evidence if row["label"] in D5_CASES and "felt" in row]
        if d5:
            witnesses_passed = judge_crew(d5) and witnesses_passed
        c2 = [row for row in evidence if row["label"] in C2_CASES + C2_HULL_CASES and "committed" in row]
        if c2:
            witnesses_passed = judge_rams(c2) and witnesses_passed
        c9 = [row for row in evidence if row["label"] in C9_CASES and "scrapes" in row]
        if c9:
            witnesses_passed = judge_scrapes(c9) and witnesses_passed
        grazes = [row for row in evidence if row["label"] in C9_SHIP_CASES and "scrapes" in row]
        if grazes:
            witnesses_passed = judge_grazes(grazes) and witnesses_passed
        a4 = [row for row in evidence if row["label"] in A4_CASES]
        if a4:
            witnesses_passed = judge_episodes(a4) and witnesses_passed
        if reports:
            command = [sys.executable, "scripts/collision-range-judge.py", "--repetitions", str(repeats),
                       *map(str, reports)]
            result = subprocess.run(command, cwd=ROOT, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
            print(result.stdout)
            (OUT / f"judge-{tag}.txt").write_text(result.stdout)
            (OUT / f"matrix-{tag}.json").write_text(json.dumps({
                "environment": f"environment-{tag}.json", "serverLog": log.name,
                "acceptanceReports": [p.name for p in reports], "repetitions": repeats,
                "cases": cases, "judgeExit": result.returncode}, indent=2) + "\n")
            return result.returncode or int(not witnesses_passed)
        return int(not witnesses_passed)
    finally:
        if recorder:
            recorder.stop()
        if server and server.process.poll() is None:
            with contextlib.suppress(Exception):
                server.command("voidcraftdev collide reset")
                server.command("stop")
                server.process.wait(timeout=90)
            if server.process.poll() is None:
                server.process.terminate()
        for child in reversed(children):
            if child.poll() is None:
                child.terminate()
                with contextlib.suppress(subprocess.TimeoutExpired):
                    child.wait(timeout=15)
        # Loom launches Minecraft in its own session. Stop only this harness's camera game directory.
        camera_argument = "--gameDir " + str(RUN / "collision-camera")
        for line in subprocess.check_output(["ps", "-eo", "pid,args"], text=True).splitlines():
            if camera_argument in line and "net.fabricmc.devlaunchinjector.Main" in line:
                with contextlib.suppress(ProcessLookupError):
                    os.kill(int(line.split()[0]), 15)
        for path, content in backups.items():
            if content is None:
                path.unlink(missing_ok=True)
            else:
                path.write_bytes(content)


def ffmpeg_executable():
    """A system ffmpeg, or the static binary the imageio-ffmpeg wheel ships (it has x11grab)."""
    executable = shutil.which("ffmpeg")
    if executable is None:
        try:
            import imageio_ffmpeg
            executable = imageio_ffmpeg.get_ffmpeg_exe()
        except ImportError as missing:
            raise RuntimeError("COLLISION_CLIENT=1 needs ffmpeg or the imageio-ffmpeg package") from missing
    return executable


def grab_still(display, path):
    """One frame of the camera client's X display, by ffmpeg's x11grab (no Python imaging library needed)."""
    subprocess.run([ffmpeg_executable(), "-nostdin", "-y", "-loglevel", "error", "-f", "x11grab", "-i", display,
                    "-frames:v", "1", str(path)], check=True, timeout=60)


class FrameRecorder:
    """COLLISION_VIDEO=1: films the camera client's X display with ffmpeg's x11grab into an H.264 file."""

    RATE = 15

    def __init__(self, display, video, log):
        self.process = subprocess.Popen([ffmpeg_executable(), "-y", "-loglevel", "error", "-f", "x11grab",
                                         "-framerate", str(self.RATE), "-i", display, "-vf",
                                         "scale=1280:720", "-c:v", "libx264", "-preset", "veryfast", "-crf", "26",
                                         "-pix_fmt", "yuv420p", str(video)], stdin=subprocess.PIPE,
                                        stdout=log.open("w"), stderr=subprocess.STDOUT)

    def stop(self):
        # "q" asks ffmpeg to finish the file cleanly, so the MP4 gets its index.
        with contextlib.suppress(Exception):
            self.process.stdin.write(b"q")
            self.process.stdin.flush()
            self.process.wait(timeout=60)
        if self.process.poll() is None:
            self.process.terminate()
            with contextlib.suppress(Exception):
                self.process.wait(timeout=30)


MANIFEST = {}
# COLLISION_VIDEO=1 (with COLLISION_CLIENT=1): where the camera stands for each case, side-on to the impact.
GROUND_VIEW = "-15 87 -9 facing 0 82 0"
SHIP_VIEW = "-26 84 22 facing 0 80 24"
WALL_VIEW = "-26 84 34 facing 0 80 36"
CAMERA_POSE = {"drop": GROUND_VIEW, "rest": GROUND_VIEW, "a1-ground": GROUND_VIEW, "a2-ground": GROUND_VIEW,
               "a4-ground": GROUND_VIEW, "a2-ships": SHIP_VIEW, "a4-ships": SHIP_VIEW,
               **{case: SHIP_VIEW for case in C2_CASES + C9_SHIP_CASES}, "a1-ships": SHIP_VIEW,
               "miss": SHIP_VIEW, "a2-wall": WALL_VIEW, "a2-thin": WALL_VIEW, "a1-wall": WALL_VIEW,
               **{f"speed{v}": WALL_VIEW for v in (5, 10, 30, 100, 300)}}
# Real hulls: side-on to an Endeavour or Strake dropped at z = 400, and to the ram between z = 250 and 450.
HULL_GROUND_VIEW = "-70 -35 400 facing 0 -50 400"
HULL_SHIP_VIEW = "-110 135 350 facing 0 120 350"
CAMERA_POSE.update({case: HULL_GROUND_VIEW for case in B4_HULL_CASES + D5_CASES})
CAMERA_POSE.update({case: HULL_SHIP_VIEW for case in C2_HULL_CASES})
GROUND_CASES = {"drop", "rest", "a1-ground", "a2-ground", "a4-ground", *B3_CASES, *B4_CASES, *D3_CASES, *C9_CASES,
                *B4_HULL_CASES, *D5_CASES}
CAMERA_POSE.update({case: GROUND_VIEW for case in B3_CASES + B4_CASES + D3_CASES + C9_CASES})
CAMERA_DIMENSION = {case: "minecraft:overworld" for case in GROUND_CASES}


def a1_record(server, evidence, label, request, ticks, dimension="voidcraft:space", during=None, pilot="0 90 20"):
    """One feasibility recording. `during(server)` runs after the case starts (block removal)."""
    server.command(f"execute in {dimension} run tp CollisionPilot {pilot}")
    server.collide(f"record {ticks}", dimension, r"collision recording duration=")
    offset = server.collide(request, dimension)
    report = server.wait(r"collision started report=(range-[\w-]+\.jsonl)", offset)[1]
    if during:
        during(server)
    server.wait(r"COLLISION-REPORT .*" + re.escape(report) + r" reason=complete", offset,
                timeout=max(180, ticks / 20 * 3))
    evidence.append({"label": label, "request": request, "dimension": dimension, "report": report})
    print(f"{'A2' if label.startswith('a2-') else 'A1'} {label} -> {report}", flush=True)
    if MANIFEST:  # Rewritten after every recording, so an aborted run keeps what it measured.
        MANIFEST["path"].write_text(json.dumps(dict(MANIFEST["head"], cases=evidence), indent=2) + "\n")


def a1_spawned(server, kind, x, y, z):
    offset = server.command(f"execute in minecraft:overworld run voidcraftdev ship spawn {kind} {x} {y} {z}")
    found = server.wait(r"spawned as ship#(\d+) at cell\((-?\d+), (-?\d+), (-?\d+)\)", offset, timeout=900)
    server.wait(r"lifecycle ship " + found[1] + r" ACTIVE", 0, timeout=60)
    return found[1], int(found[2]), int(found[3]), int(found[4])


def b3_ground_cases(server, case, evidence):
    """One contact against a range fixture in the overworld; the inspector's ground line names it."""
    ground = "minecraft:overworld"
    before = episodes(server)
    parts = case.split("-")
    speed = float(parts[-1])
    if parts[1] == "drop":
        server.collide(f"fixture {parts[2]} 0 80 0", ground, r"collision fixture=")
        ship = server.hull(dimension=ground, y=100)
        time.sleep(6)
        a1_record(server, evidence, case, f"drop {ship} 10 -{speed:g}", 220, ground)
    elif parts[1] == "overhang":
        # The roof is 12 above the pad; a hull rising at speed strikes it from below.
        server.collide("fixture overhang 0 80 0", ground, r"collision fixture=")
        ship = server.hull(dimension=ground, y=84)
        time.sleep(6)
        a1_record(server, evidence, case, f"ram {ship} 0 110 0 {speed:g}", 200, ground)
    elif parts[1] == "ramp":
        server.collide("fixture ramp 0 80 0", ground, r"collision fixture=")
        ship = server.hull(dimension=ground, z=-12, y=82)
        time.sleep(6)
        a1_record(server, evidence, case, f"ram {ship} 0 82 30 {speed:g}", 200, ground)
    else:
        # A 100 m/s pass 10 m over a stone pad: no ground contact may be invented.
        server.collide("fixture stone 0 80 0", ground, r"collision fixture=")
        ship = server.hull(dimension=ground, z=-40, y=91)
        time.sleep(6)
        a1_record(server, evidence, case, f"ram {ship} 0 91 60 {speed:g}", 120, ground)
    new = {key: row for key, row in episodes(server).items() if key not in before
           and "ship#" + str(ship) in (row["a"], row["b"]) and row["b"] == "terrain"}
    named = {}
    for key in new:
        offset = server.command(f"voidcraftdev inspect collision {ship} {key}")
        server.wait(r"closure #647:", offset, timeout=30)
        output = "".join(server.lines[offset:])
        match = re.search(r"ground #650: (\w+) facing=(\w+) surface=(\w+)", output)
        named[key] = match.groups() if match else None
    row = {"label": case, "ship": "ship#" + str(ship), "episodes": sorted(new), "ground": named}
    evidence.append(row)
    print("B3 " + json.dumps(row), flush=True)
    server.collide("reset", expect=r"collision reset .*remaining=0")


def crash_counters(server):
    """The ground-crash driver's counters from `collision stats`: committed slices, joules and crushed cells."""
    offset = server.command("voidcraftdev collision stats")
    server.wait(r"ground crash #651:", offset, timeout=30)
    text = "".join(server.lines[offset:])
    match = re.search(r"ground crash #651: committed=(\d+) joules=(\d+) cells=(\d+)", text)
    return tuple(int(value) for value in match.groups()) if match else (0, 0, 0)


def b4_crash_cases(server, case, evidence):
    """Drop a hull onto a pad with ship-terrain damage on, then read what P7/P8 committed and the hull's blocks."""
    ground = "minecraft:overworld"
    _, _, surface, speed = case.split("-")
    server.collide(f"fixture {surface} 0 80 0", ground, r"collision fixture=")
    ship = server.hull(dimension=ground, y=100)
    time.sleep(6)
    before = crash_counters(server)
    a1_record(server, evidence, case, f"drop {ship} 10 -{float(speed):g}", 260, ground)
    time.sleep(3)
    after = crash_counters(server)
    offset = server.command("voidcraftdev collision stats")
    server.wait(r"ground crash #651:", offset, timeout=30)
    time.sleep(1)
    outcomes = [line.strip() for line in server.lines[offset:] if "episode=" in line and "joules=" in line]
    row = {"label": case, "ship": "ship#" + str(ship), "committed": after[0] - before[0],
           "joules": after[1] - before[1], "cells": after[2] - before[2], "outcomes": outcomes[-6:]}
    evidence.append(row)
    print("B4 " + json.dumps(row), flush=True)
    time.sleep(4)  # hold the wreck in frame for the film
    server.collide("reset", expect=r"collision reset .*remaining=0")


def shields_down(server, ship, dimension):
    """Stand a real hull's whole shield down as Tactical's ON/OFF control does: a bubble would take the blow."""
    server.collide(f"shields {ship} off", dimension, r"collision shields ship=\S+ up=false")


def mountain_route(server):
    """Survey the natural north slope in a disposable seeded overworld. No terrain is placed or cleared."""
    offset = server.command("execute positioned 0 160 0 run locate biome minecraft:jagged_peaks")
    biome = server.wait(r"jagged_peaks.*?\[(-?\d+), [~\d-]+, (-?\d+)\]", offset, timeout=180)
    x, z = map(int, biome.groups())
    corridor = f"{x-40} {z-375} {x+40} {z+60}"
    server.command("forceload add " + corridor)
    offset = server.command(f"tp CollisionPilot {x} 240 {z-100}")
    server.wait("Teleported CollisionPilot", offset)
    time.sleep(8)
    samples = {}
    for at in range(z-368, z+57, 8):
        for _ in range(15):
            offset = server.command(f"execute positioned {x} 0 {at} positioned over world_surface"
                                    " run tp CollisionPilot ~ ~ ~")
            try:
                pos = server.wait(r"Teleported CollisionPilot to [-.\d]+, ([-.\d]+),", offset, timeout=2)
                samples[at] = int(float(pos[1]))
                break
            except TimeoutError:
                continue
        else:
            raise RuntimeError(f"no resident height at {x}, {at}")
    routes = []
    for final, summit in samples.items():
        if final < z-216:
            continue
        surface = max(h for at, h in samples.items() if final-144 <= at <= final-56)
        routes.append((summit-surface, final, summit, surface))
    rise, final, summit, surface = max(routes)
    if rise < 18:
        raise RuntimeError(f"no unobstructed northern approach at {x} {z}: {samples}")
    altitude = round((surface+summit)/2) + 6
    print("MOUNTAIN", x, z, "approach", final, altitude, "profile", samples, flush=True)
    return x, final, altitude, corridor


def endeavour_case(server, case, evidence):
    """Production defaults. Bow to bow at the requested closing speed, or bow into a thick stone cliff."""
    _, mode, value = case.split("-")
    speed = int(value)
    two = mode in ENDEAVOUR_SHIPS
    space = "voidcraft:space"
    mountain = mode == "mountain"
    dimension = "minecraft:overworld" if mountain or mode == "cliff" else space
    height = 95 if mode == "cliff" else 165
    near = f"-35 {height} 335"
    if two and (speed >= 50 or speed == 10):
        near = "-30 165 398"
        server.command(f"execute in {space} run forceload add -40 210 40 555")
    if mountain:
        mx, mz, height, chunks = mountain_route(server)
        near = f"{mx-35} {height+20} {mz-50}"
    if os.environ.get("COLLISION_CLIENT") == "1":
        center = 401 if mode == "pair" and (speed >= 100 or speed == 10) else 341
        if two and mode != "pair":
            center = 475 if speed >= 50 else 355
        if mountain:
            server.command(f"tp CollisionCamera {mx-66} {height+15} {mz-42} facing {mx} {height} {mz-20}")
        else:
            server.command(f"execute in {dimension} run tp CollisionCamera -56 {height+10} {center-18}"
                       f" facing 0 {height} {center}")
    server.command(f"execute in {dimension} run tp CollisionPilot {near}")
    a = (spawned_in(server, "endeavour", mx, height+20, mz-163, dimension) if mountain else
         spawned_in(server, "endeavour", 0, 120, 250, dimension))
    ships = [a]
    if two:
        target_z = 450 if speed == 10 or speed >= 100 or mode != "pair" and speed >= 50 else 330
        kind = "strake" if mode == "strake" else "endeavour"
        ships.append(spawned_in(server, kind, 0, 120, target_z, space))
    time.sleep(2)
    for ship in ships:
        if mode == "shield":
            server.collide(f"shields {ship} on", dimension, r"collision shields ship=\S+ up=true")
        else:
            shields_down(server, ship, dimension)
        if mode == "polarized":
            server.command(f"voidcraftdev defense {ship} polarize on")
        server.command(f"voidcraftdev helm {ship} idle")
        # In space, stage both ships well clear of their assembly pads before assigning velocity.
        if dimension == space:
            server.collide(f"target {ship} raise 40", dimension, r"collision target=")
    time.sleep(1)
    offset = server.collide(f"where {a}", dimension)
    at = server.wait(r"collision where ship=\S+ at (-?[\d.]+) (-?[\d.]+) (-?[\d.]+)", offset)
    x, y, z = map(float, at.groups())
    if mountain:
        launch = f"ram {a} {x} {y} {mz} {speed} offset {mx-x:.4f} {height-y:.4f} {mz-112-z:.4f}"
    elif not two:
        wall = round(z) + 36
        chunks = f"-48 {wall-215} 48 {wall+24}"
        server.command(f"execute in {dimension} run forceload add {chunks}")
        time.sleep(1)
        fill = f"execute in {dimension} run fill -22 {height-18} {wall} 22 {height+18} {wall+15}"
        offset = server.command(fill + " minecraft:stone")
        server.wait("Successfully filled|No blocks were filled", offset, timeout=12)
        time.sleep(1)
        # Launch level, clear of the ground, with enough approach time for post-teleport physics.
        # In gravity the slow runs need a shorter gap to avoid dropping below the cliff.
        runup = min(150, max(2, speed * (1.3 if speed >= 100 else 0.6)))
        if mode == "wall" and speed in (5, 10):
            runup = speed * 5
        dz = wall - z - 23.6 - runup
        launch = f"ram {a} {x} {y} {wall} {speed} offset 0 {height-y:.4f} {dz:.4f}"
    else:
        target_speed = speed / 2 if mode == "pair" else 0
        launch = f"ram {a} {ships[1]} {speed - target_speed}"
        if mode == "offset":
            launch += " offset 0 1 0"
        if mode == "glance":
            launch = f"graze {a} {ships[1]} {speed} 45"
        if mode == "rotate":
            launch += " spin 0 0.18 0"
    print("BEGIN", case, ships, flush=True)
    for ship in ships:
        for view in ("defense", "component", "power", "flight"):
            server.command(f"voidcraftdev inspect {view} {ship}")
    time.sleep(0.5)
    if os.environ.get("COLLISION_CLIENT") == "1":
        print("CAMERA LAUNCH", case, time.time(), flush=True)
    if two:
        facing = "stationary" if mode in ("stern", "strake") else "opposing"
        server.collide(f"target {ships[1]} {facing} {target_speed}", space, r"collision target=")
    ticks = 78 + int(800 / speed) if mode == "pair" else 65
    if two and mode != "pair":
        ticks = 150 + int(800 / speed)
    # Record past separation. A paid front can still be progressing after both ships have rebounded.
    ticks = max(ticks, 800 if speed >= 200 else 540 if speed >= 100 else 250 if speed >= 50 else 130)
    if two and (speed == 10 or mode in ("shield", "polarized")):
        ticks = max(ticks, 420)
    elif mode == "wall" and speed in (5, 10):
        ticks = max(ticks, 230)
    a1_record(server, evidence, case, launch, ticks, dimension, pilot=near)
    server.command("voidcraftdev collision stats")
    ledgers = episodes(server)
    candidates = [key for key, ledger in ledgers.items() if ledger["a"] == f"ship#{a}"]
    largest = max(candidates, key=lambda key: ledgers[key]["generated"], default=None)
    if largest:
        # The wreck may have settled onto the ground. Query the primary pulse by ID before inspecting the last touch.
        server.command(f"voidcraftdev inspect collision {a} {largest}")
    if mode == "offset" and os.environ.get("COLLISION_EXPIRY") == "1":
        # Keep the world live and the helm idle past the 1,200-tick pending horizon.
        time.sleep(65)
        server.command("voidcraftdev collision episodes")
    for ship in ships:
        for view in ("collision", "defense", "component", "power", "flight"):
            server.command(f"voidcraftdev inspect {view} {ship}")
        server.command(f"voidcraftdev helm {ship} forward")
    time.sleep(1)
    for ship in ships:
        server.command(f"voidcraftdev inspect flight {ship}")
    time.sleep(0.5)
    server.command("voidcraftdev ship despawn all")
    time.sleep(2)
    # Vanilla fill in this disposable world is outside the collision fixture registry.
    # Leaving stone here intercepts both ships in a subsequent pair run.
    if two and (speed >= 50 or speed == 10):
        server.command(f"execute in {space} run forceload remove -40 210 40 555")
    if mountain:
        server.command("forceload remove " + chunks)
    elif not two:
        offset = server.command(fill + " minecraft:air replace minecraft:stone")
        server.wait("Successfully filled", offset, timeout=12)
        server.command(f"execute in {dimension} run forceload remove {chunks}")


def b4_hull_cases(server, case, evidence):
    """Drop a real Endeavour or Strake, shields down, onto the overworld ground; read what P7/P8 committed."""
    ground = "minecraft:overworld"
    _, pad, kind, speed = case.split("-")
    near = "-40 -40 400"
    server.command(f"execute in {ground} run tp CollisionPilot {near}")
    ship, x, y, z = a1_spawned(server, kind, 0, -60, 400)
    if pad == "bedrock":
        offset = server.command(f"fill {x-24} {y-1} {z-53} {x+24} {y-1} {z+53} minecraft:bedrock")
        server.wait(r"Successfully filled", offset, timeout=15)
    time.sleep(8)
    shields_down(server, ship, ground)
    # Her Helm's hover assist holds her weight (ADR-0064): left armed it caught the first live drop in mid-air and set
    # her down at 10 m/s. Idle releases the stick with support off, as a pilot letting go does, so she falls.
    server.command(f"voidcraftdev helm {ship} idle")
    time.sleep(1)
    previous = episodes(server) if pad == "bedrock" else {}
    before = crash_counters(server)
    a1_record(server, evidence, case, f"drop {ship} 20 -{float(speed):g}", 300, ground, pilot=near)
    time.sleep(3)
    after = crash_counters(server)
    offset = server.command("voidcraftdev collision stats")
    server.wait(r"ground crash #651:", offset, timeout=30)
    time.sleep(1)
    outcomes = [line.strip() for line in server.lines[offset:] if "episode=" in line and "joules=" in line]
    row = {"label": case, "ship": "ship#" + str(ship), "committed": after[0] - before[0],
           "joules": after[1] - before[1], "cells": after[2] - before[2], "outcomes": outcomes[-6:]}
    trace = [json.loads(line) for line in (OUT / evidence[-1]["report"]).read_text().splitlines()]
    row.update(normal_failures(trace, int(ship)))
    if pad == "bedrock":
        current = episodes(server)
        row["impacts"] = [item for key, item in current.items() if key not in previous
                          and item["a"] == row["ship"] and item["b"] == "terrain" and item["pulses"]]
        end = trace[-1]
        physics = [r for r in trace if r["type"] == "physics"]
        row["complete"] = (end["type"] == "end" and end["reason"] == "complete" and end["ticks"] == 300
                           and not any(end[key] for key in ("dropped", "contactsDropped", "writerDropped"))
                           and all(b["step"] == a["step"] + 1 for a, b in zip(physics, physics[1:])))
        row["balanced"] = "ledger-mismatches=0" in "".join(server.lines[offset:])
        row["refused"] = any("refused" in line or "rolled back" in line for line in outcomes)
        speeds = [math.hypot(*r["velocity"]) for r in physics]
        peak = max(range(len(speeds)), key=speeds.__getitem__)
        hit = next(i for i in range(1, len(speeds)) if speeds[i-1] > 70 and speeds[i] < speeds[i-1] - 1)
        row.update(approach=speeds[hit-1], rebound=max(speeds[hit:]), peakStep=physics[peak]["step"])
    evidence.append(row)
    print("B4 " + json.dumps(row), flush=True)
    time.sleep(4)  # hold the wreck in frame for the film
    server.command("voidcraftdev ship despawn all")
    time.sleep(3)


def c2_hull_cases(server, case, evidence):
    """Ram a real Endeavour into a real Strake at rest in space, both shields down; read what both committed."""
    space = "voidcraft:space"
    speed = int(case.split("-")[-1])
    near = "-60 125 350"
    rammer = spawned_in(server, "endeavour", 0, 120, 250, space)
    target = spawned_in(server, "strake", 0, 120, 450, space)
    time.sleep(8)
    shields_down(server, rammer, space)
    shields_down(server, target, space)
    server.collide(f"target {target} stationary 0", space, r"collision target=")
    before = ram_counters(server)
    a1_record(server, evidence, case, f"ram {rammer} {target} {speed}", int(200 * 20 / speed) + 200, space,
              pilot=near)
    time.sleep(3)
    after = ram_counters(server)
    offset = server.command("voidcraftdev collision stats")
    server.wait(r"ship crash #669:", offset, timeout=30)
    time.sleep(1)
    outcomes = [line.strip() for line in server.lines[offset:] if "episode=" in line and "joulesA=" in line]
    delta = [a - b for a, b in zip(after, before)]
    row = {"label": case, "rammer": "ship#" + str(rammer), "target": "ship#" + str(target), "committed": delta[0],
           "joulesA": delta[1], "joulesB": delta[2], "cellsA": delta[3], "cellsB": delta[4],
           "outcomes": outcomes[-6:]}
    evidence.append(row)
    print("C2 " + json.dumps(row), flush=True)
    time.sleep(4)
    server.command("voidcraftdev ship despawn all")
    time.sleep(3)


def spawned_in(server, kind, x, y, z, dimension):
    offset = server.command(f"execute in {dimension} run voidcraftdev ship spawn {kind} {x} {y} {z}")
    found = server.wait(r"spawned as ship#(\d+) at cell", offset, timeout=900)
    server.wait(r"lifecycle ship " + found[1] + r" ACTIVE", 0, timeout=60)
    return found[1]


def d3_shock_cases(server, case, evidence):
    """Drop a plate hull carrying a main engine onto stone with structural shock on; read the engine's strikes."""
    ground = "minecraft:overworld"
    speed = case.split("-")[-1]
    server.collide("fixture stone 0 80 0", ground, r"collision fixture=")
    ship = server.hull(material="hull_plate_engine", dimension=ground, y=100)
    # Live run 48945800745: discovering the engine stalled the server for about 15 s, so a drop 6 s after assembly
    # landed inside the engine's load freeze (LOAD_FREEZE witnesses) and opened no episode. Wait it out.
    time.sleep(30)
    a1_record(server, evidence, case, f"drop {ship} 10 -{float(speed):g}", 260, ground)
    time.sleep(3)
    offset = server.command("voidcraftdev collision stats")
    server.wait(r"ground crash #651:", offset, timeout=30)
    time.sleep(1)
    text = "".join(server.lines[offset:])
    match = re.search(r"ground crash #651: committed=(\d+) joules=(\d+) cells=(\d+).*?shocks=(\d+) shockJoules=(\d+)",
                      text)
    committed, joules, cells, shocks, shock_joules = (int(v) for v in match.groups()) if match else (0, 0, 0, 0, 0)
    strikes = [line.strip() for line in server.lines[offset:] if "shock voidcraft:main_engine" in line]
    row = {"label": case, "ship": "ship#" + str(ship), "committed": committed, "joules": joules, "cells": cells,
           "shocks": shocks, "shockJoules": shock_joules, "strikes": strikes[-4:]}
    evidence.append(row)
    print("D3 " + json.dumps(row), flush=True)
    time.sleep(4)
    server.collide("reset", expect=r"collision reset .*remaining=0")


CAMERA_LOG = None


def camera_lines(pattern):
    """Issue #684: the real client's own log lines matching `pattern` (empty without a camera client)."""
    if CAMERA_LOG is None or not CAMERA_LOG.exists():
        return []
    return [line.strip() for line in CAMERA_LOG.read_text(errors="replace").splitlines() if re.search(pattern, line)]


def d5_crew_cases(server, case, evidence):
    """Stand the camera player on a falling Endeavour's bridge; the crash must reach them as a tier, once."""
    ground = "minecraft:overworld"
    speed = float(case.split("-")[-1])
    prior_jolts = len(camera_lines(r"collision jolt felt="))
    prior_audio = len(camera_lines(r"collision (audio|scrape) "))
    if os.environ.get("COLLISION_CLIENT") != "1":
        evidence.append({"label": case, "felt": [], "skipped": "needs COLLISION_CLIENT=1: a real client is held"})
        print(f"D5 {case} skipped: no real client to stand aboard", flush=True)
        return
    near = "-40 -40 400"
    server.command(f"execute in {ground} run tp CollisionPilot {near}")
    ship, ox, oy, oz = a1_spawned(server, "endeavour", 0, -60, 400)
    time.sleep(8)
    shields_down(server, ship, ground)
    server.command(f"voidcraftdev helm {ship} idle")
    offset = server.command(f"voidcraftdev inspect ship {ship}")
    frame = server.wait(r"modelAnchor=ModelPoint\[x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\], "
                        r"worldAnchor=WorldPoint\[x=([-0-9.E]+), y=([-0-9.E]+), z=([-0-9.E]+)\]", offset, timeout=30)
    model = [float(frame[i]) for i in (1, 2, 3)]
    world = [float(frame[i]) for i in (4, 5, 6)]
    origin = (ox, oy, oz)
    stand = None
    for cell in ENDEAVOUR_BRIDGE:
        yard = [math.floor(model[i] + origin[i] + cell[i] + 0.5 - world[i]) for i in range(3)]

        def test(dx, dy, dz, verb, block="minecraft:air"):
            at = f"{yard[0] + dx} {yard[1] + dy} {yard[2] + dz}"
            asked = server.command(f"execute in {ground} {verb} block {at} {block}")
            found = server.wait(r"Test (passed|failed)", asked, timeout=10)
            return found[1] == "passed"
        if test(0, 0, 0, "if") and test(0, 1, 0, "if") and test(0, -1, 0, "unless"):
            stand = (yard[0] + 0.5 - model[0], yard[1] - model[1] + 0.05, yard[2] + 0.5 - model[2])
            break
    if stand is None:
        evidence.append({"label": case, "felt": [], "skipped": "no clear bridge cell"})
        print(f"D5 {case}: no clear bridge cell to stand on", flush=True)
        return
    # Survival first: spectator or a flying creative player is not held to a hull; adventure takes the injury.
    server.command("gamemode adventure CollisionCamera")

    def board(srv):
        srv.command(f"voidcraftdev planet board {ship} CollisionCamera {stand[0]:.2f} {stand[1]:.2f} {stand[2]:.2f}")

    # Dropped from 40 m at 30 m/s: about 41 m/s at the ground, a second after the start, with her crew aboard.
    mark = len(server.lines)
    a1_record(server, evidence, case, f"drop {ship} 40 -{max(1.0, speed - 10):g}", 300, ground, during=board,
              pilot=near)
    time.sleep(3)
    felt = [line.strip() for line in server.lines[mark:] if re.search(r"\bcrew ship#\d+ CollisionCamera ", line)]
    boarded = [line.strip() for line in server.lines[mark:] if "boarded CollisionCamera" in line]
    offset = server.command("voidcraftdev collision stats")
    server.wait(r"crew effects #681:", offset, timeout=30)
    time.sleep(1)
    counts = [line.strip() for line in server.lines[offset:] if "crew effects #681:" in line]
    row = {"label": case, "ship": "ship#" + str(ship), "stand": stand, "boarded": boarded[-1:], "felt": felt,
           "counts": counts[-1:], "camera": CAMERA_LOG is not None,
           # E2 (#684): what the boarded player's own client heard and felt.
           "jolts": camera_lines(r"collision jolt felt=")[prior_jolts:],
           "audio": camera_lines(r"collision (audio|scrape) ")[prior_audio:]}
    evidence.append(row)
    print("D5 " + json.dumps(row), flush=True)
    time.sleep(4)
    server.command("gamemode spectator CollisionCamera")
    server.command("voidcraftdev ship despawn all")
    time.sleep(3)


def judge_crew(rows):
    ok = True
    for row in rows:
        if "skipped" in row:
            print(f"FAIL {row['label']}: {row['skipped']}", flush=True)
            ok = False
            continue
        tiers = [re.search(r"CollisionCamera (\w+) (\w+)", line) for line in row["felt"]]
        tiers = [(m[1], m[2]) for m in tiers if m]
        felt = [t for t in tiers if t[0] in ("JOLT", "STAGGER", "KNOCKDOWN", "INJURY")]
        keys = [re.search(r"episode=(\S+) pulse=(\d+)", line) for line in row["felt"]]
        good = bool(felt) and len(keys) == len({(k[1], k[2]) for k in keys if k})
        print(f"{'PASS' if good else 'FAIL'} {row['label']}: expected the crash to reach the player on her bridge as"
              f" a tier, once a pulse; tiers={tiers} boarded={row['boarded']} counts={row['counts']}", flush=True)
        ok = ok and good
        if row.get("camera"):
            # E2 (#684): her client shook by what she felt (one jolt a tier the server sent) and heard the crash.
            jolts = row.get("jolts", [])
            audio = [line for line in row.get("audio", []) if "decision=" not in line and "cues=[" in line
                     and "cues=[]" not in line]
            server_values = [float(m[1]) for line in row["felt"]
                             if (m := re.search(r" (?:JOLT|STAGGER|KNOCKDOWN|INJURY) .*felt=([0-9.]+)", line))]
            client_values = [float(m[1]) for line in jolts if (m := re.search(r"felt=([0-9.]+)", line))]
            sound = (bool(jolts) and len(jolts) == len(felt) and server_values == client_values
                     and any("collision audio CRUSH" in line and "ce-9223372036854775807-" not in line
                             for line in audio))
            print(f"{'PASS' if sound else 'FAIL'} e2-{row['label']}: expected her client to shake once a felt tier"
                  f" and to hear the crash; jolts={jolts[-3:]} audio={audio[-3:]}", flush=True)
            ok = ok and sound
    return ok


def judge_shocks(rows):
    ok = True
    for row in rows:
        fell = False
        for line in row["strikes"]:
            for before, after in re.findall(r"\d+:(\d+)->(\d+)", line):
                fell = fell or int(after) < int(before)
        good = row["shocks"] > 0 and row["shockJoules"] > 0 and fell and row["committed"] > 0
        print(f"{'PASS' if good else 'FAIL'} {row['label']}: expected the engine shaken; shocks={row['shocks']}"
              f" shockJoules={row['shockJoules']} committed={row['committed']} strikes={row['strikes']}", flush=True)
        ok = ok and good
    return ok


def scrape_counters(server):
    """The ground-crash driver's committed slices, joules, cells and scrapes."""
    offset = server.command("voidcraftdev collision stats")
    server.wait(r"ground crash #651:", offset, timeout=30)
    text = "".join(server.lines[offset:])
    match = re.search(r"ground crash #651: committed=(\d+) joules=(\d+) cells=(\d+).*?scrapes=(\d+)", text)
    return tuple(int(value) for value in match.groups()) if match else (0, 0, 0, 0)


def c9_slide_cases(server, case, evidence):
    """Drop a hull onto stone, then drive it along the pad: the slide must wear its keel, and rest must not."""
    ground = "minecraft:overworld"
    _, _, surface, speed = case.split("-")
    server.collide(f"fixture {surface} 0 80 0", ground, r"collision fixture=")
    ship = server.hull(dimension=ground, y=100)
    time.sleep(6)
    a1_record(server, evidence, case + "-settle", f"drop {ship} 1", 200, ground)
    time.sleep(2)
    before = scrape_counters(server)
    # The range's launch moves her without a physics step, which A2 reads as a teleport and B6 answers with a soft
    # recovery grant until she has been clear of contact for 10 steps (20 at least). Launched on the pad she never
    # is, so the whole slide stayed soft and wore nothing (live run 48945800745). A real slide has no teleport: she
    # is launched 2 m up, lands as an ordinary impact, and slides on in that episode, diagonally across the pad.
    a1_record(server, evidence, case, f"ram {ship} -400 81.5 -400 {speed} offset 0 2 0", 260, ground)
    time.sleep(3)
    after = scrape_counters(server)
    a1_record(server, evidence, case + "-rest", f"rest {ship}", 600, ground)
    time.sleep(2)
    rested = scrape_counters(server)
    offset = server.command("voidcraftdev collision stats")
    server.wait(r"ground crash #651:", offset, timeout=30)
    time.sleep(1)
    outcomes = [line.strip() for line in server.lines[offset:] if "episode=" in line and "joules=" in line]
    row = {"label": case, "ship": "ship#" + str(ship), "committed": after[0] - before[0],
           "joules": after[1] - before[1], "cells": after[2] - before[2], "scrapes": after[3] - before[3],
           "restCommitted": rested[0] - after[0], "outcomes": outcomes[-6:]}
    evidence.append(row)
    print("C9 " + json.dumps(row), flush=True)
    time.sleep(4)
    server.collide("reset", expect=r"collision reset .*remaining=0")


def judge_scrapes(rows):
    ok = True
    for row in rows:
        good = row["scrapes"] > 0 and row["committed"] > 0 and row["restCommitted"] == 0
        print(f"{'PASS' if good else 'FAIL'} {row['label']}: expected the slide to wear the keel and rest to commit"
              f" nothing; scrapes={row['scrapes']} committed={row['committed']} joules={row['joules']}"
              f" restCommitted={row['restCommitted']}", flush=True)
        ok = ok and good
    return ok


def ram_counters(server):
    """The ship-crash driver's counters: committed slices, joules on each hull and crushed cells on each."""
    offset = server.command("voidcraftdev collision stats")
    server.wait(r"ship crash #669:", offset, timeout=30)
    text = "".join(server.lines[offset:])
    match = re.search(r"ship crash #669: committed=(\d+) joulesA=(\d+) joulesB=(\d+) cellsA=(\d+) cellsB=(\d+)", text)
    return tuple(int(value) for value in match.groups()) if match else (0, 0, 0, 0, 0)


def c2_ram_cases(server, case, evidence):
    """Ram a plate hull into a second hull at rest in space, then read what both hulls committed."""
    _, _, material, speed = case.split("-")
    ship = server.hull()
    target = server.hull(material="belt_armor" if material == "armor" else "hull_plate", z=40)
    claims = server.world_dir / "voidcraft" / "damage-claims.txt"
    if material == "claimed":
        # Issue #670 (C3): the target at rest is claimed; the unclaimed rammer drove the contact. Only the rammer may
        # be crushed, and the claimed hull must commit nothing.
        claims.parent.mkdir(parents=True, exist_ok=True)
        claims.write_text(f"ship.{target}=actor:1\n")
        offset = server.command("voidcraft protection reload")
        server.wait(r"(?i)reload|claims", offset, timeout=30)
    time.sleep(6)
    before = ram_counters(server)
    audit_from = len(server.lines)
    a1_record(server, evidence, case, f"ram {ship} {target} {speed}", int(1300 / int(speed)) + 120)
    time.sleep(3)
    after = ram_counters(server)
    offset = server.command("voidcraftdev collision stats")
    server.wait(r"ship crash #669:", offset, timeout=30)
    time.sleep(1)
    outcomes = [line.strip() for line in server.lines[offset:] if "episode=" in line and "joulesA=" in line]
    delta = [a - b for a, b in zip(after, before)]
    row = {"label": case, "rammer": "ship#" + str(ship), "target": "ship#" + str(target), "committed": delta[0],
           "joulesA": delta[1], "joulesB": delta[2], "cellsA": delta[3], "cellsB": delta[4],
           "outcomes": outcomes[-6:],
           "refusals": [line.strip() for line in server.lines[audit_from:] if "COLLISION_NOT_RESPONSIBLE" in line][:4]}
    evidence.append(row)
    print("C2 " + json.dumps(row), flush=True)
    time.sleep(4)  # hold both wrecks in frame for the film
    if material == "claimed":
        claims.unlink(missing_ok=True)
        server.command("voidcraft protection reload")
    server.collide("reset", expect=r"collision reset .*remaining=0")


def ship_scrapes(server):
    """The ship-crash driver's scrape count."""
    offset = server.command("voidcraftdev collision stats")
    server.wait(r"ship crash #669:", offset, timeout=30)
    match = re.search(r"ship crash #669:.* scrapes=(\d+)", "".join(server.lines[offset:]))
    return int(match.group(1)) if match else 0


def c9_graze_cases(server, case, evidence):
    """Pass a plate hull at 60 degrees across a second plate hull at rest; both flanks must wear by scraping."""
    speed = case.split("-")[-1]
    ship = server.hull()
    target = server.hull(material="hull_plate", z=40)
    time.sleep(6)
    before = ram_counters(server)
    scrapes_before = ship_scrapes(server)
    # Live run 48945800745: `graze` aims through the target's centre, so even at 60 degrees the hull met the target's
    # face nearly head-on (closing 26 m/s along the normal) and was a ram. A scrape runs beside the flank instead: the
    # plates are 7 m wide, so starting 10.2 m to port of the target's line leaves 3.2 m between the flanks, and a
    # course 5 degrees across closes that after about 37 m, inside the target's length, at 30 sin 5 = 2.6 m/s while
    # the hull slides on along it at about 30 m/s.
    across = math.radians(5)
    aim = f"{40 * math.sin(across):.3f} 80 {40 * math.cos(across):.3f}"
    a1_record(server, evidence, case, f"ram {ship} {aim} {speed} offset -10.2 0 0", int(1300 / int(speed)) + 160)
    time.sleep(3)
    after = ram_counters(server)
    delta = [a - b for a, b in zip(after, before)]
    offset = server.command("voidcraftdev collision stats")
    server.wait(r"ship crash #669:", offset, timeout=30)
    time.sleep(1)
    outcomes = [line.strip() for line in server.lines[offset:] if "episode=" in line and "joulesA=" in line]
    row = {"label": case, "rammer": "ship#" + str(ship), "target": "ship#" + str(target), "committed": delta[0],
           "joulesA": delta[1], "joulesB": delta[2], "cellsA": delta[3], "cellsB": delta[4],
           "scrapes": ship_scrapes(server) - scrapes_before, "outcomes": outcomes[-8:]}
    evidence.append(row)
    print("C9 " + json.dumps(row), flush=True)
    time.sleep(4)
    server.collide("reset", expect=r"collision reset .*remaining=0")


def judge_grazes(rows):
    ok = True
    for row in rows:
        good = row["scrapes"] > 0 and row["joulesA"] > 0 and row["joulesB"] > 0
        print(f"{'PASS' if good else 'FAIL'} {row['label']}: expected both flanks worn by a scrape; scrapes="
              f"{row['scrapes']} joulesA={row['joulesA']} joulesB={row['joulesB']} cellsA={row['cellsA']}"
              f" cellsB={row['cellsB']}", flush=True)
        ok = ok and good
    return ok


def judge_rams(rows):
    ok = True
    for row in rows:
        a, b = row["joulesA"], row["joulesB"]
        if "claimed" in row["label"]:
            protected = bool(row.get("refusals"))
            good = row["committed"] > 0 and a > 0 and b == 0 and row["cellsB"] == 0 and protected
            expected = "the rammer crushed, the claimed hull at rest refused COLLISION_NOT_RESPONSIBLE and untouched"
        elif row["label"].endswith("-2"):
            good, expected = row["committed"] == 0, "nothing committed"
        elif row["label"] in ("c2-hull-endeavour-30", "c2-hull-endeavour-100"):
            good = row["committed"] > 1 and min(a, b) > 0 and min(row["cellsA"], row["cellsB"]) > 2
            expected = "both full hulls progress beyond the two exposed fittings over multiple commits"
        elif "armor" in row["label"]:
            # The rammer is made first, so it has the lower identity: A is the plate rammer and B the armor.
            good, expected = row["committed"] > 0 and a > b, "the plate rammer takes more than the armor"
        else:
            good, expected = row["committed"] > 0 and a > 0 and b > 0, "both hulls commit work"
        print(f"{'PASS' if good else 'FAIL'} {row['label']}: expected {expected}; committed={row['committed']}"
              f" joulesA={a} joulesB={b} cellsA={row['cellsA']} cellsB={row['cellsB']}", flush=True)
        ok = ok and good
    return ok


def normal_failures(trace, ship):
    """A later rolling scrape cannot qualify a full-sized hull's primary landing."""
    normal = [r for r in trace if r["type"] == "crush" and r["ship"] == ship and not r["scrape"]]
    if normal:
        normal = [r for r in normal if r["episode"] == normal[0]["episode"]]
    positions = {tuple(c[k] for k in "xyz") for r in normal for c in r["destroyed"]}
    return {"normalOpenings": len(positions), "normalLayers": len({c[1] for c in positions}),
            "normalTicks": len({r["tick"] for r in normal if r["opened"]}),
            "normalWork": sum(r["spent"] for r in normal)}


def judge_crashes(rows):
    ok = True
    for row in rows:
        expect = B4_EXPECT_DAMAGE.get(row["label"], "crushed")
        if expect == "crushed":
            good = row["cells"] > 0 and row["committed"] > 0
        elif expect == "dented":
            good = row["committed"] > 0 and row["joules"] > 0
        else:
            good = row["cells"] == 0
        if row["label"] in B4_HULL_CASES:
            good = (good and row["normalOpenings"] > 2 and row["normalTicks"] > 1
                    and row["normalLayers"] > 1 and row["normalWork"] > 0)
        if row["label"] == "b4-bedrock-strake-80":
            impacts = row["impacts"]
            good = (good and row["committed"] >= 2 and len(impacts) == 1 and impacts[0]["pulses"] == 1
                    and row["complete"] and row["balanced"] and not row["refused"]
                    and 0 < row["joules"] == impacts[0]["consumed"] <= impacts[0]["generated"]
                    and impacts[0]["reserved"] == 0 and row["rebound"] <= row["approach"])
        print(f"{'PASS' if good else 'FAIL'} {row['label']}: expected {expect};"
              f" committed={row['committed']} joules={row['joules']} cells={row['cells']}", flush=True)
        ok = ok and good
    return ok


def judge_ground(rows):
    ok = True
    for row in rows:
        kind, surface = B3_EXPECT[row["label"]]
        named = [value for value in row["ground"].values() if value]
        if kind is None:
            good = not row["episodes"]
            detail = f"episodes={row['episodes']}"
        else:
            good = any(value[0] == kind and value[2] == surface for value in named)
            detail = f"named={named}"
        print(f"{'PASS' if good else 'FAIL'} {row['label']}: expected {kind or 'no ground episode'}"
              f"{' on ' + surface if surface else ''}; {detail}", flush=True)
        ok = ok and good
    return ok


def b8_mass_cases(server, case, evidence):
    """Remove 1, then 100, then 5,000 blocks (bow, then side) while the range records every physics step."""
    _, mode, kind = case.split("-")
    mark = len(server.lines)

    def side_load():
        # Stock Endeavour has fewer than 2,500 cells. Attach a sacrificial 10 x 20 x 25 stone
        # load just beyond the +X hull face, clear of the bow, in this disposable range world.
        if kind == "endeavour":
            origin = server.wait(r"Endeavour: committed \d+ blocks at hull origin cell\((-?\d+), (-?\d+), (-?\d+)\)", mark)
            x, y, z = map(int, origin.groups())
            offset = server.command(f"execute in {dimension} run fill {x+14} {y} {z-12} {x+23} {y+19} {z+12} minecraft:stone keep")
            server.wait(r"Successfully filled 5000 block", offset, timeout=15)
            time.sleep(3)

    if mode == "coast":
        dimension = "voidcraft:space"
        offset = server.command(f"execute in {dimension} run voidcraftdev ship spawn {kind} 0 120 400")
        ship = server.wait(r"spawned as ship#(\d+) at cell", offset, timeout=900)[1]
        server.wait(r"lifecycle ship " + ship + r" ACTIVE", 0, timeout=60)
        side_load()
        time.sleep(4)
        server.collide(f"target {ship} away 5", dimension, r"collision target=")
    else:
        dimension = "minecraft:overworld"
        ship, _, _, _ = a1_spawned(server, kind, 0, -60, 400)
        side_load()
        time.sleep(8)  # settled on the ground: in contact for the whole recording

    def removals(srv):
        for count, face in ((1, "front"), (100, "front"), (5000, "side")):
            time.sleep(3)
            result = srv.collide(f"carve {ship} {count} {face}", dimension, r"collision carve ship=.* removed=(\d+)")
            if int(result[1]) != count:
                raise RuntimeError(f"{case}: requested {count}, removed {result[1]}")

    a1_record(server, evidence, case, f"rest {ship}", 300, dimension, during=removals, pilot="0 130 380")
    server.command(f"voidcraftdev ship despawn all")
    time.sleep(3)


def a2_witness_cases(server, case, evidence):
    ground = "minecraft:overworld"
    if case == "a2-ground":
        server.collide("fixture stone 0 80 0", ground, r"collision fixture=stone")
        ship = server.hull(dimension=ground, y=100)
        time.sleep(6)
        a1_record(server, evidence, "a2-ground-drop", f"drop {ship} 10", 220, ground)
        a1_record(server, evidence, "a2-ground-rest", f"rest {ship}", 300, ground)
        return
    if case == "a2-timescale":
        ship = server.hull()
        server.hull(dimension=ground, x=20, y=100)
        time.sleep(6)
        server.command("voidcraftdev timescale 0.1")
        try:
            a1_record(server, evidence, case, f"rest {ship}", 120)
        finally:
            server.command("voidcraftdev timescale 1")
        return
    speeds = (10, 30, 100) if case == "a2-thin" else (10, 30, 100, 300, 1000)
    for speed in speeds:
        server.collide("reset", expect=r"collision reset .*remaining=0")
        ship = server.hull()
        if case == "a2-ships":
            target = server.hull(z=40)
        else:
            fixture = "thin" if case == "a2-thin" else "wall"
            server.collide(f"fixture {fixture} 0 72 48", expect=r"collision fixture=")
            target = "0 80 48"
        time.sleep(6)
        a1_record(server, evidence, f"{case}-{speed}", f"ram {ship} {target} {speed}", int(1300 / speed) + 40)


EPISODE = re.compile(r"(open|ended) (ce-\d+-\d+) (\w+) (ship#\d+)@\d+ vs (\S+) state=(\w+) first=\d+ last=\d+"
                     r" pulses=(\d+) continuing=(\d+) patches=(\d+) separated=(\w+) J generated=(\d+)"
                     r" pending=(\d+) reserved=(\d+) consumed=(\d+) released\{([^}]*)\}")


def episodes(server):
    """`voidcraftdev collision episodes`, parsed: every open and recently ended episode by identity."""
    offset = server.command("voidcraftdev collision episodes")
    server.wait(r"contact episodes: generation \d+", offset, timeout=30)
    time.sleep(1)
    rows = {}
    for line in server.lines[offset:]:
        found = EPISODE.search(line)
        if found:
            released = dict(item.split("=") for item in found[15].split(",") if item)
            rows[found[2]] = {"where": found[1], "dimension": found[3], "a": found[4],
                              "b": found[5].split("@")[0],
                              "state": found[6], "pulses": int(found[7]), "continuing": int(found[8]),
                              "patches": int(found[9]), "separated": found[10] == "true",
                              "generated": int(found[11]), "pending": int(found[12]), "reserved": int(found[13]),
                              "consumed": int(found[14]), "released": {k: int(v) for k, v in released.items()}}
    return rows


def inspection_errors(text, episode_id, ledger):
    """Compare the inspector to the episode book's independent live output."""
    errors = []
    for required in ("witness #645", "episode #647: " + episode_id, "kinematics #646", "physics J #646",
                     "conversion #660", "patches #647", "closure #647", "cap="):
        if required not in text:
            errors.append("missing " + required)
    match = re.search(r"work J #647: generated=(\d+) pending=(\d+) reserved=(\d+) consumed=(\d+) released=(\d+)"
                      r".*?error=(-?\d+)", text)
    if not match:
        errors.append("missing work ledger")
    else:
        actual = tuple(int(value) for value in match.groups())
        expected = (ledger["generated"], ledger["pending"], ledger["reserved"], ledger["consumed"],
                    sum(ledger["released"].values()), 0)
        if actual != expected:
            errors.append(f"ledger differs: {actual} != {expected}")
    return errors


def a4_episode_cases(server, case, evidence, directory):
    """One real impact, then (for the ground) a long rest: one pulse, however often the backend repeats the contact."""
    before = episodes(server)
    ground = "minecraft:overworld"
    if case == "a4-ground":
        server.collide("fixture stone 0 80 0", ground, r"collision fixture=stone")
        ship = server.hull(dimension=ground, y=100)
        time.sleep(6)
        a1_record(server, evidence, "a4-ground-drop", f"drop {ship} 10", 220, ground)
        landed = episodes(server)
        a1_record(server, evidence, "a4-ground-rest", f"rest {ship}", 600, ground)
    else:
        ship = server.hull()
        target = server.hull(z=40)
        time.sleep(6)
        a1_record(server, evidence, "a4-ships-ram", f"ram {ship} {target} 10", 170)
        landed = episodes(server)
    rested = episodes(server)
    new = {key: row for key, row in rested.items() if key not in before}
    inspections = {}
    for key, episode in new.items():
        if episode["a"] != "ship#" + str(ship) and episode["b"] != "ship#" + str(ship):
            continue
        offset = server.command(f"voidcraftdev inspect collision {ship} {key}")
        server.wait(r"closure #647:", offset, timeout=30)
        output = "".join(server.lines[offset:])
        inspections[key] = {"output": output, "errors": inspection_errors(output, key, episode)}
    offset = server.command("voidcraftdev collision stats")
    server.wait(r"collision tick:", offset, timeout=30)
    statistics = "".join(server.lines[offset:])
    time.sleep(2)  # at least one shard write (once a second)
    files_open = sorted(p.name for p in directory.glob("ship-*.episodes"))
    server.collide("reset", expect=r"collision reset .*remaining=0")
    time.sleep(3)
    after_reset = episodes(server)
    files_after = sorted(p.name for p in directory.glob("ship-*.episodes"))
    row = {"label": case, "ship": "ship#" + str(ship), "landed": {k: v for k, v in landed.items() if k not in before},
           "rested": new, "afterReset": {k: v for k, v in after_reset.items() if k in new},
           "filesWhileOpen": files_open, "filesAfterReset": files_after,
           "inspections": inspections, "collisionStats": statistics}
    evidence.append(row)
    print("A4 " + json.dumps(row), flush=True)
    if MANIFEST:
        MANIFEST["path"].write_text(json.dumps(dict(MANIFEST["head"], cases=evidence), indent=2) + "\n")


SOFT_AUTHORIZATION = re.compile(r"authorization #664: (RECOVERY|SUPPORTED|CONTROLLED) ")


def judge_episodes(rows):
    """Issue #647's live acceptance: one pulse per real impact, none from rest, accounted, and no file left."""
    passed = True

    def check(ok, text):
        nonlocal passed
        passed &= bool(ok)
        print(("PASS " if ok else "FAIL ") + text, flush=True)

    for row in rows:
        mine = {k: v for k, v in row["rested"].items() if v["a"] == row["ship"] or v["b"] == row["ship"]}
        wanted = "terrain" if row["label"] == "a4-ground" else "ship#"
        pairs = {k: v for k, v in mine.items() if v["b"].startswith(wanted)}
        # Issue #664: a later gentle contact (a settle or a touch after the bounce) may open its own episode that
        # the soft-contact grants classify as authorized (RECOVERY, SUPPORTED or CONTROLLED). It mints no pulse and
        # no work, by design; the real impact is the episode with the pulse.
        def soft(key):
            inspection = row["inspections"].get(key)
            return bool(inspection and SOFT_AUTHORIZATION.search(inspection["output"]))

        impacts = {k: v for k, v in pairs.items() if v["pulses"] > 0 or not soft(k)}
        check(impacts, f"{row['label']}: the real impact opened an episode ({sorted(impacts)} of {sorted(pairs)})")
        for key, episode in pairs.items():
            inspection = row["inspections"].get(key)
            check(inspection and not inspection["errors"],
                  f"{row['label']} {key}: inspector matches the retained ledger "
                  f"({inspection and inspection['errors']})")
            if key in impacts:
                check(episode["pulses"] == 1,
                      f"{row['label']} {key}: exactly one impact pulse ({episode['pulses']})")
                check(episode["generated"] > 0,
                      f"{row['label']} {key}: A3 authorized work ({episode['generated']} J)")
            else:
                check(episode["generated"] == 0,
                      f"{row['label']} {key}: an authorized soft contact (#664) minted no pulse and no work "
                      f"({episode['pulses']} pulses, {episode['generated']} J)")
            landed = row["landed"].get(key)
            check(landed and landed["generated"] == episode["generated"],
                  f"{row['label']} {key}: rest after the impact minted nothing")
            accounted = episode["pending"] + episode["reserved"] + episode["consumed"] + sum(
                episode["released"].values())
            check(accounted == episode["generated"], f"{row['label']} {key}: the ledger balances")
            check(episode["released"].get("gate_off", 0) == episode["generated"] and episode["consumed"] == 0,
                  f"{row['label']} {key}: no damage gate is on, so every joule is released GATE_OFF")
            ended = row["afterReset"].get(key)
            check(ended is None or ended["where"] == "ended" and ended["state"] in ("CANCELLED", "CLOSED"),
                  f"{row['label']} {key}: the reset ended it ({ended and ended['state']})")
        check(not row["filesAfterReset"], f"{row['label']}: no collision file is left ({row['filesAfterReset']})")
        check("candidate-pairs=" in row["collisionStats"] and "episodes: started=" in row["collisionStats"],
              f"{row['label']}: collision stats are available")
    return passed


def judge_witnesses(evidence):
    """Count successes once per run and check the A2 trace against the independently authored range geometry."""
    matrix = defaultdict(lambda: [0, 0])
    passed = True
    for record in evidence:
        label = record["label"]
        with (OUT / record["report"]).open(encoding="utf-8") as stream:
            rows = [json.loads(line) for line in stream]
        witnesses = [row for row in rows if row["type"] == "collisionWitness"]
        hits = [row for row in witnesses if row["classification"] == "VALIDATED"]
        stats = [row for row in rows if row["type"] == "witnessStats"]
        drops = sum(row["ringDropped"] for row in stats)
        ok = bool(stats) and rows[-1]["reason"] == "complete" and rows[-1]["writerDropped"] == 0
        detail = ""
        if label == "a2-timescale":
            ok &= drops > 0 and not hits
            detail = f"dropped={drops}"
        elif label == "a2-ground-rest":
            ok &= not hits and drops == 0
            detail = "validated=" + str(len(hits))
        elif label == "a2-ground-drop":
            # A1 captured physical support loss on this exact fixture. Record the disposition of each run.
            detail = "validated=" + str(len(hits))
        else:
            speed = int(label.rsplit("-", 1)[1])
            supported = speed <= (30 if label.startswith("a2-thin") else 300)
            if not supported:
                speeds = [math.hypot(*row["velocity"]) for row in rows if row["type"] == "physics"]
                refused = any(row["reason"] == "OUT_OF_ENVELOPE" for row in witnesses)
                ok &= not hits and refused and max(speeds, default=0) >= speed * 0.98
                detail = "unsupported"
            else:
                ship_target = label.startswith("a2-ships")
                expected_plane = 37 if ship_target else 48
                error = max((abs(row["worldPoint"]["z"] - expected_plane) for row in hits), default=math.inf)
                normal_error = max((math.hypot(row["worldNormal"]["x"], row["worldNormal"]["y"],
                                               row["worldNormal"]["z"] + 1) for row in hits), default=math.inf)
                def body_valid(body):
                    return (body["preResponseStep"] - body["preStep"] in (0, 1)
                            and body["postStep"] == body["preResponseStep"] + 1
                            and body["epoch"] > 0 and body["afterNanos"] >= body["beforeNanos"]
                            and all(body["cell"][axis] - 1e-5 <= body["modelPoint"][axis]
                                    <= body["cell"][axis] + 1 + 1e-5 for axis in ("x", "y", "z")))
                sweep_steps = defaultdict(set)
                for row in hits:
                    target = row["bodyB"] if ship_target else row["terrain"]
                    cell = target["cell"]
                    key = (row["globalStep"], cell["x"], cell["y"], cell["z"])
                    sweep_steps[key].add(row["bodyA"]["preStep"])
                unique_response = all(len(steps) == 1 for steps in sweep_steps.values())
                ok &= (bool(hits) and drops == 0 and error <= 1e-4 and normal_error <= 1e-4 and unique_response
                       and all(body_valid(row["bodyA"]) and
                               (body_valid(row["bodyB"]) if ship_target else row["terrain"]["cell"]["z"] == 48)
                               for row in hits))
                detail = (f"patches={len(hits)} position_error={error:.6g}m normal_error={normal_error:.6g}"
                          f" unique_response={unique_response}")
        matrix[label][0] += int(ok)
        matrix[label][1] += 1
        print(f"{'PASS' if ok else 'FAIL'} {label} {detail}", flush=True)
        passed &= ok
    for label, (hits, total) in matrix.items():
        print(f"WITNESS {label}: {hits}/{total} runs passed", flush=True)
    return passed


def feasibility(server, case, evidence):
    space, ground = "voidcraft:space", "minecraft:overworld"
    if case == "a1-ground":
        server.collide("fixture stone 0 80 0", ground, r"collision fixture=stone")
        ship = server.hull(dimension=ground, y=100)
        a1_record(server, evidence, "ground-drop-10m", f"drop {ship} 10", 300, ground)
        a1_record(server, evidence, "ground-rest-1200", f"rest {ship}", 1200, ground)
        a1_record(server, evidence, "ground-drop-30m", f"drop {ship} 30", 300, ground)
    elif case == "a1-slide":
        server.collide("fixture stone 0 80 0", ground, r"collision fixture=stone")
        ship = server.hull(dimension=ground, y=100)
        a1_record(server, evidence, "slide-settle", f"drop {ship} 1", 200, ground)
        a1_record(server, evidence, "slide-8", f"ram {ship} 0 81.5 -400 8", 200, ground)
    elif case == "a1-wall":
        for speed in (5, 10, 30, 100, 300, 1000):
            server.collide("reset", expect=r"collision reset .*remaining=0")
            server.collide("fixture wall 0 72 48", expect=r"collision fixture=wall")
            ship = server.hull()
            a1_record(server, evidence, f"wall-{speed}", f"ram {ship} 0 80 48 {speed}", int(4400 / speed) + 240)
    elif case == "a1-thin":
        for speed in (30, 100, 300, 1000):
            server.collide("reset", expect=r"collision reset .*remaining=0")
            server.collide("fixture thin 0 72 48", expect=r"collision fixture=thin")
            ship = server.hull()
            a1_record(server, evidence, f"thin-{speed}", f"ram {ship} 0 80 48 {speed}", int(4400 / speed) + 240)
    elif case == "a1-overworld-wall":
        for speed, wall in ((10, 12), (30, 24)):
            server.collide("reset", expect=r"collision reset .*remaining=0")
            server.collide(f"fixture wall 0 72 {wall}", ground, r"collision fixture=wall")
            ship = server.hull(dimension=ground)
            a1_record(server, evidence, f"overworld-wall-{speed}", f"ram {ship} 0 80 {wall} {speed}", 240, ground)
            server.collide("reset", expect=r"collision reset .*remaining=0")
            server.collide(f"fixture wall 0 72 {wall}", expect=r"collision fixture=wall")
            ship = server.hull()
            a1_record(server, evidence, f"space-wall-{speed}-short", f"ram {ship} 0 80 {wall} {speed}", 240)
    elif case == "a1-ships":
        def pair():
            server.collide("reset", expect=r"collision reset .*remaining=0")
            return server.hull(), server.hull(z=40)
        ship, target = pair()
        server.collide(f"target {target} toward 10", expect=r"collision target=")
        a1_record(server, evidence, "ships-headon-10+10", f"ram {ship} {target} 10", 300)
        ship, target = pair()
        a1_record(server, evidence, "ships-spin-10", f"ram {ship} {target} 10 spin 0 2 0", 300)
        ship, target = pair()
        a1_record(server, evidence, "ships-graze-10-45", f"graze {ship} {target} 10 45", 400)
        ship, target = pair()
        a1_record(server, evidence, "ships-nearmiss-1m", f"ram {ship} {target} 10 offset 8 0 0", 200)
        ship, target = pair()
        a1_record(server, evidence, "ships-rest-touch", f"ram {ship} {target} 2", 900)
    elif case in ("a1-ship-speed", "a1-ship-speed-waited"):
        # Waited: both hulls past the engine's 5 s load freeze before the ram, so the struck one is free to move
        # (in a1-ship-speed it can still be held, ADR-0166 F9).
        wait = 6 if case.endswith("waited") else 0
        for speed in (30, 100, 300, 1000):
            server.collide("reset", expect=r"collision reset .*remaining=0")
            ship, target = server.hull(), server.hull(z=40)
            time.sleep(wait)
            label = f"ships-{speed}" + ("-waited" if wait else "")
            a1_record(server, evidence, label, f"ram {ship} {target} {speed}", int(4400 / speed) + 240)
    elif case == "a1-blocks":
        ship = server.hull()
        offset = server.collide("status")
        yard = server.wait(r"ship=ship#" + ship + r" shipyard=(-?\d+) (-?\d+) (-?\d+) (-?\d+) (-?\d+) (-?\d+)",
                           offset)
        x0, y0, z0, x1, y1, z1 = map(int, yard.groups())

        def strip(srv):
            time.sleep(4)
            srv.command(f"execute in {space} run fill {x0} {y0} {z0} {x0 + 1} {y1} {z1} air")
        a1_record(server, evidence, "blocks-removed-in-flight-10", f"ram {ship} 0 80 4000 10", 200, during=strip)
    elif case == "a1-unloaded":
        residency = "residency-" + os.environ.get("COLLISION_WORLD_RESIDENCY", "true")
        for label, load in ((f"far-ground-30-{residency}", False), (f"forceloaded-ground-30-{residency}", True)):
            server.collide("reset", expect=r"collision reset .*remaining=0")
            if load:
                server.command("execute in minecraft:overworld run forceload add 2944 16 3056 176")
            ship = server.hull(dimension=ground, x=3000, y=0)
            a1_record(server, evidence, label, f"ram {ship} 3000 -61 400 30", 500, ground, pilot="0 90 20")
            if load:
                server.command("execute in minecraft:overworld run forceload remove 2944 16 3056 176")
    elif case == "a1-speed-limit":
        # Does the engine keep a launch velocity at all? Open space, nothing to hit.
        # Waited: launched 6 s after the hull is active, past the engine's 5 s load freeze (shipLoadFreezeSeconds).
        # Fresh: launched at once, inside it, as every other range case does.
        for speed, wait in ((10, 0), (10, 6), (400, 6), (500, 6), (600, 6), (800, 6), (1000, 6), (1000, 0)):
            server.collide("reset", expect=r"collision reset .*remaining=0")
            ship = server.hull()
            time.sleep(wait)
            a1_record(server, evidence, f"free-{speed}-{'waited' if wait else 'fresh'}",
                      f"ram {ship} 0 80 29000000 {speed}", 60)
    elif case in ("a1-endeavour", "a1-strake"):
        kind = case[3:]
        near = "0 -40 260"
        server.command(f"execute in minecraft:overworld run tp CollisionPilot {near}")
        ship, _, _, _ = a1_spawned(server, kind, 0, -60, 300)
        a1_record(server, evidence, f"{kind}-rest", f"rest {ship}", 200, ground, pilot=near)
        # Dives into the ground (about 30 degrees) first, while she is still near her site, then nearly level runs
        # along it (gravity brings her down onto it). The range bounds aim points to y >= -64; the ground is y = -61.
        # Each run aims from where she is now (`collide where`), so every dive is the same angle whatever the
        # previous run left her: about 30 degrees means 7 m down over 12 m ahead of her anchor.
        def aim(dz, drop):
            offset = server.collide(f"where {ship}", ground)
            at = server.wait(r"collision where ship=\S+ at (-?[\d.]+) (-?[\d.]+) (-?[\d.]+)", offset)
            x, y, z = (float(v) for v in at.groups())
            return f"{x:.3f} {max(-64.0, y - drop):.3f} {z + dz:.3f}"
        for speed in (10, 30):
            a1_record(server, evidence, f"{kind}-dive-{speed}", f"ram {ship} {aim(12, 7)} {speed}", 400,
                      ground, pilot=near)
        for speed in (10, 30):
            a1_record(server, evidence, f"{kind}-skim-{speed}", f"ram {ship} {aim(1600, 7)} {speed}", 400,
                      ground, pilot=near)
        # Powered: Voidcraft's own Helm (FlightController, allocator, P10, weight support) flies her up, then down
        # into the ground, holds Down against it, stops, and drives her forward along it. The range only records.
        def powered(srv, ship=ship):
            for maneuver, seconds in (("up", 6), ("down", 14), ("stop", 4), ("forward", 8), ("stop", 6)):
                srv.command(f"execute in minecraft:overworld run voidcraftdev helm {ship} {maneuver}")
                time.sleep(seconds)
        a1_record(server, evidence, f"{kind}-powered", f"rest {ship}", 1000, ground, during=powered, pilot=near)
        server.command("execute in minecraft:overworld run voidcraftdev helm " + ship + " idle")
        server.command("voidcraftdev ship despawn all")
        time.sleep(5)


def command_checks(server):
    # Reset must also accept a fixture cell already restored to its original air state.
    server.collide("fixture thin 0 100 160", expect=r"collision fixture=thin")
    offset = server.command("execute in voidcraft:space run setblock 0 100 160 air")
    server.wait(r"Changed the block", offset)
    server.collide("reset", expect=r"collision reset .*remaining=0")
    for dimension in ("minecraft:overworld", "voidcraft:space"):
        for kind in ("stone", "bedrock", "step", "ramp", "wall", "overhang", "thin", "water"):
            # Reuse one site, rather than holding a strip of terrain and its chunk halos at once.
            server.collide(f"fixture {kind} 0 100 160", dimension, "collision fixture=" + kind)
            server.collide("reset", expect=r"collision reset .*remaining=0")
    for material in ("hull_plate", "belt_armor", "capital_hull_plate", "capital_armor", "slag", "canopy_glass",
                     "structural_rib"):
        server.hull(material)
        server.collide("reset", expect=r"collision reset .*remaining=0")
    ship = server.hull()
    target = server.hull(z=40)
    for mode, speed in (("away", 5), ("toward", 5), ("spin", 1), ("stationary", 0)):
        server.collide(f"target {target} {mode} {speed}", expect=r"collision target=")
        path = server.record(f"rest {target}", 80)
        samples = [json.loads(line) for line in path.read_text().splitlines()]
        samples = [r for r in samples if r["type"] == "physics"]
        if len(samples) < 2:
            raise AssertionError("target " + mode + " has no measured physics")
        actual = samples[-1]
        want_velocity = {"away": [0, 0, 5], "toward": [0, 0, -5]}.get(mode, [0, 0, 0])
        want_spin = [0, 1, 0] if mode == "spin" else [0, 0, 0]
        if any(abs(a - b) > .5 for a, b in zip(actual["velocity"], want_velocity)) or any(
                abs(a - b) > .15 for a, b in zip(actual["spin"], want_spin)):
            raise AssertionError(f"target {mode} measured velocity/spin {actual['velocity']} {actual['spin']}")
        print(f"PASS target {mode}: measured velocity={actual['velocity']} spin={actual['spin']}", flush=True)
    graze = server.record(f"graze {ship} {target} 10 45", 400)
    subprocess.run([sys.executable, "scripts/collision-range-judge.py", str(graze)], cwd=ROOT, check=True)
    server.collide("record 100", expect=r"collision recording duration=")
    server.collide(f"ram {ship} {target} 10 offset 10 0 0 spin 0 0.2 0", expect=r"collision started")
    server.collide("stop", expect=r"collision stopped")
    server.collide("status", expect=r"collision recording=false")


if __name__ == "__main__":
    sys.exit(main())
