"""Measure the lag between paid failure, world removal and host mass updates.

STEP reports the native masses at the beginning of that solve and cumulative
receipts through the end. Acknowledgements are sampled on another thread and
may include edits from the same callback. Their mass is a separate observation.
"""
import csv
import math
import sys
from typing import NamedTuple


class Sample(NamedTuple):
    step: int
    side: int
    work: float
    host: float
    before: float
    after: float
    acknowledged: float
    excess: float


def audit(lines):
    weights, sides, failed, steps = {}, {}, set(), []
    losses = []
    # The paired driver publishes global callback IDs. The loss journal
    # advances only with the current dimension, even in a multi-world batch.
    local, active = {}, {}
    pending = masses = None
    for line in lines:
        pair = line.partition('VCPAIR ')[2].split()
        if pair[:1] == ['LOCAL']:
            step, tick = map(int, pair[1:])
            if (pending is not None or steps and not local or step <= 0 or tick <= 0
                    or local and (step <= next(reversed(local)) or tick != local[next(reversed(local))] + 1)):
                raise ValueError('missing or repeated pair clock')
            local[step] = tick
            pending = step
        elif pair[:1] == ['RESULT']:
            if len(pair) != 14 or int(pair[1]) != pending or masses is None or pending not in active:
                raise ValueError('incomplete pair mass sample')
            work = float(pair[2])
            first, total, ack = map(int, pair[6:9])
            if (not math.isfinite(work) or work < 0 or not 0 <= ack <= first <= total
                    or first != (steps[-1][1] if steps else 0) or work == 0 and first != total):
                raise ValueError('invalid pair receipts')
            steps.append((pending, total, ack, work, masses))
            pending = masses = None
        row = line.partition('VCERODE ')[2].split()
        if not row:
            continue
        tag, values = row[0], row[1:]
        if tag == 'MASS':
            if len(values) < 5:
                raise ValueError('short mass row')
            coord = tuple(map(int, values[:3]))
            kg = float(values[3])
            if coord in weights or not math.isfinite(kg) or kg <= 0:
                raise ValueError('invalid or duplicate mass')
            weights[coord] = kg
        elif tag == 'STOCK':
            side, x, y, z = map(int, values)
            if side not in (0, 1) or (x, y, z) in sides:
                raise ValueError('invalid inventory')
            sides[x, y, z] = side
        elif tag == 'LOSS':
            step, index, side, x, y, z = map(int, values)
            key = (x, y, z)
            if index != len(losses) or key in failed or sides.get(key) != side:
                raise ValueError('misidentified or repeated cell')
            losses.append((step, side, key))
            failed.add(key)
        elif tag == 'ACTIVE' and local:
            if len(values) != 21 or int(values[0]) != pending or pending in active:
                raise ValueError('stale or duplicate survivor mass')
            active[pending] = tuple(map(float, values[1:3]))
            if any(not math.isfinite(m) or m <= 0 for m in active[pending]):
                raise ValueError('invalid survivor mass')
        elif tag == 'EXTERNAL' and local:
            if len(values) != 9 or int(values[0]) != pending or masses is not None:
                raise ValueError('stale or duplicate pair mass')
            masses = list(map(float, values[1:3]))
            if any(not math.isfinite(m) or m <= 0 for m in masses):
                raise ValueError('invalid pair mass')
        elif tag == 'STEP':
            if local:
                raise ValueError('mixed observation formats')
            if len(values) != 26 or not all(math.isfinite(float(v)) for v in values):
                raise ValueError('invalid step')
            step, total, ack = map(int, (values[0], values[3], values[4]))
            work = float(values[2])
            host = list(map(float, values[9:11]))
            if min(host) <= 0 or work < 0 or not 0 <= ack <= total:
                raise ValueError('invalid observation')
            steps.append((step, total, ack, work, host))
    if pending is not None or not steps or weights.keys() != sides.keys() or set(sides.values()) != {0, 1}:
        raise ValueError('missing samples or incomplete inventory')
    initial = [math.fsum(weights[p] for p in sides if sides[p] == side) for side in (0, 1)]
    if any(abs(m - n) > 1e-3 for m, n in zip(initial, steps[0][-1])):
        raise ValueError('inventory disagrees with initial host mass')
    stock = [initial]
    for _, side, key in losses:
        next_mass = stock[-1].copy()
        next_mass[side] -= weights[key]
        stock.append(next_mass)
    samples = []
    prior = steps[0][0] - 6
    count = applied = 0
    for step, total, ack, work, host in steps:
        if ((not local and step != prior + 6) or ack < applied or not count <= total <= len(losses)
                or any(s != local.get(step, step) for s, _, _ in losses[count:total])):
            raise ValueError(f'loss history mismatch at {step}')
        for i in (0, 1):
            if local and not math.isclose(active[step][i], stock[count][i], rel_tol=1e-12, abs_tol=1e-3):
                raise ValueError(f'survivor mass differs from receipts at {step} side {i}')
            samples.append(Sample(step, i, work, host[i], stock[count][i], stock[total][i],
                                  stock[ack][i], host[i] - stock[count][i]))
        prior, count, applied = step, total, ack
    if count != len(losses):
        raise ValueError('unclaimed losses')
    return samples


if __name__ == '__main__':
    with open(sys.argv[1]) as source:
        rows = audit(source)
    out = csv.writer(sys.stdout)
    out.writerow(Sample._fields)
    out.writerows(rows)
