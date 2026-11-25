#!/usr/bin/env python3
"""Run the production Bastion repair fleet and Damage Control codec on a real dedicated server.

The development-only mixins observe live state; they do not change bay, damage, navigation or
repair decisions. This proves the dedicated-server repair cycle and live packet encoding.
It does not claim a rendered console click, a LAN client or moving-carrier qualification.
"""
import argparse
import csv
import importlib.util
import json
import os
from pathlib import Path
import re
import shutil
import signal
import socket
import subprocess
import sys
import uuid

ROOT = Path(__file__).resolve().parent.parent
WITNESS = ROOT / 'verification/repair-drone-live/bastion'


def import_exercise():
    spec = importlib.util.spec_from_file_location('drone_exercise', WITNESS / 'exercise.py')
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def verify_wire(path, exercise):
    with path.open() as source:
        rows = [r for r in csv.DictReader(source) if r['run'] == exercise['run']]
    if any(int(r['ship']) != exercise['ship'] for r in rows):
        raise RuntimeError('Live packet observations contain another carrier in this run')
    if len(rows) < 2:
        raise RuntimeError('Missing live Damage Control packet observations')
    ticks = [int(r['tick']) for r in rows]
    if any(b <= a or b - a > 20 for a, b in zip(ticks, ticks[1:])):
        raise RuntimeError('Live packet observations are incomplete or rewound')
    if not any(t > exercise['startTick'] for t in ticks):
        raise RuntimeError('No live Damage Control packet was encoded after hull damage')
    if ticks[0] > exercise['startTick'] or ticks[-1] < exercise['flight']['lastTick'] - 20:
        raise RuntimeError('Live Damage Control packet observations do not cover the repair cycle')
    sizes = [int(r['bytes']) for r in rows]
    if any(n < 9 or n > 8192 for n in sizes):
        raise RuntimeError('Live Damage Control packet exceeded its 8 KiB contract')
    if not any(int(r['tasks']) > 0 for r in rows if int(r['tick']) > exercise['startTick']):
        raise RuntimeError('Live Damage Control encoding never observed a damage task')
    return {'samples': len(rows), 'maxEncodedBytes': max(sizes),
            'maxTasks': max(int(r['tasks']) for r in rows),
            'maxOmittedTasks': max(int(r['omittedTasks']) for r in rows)}


def stop_server(process, console):
    if process.poll() is None:
        try:
            console.send('stop')
            return process.wait(timeout=120)
        except (OSError, subprocess.TimeoutExpired):
            os.killpg(process.pid, signal.SIGTERM)
            try:
                process.wait(timeout=30)
            except subprocess.TimeoutExpired:
                os.killpg(process.pid, signal.SIGKILL)
                process.wait()
            raise RuntimeError('Dedicated drone server did not stop cleanly')
    return process.returncode


