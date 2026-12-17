"""Offline negative handoff check on two simultaneous unit-voxel occupancy snapshots.

Any penetration rules out a clean return to rigid contact with these shapes.
A static pass cannot establish that VS published the shapes, or predict future contacts.
"""
from collections import defaultdict
from itertools import product
import json
import math
from pathlib import Path


def dot(a, b):
    return sum(x * y for x, y in zip(a, b))


def cross(a, b):
    x, y, z = a
    i, j, k = b
    return y * k - z * j, z * i - x * k, x * j - y * i


def boxes(body):
    # Local coordinates denote voxel centres relative to the minimum occupied indices.
    p, pivot = body['position'], body['localPivot']
    x, y, z, w = body['rotation']
    if (len(p) != 3 or len(pivot) != 3 or not all(map(math.isfinite, [*p, *pivot, x, y, z, w]))
            or abs(math.hypot(x, y, z, w) - 1) > 1e-8):
        raise ValueError('invalid pose')
    axes = ((1 - 2*(y*y + z*z), 2*(x*y + z*w), 2*(x*z - y*w)),
            (2*(x*y - z*w), 1 - 2*(x*x + z*z), 2*(y*z + x*w)),
            (2*(x*z + y*w), 2*(y*z - x*w), 1 - 2*(x*x + y*y)))
    cells = set()
    for i, j, low, high in body['rows']:
        if low > high or high - low + 1 > body['cellCount'] - len(cells):
            raise ValueError('invalid occupancy span')
        for k in range(low, high + 1):
            if (i, j, k) in cells:
                raise ValueError('repeated voxel')
            cells.add((i, j, k))
    if not cells or len(cells) != body['cellCount']:
        raise ValueError('incomplete occupancy')
    centres = []
    for cell in cells:
        local = tuple(c - a for c, a in zip(cell, pivot))
        centres.append(tuple(pos + dot(row, local) for pos, row in zip(p, zip(*axes))))
    return axes, centres


def bucket(p):
    # Two unit cubes cannot overlap when their centres are farther than sqrt(3).
    return tuple(math.floor(v / 2) for v in p)


def penetration(bodies):
    left, right = bodies
    a, first = boxes(left)
    b, second = boxes(right)
    # All cells in one hull share a rotation. Project the two half-widths once per axis.
    projections = []
    for n in (*a, *b, *(cross(u, v) for u, v in product(a, b))):
        length = math.hypot(*n)
        if length > 1e-10:
            unit = tuple(q / length for q in n)
            projections.append((unit, sum(abs(dot(unit, axis)) for axis in (*a, *b)) / 2))
    grid = defaultdict(list)
    for centre in second:
        grid[bucket(centre)].append(centre)
    count, deepest = 0, 0.0
    for centre in first:
        i, j, k = bucket(centre)
        for dx, dy, dz in product((-1, 0, 1), repeat=3):
            for other in grid.get((i + dx, j + dy, k + dz), ()):
                if math.dist(centre, other) > math.sqrt(3):
                    continue
                delta = tuple(v - u for u, v in zip(centre, other))
                depth = min(span - abs(dot(unit, delta)) for unit, span in projections)
                if depth > 1e-8:
                    count += 1
                    deepest = max(deepest, depth)
    return count, deepest


if __name__ == '__main__':
    blocked = False
    for capture in json.loads(Path(__file__).with_name('clearance.json').read_text()):
        count, deepest = penetration(capture['bodies'])
        print(capture['run'], 'before callback', capture['preStep'], 'overlaps', count,
              'deepest pair in metres', deepest)
        blocked |= count > 0
    if blocked:
        raise SystemExit('FAIL surviving occupied cells overlap')
