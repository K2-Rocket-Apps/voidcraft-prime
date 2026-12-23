#!/usr/bin/env python3
"""ADR-0171 Amendment 9, live: a warp seen from outside, photographed from a real client.

One dedicated server and one real development client under Xvfb. Real ships go to warp and come out of it on the
server's own orders; WarpWatcher floats beside them, off their decks, and WarpOutsideWitness keeps the client's own
frames from the cameras in a shot list: "live" ones as the picture runs, "held" ones at an exact time after the shot
with the outside view's clock (nothing else) stopped for them. The renderer here is Mesa's software one, so nothing in
this is a frame time, and whether the pictures are any good is judged by looking at them.

A ship is built on a pad that stays behind when she goes, so the first warp of each is let go by and she is photographed
from her second on, in open space.

Steps (--steps, a comma list; the default is all of them, and one that fails does not stop the others):
  dead       WarpWatcher dies on an Endeavour's deck as she spins up: on the death screen there is no picture of her
             from outside until she has gone from under it. The ship is not used again, but by the step eyes
  eyes       a departure and an arrival by the player's own eyes, 112 m off: the shot turns the view, and with reduced
             shake or reduced motion it does not
  endeavour  five warps between Sol and Alpha Centauri: emergency departure, departure, arrival held, arrival live
  bastion    departure and arrival of a 190 m hull; a Halcyon parked beside her is photographed as she goes
  halcyon    the same for a 23 m hull; she has no coils of her own, so two are set under her with /setblock
  pair       two ships of the steps before it go within a second of each other
  planet     the first ship there is leaves from beside a planet
  rejoin     the client is closed and started again beside a ship that is ready to go
  cloak      a Strake cloaks with her field full: whoever watched is told it is over, and nobody of her shot
  fabulous   a few pictures with Fabulous graphics of the first ship going and coming; the Endeavour when there is none
  sodium     the same with the jars of --mods, which should be Sodium and Iris
  pack       the same with them, under the shader pack whose zip lies beside the jars, or else under one of one pass
             that changes nothing

Usage: python3 verification/warp-visuals/outside.py <name> [--steps ...] [--display :84]
                                                    [--mods <directory of jars>] [--as-played]

Evidence is written to build/reports/warp-outside/<name>/. The witness is copied into the client's sources for the
compile and removed before anything is launched; run nothing else under Gradle in this checkout until "Launching" is
printed.
"""
import argparse
from contextlib import ExitStack
import json
import math
import os
from pathlib import Path
import re
import shutil
import signal
import socket
import subprocess
import sys
import time

from PIL import Image

here = Path(__file__).resolve().parent
root = here.parents[1]
STEPS = ("dead", "eyes", "endeavour", "bastion", "halcyon", "pair", "planet", "rejoin", "cloak", "fabulous", "sodium",
         "pack")
parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
parser.add_argument("name", help="new directory name under build/reports/warp-outside")
parser.add_argument("--steps", default=",".join(STEPS))
parser.add_argument("--display", default=":84")
parser.add_argument("--size", default="1280x720")
parser.add_argument("--mods", type=Path, help="jars for the client's mods folder in the steps sodium and pack")
parser.add_argument("--as-played", action="store_true",
                    help="no diagnostics on the client: its log may not say where any of it is then")
options = parser.parse_args()
if Path(options.name).name != options.name or options.name in ("", ".", ".."):
    parser.error("name must be a directory name")
steps = options.steps.split(",")
if set(steps) - set(STEPS):
    parser.error("steps are " + ", ".join(STEPS))
report = root / "build/reports/warp-outside" / options.name
report.mkdir(parents=True)
server_log, client_log = report / "server.log", report / "client.log"
game = report / "client"
WATCHER = "WarpWatcher"
SOL, CENTAURI = "voidcraft:sol", "voidcraft:centauri"
started, notes, ships = [], [], {}
empty = []  # pictures the warp drew nothing in
server = client = client_launch = port = None
# "timeout" and "kill" end it the way a failure does: the server, the client and the screen are stopped below.
signal.signal(signal.SIGTERM, lambda *_: sys.exit("stopped by a signal"))

