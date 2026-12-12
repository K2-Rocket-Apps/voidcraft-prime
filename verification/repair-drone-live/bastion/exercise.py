"""Run an observed repair-and-redock workload on a disposable dedicated server.

Build the adjacent server witness first. Every result is scoped to a fresh run UUID and
one explicitly selected ship. --targets accepts bay-1-relative hull cells for distant,
underside and obstructed-approach qualification; the default is the original six dorsal
Bastion panels. Correct target material, real escrow consumption and actual redocking
are all mandatory. This script does not substitute a successful counter for those facts.
"""
import argparse
import csv
import io
import json
import math
import os
from pathlib import Path
import re
import stat
import time
import uuid

DOCKED = {'DOCKED_IDLE', 'DOCKED_CHARGING', 'SERVICING'}
DEFAULT_TARGETS = [
    {'label': f'dorsal-{i}', 'offset': [x - 6, 9, z + 88],
     'material': 'voidcraft:ablative_plate', 'damageRemnant': 'voidcraft:slag',
     'repairMaterial': 'voidcraft:hull_plating', 'count': 1}
    for i, (x, z) in enumerate((x, z) for x in (14, -14) for z in (-89, -83, -77))
]


class EvidenceError(RuntimeError):
    """Missing or contradictory authoritative evidence is a failed qualification."""


def csv_rows(text):
    """Ignore only an unfinished final write, never a malformed completed row."""
    end = text.rfind('\n')
    if end < 0:
        return []
    reader = csv.DictReader(io.StringIO(text[:end + 1]))
    if not reader.fieldnames or len(set(reader.fieldnames)) != len(reader.fieldnames):
        raise EvidenceError('CSV is missing a unique header')
    result = list(reader)
    for row in result:
        if None in row or any(value is None or value == '' for value in row.values()):
            raise EvidenceError(f'Incomplete or extra CSV field in a completed row: {row}')
    return result


def scoped(rows, run_id, ship):
    selected = []
    for row in rows:
        if 'run' not in row or 'ship' not in row:
            raise EvidenceError('Old witness schema: rebuild the server witness before qualification')
        if row['run'] == run_id:
            if row['ship'] != str(ship):
                raise EvidenceError('One run UUID contains evidence from another ship')
            selected.append(row)
    return selected


def integer(row, key, minimum=0):
    try:
        value = int(row[key])
    except (KeyError, TypeError, ValueError) as error:
        raise EvidenceError(f'Missing or invalid integer {key}: {row}') from error
    if value < minimum:
        raise EvidenceError(f'{key} must be >= {minimum}: {value}')
    return value


def targets_from(path=None):
    targets = json.loads(path.read_text()) if path else DEFAULT_TARGETS
    if not isinstance(targets, list) or not 1 <= len(targets) <= 64:
        raise EvidenceError('Specify 1..64 hull target objects')
    labels, offsets = set(), set()
    for target in targets:
        if not isinstance(target, dict):
            raise EvidenceError('Each hull target must be an object')
        label, offset = target.get('label'), target.get('offset')
        if not isinstance(label, str) or not re.fullmatch(r'[a-z0-9_-]{1,64}', label):
            raise EvidenceError('Target labels must be unique lowercase names')
        if (not isinstance(offset, list) or len(offset) != 3
                or any(type(v) is not int or abs(v) > 1000000 for v in offset)):
            raise EvidenceError('Target offset must have three bounded bay-relative integers')
        if label in labels or tuple(offset) in offsets:
            raise EvidenceError('Duplicate target label or cell')
        labels.add(label)
        offsets.add(tuple(offset))
        if not isinstance(target.get('material'), str) or not re.fullmatch(
                r'[a-z0-9_.-]+:[a-z0-9_/.-]+', target['material']):
            raise EvidenceError('A target must name its exact replacement material')
        repair_material = target.get('repairMaterial', target['material'])
        if not isinstance(repair_material, str) or not re.fullmatch(
                r'[a-z0-9_.-]+:[a-z0-9_/.-]+', repair_material):
            raise EvidenceError('A target must name its exact consumed repair material')
        remnant = target.get('damageRemnant', 'minecraft:air')
        if (not isinstance(remnant, str) or not re.fullmatch(r'[a-z0-9_.-]+:[a-z0-9_/.-]+', remnant)
                or remnant == target['material']):
            raise EvidenceError('A damage remnant must name a distinct exact block material')
        if type(target.get('count')) is not int or target['count'] < 1:
            raise EvidenceError('A target must specify the expected recipe count')
    return targets


