"""Reconstruct the upper hull just before its first landing in a two-ship helm recording."""
from collections import Counter
from pathlib import Path
import re
import sys


def island(seed, occupied):
    if seed not in occupied:
        raise ValueError("missing seed")
    seen = {seed}
    todo = [seed]
    while todo:
        p = todo.pop()
        for axis in range(3):
            for step in (-1, 1):
                q = list(p)
                q[axis] += step
                neighbor = tuple(q)
                if neighbor in occupied and neighbor not in seen:
                    seen.add(neighbor)
                    todo.append(neighbor)
    return seen


def reconstruct(hull, saved, lines):
    """Require a clean arena, upper ship 1, ship damage followed by ground damage only."""
    trace = None
    episodes = Counter()
    ground = set()
    pending = None
    total = commits = 0
    for line in lines:
        if 'HELMTRACE ' in line:
            trace = re.search(r'cellsA=(\d+) cellsB=\d+ .*?ground crash #651: committed=(\d+) '
                              r'joules=(\d+) cells=(\d+)', line)
        elif 'HELMBALANCE ' in line:
            episode, _, _, ship, other = line.split('HELMBALANCE ')[1].split()[:5]
            if other == 'ground':
                if ship != '1':
                    raise ValueError("another body hit ground")
                episodes.setdefault(episode, 0)
        elif 'HELMFRONT ' in line:
            match = re.search(r'HELMFRONT (\S+) \S+ Joules\[value=(\d+)\]', line)
            if not match or pending or match[1] not in episodes:
                raise ValueError("unmatched ground front")
            pending = (match[1], int(match[2]))
            for xyz in re.findall(r'cell\(([^)]+)\):[^:]+:true', line):
                p = tuple(map(int, xyz.split(',')))
                if p in ground:
                    raise ValueError("duplicate opening")
                ground.add(p)
        elif 'HELMPAID ' in line:
            episode, ordinal, _, work, other, status = line.split('HELMPAID ')[1].split()[:6]
            if episode in episodes:
                if (pending != (episode, int(work)) or int(ordinal) != episodes[episode] + 1
                        or int(other) != 0 or status != 'COMMITTED' or int(work) <= 0):
                    raise ValueError("ground front and receipt differ")
                pending = None
                total += int(work)
                commits += 1
                episodes[episode] += 1
    if not trace or pending or not episodes or not ground:
        raise ValueError("need complete ground episodes")
    ship_count, slices, joules, cells = map(int, trace.groups())
    if (commits, total, len(ground)) != (slices, joules, cells):
        raise ValueError("ground totals differ")
    removed = {p for p, material in hull.items() if saved.get(p) != material}
    if len(removed) != ship_count + cells or not ground <= removed:
        raise ValueError("saved removals differ from receipts")
    if any(saved.get(p) not in (None, 'voidcraft:breach_field') for p in removed):
        raise ValueError("unexpected replacement")
    at_landing = (hull.keys() - removed) | ground
    return Counter(len(island(p, at_landing)) for p in ground)


def census_states(path):
    result = {}
    for row in Path(path).read_text().splitlines():
        xyz, value = row.split('=Block{', 1)
        p = tuple(map(int, xyz.split(',')))
        if p in result or len(p) != 3:
            raise ValueError("invalid census")
        name, properties = value.split('}', 1)
        result[p] = name, properties
    return result


def census(path):
    return {p: state[0] for p, state in census_states(path).items()}


def _plate(line, hulls):
    # VsTestShipFixture assembles the stone plate before the first adapter fit.
    match = re.search(r'\[SPAWN\].*?=ship#(\d+), plate centre cell\(([^)]+)\)', line)
    if not match or match[1] not in hulls:
        return
    hull = hulls[match[1]]
    if hull:
        raise ValueError('duplicate or late assembly')
    x, y, z = map(int, match[2].split(','))
    hull.update({(x + dx, y, z + dz): 'minecraft:stone'
                 for dx in range(-3, 4) for dz in range(-3, 4)})


