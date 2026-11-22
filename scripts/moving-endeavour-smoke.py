"""Real-client crew baseline on Windows or Linux. Uses an isolated disposable run directory."""
import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import re
import socket
import subprocess
import sys
import threading
import time


parser = argparse.ArgumentParser()
parser.add_argument('--repo', type=Path, default=Path(__file__).resolve().parents[1])
parser.add_argument('--tag', default='candidate')
parser.add_argument('--actions', action='store_true', help='Also run aimed placement and console opening checks')
parser.add_argument('--placement-only', action='store_true', help='Run aimed placements without the console tour')
parser.add_argument('--integrated', action='store_true', help='Host the fixture inside the real client')
parser.add_argument('--route-only', action='store_true', help='Compare an identical measured walking loop at each speed')
parser.add_argument('--with-route', action='store_true', help='Also measure the walking loop before each placement phase')
parser.add_argument('--trace-use', action='store_true', help='Observe server packet gates and actual use results')
parser.add_argument('--speeds', default='35 50 100 0')
parser.add_argument('--ship', default='endeavour', choices=['endeavour', 'endeavour2', 'endeavour3'],
                    help='Which Endeavour to spawn; all three share the deck plan the drivers walk')
parser.add_argument('--vertical', action='store_true',
                    help='ADR-0064 Amendment 1: fly her in the overworld, climbing at full power first, then hold each'
                         ' speed vertically (throttle-set full-power hover), reversing up and down while the crew acts')
parser.add_argument('--reverse-every', type=float, default=30.0,
                    help='Seconds between Up/Down reversals in --vertical phases')
args = parser.parse_args()
args.actions = args.actions or args.placement_only or args.route_only
dimension = 'minecraft:overworld' if args.vertical else 'voidcraft:space'
root = args.repo.resolve()
report = root / 'build/reports/runtime/moving-endeavour' / args.tag
report.mkdir(parents=True, exist_ok=True)
run = root / 'run'
run.mkdir(exist_ok=True)
client_dir = run / 'moving-endeavour-client'
client_dir.mkdir(exist_ok=True)
with socket.socket() as probe:
    probe.bind(('127.0.0.1', 0))
    port = probe.getsockname()[1]
level = 'moving-endeavour-' + str(int(time.time()))
(run / 'eula.txt').write_text('eula=true\n')
(run / 'server.properties').write_text('\n'.join([
    'level-name=' + level, 'level-type=minecraft:flat', 'generate-structures=false',
    'online-mode=false', 'sync-chunk-writes=false', 'view-distance=6',
    'simulation-distance=4', 'server-ip=127.0.0.1', 'server-port=' + str(port),
    'max-tick-time=60000', 'spawn-monsters=false', 'enable-status=false',
]))
(client_dir / 'options.txt').write_text(
    'renderDistance:6\npauseOnLostFocus:false\ntutorialStep:none\nmaxFps:60\n')
bootstrap = root / 'modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java'
harness = bootstrap.parent / 'bridge/CrewSpeedWalker.java'
original = bootstrap.read_bytes()
source = root / 'verification/issue-513-crew-speed/CrewSpeedWalker.java.txt'
walker = source.read_text(encoding='utf-8').replace('"tp @s %.2f %.2f %.2f"',
    '"movingtest stage " + shipId + " %.2f %.2f %.2f"')
harness.write_text(walker, encoding='utf-8')
server_bootstrap = root / 'modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java'
server_original = server_bootstrap.read_bytes()
trace_config = root / 'modules/voidcraft-bootstrap/src/main/resources/voidcraft.gravity.mixins.json'
trace_original = trace_config.read_bytes()
trace_java = root / 'modules/voidcraft-adapter-fabric/src/main/java/dev/voidcraft/adapter/fabric/gravity/mixin/MovingUseTraceMixin.java'
if args.trace_use:
    trace_java.write_bytes((Path(__file__).resolve().parents[1]
        / 'verification/moving-endeavour/MovingUseTraceMixin.java.txt').read_bytes())
    config = json.loads(trace_original)
    config['mixins'].append('MovingUseTraceMixin')
    trace_config.write_text(json.dumps(config, indent=2) + '\n', encoding='utf-8')
stage_source = Path(__file__).resolve().parents[1] / 'verification/moving-endeavour/MovingShipStage.java.txt'
stage_harness = server_bootstrap.parent / 'gravity/MovingShipStage.java'
stage_harness.write_bytes(stage_source.read_bytes())
server_anchor = '    public void onInitialize() {'
assert server_anchor in server_original.decode('utf-8')
server_bootstrap.write_text(server_original.decode('utf-8').replace(server_anchor,
    server_anchor + '\n        dev.voidcraft.bootstrap.gravity.MovingShipStage.register();', 1), encoding='utf-8')