# The prototype's photographers (src/main.js), whose frame is left-handed: x is turned round for the game's. In units
# of the ship's frame: half her beam is 43, and +z is her bow.
CAMERAS = """
camera depart 205,-40,-262 -42,16,120 54
camera arrive -182,-40,268 32,10,-30 54
camera front -190,-44,400 10,10,20 52
camera near 105,34,-150 0,0,60 70
camera cage 60,22,-70 10,8,140 70
camera side 700,60,200 0,0,200 70
camera far 3000,900,-2500 0,0,300 40
camera eyes player - 70
"""


def held(camera, times, variant="plain"):
    return "".join(f"held {t} {camera} {variant}\n" for t in times)


DEPARTURE = ("live depart plain\nlive depart plain\nlive near plain\nlive cage plain\n"
             + held("depart", (.03, .10, .22, .40, .80, 1.7, 3.1)) + held("near", (.10, .8)) + held("cage", (.06, .5))
             + held("side", (.10,)) + held("far", (.12,)) + held("depart", (.5,), "motion")
             + held("depart", (.35,), "flash") + held("depart", (.10,), "safe") + held("depart", (.10, .8), "fast")
             + held("depart", (.10, .8), "faces"))
ARRIVAL = ("live arrive plain\n"
           + held("arrive", (.04, .12, .25, .45, .80, 1.6, 3.2)) + held("front", (.12, .8)) + held("side", (.12,))
           + held("far", (.12,)) + held("arrive", (.5,), "motion") + held("arrive", (.35,), "flash")
           + held("arrive", (.12,), "safe") + held("arrive", (.12, .8), "fast") + held("arrive", (.12, .8), "faces"))


def prepare():
    """Compiles with the witness in and records Loom's launches (issue-791-warp-hull/launch.init.gradle)."""
    ui = root / "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
    with ExitStack() as restore:
        witness = ui / "WarpOutsideWitness.java"
        with witness.open("x", encoding="utf-8") as source:
            restore.callback(witness.unlink)
            source.write((here / "WarpOutsideWitness.java.txt").read_text("utf-8"))
        for path, needle, put in (
                (ui / "VoidcraftClientBootstrap.java", b"public void onInitializeClient() {",
                 b"public void onInitializeClient() {\n        WarpOutsideWitness.register();"),
                (ui / "warp/WarpClient.java",
                 b"return CLOCK.read(System.nanoTime(), Minecraft.getInstance().isPaused());",
                 b"return dev.voidcraft.adapter.fabric.client.WarpOutsideWitness.clock(CLOCK.read(System.nanoTime(),"
                 b"\n                Minecraft.getInstance().isPaused()));")):
            data = path.read_bytes()
            if data.count(needle) != 1:
                raise RuntimeError(f"{path.name} no longer has one {needle.decode()}")
            restore.callback(path.write_bytes, data)
            path.write_bytes(data.replace(needle, put, 1))
        command = ["./gradlew", "runServer", "runClient", "--no-daemon", "--console=plain", "-I",
                   str(root / "verification/issue-791-warp-hull/launch.init.gradle"),
                   f"-Dvoidcraft.warpHullReport={report}", "-Dvoidcraft.devCommands=true",
                   "-Dvoidcraft.environment=off",  # Sol is 40 km off and burns hull and crew (ADR-0180)
                   "-Dvoidcraft.bridgeDiagnostics=true"]
        with (report / "prepare.log").open("w", encoding="utf-8") as log:
            subprocess.run(command, cwd=root, check=True, stdout=log, stderr=subprocess.STDOUT)
    return [json.loads((report / (task + ".json")).read_text()) for task in ("runServer", "runClient")]


def size(path):
    return path.stat().st_size if path.exists() else 0


