"""Audit one owned ridge pass. A passing receipt audit alone does not certify host motion or a save."""
from collections import Counter, defaultdict, deque
import json
import math
import sys
from typing import NamedTuple
from ridge_balance import measure_records, numeric, require


class Result(NamedTuple):
    hull: int
    terrain: int
    peak_pending: int
    work: float
    material: float
    inelastic: float
    ejecta: float


def materials(lines):
    """Count measured stock and report non-cubes separately from the cell solver."""
    declared = {}
    counts = [0, 0]
    partial = 0
    for line in lines:
        fields = line.partition('LAND ')[2].split()
        if not fields:
            continue
        if fields[0] in ('SURVEY', 'READY'):
            require(len(fields) == 2 and fields[0] not in declared, 'ambiguous survey')
            declared[fields[0]] = int(fields[1])
        if fields[0] != 'MATERIAL':
            continue
        require(len(fields) == 9, 'invalid material record')
        _, side, count, block, hardness, blast, cube, crush, slip = fields
        require(side in ('0', '1') and int(count) > 0 and cube in ('true', 'false')
                and ':' in block and int(crush) > 0 and
                all(math.isfinite(float(v)) and float(v) >= 0 for v in (hardness, blast, slip)),
                'invalid measured resistance')
        counts[int(side)] += int(count)
        if cube == 'false':
            partial += int(count)
    require(counts[0] == 2436 and counts[1] > 0 and counts[1] == declared.get('SURVEY')
            and sum(counts) == declared.get('READY'), 'incomplete catalog coverage')
    return counts[0], counts[1], partial


class Delivery(NamedTuple):
    receipts: Result
    obstructed_ticks: tuple[int, ...]


def audit(lines, *, responses=False):
    report = delivery(lines, responses=responses)
    require(not report.obstructed_ticks, 'obstructed pilot')
    return report.receipts


def reactions(lines):
    """Inspect host submissions separately. Does not authorize a missing release."""
    return _submissions(line.partition("LAND ")[2].split() for line in lines)


def _submissions(records):
    binding = pending = None
    # A mapped response may be needed on an unloaded interval to keep
    # the survivor's centre velocity continuous. Require the full command
    # reconstruction to account for any such correction independently.
    commands = []
    mapped = False
    last = -1
    work = []
    for fields in records:
        if not fields:
            continue
        kind, *row = fields
        if kind in ('INPUT', 'STEP', 'LOAD', 'MAPPED', 'RESPONSE', 'SURVIVOR', 'CLAIM', 'OWNED', 'RETURN'):
            commands.append(fields)
        if kind == 'MAPPED':
            mapped = True
        if kind == 'CLAIM':
            require(binding is None and len(row) >= 5 and row[0] == 'true' and row[3] != row[4],
                    'invalid reaction claim')
            binding = row[4], row[3]
        elif kind == 'STEP':
            require(binding and pending is None and len(row) == 16 and int(row[0]) > last,
                    'unpaired reaction step')
            last = int(row[0])
            amount = float(row[4])
            require(math.isfinite(amount) and amount >= 0, 'invalid reaction work')
            if amount:
                pending = [row[0], *binding]
                work.append(amount)
        elif kind == 'RESPONSE':
            if pending is None:
                require(binding and row == [str(last), *binding], 'unexpected response')
                mapped = True
            else:
                require(row == pending, 'missing or duplicate owned reaction')
                pending = None
        elif kind == 'RETURN':
            require(binding and pending is None and row and row[0] == 'true', 'unpaid reaction at release')
            binding = None
    require(work and pending is None, 'missing paid response')
    if mapped:
        measure_records(commands)
    return len(work), math.fsum(work)