actions = bootstrap.parent / 'bridge/MovingShipActions.java'
integrated_host = bootstrap.parent / 'bridge/MovingIntegratedHost.java'
command_file = client_dir / 'moving-commands.txt'
if args.integrated:
    integrated_host.write_bytes((Path(__file__).resolve().parents[1]
        / 'verification/moving-endeavour/MovingIntegratedHost.java.txt').read_bytes())
    command_file.write_text('')
if args.actions:
    actions.write_bytes((Path(__file__).resolve().parents[1]
        / 'verification/moving-endeavour/MovingShipActions.java.txt').read_bytes())
anchor = '        ClientTickEvents.END_CLIENT_TICK.register(client -> {'
assert anchor in original.decode()
bootstrap.write_text(original.decode().replace(anchor,
    '        dev.voidcraft.adapter.fabric.client.bridge.CrewSpeedWalker.register();\n'
    + ('        dev.voidcraft.adapter.fabric.client.bridge.MovingShipActions.register();\n' if args.actions else '')
    + ('        dev.voidcraft.adapter.fabric.client.bridge.MovingIntegratedHost.register();\n' if args.integrated else '')
    + anchor, 1), encoding='utf-8')
wrapper = str(root / ('gradlew.bat' if os.name == 'nt' else 'gradlew'))
gradle_options = []
if os.name == 'nt':
    # The lock includes epoll on Linux. Keep that pinned, verified artifact in the
    # test classpath on Windows too, where Netty selects its Windows transport.
    init = report / 'windows-runtime.gradle'
    init.write_text("rootProject { afterEvaluate { "
        "['minecraftClientRuntimeLibraries', 'minecraftClientLibraries'].each { name -> "
        "dependencies.add(name, "
        "'io.netty:netty-transport-native-epoll:4.1.82.Final:linux-x86_64') } } }\n")
    gradle_options = ['--init-script', str(init)]
server_log = report / 'server.log'
client_log = report / 'client.log'
server = None
client = None


def wait_for(pattern, seconds=120, since=0):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        text = server_log.read_bytes()[since:].decode('utf-8', errors='replace') if server_log.exists() else ''
        matches = list(re.finditer(pattern, text))
        if matches:
            return matches[-1]
        if server.poll() is not None:
            raise RuntimeError('server exited, see ' + str(server_log))
        if client is not None and client.poll() is not None:
            raise RuntimeError('client exited, see ' + str(client_log))
        time.sleep(1)
    raise TimeoutError(pattern)


command_lock = threading.Lock()


def command(text):
    with command_lock:
        send_command(text)


def send_command(text):
    if args.integrated:
        with command_file.open('a') as stream:
            stream.write(text + '\n')
        return
    server.stdin.write(text + '\n')
    server.stdin.flush()


def speed(ship):
    before = server_log.stat().st_size
    command('voidcraftdev inspect flight ' + ship)
    end = time.monotonic() + 15
    while time.monotonic() < end:
        with server_log.open('rb') as stream:
            stream.seek(before)
            match = re.search(r'9 pose: .*?\| v \(([-+\d.eE]+), ([-+\d.eE]+), ([-+\d.eE]+)\) m/s',
                stream.read().decode('utf-8', errors='replace'))
        if match:
            return math.sqrt(sum(float(x) ** 2 for x in match.groups()))
        time.sleep(.5)
    raise TimeoutError('flight speed sample')


