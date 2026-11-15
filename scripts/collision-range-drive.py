#!/usr/bin/env python3
"""Drive real developer commands and retain raw server records. Judge in a separate process."""
import contextlib
import json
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
OUT = ROOT / "build/reports/runtime/collision-range"
RUN = ROOT / "run"
CASES = ["drop", "rest", "miss", "speed5", "speed10", "speed30", "speed100", "speed300", "commands"]


class Server:
    def __init__(self, log):
        self.lines = []
        self.condition = threading.Condition()
        self.process = subprocess.Popen(["./gradlew", "runServer", "--no-daemon", "--console=plain",
                                         "-Dvoidcraft.devCommands=true"], cwd=ROOT, stdin=subprocess.PIPE,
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

    def wait(self, pattern, offset=0, timeout=120):
        deadline = time.monotonic() + timeout
        with self.condition:
            while time.monotonic() < deadline:
                for line in self.lines[offset:]:
                    found = re.search(pattern, line)
                    if found:
                        return found
                if self.process.poll() is not None:
                    raise RuntimeError("server exited before " + pattern)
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


def main():
    cases = sys.argv[1:] or CASES
    if any(case not in CASES for case in cases):
        raise ValueError("cases: " + " ".join(CASES))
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
    paths = [RUN / "server.properties", RUN / "config/voidcraft-server.json", RUN / "eula.txt"]
    backups = {p: p.read_bytes() if p.exists() else None for p in paths}
    server = None
    children = []
    reports = []
    try:
        with socket.socket() as probe:
            probe.bind(("127.0.0.1", 0))
            port = probe.getsockname()[1]
        world = f"voidcraft-collision-{tag}"
        (RUN / "eula.txt").write_text("eula=true\n")
        (RUN / "config").mkdir(exist_ok=True)
        (RUN / "config/voidcraft-server.json").write_text('{"schema":1,"profile":"development","devCommands":true}\n')
        (RUN / "server.properties").write_text(
            f"level-name={world}\nlevel-seed=659\nlevel-type=minecraft\\:flat\ngenerate-structures=false\n"
            f"server-ip=127.0.0.1\nserver-port={port}\nonline-mode=false\nenforce-secure-profile=false\n"
            "view-distance=8\nsimulation-distance=8\nmax-players=2\nspawn-protection=0\n"
            "spawn-npcs=false\nspawn-animals=false\nspawn-monsters=false\nsync-chunk-writes=false\n")
        server = Server(log)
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
            (camera / "options.txt").write_text("onboardAccessibility:false\npauseOnLostFocus:false\nrenderDistance:8\n")
            env = dict(os.environ, DISPLAY=display)
            children.append(subprocess.Popen(["./gradlew", "runClient", "--no-daemon", "--console=plain",
                                               "--args=--gameDir " + str(camera) + " --username CollisionCamera"
                                               f" --quickPlayMultiplayer 127.0.0.1:{port}"], cwd=ROOT, env=env,
                                              stdout=(OUT / f"camera-{tag}.log").open("w"), stderr=subprocess.STDOUT))
            server.wait("CollisionCamera joined the game", timeout=900)
            server.command("gamemode spectator CollisionCamera")
        for repeat in range(repeats):
            for case in cases:
                print(f"RUN {case} repeat={repeat + 1}/{repeats}", flush=True)
                server.collide("reset", expect=r"collision reset .*remaining=0")
                dimension = "minecraft:overworld" if case in ("drop", "rest") else "voidcraft:space"
                server.command(f"execute in {dimension} run tp CollisionPilot 0 90 20")
                if os.environ.get("COLLISION_CLIENT") == "1":
                    server.command(f"execute in {dimension} run tp CollisionCamera 20 90 -20 45 15")
                if case in ("drop", "rest"):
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
                    from PIL import ImageGrab
                    frames = OUT / f"camera-{tag}"
                    frames.mkdir(exist_ok=True)
                    ImageGrab.grab(xdisplay=display).save(frames / f"{case}-{repeat + 1}.png")
        server.collide("reset", expect=r"collision reset .*remaining=0")
        server.command("stop")
        if server.process.wait(timeout=120) != 0:
            raise RuntimeError("dedicated server shutdown failed")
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
            return result.returncode
        return 0
    finally:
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
