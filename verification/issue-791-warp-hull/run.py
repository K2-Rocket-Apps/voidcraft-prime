#!/usr/bin/env python3
"""Run the two-observer warp hull regression on an isolated dedicated server."""

import argparse
from contextlib import ExitStack
from pathlib import Path
import json
import os
import re
import socket
import subprocess
import time

from judge import judge

fixtures = Path(__file__).resolve().parent
root = fixtures.parents[1]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("name", help="new directory name under build/reports/warp-hull")
parser.add_argument("--displays", nargs=2, default=(":91", ":90"), metavar=("A", "B"))
parser.add_argument("--skip-assets", action="store_true", help="reuse the Loom asset index and any existing assets")
options = parser.parse_args()
if Path(options.name).name != options.name or options.name in ("", ".", ".."):
    parser.error("name must be a directory name")
report = root / "build/reports/warp-hull" / options.name
report.mkdir(parents=True)
server_log = report / "server.log"
crew = ('WarpA', 'WarpB')
clients = {}
processes = []
port = 0

def prepare():
    modules = root / "modules"
    server = modules / "voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs"
    client = modules / "voidcraft-adapter-vs-client/src/main/java/dev/voidcraft/adapter/vs/client"
    bootstrap = modules / "voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java"
    ui = modules / "voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
    with ExitStack() as restore:
        for directory, name in ((server, "ShipColumnsCensus"), (server, "ShipColumnsServerWitness"),
                                (client, "ShipColumnsClientWitness")):
            path = directory / (name + ".java")
            with path.open("x", encoding="utf-8") as source:
                restore.callback(path.unlink)
                source.write((fixtures / (name + ".java.txt")).read_text(encoding="utf-8"))
        for path, marker, hook in (
            (bootstrap, "public void onInitialize() {", "dev.voidcraft.adapter.vs.ShipColumnsServerWitness.register();"),
            (ui / "VoidcraftClientBootstrap.java", "public void onInitializeClient() {",
             "dev.voidcraft.adapter.vs.client.ShipColumnsClientWitness.register();"),
            (ui / "transporter/TransporterEquipmentRenderer.java",
             "VertexConsumer glow = buffers.getBuffer(RenderType.lightning());",
             "dev.voidcraft.adapter.vs.client.ShipColumnsClientWitness.transporterPass();"),
        ):
            data = path.read_bytes()
            needle = marker.encode()
            if data.count(needle) != 1:
                raise RuntimeError(f"expected one witness hook in {path}")
            restore.callback(path.write_bytes, data)
            path.write_bytes(data.replace(needle, (marker + "\n        " + hook).encode(), 1))
        command = ["./gradlew", "runServer", "runClient", "--console=plain",
                   "-I", str(fixtures / "launch.init.gradle"), f"-Dvoidcraft.warpHullReport={report}",
                   "-Dvoidcraft.devCommands=true",
                   "-Dvoidcraft.environment=off"]  # Sol is 40 km off and burns hull and crew (ADR-0180)
        if options.skip_assets:
            command += ["-x", "downloadAssets"]
        with (report / "prepare.log").open("w", encoding="utf-8") as log:
            subprocess.run(command, cwd=root, check=True, stdout=log, stderr=subprocess.STDOUT)
    return [json.loads((report / (task + ".json")).read_text()) for task in ("runServer", "runClient")]


def note(*message):
    print(*message, flush=True)

def wait(path, pattern, timeout=45, mark=0, process=None):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        if path.exists():
            with path.open("rb") as stream:
                stream.seek(mark)
                found = re.search(pattern, stream.read().decode("utf-8", errors="replace"))
            if found:
                return found
        if process is not None and process.poll() is not None:
            raise RuntimeError(f'{path.name} process exited with {process.returncode}; expected {pattern}')
        time.sleep(0.20)
    raise RuntimeError(f'{path.name} never showed {pattern}')

