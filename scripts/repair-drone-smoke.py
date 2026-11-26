#!/usr/bin/env python3
"""Run the production Bastion repair fleet and Damage Control codec on a real dedicated server.

The development-only mixins observe live state; they do not change bay, damage, navigation or
repair decisions. This proves the dedicated-server repair cycle and live packet encoding.
It does not claim a rendered console click, a LAN client or moving-carrier qualification.
"""
import argparse
from collections import deque
import csv
import importlib.util
import io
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
import uuid

ROOT = Path(__file__).resolve().parent.parent
WITNESS = ROOT / 'verification/repair-drone-live/bastion'
FAILURE_SCAN_BYTES = 2 * 1024 * 1024
FAILURE_RECORD_BYTES = 16 * 1024
FAILURE_TAIL_ROWS = 24


def _print_failure_record(kind, text='', **metadata):
    """At most 16 KiB of valid JSON per record, including its prefix and newline."""
    original = len(text)
    while True:
        record = dict(kind=kind, **metadata, text=text, textTruncated=len(text) < original,
                      omittedTextCharacters=original - len(text))
        line = 'DRONE_FAILURE_DIAGNOSTIC ' + json.dumps(record)
        if len(line.encode('utf-8')) + 1 <= FAILURE_RECORD_BYTES:
            print(line, flush=True)
            return
        if not text:
            raise ValueError('Failure diagnostic metadata exceeds its output budget')
        text = text[:len(text) // 2]


def _failure_csv(path, selected):
    """Read only a bounded tail; a truncated prefix is never described as a complete history."""
    with path.open('rb') as source:
        header = source.readline(8193)
        if len(header) > 8192 or not header.endswith(b'\n'):
            raise ValueError('Missing or oversized CSV header')
        size = source.seek(0, os.SEEK_END)
        start = max(len(header), size - FAILURE_SCAN_BYTES)
        source.seek(start)
        if start > len(header):
            source.readline(FAILURE_SCAN_BYTES)
        scanned_from = source.tell()
        raw = source.read(FAILURE_SCAN_BYTES)
    tail, first_bad, matched = deque(maxlen=FAILURE_TAIL_ROWS), None, 0
    transitions, changed, excess = {}, 0, 0
    identity, fields, columns = None, (), ()
    if path.name == 'drone-navigation.csv':
        identity, fields = 'drone', ('state', 'navigation', 'task', 'fault', 'bayFault')
        columns = ('tick', 'drone', 'bay', *fields, 'batteryPercent', 'health', 'held', 'waitingTicks',
                   'returnTicks', 'returnMarginSeconds', 'poseX', 'poseY', 'poseZ',
                   'obstructionX', 'obstructionY', 'obstructionZ')
    elif path.name == 'bay-pump.csv':
        identity, fields = 'bay', ('intent', 'drone', 'task', 'attemptTick', 'done', 'fault',
                                  'progressed', 'target', 'poseChanged')
        columns = ('tick', 'bay', *fields, 'valid', 'chamberAfter', 'cabinAfter', 'exterior')
    for row in csv.DictReader(io.StringIO((header + raw).decode('utf-8'))):
        if row['run'] != selected['run'] or row['ship'] != str(selected['ship']):
            continue
        if int(row['tick']) <= selected['startTick']:
            continue
        matched += 1
        tail.append(row)
        if path.name == 'fleet-ticks.csv' and first_bad is None:
            if int(row['adrift']) or int(row['destroyed']) or int(row['healthMin']) == 0:
                first_bad = row
        if identity is not None:
            unit = row[identity]
            if unit not in transitions and len(transitions) == 8:
                excess += 1
                continue
            history = transitions.setdefault(unit, deque(maxlen=3))
            if not history or any(row.get(key) != history[-1].get(key) for key in fields):
                history.append({key: row[key] for key in columns if key in row})
                changed += 1
    recent_changes = [row for history in transitions.values() for row in reversed(history)]
    return list(tail), first_bad, recent_changes, dict(
        fileBytes=size, scannedFromByte=scanned_from, prefixTruncated=scanned_from > len(header),
        matchedRowsInScan=matched, transitionRowsOmittedInScan=changed - len(recent_changes),
        transitionRowsOmittedForExcessUnits=excess)


def _failure_diagnostics(directory):
    """Nine data records at most; read existing evidence only, after normal server cleanup."""
    try:
        selection = next((directory / name for name in ('exercise-space.json', 'exercise.json')
                          if (directory / name).is_file()), None)
        if selection is None:
            _print_failure_record('selection', status='missing', detail='No captured exercise summary')
            return
        with selection.open('rb') as source:
            raw = source.read(64 * 1024 + 1)
        if len(raw) > 64 * 1024:
            raise ValueError('Captured exercise summary exceeds 64 KiB')
        selected = json.loads(raw)
        if (not isinstance(selected['run'], str) or not 1 <= len(selected['run']) <= 128
                or type(selected['ship']) is not int or not 0 < selected['ship'] < 2**63
                or 'startTick' in selected and (type(selected['startTick']) is not int
                                               or not 0 <= selected['startTick'] < 2**63)
                or selected['phase'] not in ('overworld', 'space')):
            raise ValueError('Invalid captured run, ship, tick or phase')
    except (OSError, ValueError, KeyError, TypeError) as error:
        _print_failure_record('selection', status='unavailable', detail=str(error)[:1024])
        return
    scope = dict(run=selected['run'], ship=selected['ship'], phase=selected['phase'],
                 startTick=selected.get('startTick'))
    _print_failure_record('selection', status='captured', **scope)
    report = directory / f'failure-{selected["phase"]}-drones.txt'
    try:
        with report.open('rb') as source:
            raw = source.read(FAILURE_RECORD_BYTES + 1)
        _print_failure_record('console-report', raw[:FAILURE_RECORD_BYTES].decode('utf-8', errors='replace'),
                              status='captured', file=report.name,
                              readTruncated=len(raw) > FAILURE_RECORD_BYTES, readWindow='prefix', **scope)
    except OSError as error:
        _print_failure_record('console-report', status='unavailable', file=report.name,
                              detail=str(error)[:1024], **scope)
    if 'startTick' not in selected:
        _print_failure_record('csv-scope', status='unavailable', detail='No captured damage start tick', **scope)
        return
    for name in ('fleet-ticks.csv', 'drone-navigation.csv', 'bay-pump.csv', 'bay-obstructions.csv'):
        try:
            rows, bad, changes, scan = _failure_csv(directory / name, selected)
            if name == 'fleet-ticks.csv':
                _print_failure_record('first-catastrophic-in-scan', json.dumps(bad) if bad else '',
                                      status='observed' if bad else 'not-observed', file=name, **scope, **scan)
            if name in ('drone-navigation.csv', 'bay-pump.csv'):
                _print_failure_record('recent-transitions', '\n'.join(json.dumps(row) for row in changes),
                                      status='captured', file=name, order='per-unit-newest-first',
                                      rowsSelected=len(changes), **scope, **scan)
            _print_failure_record('final-rows', '\n'.join(json.dumps(row) for row in reversed(rows)),
                                  status='captured', file=name, order='newest-first', rowsSelected=len(rows),
                                  rowsOmittedInScan=scan['matchedRowsInScan'] - len(rows), **scope, **scan)
        except (OSError, UnicodeError, ValueError, KeyError, TypeError, csv.Error) as error:
            _print_failure_record('final-rows', status='unavailable', file=name,
                                  detail=str(error)[:1024], **scope)


def print_failure_diagnostics(directory):
    """At most 160 KiB including one error record; unavailable stdout cannot replace the mission failure."""
    try:
        _failure_diagnostics(directory)
    except Exception as error:
        try:
            _print_failure_record('diagnostic-error', detail=str(error)[:1024])
        except Exception:
            pass  # The existing failure and completed cleanup take precedence over diagnostic output.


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
    # A later relocation may append observations under the old selection until the next refresh.
    # The completed phase ends at its authoritative final fleet tick.
    rows = [r for r in rows if int(r['tick']) <= exercise['flight']['lastTick']]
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


def verify_vacuum_pump(path, exercise):
    """Require measured, conserved gas work through one continuing real launch past the old deadline."""
    with path.open() as source:
        rows = [r for r in csv.DictReader(source) if r['run'] == exercise['run']]
    if any(int(r['ship']) != exercise['ship'] for r in rows):
        raise RuntimeError('Live pump observations contain another carrier in this run')
    rows = [r for r in rows if exercise['startTick'] < int(r['tick']) <= exercise['flight']['lastTick']]
    attempts, last_tick, active = {}, {}, {}

    def close_hold(attempt):
        if attempt['hold']:
            attempt['holds'].append(attempt['hold'])
            attempt['hold'] = []

    for row in rows:
        bay, tick = int(row['bay']), int(row['tick'])
        if tick <= last_tick.get(bay, -1):
            raise RuntimeError('Live pump observations duplicated or rewound a bay tick')
        last_tick[bay] = tick
        if row['dimension'] != 'voidcraft:space':
            raise RuntimeError('The vacuum phase did not observe the actual space dimension')
        for key in ('progressed', 'valid', 'done', 'poseChanged'):
            if row[key] not in ('true', 'false'):
                raise RuntimeError('Invalid live pump boolean')
        if row['intent'] != 'LAUNCH':
            if bay in active:
                close_hold(attempts[active.pop(bay)])
            continue
        drone, task, entered = int(row['drone']), int(row['task']), int(row['attemptTick'])
        if drone <= 0 or task <= 0 or entered < 0 or entered > tick:
            raise RuntimeError('A launch lacks its authoritative drone, assignment or PREFLIGHT entry tick')
        key = (bay, drone, task, entered)
        if bay in active and active[bay] != key:
            close_hold(attempts[active[bay]])
        active[bay] = key
        attempt = attempts.setdefault(key, {'hold': [], 'holds': [], 'doneTick': None, 'motionTicks': []})
        # These are the successful mechanism events that reset the production no-progress timer.
        # Several shorter pressure holds separated by motion cannot qualify as one long stall.
        if row['done'] == 'true' or row['poseChanged'] == 'true' or row['fault'] == 'NONE':
            close_hold(attempt)
        if row['done'] == 'true':
            attempt['doneTick'] = tick
        if row['poseChanged'] == 'true':
            attempt['motionTicks'].append(tick)
        if row['progressed'] != 'true':
            continue
        if row['valid'] != 'true':
            raise RuntimeError('A bay claimed pump progress without stable, sealed distinct compartments')
        names = ('chamberVolume', 'cabinVolume', 'chamberBefore', 'chamberAfter',
                 'cabinBefore', 'cabinAfter', 'exterior', 'molarPressure', 'pumpRate', 'interlockThreshold')
        values = {name: float(row[name]) for name in names}
        if (not all(math.isfinite(v) for v in values.values())
                or any(values[n] <= 0 for n in ('chamberVolume', 'cabinVolume', 'molarPressure', 'pumpRate'))
                or values['interlockThreshold'] < 0):
            raise RuntimeError('Invalid measured pressure, volume or gas tuning')
        removed = ((values['chamberBefore'] - values['chamberAfter'])
                   * values['chamberVolume'] / values['molarPressure'])
        added = ((values['cabinAfter'] - values['cabinBefore'])
                 * values['cabinVolume'] / values['molarPressure'])
        if (abs(removed) <= 1e-9 or abs(removed) > values['pumpRate'] + 1e-6
                or not math.isclose(removed, added, rel_tol=1e-6, abs_tol=1e-7)):
            raise RuntimeError('A pump progress flag lacks actual conserved gas transfer at the rated flow')
        if row['target'] not in ('CABIN', 'EXTERIOR'):
            raise RuntimeError('A pump progress flag lacks its actual pressure target')
        before_target = values['cabinBefore'] if row['target'] == 'CABIN' else values['exterior']
        after_target = values['cabinAfter'] if row['target'] == 'CABIN' else values['exterior']
        if abs(values['chamberAfter'] - after_target) >= abs(values['chamberBefore'] - before_target):
            raise RuntimeError('Measured gas transfer did not move toward the actual pressure target')
        # Only real evacuation toward the fixed exterior vacuum counts. Interior refill is observed,
        # but cannot be pooled with pumpdown to manufacture a long launch.
        if row['target'] != 'EXTERIOR':
            close_hold(attempt)
        if (row['target'] == 'EXTERIOR' and removed > 0 and abs(values['exterior']) <= 1e-9
                and values['chamberBefore'] > values['chamberAfter'] >= 0
                and row['poseChanged'] == 'false' and row['fault'] != 'NONE' and row['done'] == 'false'):
            attempt['hold'].append((tick, values['chamberBefore'], values['chamberAfter'],
                                    values['interlockThreshold'], removed))
    qualified = []
    for (bay, drone, task, entered), attempt in attempts.items():
        close_hold(attempt)
        for positive in attempt['holds']:
            threshold = positive[0][3]
            if (len(positive) > 600 and positive[-1][0] - positive[0][0] > 600
                    and positive[0][1] >= 50_000 and positive[-1][2] <= threshold + 1e-6
                    and all(p[3] == threshold for p in positive) and attempt['doneTick'] is not None
                    and attempt['doneTick'] > positive[-1][0]
                    and any(positive[-1][0] < t <= attempt['doneTick'] for t in attempt['motionTicks'])):
                qualified.append({'bay': bay, 'drone': drone, 'task': task, 'preflightTick': entered,
                                  'positiveTransferTicks': len(positive),
                                  'firstPumpTick': positive[0][0], 'lastPumpTick': positive[-1][0],
                                  'initialPressurePascals': positive[0][1],
                                  'finalPressurePascals': positive[-1][2], 'interlockThresholdPascals': threshold,
                                  'movedMoles': sum(p[4] for p in positive), 'launchDoneTick': attempt['doneTick']})
    if not qualified:
        raise RuntimeError('No continuing launch completed after more than 600 ticks of real vacuum pumping')
    return {'samples': len(rows), 'qualifiedLaunches': qualified}


def stop_server(process, console):
    if process.poll() is None:
        try:
            console.send('stop')
            return process.wait(timeout=120)
        except (OSError, RuntimeError, subprocess.TimeoutExpired) as failure:
            if isinstance(failure, RuntimeError):
                # The watchdog logs its fatal line before finishing the thread dump. Let its
                # normal crash exit preserve that evidence before terminating a stuck wrapper.
                try:
                    return process.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    pass
            os.killpg(process.pid, signal.SIGTERM)
            try:
                process.wait(timeout=30)
            except subprocess.TimeoutExpired:
                os.killpg(process.pid, signal.SIGKILL)
                process.wait()
            raise RuntimeError('Dedicated drone server did not stop cleanly')
    return process.returncode


def deadline_exceeded(signum, frame):
    raise TimeoutError('The complete isolated drone smoke exceeded its 30-minute deadline')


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
               'scope': 'live dedicated server; Overworld and vacuum automatic repair/redock, real pumping and wire encoding',
               'head': subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=ROOT, text=True).strip()}
    process = None
    keeper = None
    console = None
    previous_alarm_handler = signal.getsignal(signal.SIGALRM)
    try:
        signal.signal(signal.SIGALRM, deadline_exceeded)
        signal.alarm(1800)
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
            phases = summary['phases'] = {}
            result = exercise.run(argparse.Namespace(run=run_dir, spawn=True, space=False, ship='1', energy=96,
                                                    seconds=options.seconds, units=6, peak_away=6, targets=None,
                                                    server_process=process))
            phases['overworld'] = {'exercise': result,
                                   'wire': verify_wire(run_dir / 'decompression-wire.csv', result)}
            result = exercise.run(argparse.Namespace(run=run_dir, spawn=False, space=True,
                                                    ship=str(result['ship']), energy=96, seconds=options.seconds,
                                                    units=6, peak_away=6, targets=None, server_process=process))
            phases['space'] = {'exercise': result,
                               'wire': verify_wire(run_dir / 'decompression-wire.csv', result),
                               'pump': verify_vacuum_pump(run_dir / 'bay-pump.csv', result)}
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
        signal.alarm(0)
        signal.signal(signal.SIGALRM, previous_alarm_handler)
        if process is not None and process.poll() is None:
            try:
                summary['serverExit'] = stop_server(process, console)
            except Exception as error:
                summary['shutdownError'] = f'{type(error).__name__}: {error}'
        if process is not None and process.poll() is not None:
            summary.setdefault('serverExit', process.returncode)
        if keeper is not None:
            os.close(keeper)
        evidence.mkdir(parents=True, exist_ok=True)
        # Retain the small decisive observations, not a generated capital-ship world.
        for source in [attempt / 'server.log', attempt / 'classpath.txt', attempt / 'witness.gradle',
                       *run_dir.glob('*.csv'), *run_dir.glob('*.json'),
                       *run_dir.glob('failure-*-drones.txt'),
                       *run_dir.glob('crash-reports/*.txt')]:
            if source.is_file():
                shutil.copy2(source, evidence / source.name)
        summary['evidence'] = str(evidence.relative_to(ROOT))
        (report / 'summary.json').write_text(json.dumps(summary, indent=2) + '\n')
        print(json.dumps(summary), flush=True)
        if summary['status'] != 'PASS':
            print_failure_diagnostics(run_dir)
    return summary


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--seconds', type=int, default=900, help='Repair-and-redock deadline per phase after damage')
    options = parser.parse_args()
    if options.seconds < 1:
        parser.error('--seconds must be positive')
    run(options)
