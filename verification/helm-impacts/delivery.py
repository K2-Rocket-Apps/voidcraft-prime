"""Report paid failure versus observed server edits for the first compression.

Use on a single isolated pair test. The physics callback reads a monotone
prefix of the server queue. Console output from the two threads can arrive
out of order. Client presentation still needs a separate observation.
"""
import json
import math
import sys
from typing import NamedTuple


class Progress(NamedTuple):
    first_outward: int
    compressed: int
    at_turn: int
    pending: int
    peak_pending: int
    total: int
    compression_span_ns: int
    longest_batch_ns: int


def measure(lines):
    claimed = False
    step = None
    total = applied = peak = 0
    edits = []
    turn = None
    longest = 0
    prior_tick = -1
    for line in lines:
        values = line.partition('VCERODE ')[2].split()
        if not values:
            continue
        name, v = values[0], values[1:]
        if name == 'CLAIM':
            if claimed or len(v) < 2 or v[0] != 'true':
                raise ValueError('expected a single successful claim')
            claimed = True
        elif name == 'FAULT':
            raise ValueError('aborted contact')
        elif name == 'STEP':
            if not claimed or len(v) < 9 or not all(math.isfinite(float(x)) for x in v):
                raise ValueError('invalid motion sample')
            k, count, ack = map(int, (v[0], v[3], v[4]))
            if (step is not None and k != step + 6 or count < total
                    or not applied <= ack <= count or float(v[2]) < 0):
                raise ValueError('invalid sequence')
            if turn is None and total and float(v[1]) < 0:
                turn = k, total, min(ack, total)
            step, total, applied = k, count, ack
            peak = max(peak, total - applied)
        elif name == 'EDIT':
            ns, index, a, b, cost, tick, elapsed = map(int, v)
            if (not claimed or index != len(edits) or tick < prior_tick or elapsed < 0
                    or edits and ns < edits[-1] or (a,b) not in ((0,1), (1,0)) or cost <= 0):
                raise ValueError('invalid edit')
            edits.append(ns)
            prior_tick = tick
            longest = max(longest, elapsed)
    if not turn or len(edits) != total:
        raise ValueError('missing reversal or incomplete delivery')
    k, compressed, at_turn = turn
    return Progress(k, compressed, at_turn, compressed-at_turn, peak, total,
                    edits[compressed-1] - edits[0], longest)


def require_delivery(progress):
    if progress.pending:
        raise ValueError(f'{progress.pending} pending server edits at the first outward step')


if __name__ == '__main__':
    with open(sys.argv[1]) as source:
        result = measure(source)
    print(json.dumps(result._asdict()))
    require_delivery(result)
