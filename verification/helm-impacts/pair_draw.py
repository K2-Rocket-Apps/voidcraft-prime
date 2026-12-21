"""Check both drawn survivor sets against paid server frames from the same flight."""
import struct
import zlib
from pathlib import Path

from accepted_shapes import frames

BOX = struct.Struct('>3i6d')


def submission(line):
    fields = line.partition('VCDRAW ')[2].split()
    # Historical traces without a pass can still be audited for shape identity.
    kind = fields.pop(0) if fields and fields[0] in ('MAIN', 'SECONDARY') else None
    return kind, tuple(map(int, fields))


def verify_release(lines):
    """For a single released survey, verify both native chunk lists resume after the last update."""
    pair = set()
    restored = set()
    released = False
    sent = received = None
    for line in lines:
        if 'VCDRAWREADY ' in line:
            pair = set(map(int, line.partition('VCDRAWREADY ')[2].split()))
        if 'VCERODE RETURN true ' in line:
            released = True
        if 'VCBATCH ' in line:
            if received is not None:
                raise ValueError('geometry sent after release')
            sent = int(line.partition('VCBATCH ')[2].split()[1])
        if 'VCUNMASK ' in line:
            if not released or received is not None:
                raise ValueError('early or duplicate release')
            received = int(line.partition('VCUNMASK ')[2])
            if received != sent:
                raise ValueError('missing final geometry')
        if received is not None and 'VCDRAW ' in line:
            raise ValueError('stale contact pose after release')
        if received is not None and 'VCNATIVE ' in line:
            ship, chunks = map(int, line.partition('VCNATIVE ')[2].split())
            if chunks > 0:
                restored.add(ship)
    if received is None or len(pair) != 2 or restored != pair:
        raise ValueError('missing native render handoff')
    return received


def verify(lines, data):
    stock = [{}, {}]
    draws = {}
    for line in lines:
        if 'VCSHAPE ' in line:
            row = line.partition('VCSHAPE ')[2].split()
            side, *key = map(int, row[:4])
            lo = list(map(float, row[4:7]))
            hi = list(map(float, row[7:]))
            stock[side][tuple(key)] = tuple(y - x for x, y in zip(lo, hi)) + tuple(
                (y + x - 1) / 2 for x, y in zip(lo, hi))
        if 'VCDRAW ' in line:
            _, (step, other, *counts) = submission(line)
            if step != other or draws and step < max(draws):
                raise ValueError('mixed or reversed steps')
            if draws.setdefault(step, counts) != counts:
                raise ValueError('same step drawn differently')
    if not draws or not all(stock):
        raise ValueError('missing pair presentation')
    first = last = None
    seen = set()
    for step, _, changes in frames(data):
        for side, x, y, z, remaining, *shape in changes:
            if remaining:
                stock[side][x, y, z] = shape
            else:
                del stock[side][x, y, z]
                if first is None:
                    first = step
                last = step
        if step in draws:
            expected = []
            for cells in stock:
                crc = 0
                for pos, box in sorted(cells.items()):
                    crc = zlib.crc32(BOX.pack(*pos, *box), crc)
                expected.extend([len(cells), crc])
            if expected != draws[step]:
                raise ValueError(f'step {step} expected {expected}, drew {draws[step]}')
            seen.add(step)
    if seen != draws.keys():
        raise ValueError('unpaid frame')
    if first is None or max(seen) < last:
        raise ValueError('missing progressive destruction')
    during = sorted(n for n in seen if first <= n <= last)
    # Pose changes and deformation alone do not prove successive removals.
    if len({(draws[n][0], draws[n][2]) for n in during}) < 2:
        raise ValueError('missing progressive destruction')
    return len(seen), during


