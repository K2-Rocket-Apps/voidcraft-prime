"""Test occupied full blocks at the two client render transforms on each sampled tick.

This is an independent counterexample search. A tick is not a submitted
mesh, and a clear sample does not certify the trajectory between ticks.
Coordinates and masks refer to the Endeavour flight probe only.
"""
import base64
import math
from pathlib import Path
import sys
from typing import NamedTuple

from client_delivery import position


class Contact(NamedTuple):
    tick: int
    pairs: int
    depth: float


def dot(a, b):
    return a[0]*b[0] + a[1]*b[1] + a[2]*b[2]


def cross(a, b):
    x, y, z = a
    u, v, w = b
    return y*w-z*v, z*u-x*w, x*v-y*u


def basis(row):
    axes = row[3:6], row[6:9], row[9:12]
    if (len(row) != 12 or not all(map(math.isfinite, row))
            or any(abs(dot(a, b)-(i == j)) > 1e-7 for i, a in enumerate(axes) for j, b in enumerate(axes))
            or dot(cross(*axes[:2]), axes[2]) < .999999):
        raise ValueError('missing or non-rigid pose')
    return row[:3], axes


def cells(mask):
    while mask:
        low = mask & -mask
        x, r = divmod(low.bit_length()-1, 480)
        yield x, *divmod(r, 48)
        mask ^= low


def overlap(tick, pose, left, right):
    # Work in the right lattice. Use the six face normals and nine edge
    # cross products. Every candidate has the same orientation and radii.
    pa, a = basis(pose[:12])
    pb, b = basis(pose[12:])
    offset = [x-y for x, y in zip(pa, pb)]
    transform = [(dot(axis, offset), *(dot(axis, d) for d in a)) for axis in b]
    planes = []
    for axis in (*b, *a, *(cross(u, v) for u in a for v in b)):
        length = math.hypot(*axis)
        if length < 1e-10:
            continue
        normal = tuple(dot(axis, d)/length for d in b)
        radius = sum(abs(dot(axis, d)) for d in a+b) / (2*length)
        planes.append((*normal, radius))
    rx, ry, rz = (row[3] for row in planes[:3])
    targets = set(cells(right))
    count = 0
    peak = 0.
    for i, j, k in cells(left):
        x, y, z = (p+i*u+j*v+k*w for p, u, v, w in transform)
        if x < -rx or x > 26+rx or y < -ry or y > 9+ry or z < -rz or z > 47+rz:
            continue
        for cx in range(math.ceil(x-rx), math.floor(x+rx)+1):
            for cy in range(math.ceil(y-ry), math.floor(y+ry)+1):
                for cz in range(math.ceil(z-rz), math.floor(z+rz)+1):
                    if (cx, cy, cz) not in targets:
                        continue
                    dx, dy, dz = x-cx, y-cy, z-cz
                    depth = math.inf
                    for u, v, w, radius in planes:
                        depth = min(depth, radius-abs(dx*u+dy*v+dz*w))
                        if depth <= 1e-7:
                            break
                    else:
                        count += 1
                        peak = max(depth, peak)
    return Contact(tick, count, peak)


def measure(lines, left, right, solid=None):
    previous = left, right
    full = solid if solid is not None else previous
    ticks = []
    pending = None
    cache = {}
    for line in lines:
        if 'HELMPOSE ' in line:
            key, *raw = line.partition('HELMPOSE ')[2].split()
            if pending is not None or len(raw) != 24:
                raise ValueError('unmatched render pose')
            pending = int(key), tuple(map(float, raw))
        if 'HELMHULL ' not in line:
            continue
        key, speed, a, b = line.partition('HELMHULL ')[2].split()
        tick = int(key)
        if (pending is None or tick != pending[0] or ticks and tick != ticks[-1].tick + 1
                or not math.isfinite(float(speed))):
            raise ValueError('incomplete render history')
        masks = tuple(int.from_bytes(base64.b64decode(s, validate=True), 'little') for s in (a, b))
        if (not ticks and masks != previous or any(m & ~prev for m, prev in zip(masks, previous))):
            raise ValueError('changed stock or unknown occupied cell')
        args = pending[1], masks[0] & full[0], masks[1] & full[1]
        if args not in cache:
            cache[args] = overlap(tick, *args)
        ticks.append(cache[args]._replace(tick=tick))
        previous = masks
        pending = None
    if not ticks or pending is not None:
        raise ValueError('missing client samples')
    return ticks


def require_clear(samples):
    if not samples:
        raise ValueError('no render evidence')
    for tick, pairs, depth in samples:
        if pairs:
            raise ValueError(f'tick {tick}: {pairs} overlapping full-block pairs, peak {depth:.6f} m')


def flight(lines, *, survivors_only=False):
    """Optionally test the last known stock at every pose to isolate persistent clipping.

    This counterfactual can disprove a delivery-only explanation. Always apply
    the acceptance check to the real sequence, including cells still in flight.
    """
    stock, solid = [0, 0], [0, 0]
    for line in lines:
        if 'VCSHAPE ' not in line:
            continue
        row = line.partition('VCSHAPE ')[2].split()
        side, x, y, z = map(int, row[:4])
        bit = 1 << (position(side, x, y, z) % 12960)
        if stock[side] & bit:
            raise ValueError('duplicate stock')
        stock[side] |= bit
        bounds = list(map(float, row[4:]))
        if len(bounds) != 6 or not all(0 <= lo < hi <= 1 for lo, hi in zip(bounds, bounds[3:])):
            raise ValueError('invalid shape')
        if bounds == [0, 0, 0, 1, 1, 1]:
            solid[side] |= bit
    if any(mask.bit_count() != 2436 for mask in stock) or not all(solid):
        raise ValueError('incomplete Endeavour survey')
    if survivors_only:
        last = next((line for line in reversed(lines) if 'HELMHULL ' in line), None)
        if last is None:
            raise ValueError('missing client samples')
        for i, mask in enumerate(last.split()[-2:]):
            solid[i] &= int.from_bytes(base64.b64decode(mask, validate=True), 'little')
    return measure(lines, *stock, solid)


if __name__ == '__main__':
    rows = flight(Path(sys.argv[1]).read_text().splitlines())
    print(len(rows), 'samples,', sum(r.pairs > 0 for r in rows), 'with overlap')
    print('most pairs', max(rows, key=lambda r: r.pairs))
    print('deepest', max(rows, key=lambda r: r.depth))
    require_clear(rows)
