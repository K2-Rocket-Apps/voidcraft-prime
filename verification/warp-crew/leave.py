#!/usr/bin/env python3
"""ADR-0171 Amendment 7, live: a warp's inside effects end for whoever leaves the ship, and only for them.

A dedicated server and two real development clients under Xvfb. WarpStay never leaves the Endeavour's bridge. WarpLeave
is put 60 m off her beam and back aboard while the field charges, put off again in the 3 s spin-up (the owner's report:
"I get off before it gets to warp, I still see the animation"), and, on a second warp, which it enters sitting in a boat
on her deck, put off in transit. In a third warp's transit the ship is deleted with both of them aboard. Both clients
log every record they are sent and, when asked, what WarpVisuals is drawing; the server logs who it told they had left.
leave_judge.py decides PASS or FAIL per assertion.

Usage: python3 verification/warp-crew/leave.py <name> [--displays :87 :88] [--skip-assets]

The witness is copied into the client's sources for the compile and removed before anything is launched. Run nothing
else under Gradle until "Launching" is printed; the three JVMs then run without Gradle, from the classes it built.
"""
import argparse
from contextlib import ExitStack
import json
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess
import time

from leave_judge import judge

here = Path(__file__).resolve().parent
root = here.parents[1]
parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
parser.add_argument("name", help="new directory name under build/reports/warp-leave")
parser.add_argument("--displays", nargs=2, default=(":87", ":88"), metavar=("STAY", "LEAVE"))
parser.add_argument("--skip-assets", action="store_true", help="reuse the Loom asset index and any existing assets")
options = parser.parse_args()
if Path(options.name).name != options.name or options.name in ("", ".", ".."):
    parser.error("name must be a directory name")
report = root / "build/reports/warp-leave" / options.name
report.mkdir(parents=True)
server_log = report / "server.log"
STAY, LEAVE = "WarpStay", "WarpLeave"
started = []
clients = {}
sequence = 0
server = None


def prepare():
    """Compiles with the witness in and records Loom's launches (issue-791-warp-hull/launch.init.gradle)."""
    ui = root / "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
    with ExitStack() as restore:
        witness = ui / "SpaceVisualsWitness.java"
        with witness.open("x", encoding="utf-8") as source:
            restore.callback(witness.unlink)
            source.write((root / "verification/space-visuals/SpaceVisualsWitness.java.txt").read_text("utf-8"))
        bootstrap = ui / "VoidcraftClientBootstrap.java"
        data = bootstrap.read_bytes()
        needle = b"public void onInitializeClient() {"
        if data.count(needle) != 1:
            raise RuntimeError("client bootstrap initializer was not unique")
        restore.callback(bootstrap.write_bytes, data)
        bootstrap.write_bytes(data.replace(needle, needle + b"\n        SpaceVisualsWitness.register();", 1))
        command = ["./gradlew", "runServer", "runClient", "--no-daemon", "--console=plain", "-I",
                   str(root / "verification/issue-791-warp-hull/launch.init.gradle"),
                   f"-Dvoidcraft.warpHullReport={report}", "-Dvoidcraft.devCommands=true",
                   "-Dvoidcraft.environment=off"]  # Sol is 40 km off and burns hull and crew (ADR-0180)
        if options.skip_assets:
            command += ["-x", "downloadAssets"]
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
        if server is not None and server.poll() is not None:
            raise RuntimeError(f"the server exited with {server.returncode}; expected {pattern}")
        time.sleep(0.05)
    raise RuntimeError(f"{path.name} never showed {pattern}")


def launch(data, arguments, cwd, log, heap, **popen):
    command = [a for a in data["args"] if not a.startswith("-Xmx")]
    command[1:1] = [f"-Xmx{heap}", "-XX:ActiveProcessorCount=2"]
    with log.open("w") as stream:
        process = subprocess.Popen(command + arguments, cwd=cwd, stdout=stream, stderr=subprocess.STDOUT, text=True,
                                   **popen)
    started.append(process)
    return process


def start_server(data):
    game = report / "server"
    (game / "config").mkdir(parents=True)
    (game / "config/voidcraft-warp.properties").write_text(
        "enabled=true\nseconds_per_light_year=8\narrival_standoff_metres=120000\narrival_speed=30\n")
    (game / "eula.txt").write_text("eula=true\n")
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        port = probe.getsockname()[1]
    (game / "server.properties").write_text(
        f"server-ip=127.0.0.1\nserver-port={port}\nlevel-type=minecraft\\:flat\ngenerate-structures=false\n"
        "spawn-npcs=false\nspawn-animals=false\nspawn-monsters=false\nview-distance=4\nsimulation-distance=4\n"
        "online-mode=false\nsync-chunk-writes=false\nenable-status=false\nallow-flight=true\n")
    return launch(data, [], game, server_log, "1250m", stdin=subprocess.PIPE), port


