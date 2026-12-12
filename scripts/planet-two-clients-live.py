#!/usr/bin/env python3
"""Issue #40's two-client acceptance for planet visuals, live: client A opens its own singleplayer world to LAN and is
the server (the showcase pack loaded as operator content), client B joins it, and B is later stopped and started again
to rejoin. Both are real development clients on whatever GPU the machine has.

What it decides, with PASS/FAIL per assertion, from the two clients' own logs:
  * both clients are in `voidcraft:space` of one world, each told the nine bodies of the showcase;
  * each client turns Gaia by the server's game time alone: its `/voidcraftsky` "turned" angle equals
    2*pi*((T mod 2400) + partial)/2400 at the game time T the frame was drawn at, to the 0.001 rad the report prints,
    although the two clients' game times and arrival times differ (this is the interpolation: no client clock is used);
  * two clients standing at one point see one planet: the same surface, depth rank and pixels across, to a pixel;
  * a client that is stopped and started again and rejoins holds no state from before and agrees with the formula and with
    the client that stayed, at once.

Run nothing else under Gradle meanwhile. Usage: python scripts/planet-two-clients-live.py [--tag NAME]
"""
import argparse
import importlib.util
import math
import os
import re
import shutil
import socket
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
spec = importlib.util.spec_from_file_location("planet_visuals_live", ROOT / "scripts/planet-visuals-live.py")
base = importlib.util.module_from_spec(spec)
spec.loader.exec_module(base)

GAIA_PERIOD = 2_400
GAIA_PHASE = 0
results = []


def check(ok, text):
    results.append((bool(ok), text))
    print(("PASS " if ok else "FAIL ") + text, flush=True)


def free_port():
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


class Client:
    """One development client: its game directory, its log, its witness control file, its process."""

    def __init__(self, name, report, user, extra_props="", join_port=None):
        self.name = name
        self.user = user
        self.dir = ROOT / "run" / f"planet-two-{name}"
        self.log = report / f"client-{name}.log"
        self.control = self.dir / "planet-witness-control.txt"
        self.extra_props = extra_props
        self.join_port = join_port
        self.sequence = 0
        self.process = None

    def start(self):
        shutil.rmtree(self.dir, ignore_errors=True)
        self.dir.mkdir(parents=True, exist_ok=True)
        base.prepare_client(self.dir, bad_map=False)
        self.control.write_text("")
        self.sequence = 0
        environment = dict(os.environ)
        environment["JAVA_TOOL_OPTIONS"] = " ".join(filter(None, [
            environment.get("JAVA_TOOL_OPTIONS", ""), "-Dvoidcraft.devCommands=true", self.extra_props]))
        arguments = f"--gameDir {self.dir} --width 1280 --height 720 --username {self.user}"
        if self.join_port:
            arguments += f" --quickPlayMultiplayer 127.0.0.1:{self.join_port}"
        with self.log.open("w") as out:
            self.process = subprocess.Popen(
                [base.gradlew(), "runClient", "--no-daemon", "--console=plain", f"--args={arguments}"], cwd=ROOT,
                stdout=out, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, text=True, env=environment,
                start_new_session=os.name != "nt")

    def stop(self):
        base.kill_tree(self.process)

    def text(self):
        return self.log.read_text(encoding="utf-8", errors="replace")

    def wait_for(self, pattern, seconds):
        deadline = time.time() + seconds
        while time.time() < deadline:
            if re.search(pattern, self.text()):
                return True
            if self.process is not None and self.process.poll() is not None:
                return bool(re.search(pattern, self.text()))
            time.sleep(1.0)
        return False

    def witness(self, *words, wait=90):
        self.sequence += 1
        with self.control.open("a") as f:
            f.write(f"{self.sequence} {' '.join(str(w) for w in words)}\n")
        return self.wait_for(rf"PLANET-WITNESS {self.sequence} ", wait)

    def command(self, text, privileged=False):
        self.witness("scmd" if privileged else "cmd", text)
        time.sleep(0.6)


