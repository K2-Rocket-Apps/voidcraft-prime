"""Who builds what, and when: the ship's own blocks cut into pieces and dealt to the arms.

Stages are #829's: frame, hull, systems, finish. Every block lands in exactly one piece of one stage. Frame beams are
slim girders through the middle of hull cells, so the hull blocks placed later swallow them whole. Ship axes here:
+X port, +Y up, +Z bow. Nothing here knows about Blender.
"""
import json
import sys
from collections import Counter, defaultdict
from pathlib import Path

import timeline

SKIN = {'hull_plating', 'hull_plate', 'wall_panel', 'bulkhead_plating', 'light_strip', 'structural_rib',
        'viewport_panel', 'red_stained_glass', 'shroomlight', 'hull_slope', 'hull_slope_inverted', 'canopy_glass',
        'canopy_slope', 'pressure_door', 'drone_bay_leaf'}
BRIDGES, BIG_ARMS, SMALL_ARMS = 3, 6, 4
STEPS6 = ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1))


def plus(a, b):
    return a[0] + b[0], a[1] + b[1], a[2] + b[2]


def short(block):
    return block['id'].split(':')[1]


def patches(cells, longest=8, widest=5):
    """Cut a set of cells into flat axis-aligned rectangles, biggest first from the bottom up."""
    left, out = set(cells), []
    for seed in sorted(cells, key=lambda c: (c[1], abs(c[0]), c[2])):
        if seed not in left:
            continue
        best = [seed]
        for u, v in ((2, 0), (0, 2), (2, 1), (0, 1)):
            for first, second in ((longest, widest), (widest, longest)):
                row = [seed]
                for step in range(1, first):
                    c = list(seed)
                    c[u] += step
                    if tuple(c) not in left:
                        break
                    row.append(tuple(c))
                patch = list(row)
                for step in range(1, second):
                    line = []
                    for c in row:
                        c = list(c)
                        c[v] += step
                        line.append(tuple(c))
                    if not all(c in left for c in line):
                        break
                    patch += line
                if len(patch) > len(best):
                    best = patch
        out.append(best)
        left -= set(best)
    return out


def merged(groups, most):
    """Join the smallest groups to a touching neighbour until at most `most` are left."""
    groups = [set(g) for g in groups]
    while len(groups) > most:
        groups.sort(key=len)
        small = groups.pop(0)
        edge = {plus(c, s) for c in small for s in STEPS6}
        middle = [sum(c[i] for c in small) / len(small) for i in range(3)]

        def cost(g):
            far = sum((sum(c[i] for c in g) / len(g) - middle[i]) ** 2 for i in range(3))
            return (0 if edge & g else 400) + far + 2.0 * len(g)
        min(groups, key=cost).update(small)
    return groups


def beams(skin, most=30):
    """Girders: a keel and stringers along the ship, and ribs across her at regular stations."""
    def runs(cells, axis, least):
        found, seen = [], set()
        for c in sorted(cells):
            back = list(c)
            back[axis] -= 1
            if c in seen or tuple(back) in cells:
                continue
            run = [c]
            while True:
                n = list(run[-1])
                n[axis] += 1
                if tuple(n) not in cells:
                    break
                run.append(tuple(n))
            seen.update(run)
            if len(run) >= least:
                found.append((run[0], run[-1]))
        return found

    def rim(c):
        return any(plus(c, s) not in skin for s in STEPS6[:4])
    low, high = min(c[2] for c in skin), max(c[2] for c in skin)
    lines = {(0, 0), (0, 1), (5, 1), (-5, 1), (5, 5), (-5, 5), (13, 6), (-13, 6), (12, 5), (-12, 5)}
    along = [r for r in runs({c for c in skin if (c[0], c[1]) in lines}, 2, 6)]
    along = [(a, (a[0], a[1], min(b[2], a[2] + 15))) for a, b in along] + [
        ((a[0], a[1], a[2] + 15), b) for a, b in along if b[2] - a[2] > 18]
    across = []
    for z in range(low + 3, high, 5):
        ring = {c for c in skin if c[2] == z and rim(c)}
        across += runs(ring, 0, 4) + runs(ring, 1, 4)

    def size(r):
        return sum(r[1][i] - r[0][i] for i in range(3))
    across = sorted(across, key=size, reverse=True)[:max(0, most - len(along))]
    return sorted(along, key=lambda r: (r[0][1], abs(r[0][0]))) + sorted(
        across, key=lambda r: ((r[0][1] + r[1][1]) / 2, abs(r[0][2])))


