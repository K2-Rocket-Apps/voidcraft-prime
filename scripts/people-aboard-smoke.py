#!/usr/bin/env python3
"""Live checks for the people and things aboard ships and on planets (ADR-0079 Amendment 6, ADR-0170 A7, ADR-0176 D6).

``server`` starts one dedicated server with ``PeopleAboardWitness``: hunger under way, what held crew drop, shoot, leave
when they die and where they log in again, also after their ship has left that world, mobs in a crash, blocks built into
somebody, a lift that ends in a berry bush, beds and falling things on Luna and Mars, a snow layer laid on a ship at
every stage of a planet crossing, a suit under water, and a flooded hole.

``client`` starts one real client with its own world under Xvfb and ``CrewObstacleTour``: a player her gravity holds
walks into a boulder, another ship and a boat, and over honey, soul sand, slime and a cobweb, and is hurt on a ship on
her side and upside down. ``--largest-ship`` ends it aboard the USS Cosco, to time one held player's step there.

The harnesses are copied into the source tree for the run and taken out again. Run nothing else under Gradle here
meanwhile. PASS or FAIL per line; the run counts only when this exits 0.
"""

from __future__ import annotations

import argparse
import os
import re
import shutil
import signal
import socket
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RUN = ROOT / "run"
HERE = ROOT / "verification/world-people-aboard"
MOD_JSON = ROOT / "modules/voidcraft-bootstrap/src/main/resources/fabric.mod.json"
CLIENT = ROOT / "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
WITNESS = ROOT / "modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/PeopleAboardWitness.java"
TOUR = CLIENT / "gravity/CrewObstacleTour.java"
WORLD = "people-aboard"
SERVER_CASES = ("14", "10", "water", "19", "17", "12", "15", "lift", "world", "9")
CLIENT_CASES = ("boulder", "ship", "boat", "effects", "hurt", "cost")


def replace_once(text: str, old: str, new: str) -> str:
    if text.count(old) != 1:
        raise SystemExit(f"people-aboard-smoke: expected one {old!r}; the harness needs an update")
    return text.replace(old, new)


def game_processes() -> list[int]:
    """The game this checkout started: a development launch whose working directory is this checkout's run/."""
    found = []
    for entry in Path("/proc").iterdir():
        if entry.name.isdigit():
            try:
                if (b"fabric.dli.env=" in (entry / "cmdline").read_bytes()
                        and Path(os.readlink(entry / "cwd")) == RUN):
                    found.append(int(entry.name))
            except OSError:
                pass
    return found


def free_port() -> int:
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return probe.getsockname()[1]


