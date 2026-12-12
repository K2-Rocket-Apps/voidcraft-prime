#!/usr/bin/env python3
"""Issue #43's crash recovery: a warp killed with SIGKILL at each journalled stage, and the world booted again.

For each stage (spin-up; the corridor move journalled but not made; in the corridor; the arrival move journalled but
not made), on a fresh world: spawn the hull in voidcraft:space,
confirm a route to Alpha Centauri, ARM, CONFIRM and ENGAGE through the station pipeline, wait for the stage's own log
line, kill the server's JVM with SIGKILL, boot the same world again, and check from the server's own output that:

  - the drive recovered by observation (WARP-RECOVER) and settled (COOLDOWN or IDLE, or carried on and arrived),
  - its journal is clear,
  - every component the hull had is still there (no duplicate and no loss).

Prints PASS/FAIL per check; exits non-zero on any FAIL. Run nothing else under Gradle meanwhile.

Usage: python3 verification/issue-43-warp/live/warp_crash.py [hull] [stage ...]
       stages: spinup corridor-intent corridor arrival (default: all four)

The two "journalled but not made" stages run the first boot with -Dvoidcraft.warp.faultPause, which holds that move
once its journal entry is on disk (a move is otherwise made, and an arrival settled, within the tick it is
acknowledged, too fast for a kill to land between them); the second boot runs without it.
"""

import importlib.util
import pathlib
import re
import signal
import subprocess
import sys
import time

HERE = pathlib.Path(__file__).resolve().parent
_spec = importlib.util.spec_from_file_location("warp_live", HERE / "warp_live.py")
live = importlib.util.module_from_spec(_spec)
sys.argv_saved = list(sys.argv)
sys.argv = [sys.argv[0]]
_spec.loader.exec_module(live)
sys.argv = sys.argv_saved

ALL = ("spinup", "corridor-intent", "corridor", "arrival")
HULL = sys.argv[1] if len(sys.argv) > 1 and sys.argv[1] not in ALL else "endeavour"
STAGES = [a for a in sys.argv[1:] if a in ALL] or list(ALL)
# The log line each stage is killed on: the spin-up has begun; she is in her corridor slot; her arrival move is
# journalled and the engine has been asked to place her.
STAGE_LINE = {
    "spinup": r"WARP-ENGAGE ship=ship#{ship}\b",
    "corridor-intent": r"WARP-FAULTPAUSE ship=ship#{ship}\b request=\d+ move=corridor",
    "corridor": r"WARP-DEPART ship=ship#{ship}\b",
    "arrival": r"WARP-FAULTPAUSE ship=ship#{ship}\b request=\d+ move=arrival",
}
PAUSE = {"corridor-intent": "corridor", "arrival": "arrival"}

results = []


def check(name, ok, detail=""):
    results.append(ok)
    print(f"{'PASS' if ok else 'FAIL'} {name}" + (f": {detail}" if detail else ""), flush=True)


def kill_java():
    out = subprocess.run(["pgrep", "-f", "fabric.dli.env=server"], capture_output=True, text=True).stdout.split()
    for pid in out:
        try:
            subprocess.run(["kill", "-KILL", pid], check=False)
        except OSError:
            pass
    return out


def components(server, ship):
    text = server.ask(f"voidcraftdev inspect component {ship}", 4)
    found = re.findall(r"components: live=(\d+)", text)
    return found[-1] if found else None


def run(stage):
    world = f"voidcraft-warp-crash-{stage}"
    subprocess.run(["rm", "-rf", str(live.RUN / world)], check=True)
    server = live.Server()
    pause = PAUSE.get(stage)
    if not server.boot(world, [f"-Dvoidcraft.warp.faultPause={pause}"] if pause else []):
        check(f"[{stage}] the server started", False)
        return
    server.send(f"execute in voidcraft:space run voidcraftdev ship spawn {HULL} {live.START[0]} {live.START[1]}"
                f" {live.START[2]}")
    ship = None
    deadline = time.time() + 900
    while time.time() < deadline and ship is None:
        m = re.search(r"(?m)\b1\s+\S[^\n]*?ship#(\d+)\s+built\s*$", server.ask("voidcraftdev ship spawned", 5))
        ship = int(m.group(1)) if m else None
    check(f"[{stage}] the hull was built", ship is not None)
    if ship is None:
        server.stop()
        return
    before = components(server, ship)
    # A live server has autosaved its world long before a warp: the hull and her identity are on disk. Without
    # this, a kill minutes after the spawn loses the never-saved hull itself, and recovery rightly finds her gone.
    server.ask("save-all flush", 15)
    server.ask(f"voidcraftdev nav plan {ship} confirm voidcraft:centauri fastest", 4)
    server.ask(f"voidcraftdev warp {ship} arm", 3)
    for _ in range(80):
        if "READY since" in server.ask(f"voidcraftdev warp {ship} inspect", 3):
            break
    server.ask(f"voidcraftdev warp {ship} confirm", 3)
    mark = len(server.lines)
    server.ask(f"voidcraftdev warp {ship} engage", 1)
    hit = server.wait(STAGE_LINE[stage].format(ship=ship), 240, mark)
    check(f"[{stage}] reached the stage", hit is not None)
    killed = kill_java()
    check(f"[{stage}] the server was killed with SIGKILL", bool(killed), ",".join(killed))
    try:
        server.proc.wait(timeout=60)
    except subprocess.TimeoutExpired:
        server.proc.kill()
    server.log.close()

    again = live.Server()
    if not again.boot(world):
        check(f"[{stage}] the server started again", False)
        return
    try:
        recovered = again.wait(rf"WARP-RECOVER ship=ship#{ship}\b|WARP-ARRIVE ship=ship#{ship}\b", 300)
        check(f"[{stage}] the drive recovered by observation", recovered is not None,
              recovered.group(0) if recovered else "")
        settled = None
        for _ in range(120):
            text = again.ask(f"voidcraftdev warp {ship} inspect", 3)
            m = re.search(r"warp ship#\d+: (\w+) since", text)
            if m and m.group(1) in ("COOLDOWN", "IDLE") and "journal: NONE" in text:
                settled = m.group(1)
                break
        check(f"[{stage}] the drive settled with its journal clear", settled is not None, settled or "")
        after = components(again, ship)
        check(f"[{stage}] every component is still there, once", before is not None and before == after,
              f"{before} -> {after}")
    finally:
        again.stop()


def main():
    for stage in STAGES:
        run(stage)
    print(f"{sum(results)}/{len(results)} checks passed")
    return 0 if results and all(results) else 1


if __name__ == "__main__":
    sys.exit(main())