def dock_sites(text, roster):
    sites, ids = {}, set()
    try:
        for entry in text.split(';'):
            drone, bay, x, y, z = entry.split(':')
            position = tuple(map(float, (x, y, z)))
            if (not drone.isdigit() or not bay.isdigit() or int(bay) < 1 or drone in ids
                    or bay in sites or not all(math.isfinite(v) for v in position)):
                raise ValueError('invalid or duplicated bay identity')
            ids.add(drone)
            sites[bay] = position
    except (AttributeError, TypeError, ValueError) as error:
        raise EvidenceError('Missing or invalid authoritative dock-site mapping') from error
    if ids != set(roster.split(';')):
        raise EvidenceError('Dock-site mapping does not cover the exact commissioned drone roster')
    return sites


def timing_samples(rows, units):
    previous_tick = previous_commits = -1
    roster = sites_signature = None
    for row in rows:
        tick = integer(row, 'tick')
        commits = integer(row, 'commits')
        if tick <= previous_tick or commits < previous_commits:
            raise EvidenceError('Timing samples rewound, duplicated a tick, or reset repair counters')
        if previous_tick >= 0 and tick != previous_tick + 1:
            raise EvidenceError('Missing simulation-tick observations can conceal an unsafe flight state')
        previous_tick, previous_commits = tick, commits
        if integer(row, 'units') != units:
            raise EvidenceError('The commissioned drone count changed')
        ids = row.get('roster', '').split(';')
        if len(ids) != units or len(set(ids)) != units or any(not x.isdigit() for x in ids):
            raise EvidenceError('Missing or duplicated authoritative drone identity')
        if roster is not None and ids != roster:
            raise EvidenceError('The commissioned drone roster changed')
        roster = ids
        dock_sites(row.get('dockSites'), row['roster'])
        observed_sites = tuple(sorted(row['dockSites'].split(';')))
        if sites_signature is not None and observed_sites != sites_signature:
            raise EvidenceError('A drone was reassigned or its physical dock position changed')
        sites_signature = observed_sites
        if integer(row, 'dockPoseMismatches'):
            raise EvidenceError('A settled drone is off its own physical cradle, or its bay identity is missing')
        for key in ('away', 'docked', 'transit', 'onStation', 'docking', 'adrift', 'destroyed', 'faults'):
            if integer(row, key) > units:
                raise EvidenceError(f'Impossible {key} count')
        if integer(row, 'batteryMin') > 100:
            raise EvidenceError('Impossible battery percentage')
        integer(row, 'healthMin')
    return rows