def wait(path, pattern, timeout=45, since=0):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        if path.exists():
            with path.open("rb") as stream:
                stream.seek(since)
                found = re.search(pattern, stream.read().decode("utf-8", errors="replace"))
            if found:
                return found
        for name, process in (("server", server), ("client", client)):
            if process is not None and process.poll() is not None:
                raise RuntimeError(f"the {name} exited with {process.returncode}; expected {pattern}")
        time.sleep(0.1)
    raise RuntimeError(f"{path.name} never showed {pattern}")


def launch(data, arguments, cwd, log, heap, **popen):
    command = [a for a in data["args"] if not a.startswith("-Xmx")]
    command[1:1] = [f"-Xmx{heap}", "-XX:ActiveProcessorCount=2"]
    with log.open("a") as stream:
        process = subprocess.Popen(command + arguments, cwd=cwd, stdout=stream, stderr=subprocess.STDOUT, text=True,
                                   **popen)
    started.append(process)
    return process


def start_server(data):
    global server, port
    world = report / "server"
    (world / "config").mkdir(parents=True)
    # She stops where she comes out, so that nothing has to be flown to be photographed.
    (world / "config/voidcraft-warp.properties").write_text(
        "enabled=true\nseconds_per_light_year=1\narrival_standoff_metres=120000\narrival_speed=0\n")
    (world / "eula.txt").write_text("eula=true\n")
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        port = probe.getsockname()[1]
    (world / "server.properties").write_text(
        f"server-ip=127.0.0.1\nserver-port={port}\nlevel-type=minecraft\\:flat\ngenerate-structures=false\n"
        "spawn-npcs=false\nspawn-animals=false\nspawn-monsters=false\nview-distance=8\nsimulation-distance=4\n"
        "online-mode=false\nsync-chunk-writes=false\nenable-status=false\nallow-flight=true\nmax-tick-time=-1\n")
    server = launch(data, [], world, server_log, "2500m", stdin=subprocess.PIPE)
    wait(server_log, "For help, type", 600)