def _apply_edit(hull, observed, old, new, edits):
    if int(old) != observed or int(new) not in (observed, observed + 1):
        raise ValueError('missing or reordered hull revision')
    observed = int(new)
    if not edits.endswith(']]'):
        raise ValueError('incomplete mutation record')
    matches = re.findall(r'(Set|Remove)Block\[cell=cell\(([^)]+)\)(?:, type=([^,\]]+))?', edits)
    if not matches or len(matches) != edits.count('Block[cell='):
        raise ValueError('unrecognized mutation')
    for operation, xyz, material in matches:
        p = tuple(map(int, xyz.split(',')))
        if len(p) != 3 or operation == 'Set' and not material:
            raise ValueError('incomplete hull change')
        if operation == 'Remove' or material in ('voidcraft:breach_field', 'minecraft:air'):
            hull.pop(p, None)
        else:
            hull[p] = material
    return observed


def check_save(lines, saved):
    """Verify the permanent cells of a two-ship stock flight against its final shipyard census."""
    hulls = {'1': {}, '2': {}}
    generations = {'1': 1, '2': 1}
    for line in lines:
        _plate(line, hulls)
        if 'HELMCHANGE ' not in line:
            continue
        _, ship, old, new, edits = line.split('HELMCHANGE ')[1].strip().split(maxsplit=4)
        if ship not in hulls:
            raise ValueError('unexpected ship')
        generations[ship] = _apply_edit(hulls[ship], generations[ship], old, new, edits)
    if 1 in generations.values() or hulls['1'].keys() & hulls['2'].keys():
        raise ValueError('missing or overlapping stock placements')
    expected = {**hulls['1'], **hulls['2']}
    solid = {p: t for p, t in saved.items() if t != 'voidcraft:breach_field'}
    if expected != solid:
        missing = expected.keys() - solid.keys()
        extra = solid.keys() - expected.keys()
        changed = {p for p in solid.keys() & expected.keys() if solid[p] != expected[p]}
        raise ValueError(f'saved hull mismatch: {len(missing)} missing, {len(extra)} unexpected, '
                         f'{len(changed)} changed')


if __name__ == '__main__':
    if sys.argv[1] == '--check-save':
        with open(sys.argv[3]) as trace:
            check_save(trace, census(sys.argv[2]))
        print('Permanent shipyard blocks match both recorded hulls')
        sys.exit(0)
    baseline, after, trace_file, seed = sys.argv[1:]
    before = census(baseline)
    saved = census(after)
    if saved.keys() - before.keys():
        raise ValueError("new construction in arena")
    upper = island(tuple(map(int, seed.split(','))), before)
    with open(trace_file) as rows:
        counts = reconstruct({p: before[p] for p in upper}, saved, rows)
    print("original hull size", len(upper), "component size -> ground openings", dict(counts))


def landing_support(lines, step, revision):
    """Match the upper body's recorded landing to its pre-write six-face support."""
    hull = {}
    observed = 1
    anchors = set()
    candidates = {}
    for line in lines:
        _plate(line, {'1': hull})
        if 'HELMCHANGE ' in line:
            _, ship, old, new, edits = line.split('HELMCHANGE ')[1].strip().split(maxsplit=4)
            if ship != '1' or anchors:
                continue
            observed = _apply_edit(hull, observed, old, new, edits)
        elif f'HELMSIDE {step} ' in line:
            # Older experimental recordings named the cell on a separate candidate line.
            match = re.search(r'cell\(([^)]+)\).*?(WorldPoint\[[^]]+\])', line)
            if match:
                candidates.setdefault(match[2], set()).add(match[1])
        elif f'HELMHIT {step} MEASURED ' in line and ' bodies=1/ground ' in line.rstrip() + ' ':
            anchor = re.search(r' anchor=cell\(([^)]+)\)', line)
            point = re.search(r'WorldPoint\[[^]]+\]', line)
            possible = candidates.get(point[0], set()) if point else set()
            if not anchor and len(possible) != 1:
                raise ValueError('missing or ambiguous anchor')
            xyz = anchor[1] if anchor else next(iter(possible))
            anchors.add(tuple(map(int, xyz.split(','))))
    occupied = set(hull)
    if observed != int(revision):
        raise ValueError('unverified support revision')
    if not anchors or not anchors <= occupied:
        raise ValueError('missing occupied anchor')
    # Match ADR-0181's largest-component rule and deterministic tie break.
    remaining = occupied.copy()
    largest = set()
    while remaining:
        component = island(next(iter(remaining)), remaining)
        remaining.difference_update(component)
        if len(component) > len(largest) or len(component) == len(largest) and min(component) < min(largest):
            largest = component
    if not anchors & largest:
        raise ValueError(f'disconnected contact only, main hull has {len(largest)} of {len(occupied)} cells')
