#!/usr/bin/env python3
"""Issue #1055's live matrix: stellar heat and radiation through real ships' own systems, on a dedicated server.

Every case spawns real ships with ``/voidcraftdev ship spawn`` directly in ``voidcraft:space`` at a chosen distance
from Sol (Sol sits at the world origin, 100,000 registry metres to a world metre; the cases lie along -Z, clear of
the Cradle Field's screen at +X and of the match arena), changes one thing about them through the game's own blocks
and commands, waits, and records the server's own ``inspect environment``, ``inspect shield`` and
``inspect defense`` lines. Nothing here computes an outcome: ``scripts/environment-live-judge.py`` decides PASS or
FAIL from the recorded lines.

Cases (``--cases`` picks a subset, comma separated):

  earth           Endeavour at Earth's orbit: the lit shield face takes everything, nothing is struck.
  mercury         Endeavour at Mercury's orbit: her standard emitters hold the lit face.
  light           Mercury, every emitter replaced by a light one (``setblock``): the lit face falls.
  capital         Mercury, every emitter replaced by a capital one: the lit face holds with charge to spare.
  deep            Endeavour at 200 km: the lit face collapses, lit plating is struck and scorched.
  polarized       200 km, hull polarized (``defense polarize on``): the hull field takes part of the load.
  rotation        Mercury, then yawed with the Helm: the load moves to another face.
  cooling         200 km, every reactor scrammed: the interior climbs past the case with live reactors.
  size            Halcyon beside Strake at Mercury: the larger hull takes more energy each second.
  armour          Endeavour (hull plate) beside Strake at 100 km: both burn, and the inspect lines say how much.

Usage: python scripts/environment-live-smoke.py [--cases earth,mercury,...] [--wait 60]
Writes: build/reports/runtime/environment-live-smoke.{log,json}
Exit:   0 when every case ran and recorded its lines; the judge decides the verdict.
Runs ``gradlew runServer``: run nothing else under Gradle meanwhile. Works on Windows and Linux.
"""

from __future__ import annotations

import argparse
import json
import os
import pathlib
import platform
import re
import shutil
import socket
import subprocess
import sys
import threading
import time

ROOT = pathlib.Path(__file__).resolve().parent.parent
REPORT_DIR = ROOT / "build" / "reports" / "runtime"
LOG = REPORT_DIR / "environment-live-smoke.log"
RESULTS = REPORT_DIR / "environment-live-smoke.json"
RUN_DIR = ROOT / "run"
LEVEL = "voidcraft-environment-live-smoke"
SPACE = "voidcraft:space"

# World metres from Sol for the packed orbits (registry metres / 100,000).
EARTH = 1_495_979
MERCURY = 579_091
DEEP = 200_000
DEEPER = 100_000

ALL_CASES = ("earth", "mercury", "light", "capital", "deep", "polarized", "rotation", "cooling", "size",
             "armour")

EMITTER_TYPE = "voidcraft:shield/emitter"
GENERATOR_TYPE = "voidcraft:power/generator"
EMITTER_BLOCK = {"light": "voidcraft:shield_emitter_light", "capital": "voidcraft:shield_emitter_capital"}