def flight_result(rows, start_tick, units, peak_away, roster, through_tick=None):
    recent = [r for r in timing_samples(rows, units) if integer(r, 'tick') > start_tick]
    if not recent:
        return {'complete': False, 'maxAway': 0, 'reason': 'No fresh flight samples'}
    if any(r['roster'] != roster for r in recent):
        raise EvidenceError('Flight evidence no longer describes the initial drones')
    if any(integer(r, 'adrift') or integer(r, 'destroyed') or not integer(r, 'healthMin') for r in recent):
        raise EvidenceError('A drone became adrift, required retrieval, or was destroyed')
    observed_through = integer(recent[-1], 'tick')
    # Judge the slower queue stream's common frontier, but never hide later catastrophic fleet evidence.
    if through_tick is not None:
        if observed_through < through_tick:
            return {'complete': False, 'reason': 'Fleet observations do not yet cover the queue frontier'}
        recent = [r for r in recent if integer(r, 'tick') <= through_tick]
        if not recent or integer(recent[-1], 'tick') != through_tick:
            return {'complete': False, 'reason': 'Missing flight sample at the queue frontier'}
    maximum = max(integer(r, 'away') for r in recent)
    settled = len(recent) >= 20 and all(
        integer(r, 'docked') == units and integer(r, 'away') == 0
        and integer(r, 'docking') == 0 and integer(r, 'faults') == 0
        and integer(r, 'batteryMin') > 0 for r in recent[-20:])
    return {'complete': maximum >= peak_away and settled, 'maxAway': maximum,
            'lastTick': integer(recent[-1], 'tick'),
            'observedThroughTick': observed_through,
            'reason': 'Waiting for deployment and 20 healthy docked observations'}


def panel_snapshot(rows, targets):
    if not rows:
        return None
    last_tick = max(integer(r, 'tick') for r in rows)
    current = [r for r in rows if integer(r, 'tick') == last_tick]
    by_id = {integer(r, 'panel'): r for r in current}
    if len(by_id) != len(current) or set(by_id) != set(range(len(targets))):
        return None
    cells = [tuple(integer(r, 'local' + axis, -2147483648) for axis in 'XYZ') for r in current]
    if len(set(cells)) != len(cells):
        raise EvidenceError('Distinct panel IDs alias one physical cell')
    for row in current:
        try:
            if not all(math.isfinite(float(row['world' + axis])) for axis in 'XYZ'):
                raise ValueError('non-finite position')
        except (KeyError, ValueError) as error:
            raise EvidenceError('Invalid authoritative panel position') from error
    return by_id


def repair_result(panel_rows, consumed_rows, baseline, targets, start_tick, roster):
    latest = panel_snapshot(panel_rows, targets)
    if latest is None:
        return {'complete': False, 'reason': 'No complete target sample'}
    damaged, events, identities = {}, {}, set()
    last_panel_tick = {}
    for row in panel_rows:
        tick, panel = integer(row, 'tick'), integer(row, 'panel')
        if panel not in baseline:
            raise EvidenceError('An unknown panel appeared in the selected run')
        if tick <= last_panel_tick.get(panel, -1):
            raise EvidenceError('Panel observations rewound or duplicated a tick')
        last_panel_tick[panel] = tick
        cell = tuple(integer(row, 'local' + a, -2147483648) for a in 'XYZ')
        original = tuple(integer(baseline[panel], 'local' + a, -2147483648) for a in 'XYZ')
        if cell != original:
            raise EvidenceError('A panel identity moved to a different ship-local cell')
        remnant = targets[panel].get('damageRemnant', 'minecraft:air')
        if tick > start_tick and row['material'] in ('minecraft:air', remnant):
            damaged.setdefault(panel, tick)
    cells = {tuple(integer(r, 'local' + a, -2147483648) for a in 'XYZ'): p for p, r in baseline.items()}
    for row in consumed_rows:
        tick = integer(row, 'tick')
        if tick <= start_tick:
            continue
        if row.get('drone') not in roster.split(';'):
            raise EvidenceError('A material commit belongs to a different drone roster')
        action, task = integer(row, 'action', 1), integer(row, 'task', 1)
        count = integer(row, 'count', 1)
        identity = (row['drone'], action, row.get('material'))
        if identity in identities:
            raise EvidenceError('Duplicate material consumption receipt')
        identities.add(identity)
        cell = tuple(integer(row, 'local' + a, -2147483648) for a in 'XYZ')
        panel = cells.get(cell)
        if panel is not None:
            events.setdefault(panel, []).append((row['drone'], action, task, tick, row['material'], count))
    completed = []
    for panel, target in enumerate(targets):
        receipts = events.get(panel, [])
        if not receipts or panel not in damaged:
            continue
        if any(r[4] != target.get('repairMaterial', target['material']) for r in receipts):
            raise EvidenceError(f'Wrong repair material consumed for {target["label"]}')
        if (len({(r[0], r[1], r[2]) for r in receipts}) != 1
                or sum(r[5] for r in receipts) != target['count']):
            raise EvidenceError(f'Wrong or duplicate recipe consumption for {target["label"]}')
        consume_tick = receipts[0][3]
        if (latest[panel]['material'] == target['material']
                and damaged[panel] <= consume_tick <= integer(latest[panel], 'tick')):
            completed.append(target['label'])
    return {'complete': len(completed) == len(targets), 'restoredTargets': completed,
            'reason': 'Waiting for each damaged cell, matching material commit and restored block'}