def before_turn(lines, turn, failed):
    """Require successive losses in render submissions before host reversal.

    Only for the integrated log, after verify() has checked both survivor sets.
    The order of log writes cannot certify presentation time on the display.
    """
    original = sum('VCSHAPE ' in line for line in lines)
    stages = []
    previous = None
    reversed_motion = False
    for line in lines:
        if 'VCPAIR LOCAL ' in line:
            host, _ = map(int, line.partition('VCPAIR LOCAL ')[2].split())
            if host == turn:
                if reversed_motion:
                    raise ValueError('duplicate turn')
                reversed_motion = True
        if 'VCDRAW ' in line and not reversed_motion:
            kind, (step, _, left, _, right, _) = submission(line)
            if kind is None:
                raise ValueError('unknown render pass before reversal')
            if kind == 'SECONDARY':
                continue
            total = left + right
            if previous is None and total != original:
                raise ValueError('missing intact draw')
            if previous is not None and total < previous:
                stages.append(step)
            previous = total
    if not reversed_motion or len(stages) < 2:
        raise ValueError(f'insufficient draws before reversal at {turn}: {stages}')
    # Two early chips can precede a single jump over nearly the entire crush.
    # This is a minimum visual rejection criterion, never a block damage quota.
    visible = original - previous
    if not 0 < visible <= failed or 2 * visible <= failed:
        raise ValueError(f'main view submitted {visible} of {failed} compression losses before reversal')
    return stages


def verify_progression(lines, losses, failed):
    """For a verified flight, reject a majority bundled from multiple solver steps.

    Use only the compression prefix, even if the next submitted frame also
    contains later debris. A single physical event can itself be catastrophic.
    """
    from collections import deque
    pending = deque((step, n) for step, n in sorted(losses.items()) if n)
    remaining = failed
    for line in lines:
        if 'VCDRAW ' not in line:
            continue
        kind, (step, *_) = submission(line)
        if kind != 'MAIN':
            continue
        bundled = count = 0
        while remaining and pending and pending[0][0] <= step:
            _, n = pending.popleft()
            if not 0 < n <= remaining:
                raise ValueError('invalid compression boundary')
            count += 1
            bundled += n
            remaining -= n
        if count > 1 and 2 * bundled > failed:
            raise ValueError(f'main draw {step} combined {bundled} of {failed} losses from {count} steps')
    if remaining:
        raise ValueError('missing final compression draw')


def camera_gaps(lines, data):
    """Check submitted origins and report relative travel between main draws.

    Requires verify() on the same log for ordering and survivor counts.
    Camera alignment is a common rigid transform, so it must preserve the
    distance between origins. This cannot verify orientation or screen output.
    """
    import math
    from scipy.spatial.transform import Rotation
    poses = {step: pose for step, pose, _ in frames(data)}
    if not poses:
        raise ValueError("empty contact stream")
    first = next(iter(poses.values()))
    pending = []
    identities = previous = None
    gaps = []
    for line in lines:
        if 'VCCAMERA ' in line:
            step, ship, *values = line.partition('VCCAMERA ')[2].split()
            raw = list(map(float, values))
            if len(raw) != 6 or not all(map(math.isfinite, raw)):
                raise ValueError('invalid camera position')
            pending.append((int(step), int(ship), raw[:3], raw[3:]))
        if 'VCDRAW ' not in line:
            continue
        kind, (step, other, a, _, b, _) = submission(line)
        if kind is None or step != other or step not in poses or len(pending) != 2:
            raise ValueError('incomplete camera pair')
        left, right = pending
        pending = []
        if identities is None:
            identities = left[1], right[1]
        if identities != (left[1], right[1]) or left[1] == right[1]:
            raise ValueError('camera identity changed')
        pose = poses[step]
        for row, expected in zip((left, right), pose):
            if row[0] != step or math.dist(row[3], expected[:3]) > 1e-7:
                raise ValueError(f'stale position at {step}')
        if abs(math.dist(left[2], right[2]) - math.dist(left[3], right[3])) > 1e-7:
            raise ValueError(f'changed separation at {step}')
        if kind == 'SECONDARY':
            continue
        # Follow fixed points even when losing mass rebases either ship.
        points = pose[:, :3] + Rotation.from_quat(pose[:, 6:]).apply(first[:, 3:6] - pose[:, 3:6])
        relative = points[0] - points[1]
        if previous is not None:
            start, prior, count = previous
            gaps.append((start, step, math.dist(relative, prior), count - a - b))
        previous = step, relative, a + b
    if pending or not gaps:
        raise ValueError('incomplete camera sequence')
    return gaps