def mark(path):
    return path.stat().st_size if path.exists() else 0

def start_jvm(data, args, cwd, log, *, heap, env=None, stdin=None):
    base = [a for a in data['args'] if not a.startswith('-Xmx')]
    base[1:1] = [f'-Xmx{heap}', '-XX:ActiveProcessorCount=2']
    with log.open('w') as stream:
        p = subprocess.Popen(base+args, cwd=cwd, env=env, stdout=stream,
                             stderr=subprocess.STDOUT, stdin=stdin, text=True)
    processes.append(p)
    return p

def server_start():
    global port
    game_dir = report/'server'
    (game_dir/'config').mkdir(parents=True)
    (game_dir/'config/voidcraft-warp.properties').write_text(
        'enabled=true\nseconds_per_light_year=2\narrival_standoff_metres=120000\narrival_speed=30\n')
    (game_dir/'eula.txt').write_text('eula=true\n')
    with socket.socket() as probe:
        probe.bind(('127.0.0.1', 0))
        port = probe.getsockname()[1]
    (game_dir/'server.properties').write_text(
        f'server-ip=127.0.0.1\nserver-port={port}\nlevel-type=minecraft\\:flat\n'
        'generate-structures=false\nspawn-npcs=false\nspawn-animals=false\nspawn-monsters=false\n'
        'view-distance=3\nsimulation-distance=3\nonline-mode=false\nsync-chunk-writes=false\nenable-status=false\n')
    process = start_jvm(start_server_data, [], game_dir, server_log, stdin=subprocess.PIPE, heap='1250m')
    wait(server_log, 'For help, type', 100, process=process)
    return process

def client_start(name, display):
    game_dir = report/name
    game_dir.mkdir()
    (game_dir/'options.txt').write_text('renderDistance:4\nsimulationDistance:4\nmaxFps:25\ngamma:1.0\ntutorialStep:none\n')
    log = report/(name+'.log')
    args = ['--gameDir', str(game_dir), '--width', '768', '--height', '540', '--username', name,
            '--quickPlayMultiplayer', f'127.0.0.1:{port}']
    clients[name] = game_dir, log
    return start_jvm(start_client_data, args, start_client_data['cwd'], log, heap='1000m',
                     env=dict(os.environ, DISPLAY=display, LIBGL_ALWAYS_SOFTWARE='1', LP_NUM_THREADS='2'))

def send(command):
    server.stdin.write(command+'\n')
    server.stdin.flush()

def shot(names, number, label, x, y, z):
    for name in names:
        with (clients[name][0]/'shipcols-shot.txt').open('a') as f:
            f.write(f'{number} {label} {x} {y} {z}\n')

def warp(ship, dest):
    before = mark(server_log)
    send(f'voidcraftdev nav plan {ship} confirm {dest} fastest')
    wait(server_log, 'confirmed .*warp=REQUIRED', mark=before)
    send(f'voidcraftdev warp {ship} arm')
    wait(server_log, 'intent=ARM .*answer=NONE', mark=before)
    deadline = time.monotonic()+100
    while True:
        checkpoint = mark(server_log)
        send(f'voidcraftdev warp {ship} inspect')
        inspected = wait(server_log, rf'warp ship#{ship}: (\w+) since', 20, checkpoint).group(1)
        if inspected == 'READY':
            break
        if time.monotonic() >= deadline:
            raise RuntimeError('warp field did not charge')
        time.sleep(0.8)
    send(f'voidcraftdev warp {ship} confirm')
    wait(server_log, 'intent=CONFIRM .*answer=NONE', mark=before)
    send(f'voidcraftdev warp {ship} engage')
    wait(server_log, 'intent=ENGAGE .*answer=NONE', mark=before)
    arrived = wait(server_log, rf'WARP-ARRIVE ship=ship#{ship}\b .* at=WorldPoint\[x=([-\d.E]+), '
                   r'y=([-\d.E]+), z=([-\d.E]+)\]', 120, before)
    return tuple(map(float, arrived.groups()))