class Server:
    """One dedicated server, driven through its console."""

    def __init__(self, log_path: pathlib.Path):
        self.lines: list[str] = []
        self.lock = threading.Lock()
        self.log = open(log_path, "w", encoding="utf-8")
        write_properties(free_port())
        gradle = "gradlew.bat" if os.name == "nt" else "./gradlew"
        self.proc = subprocess.Popen(
            [str(ROOT / gradle) if os.name == "nt" else gradle, "runServer", "--no-daemon", "--console=plain",
             "--offline", "-Dvoidcraft.devCommands=true"],
            cwd=ROOT, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
            text=True, encoding="utf-8", errors="replace", bufsize=1)
        self.reader = threading.Thread(target=self._read, daemon=True)
        self.reader.start()
        self.marks = 0

    def _read(self):
        for line in self.proc.stdout:
            with self.lock:
                self.lines.append(line.rstrip("\n"))
            self.log.write(line)
            self.log.flush()

    def wait(self, pattern: str, start: int = 0, timeout: float = 120.0) -> re.Match | None:
        rx = re.compile(pattern)
        deadline = time.time() + timeout
        while time.time() < deadline:
            with self.lock:
                for line in self.lines[start:]:
                    found = rx.search(line)
                    if found:
                        return found
            if self.proc.poll() is not None:
                return None
            time.sleep(0.25)
        return None

    def send(self, command: str):
        self.proc.stdin.write(command + "\n")
        self.proc.stdin.flush()

    def run(self, command: str, settle: float = 1.5) -> list[str]:
        """One command between two markers; the lines the server printed between them."""
        self.marks += 1
        begin, end = f"MARK-{self.marks}-BEGIN", f"MARK-{self.marks}-END"
        self.send(f"say {begin}")
        self.send(command)
        time.sleep(settle)
        self.send(f"say {end}")
        self.wait(re.escape(end), 0, 60)
        with self.lock:
            text = list(self.lines)
        lo = next((i for i, l in enumerate(text) if begin in l), 0)
        hi = next((i for i, l in enumerate(text) if end in l), len(text))
        return text[lo + 1:hi]

    def mark(self) -> int:
        with self.lock:
            return len(self.lines)

    def stop(self):
        try:
            self.send("stop")
        except (BrokenPipeError, OSError):
            pass
        try:
            self.proc.wait(timeout=180)
        except subprocess.TimeoutExpired:
            self.proc.kill()
        self.reader.join(timeout=10)
        self.log.close()


def free_port() -> int:
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return probe.getsockname()[1]