def start_client():
    global client
    if not game.exists():
        game.mkdir()
        (game / "options.txt").write_text("renderDistance:8\nsimulationDistance:4\nmaxFps:60\ngamma:0.5\n"
                                          "graphicsMode:1\ntutorialStep:none\nfovEffectScale:0.0\nbobView:false\n"
                                          "soundCategory_master:0.0\n")
        screen = subprocess.Popen(["Xvfb", options.display, "-screen", "0", options.size + "x24", "-nolisten", "tcp"],
                                  stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        started.append(screen)
        time.sleep(2)
    since = size(server_log)
    width, height = options.size.split("x")
    client = launch(client_launch, ["--gameDir", str(game), "--width", width, "--height", height, "--username", WATCHER,
                                    "--quickPlayMultiplayer", f"127.0.0.1:{port}"], client_launch["cwd"], client_log,
                    "2200m", env=dict(os.environ, DISPLAY=options.display, LIBGL_ALWAYS_SOFTWARE="1",
                                      LP_NUM_THREADS="3"))
    wait(server_log, WATCHER + " joined the game", 600, since)
    send(f"gamemode creative {WATCHER}")


def stop_client():
    global client
    leaving, client = client, None
    since = size(server_log)
    leaving.terminate()
    wait(server_log, WATCHER + " left the game", 60, since)
    leaving.wait(timeout=60)


def with_client(graphics=1, mods=False, pack=False):
    """Closes the client and starts it again: Fancy (1) or Fabulous (2), with --mods or without, with a pack."""
    stop_client()
    settings = game / "options.txt"
    text = re.sub(r"(?m)^graphicsMode:.*$", f"graphicsMode:{graphics}", settings.read_text("utf-8"))
    settings.write_text(text, "utf-8")
    shutil.rmtree(game / "mods", ignore_errors=True)
    (game / "mods").mkdir()
    if mods:
        for jar in options.mods.glob("*.jar"):
            shutil.copy(jar, game / "mods")
    zipped = next(iter(sorted(options.mods.glob("*.zip"))), None) if pack else None
    if zipped:
        (game / "shaderpacks").mkdir(exist_ok=True)
        shutil.copy(zipped, game / "shaderpacks")
    elif pack:
        shaders = game / "shaderpacks/nothing/shaders"
        shaders.mkdir(parents=True, exist_ok=True)
        head = "#version 120\nvarying vec2 at;\n"
        (shaders / "final.vsh").write_text(
            head + "void main() {\n    gl_Position = ftransform();\n    at = gl_MultiTexCoord0.xy;\n}\n")
        (shaders / "final.fsh").write_text(
            head + "uniform sampler2D colortex0;\nvoid main() {\n    gl_FragColor = texture2D(colortex0, at);\n}\n")
    (game / "config").mkdir(exist_ok=True)
    (game / "config/iris.properties").write_text(
        f"enableShaders={'true' if pack else 'false'}\n"
        f"shaderPack={zipped.name if zipped else 'nothing' if pack else ''}\n")
    start_client()
    time.sleep(10)


def send(command):
    server.stdin.write(command + "\n")
    server.stdin.flush()


def spawn(kind, x, y, z, name=None):
    since = size(server_log)
    send(f"execute in voidcraft:space run voidcraftdev ship spawn {kind} {x} {y} {z}")
    found = wait(server_log, r"spawned as ship#(\d+) at cell\((-?\d+), (-?\d+), (-?\d+)\)", 1200, since)
    ship, *cell = map(int, found.groups())
    ships[name or kind] = {"id": ship, "at": tuple(cell)}
    note(f"{name or kind} is ship#{ship} at {cell}")


def note(text):
    notes.append(text)
    print(time.strftime("%H:%M:%S"), text, flush=True)


def watch(at):
    """WarpWatcher, sixty metres over her: near enough to be sent her hull, and off her decks."""
    send(f"execute in voidcraft:space run tp {WATCHER} {at[0]:.1f} {at[1] + 60:.1f} {at[2]:.1f} 0 80")
    time.sleep(8)


def beside(at):
    """WarpWatcher in open space 112 m off her middle, with her in view."""
    x, y, z = at
    send(f"execute in voidcraft:space run tp {WATCHER} {x + 80:.1f} {y + 25:.1f} {z - 75:.1f} "
         f"facing {x:.1f} {y:.1f} {z:.1f}")
    time.sleep(8)


def shots(name, text):
    (game / "outside-shots.txt").write_text(name + "\n" + CAMERAS + text)
    wait(client_log, f"OUTSIDE-WITNESS LIST {name} ", 60)


def order(ship, intent):
    since = size(server_log)
    send(f"voidcraftdev warp {ship} {intent}")
    answer = wait(server_log, rf"intent={intent.upper()} .*answer=(\S+)", 30, since).group(1)
    if answer != "NONE":
        raise RuntimeError(f"{intent} of ship#{ship} was answered {answer}")


def until(ship, state, timeout=240):
    """Waits for a state of her drive, and answers it. A charge that was dropped is answered as IDLE at once."""
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        since = size(server_log)
        send(f"voidcraftdev warp {ship} inspect")
        now, refusal = wait(server_log, rf"warp ship#{ship}: (\w+) .*refusal (\w+)", 30, since).groups()
        if now == state:
            return now
        if now == "IDLE" and refusal != "NONE":
            note(f"ship#{ship} dropped her charge: {refusal}")
            return now
        time.sleep(1)
    raise RuntimeError(f"ship#{ship} was never {state}")


def charge(kind, destination, emergency=False):
    ship = ships[kind]["id"]
    until(ship, "IDLE")
    since = size(server_log)
    send(f"voidcraftdev nav plan {ship} confirm {destination} fastest")
    wait(server_log, "confirmed .*warp=REQUIRED", 45, since)
    # Her core may still be hot, or not yet running after her build: a crew would press the key again, and so does this.
    for _ in range(4):
        order(ship, "emergency" if emergency else "arm")
        if until(ship, "READY") == "READY":
            break
        time.sleep(15)
    else:
        raise RuntimeError(f"ship#{ship} was refused every time")
    if not emergency:
        order(ship, "confirm")


def came(hull, destination, since):
    """Waits for her to come out, keeps where, and answers how many players were told."""
    at = wait(server_log, rf"WARP-EVENT ship=ship#{hull['id']} kind=ARRIVE at=WorldPoint\[x=(\S+), y=(\S+), z=(\S+)\]"
              r" radius=\S+ told=(\d+)", 240, since).groups()
    hull["at"] = hull[destination] = tuple(map(float, at[:3]))
    return at[3]


def go(kind, destination, name=None, text="", at="departure", emergency=False, stand=watch):
    """One warp: charges her, sends her, and photographs where she leaves or where she comes out."""
    hull = ships[kind]
    if name:
        stand(hull["at"] if at == "departure" else hull[destination])
        shots(name, text)
    charge(kind, destination, emergency)
    since, seen = size(server_log), size(client_log)
    order(hull["id"], "engage")
    told = came(hull, destination, since)
    if name:
        wait(client_log, f"OUTSIDE-WITNESS DONE list={name}", 400, seen)
        text = client_log.read_bytes()[seen:].decode("utf-8", "replace")
        empty.extend(f"{name}/{picture}" for picture in re.findall(r"OUTSIDE-WITNESS EMPTY (\S+)", text))
    note(f"{kind} came out at {hull['at']}, told {told}" + (f": {name}" if name else ""))


def other(kind):
    """The far one of the two stars she goes between."""
    return SOL if ships[kind]["at"] == ships[kind].get(CENTAURI) else CENTAURI


def gold(name, picture):
    """How much of a picture glows gold, in thousandths."""
    with Image.open(game / "outside" / name / picture) as whole:
        pixels = whole.convert("RGB").resize((480, 270)).tobytes()
    return sum(r > 190 and .4 * r < g < .85 * r and b < .6 * r
               for r, g, b in zip(pixels[::3], pixels[1::3], pixels[2::3])) / 129.6


def same_glow(name, moment):
    """The shader-pack version glows as the other does; when it is shaded once more by the sun it is brown."""
    camera = moment.split("+")[0]
    fast, faces = (gold(name, f"held-{camera}-{kind}-{moment}.png") for kind in ("fast", "faces"))
    note(f"{name} {moment}: gold in the plain faces {faces:.0f}, in the shader's {fast:.0f} thousandths")
    if faces < .6 * fast:
        raise RuntimeError("the plain faces are too dark")


def tour(kind):
    go(kind, CENTAURI)
    go(kind, SOL, f"{kind}-emergency-departure",
       "live depart plain\n" + held("depart", (.10, .4, .8)) + held("depart", (.10,), "safe"), emergency=True)
    go(kind, CENTAURI, f"{kind}-departure", DEPARTURE)
    go(kind, SOL, f"{kind}-arrival", ARRIVAL, at="arrival")
    go(kind, CENTAURI, f"{kind}-arrival-live", "live arrive plain\n", at="arrival")
    same_glow(f"{kind}-departure", "depart+00.10")
    same_glow(f"{kind}-arrival", "arrive+00.12")


def since_then(seen):
    """What the client has logged since."""
    return client_log.read_bytes()[seen:].decode("utf-8", "replace")


def dead():
    spawn("endeavour", 600, 64, 40000, "doomed")
    ship = ships["doomed"]
    x, y, z = ship["at"]
    send(f"execute in voidcraft:space run tp {WATCHER} {x}.5 {y + 2} {z + 10}.5 0 0")
    time.sleep(8)
    shots("dead", "")
    seen = size(client_log)
    charge("doomed", CENTAURI)
    wait(client_log, "WARP-CLIENT state=READY", 30, seen)
    seen, since = size(client_log), size(server_log)
    order(ship["id"], "engage")
    wait(client_log, "WARP-CLIENT state=ENGAGING", 15, seen)
    send(f"kill {WATCHER}")
    wait(client_log, "OUTSIDE-WITNESS DEAD", 15, seen)
    came(ship, CENTAURI, since)
    time.sleep(8)
    text = since_then(seen)
    text = text[text.index("OUTSIDE-WITNESS DEAD"):]
    said = re.findall(r"WARP-CLIENT (left|event=\w+)|OUTSIDE-WITNESS SEES dead\+(\S+) pictures=(\d+)", text)
    told = [line for line, *_ in said if line]
    if "event=DEPART" not in told:
        raise RuntimeError(f"she was never seen to go: {told}")
    before = [when for line, when, _ in said[:[line for line, *_ in said].index("event=DEPART")] if when]
    note(f"dead on her deck: told {told}; {len(before)} pictures from {before[0]} to {before[-1]} s before she went")
    if told[-1:] != ["event=DEPART"] or set(told[:-1]) - {"left"} or any(int(n) for _, when, n in said
                                                                         if when in before):
        raise RuntimeError("whoever died aboard was shown her spin-up from outside")


def eyes():
    if "doomed" not in ships:
        spawn("endeavour", 600, 64, 40000, "doomed")
        go("doomed", CENTAURI)
    # The death screen's button; harmless to the living.
    shots("respawn", "respawn\n")
    time.sleep(15)
    times = (.01, .03, .05, .08, .12, .2, .35, .6, 1.2)
    pictures = "live eyes plain\n" + "".join(held("eyes", times, variant) for variant in ("plain", "shake", "motion"))
    seen = size(client_log)
    for at in ("departure", "arrival"):
        go("doomed", other("doomed"), f"eyes-{at}", pictures, at=at, stand=beside)
    turned, hurt = {}, 0
    for list_, kind, variant, when, angle, wound in re.findall(
            r"OUTSIDE-WITNESS VIEW list=eyes-(\w+) (\w+) variant=(\w+) seconds=(\S+) turned=(\S+) hurt=(\d+)",
            since_then(seen)):
        part = variant if float(when) >= 0 else "before the shot"
        turned.setdefault((list_, part), []).append(float(angle))
        hurt += int(wound)
    for (list_, part), angles in turned.items():
        note(f"{list_}, {part}: the view is turned by up to {max(angles):.3f} degrees in {len(angles)} frames")
    for at in ("departure", "arrival"):
        if max(turned[at, "plain"]) < .1:
            raise RuntimeError("the shot does not shake the view")
        if max(turned[at, "shake"] + turned[at, "motion"] + turned.get((at, "before the shot"), [])) > .001:
            raise RuntimeError("the view shakes for who asked for less of it, or before the shot")
    if hurt:
        raise RuntimeError("the player was hurt, and then the game shakes the view itself")


def endeavour():
    spawn("endeavour", 600, 64, 40000)
    tour("endeavour")


def bastion():
    spawn("bastion", 6000, 64, 40000)
    x, y, z = ships["bastion"]["at"]
    # Within the 128 m of the watcher over the Bastion at which the engine sends a hull; she is laid 40 m on along z.
    # She has no coils and goes nowhere, so the Halcyon of the other steps keeps her own name.
    spawn("halcyon", x + 95, y, z - 80, "bystander")
    hx, hy, hz = ships["bystander"]["at"]
    watch(ships["bastion"]["at"])
    lit = f"camera other world:{hx + 26},{hy + 14},{hz - 24} 0,0,40 70\n"
    global CAMERAS
    kept, CAMERAS = CAMERAS, CAMERAS + lit
    go("bastion", CENTAURI, "bastion-lights-halcyon", "live other plain\n" + held("other", (.04, .10, .3, .8)))
    CAMERAS = kept
    go("bastion", SOL, "bastion-departure", DEPARTURE)
    go("bastion", CENTAURI, "bastion-arrival", ARRIVAL, at="arrival")


def halcyon():
    if "halcyon" not in ships:
        spawn("halcyon", 6150, 64, 40000)
    watch(ships["halcyon"]["at"])
    since = size(server_log)
    send(f"voidcraftdev inspect component {ships['halcyon']['id']} voidcraft:power/generator")
    time.sleep(3)
    text = server_log.read_bytes()[since:].decode("utf-8", "replace")
    cells = [tuple(map(int, c)) for c in re.findall(r"power/generator .*?at=\((-?\d+),(-?\d+),(-?\d+)\)", text)]
    if not cells:
        raise RuntimeError("no reactor was listed for the Halcyon")
    # Her aftmost reactor is over plain belly plate (HalcyonHull.REACTORS): conduit under it, and a coil either side.
    x, y, z = min(cells, key=lambda c: c[2])
    for dx, block in ((0, "power_conduit"), (-1, "warp_coil_light"), (1, "warp_coil_light")):
        send(f"execute in voidcraft:space run setblock {x + dx} {y - 1} {z} voidcraft:{block}")
    time.sleep(5)
    tour("halcyon")


def pair():
    """Two ships that lie side by side at one star, fired within a second of each other."""
    one, two = [kind for kind in ("halcyon", "bastion", "endeavour") if kind in ships][:2]
    a, b = ships[one], ships[two]
    ax, ay, az = a["at"]
    bx, by, bz = b["at"]
    dx, dz = bx - ax, bz - az
    apart = (dx ** 2 + dz ** 2) ** .5
    note(f"the {one} and the {two} are {apart:.0f} m apart")
    x, y, z = (ax + bx) / 2, (ay + by) / 2, (az + bz) / 2
    # The engine sends a hull within 128 m, so only the larger one's is seen before the shot.
    watch(b["at"])
    # Square to the line between them and behind them: both point along +z.
    behind = -.7 if dx > 0 else .7
    shots("pair-departure", f"camera both world:{x - behind * dz},{y + .25 * apart},{z + behind * dx} "
          f"world:{x},{y},{z} 80\nlive both plain\n" + held("both", (.04, .1, .3, .8)))
    star = other(one)
    charge(two, star)
    charge(one, star)
    since, seen = size(server_log), size(client_log)
    for hull in (a, b):
        # One after the other's answer: the developer's seat is one, and a second order takes it from the first.
        order(hull["id"], "engage")
    wait(client_log, "OUTSIDE-WITNESS DONE list=pair-departure", 300, seen)
    for hull in (a, b):
        came(hull, star, since)


def planet():
    send("voidcraftdev planet bind-earth")
    time.sleep(8)
    kind = next(iter(ships))
    if ships[kind]["at"] == ships[kind].get(CENTAURI):
        go(kind, SOL)
    go(kind, "voidcraft:sol/earth/site/home")
    # A jump within a system ends inside the planet's well, where no charge is taken: she is put just outside it.
    since = size(server_log)
    send("voidcraftdev space bodies")
    x, z = map(float, wait(server_log, r"voidcraft:sol/earth \S+ .*?frame centre \((-?\d+), -?\d+, (-?\d+)\)",
                           30, since).groups())
    here = ships[kind]["at"]
    out = 205_000 / math.hypot(here[0] - x, here[2] - z)
    ships[kind]["at"] = (x + (here[0] - x) * out, here[1], z + (here[2] - z) * out)
    send("voidcraftdev ship jump {} {:.1f} {:.1f} {:.1f}".format(ships[kind]["id"], *ships[kind]["at"]))
    time.sleep(15)
    go(kind, CENTAURI, "planet-departure", "camera orbit from:voidcraft:sol/earth:330 0,0,40 60\n"
       "live orbit plain\n" + held("orbit", (.03, .1, .4, .8, 1.7)))


def rejoin():
    kind = next(iter(ships))
    ship = ships[kind]
    watch(ship["at"])
    charge(kind, other(kind))
    stop_client()
    (game / "outside-shots.txt").write_text("rejoin\n" + CAMERAS + "live depart plain\nlive near plain\n"
                                            + held("depart", (.1, .8)))
    seen = size(client_log)
    start_client()
    wait(client_log, r"OUTSIDE-WITNESS POSE list=rejoin seen=1", 300, seen)
    note("the client that joined halfway was told of her")
    time.sleep(10)
    since = size(server_log)
    order(ship["id"], "engage")
    came(ship, other(kind), since)
    wait(client_log, "OUTSIDE-WITNESS DONE list=rejoin", 300, seen)


def cloak():
    """She cloaks with her field full: her watcher is told it is over, and hears no more of a ship that cannot warp."""
    spawn("strake", 12000, 64, 40000)
    ship = ships["strake"]["id"]
    watch(ships["strake"]["at"])
    seen = size(client_log)
    charge("strake", CENTAURI)
    wait(client_log, "WARP-CLIENT event=FORMING", 10, seen)
    seen = size(client_log)
    send(f"voidcraftdev defense {ship} stealth cloak")
    wait(client_log, "WARP-CLIENT event=OVER", 60, seen)
    seen, since = size(client_log), size(server_log)
    send(f"voidcraftdev warp {ship} engage")
    answer = wait(server_log, r"intent=ENGAGE .*answer=(\S+)", 30, since).group(1)
    time.sleep(20)
    heard = re.findall(r"WARP-CLIENT event=\w+", client_log.read_bytes()[seen:].decode("utf-8", "replace"))
    note(f"cloaked: the watcher was told OVER, ENGAGE was answered {answer}, and the watcher then heard {heard}")
    if answer == "NONE" or heard:
        raise RuntimeError("a cloaked ship went to warp, or somebody was told of her")


def short(name):
    """With the first ship there is, and with the Endeavour when there is none."""
    if not ships:
        spawn("endeavour", 600, 64, 40000)
        go("endeavour", CENTAURI)
        go("endeavour", SOL)
    kind = next(iter(ships))
    go(kind, other(kind), f"{name}-departure",
       "live depart plain\nlive near plain\n" + held("depart", (.10, .4)) + held("near", (.10,)))
    go(kind, other(kind), f"{name}-arrival",
       "live arrive plain\n" + held("arrive", (.12, .45, 1.6)), at="arrival")


def fabulous():
    with_client(graphics=2)
    short("fabulous")


def sodium():
    with_client(mods=True)
    short("sodium")


def pack():
    with_client(mods=True, pack=True)
    short("pack")


def run():
    global client_launch
    server_launch, client_launch = prepare()
    if options.as_played:
        client_launch["args"] = [a for a in client_launch["args"] if "bridgeDiagnostics" not in a]
    print("Launching", report, flush=True)
    start_server(server_launch)
    start_client()
    send(f"execute in voidcraft:space run tp {WATCHER} 600 130 40000 0 80")
    time.sleep(20)
    for step in steps:
        if step in ("sodium", "pack") and not options.mods:
            note(f"SKIP {step}: no --mods")
            continue
        note("STEP " + step)
        try:
            empty.clear()
            globals()[step]()
            if empty:
                raise RuntimeError("no warp was drawn in " + ", ".join(empty))
            lines = re.findall(r"WARP-CLIENT event=.*", client_log.read_text("utf-8", "replace"))
            if options.as_played and any(" at=" in line for line in lines):
                raise RuntimeError("the client's log says where a ship is")
            note("PASS " + step)
        except (RuntimeError, OSError, KeyError, IndexError) as failure:
            note(f"FAIL {step}: {type(failure).__name__} {failure}")
            if server.poll() is not None or client is None or client.poll() is not None:
                return


try:
    run()
finally:
    if server is not None and server.poll() is None:
        send("stop")
        try:
            server.wait(timeout=90)
        except subprocess.TimeoutExpired:
            pass
    for process in reversed(started):
        if process.poll() is None:
            process.terminate()
            try:
                process.wait(timeout=20)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()
    text = client_log.read_text("utf-8", "replace") if client_log.exists() else ""
    for line in re.findall(r".*(?:ERROR|WARN).*(?:warp|Warp|OUTSIDE).*", text):
        notes.append("client: " + line)
    notes.append(f"pictures kept: {len(re.findall('OUTSIDE-WITNESS KEPT ', text))}")
    (report / "summary.txt").write_text("\n".join(notes) + "\n")
    print("\n".join(notes[-12:]), flush=True)
raise SystemExit(any(line.startswith("FAIL") for line in notes))
