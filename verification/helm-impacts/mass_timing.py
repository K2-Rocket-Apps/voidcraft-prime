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
    for line in lines:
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
        elif tag == 'STEP':
            if len(values) != 26 or not all(math.isfinite(float(v)) for v in values):
                raise ValueError('invalid step')
            step, total, ack = map(int, (values[0], values[3], values[4]))
            work = float(values[2])
            host = list(map(float, values[9:11]))
            if min(host) <= 0 or work < 0 or not 0 <= ack <= total:
                raise ValueError('invalid observation')
            steps.append((step, total, ack, work, host))
    if not steps or weights.keys() != sides.keys() or set(sides.values()) != {0, 1}:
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
        if (step != prior + 6 or ack < applied or not count <= total <= len(losses)
                or any(s != step for s, _, _ in losses[count:total])):
            raise ValueError(f'loss history mismatch at {step}')
        for i in (0, 1):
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