def write_properties(port: int):
    RUN_DIR.mkdir(exist_ok=True)
    shutil.rmtree(RUN_DIR / LEVEL, ignore_errors=True)
    (RUN_DIR / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    (RUN_DIR / "server.properties").write_text(f"""level-name={LEVEL}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=6
simulation-distance=6
max-players=2
online-mode=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port={port}
""", encoding="utf-8")


def spawn(server: Server, kind: str, x: int, y: int, z: int) -> str:
    start = server.mark()
    server.send(f"execute in {SPACE} run voidcraftdev ship spawn {kind} {x} {y} {z}")
    found = server.wait(r"spawned as ship#(\d+) at cell", start, timeout=1_200)
    if not found:
        raise RuntimeError(f"{kind} did not spawn at {x} {y} {z}")
    ship = found[1]
    server.wait(r"lifecycle ship " + ship + r" ACTIVE", start, timeout=120)
    return ship


def components(server: Server, ship: str, type_id: str) -> list[tuple[str, tuple[int, int, int]]]:
    out = []
    for line in server.run(f"voidcraftdev inspect component {ship} {type_id}"):
        found = re.search(r"component#(\d+) " + re.escape(type_id) + r".*? at=\((-?\d+),(-?\d+),(-?\d+)\)", line)
        if found:
            out.append((found[1], (int(found[2]), int(found[3]), int(found[4]))))
    return out


def inspect(server: Server, ship: str) -> dict:
    env = [l for l in server.run(f"voidcraftdev inspect environment {ship}") if "environment ship=" in l]
    shield = [l for l in server.run(f"voidcraftdev inspect shield {ship}")
              if re.search(r"(FORWARD|AFT|PORT|STARBOARD|DORSAL|VENTRAL):charge=", l)]
    defense = [l for l in server.run(f"voidcraftdev inspect defense {ship}") if "section" in l or "polar" in l]
    return {"environment": env[-1] if env else "", "shield": shield, "defense": defense[:12],
            "at": time.strftime("%H:%M:%S")}


def watch(server: Server, ship: str, seconds: float, every: float = 10.0) -> list[dict]:
    """Inspects a ship every few seconds for a while: the judge reads the sequence (a face that collapses and
    recovers in a cycle is seen collapsed in at least one reading)."""
    readings = []
    deadline = time.time() + seconds
    while time.time() < deadline:
        time.sleep(every)
        readings.append(inspect(server, ship))
    return readings


def swap_emitters(server: Server, ship: str, grade: str) -> int:
    swapped = 0
    for _, (x, y, z) in components(server, ship, EMITTER_TYPE):
        server.run(f"execute in {SPACE} run setblock {x} {y} {z} {EMITTER_BLOCK[grade]}", settle=0.2)
        swapped += 1
    return swapped


def case_ship(server, results, name, kind, distance, wait, prepare=None, x=0):
    ship = spawn(server, kind, x, 200, -distance)
    note = prepare(ship) if prepare else {}
    results[name] = {"ship": ship, "kind": kind, "distance": distance, "setup": note,
                     "readings": watch(server, ship, wait)}
    server.run(f"voidcraftdev ship despawn all", settle=5)
    return ship


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--cases", default=",".join(ALL_CASES))
    parser.add_argument("--wait", type=float, default=60.0, help="seconds each case is watched")
    args = parser.parse_args()
    cases = [c for c in args.cases.split(",") if c]
    unknown = [c for c in cases if c not in ALL_CASES]
    if unknown:
        raise SystemExit(f"unknown cases: {unknown}")
    REPORT_DIR.mkdir(parents=True, exist_ok=True)
    results: dict = {"meta": {"date": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
                              "host": f"{platform.system()} {platform.release()} {platform.machine()}",
                              "cases": cases, "wait": args.wait}}
    server = Server(LOG)
    try:
        if not server.wait(r"Done \(", 0, timeout=900):
            raise RuntimeError("the server did not start")
        server.run("voidcraftdev inspect environment 0", settle=1)
        wait = args.wait
        if "earth" in cases:
            case_ship(server, results, "earth", "endeavour", EARTH, wait)
        if "mercury" in cases:
            case_ship(server, results, "mercury", "endeavour", MERCURY, wait)
        if "light" in cases:
            case_ship(server, results, "light", "endeavour", MERCURY, wait * 2,
                      lambda ship: {"swapped": swap_emitters(server, ship, "light")})
        if "capital" in cases:
            case_ship(server, results, "capital", "endeavour", MERCURY, wait,
                      lambda ship: {"swapped": swap_emitters(server, ship, "capital")})
        if "deep" in cases:
            case_ship(server, results, "deep", "endeavour", DEEP, wait * 2)
        if "polarized" in cases:
            case_ship(server, results, "polarized", "endeavour", DEEP, wait * 2,
                      lambda ship: {"polarize": server.run(f"voidcraftdev defense {ship} polarize on")})
        if "rotation" in cases:
            ship = spawn(server, "endeavour", 0, 200, -MERCURY)
            before = watch(server, ship, wait)
            server.run(f"voidcraftdev helm {ship} yawleft", settle=6)
            server.run(f"voidcraftdev helm {ship} estop", settle=10)
            after = watch(server, ship, wait)
            results["rotation"] = {"ship": ship, "before": before, "after": after}
            server.run("voidcraftdev ship despawn all", settle=5)
        if "cooling" in cases:
            def scram(ship):
                reactors = components(server, ship, GENERATOR_TYPE)
                for reactor, _ in reactors:
                    server.run(f"voidcraftdev reactor scram {ship} {reactor}", settle=0.3)
                return {"scrammed": [r for r, _ in reactors]}
            case_ship(server, results, "cooling", "endeavour", DEEP, wait * 2, scram)
        if "size" in cases:
            small = spawn(server, "halcyon", -300, 200, -MERCURY)
            large = spawn(server, "strake", 300, 200, -MERCURY)
            time.sleep(wait)
            results["size"] = {"small": inspect(server, small), "large": inspect(server, large)}
            server.run("voidcraftdev ship despawn all", settle=5)
        if "armour" in cases:
            plate = spawn(server, "endeavour", -300, 200, -DEEPER)
            other = spawn(server, "strake", 300, 200, -DEEPER)
            time.sleep(wait * 2)
            results["armour"] = {"endeavour": inspect(server, plate), "strake": inspect(server, other)}
            server.run("voidcraftdev ship despawn all", settle=5)
    except Exception as failure:  # recorded for the judge, never hidden
        results["error"] = repr(failure)
        print(f"environment live smoke stopped: {failure!r}", file=sys.stderr, flush=True)
    finally:
        server.stop()
        RESULTS.write_text(json.dumps(results, indent=2), encoding="utf-8")
    print(f"wrote {RESULTS}", flush=True)
    return 1 if "error" in results else 0


if __name__ == "__main__":
    sys.exit(main())