def delivery(lines, *, responses=False):
    obstructed = []
    events = defaultdict(list)
    response_events = []
    journal = []
    transitions = []
    for line in lines:
        fields = line.partition('LAND ')[2].split()
        if fields:
            events[fields[0]].append(fields[1:])
            if fields[0] in ('CLAIM', 'INPUT', 'STEP', 'LOAD', 'MAPPED', 'SURVIVOR', 'OWNED', 'RESPONSE', 'RETURN'):
                response_events.append(fields)
            if fields[0] in ('CLAIM', 'STEP', 'LOAD', 'OWNED', 'RETURN'):
                transitions.append((fields[0], fields[1:]))
            if fields[0] in ('STEP', 'CREW', 'DRAIN', 'SIGNAL', 'EDIT', 'RETURN'):
                journal.append((fields[0], fields[1:]))
    require(not any(events[k] for k in ('FAULT', 'MISSING', 'UNCOVERED')), 'lost control or coverage')
    # One ground filter can be released between ridges. Do not carry
    # ownership through the gap or allow another ship to inherit the ledger.
    binding = next_step = previous = None
    counts = {}
    released = deque()
    for key, row in transitions:
        if key in ('CLAIM', 'RETURN'):
            require(len(row) >= 3 and row[0] == 'true' and math.isfinite(float(row[2]))
                    and float(row[2]) > 0, 'unconfirmed filter transition')
            at = int(row[1])
            if key == 'CLAIM':
                require(next_step is None and (previous is None or at >= previous and
                        (at - previous) % 6 == 0), 'overlapping ownership')
                require(len(row) >= 5 and row[3] != row[4], 'missing ground binding')
                require(binding is None or binding == row[3:5], 'changed ground binding')
                binding, next_step = row[3:5], at
                counts = dict.fromkeys(('STEP', 'LOAD', 'OWNED'), 0)
            else:
                require(next_step is not None and len(set(counts.values())) == 1 and
                        counts['STEP'] > 0 and at == next_step + 6*counts['STEP'],
                        'missing physics intervals')
                require(last_step[11] == last_step[12], 'unsettled edits at return')
                released.append(int(last_step[11]))
                previous, next_step = at, None
        else:
            require(next_step is not None and row and int(row[0]) == next_step + 6*counts[key],
                    'incomplete ' + key)
            counts[key] += 1
            if key == 'STEP':
                require(len(row) == 16, 'incorrect step width')
                last_step = row
    require(previous is not None and next_step is None, 'missing filter return')
    issued = applied = peak = 0
    totals = []
    for step, load in zip(events['STEP'], events['LOAD']):
        data = numeric(step, 16)
        work = data[4]
        mass, material, inelastic, ejecta = numeric(load, 17)[-4:]
        require(min(mass, material, inelastic, ejecta, work) >= 0 and
                abs(math.fsum((material, inelastic, ejecta, -work))) < .01, 'unbalanced work')
        totals.append((work, material, inelastic, ejecta))
        before, done = map(int, step[11:13])
        require(before >= issued and applied <= done <= before, 'invalid delivery counters')
        issued, applied = before, done
        peak = max(peak, issued - applied)
    require(issued == applied == len(events['EDIT']) > 0, 'unsettled edits at release')

    if responses or events['RESPONSE']:
        _submissions(response_events)

    terrain = _confirm(journal, events, released, issued, obstructed)
    receipts = Result(issued - len(terrain), len(terrain), peak, *map(math.fsum, zip(*totals)))
    return Delivery(receipts, tuple(obstructed))


def audit_stop(lines, saved):
    """Recovery after a coverage fault. Never use this as a successful contact pass."""
    events = defaultdict(list)
    journal = []
    stopped = drained = False
    count = issued = 0
    for line in lines:
        fields = line.partition('LAND ')[2].split()
        if not fields:
            continue
        key, row = fields[0], fields[1:]
        require(key not in ('FAULT', 'MISSING'), 'failed server recovery')
        if stopped:
            require(key not in ('CLAIM', 'RETURN', 'STEP', 'RESPONSE', 'LOAD', 'STOP'), 'response after stop')
        if key in ('STEP', 'CREW', 'DRAIN', 'SIGNAL', 'EDIT'):
            journal.append((key,row))
        events[key].append(row)
        if key == 'STEP':
            require(len(row) == 16 and int(row[11]) >= issued, 'invalid step')
            issued = int(row[11])
        elif key == 'EDIT':
            require(not drained, 'edit after drain')
            count += 1
        elif key == 'STOP':
            require(len(row) == 4 and row[0] in ('boundary', 'stale') and int(row[2]) == issued
                    and 0 <= int(row[3]) <= issued, 'invalid stop')
            stopped = True
        elif key == 'DRAINED':
            require(stopped and not drained and len(row) == 2 and int(row[1]) == issued == count,
                    'unsettled recovery')
            drained = True
    require(drained, 'missing recovery')
    terrain = _confirm(journal, events, deque(), issued, [])
    require((issued-len(terrain), len(terrain)) == tuple(saved), 'save mismatch')
    return issued


