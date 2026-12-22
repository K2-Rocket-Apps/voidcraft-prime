#!/usr/bin/env python3
"""Issue #870 / ADR-0170 A7 live: a pilot picks Luna or Mars on the star map, warps, and lands on its NASA terrain.

    python verification/issue-870-luna-mars/live.py --terrain <dir with luna/ and mars/> --body luna [--cancel]

Runs on whatever display the machine has, Windows or Linux. The harness is copied into the source tree for the run and
removed on exit, so run nothing else under Gradle meanwhile. The world is the development client's own
(run/saves/planet-landing), made afresh. Output: build/reports/issue-870/<body>[-cancel]/.
"""
import argparse
import os
import shutil
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CLIENT = ROOT / "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
HARNESS = CLIENT / "bridge/PlanetLandingTour.java"
BOOTSTRAP = CLIENT / "VoidcraftClientBootstrap.java"
ANCHOR = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
CALL = "        dev.voidcraft.adapter.fabric.client.bridge.PlanetLandingTour.register();\n"
KEEP = ("LANDTOUR", "PLANET", "WARP-", "terrain", "autobind", "RESEATED")
OPTIONS = ("onboardAccessibility:false\npauseOnLostFocus:false\nguiScale:2\nrenderDistance:10\nnarrator:0\n"
           "tutorialStep:none\nsoundCategory_master:0.0\n")


def stop(process):
    """Stops the Gradle launcher this script started, with the client under it."""
    if process.poll() is not None:
        return
    if os.name == "nt":
        subprocess.run(["taskkill", "/PID", str(process.pid), "/T", "/F"], capture_output=True, check=False)
    else:
        os.killpg(process.pid, 15)
    process.wait(60)


def copy_set(source, target):
    """Copies a terrain set, waiting for a client that is still closing: Windows refuses to replace a mapped file."""
    deadline = time.monotonic() + 60
    while True:
        try:
            shutil.copytree(source, target, dirs_exist_ok=True)
            return
        except shutil.Error:
            if time.monotonic() > deadline:
                raise
            time.sleep(2)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--terrain", required=True, type=Path)
    parser.add_argument("--body", required=True, choices=("luna", "mars"))
    parser.add_argument("--cancel", action="store_true", help="cancel the entry, then use the map's ENTER ORBIT")
    parser.add_argument("--timeout", type=int, default=2400)
    args = parser.parse_args()
    if HARNESS.exists():
        raise SystemExit(f"{HARNESS} already exists; a previous run was not cleaned up")
    out = ROOT / "build/reports/issue-870" / (args.body + ("-cancel" if args.cancel else ""))
    shutil.rmtree(out, ignore_errors=True)
    out.mkdir(parents=True)
    run = ROOT / "run"
    shutil.rmtree(run / "saves/planet-landing", ignore_errors=True)
    shutil.rmtree(run / "screenshots", ignore_errors=True)
    sets = run / "config/voidcraft/terrain"
    for body in ("luna", "mars"):
        copy_set(args.terrain / body, sets / body)
    (run / "options.txt").write_text(OPTIONS, encoding="utf-8")
    original = BOOTSTRAP.read_bytes()
    text = original.decode("utf-8")
    if text.count(ANCHOR) != 1:
        raise SystemExit("the client bootstrap's tick registration moved; update live.py")
    env = dict(os.environ, LANDING_BODY=args.body, LANDING_CANCEL="1" if args.cancel else "0")
    gradle = str(ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew"))
    log = out / "client.log"
    verdict = "FAILED no verdict"
    process = None
    try:
        shutil.copyfile(Path(__file__).with_name("PlanetLandingTour.java.txt"), HARNESS)
        BOOTSTRAP.write_bytes(text.replace(ANCHOR, CALL + ANCHOR).encode("utf-8"))
        with open(log, "wb") as sink:
            process = subprocess.Popen([gradle, "runClient", "--no-daemon", "--console=plain",
                                        "-Dvoidcraft.devCommands=true"], cwd=ROOT, env=env, stdout=sink,
                                       stderr=subprocess.STDOUT, start_new_session=os.name != "nt")
            deadline = time.monotonic() + args.timeout
            while time.monotonic() < deadline:
                seen = log.read_text(encoding="utf-8", errors="replace")
                lines = [line for line in seen.splitlines() if "LANDTOUR DONE" in line or "LANDTOUR FAILED" in line]
                if lines:
                    verdict = lines[0].split("LANDTOUR ", 1)[1]
                    time.sleep(3)
                    break
                if process.poll() is not None:
                    verdict = f"FAILED the client exited with {process.returncode}"
                    break
                time.sleep(3)
    finally:
        if process is not None:
            stop(process)
        HARNESS.unlink(missing_ok=True)
        BOOTSTRAP.write_bytes(original)
    kept = [line for line in log.read_text(encoding="utf-8", errors="replace").splitlines()
            if any(word in line for word in KEEP)]
    (out / "tour.txt").write_text("\n".join(kept) + "\n", encoding="utf-8")
    for shot in sorted((run / "screenshots").glob("*.png")):
        shutil.copy2(shot, out)
    print(f"{args.body}: {verdict}\n{out}")
    return 0 if verdict.startswith("DONE landed=true") else 1


if __name__ == "__main__":
    sys.exit(main())
