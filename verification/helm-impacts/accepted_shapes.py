"""Offline SAT check of accepted pair steps. Requires NumPy and SciPy.

Compare solver geometry to whole cubes at exactly the same end poses,
without extrapolation. This is independent of the client occupancy gate.
"""
import struct
from typing import NamedTuple

import numpy as np
from scipy.spatial import cKDTree
from scipy.spatial.transform import Rotation


class Measurement(NamedTuple):
    step: int
    changes: int
    losses: int
    depth: float
    cube_depth: float


HEADER = struct.Struct('>q20di')
CHANGE = struct.Struct('>4i7d')


def frames(data):
    offset = 0
    previous = None
    while offset < len(data):
        if len(data) - offset < HEADER.size:
            raise ValueError('truncated interval')
        step, *raw, count = HEADER.unpack_from(data, offset)
        if count < 0 or previous is not None and step != previous + 1:
            raise ValueError('skipped or repeated interval')
        poses = np.array(raw).reshape(2, 10)
        if not np.isfinite(poses).all() or np.any(abs(np.linalg.norm(poses[:, 6:], axis=1) - 1) > 1e-8):
            raise ValueError('invalid transform')
        offset += HEADER.size
        end = offset + count * CHANGE.size
        if end > len(data):
            raise ValueError('incomplete geometry')
        yield step, poses, list(CHANGE.iter_unpack(data[offset:end]))
        previous, offset = step, end
    if previous is None:
        raise ValueError('empty capture')


def penetration(a, b):
    p, axes, size = a
    q, other, widths = b
    # Every box is contained in its original unit cube. Use its actual
    # centre and the largest possible sum of circumscribed radii.
    near = cKDTree(p).sparse_distance_matrix(cKDTree(q), np.sqrt(3) + 1e-9, output_type='coo_matrix')
    i, j = near.row, near.col
    if not len(i):
        return 0.
    directions = np.vstack((axes, other, np.cross(axes[:, None], other).reshape(-1, 3)))
    n = np.linalg.norm(directions, axis=1)
    nonzero = n > 1e-10
    planes = (directions[nonzero] / n[nonzero, None]).T
    projected = size[i] @ abs(axes @ planes) + widths[j] @ abs(other @ planes)
    overlap = projected * .5 - abs((p[i] - q[j]) @ planes)
    return max(0., float(overlap.min(axis=1).max()))


def audit(lines, data):
    index, stock = {}, []
    for line in lines:
        if 'VCSHAPE ' not in line:
            continue
        row = line.partition('VCSHAPE ')[2].split()
        key = tuple(map(int, row[:4]))
        if len(row) != 10 or key[0] not in (0, 1) or key in index:
            raise ValueError('invalid survey')
        index[key] = len(stock)
        stock.append(list(map(float, row)))
    if not stock:
        raise ValueError('missing survey')
    survey = np.array(stock)
    groups = [survey[:, 0] == k for k in (0, 1)]
    centres = survey[:, 1:4] + .5
    lo, hi = survey[:, 4:7], survey[:, 7:]
    if not all(g.any() for g in groups) or not ((0 <= lo) & (lo < hi) & (hi <= 1)).all():
        raise ValueError('invalid survey bounds')
    widths, shifts = hi - lo, .5 * (hi + lo - 1)
    remaining = np.full(len(index), np.inf)
    for step, poses, changes in frames(data):
        seen = set()
        for side, x, y, z, value, *shape in changes:
            k = index.get((side, x, y, z))
            if (k is None or k in seen or not 0 <= value <= remaining[k] or remaining[k] == 0
                    or not np.isfinite([value, *shape]).all()):
                raise ValueError('invalid material update')
            seen.add(k)
            w, u = np.array(shape[:3]), np.array(shape[3:])
            if value and (np.any(w <= 0) or np.any(w + 2 * abs(u - shifts[k]) > widths[k] + 1e-9)):
                raise ValueError('survivor grew outside its prior box')
            remaining[k], widths[k], shifts[k] = value, w, u
        actual, cubes = [], []
        for group, pose in zip(groups, poses):
            live = group & (remaining > 0)
            axes = Rotation.from_quat(pose[6:]).as_matrix().T
            local = centres[live] - pose[3:6]
            actual.append(((local + shifts[live]) @ axes + pose[:3], axes, widths[live]))
            cubes.append((local @ axes + pose[:3], axes, np.ones_like(local)))
        yield Measurement(step, len(changes), int((remaining == 0).sum()),
                          penetration(*actual), penetration(*cubes))


if __name__ == '__main__':
    import sys
    from pathlib import Path
    samples = list(audit(Path(sys.argv[1]).read_text().splitlines(), Path(sys.argv[2]).read_bytes()))
    print(len(samples), 'accepted intervals')
    print('deepest actual', max(samples, key=lambda r: r.depth))
    print('deepest whole cubes', max(samples, key=lambda r: r.cube_depth))
    print('last', samples[-1])
    if any(r.depth > 1e-7 for r in samples):
        raise SystemExit('intersecting accepted shapes')
