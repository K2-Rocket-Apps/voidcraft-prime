#!/usr/bin/env python3
"""ADR-0171 beside distant terrain, live: she leaves a planet's sky for a warp and comes back to it, and a passenger
steps off while she charges.

Distant terrain is drawn only in a player's own world and only over a planet's surface, and a ship can only go to warp
in space, so no frame ever holds both. What can go wrong is what one leaves behind for the other. One real client, in a
singleplayer world of hills with distant terrain on, does this:

  1. sees an Endeavour on her pad among the hills; she has no route there, and ARM is refused for that, by name
  2. rides her to space (/voidcraftdev ship space), where the distant terrain lets go of what it held
  3. steps off while she charges, and from then on may see and hear nothing of the warp but what is outside her
  4. watches her go, and is back over the hills while the shot is still being drawn in space
  5. sees the same hills, pixel for pixel or near it, before and during her warp home
  6. has her jump to a planet, with nobody aboard: the door those outside are shown three seconds before she comes is
     where she comes out of it, though the planet moves 40 m every tick (ADR-0181 D6)
  7. sees her again, back where she stood

WarpGroundWitness makes the world, types the commands and says what is drawn and heard; SpaceVisualsWitness takes the
pictures and says what WarpVisuals draws. PASS or FAIL per assertion. The renderer here is Mesa's software one, so
nothing in this is a frame time. The sound engine runs with no sound card behind it (ALSOFT_DRIVERS=null).

Usage: python3 verification/warp-visuals/ground.py <name> [--display :85] [--chunks 48]

Evidence is written to build/reports/warp-ground/<name>/. The witnesses are copied into the client's sources for the
compile and removed before the client is launched; run nothing else under Gradle in this checkout until "Launching".
"""
import argparse
from contextlib import ExitStack
import json
import math
import os
from pathlib import Path
import re
import signal
import subprocess
import sys
import time

from PIL import Image, ImageChops, ImageStat

here = Path(__file__).resolve().parent
root = here.parents[1]
parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
parser.add_argument("name", help="new directory name under build/reports/warp-ground")
parser.add_argument("--display", default=":85")
parser.add_argument("--chunks", type=int, default=48, help="how far the distant terrain is drawn")
options = parser.parse_args()
if Path(options.name).name != options.name or options.name in ("", ".", ".."):
    parser.error("name must be a directory name")
report = root / "build/reports/warp-ground" / options.name
report.mkdir(parents=True)
game, log = report / "client", report / "client.log"
SOL, CENTAURI, EARTH = "voidcraft:sol", "voidcraft:centauri", "voidcraft:sol/earth"
BESIDE = (0, 215, 0)  # "ship spawn" lays her pad on the ground near this, whatever the height
SEAT = "-75 150 -95 facing 0 205 0"  # where the ground is watched from until she stands: seat()
started, lines = [], []
sequence = 0
client = None
# "timeout" and "kill" end it the way a failure does: the client and the screen are stopped below.
signal.signal(signal.SIGTERM, lambda *_: sys.exit("stopped by a signal"))


def prepare():
    """Compiles with the witnesses in and records Loom's launch (issue-791-warp-hull/launch.init.gradle)."""
    ui = root / "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
    with ExitStack() as restore:
        for name, folder in (("WarpGroundWitness", "warp-visuals"), ("SpaceVisualsWitness", "space-visuals")):
            witness = ui / (name + ".java")
            with witness.open("x", encoding="utf-8") as source:
                restore.callback(witness.unlink)
                source.write((root / "verification" / folder / (name + ".java.txt")).read_text("utf-8"))
        bootstrap = ui / "VoidcraftClientBootstrap.java"
        data = bootstrap.read_bytes()
        needle = b"public void onInitializeClient() {"
        if data.count(needle) != 1:
            raise RuntimeError("client bootstrap initializer was not unique")
        restore.callback(bootstrap.write_bytes, data)
        bootstrap.write_bytes(data.replace(needle, needle + b"\n        SpaceVisualsWitness.register();"
                                                            b"\n        WarpGroundWitness.register();", 1))
        # Sol is 40 km from where she charges, and burns hull and crew (ADR-0180).
        command = ["./gradlew", "runClient", "--no-daemon", "--console=plain", "-I",
                   str(root / "verification/issue-791-warp-hull/launch.init.gradle"),
                   f"-Dvoidcraft.warpHullReport={report}", "-Dvoidcraft.devCommands=true",
                   "-Dvoidcraft.environment=off", "-Dvoidcraft.bridgeDiagnostics=true"]
        with (report / "prepare.log").open("w", encoding="utf-8") as out:
            subprocess.run(command, cwd=root, check=True, stdout=out, stderr=subprocess.STDOUT)
    return json.loads((report / "runClient.json").read_text())


