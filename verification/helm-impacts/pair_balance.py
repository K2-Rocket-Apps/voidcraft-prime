"""Reconcile isolated ship-pair model work with changes in measured velocity.

These traces use isotropic inertia and a 60 Hz host with twenty substeps.
DRIVE records the unmodified host velocities. INPUT includes .525 of the
expected drive, gravity and air change. Keep any further impulse separate.
"""
import csv
import math
import sys

from fall_balance import Interval, reconcile


def state(frame, side):
    sample, model = frame['DRIVE'], frame['INPUT']
    i = 1 + 3 * side
    # Adapt to the measured floor ledger, using the actual per-frame mass.
    a = [0.] * 27
    a[0] = sample[0]
    a[4:10] = sample[i:i+3] + sample[i+6:i+9]
    a[25] = frame['STEP'][9+side] if 'STEP' in frame else frame['OFFSET'][7+side]
    a[26] = model[27+side]
    if min(a[25:27]) <= 0:
        raise ValueError('invalid mass or inertia')
    return a


def audit(lines):
    sizes = {'DRIVE': 19, 'INPUT': 29, 'SPIN': 7, 'STEP': 26, 'OFFSET': 13}
    frames = {}
    for line in lines:
        fields = line.partition('VCERODE ')[2].split()
        if not fields or fields[0] not in sizes:
            continue
        name = fields[0]
        numbers = list(map(float, fields[1:]))
        if len(numbers) != sizes[name] or not all(map(math.isfinite, numbers)) or not numbers[0].is_integer():
            raise ValueError(f'invalid {name}')
        record = frames.setdefault(int(numbers[0]), {})
        if name in record:
            raise ValueError(f'duplicate {name}')
        record[name] = numbers
    ordered = list(frames)
    if len(ordered) < 2 or 'STEP' in frames[ordered[-1]]:
        raise ValueError('missing next measurement')
    rows = []
    for k, end in zip(ordered, ordered[1:]):
        frame, nxt = frames[k], frames[end]
        if end != k + 6 or not {'INPUT', 'DRIVE', 'SPIN', 'STEP'} <= frame.keys() or not {
                'INPUT', 'DRIVE'} <= nxt.keys() or not ('STEP' in nxt or 'OFFSET' in nxt):
            raise ValueError(f'incomplete interval {k}')
        step = frame['STEP']
        work = []
        for side in range(2):
            a, b = state(frame, side), state(nxt, side)
            i = 1 + 3 * side
            impulse = [(2 * side - 1) * j for j in step[-3:]]
            impulse.extend(a[26] * (frame['SPIN'][i+t] - frame['INPUT'][i+12+t]) for t in range(3))
            start = frame['INPUT'][i+6:i+9] + frame['INPUT'][i+12:i+15]
            model = -math.fsum(j * (start[t] + .5 * j / a[25+t//3]) for t, j in enumerate(impulse))
            work.append(model)
            external = [(v - a[4+t]) * a[25+t//3] / .525 for t, v in enumerate(start)]
            rows.append(reconcile(a, b, str(side+1), model, impulse, external))
        if step[2] < 0 or abs(math.fsum(work) - step[2]) > .01:
            raise ValueError(f'unbalanced contact work at {k}')
    return rows


if __name__ == '__main__':
    with open(sys.argv[1]) as source:
        rows = audit(source)
    out = csv.writer(sys.stdout)
    out.writerow(Interval._fields)
    out.writerows(rows)
