#!/usr/bin/env python3
"""ADR-0174 live check: the four five-class ships on a client-free dedicated server, with their tick cost.

Boots the pinned dedicated server (no client classes on the classpath) on a fresh superflat world and, for each of
USS Endeavour 4, USS Endeavour 5, USS Thessaly and USS Concordance in turn (named as the spawn reports
them):

  1. resets the `space stats` window and spawns her with `/voidcraftdev ship spawn <kind>`;
  2. requires "<name> spawned as ship#N", and records how long the streamed build took on the wall clock;
  3. lets her stand for --settle seconds, then reads `space stats` and records the whole-tick p50/p95/max and the
     ticks over 50 ms while she stood (Voidcraft's start-of-tick to end-of-tick wall time, Issue #38 slice 4);
  4. requires `ship list` to report her, then despawns her.

An idle window is measured first, so every ship's numbers have a baseline from the same JVM and world. The run then
requires a clean save and shutdown with no tick-loop exception, mixin failure, missing class or crash report.

It is a smoke and a measurement, not a performance gate: it fails on a ship that does not build, does not register,
or breaks the server, and writes the numbers to report.txt for the pull request. It does not fly, fight or render.

Usage:
  scripts/five-class-dedicated-smoke.py --prepare   # exports the pinned launch first (no other Gradle running)
  scripts/five-class-dedicated-smoke.py             # reuses build/large-hull-launch.json
"""
import argparse
import importlib.util
import json
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]
SHIPS = [("endeavour4", "Endeavour 4"), ("endeavour5", "Endeavour 5"),
         ("thessaly", "USS Thessaly"), ("concordance", "USS Concordance"),
         ("aeternum", "USS Aeternum"), ("cosco", "USS Cosco"), ("tempest", "USS Tempest")]
WHOLE_TICK = re.compile(r"server whole tick: samples=(\d+) p50Ms=([0-9.]+) p95Ms=([0-9.]+) maxMs=([0-9.]+)"
                        r" over50Ms=(\d+)")
FATAL = ("Mixin apply failed", "Exception in server tick loop", "Encountered an unexpected exception",
         "Failed to start the minecraft server", "NoClassDefFoundError", "Couldn't save chunk")


def quote(value):
    return '"' + str(value).replace("\\", "\\\\").replace('"', '\\"') + '"'