def watch_from_origin(ship, origin):
    x, y, z = origin
    note('Holding both clients across unwatch and rewatch')
    for name in crew:
        (clients[name][0]/'hold-render-thread').touch()
    try:
        for name in crew:
            wait(clients[name][1], 'SHIPCOLS-HOLD enter', 10)
        previous = mark(server_log)
        for name in crew:
            send(f'execute in voidcraft:space run tp {name} {x+4096:.3f} {y:.3f} {z:.3f}')
        wait(server_log, r'SHIPCOLS-SERVER t=.* blocks=2436 .* observers=\{\}', 10, previous)
        previous = mark(server_log)
        for name, z_offset in zip(crew, (-15, 15)):
            send(f'execute in voidcraft:space run tp {name} {x+40:.3f} {y+12:.3f} {z+z_offset:.3f}')
        wait(server_log, r'SHIPCOLS-SERVER t=.* blocks=2436 .* observers=\{[^}]+=20, [^}]+=20\}', 10, previous)
        time.sleep(1.0)
    finally:
        for name in crew:
            (clients[name][0]/'hold-render-thread').unlink(missing_ok=True)
    send(f'say WARP-HULL-REWATCH ship=ship#{ship} at=WorldPoint[x={x}, y={y}, z={z}]')
    shot(crew, 4, 'rewatch', x, y, z)

note(f"Preparing instrumented launches. Logs in {report}")
start_server_data, start_client_data = prepare()
server = None
try:
    server = server_start()
    send('execute in voidcraft:space run voidcraftdev ship spawn endeavour 600 64 40000')
    spawned = wait(server_log, r'spawned as ship#(\d+) at cell\((-?\d+), (-?\d+), (-?\d+)\)', 150)
    ship, x, y, z = map(int, spawned.groups())
    note('Spawned', ship, x, y, z)
    for name, display in zip(crew, options.displays):
        client_process = client_start(name, display)
        wait(server_log, f'{name} joined the game', 100)
        send(f'gamemode creative {name}')
    for i, name in enumerate(crew):
        send(f'execute in voidcraft:space run tp {name} {x+i}.5 {y+2} {z+10}.5 0 0')
    for name in crew:
        wait(clients[name][1], r'SHIPCOLS-CLIENT t=.* blocks=2436 .* meshReady=[1-9]', 35)
    shot(crew, 1, 'initial', x, y+3, z+16)
    note('Two clients aboard')
    at = warp(ship, 'voidcraft:sol/mercury')
    note('Arrived', at)
    shot(crew, 2, 'arrival', *at)
    time.sleep(17)
    at = warp(ship, 'voidcraft:sol/earth')
    note('Repeated warp arrived', at)
    shot(crew, 3, 'repeat-arrival', *at)
    time.sleep(17)
    watch_from_origin(ship, at)
    time.sleep(17)
    client_process.terminate()
    client_process.wait(timeout=20)
    wait(server_log, r'WarpB left the game')
    late_join = 'WarpLate'
    client_start(late_join, options.displays[1])
    wait(server_log, f'{late_join} joined the game', 100)
    send(f'gamemode creative {late_join}')
    x, y, z = at
    send(f'execute in voidcraft:space run tp {late_join} {x+40:.3f} {y+12:.3f} {z+15:.3f}')
    send(f'say WARP-HULL-LATE-JOIN ship=ship#{ship} at=WorldPoint[x={x}, y={y}, z={z}]')
    shot(('WarpA', late_join), 5, 'late-join', *at)
    time.sleep(17)
finally:
    try:
        if server is not None and server.poll() is None:
            send('stop')
            server.wait(timeout=70)
    finally:
        for process in processes:
            if process.poll() is None:
                process.terminate()
        for process in processes:
            if process.poll() is None:
                try:
                    process.wait(timeout=20)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()

raise SystemExit(not judge(report))