def start_display() -> tuple[subprocess.Popen, str]:
    for number in range(140, 190):
        if Path(f"/tmp/.X{number}-lock").exists():
            continue
        display = subprocess.Popen(["Xvfb", f":{number}", "-screen", "0", "1280x720x24", "-nolisten", "tcp"],
                                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        time.sleep(2)
        if display.poll() is None:
            return display, f":{number}"
    raise SystemExit("people-aboard-smoke: no free X display")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("side", choices=("server", "client"))
    parser.add_argument("--cases", default=",".join(SERVER_CASES), help="server: which of " + ",".join(SERVER_CASES))
    parser.add_argument("--largest-ship", action="store_true", help="client: end aboard the USS Cosco")
    parser.add_argument("--heap", default=None, help="the game's heap (default 3G; 6G with --largest-ship)")
    parser.add_argument("--timeout", type=int, default=2700, help="seconds before the run is abandoned")
    parser.add_argument("--patience", type=int, default=30, help="seconds a game gets to stop by itself")
    options = parser.parse_args()
    # Stopped from outside, it still takes its game, its screen and its harness away.
    signal.signal(signal.SIGTERM, lambda *_: sys.exit("people-aboard-smoke: stopped"))
    server = options.side == "server"
    cases = options.cases.split(",")
    if not set(cases) <= set(SERVER_CASES):
        parser.error("unknown case")
    for harness in (WITNESS, TOUR):
        if harness.exists():
            raise SystemExit(f"people-aboard-smoke: {harness} exists; a previous run was not cleaned up")
    if game_processes():
        raise SystemExit("people-aboard-smoke: a game is already running from this checkout")

    report = ROOT / "build/reports/runtime"
    report.mkdir(parents=True, exist_ok=True)
    log = report / f"people-aboard-{options.side}.log"
    bootstrap = CLIENT / "VoidcraftClientBootstrap.java"
    saved = {path: path.read_bytes() for path in (MOD_JSON, bootstrap)}
    display = None
    launcher = None
    timed_out = False
    try:
        witness = (HERE / "PeopleAboardWitness.java.txt").read_text(encoding="utf-8")
        witness = replace_once(witness, f'CASES = "{",".join(SERVER_CASES)}"', f'CASES = "{",".join(cases)}"')
        WITNESS.write_text(witness, encoding="utf-8")
        RUN.mkdir(parents=True, exist_ok=True)
        environment = dict(os.environ)
        # A development game shuffles its mods, so whose end of tick comes first changes from run to run. Use the
        # order players get.
        environment["JAVA_TOOL_OPTIONS"] = (environment.get("JAVA_TOOL_OPTIONS", "")
                                            + " -Dfabric.debug.disableModShuffle=true").strip()
        if server:
            main_entry = '"dev.voidcraft.bootstrap.VoidcraftBootstrap"'
            MOD_JSON.write_text(replace_once(MOD_JSON.read_text(encoding="utf-8"), main_entry,
                                             main_entry + ',\n      "dev.voidcraft.bootstrap.PeopleAboardWitness"'),
                                encoding="utf-8")
            shutil.rmtree(RUN / WORLD, ignore_errors=True)
            (RUN / "eula.txt").write_text("eula=true\n", encoding="utf-8")
            (RUN / "server.properties").write_text(
                f"level-name={WORLD}\nlevel-type=minecraft\\:flat\ngenerate-structures=false\nspawn-npcs=false\n"
                "spawn-animals=true\nspawn-monsters=false\nview-distance=6\nsimulation-distance=5\nmax-players=8\n"
                "online-mode=false\nenable-status=false\nserver-ip=127.0.0.1\nspawn-protection=0\n"
                f"server-port={free_port()}\nmax-tick-time=-1\n", encoding="utf-8")
        else:
            tour = (HERE / "CrewObstacleTour.java.txt").read_text(encoding="utf-8")
            if options.largest_ship:
                tour = replace_once(tour, "LARGEST_SHIP = false", "LARGEST_SHIP = true")
            TOUR.write_text(tour, encoding="utf-8")
            anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
            register = "        dev.voidcraft.adapter.fabric.client.gravity.CrewObstacleTour.register();\n"
            source = bootstrap.read_text(encoding="utf-8")
            at = source.index(anchor)
            bootstrap.write_text(source[:at] + register + source[at:], encoding="utf-8")
            shutil.rmtree(RUN / "saves" / WORLD, ignore_errors=True)
            (RUN / "options.txt").write_text(
                "onboardAccessibility:false\npauseOnLostFocus:false\nguiScale:2\nrenderDistance:6\n"
                "simulationDistance:5\nrenderClouds:\"false\"\nnarrator:0\ntutorialStep:none\n"
                "soundCategory_master:0.0\n", encoding="utf-8")
            display, environment["DISPLAY"] = start_display()
        heap = options.heap or ("6G" if options.largest_ship else "3G")
        command = ["./gradlew", "runServer" if server else "runClient", "--no-daemon", "--console=plain",
                   "-Dvoidcraft.devCommands=true", f"-Dvoidcraft.runHeap={heap}"]
        print("$ " + " ".join(command), flush=True)
        with log.open("wb") as output:
            launcher = subprocess.Popen(command, cwd=ROOT, env=environment, stdin=subprocess.DEVNULL, stdout=output,
                                        stderr=subprocess.STDOUT)
            deadline = time.monotonic() + options.timeout
            while launcher.poll() is None:
                if time.monotonic() > deadline:
                    timed_out = True
                    break
                time.sleep(1)
    finally:
        # Asked to stop once more, it goes on with this: broken off here, it would leave its game and harness behind.
        for asked in (signal.SIGTERM, signal.SIGINT):
            signal.signal(asked, signal.SIG_IGN)
        for stop in (signal.SIGTERM, signal.SIGKILL):
            for process in game_processes():
                os.kill(process, stop)
            wait = time.monotonic() + options.patience
            while game_processes() and time.monotonic() < wait:
                time.sleep(1)
        if launcher and launcher.poll() is None:
            try:
                launcher.wait(120)
            except subprocess.TimeoutExpired:
                launcher.kill()
        if display:
            display.terminate()
            display.wait()
        WITNESS.unlink(missing_ok=True)
        TOUR.unlink(missing_ok=True)
        for path, before in saved.items():
            path.write_bytes(before)

    lines, problems = judge(log.read_text(encoding="utf-8", errors="replace"),
                            wanted(options.side, cases, options.largest_ship), timed_out)
    print("\n".join(lines))
    passed = sum(" PASS " in line for line in lines)
    print(f"{passed} passed, {len(problems)} failed; log {log}")
    for problem in problems:
        print("  " + problem)
    return 1 if problems or not passed else 0


def wanted(side: str, cases: list[str], largest_ship: bool = False) -> list[str]:
    """What a run must have started."""
    if side == "server":
        return [f"PEOPLE {case} BEGIN" for case in cases]
    return [f"PEOPLE 16 {case} BEGIN" for case in CLIENT_CASES + (("largest",) if largest_ship else ())]


def judge(text: str, wanted: list[str], timed_out: bool) -> tuple[list[str], list[str]]:
    """The harness's own lines in a game's log, and what is wrong with them."""
    lines = [found.group(1) for found in re.finditer(r"(PEOPLE .*)", text)]
    problems = [line for line in lines if re.match(r"PEOPLE (\S+ ){1,3}FAIL\b", line)]
    problems += [f"missing: {line}" for line in wanted if line not in lines]
    if "PEOPLE DONE" not in lines:
        problems.append("missing: PEOPLE DONE" + (" (timed out)" if timed_out else ""))
    if any("Mixin apply" in line and "failed" in line for line in text.splitlines()):
        problems.append("a mixin did not apply")
    return lines, problems


if __name__ == "__main__":
    sys.exit(main())
