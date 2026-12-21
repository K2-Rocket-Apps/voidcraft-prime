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


def before_turn(lines, turn):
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
    return stages


if __name__ == '__main__':
    import sys
    from hull_advance import measure
    folder = Path(sys.argv[1])
    lines = (folder / 'client.log').read_text().splitlines()
    print(verify(lines, (folder / 'logs/contact-frames.bin').read_bytes()))
    print('Before reversal', before_turn(lines, measure(lines).turn))