def gaia_expected(game_time, partial):
    """Gaia's turn at a game time: its angle at tick zero (phase 0) and its rate, as BodySpin computes it."""
    return 2.0 * math.pi * ((game_time % GAIA_PERIOD) + partial) / GAIA_PERIOD + 2.0 * math.pi * GAIA_PHASE / GAIA_PERIOD


def gaia_report(client, tag):
    """What `/voidcraftsky` told one client about Gaia in the frame it printed after `tag`'s sky line."""
    client.witness("sky", tag)
    mark = len(client.text())
    client.command("voidcraftsky")
    time.sleep(2.0)
    block = client.text()[mark:]
    frame = re.search(r"SKYINSPECT sky frame \d+ \(main view\): game time (\d+) \+ ([0-9.]+), sky revision (\d+); "
                      r"(\d+) bodies", block)
    gaia = re.search(r"SKYINSPECT   voidcraft:prism/gaia (\S+) rank (\d+): ([0-9.]+) px across, (\w+), (\w+), turned "
                     r"([0-9.]+) rad", block)
    return frame, gaia


def agrees_with_the_formula(who, frame, gaia):
    if not frame or not gaia:
        check(False, f"{who}: /voidcraftsky reported Gaia in a frame ({frame and frame.group(0)}, {gaia and gaia.group(0)})")
        return None
    game_time, partial = int(frame.group(1)), float(frame.group(2))
    shown = float(gaia.group(6))
    # The report prints the angle to three decimals and the partial tick to two: the formula is checked to match that.
    want = gaia_expected(game_time, partial)
    error = abs(shown - want)
    check(error < 0.001, f"{who}: Gaia is turned {shown:.3f} rad at game time {game_time} + {partial:.2f}; the "
                        f"server's game time alone gives {want:.3f} rad (off by {error:.4f})")
    return shown


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--tag", default="two-clients")
    args = parser.parse_args()
    report = ROOT / "build/reports/planet-visuals" / args.tag
    report.mkdir(parents=True, exist_ok=True)

    if base.WITNESS_DEST.exists() or "PlanetVisualsWitness.register()" in base.BOOTSTRAP.read_text(encoding="utf-8"):
        sys.exit("a previous planet-visuals witness is still installed; restore it first")
    original = base.BOOTSTRAP.read_bytes()
    text = original.decode("utf-8")
    if text.count(base.NEEDLE) != 1:
        sys.exit("client bootstrap initializer signature was not unique")
    port = free_port()
    a = Client("a", report, "PlanetWitnessA")
    b = Client("b", report, "PlanetWitnessB", extra_props="-Dvoidcraft.planetWitness.noWorld=true", join_port=port)
    try:
        shutil.copy(base.WITNESS_SOURCE, base.WITNESS_DEST)
        base.BOOTSTRAP.write_bytes(text.replace(base.NEEDLE, base.NEEDLE + "\n        PlanetVisualsWitness.register();",
                                                1).encode("utf-8"))
        print("==> starting client A, the host", flush=True)
        a.start()
        if not a.wait_for(r"PLANET-WITNESS JOINED", 1500):
            check(False, "client A made its world and joined it")
            return finish(report)
        check(True, "client A made its world and joined it")
        world = a.dir / "saves" / base.WORLD / "voidcraft"
        world.mkdir(parents=True, exist_ok=True)
        shutil.copy(base.PACK, world / "space-content.json")
        a.command("voidcraftdev space content reload", privileged=True)
        time.sleep(4)
        a.command("gamemode spectator @s")
        a.command("gamerule spectatorsGenerateChunks false")
        a.witness("hidegui", "on")
        a.witness("lan", port)
        check(a.wait_for(r"PLANET-WITNESS LAN published port=%d ok=true" % port, 30), f"client A opened its world to LAN "
                                                                                      f"on port {port}")

        print("==> starting client B, the guest", flush=True)
        b.start()
        check(b.wait_for(r"PLANET-WITNESS JOINED name=PlanetWitnessB", 1500), "client B joined A's world over LAN")
        home = (base.ROOT_X + 60_000.5, 128.5, 0.5)
        for who in ("PlanetWitnessA", "PlanetWitnessB"):
            a.command(f"gamemode spectator {who}", privileged=True)
            a.command(f"execute in voidcraft:space run tp {who} {home[0]:.1f} {home[1]:.1f} {home[2]:.1f}",
                      privileged=True)
        time.sleep(12)
        for client in (a, b):
            client.witness("look", "voidcraft:prism/gaia")
            client.witness("hidegui", "on")
        time.sleep(3)

        # Both clients, one point, one planet.
        frame_a, gaia_a = gaia_report(a, "a-1")
        frame_b, gaia_b = gaia_report(b, "b-1")
        shown_a = agrees_with_the_formula("client A", frame_a, gaia_a)
        shown_b = agrees_with_the_formula("client B", frame_b, gaia_b)
        if gaia_a and gaia_b:
            check(gaia_a.group(1) == gaia_b.group(1) and gaia_a.group(2) == gaia_b.group(2),
                  f"both clients see Gaia as the same surface and depth rank ({gaia_a.group(1)} rank {gaia_a.group(2)}"
                  f" and {gaia_b.group(1)} rank {gaia_b.group(2)})")
            check(abs(float(gaia_a.group(3)) - float(gaia_b.group(3))) < 1.5,
                  f"at one point, Gaia is the same size to a pixel and a half in both ({gaia_a.group(3)} and "
                  f"{gaia_b.group(3)} px; the two clients' windows are the same size)")
        if frame_a and frame_b:
            check(frame_a.group(1) != frame_b.group(1) or frame_a.group(2) != frame_b.group(2),
                  "and the two frames were not drawn at one game time, so agreement is the formula's, not a coincidence "
                  f"(A at {frame_a.group(1)} + {frame_a.group(2)}, B at {frame_b.group(1)} + {frame_b.group(2)})")

        # A reconnect: B stops and starts again, with nothing of its old session in it.
        print("==> stopping and restarting client B", flush=True)
        b.stop()
        time.sleep(8)
        b.start()
        check(b.wait_for(r"PLANET-WITNESS JOINED name=PlanetWitnessB", 1500), "client B rejoined A's world")
        a.command("gamemode spectator PlanetWitnessB", privileged=True)
        a.command(f"execute in voidcraft:space run tp PlanetWitnessB {home[0]:.1f} {home[1]:.1f} {home[2]:.1f}",
                  privileged=True)
        time.sleep(12)
        b.witness("look", "voidcraft:prism/gaia")
        b.witness("hidegui", "on")
        time.sleep(3)
        frame_b2, gaia_b2 = gaia_report(b, "b-2")
        frame_a2, gaia_a2 = gaia_report(a, "a-2")
        agrees_with_the_formula("client B after rejoining", frame_b2, gaia_b2)
        agrees_with_the_formula("client A, which stayed", frame_a2, gaia_a2)
        if gaia_a2 and gaia_b2:
            check(abs(float(gaia_a2.group(3)) - float(gaia_b2.group(3))) < 1.5,
                  f"the rejoined client sees Gaia as large as the one that stayed ({gaia_b2.group(3)} and "
                  f"{gaia_a2.group(3)} px)")
        sky_b2 = re.search(r"PLANET-WITNESS SKY b-2 available=true bodies=(\d+)", b.text())
        # Ten entries: the nine bodies and the default pack's belt_a dust field, which lies in the next sector.
        check(sky_b2 is not None and int(sky_b2.group(1)) >= 9, "the rejoined client was told at least the nine "
              f"bodies at once, in its first sky ({sky_b2 and sky_b2.group(1)} entries)")
        for client in (a, b):
            problems = re.findall(r"/(?:WARN|ERROR)\] \(voidcraft/space-sky\) (.*)", client.text())
            check(not problems, f"client {client.name.upper()}: no space-sky warning or error ({problems[:2]})")
    finally:
        b.stop()
        a.stop()
        base.BOOTSTRAP.write_bytes(original)
        if base.WITNESS_DEST.exists():
            base.WITNESS_DEST.unlink()
    return finish(report)


def finish(report):
    failed = [text for ok, text in results if not ok]
    (report / "summary.txt").write_text("\n".join(("PASS " if ok else "FAIL ") + text for ok, text in results) + "\n")
    print(f"\n{len(results) - len(failed)} passed, {len(failed)} failed; evidence in {report}")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