def start_client(data, name, display, port):
    game = report / name
    game.mkdir()
    (game / "options.txt").write_text(
        "renderDistance:4\nsimulationDistance:4\nmaxFps:25\ngamma:1.0\ntutorialStep:none\n")
    clients[name] = game, report / (name + ".log")
    screen = subprocess.Popen(["Xvfb", display, "-screen", "0", "960x540x24", "-nolisten", "tcp"],
                              stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    started.append(screen)
    time.sleep(2)
    launch(data, ["--gameDir", str(game), "--width", "960", "--height", "540", "--username", name,
                  "--quickPlayMultiplayer", f"127.0.0.1:{port}"], data["cwd"], clients[name][1], "1000m",
           env=dict(os.environ, DISPLAY=display, LIBGL_ALWAYS_SOFTWARE="1", LP_NUM_THREADS="2"))


def send(command):
    server.stdin.write(command + "\n")
    server.stdin.flush()


def look(tag, *names):
    """Asks each client what it is drawing of the warp, and for a picture of it."""
    global sequence
    # A picture is the last frame drawn, which at this renderer's rate can be from before the record just waited for.
    time.sleep(0.7)
    asked = {}
    for name in names or (STAY, LEAVE):
        with (clients[name][0] / "visuals-witness-control.txt").open("a") as control:
            for verb in ("warp", "shot"):
                sequence += 1
                control.write(f"{sequence} {verb} {tag}\n")
        asked[name] = sequence
    for name, last in asked.items():
        wait(clients[name][1], rf"VISUALS-WITNESS {last} ", 60)


def loaded():
    """Waits until neither client is behind a loading screen: one that still is can have a teleport undone."""
    global sequence
    for name, (game, log) in clients.items():
        end = time.monotonic() + 300
        while True:
            sequence += 1
            with (game / "visuals-witness-control.txt").open("a") as control:
                control.write(f"{sequence} screen loaded-{sequence}\n")
            if wait(log, rf"VISUALS-WITNESS SCREEN loaded-{sequence} (\S+)", 60).group(1) == "none":
                break
            if time.monotonic() > end:
                raise RuntimeError(f"{name} never got past its loading screen")
            time.sleep(1)


def step_off(tag):
    """WarpLeave, 60 m off her port beam and facing her: outside any bubble, and near enough to watch her go."""
    send(f"say LEAVE {tag}")
    since = size(server_log)
    send(f"execute as {LEAVE} at @s run tp @s ~60 ~4 ~ 90 0")
    return float(wait(server_log, rf"Teleported {LEAVE} to (-?[\d.]+), ", 10, since).group(1))


def still_off(x):
    """The run means nothing if the server has the player anywhere but where the teleport put them."""
    since = size(server_log)
    send(f"data get entity {LEAVE} Pos")
    now = float(wait(server_log, rf"{LEAVE} has the following entity data: \[(-?[\d.]+)d", 10, since).group(1))
    if abs(now - x) > 8:
        raise RuntimeError(f"the teleport off her was undone: {LEAVE} was put at x={x} and the server has x={now}")


def step_aboard(tag):
    send(f"say BOARD {tag}")
    send(f"tp {LEAVE} {STAY}")


def order(ship, intent):
    since = size(server_log)
    send(f"voidcraftdev warp {ship} {intent}")
    wait(server_log, rf"intent={intent.upper()} .*answer=NONE", 30, since)


def until_state(name, state, since, timeout=120):
    wait(clients[name][1], rf"WARP-CLIENT state={state} ", timeout, since)


def charge(ship, destination):
    since = size(server_log)
    send(f"voidcraftdev nav plan {ship} confirm {destination} fastest")
    wait(server_log, "confirmed .*warp=REQUIRED", 45, since)
    order(ship, "arm")


def run():
    global server
    server_launch, client_launch = prepare()
    print("Launching", report, flush=True)
    server, port = start_server(server_launch)
    wait(server_log, "For help, type", 300)
    send("execute in voidcraft:space run voidcraftdev ship spawn endeavour 600 64 40000")
    ship, x, y, z = map(int, wait(server_log, r"spawned as ship#(\d+) at cell\((-?\d+), (-?\d+), (-?\d+)\)",
                                  600).groups())
    for name, display in zip((STAY, LEAVE), options.displays):
        start_client(client_launch, name, display, port)
        wait(clients[name][1], "VISUALS-WITNESS JOINED", 400)
        send(f"gamemode creative {name}")
        send(f"execute in voidcraft:space run tp {name} {x}.5 {y + 2} {z + 10}.5 0 0")
    loaded()
    time.sleep(10)

    print("Warp 1: off and on again while she charges, then off in the spin-up", flush=True)
    stay, leave = size(clients[STAY][1]), size(clients[LEAVE][1])
    charge(ship, "voidcraft:centauri")
    until_state(LEAVE, "CHARGING", leave)
    look("aboard-charging")
    x = step_off("charging")
    wait(clients[LEAVE][1], "WARP-CLIENT left ", 10, leave)
    look("off-charging")
    still_off(x)
    leave = size(clients[LEAVE][1])
    step_aboard("charging")
    until_state(LEAVE, "(CHARGING|READY)", leave, 10)
    look("back-aboard")
    until_state(STAY, "READY", stay, 240)
    order(ship, "confirm")
    leave, engaged = size(clients[LEAVE][1]), size(server_log)
    order(ship, "engage")
    until_state(LEAVE, "ENGAGING", leave, 10)
    x = step_off("spinup")
    wait(clients[LEAVE][1], "WARP-CLIENT left ", 5, leave)
    look("off-spinup", LEAVE)
    still_off(x)
    until_state(STAY, "TRANSIT", stay, 60)
    time.sleep(3)
    look("transit-1")
    wait(clients[LEAVE][1], "WARP-CLIENT event=DEPART", 10, leave)
    wait(server_log, rf"WARP-ARRIVE ship=ship#{ship}\b", 180, engaged)
    until_state(STAY, "COOLDOWN", stay, 60)
    # Cool coils end the cooldown within the second, so the drive at rest is looked for from the arrival on.
    wait(clients[STAY][1], r"(?s)WARP-CLIENT state=COOLDOWN .*?WARP-CLIENT state=IDLE ", 400, stay)
    look("after-1")

    print("Warp 2: off in transit", flush=True)
    step_aboard("arrival")
    time.sleep(5)
    stay, leave = size(clients[STAY][1]), size(clients[LEAVE][1])
    charge(ship, "voidcraft:sol")
    until_state(STAY, "READY", stay, 240)
    # A vehicle with a player in it is not an entity her bubble counts, and a rider cannot be placed while it rides.
    since = size(server_log)
    send(f"say BOAT {LEAVE} rides one on her deck")
    send(f"execute at {STAY} run summon minecraft:boat ~ ~ ~ {{Tags:[\"warpboat\"]}}")
    send(f"ride {LEAVE} mount @e[type=minecraft:boat,tag=warpboat,limit=1]")
    wait(server_log, rf"{LEAVE} started riding", 10, since)
    order(ship, "confirm")
    engaged = size(server_log)
    order(ship, "engage")
    until_state(LEAVE, "TRANSIT", leave, 60)
    # For 200 ticks after a move the server puts back anyone it finds off her hull (Amendment 3's placement watch).
    # It counts its own ticks, and on a loaded machine they take longer than 50 ms.
    wait(server_log, r"WARP-CHUNKS \+2[2-9]0t", 90, engaged)
    look("aboard-transit")
    step_off("transit")
    wait(clients[LEAVE][1], "WARP-CLIENT left ", 10, leave)
    look("transit-2")
    until_state(STAY, "COOLDOWN", stay, 180)
    look("after-2")
    wait(clients[STAY][1], r"(?s)WARP-CLIENT state=COOLDOWN .*?WARP-CLIENT state=IDLE ", 400, stay)

    print("Warp 3: deleted in transit with both aboard", flush=True)
    step_aboard("again")
    time.sleep(5)
    stay, leave = size(clients[STAY][1]), size(clients[LEAVE][1])
    charge(ship, "voidcraft:centauri")
    until_state(STAY, "READY", stay, 240)
    order(ship, "confirm")
    order(ship, "engage")
    until_state(STAY, "TRANSIT", stay, 60)
    until_state(LEAVE, "TRANSIT", leave, 60)
    time.sleep(3)
    look("aboard-doomed")
    engine_ship = re.search(r"WARP-CREW-LEFT engine_ship=(\d+) ", server_log.read_text("utf-8", "replace")).group(1)
    since = size(server_log)
    send("say DELETE her in transit")
    send(f"vs delete @v[id={engine_ship}]")
    wait(server_log, "WARP-LOST ", 20, since)
    for name in (STAY, LEAVE):
        wait(clients[name][1], "WARP-CLIENT left ", 10, stay if name == STAY else leave)
    look("deleted")
    time.sleep(5)


try:
    run()
except (RuntimeError, OSError) as failure:
    (report / "failure.txt").write_text(str(failure) + "\n")
    print("FAIL the run stopped:", failure, flush=True)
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
    for client, (game, _) in clients.items():
        for picture in sorted((game / "screenshots").glob("*.png")):
            shutil.copy(picture, report / f"{picture.stem}-{client}.png")

raise SystemExit(not judge(report))