def deal(pieces, stage, begin, end, arms, cycle_lead):
    """Give pieces to arms by where they sit, evenly, low ones first. An arm has one piece per cycle."""
    banks = arms // 2
    by_z = sorted(pieces, key=lambda p: p['middle'][2])
    lanes = defaultdict(list)
    for bank in range(banks):
        zone = by_z[bank * len(by_z) // banks:(bank + 1) * len(by_z) // banks]
        zone.sort(key=lambda p: p['middle'][0])
        half = len(zone) // 2
        lanes[bank * 2 + 1], lanes[bank * 2] = zone[:half], zone[half:]
    share = max(len(v) for v in lanes.values())
    # Arms start staggered so they never move as one; the last starter still has to finish inside the step.
    late = {arm: 0.3 * (arm % 2) + 0.13 * (arm // 2) for arm in lanes}
    cycle = (end - begin) / (share + max(late.values()))
    for arm, lane in lanes.items():
        lane.sort(key=lambda p: (p['middle'][1] // 1.5, abs(p['middle'][0])))
        for slot, p in enumerate(lane):
            start = begin + cycle * (slot + late[arm])
            p.update(stage=stage, arm=arm, pick=round(start, 3), fit=round(start + cycle * cycle_lead, 3),
                     free=round(start + cycle, 3))
    return cycle


def plan(blocks):
    at = {tuple(b['cell']): i for i, b in enumerate(blocks)}
    kind = {c: short(blocks[i]) for c, i in at.items()}
    skin = {c for c, k in kind.items() if k in SKIN}
    wires = {c for c, k in kind.items() if k == 'power_conduit'}
    gear = set(at) - skin - wires
    keel_gear = {c for c in gear if c[1] <= 1 and c not in skin}
    inside = gear - keel_gear
    roof = {c for c in skin for s in inside if c[0] == s[0] and c[2] == s[2] and c[1] > s[1]}
    hull = (skin - roof) | keel_gear | wires
    hull_cut = merged(patches(hull), 60)
    roof_cut = merged(patches(roof), 6)
    gear_cut = merged([[c] for c in inside], 20)

    def piece(cells):
        middle = [sum(c[i] for c in cells) / len(cells) for i in range(3)]
        top = max(c[1] for c in cells)
        grip = min((c for c in cells if c[1] == top), key=lambda c: (c[0] - middle[0]) ** 2 + (c[2] - middle[2]) ** 2)
        return {'blocks': sorted(at[c] for c in cells), 'middle': [round(v, 3) for v in middle],
                'grip': [grip[0], grip[1] + 0.5, grip[2]]}
    frame = [{'beam': [list(a), list(b)], 'blocks': [], 'middle': [(p + q) / 2 for p, q in zip(a, b)],
              'grip': [(p + q) / 2 + (0.28 if i == 1 else 0) for i, (p, q) in enumerate(zip(a, b))]}
             for a, b in beams(skin)]
    parts = {'frame': frame, 'hull': [piece(c) for c in hull_cut], 'systems': [piece(c) for c in gear_cut],
             'finish': [piece(c) for c in roof_cut]}
    s, e = timeline.START, timeline.END
    cycles = {'frame': deal(parts['frame'], 'frame', s['frame'], e['frame'], BIG_ARMS, 0.55),
              'hull': deal(parts['hull'], 'hull', s['plates'], e['plates'], BIG_ARMS, 0.55),
              'systems': deal(parts['systems'], 'systems', s['systems'], e['systems'] - 4.5, SMALL_ARMS, 0.55),
              'finish': deal(parts['finish'], 'finish', e['systems'] - 4.5, e['systems'], BIG_ARMS, 0.6)}
    return [p for group in parts.values() for p in group], cycles


def check(blocks, pieces, cycles):
    placed = Counter(i for p in pieces for i in p['blocks'])
    assert set(placed) == set(range(len(blocks))), 'a block is never placed'
    assert max(placed.values()) == 1, 'a block is placed twice'
    window = {'frame': ('frame', 'frame'), 'hull': ('plates', 'plates'), 'systems': ('systems', 'systems'),
              'finish': ('systems', 'systems')}
    busy = defaultdict(list)
    for p in pieces:
        a, b = window[p['stage']]
        assert timeline.START[a] <= p['pick'] < p['fit'] < p['free'] <= timeline.END[b] + 0.01, p
        busy[('small' if p['stage'] == 'systems' else 'big', p['arm'])].append((p['pick'], p['free']))
    for arm, spans in busy.items():
        spans.sort()
        assert all(a[1] <= b[0] + 0.002 for a, b in zip(spans, spans[1:])), f'{arm} has two pieces at once'
    for stage, cycle in cycles.items():
        mine = [p for p in pieces if p['stage'] == stage]
        sizes = sorted(len(p['blocks']) for p in mine)
        print(f"{stage:8} {len(mine):3} pieces {sum(sizes):5} blocks (most {sizes[-1]}) {cycle:.2f} s an arm cycle, "
              f"per arm {sorted(Counter(p['arm'] for p in mine).values())}")


if __name__ == '__main__':
    ship = json.loads(Path(sys.argv[1]).read_text(encoding='utf8'))
    found, pace = plan(ship['blocks'])
    check(ship['blocks'], found, pace)
    Path(sys.argv[2]).write_text(json.dumps({'cycles': pace, 'pieces': found}) + '\n', encoding='utf8', newline='\n')