def start(data):
    global client
    (game / "config").mkdir(parents=True)
    (game / "options.txt").write_text(
        "onboardAccessibility:false\npauseOnLostFocus:false\ntutorialStep:none\nrenderDistance:6\n"
        "simulationDistance:5\nmaxFps:60\ngamma:0.5\ngraphicsMode:1\nrenderClouds:\"false\"\nbobView:false\n"
        "fovEffectScale:0.0\n")
    (game / "config/voidcraft-warp.properties").write_text(
        "enabled=true\nseconds_per_light_year=4\narrival_standoff_metres=120000\narrival_speed=0\n")
    (game / "config/voidcraft-graphics.json").write_text(json.dumps({
        "schemaVersion": 1, "selected": "custom", "lastNamed": "medium",
        "profile": {"viewscreenWidth": 1280, "viewscreenHeight": 720, "motes": True, "sunlight": True,
                    "workSharePercent": 7},
        "terrainLod": {"chunks": options.chunks, "gpuMiB": 32, "uploadsPerFrame": 2, "pendingMeshes": 16,
                       "drawsPerFrame": 640}}))
    started.append(subprocess.Popen(["Xvfb", options.display, "-screen", "0", "1280x720x24", "-nolisten", "tcp"],
                                    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL))
    time.sleep(2)
    command = [a for a in data["args"] if not a.startswith("-Xmx")]
    command[1:1] = ["-Xmx3500m", "-XX:ActiveProcessorCount=3"]
    # The integrated server reads its settings from the folder it is started in.
    with log.open("w") as out:
        client = subprocess.Popen(command + ["--gameDir", str(game), "--width", "1280", "--height", "720",
                                             "--username", "WarpGround"], cwd=game, stdout=out,
                                  stderr=subprocess.STDOUT,
                                  env=dict(os.environ, DISPLAY=options.display, LIBGL_ALWAYS_SOFTWARE="1",
                                           LP_NUM_THREADS="3", ALSOFT_DRIVERS="null"))
    started.append(client)


def size():
    return log.stat().st_size if log.exists() else 0


def since_then(since):
    with log.open("rb") as stream:
        stream.seek(since)
        return stream.read().decode("utf-8", errors="replace")


def wait(pattern, timeout=45, since=0):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        found = re.search(pattern, since_then(since)) if log.exists() else None
        if found:
            return found
        if client is not None and client.poll() is not None:
            raise RuntimeError(f"the client exited with {client.returncode}; expected {pattern}")
        time.sleep(0.1)
    raise RuntimeError(f"the client never showed {pattern}")


def ask(file, tag, text):
    global sequence
    sequence += 1
    with (game / file).open("a") as control:
        control.write(f"{sequence} {text}\n")
    return wait(rf"{tag} {sequence} .*", 90).group(0)


def ground(text):
    return ask("ground-control.txt", "GROUND-WITNESS", text)


def visuals(text):
    return ask("visuals-witness-control.txt", "VISUALS-WITNESS", text)


def command(text):
    since = size()
    ground("command " + text)
    return since


def picture(name):
    time.sleep(0.7)  # the last frame drawn can be from before what was just waited for
    visuals("shot " + name)
    wait(rf"VISUALS-WITNESS SHOT {name}\.png", 30)


def note(text):
    lines.append(text)
    print(time.strftime("%H:%M:%S"), text, flush=True)


def check(name, ok, detail=""):
    note(f"{'PASS' if ok else 'FAIL'} {name}{': ' + str(detail) if detail != '' else ''}")


def drawn(tag):
    """What WarpVisuals draws of the inside of a warp now."""
    since = size()
    visuals("warp " + tag)
    return wait(rf"VISUALS-WITNESS WARP {tag} ship=\S+ aboard=(\w+) state=(\w+) stage=(\w+) alpha=([\d.]+)"
                r" room=([\d.]+) flash=([\d.]+) strip=(\w+)", 30, since).groups()


NOTHING = ("NONE", "0.000", "0.000", "0.000", "false")


def terrain(tag, reading, timeout=1):
    """What the distant terrain drew; waits until it reads and has all it asked for, or until it has let go."""
    end = time.monotonic() + timeout
    while True:
        found = re.search(r"reading=(\w+) tiles=(\d+) waiting=(\d+) far=(-?\w+) dimension=(\S+)",
                          ground("terrain " + tag)).groups()
        settled = found[0] == str(reading).lower() and (int(found[1]) > 0 and found[2] == "0" if reading else
                                                        found[1] == "0")
        if settled or time.monotonic() > end:
            return settled, dict(zip(("reading", "tiles", "waiting", "far", "dimension"), found))
        time.sleep(2)