def repair_queue_result(rows, start_tick, fleet_tick):
    """The full owner projection includes collateral work and omitted task counts."""
    recent = []
    previous = -1
    for row in rows:
        tick = integer(row, 'tick')
        pending = integer(row, 'tasks') + integer(row, 'omittedTasks')
        if tick <= previous:
            raise EvidenceError('Repair queue observations rewound or duplicated a tick')
        previous = tick
        if tick > start_tick:
            recent.append((tick, pending))
    if not recent:
        return {'complete': False, 'reason': 'No fresh complete repair queue observations'}
    last_tick, pending = recent[-1]
    settled = (len(recent) >= 2 and recent[-2][0] + 20 == last_tick
               and recent[-2][1] == 0 and pending == 0 and 0 <= fleet_tick - last_tick <= 20)
    return {'complete': settled, 'pendingTasks': pending, 'lastTick': last_tick,
            'reason': 'Waiting for two fresh empty complete repair queue observations'}


def check_fleet_poses(receipt, sites):
    poses = receipt.get('bayPoses', {})
    if set(poses) != set(sites):
        raise EvidenceError('Final fleet bay identities differ from the authoritative initial dock sites')
    if any(math.dist(poses[bay], sites[bay]) > 1e-5 for bay in sites):
        raise EvidenceError('A docked state was reported while the body was off its own physical cradle')


def fleet_receipt(text, ship, units, sites=None):
    summary = re.search(
        rf'fleet ship#{int(ship)} drones=(\d+) active=(\d+) docked=(\d+)\b', text)
    if summary is None or tuple(map(int, summary.groups())) != (units, 0, units):
        raise EvidenceError('The selected ship does not have its complete fleet physically docked')
    drones = re.findall(
        r'drone (.*?) grade=(\w+) bay=(\d+) state=(\w+) '
        r'pose=ModelPoint\[x=([^,]+), y=([^,]+), z=([^\]]+)\] '
        r'task=(Optional(?:\.empty|\[[^\r\n]*?\]))'
        r' held=(\d+) battery=(\d+) health=(\d+) fault=(Optional(?:\.empty|\[[^\r\n]*?\]))',
        text[:summary.start()])
    if len(drones) != units or len({d[2] for d in drones}) != units:
        raise EvidenceError('Missing or duplicated individual drone receipts')
    poses = {}
    for drone in drones:
        if (drone[3] not in DOCKED or drone[7] != 'Optional.empty'
                or int(drone[9]) <= 0 or int(drone[10]) <= 0 or drone[11] != 'Optional.empty'):
            raise EvidenceError(f'Drone did not return healthy and ready: {drone}')
        try:
            poses[drone[2]] = tuple(map(float, drone[4:7]))
            if not all(math.isfinite(v) for v in poses[drone[2]]):
                raise ValueError('non-finite position')
        except ValueError as error:
            raise EvidenceError('Fleet receipt contains an invalid physical pose') from error
    result = {'drones': units, 'active': 0, 'docked': units,
              'states': [d[3] for d in drones], 'bayPoses': poses}
    if sites is not None:
        check_fleet_poses(result, sites)
    return result


