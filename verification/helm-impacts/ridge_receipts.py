"""Audit one owned ridge pass. A passing receipt audit alone does not certify host motion or a save."""
from collections import Counter, defaultdict
import json
import math
import sys
from typing import NamedTuple


class Result(NamedTuple):
    hull: int
    terrain: int
    peak_pending: int
    work: float
    material: float
    inelastic: float
    ejecta: float


def require(ok, message):
    if not ok:
        raise ValueError(message)


def numeric(row, length):
    require(len(row) == length, "incorrect record width")
    values = list(map(float, row))
    require(all(map(math.isfinite, values)), "invalid measurement")
    return values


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


def audit(lines):
    events = defaultdict(list)
    journal = []
    for line in lines:
        fields = line.partition('LAND ')[2].split()
        if fields:
            events[fields[0]].append(fields[1:])
            if fields[0] in ('CREW', 'DRAIN', 'EDIT'):
                journal.append((fields[0], fields[1:]))
    require(not any(events[k] for k in ('FAULT', 'MISSING', 'UNCOVERED')), 'lost control or coverage')
    require(len(events['CLAIM']) == len(events['RETURN']) == 1, 'need one acquisition and release')
    start, end = events['CLAIM'][0], events['RETURN'][0]
    for event in (start, end):
        require(len(event) >= 3 and event[0] == 'true' and math.isfinite(float(event[2]))
                and float(event[2]) > 0, 'unconfirmed filter transition')
    first, stop = int(start[1]), int(end[1])
    n = len(events['STEP'])
    require(n > 0 and stop == first + 6*n, 'missing physics intervals')
    for key in ('STEP', 'LOAD', 'OWNED'):
        require(len(events[key]) == n and all(r and int(r[0]) == first + 6*i
                for i, r in enumerate(events[key])), 'incomplete ' + key)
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

    # Crew samples precede the drain on the game thread. Receipt order can
    # prioritize an occupied volume. The published prefix limits each tick.
    require(events['CREW'], 'missing server ticks')
    prior, late = -1, False
    available = accepted = 0
    terrain = set()
    seen = set()
    cells = set()
    last = None
    for kind, row in journal:
        if kind != 'EDIT':
            if kind == 'CREW':
                require(len(row) >= 8, 'incomplete crew sample')
                tick, occupied, limit, done = (int(row[i]) for i in (0, 4, 6, 7))
                require(tick > prior and occupied == 0, 'repeated tick or obstructed pilot')
            else:
                # A first impact between drains need not have had a start-tick sample.
                require(len(row) == 3, 'incomplete end-tick sample')
                tick, limit, done = map(int, row)
                require(not late and (tick == prior or prior == -1), 'unexpected second drain')
            require(available <= limit <= issued and done == accepted, 'incorrect game thread counter')
            prior, late, available = tick, kind == 'DRAIN', limit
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
    return Result(issued - len(terrain), len(terrain), peak, *map(math.fsum, zip(*totals)))


if __name__ == '__main__':
    with open(sys.argv[1]) as source:
        result = audit(source)._asdict()
        if '--materials' in sys.argv[2:]:
            source.seek(0)
            hull, terrain, partial = materials(source)
            result.update(surveyed_hull=hull, surveyed_terrain=terrain, non_cubes=partial)
        print(json.dumps(result))