def stage_counts(lines, data):
    """Count distinct cumulative loss stages at solve, send and MAIN draw.

    Interpret with verify() on the same flight. Count only the first time a
    stage is seen at each boundary, including frames with only pose changes.
    """
    totals = {}
    count = 0
    for step, _, changes in frames(data):
        count += sum(change[4] == 0 for change in changes)
        totals[step] = count
    if not totals:
        raise ValueError('empty contact stream')
    expected = min(totals)
    sent, drawn = set(), set()
    for line in lines:
        if 'VCBATCH ' in line:
            start, end, _ = map(int, line.partition('VCBATCH ')[2].split())
            if start != expected or end < start or end not in totals:
                raise ValueError('invalid batch sequence')
            sent.add(end)
            expected = end + 1
        if 'VCDRAW ' in line:
            kind, (step, other, *_) = submission(line)
            if not kind or step != other or step not in sent:
                raise ValueError('draw without matching batch')
            if kind == 'MAIN':
                drawn.add(step)

    def stages(steps):
        return len({totals[i] for i in steps if totals[i]})

    return stages(totals), stages(sent), stages(drawn)


def wire_cost(lines, data):
    """Compare full and indexed payloads over exactly the observed send batches.

    Exclude the initial survey, network framing and compression. Accept unsent
    trailing steps on shutdown. No packet may mix the two formats in a flight.
    """
    changes = {step: rows for step, _, rows in frames(data)}
    if not changes:
        raise ValueError('empty contact stream')
    expected = min(changes)
    last = max(changes)
    full, indexed = [], []
    formats = {0, 1}
    for line in lines:
        if 'VCBATCH ' not in line:
            continue
        start, end, size = map(int, line.partition('VCBATCH ')[2].split())
        if start != expected or not start <= end <= last:
            raise ValueError('invalid batch sequence')
        expected = end + 1
        cells = {row[:4]: row[4:] for step in range(start, end + 1) for row in changes[step]}
        # 181 bytes for discriminator, step range, two poses and update count.
        full.append(181 + 68 * len(cells))
        fields = sum(struct.pack('>d', x) != struct.pack('>d', default)
                     for energy, *box in cells.values() if energy
                     for x, default in zip(box, (1., 1., 1., 0., 0., 0.)))
        indexed.append(181 + 4 * len(cells) + 8 * fields)
        formats &= {i for i, cost in enumerate((full[-1], indexed[-1])) if cost == size}
        if not formats:
            raise ValueError(f'wire size mismatch at {end}')
    if not full:
        raise ValueError('no batches')
    return sum(full), sum(indexed), max(full), max(indexed)


if __name__ == '__main__':
    import sys
    from hull_advance import measure
    folder = Path(sys.argv[1])
    lines = (folder / 'client.log').read_text().splitlines()
    data = (folder / "logs/contact-frames.bin").read_bytes()
    print(verify(lines, data))
    if any("VCERODE RETURN true " in line for line in lines):
        print("Restored native rendering after", verify_release(lines))
    if any("VCCAMERA " in s for s in lines):
        print("Draw gaps with removals", [gap for gap in camera_gaps(lines, data) if gap[3]])
    if any("VCBATCH " in s for s in lines):
        print("Loss stages (solve, send, main)", stage_counts(lines, data))
        print("Payload bytes (full, indexed, peak full, peak indexed)", wire_cost(lines, data))
    compression = measure(lines)
    print('Before reversal', before_turn(lines, compression.turn, compression.failed))
    losses = {step: sum(row[4] == 0 for row in rows) for step, _, rows in frames(data)}
    verify_progression(lines, losses, compression.failed)