def prepare():
    """Exports the pinned Loom launch exactly as scripts/large-hull-visibility-smoke.py --prepare does."""
    spec = importlib.util.spec_from_file_location(
        "large_hull_visibility", ROOT / "scripts/large-hull-visibility-smoke.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    with tempfile.TemporaryDirectory(prefix="voidcraft-five-class-") as temporary:
        init = Path(temporary) / "launch.init.gradle"
        init.write_text(module.INIT, encoding="utf-8")
        gradle = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
        return subprocess.run([str(gradle), "exportLargeHullLaunch", "--init-script", str(init), "--console=plain"],
                              cwd=ROOT).returncode == 0


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--prepare", action="store_true")
    parser.add_argument("--out", type=Path, default=ROOT / "build/reports/five-class-dedicated")
    parser.add_argument("--java", default=shutil.which("java"))
    parser.add_argument("--heap", default="8G")
    parser.add_argument("--settle", type=int, default=30, help="seconds each ship stands before her window is read")
    parser.add_argument("--ships", nargs="+", choices=[kind for kind, _ in SHIPS], default=[k for k, _ in SHIPS[:4]])
    args = parser.parse_args()
    out = args.out.resolve()
    if out.exists():
        shutil.rmtree(out)
    out.mkdir(parents=True)
    report = []
    process = None

    def check(name, condition, detail=""):
        line = ("PASS " if condition else "FAIL ") + name + (": " + detail if detail else "")
        report.append(line)
        print(line, flush=True)
        if not condition:
            raise RuntimeError(line)

    def note(line):
        report.append("INFO " + line)
        print("INFO " + line, flush=True)

    try:
        if args.prepare:
            check("pinned launch exported", prepare())
        launch = json.loads((ROOT / "build/large-hull-launch.json").read_text())
        entries = [entry for entry in launch["classpath"].split(os.pathsep) if not any(
            part in entry.lower().replace("\\", "/") for part in
            ("/classes/java/client", "/resources/client", "minecraft-clientonly", "-client-", "-client/"))]
        tokens = ["-Xmx" + args.heap, "-Dfabric.dli.config=" + str(ROOT / ".gradle/loom-cache/launch.cfg"),
                  "-Dfabric.dli.env=server", "-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotServer",
                  "-Dterminal.jline=false", "-Dterminal.ansi=false", "-Dvoidcraft.devCommands=true",
                  "-cp", os.pathsep.join(entries), "net.fabricmc.devlaunchinjector.Main", "nogui"]
        argument_file = out / "launch.args"
        argument_file.write_text("\n".join(map(quote, tokens)), encoding="utf-8")
        (out / "eula.txt").write_text("eula=true\n", encoding="utf-8")
        with socket.socket() as probe:
            probe.bind(("127.0.0.1", 0))
            port = probe.getsockname()[1]
        (out / "server.properties").write_text(
            "level-name=world\nlevel-type=minecraft:flat\ngenerate-structures=false\n"
            "spawn-npcs=false\nspawn-animals=false\nspawn-monsters=false\nview-distance=4\n"
            "simulation-distance=4\nonline-mode=false\nsync-chunk-writes=false\nmax-tick-time=-1\n"
            f"server-ip=127.0.0.1\nserver-port={port}\n", encoding="utf-8")
        path = out / "server.log"
        with path.open("w", encoding="utf-8") as log:
            process = subprocess.Popen([args.java, "@" + str(argument_file)], cwd=out, stdin=subprocess.PIPE,
                                       stdout=log, stderr=subprocess.STDOUT, text=True)

            def content():
                return path.read_text(errors="replace")

            def wait(pattern, since, timeout=180):
                deadline = time.monotonic() + timeout
                while time.monotonic() < deadline:
                    text = content()
                    match = re.search(pattern, text[since:])
                    if match:
                        return match
                    if process.poll() is not None:
                        raise RuntimeError(f"server exited {process.returncode}: {text[-3000:]}")
                    time.sleep(0.5)
                raise RuntimeError("timeout waiting for " + pattern)

            def command(value):
                process.stdin.write(value + "\n")
                process.stdin.flush()

            def window(label, seconds):
                mark = len(content())
                command("voidcraftdev space stats reset")
                time.sleep(seconds)
                command("voidcraftdev space stats")
                found = wait(WHOLE_TICK.pattern, mark, 60)
                samples, p50, p95, peak, over = found.groups()
                note(f"{label}: whole tick samples={samples} p50={p50} ms p95={p95} ms max={peak} ms"
                     f" over50ms={over}")
                return float(p95)

            wait("For help, type", 0, 300)
            check("client-free dedicated server starts", True)
            window("idle baseline", args.settle)
            for slot, kind in enumerate(args.ships):
                name = dict(SHIPS)[kind]
                mark = len(content())
                started = time.monotonic()
                command(f"voidcraftdev ship spawn {kind} {slot * 640} -60 0")
                found = wait(re.escape(name) + r" spawned as ship#(\d+) at [^:]*: (\d+) components discovered"
                             r".*?ship despawn (\d+) takes", mark, 1800)
                ship, components, number = found.groups()
                check(f"{name} builds and registers", int(components) > 0,
                      f"ship#{ship}, {components} components, {time.monotonic() - started:.1f} s on the wall clock")
                window(f"{name} standing", args.settle)
                mark = len(content())
                command("voidcraftdev ship list")
                wait("ship#" + ship, mark, 60)
                check(f"{name} is listed as a Voidcraft ship", True)
                mark = len(content())
                command(f"voidcraftdev ship despawn {number}")
                wait("despawned", mark, 300)
            mark = len(content())
            command("save-all flush")
            wait("Saved the game", mark, 300)
            command("stop")
            process.wait(timeout=180)
            text = content()
            shutdown = text.rpartition("Stopping server")[2]
            fatal = [marker for marker in FATAL if marker in text]
            check("saves and shuts down cleanly", process.returncode == 0 and "All dimensions are saved" in shutdown
                  and not fatal and not list((out / "crash-reports").glob("*.txt")), ", ".join(fatal))
    except Exception as failure:
        if not report or not report[-1].startswith("FAIL"):
            report.append("FAIL " + str(failure))
            print(report[-1], flush=True)
    finally:
        if process is not None and process.poll() is None:
            process.terminate()
            try:
                process.wait(timeout=30)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()
        (out / "report.txt").write_text("\n".join(report) + "\n", encoding="utf-8")
    return int(any(line.startswith("FAIL ") for line in report) or not report)


if __name__ == "__main__":
    raise SystemExit(main())
