"""Measure first compression in a single isolated, axial helm flight.

Track fixed model points through changes of survivor mass and orientation.
Advance is relative travel along the initial line of centres, not the depth
of a hole. Check saved losses and client_delivery separately.
"""
import json
import math
import sys
from typing import NamedTuple

from host_balance import rotate
import scheduled_loads


class Compression(NamedTuple):
    start: int
    turn: int
    closing: float
    failed: int
    applied: int
    advance: float  # Measured at the first outward sample.
    peak_advance: float
    failure_steps: int
    work: float


def _difference(a, b):
    return [x-y for x, y in zip(a, b, strict=True)]


def _point(pose, sample, initial, side):
    i, q = 3*side, 19+4*side
    rotation = sample[q:q+4]
    if abs(math.hypot(*rotation)-1) > 1e-8:
        raise ValueError('invalid orientation')
    shift = _difference(sample[1+i:4+i], initial[1+i:4+i])
    return _difference(pose[3+i:6+i], rotate(rotation, shift))


def measure(lines):
    fields = {'ACTIVE': 21, 'INPUT': 29, 'RESULT': 13, 'MOTION': 20}
    frame = {}
    local = step = initial = result = None
    claim = beginning = None
    failed = ack = failure_steps = 0
    work = peak = 0.
    opened = False
    for line in lines:
        if any(bad in line for bad in ('VCERODE FAULT', 'VCPAIR STALL', 'VCERODE MISSING', 'VCPAIR REJECTION',
                                      'PHYSICS THREAD CRASHED')):
            raise ValueError('aborted flight')
        if 'VCERODE CLAIM ' in line:
            fields_claim = line.partition('VCERODE CLAIM ')[2].split()
            if (claim is not None or len(fields_claim) != 3 or fields_claim[0] != 'true'
                    or fields_claim[2] != 'pair'):
                raise ValueError('expected one owned contact')
            if not opened or step != beginning or 'RESULT' in frame:
                raise ValueError('claim outside first callback')
            claim = int(fields_claim[1])
        row = (line.partition('VCPAIR ')[2] or line.partition('VCERODE ')[2]).split()
        if not row:
            continue
        name, values = row[0], row[1:]
        if name == 'LOCAL':
            current, tick = map(int, values)
            if opened or local is not None and (tick != local+1 or current <= step):
                raise ValueError('missing callback')
            if beginning is None:
                beginning = current
            step, local = current, tick
            opened = True
        elif name in fields:
            if not opened or (name == 'RESULT' and claim != beginning):
                raise ValueError('unowned or repeated result')
            v = list(map(float, values))
            if (len(v) != fields[name] or int(values[0]) != step or name in frame
                    or not all(map(math.isfinite, v))):
                raise ValueError('invalid ' + name)
            frame[name] = v
            if name != 'MOTION':
                continue
            if frame.keys() != fields.keys():
                raise ValueError('incomplete callback')
            sample, pose, paid = frame['INPUT'], frame['ACTIVE'], frame['RESULT']
            first, end, applied = paid[5:8]
            if (first != failed or end < first or not ack <= applied <= first or paid[1] < 0
                    or not math.isclose(paid[1], paid[2], abs_tol=.01, rel_tol=1e-9)
                    or end > first and paid[1] == 0
                    or not end.is_integer() or not applied.is_integer() or min(pose[1:3]) <= 0):
                raise ValueError('invalid work or receipt sequence')
            if initial is None and paid[1] > 0:
                if v[1] <= 0:
                    raise ValueError('work started on separation')
                initial, start, closing = sample, step, v[1]
                separation = _difference(pose[3:6], pose[6:9])
                distance = math.hypot(*separation)
                if distance <= 0:
                    raise ValueError('undefined approach axis')
                axis = [x/distance for x in separation]
            if initial is not None and result is None:
                offset = _difference(_point(pose, sample, initial, 0), _point(pose, sample, initial, 1))
                advance = distance - sum(a*b for a, b in zip(offset, axis))
                peak = max(peak, advance)
                if v[1] < 0:
                    result = Compression(start, step, closing, failed, min(int(applied), failed),
                                         advance, peak, failure_steps, work)
                else:
                    work += paid[1]
                    failure_steps += v[1] > 0 and end > first
            failed, ack = int(end), int(applied)
            frame.clear()
            opened = False
    if claim is None or claim != beginning or opened or result is None:
        raise ValueError('missing owned compression or turn')
    return result


def require_progress(result):
    if result.advance <= 0 or result.failure_steps < 2:
        raise ValueError('no progressive failure during closing')
    if result.applied != result.failed:
        raise ValueError(f'{result.failed-result.applied} edits still pending at first reversal')


def require_response(lines, ids):
    # Replay the native integration independently. A launch pad, third body or
    # another unrecorded load invalidates an isolated two-body measurement.
    comparisons = scheduled_loads.coupled(lines, ids)
    for row in comparisons:
        if not all(math.isfinite(x) and x <= 1e-6 for x in row[2:]):
            raise ValueError(f'unexplained motion at {row.step} on body {row.body}: {row}')
    return comparisons


if __name__ == '__main__':
    with open(sys.argv[1]) as source:
        lines = source.readlines()
        compression = measure(lines)
    print(json.dumps(compression._asdict()))
    require_progress(compression)
    require_response(lines, [1, 2])