def require_complete(summary):
    if (summary.get('timedOut', True) or not summary.get('flight', {}).get('complete')
            or not summary.get('repairs', {}).get('complete')
            or not summary.get('queue', {}).get('complete') or not summary.get('finalFleet')):
        raise EvidenceError('Repair-and-redock workload incomplete; see exercise.json for the failing evidence')


class Console:
    def __init__(self, run, seconds=900, process=None):
        self.run = run
        self.log = run.parent / 'server.log'
        self.pipe = run.parent / 'console'
        self.timeout = seconds
        self.process = process

    def check_alive(self):
        """A crashed server cannot contribute old observations to an unfinished mission."""
        crashes = sorted((self.run / 'crash-reports').glob('*.txt'))
        if crashes:
            raise EvidenceError(f'Dedicated server wrote crash report {crashes[-1].name}')
        if self.log.exists():
            with self.log.open('rb') as source:
                source.seek(max(0, self.log.stat().st_size - 65536))
                tail = source.read().decode(errors='replace')
            failed = re.search(r'[^\n]*(?:Encountered an unexpected exception|'
                               r'Failed to start the minecraft server|Exception in server tick loop|'
                               r'A single server tick took|This crash report has been saved to:|'
                               r'Task :runServer FAILED)[^\n]*', tail)
            if failed:
                raise EvidenceError(f'Dedicated server failed: {failed[0].strip()}')
        if self.process is not None:
            code = self.process.poll()
            if code is not None:
                raise EvidenceError(f'Dedicated server process exited {code} before mission completion')

    def expect(self, pattern, offset=0, timeout=None):
        deadline = time.monotonic() + (self.timeout if timeout is None else timeout)
        while time.monotonic() < deadline:
            self.check_alive()
            with self.log.open() as log:
                log.seek(offset)
                chunk = log.read()
            if 'Encountered an unexpected exception' in chunk or 'Failed to start the minecraft server' in chunk:
                raise EvidenceError(chunk[-2500:])
            found = re.search(pattern, chunk)
            if found:
                return found
            time.sleep(0.3)
        raise TimeoutError(f'No {pattern!r} in {self.log} after byte {offset}')

    def send(self, command):
        self.check_alive()
        if not stat.S_ISFIFO(self.pipe.stat().st_mode):
            raise EvidenceError('The server console must be the disposable run FIFO')
        print(command, flush=True)
        descriptor = os.open(self.pipe, os.O_WRONLY | os.O_NONBLOCK)
        try:
            payload = (command + '\n').encode()
            if os.write(descriptor, payload) != len(payload):
                raise EvidenceError('Incomplete console command write')
        finally:
            os.close(descriptor)

    def ask(self, command, pattern, timeout=None):
        offset = self.log.stat().st_size
        self.send(command)
        return self.expect(pattern, offset, timeout)

    def samples(self, filename, run_id, ship):
        self.check_alive()
        path = self.run / filename
        return scoped(csv_rows(path.read_text()), run_id, ship) if path.exists() else []

    def fleet(self, ship, units):
        found = self.ask(f'voidcraftdev drones {ship}',
                         rf'fleet ship#{int(ship)} drones=\d+ active=\d+ docked=\d+\b', 30)
        return fleet_receipt(found.string, ship, units)


def select_run(directory, run_id, ship, targets):
    lines = [f'run={run_id}', f'ship={int(ship)}', f'targets={len(targets)}']
    lines.extend(f'target.{i}=' + ' '.join(map(str, t['offset'])) for i, t in enumerate(targets))
    temporary = directory / 'drone-witness.properties.tmp'
    temporary.write_text('\n'.join(lines) + '\n')
    temporary.replace(directory / 'drone-witness.properties')