try:
    (report / 'commit.txt').write_text(subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=root, text=True))
    (report / 'harness-sha256.txt').write_text(
        hashlib.sha256(harness.read_bytes() + stage_harness.read_bytes()
            + (actions.read_bytes() if args.actions else b'')).hexdigest() + '\n',
        encoding='utf-8')
    with server_log.open('w') as output:
        launch = ['runClient', '--args=--gameDir "' + str(client_dir)
            + '" --width 1280 --height 720 --username CrewWalker'] if args.integrated else ['runServer']
        # Its harness clicks the classic Tactical console (Issue #505 keeps it behind this property).
        server = subprocess.Popen([wrapper, *gradle_options, *launch, '-Dvoidcraft.devCommands=true',
            '-Dvoidcraft.bridgeDiagnostics=true', '-Dvoidcraft.tactical.layout=classic', '--console=plain'], cwd=root,
            stdin=subprocess.PIPE, stdout=output, stderr=subprocess.STDOUT, text=True)
        if not args.integrated:
            wait_for('For help, type', 900)
        with client_log.open('w') as client_output:
            if not args.integrated:
                client = subprocess.Popen([wrapper, *gradle_options, 'runClient', '--console=plain',
                    '-Dvoidcraft.tactical.layout=classic',
                    '--args=--gameDir "' + str(client_dir) + '" --width 1280 --height 720 --username CrewWalker --quickPlayMultiplayer 127.0.0.1:' + str(port)],
                    cwd=root, stdout=client_output, stderr=subprocess.STDOUT)
            wait_for('CrewWalker joined the game', 600)
            command('op CrewWalker')
            command('gamemode creative CrewWalker')
            command('effect give CrewWalker minecraft:resistance infinite 255 true')
            command('effect give CrewWalker minecraft:water_breathing infinite 0 true')
            command('execute in ' + dimension + ' run forceload add -8064 -9120 -7936 -8880')
            time.sleep(5)
            command('execute in ' + dimension + ' run voidcraftdev ship spawn ' + args.ship + ' -8000 100 -9000')
            ship = wait_for(r'spawned as ship#(\d+)', 900).group(1)
            command('say MOVING SHIP ' + ship)
            time.sleep(20)
            command('execute in ' + dimension + ' run tp CrewWalker -7960 120 -9040')
            command('voidcraftdev helm ' + ship + ' up')
            time.sleep(1)
            command('voidcraftdev helm ' + ship + ' stop')
            time.sleep(10)
            command('say CREWSPEED DO BOARD')
            wait_for(r'CREWSPEED BOARDED', 90)
            time.sleep(3)
            command('say CREWSPEED DO WALK')
            reverser = None
            if args.vertical:
                # Full power, crew aboard and walking: the climb nothing capped before (it was 10 m/s).
                command('voidcraftdev helm ' + ship + ' vertical full')
                command('voidcraftdev helm ' + ship + ' throttle 100')
                command('say CREWSPEED MARK endeavour-fullpower-climb')
                command('voidcraftdev helm ' + ship + ' up')
                peak = 0.0
                end = time.monotonic() + 15
                while time.monotonic() < end:
                    peak = max(peak, speed(ship))
                command('say CREWSPEED FULLPOWER peak=' + format(peak, '.3f'))
                command('voidcraftdev gravity')
                # All Stop holds her altitude and lets her coast across the world; Emergency Stop damps every
                # axis, so the run starts each phase from rest.
                command('voidcraftdev helm ' + ship + ' estop')
                end = time.monotonic() + 600
                while speed(ship) > .5:
                    if time.monotonic() > end:
                        raise TimeoutError('full-power climb braking')
                command('say CREWSPEED FULLPOWER stopped')
                command('voidcraftdev inspect flight ' + ship)
            for target in map(int, args.speeds.split()):
                if reverser is not None:
                    reverser[0].set()
                    reverser[1].join()
                    reverser = None
                if args.vertical and target:
                    # The throttle sets the full-power climb's envelope: 500 m/s times the lever (FlightController).
                    command('voidcraftdev helm ' + ship + ' estop')
                    end = time.monotonic() + 600
                    while speed(ship) > 1.0:
                        if time.monotonic() > end:
                            raise TimeoutError('vertical stop before ' + str(target))
                    command('voidcraftdev helm ' + ship + ' throttle ' + str(target // 5 + 2))
                    command('voidcraftdev helm ' + ship + ' up')
                    end = time.monotonic() + 240
                    while speed(ship) < target:
                        if time.monotonic() > end:
                            raise TimeoutError('vertical speed ramp ' + str(target))
                elif not target:
                    command('voidcraftdev helm ' + ship + (' estop' if args.vertical else ' stop'))
                    end = time.monotonic() + 900
                    while speed(ship) > .1:
                        if time.monotonic() > end:
                            raise TimeoutError('stationary control braking')
                if target and not args.vertical:
                    if speed(ship) > target * 1.1:
                        command('voidcraftdev helm ' + ship + ' stop')
                        end = time.monotonic() + 900
                        while speed(ship) > target:
                            if time.monotonic() > end:
                                raise TimeoutError('speed reduction ' + str(target))
                        command('voidcraftdev helm ' + ship + ' idle')
                    command('voidcraftdev helm ' + ship + ' forward')
                    end = time.monotonic() + 240
                    while speed(ship) < target:
                        if time.monotonic() > end:
                            raise TimeoutError('speed ramp ' + str(target))
                    command('voidcraftdev helm ' + ship + ' idle')
                command('say CREWSPEED MARK endeavour-cruise-' + str(target))
                time.sleep(12)
                command('say CREWSPEED SPEED endeavour ' + str(target) + ' ' + str(speed(ship)))
                command('say CREWSPEED DO SHOT endeavour-' + str(target))
                command('voidcraftdev gravity')
                if args.vertical and target:
                    stop = threading.Event()

                    def reverse(stop=stop):
                        up = False
                        while not stop.wait(args.reverse_every):
                            command('voidcraftdev helm ' + ship + (' up' if up else ' down'))
                            command('say CREWSPEED REVERSED ' + ('up' if up else 'down'))
                            up = not up
                    worker = threading.Thread(target=reverse, daemon=True)
                    worker.start()
                    reverser = (stop, worker)
                if args.actions:
                    command('say CREWSPEED DO STILL')
                    time.sleep(2)
                    since = server_log.stat().st_size
                    command('say CREWSPEED DO BOARD')
                    wait_for('CREWSPEED BOARDED', 90, since)
                    time.sleep(2)
                    command('gamemode survival CrewWalker')
                    if args.with_route:
                        since = server_log.stat().st_size
                        command('say MOVING DO ROUTE')
                        wait_for('MOVING ROUTE DONE', 120, since)
                    since = server_log.stat().st_size
                    command('say MOVING DO ' + ('ROUTE' if args.route_only else 'PLACE'))
                    wait_for('MOVING ' + ('ROUTE' if args.route_only else 'PLACE') + ' DONE', 120, since)
                    if args.vertical and not args.route_only:
                        # Sit in a command chair on her deck and stand up again while she climbs and sinks.
                        since = server_log.stat().st_size
                        command('say MOVING DO SEAT')
                        wait_for('MOVING SEAT DONE', 120, since)
                    command('gamemode creative CrewWalker')
                    command('item replace entity CrewWalker weapon.mainhand with minecraft:air')
                    if not args.placement_only and not args.route_only:
                        since = server_log.stat().st_size
                        command('say MOVING DO CONSOLES')
                        wait_for('MOVING CONSOLES DONE', 1200, since)
                    command('say CREWSPEED DO WALK')
                if target == 35 and not args.vertical:
                    command('say CREWSPEED MARK endeavour-turn-35')
                    command('voidcraftdev helm ' + ship + ' yawleft')
                    time.sleep(1)
                    command('voidcraftdev helm ' + ship + ' idle')
                    time.sleep(8)
                    command('voidcraftdev inspect flight ' + ship)
            if args.actions and not args.placement_only and not args.route_only:
                command('say CREWSPEED DO STILL')
                time.sleep(1)
                command('say CREWSPEED MARK endeavour-exit-controls')
                for control in ['WALKOFF', 'FLOOR']:
                    since = server_log.stat().st_size
                    command('say MOVING DO ' + control)
                    wait_for('MOVING ' + control + ' DONE', 45, since)
                    time.sleep(2)
                    since = server_log.stat().st_size
                    command('say MOVING DO REBOARD')
                    wait_for('MOVING REBOARD DONE', 45, since)
                    time.sleep(2)
            if reverser is not None:
                reverser[0].set()
                reverser[1].join()
                reverser = None
            command('say CREWSPEED MARK endeavour-control')
            command('say CREWSPEED DO NOFIELD')
            time.sleep(6)
            command('say CREWSPEED MARK endeavour-end')
            command('stop')
            if not args.integrated:
                server.wait(timeout=120)
finally:
    if server and server.poll() is None:
        if args.integrated:
            if os.name == 'nt':
                subprocess.run(['taskkill', '/PID', str(server.pid), '/T', '/F'], capture_output=True)
            else:
                server.terminate()
        else:
            command('stop')
        try:
            server.wait(timeout=90)
        except subprocess.TimeoutExpired:
            server.terminate()
    if client and client.poll() is None:
        if os.name == 'nt':
            subprocess.run(['taskkill', '/PID', str(client.pid), '/T', '/F'], capture_output=True)
        else:
            client.terminate()
    bootstrap.write_bytes(original)
    server_bootstrap.write_bytes(server_original)
    if args.trace_use:
        trace_config.write_bytes(trace_original)
        trace_java.unlink(missing_ok=True)
    stage_harness.unlink(missing_ok=True)
    harness.unlink(missing_ok=True)
    if args.actions:
        actions.unlink(missing_ok=True)
    if args.integrated:
        integrated_host.unlink(missing_ok=True)

if args.actions:
    judge_args = [sys.executable, str(Path(__file__).with_name('moving-endeavour-judge.py')),
                  str(report), '--speeds', args.speeds]
    if args.placement_only:
        judge_args.append('--placement-only')
    if args.route_only:
        judge_args.append('--route-only')
    if args.vertical:
        judge_args.append('--vertical')
    subprocess.run(judge_args, check=True)
