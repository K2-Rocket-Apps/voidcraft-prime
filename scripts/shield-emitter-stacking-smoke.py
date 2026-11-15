#!/usr/bin/env python3
"""Live check that a shield face's strength scales with the emitters a player stacks on it.

What it does, on one real Fabric dedicated server with Valkyrien Skies and the developer commands:

1. ``/voidcraftdev ship spawn endeavour`` builds a whole Endeavour from the console.
2. Her Dorsal emitter is found from the server's own ``inspect component`` output (the highest
   ``voidcraft:shield/emitter``), and her hull origin from it.
3. For each case (a class and a count), the Dorsal face is rebuilt by ``/setblock`` in her own
   shipyard: her Dorsal emitter set to that class, plus ``count - 1`` more beside it, each with its
   own ``voidcraft:reactor_core_capital`` directly above it, the way the owner tested. Every block
   of the previous case is cleared first. ``--layout raised`` puts the extra emitters one layer
   above hers, where every one is Dorsal by position too; ``--layout roof`` puts them on her roof
   surface nearest her Dorsal emitter, as a player builds (the cells ``EndeavourShieldStackingTest``
   writes to ``build/endeavour-roof.csv``). ``--placed hand`` (the default) sets each emitter in
   the state a player's placement gives it, ``[placed=true]``, so the hull around it decides its
   face; ``--placed none`` leaves a bare block, as a generated hull's or an older world's, which
   keeps the position rule (ADR-0048 Amendment 1).
4. The run waits until ``inspect shield`` reports the Dorsal face holding a full charge, then hits
   it with ``/voidcraftdev shield hit <ship> <point above her> 1000``. ``inspect shield``'s census
   of every face is recorded first, so a run shows where each emitter went.
5. Each case is judged from the server's own output against the shipped tuning: the face's emitter
   count is the count placed (unless ``--expect-dorsal report``), its capacity is the summed class
   weight times 1000, it filled, the hit was absorbed (no overflow) whenever the face held enough,
   it collapsed when it did not, and the charge the hit left (the reply's own ``charge=`` field, read
   before the next tick's recharge) is what was there less what was absorbed.

Nothing here computes a shield value the server did not print except the expected numbers, which
come from ``ShieldTuning.defaults()`` (1000 watt-ticks a standard emitter; light 500, capital 4000).

Usage: python3 scripts/shield-emitter-stacking-smoke.py [--cases standard:1,...] [--layout raised|roof]
       [--placed hand|none] [--expect-dorsal all|report]
Writes: build/reports/runtime/shield-emitter-stacking-smoke.{log,txt}
Exit:   0 only when every case passes.
"""

from __future__ import annotations

import argparse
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

ROOT = pathlib.Path(__file__).resolve().parent.parent
REPORT_DIR = ROOT / "build" / "reports" / "runtime"
LOG = REPORT_DIR / "shield-emitter-stacking-smoke.log"
SUMMARY = REPORT_DIR / "shield-emitter-stacking-smoke.txt"
RUN_DIR = ROOT / "run"
LEVEL = "voidcraft-shield-stacking-smoke"

WEIGHT = {"light": 500, "standard": 1000, "capital": 4000}
BLOCK = {
    "light": "voidcraft:shield_emitter_light",
    "standard": "voidcraft:shield_emitter",
    "capital": "voidcraft:shield_emitter_capital",
}
CORE = "voidcraft:reactor_core_capital"
PER_STANDARD_CAPACITY = 1000
DORSAL_EMITTER = (0, 7, 6)  # EndeavourHull.DORSAL_EMITTER, hull-relative
DEFAULT_CASES = ("standard:1,standard:2,standard:4,standard:10,standard:30,"
                 "light:1,light:2,light:10,capital:1,capital:2,capital:10")
HIT_ENERGY = 1000


def roof_cells(count: int, roof: list[tuple[int, int, int]]) -> list[tuple[int, int, int]]:
    """Hull-relative cells a player stacking emitters "on top, in the same section" would use: the roof columns
    nearest her Dorsal emitter, two apart, each emitter on the column's top block. The list is the one
    ``EndeavourShieldStackingTest.roofCells`` computes from her blueprint, so the live run and the in-process one
    stack on the same cells."""
    if count - 1 > len(roof):
        raise SystemExit(f"{len(roof)} roof cells known, {count - 1} needed")
    return roof[:count - 1]


