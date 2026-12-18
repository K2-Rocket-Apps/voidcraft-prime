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


def census(path):
    result = {}
    for row in Path(path).read_text().splitlines():
        xyz, value = row.split('=Block{', 1)
        p = tuple(map(int, xyz.split(',')))
        if p in result or len(p) != 3:
            raise ValueError("invalid census")
        result[p] = value.split('}')[0]
    return result


if __name__ == '__main__':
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
    occupied = set()
    observed = 1
    anchors = set()
    candidates = {}
    for line in lines:
        if 'HELMCHANGE ' in line:
            _, ship, old, new, edits = line.split('HELMCHANGE ')[1].strip().split(maxsplit=4)
            if ship != '1' or anchors:
                continue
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
                    occupied.discard(p)
                else:
                    occupied.add(p)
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