def run(options):
    report = ROOT / 'build/reports/runtime/repair-drone-smoke'
    report.mkdir(parents=True, exist_ok=True)
    # A unique directory makes reuse of a previously repaired world impossible.
    attempt_id = str(uuid.uuid4())
    attempt = ROOT / 'build/repair-drone-smoke' / attempt_id
    evidence = report / attempt_id
    run_dir = attempt / 'run'
    run_dir.mkdir(parents=True)
    (run_dir / 'config').mkdir()
    (run_dir / 'mods').mkdir()
    (run_dir / 'eula.txt').write_text('eula=true\n')
    (run_dir / 'config/voidcraft-server.json').write_text(json.dumps({
        'schema': 1, 'profile': 'production', 'devCommands': True,
        'protection': {'unclaimed': 'protected'}}) + '\n')
    with socket.socket() as probe:
        probe.bind(('127.0.0.1', 0))
        port = probe.getsockname()[1]
    (run_dir / 'server.properties').write_text('\n'.join([
        'level-name=bastion-live', 'level-type=minecraft\\:flat',
        'generate-structures=false', 'spawn-npcs=false', 'spawn-animals=false',
        'spawn-monsters=false', 'view-distance=4', 'simulation-distance=4',
        'max-players=1', 'online-mode=false', 'sync-chunk-writes=false',
        'enable-status=false', 'server-ip=127.0.0.1', f'server-port={port}', '']))
    classpath = attempt / 'classpath.txt'
    init = attempt / 'witness.gradle'
    init.write_text('''allprojects { project ->
    if (project == rootProject) {
        plugins.withId("fabric-loom") {
            // Loom's task resets workingDir from this run configuration in exec().
            // Configure the source before its lazy RunConfig provider is evaluated.
            project.loom.runs.configureEach { run ->
                if (run.name == "server") {
                    run.runDir(System.getProperty("voidcraft.droneSmokeRun"))
                }
            }
        }
        afterEvaluate {
            tasks.register("repairDroneSmokeClasspath") {
                dependsOn(project.sourceSets.main.runtimeClasspath)
                doLast {
                    new File(System.getProperty("voidcraft.droneSmokeClasspath")).text =
                            project.sourceSets.main.runtimeClasspath.asPath
                }
            }
            tasks.named("runServer") {
                standardInput = System.in
            }
        }
    }
}
''')
    gradle = [str(ROOT / 'gradlew'), '-I', str(init), '--no-daemon', '--console=plain',
              f'-Dvoidcraft.droneSmokeClasspath={classpath}',
              f'-Dvoidcraft.droneSmokeRun={run_dir.relative_to(ROOT)}', '-Dvoidcraft.devCommands=true']
    summary = {'status': 'FAIL', 'attempt': str(attempt.relative_to(ROOT)),
               'scope': 'live dedicated server; automatic repair/redock and Damage Control wire encoding',
               'head': subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=ROOT, text=True).strip()}
    process = None
    keeper = None
    console = None
    try:
        subprocess.run([*gradle, 'repairDroneSmokeClasspath'], cwd=ROOT, check=True)
        subprocess.run([sys.executable, str(WITNESS / 'prepare.py'), 'server',
                        str(run_dir / 'mods'), str(classpath)], cwd=ROOT, check=True)
        pipe = attempt / 'console'
        os.mkfifo(pipe)
        keeper = os.open(pipe, os.O_RDWR)
        exercise = import_exercise()
        console = exercise.Console(run_dir)
        with (attempt / 'server.log').open('w') as log:
            process = subprocess.Popen([*gradle, 'runServer'], cwd=ROOT, stdin=keeper,
                                       stdout=log, stderr=subprocess.STDOUT, start_new_session=True)
            result = exercise.run(argparse.Namespace(run=run_dir, spawn=True, ship='1', energy=96,
                                                    seconds=options.seconds, units=6, peak_away=6,
                                                    targets=None))
            summary['exercise'] = result
            summary['wire'] = verify_wire(run_dir / 'decompression-wire.csv', result)
            summary['serverExit'] = stop_server(process, console)
        if summary['serverExit'] != 0:
            raise RuntimeError(f'Dedicated server exited {summary["serverExit"]}')
        log_text = (attempt / 'server.log').read_text(errors='replace')
        if not all(text in log_text for text in ('Done (', 'Stopping server', 'Saving worlds')):
            raise RuntimeError('Dedicated server did not complete startup and save on shutdown')
        if re.search(r'Encountered an unexpected exception|Exception in server tick loop|'
                     r'Mixin apply .*failed|NoSuchMethodError|decompression packet exceeds', log_text):
            raise RuntimeError('Dedicated server logged a runtime failure')
        if list((run_dir / 'crash-reports').glob('*.txt')):
            raise RuntimeError('Dedicated server wrote a crash report')
        summary['status'] = 'PASS'
    except Exception as error:
        summary['error'] = f'{type(error).__name__}: {error}'
        raise
    finally:
        if process is not None and process.poll() is None:
            try:
                stop_server(process, console)
            except Exception as error:
                summary['shutdownError'] = f'{type(error).__name__}: {error}'
        if keeper is not None:
            os.close(keeper)
        evidence.mkdir(parents=True, exist_ok=True)
        # Retain the small decisive observations, not a generated capital-ship world.
        for source in [attempt / 'server.log', attempt / 'classpath.txt', attempt / 'witness.gradle',
                       *run_dir.glob('*.csv'), *run_dir.glob('*.json'),
                       *run_dir.glob('crash-reports/*.txt')]:
            if source.is_file():
                shutil.copy2(source, evidence / source.name)
        summary['evidence'] = str(evidence.relative_to(ROOT))
        (report / 'summary.json').write_text(json.dumps(summary, indent=2) + '\n')
        print(json.dumps(summary), flush=True)
    return summary


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--seconds', type=int, default=900, help='Repair-and-redock deadline after damage')
    options = parser.parse_args()
    if options.seconds < 1:
        parser.error('--seconds must be positive')
    run(options)
