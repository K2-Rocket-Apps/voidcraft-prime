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


def next_host(lines, data):
    """Keep each paid delta but substitute the following native pose.

    The active input's quaternions are the unchanged host rotations in
    ShedMass.frame. Use the native centres and origins together. The final
    interval has no subsequent sample and cannot be certified here.
    """
    tags = {'VCERODE HOST ': 8, 'VCERODE INPUT ': 28, 'VCPAIR CENTERS ': 6}
    poses = {}
    step = stamp = None
    fields = {}
    for line in lines:
        if 'VCPAIR LOCAL ' in line:
            if fields:
                raise ValueError('incomplete host sample')
            stamp, step = map(int, line.partition('VCPAIR LOCAL ')[2].split())
            if step in poses:
                raise ValueError('duplicate host step')
            continue
        for tag, count in tags.items():
            if tag not in line:
                continue
            key, *raw = line.partition(tag)[2].split()
            if int(key) != stamp or tag in fields or len(raw) != count:
                raise ValueError('mismatched host field')
            fields[tag] = np.array(raw, dtype=float)
            if len(fields) == 3:
                poses[step] = np.column_stack((
                    fields['VCPAIR CENTERS '].reshape(2, 3),
                    fields['VCERODE HOST '][:6].reshape(2, 3),
                    fields['VCERODE INPUT '][18:26].reshape(2, 4)))
                fields.clear()
                stamp = None
            break
    capture = bytearray()
    intervals = list(frames(data))
    if fields or len(intervals) < 2 or set(poses) != {step for step, _, _ in intervals}:
        raise ValueError('missing or unexpected host interval')
    for step, _, changes in intervals[:-1]:
        capture.extend(HEADER.pack(step, *poses[step + 1].flat, len(changes)))
        for change in changes:
            capture.extend(CHANGE.pack(*change))
    return capture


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
    lines = Path(sys.argv[1]).read_text().splitlines()
    data = Path(sys.argv[2]).read_bytes()
    if sys.argv[3:] == ['--host']:
        data = next_host(lines, data)
    elif sys.argv[3:]:
        raise SystemExit('unexpected arguments')
    samples = list(audit(lines, data))
    print(len(samples), 'accepted intervals')
    print('deepest actual', max(samples, key=lambda r: r.depth))
    print('deepest whole cubes', max(samples, key=lambda r: r.cube_depth))
    print('last', samples[-1])
    if any(r.depth > 1e-7 for r in samples):
        raise SystemExit('intersecting accepted shapes')