def space_forceload_commands(bounds):
    """Keep the observed arrived hull resident without assuming its frame origin is its centre."""
    if bounds['dimension'] != 'voidcraft:space':
        raise EvidenceError('The arrival bounds are not in the actual space dimension')
    values = {key: float(bounds[key]) for key in ('minX', 'minZ', 'maxX', 'maxZ')}
    if (not all(math.isfinite(v) and abs(v) < 30_000_000 for v in values.values())
            or values['maxX'] <= values['minX'] or values['maxZ'] <= values['minZ']):
        raise EvidenceError('Invalid observed hull bounds')
    left, right = math.floor(values['minX'] / 16) - 1, math.ceil(values['maxX'] / 16)
    rear, front = math.floor(values['minZ'] / 16) - 1, math.ceil(values['maxZ'] / 16)
    if (right - left + 1) * (front - rear + 1) > 1024:
        raise EvidenceError('Observed hull and margin exceed the bounded residency fixture')
    commands = []
    for x in range(left, right + 1, 16):
        for z in range(rear, front + 1, 16):
            last_x, last_z = min(x + 15, right), min(z + 15, front)
            commands.append(f'execute in voidcraft:space run forceload add {x * 16} {z * 16} '
                            f'{(last_x + 1) * 16 - 1} {(last_z + 1) * 16 - 1}')
    return commands


def capture_failure_report(server, directory, ship, phase):
    """Read the production diagnostic command without requiring the failed fleet to be healthy."""
    found = server.ask(f'voidcraftdev drones {int(ship)}',
                       rf'fleet ship#{int(ship)} drones=\d+ active=\d+ docked=\d+\b', 10)
    path = directory / f'failure-{phase}-drones.txt'
    path.write_text(found.string)
    return path.name