def _confirm(journal, events, released, issued, obstructed):
    # A notification logs its completion after the drain. Associate it
    # with exactly one preceding batch. A wakeup without budget may do
    # nothing, but it can never authorize an edit by itself.
    marker = None
    for pos, (kind, row) in enumerate(journal):
        if kind == 'DRAIN':
            marker = pos
        elif kind == 'CREW':
            marker = None
        elif kind == 'SIGNAL':
            require(len(row) == 3, 'incomplete wakeup')
            tick, before, after = map(int, row)
            matching = marker is not None and journal[marker][1][::2] == [row[0], row[1]]
            require(before == after or matching, 'missing wakeup batch')
            if matching:
                journal[marker] = ('WAKE', journal[marker][1])
            marker = None

    # Crew samples precede the drain on the game thread. Receipt order can
    # prioritize an occupied volume. The published prefix limits each tick.
    require(events['CREW'], 'missing server ticks')
    prior, late = -1, False
    available = accepted = published = 0
    terrain = set()
    seen = set()
    cells = set()
    last = None
    for kind, row in journal:
        if kind == 'STEP':
            published = int(row[11])
            continue
        if kind == 'SIGNAL':
            tick, before, after = map(int, row)
            require(tick == prior and 0 <= before <= after == accepted, 'mismatched wakeup')
            continue
        if kind == 'RETURN':
            require(accepted == released.popleft(), 'release ahead of server receipts')
            continue
        if kind != 'EDIT':
            if kind == 'CREW':
                require(len(row) >= 8, 'incomplete crew sample')
                tick, occupied, limit, done = (int(row[i]) for i in (0, 4, 6, 7))
                require(tick > prior and 0 <= occupied <= int(row[5]), 'repeated tick or bad occupancy')
                if occupied:
                    obstructed.append(tick)
            else:
                # A first impact between drains need not have had a start-tick sample.
                require(len(row) == 3, 'incomplete end-tick sample')
                tick, limit, done = map(int, row)
                require((kind == 'WAKE' or not late) and (tick == prior or prior == -1),
                        'unexpected second drain')
            require(available <= limit <= published and done == accepted, 'incorrect game thread counter')
            if kind != 'WAKE':
                late = kind == 'DRAIN'
            prior, available = tick, limit
            continue
        require(len(row) >= 8, 'incomplete edit')
        tick, side, index, ns, x, y, z = map(int, row[:7])
        require(tick == prior and side in (0, 1) and 0 <= index < available,
                'edit before publication')
        require(last is None or tick >= last[0] and ns >= last[1], 'backward edit clock')
        last = tick, ns
        require(index not in seen and (side, x, y, z) not in cells, 'duplicate receipt')
        seen.add(index)
        cells.add((side, x, y, z))
        accepted += 1
        if side:
            terrain.add(index)
    require(0 < len(terrain) < issued and seen == set(range(issued)), 'missing terrain or hull')
    require(Counter(int(row[0]) for row in events['PERMITTED'] if row) == Counter(terrain)
            and len(events['PERMITTED']) == len(terrain), 'terrain permission mismatch')
    return terrain


if __name__ == '__main__':
    with open(sys.argv[1]) as source:
        report = delivery(source, responses='--responses' in sys.argv[2:])
        result = report.receipts._asdict()
        result['obstructed_ticks'] = report.obstructed_ticks
        if '--materials' in sys.argv[2:]:
            source.seek(0)
            hull, terrain, partial = materials(source)
            result.update(surveyed_hull=hull, surveyed_terrain=terrain, non_cubes=partial)
        print(json.dumps(result))
        require(not report.obstructed_ticks, 'obstructed pilot')