def order(ship, intent):
    return wait(rf"WARP-COMMAND ship=\S+ intent={intent.upper()} .*answer=(\S+)", 30,
                command(f"voidcraftdev warp {ship} {intent}")).group(1)


def until(ship, state, timeout=240):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        now, refusal = wait(rf"warp ship#{ship}: (\w+) .*refusal (\w+)", 30,
                            command(f"voidcraftdev warp {ship} inspect")).groups()
        if now == state:
            return
        if now == "IDLE" and refusal != "NONE":
            raise RuntimeError(f"she dropped her charge: {refusal}")
        time.sleep(1)
    raise RuntimeError(f"she was never {state}")


def plan(ship, destination):
    wait("confirmed .*warp=REQUIRED", 45, command(f"voidcraftdev nav plan {ship} confirm {destination} fastest"))


def seat(x, y, z):
    """Where she and the hills behind her are both in view, with all of her within the 128 m a client is sent her."""
    return f"{x - 50} {y + 65} {z - 50} facing {x} {y + 30} {z}"


def apart(one, other):
    """How many of a thousand pixels differ between two pictures by more than 16 of 255 in some colour."""
    pair = [Image.open(game / "screenshots" / (name + ".png")).convert("RGB") for name in (one, other)]
    red, green, blue = ImageChops.difference(*pair).split()
    changed = ImageChops.lighter(ImageChops.lighter(red, green), blue).point(lambda value: 255 * (value > 16))
    return ImageStat.Stat(changed).mean[0] / 255 * 1000


def over_the_hills():
    command("gamemode spectator")
    command("execute in minecraft:overworld run tp @s " + SEAT)


def move(ship, where, timeout=60):
    """She and whoever stands on her are put in space or back over the hills."""
    command(f"voidcraftdev ship {where}")
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        time.sleep(2)
        since = command("voidcraftdev ship space status")
        time.sleep(1)
        told = "".join(re.findall(r"\[CHAT\].*", since_then(since)))
        if "arrived" in told:
            return
    raise RuntimeError(f"she never got there: ship {where}")