def stack_offsets(count: int) -> list[tuple[int, int, int]]:
    """Where the extra emitters go, relative to her Dorsal emitter: one layer up, on odd x so none
    sits on the original emitter's own core, two cells apart so every core is beside only its own
    emitter."""
    return [(-7 + 2 * (i % 8), 1, -6 + 2 * (i // 8)) for i in range(count - 1)]


class Server:
    def __init__(self, log_path: pathlib.Path):
        self.lines: list[str] = []
        self.lock = threading.Lock()
        self.log = open(log_path, "w", encoding="utf-8")
        port = free_port()
        write_properties(port)
        self.proc = subprocess.Popen(
            ["./gradlew", "runServer", "--no-daemon", "--console=plain", "--offline",
             "-Dvoidcraft.devCommands=true"],
            cwd=ROOT, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
            text=True, bufsize=1)
        self.reader = threading.Thread(target=self._read, daemon=True)
        self.reader.start()
        self.marks = 0

    def _read(self):
        for line in self.proc.stdout:
            with self.lock:
                self.lines.append(line.rstrip("\n"))
            self.log.write(line)
            self.log.flush()

    def wait_for(self, pattern: str, timeout: float, start: int = 0) -> re.Match | None:
        rx = re.compile(pattern)
        deadline = time.time() + timeout
        while time.time() < deadline:
            with self.lock:
                for line in self.lines[start:]:
                    m = rx.search(line)
                    if m:
                        return m
            if self.proc.poll() is not None:
                return None
            time.sleep(0.25)
        return None

    def send(self, command: str):
        self.proc.stdin.write(command + "\n")
        self.proc.stdin.flush()

    def run(self, command: str, settle: float = 1.5) -> list[str]:
        """Sends one command between two markers and returns the lines between them."""
        self.marks += 1
        begin, end = f"MARK-{self.marks}-BEGIN", f"MARK-{self.marks}-END"
        self.send(f"say {begin}")
        self.send(command)
        time.sleep(settle)
        self.send(f"say {end}")
        self.wait_for(re.escape(end), 60)
        with self.lock:
            text = list(self.lines)
        lo = next(i for i, l in enumerate(text) if begin in l)
        hi = next(i for i, l in enumerate(text) if end in l)
        return text[lo + 1:hi]

    def stop(self):
        try:
            self.send("stop")
        except BrokenPipeError:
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
    shutil.rmtree(RUN_DIR / "crash-reports", ignore_errors=True)
    (RUN_DIR / "eula.txt").write_text("eula=true\n")
    (RUN_DIR / "server.properties").write_text(f"""level-name={LEVEL}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=6
simulation-distance=6
max-players=1
online-mode=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port={port}
""")


def regions(lines: list[str]) -> dict[str, dict]:
    """``inspect shield``'s per-region lines, plus its ``power:`` lines when present."""
    out: dict[str, dict] = {}
    for line in lines:
        m = re.search(r"\b(FORWARD|AFT|PORT|STARBOARD|DORSAL|VENTRAL):charge=([0-9.]+)/([0-9.]+)"
                      r":enabled=(\w+):collapsed=(\w+):freq=[0-9.]+:emitters=(\d+)", line)
        if m:
            out.setdefault(m.group(1), {}).update(
                charge=float(m.group(2)), capacity=float(m.group(3)),
                collapsed=m.group(5) == "true", emitters=int(m.group(6)))
        p = re.search(r"power (FORWARD|AFT|PORT|STARBOARD|DORSAL|VENTRAL):charge=(\d+)/(\d+)"
                      r".*:emitters=(\d+):demand=(\d+):delivered=(\d+):shed=(\w+)", line)
        if p:
            out.setdefault(p.group(1), {}).update(
                nominal=int(p.group(3)), operational=int(p.group(4)), demand=int(p.group(5)),
                delivered=int(p.group(6)), shed=p.group(7))
    return out


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--cases", default=DEFAULT_CASES)
    parser.add_argument("--fill-timeout", type=float, default=90.0)
    parser.add_argument("--layout", choices=("raised", "roof"), default="raised",
                        help="raised: one layer above her emitter, every extra emitter Dorsal by construction; "
                             "roof: on the roof surface nearest her Dorsal emitter, as a player builds")
    parser.add_argument("--roof", default=str(ROOT / "build" / "endeavour-roof.csv"),
                        help="hull-relative x,y,z of each roof emitter, written by EndeavourShieldStackingTest")
    parser.add_argument("--placed", choices=("hand", "none"), default="hand",
                        help="hand: each emitter in the state a player's placement gives it ([placed=true]); "
                             "none: a bare block, as a generated hull's or an older world's")
    parser.add_argument("--expect-dorsal", choices=("all", "report"), default="all",
                        help="all: every placed emitter must join Dorsal; report: only record where they went")
    args = parser.parse_args()
    cases = [(c.split(":")[0], int(c.split(":")[1])) for c in args.cases.split(",")]

    REPORT_DIR.mkdir(parents=True, exist_ok=True)
    summary = open(SUMMARY, "w", encoding="utf-8")

    def note(text: str):
        print(text, flush=True)
        summary.write(text + "\n")
        summary.flush()

    note("# shield emitter stacking live smoke")
    note(f"date: {time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime())}")
    note(f"host: {os.uname().sysname} {os.uname().release} {os.uname().machine}")
    note(f"cases: {args.cases}")
    note(f"layout: {args.layout}")
    note(f"placed: {args.placed}")
    roof: list[tuple[int, int, int]] = []
    if args.layout == "roof":
        for line in open(args.roof, encoding="utf-8"):
            roof.append(tuple(int(v) for v in line.strip().split(",")))
    block_state = "[placed=true]" if args.placed == "hand" else ""
    failures: list[str] = []
    server = Server(LOG)
    try:
        if not server.wait_for(r"For help, type", 900):
            note("FAIL the server never finished starting")
            return 1
        if not server.wait_for(r"Voidcraft developer commands are ENABLED", 5):
            note("FAIL the developer command flag did not reach the game JVM")
            return 1
        note("ok   server started with the developer commands")
        server.run("forceload add -64 -64 64 64", 3)
        reply = server.run("voidcraftdev ship spawn endeavour 0 -60 0", 5)
        note("spawn: " + " | ".join(reply)[:400])
        ship = None
        for _ in range(60):
            listing = " ".join(server.run("voidcraftdev ship list", 1))
            ids = re.findall(r"ship#(\d+)", listing)
            for candidate in ids:
                comps = server.run(f"voidcraftdev inspect component {candidate} voidcraft:shield/emitter", 1)
                if any(re.search(r"components of voidcraft:shield/emitter: live=6", l) for l in comps):
                    ship = candidate
                    break
            if ship:
                break
            time.sleep(2)
        if not ship:
            note("FAIL no ship with the Endeavour's six shield emitters appeared")
            return 1
        note(f"ok   the Endeavour is ship#{ship}")
        time.sleep(10)
        comps = server.run(f"voidcraftdev inspect component {ship} voidcraft:shield/emitter", 1)
        cells = []
        for line in comps:
            m = re.search(r"voidcraft:shield/emitter(?: class=(\w+))? .* at=\((-?\d+),(-?\d+),(-?\d+)\)", line)
            if m:
                cells.append((m.group(1) or "STANDARD", int(m.group(2)), int(m.group(3)), int(m.group(4))))
        note("as built: " + ", ".join(f"{g}@{x},{y},{z}" for g, x, y, z in cells))
        top = max(cells, key=lambda c: c[2])
        dorsal = (top[1], top[2], top[3])
        origin = tuple(d - h for d, h in zip(dorsal, DORSAL_EMITTER))
        note(f"dorsal emitter at shipyard {dorsal} ({top[0]}), hull origin {origin}")
        frame = " ".join(server.run(f"voidcraftdev inspect ship {ship}", 1))
        world = re.search(r"worldAnchor=WorldPoint\[x=(-?[0-9.eE+]+), y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\]", frame)
        model = re.search(r"modelAnchor=ModelPoint\[x=(-?[0-9.eE+]+), y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\]", frame)
        if not world or not model:
            note("FAIL inspect ship printed no frame anchors")
            return 1
        wa = [float(v) for v in world.groups()]
        ma = [float(v) for v in model.groups()]
        # A point 25 m straight above her Dorsal emitter. The spawn is yaw 0 on a level pad, and the
        # hit's own reply names the region it classified, which every case asserts is DORSAL.
        target = (wa[0] + dorsal[0] + 0.5 - ma[0], wa[1] + dorsal[1] + 25.0 - ma[1],
                  wa[2] + dorsal[2] + 0.5 - ma[2])

        def at(offset):
            return tuple(d + o for d, o in zip(dorsal, offset))

        def setblock(cell, block):
            server.send(f"setblock {cell[0]} {cell[1]} {cell[2]} {block}")

        placed: list[tuple[int, int, int]] = []
        for grade, count in cases:
            label = f"{grade}x{count}"
            # Clear the previous case's stack, then build this one.
            for cell in placed:
                setblock(cell, "minecraft:air")
            placed = []
            time.sleep(1.5)
            setblock(dorsal, BLOCK[grade] + block_state)
            core_above_original = at((0, 1, 0))
            setblock(core_above_original, CORE)
            placed.append(core_above_original)
            if args.layout == "roof":
                offsets = [tuple(c - d for c, d in zip(cell, DORSAL_EMITTER)) for cell in roof_cells(count, roof)]
            else:
                offsets = stack_offsets(count)
            for offset in offsets:
                emitter = at(offset)
                setblock(emitter, BLOCK[grade] + block_state)
                setblock(at((offset[0], offset[1] + 1, offset[2])), CORE)
                placed += [emitter, at((offset[0], offset[1] + 1, offset[2]))]
            time.sleep(3)
            census = regions(server.run(f"voidcraftdev inspect shield {ship}", 1))
            note(f"census {grade}x{count}: " + " ".join(f"{r}={census.get(r, {}).get('emitters')}"
                                                      for r in ("FORWARD", "AFT", "PORT", "STARBOARD", "DORSAL", "VENTRAL")))
            dorsal_count = count if args.expect_dorsal == "all" else census.get("DORSAL", {}).get("emitters", 0)
            expected_capacity = WEIGHT[grade] * PER_STANDARD_CAPACITY // 1000 * dorsal_count
            state = {}
            deadline = time.time() + args.fill_timeout
            while time.time() < deadline:
                state = regions(server.run(f"voidcraftdev inspect shield {ship}", 1)).get("DORSAL", {})
                if (state.get("emitters") == dorsal_count and state.get("capacity") == expected_capacity
                        and state.get("charge") == expected_capacity and not state.get("collapsed")):
                    break
                time.sleep(2)
            before = state
            hit = " ".join(server.run(
                f"voidcraftdev shield hit {ship} {target[0]:.2f} {target[1]:.2f} {target[2]:.2f} {HIT_ENERGY}", 1))
            after = regions(server.run(f"voidcraftdev inspect shield {ship}", 0.5)).get("DORSAL", {})
            region = re.search(r"region=(\w+)", hit)
            left = re.search(r" charge=(\d+)/(\d+) emitters=(\d+)", hit)
            absorbed = re.search(r"absorbed=(\d+)", hit)
            overflow = re.search(r"overflow=(\d+)", hit)
            bypass = re.search(r"bypass=(\d+)", hit)
            collapsed = "COLLAPSED" in hit
            note(f"case {label}: before emitters={before.get('emitters')} capacity={before.get('capacity')} "
                 f"charge={before.get('charge')} nominal={before.get('nominal')} demand={before.get('demand')} "
                 f"delivered={before.get('delivered')} shed={before.get('shed')} | hit region="
                 f"{region and region.group(1)} bypass={bypass and bypass.group(1)} absorbed="
                 f"{absorbed and absorbed.group(1)} overflow={overflow and overflow.group(1)} collapsed={collapsed}"
                 f" | left by the hit {left and left.group(1)}/{left and left.group(2)}"
                 f" ({left and round(100 * int(left.group(1)) / max(1, int(left.group(2))))}%)"
                 f" | {after.get('charge')}/{after.get('capacity')} a moment later")
            case_failures = []
            if args.expect_dorsal == "all" and before.get("emitters") != count:
                case_failures.append(f"Dorsal reported {before.get('emitters')} emitters, placed {count}"
                                     " on her top")
            if before.get("capacity") != expected_capacity:
                case_failures.append(f"Dorsal capacity {before.get('capacity')}, expected {expected_capacity}")
            if before.get("charge") != expected_capacity:
                case_failures.append(f"Dorsal never filled: charge {before.get('charge')} of {expected_capacity}")
            if not region or region.group(1) != "DORSAL":
                case_failures.append(f"the hit classified {region and region.group(1)}, not DORSAL: {hit[:300]}")
            if not absorbed or not bypass:
                case_failures.append(f"the hit printed no energy outcome: {hit[:300]}")
            else:
                into = HIT_ENERGY - HIT_ENERGY * int(bypass.group(1)) // 1000
                want_absorbed = min(into, expected_capacity)
                if int(absorbed.group(1)) != want_absorbed:
                    case_failures.append(f"absorbed {absorbed.group(1)}, expected {want_absorbed}")
                want_after = 0 if into > expected_capacity else expected_capacity - into
                if not left or int(left.group(1)) != want_after:
                    case_failures.append(f"the hit left {left and left.group(1)}, expected {want_after}")
                if (into > expected_capacity) != collapsed:
                    case_failures.append(f"collapse {collapsed}, expected {into > expected_capacity}")
            for failure in case_failures:
                note(f"FAIL {label}: {failure}")
            if not case_failures:
                note(f"ok   {label}")
            failures += [f"{label}: {f}" for f in case_failures]
        problems = [l for l in server.lines if re.search(
            r"unexpected error:|unexpected failure in a devcommand executor|Exception in server tick loop"
            r"|Crash report saved", l)]
        for line in problems[:10]:
            note(f"FAIL server log: {line}")
        if problems:
            failures.append("server log reported errors")
    finally:
        server.stop()
    note("PASS" if not failures else f"FAIL ({len(failures)} failures)")
    return 0 if not failures else 1


if __name__ == "__main__":
    sys.exit(main())
