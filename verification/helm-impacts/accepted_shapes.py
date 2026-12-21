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


class ReleaseRisk(NamedTuple):
    step: int
    pairs: int
    below_one_mm: int
    both_at_least_half_m: int


def overlaps(a, b):
    p, axes, size = a
    q, other, widths = b
    # Every box is contained in its original unit cube. Use its actual
    # centre and the largest possible sum of circumscribed radii.
    near = cKDTree(p).sparse_distance_matrix(cKDTree(q), np.sqrt(3) + 1e-9, output_type='coo_matrix')
    i, j = near.row, near.col
    if not len(i):
        return i, j, np.empty(0)
    directions = np.vstack((axes, other, np.cross(axes[:, None], other).reshape(-1, 3)))
    n = np.linalg.norm(directions, axis=1)
    nonzero = n > 1e-10
    planes = (directions[nonzero] / n[nonzero, None]).T
    projected = size[i] @ abs(axes @ planes) + widths[j] @ abs(other @ planes)
    overlap = projected * .5 - abs((p[i] - q[j]) @ planes)
    return i, j, overlap.min(axis=1)


def penetration(a, b):
    return float(overlaps(a, b)[2].max(initial=0.))


def between(previous, current, actual):
    """Sample survivor motion along a chord and shortest rotation.

    A fixed model point, not the moving centre of mass, defines each chord.
    Use final survivors at both ends so a paid opening stays open. This is
    an additional diagnostic, not a reconstruction of native substeps.
    """
    if any(not len(group[0]) for group in actual):
        return
    old = Rotation.from_quat(previous[:, 6:])
    new = Rotation.from_quat(current[:, 6:])
    rotation = (new * old.inv()).as_rotvec()
    # Track the previous origins in the new frame, including mass rebasing.
    end = current[:, :3] + new.apply(previous[:, 3:6] - current[:, 3:6])
    movement = end - previous[:, :3]
    travel = np.linalg.norm(movement[1] - movement[0])
    local = []
    for side, (points, axes, widths) in enumerate(actual):
        offsets = (points - end[side]) @ axes.T
        radius = np.linalg.norm(abs(offsets) + .5 * widths, axis=1).max()
        travel += radius * np.linalg.norm(rotation[side])
        local.append(offsets)
    count = max(2, int(np.ceil(travel / .25)))
    if count > 4096:
        raise ValueError('discontinuous motion')
    for i in range(1, count):
        t = i / count
        basis = (Rotation.from_rotvec(t * rotation) * old).as_matrix().transpose(0, 2, 1)
        origin = previous[:, :3] + t * movement
        yield [(local[j] @ basis[j] + origin[j], basis[j], actual[j][2]) for j in (0, 1)]


def audit(lines, data, *, interpolate=False, path=None, handoff=None):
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
    previous = None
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
        depth = penetration(*actual)
        if path is not None and step in path:
            substeps = np.asarray(path[step])
            if (substeps.shape != (20, 2, 10) or not np.isfinite(substeps).all()
                    or np.any(abs(np.linalg.norm(substeps[:, :, 6:], axis=2) - 1) > 1e-8)):
                raise ValueError('invalid host reconstruction')
            end = substeps[-1]
            q = Rotation.from_quat(end[:, 6:])
            predicted = end[:, :3] + q.apply(poses[:, 3:6] - end[:, 3:6])
            turn = q.inv() * Rotation.from_quat(poses[:, 6:])
            if np.any(np.linalg.norm(predicted - poses[:, :3], axis=1) > 1e-5) or np.any(turn.magnitude() > 1e-7):
                raise ValueError('substeps disagree with observed endpoint')
            # Start with the accepted survivor shapes, so any intersection
            # remains even after crediting every opening paid this interval.
            sides = []
            for group in groups:
                live = group & (remaining > 0)
                sides.append((centres[live], shifts[live], widths[live]))
            for pair in substeps:
                shapes = []
                for (points, offsets, size), pose in zip(sides, pair):
                    axes = Rotation.from_quat(pose[6:]).as_matrix().T
                    shapes.append(((points - pose[3:6] + offsets) @ axes + pose[:3], axes, size))
                depth = max(depth, penetration(*shapes))
        if interpolate and previous is not None:
            for sample in between(previous, poses, actual):
                depth = max(depth, penetration(*sample))
        yield Measurement(step, len(changes), int((remaining == 0).sum()), depth, penetration(*cubes))
        previous = poses

    if handoff is not None:
        # Use the same row ordering for whole cells and their cut versions.
        # These bins describe the witness only. No material is forgiven.
        i, j, depth = overlaps(*cubes)
        smaller = np.minimum(actual[0][2][i].min(axis=1), actual[1][2][j].min(axis=1))
        thickness = smaller[depth > 1e-7]
        handoff(ReleaseRisk(step, len(thickness), int(sum(thickness < .001)), int(sum(thickness >= .5))))


if __name__ == '__main__':
    import sys
    from pathlib import Path
    lines = Path(sys.argv[1]).read_text().splitlines()
    data = Path(sys.argv[2]).read_bytes()
    args = sys.argv[3:]
    path = None
    if args[:1] == ['--classic']:
        if len(args) != 3:
            raise SystemExit('expected --classic LEFT_BODY RIGHT_BODY')
        from hull_advance import measure
        from scheduled_loads import classic_path
        compression = measure(lines)
        ticks = dict(tuple(map(int, line.partition('VCPAIR LOCAL ')[2].split()))
                     for line in lines if 'VCPAIR LOCAL ' in line)
        path = classic_path(lines, tuple(map(int, args[1:])), ticks[compression.start], ticks[compression.turn]-1)
        print(len(path)*20, 'reconstructed Classic compression substeps')
        args = ['--host']
    if set(args) - {'--host', '--interpolate'} or len(args) != len(set(args)):
        raise SystemExit('unexpected arguments')
    interpolate = '--interpolate' in args
    if '--host' in args:
        data = next_host(lines, data)
    samples = list(audit(lines, data, interpolate=interpolate, path=path, handoff=print if '--host' in args else None))
    print(len(samples), 'accepted intervals')
    if path and not path.keys() <= {s.step for s in samples}:
        raise SystemExit('missing reconstructed interval')
    label = 'including reconstructed compression' if path else 'including interpolated samples' if interpolate else 'actual'
    print('deepest', label, max(samples, key=lambda r: r.depth))
    print('deepest whole cubes', max(samples, key=lambda r: r.cube_depth))
    print('last', samples[-1])
    if any(r.depth > 1e-7 for r in samples):
        if interpolate or path:
            raise SystemExit('intersection in sampled path, inspect endpoints separately')
        raise SystemExit('intersecting accepted shapes')