def run():
    global SEAT
    data = prepare()
    print("Launching", report, flush=True)
    start(data)
    wait("GROUND-WITNESS IN THE WORLD", 420)
    for line in ("gamerule doDaylightCycle false", "gamerule doWeatherCycle false", "gamerule doMobSpawning false",
                 "time set 3000", "weather clear"):
        command(line)
    visuals("hidegui on")
    over_the_hills()
    found = wait(r"spawned as ship#(\d+) at cell\((-?\d+), (-?\d+), (-?\d+)\)", 600,
                 command("voidcraftdev ship spawn endeavour %d %d %d" % BESIDE))
    ship, x, y, z = map(int, found.groups())
    SEAT = seat(x, y, z)
    over_the_hills()
    time.sleep(5)

    note("STEP over the hills")
    ok, seen = terrain("hills", True, 240)
    check("distant terrain is drawn round her", ok, seen)
    first = seen
    picture("over-the-hills")
    answer = order(ship, "arm")
    # The route is asked for before the place she is in is looked at (WarpMachine.arm).
    check("over a planet, with no route, ARM is refused by name", answer == "NO_ROUTE", answer)

    note("STEP aboard, to space")
    command("gamemode creative")
    command(f"execute in minecraft:overworld run tp @s {x}.5 {y + 2} {z + 10}.5 0 0")
    time.sleep(8)
    move(ship, "space here 600 120 40000")
    time.sleep(8)
    ok, seen = terrain("space", False, 20)
    check("in space the distant terrain lets go of all it held", ok and seen["dimension"] == "voidcraft:space", seen)

    note("STEP off while she charges")
    plan(ship, CENTAURI)
    armed = size()
    answer = order(ship, "arm")
    check("in space ARM is taken", answer == "NONE", answer)
    wait("WARP-CLIENT state=CHARGING ", 30)
    got = drawn("aboard")
    check("aboard, the charge is shown", got[:2] == ("true", "CHARGING") and got[6] == "true", got)
    check("aboard, the charge is heard", re.search(r"GROUND-WITNESS SOUND combat\.warp_arm inside", since_then(armed)),
          ground("sounds aboard").split("-> ")[1])
    picture("aboard-charging")
    since = command("tp @s ~80 ~20 ~-70 49 11")
    wait("WARP-CLIENT left ", 15, since)
    off = size()
    got = drawn("off")
    check("off her, nothing of the inside is drawn", got[0] == "false" and got[2:] == NOTHING, got)
    heard = ground("sounds off")
    check("off her, nothing of the inside still sounds", "=inside" not in heard, heard.split("-> ")[1])
    picture("off-charging")
    until(ship, "READY")
    order(ship, "confirm")
    order(ship, "engage")
    wait("WARP-DEPART ship=", 60, off)
    wait("WARP-CLIENT event=DEPART", 10, off)
    picture("off-departure")
    got = drawn("off-departure")
    check("she goes, and still nothing of the inside is drawn", got[0] == "false" and got[2:] == NOTHING, got)

    note("STEP back over the hills while the shot is drawn in space")
    over_the_hills()
    ok, seen = terrain("hills-again", True, 240)
    check("distant terrain is drawn again, to the same distance", ok and seen["far"] == first["far"], (first, seen))
    picture("hills-while-she-is-away")
    sounds = re.findall(r"GROUND-WITNESS SOUND (\S+) (\w+)", since_then(off))
    check("off her, the only sound of a warp was the shot itself, from outside",
          set(sounds) == {("combat.warp_jump", "outside")}, sounds)
    check("off her, the client was told nothing more from inside her", "WARP-CLIENT state=" not in since_then(off))
    until(ship, "IDLE", 300)

    note("STEP she warps home")
    since = size()
    plan(ship, SOL)
    order(ship, "arm")
    until(ship, "READY")
    order(ship, "confirm")
    order(ship, "engage")
    until(ship, "TRANSIT", 60)
    picture("hills-while-she-warps-home")
    got = drawn("hills")
    check("on the ground nothing of a warp in space is drawn", got[0] == "false" and got[2:] == NOTHING, got)
    check("nor told, nor heard", not re.search(r"WARP-CLIENT (?:event|state)=|GROUND-WITNESS SOUND ",
                                             since_then(since)))
    until(ship, "IDLE", 300)

    note("STEP she jumps to a planet")
    since = size()
    plan(ship, EARTH)
    order(ship, "arm")
    until(ship, "READY")
    order(ship, "confirm")
    order(ship, "engage")
    place = r"WorldPoint\[x=([-\d.E]+), y=([-\d.E]+), z=([-\d.E]+)\]"
    wait(r"WARP-ARRIVE ship=\S+ .*at=" + place, 180, since)
    text = since_then(since)
    # In the order of the log: the door as first shown, the door once her place is written down, and her.
    shown = re.findall(r"WARP-(OPENING|ARRIVE) ship=\S+ .*?at=" + place + r"(?: left=(\d+) placed=(\w+))?", text)
    points = [tuple(map(float, found[1:4])) for found in shown]
    check("her door is shown before her place is written down", shown[0][0] == "OPENING" and shown[-1][0] == "ARRIVE"
          and shown[0][5] == "false" and int(shown[0][4]) > 0, shown)
    off = math.dist(points[0], points[-1])
    check("she comes out of the door that was shown", off < 2, f"{off:.2f} m apart, {shown[0][4]} ticks before")
    until(ship, "IDLE", 300)
    # Nobody may be near when she comes back to the hills. Valkyrien Skies 2.4.11 stops the server when a ship changes
    # dimension and somebody there has a part of her within 128 m and a part beyond it ("Player not watching chunk that
    # we thought they were"): it did on 2026-12-26. So the player waits in space.
    command("voidcraftdev space go")
    time.sleep(8)
    move(ship, f"overworld {ship}")
    over_the_hills()
    time.sleep(10)
    ok, seen = terrain("home", True, 60)
    check("she is back, and distant terrain still drawn round her", ok, seen)
    picture("back-over-the-hills")

    away = "hills-while-she-is-away"
    same = apart(away, "hills-while-she-warps-home")
    check("the hills look the same while she warps in space", same < 1, f"{same:.2f} of 1000 pixels")
    for name in ("over-the-hills", "back-over-the-hills"):
        seen = apart(away, name)
        check(f"she is in the picture {name}", seen > 5,
              f"{seen:.2f} of 1000 pixels are not the hills without her")
    text = log.read_text("utf-8", "replace")
    errors = sorted(set(re.findall(r"GLERROR (.*)", text)))
    check("no OpenGL error", not errors, errors[:5] or "")
    faults = re.findall(r".*(?:Distant terrain is disabled|The warp's .*(?:did not load|failed)).*", text)
    check("neither the warp nor the distant terrain gave up", not faults, faults[:3] or "")


try:
    run()
    note("the run reached its end")
except (RuntimeError, OSError, subprocess.CalledProcessError) as failure:
    note(f"FAIL the run stopped: {failure}")
finally:
    for process in reversed(started):
        if process.poll() is None:
            process.terminate()
            try:
                process.wait(timeout=60)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()
    failed = sum(line.startswith("FAIL") for line in lines)
    note("ALL PASS" if lines[-1] == "the run reached its end" and not failed else f"{failed} FAILED")
    (report / "summary.txt").write_text("\n".join(lines) + "\n")
raise SystemExit(lines[-1] != "ALL PASS")