def run(options):
    targets = targets_from(options.targets)
    if options.units < 1 or options.units > 8 or not 1 <= options.peak_away <= options.units:
        raise EvidenceError('Specify a valid drone count and simultaneous deployment requirement')
    if options.seconds <= 0 or options.energy <= 0 or int(options.ship) <= 0:
        raise EvidenceError('Timeout, damage energy and ship ID must be positive')
    server = Console(options.run, process=getattr(options, 'server_process', None))
    run_id = str(uuid.uuid4())
    space = getattr(options, 'space', False)
    summary = {'schema': 2, 'run': run_id, 'status': 'FAIL', 'timedOut': False, 'targets': targets,
               'phase': 'space' if space else 'overworld'}
    try:
        server.expect(r'Done \(.*\)!')
        if options.spawn:
            server.ask('forceload add -48 -16 47 223', 'Marked|already|No chunks were marked', 120)
            ship = server.ask('voidcraftdev ship spawn bastion 0 -60 0',
                              r'spawned as ship#(\d+) at cell\(', 1800)[1]
        else:
            ship = options.ship
        summary['ship'] = int(ship)
        if space:
            # Use the production relocation path after a normal pressurised Overworld cycle.
            # Fresh selection follows arrival so old coordinates and relocation gaps cannot qualify it.
            arrival_run = str(uuid.uuid4())
            select_run(options.run, arrival_run, ship, targets)
            arrived = server.ask(f'voidcraftdev ship space {ship}',
                                 rf'ship {int(ship)} arrived in voidcraft:space at [^\n]+', 180)
            summary['relocation'] = arrived[0]
            arrivals = server.samples('space-arrival.csv', arrival_run, ship)
            if len(arrivals) != 1:
                raise EvidenceError('Missing unique actual arrival bounds before relocation released its tickets')
            summary['arrivalBounds'] = arrivals[0]
            summary['residencyCommands'] = space_forceload_commands(arrivals[0])
            for command in summary['residencyCommands']:
                server.ask(command, 'Marked|already|No chunks were marked', 120)
        summary['initialFleet'] = server.fleet(ship, options.units)
        select_run(options.run, run_id, ship, targets)
        claims = options.run / 'bastion-live/voidcraft/damage-claims.txt'
        claims.write_text(f'ship.{ship}=actor:1\n')
        server.ask('voidcraft protection reload', r'Damage claims applied from ')
        deadline = time.monotonic() + 180
        timings, baseline = [], None
        while time.monotonic() < deadline:
            timings = timing_samples(server.samples('fleet-ticks.csv', run_id, ship), options.units)
            baseline = panel_snapshot(server.samples('panels.csv', run_id, ship), targets)
            if len(timings) >= 160 and baseline:
                break
            time.sleep(0.5)
        if len(timings) < 160 or baseline is None:
            raise EvidenceError('Server did not publish fresh timing and complete target observations')
        if any(baseline[i]['material'] != target['material'] for i, target in enumerate(targets)):
            raise EvidenceError('A declared target is not the expected intact hull material')
        start_tick, roster = integer(timings[-1], 'tick'), timings[-1]['roster']
        sites = dock_sites(timings[-1]['dockSites'], roster)
        check_fleet_poses(summary['initialFleet'], sites)
        summary.update(startTick=start_tick, initialCommits=integer(timings[-1], 'commits'),
                       panels=list(baseline.values()), roster=roster, dockSites=sites)
        for panel in baseline.values():
            x, y, z = (panel['world' + axis] for axis in 'XYZ')
            server.ask(f'voidcraftdev damage inject {ship} {x} {y} {z} {options.energy}',
                       r'damage hit at .*: queued ')
        deadline = time.monotonic() + options.seconds
        while time.monotonic() < deadline:
            timings = server.samples('fleet-ticks.csv', run_id, ship)
            summary['queue'] = repair_queue_result(
                server.samples('decompression-wire.csv', run_id, ship), start_tick,
                integer(timings[-1], 'tick') if timings else start_tick)
            frontier = summary['queue'].get('lastTick')
            summary['flight'] = flight_result(
                timings, start_tick, options.units, options.peak_away, roster, frontier)
            panels = server.samples('panels.csv', run_id, ship)
            consumed = server.samples('repair-consumption.csv', run_id, ship)
            if frontier is not None:
                panels = [row for row in panels if integer(row, 'tick') <= frontier]
                consumed = [row for row in consumed if integer(row, 'tick') <= frontier]
            summary['repairs'] = repair_result(
                panels, consumed, baseline, targets, start_tick, roster)
            if (summary['flight']['complete'] and summary['repairs']['complete']
                    and summary['queue']['complete']):
                summary['finalFleet'] = server.fleet(ship, options.units)
                check_fleet_poses(summary['finalFleet'], sites)
                summary['timedOut'] = False
                break
            time.sleep(1)
        else:
            summary['timedOut'] = True
        require_complete(summary)
        summary['status'] = 'PASS'
    except Exception as error:
        summary['error'] = f'{type(error).__name__}: {error}'
        if isinstance(error, TimeoutError):
            summary['timedOut'] = True
        if 'ship' in summary:
            try:
                summary['failureDroneReport'] = capture_failure_report(
                    server, options.run, summary['ship'], summary['phase'])
            except Exception as diagnostic_error:
                summary['failureDiagnosticError'] = f'{type(diagnostic_error).__name__}: {diagnostic_error}'
        raise
    finally:
        report = 'exercise-space.json' if space else 'exercise.json'
        (options.run / report).write_text(json.dumps(summary, indent=2) + '\n')
        print(json.dumps(summary), flush=True)
    return summary


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('run', type=Path)
    parser.add_argument('--spawn', action='store_true')
    parser.add_argument('--space', action='store_true',
                        help='Move the pressurised carrier naturally to space before fresh observations and damage')
    parser.add_argument('--ship', default='1')
    parser.add_argument('--energy', type=int, default=96)
    parser.add_argument('--seconds', type=int, default=600)
    parser.add_argument('--units', type=int, default=6)
    parser.add_argument('--peak-away', type=int, default=6)
    parser.add_argument('--targets', type=Path,
                        help='JSON targets: label, offset, material, damageRemnant, repairMaterial, recipe count')
    run(parser.parse_args())
