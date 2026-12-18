"""Summarize timed full-ship server traces. Tick hooks exclude work between ticks.

EDIT lines can be printed after the flight. Use the original completion clock
and the assigned tick, never the position of an EDIT line in the text log.
"""
import json
import math
import sys
from typing import NamedTuple


class Tick(NamedTuple):
    number: int
    start: int
    elapsed: int
    cpu: int
    allocated: int
    applied: int
    issued: int


def percentiles(ns):
    values = sorted(value / 1e6 for value in ns)
    return {key: values[math.ceil(q * len(values)) - 1]
            for key, q in [('p50', .5), ('p95', .95), ('p99', .99), ('maximum', 1.)]}


def summarize(lines):
    ticks = {}
    edits = []
    prior = None
    for line in lines:
        fields = line.partition('VCERODE ')[2].split()
        if not fields:
            continue
        if fields[0] == 'TICK':
            if len(fields) != 8:
                raise ValueError('invalid tick')
            tick = Tick(*map(int, fields[1:]))
            if (min(tick[2:]) < 0 or tick.applied > tick.issued or prior and (
                    tick.number != prior.number + 1 or tick.start < prior.start + prior.elapsed
                    or tick.applied < prior.applied or tick.issued < prior.issued)):
                raise ValueError('missing or inconsistent tick')
            ticks[tick.number] = prior = tick
        elif fields[0] == 'EDIT':
            ns, index, a, b, work, number, elapsed = map(int, fields[1:])
            if (index != len(edits) or (a,b) not in ((0,1), (1,0)) or work <= 0 or elapsed < 0
                    or edits and (ns < edits[-1][0] or number < edits[-1][1])):
                raise ValueError('invalid receipt')
            edits.append((ns, number))
    if not edits or not ticks or prior.issued != len(edits) or prior.applied != len(edits):
        raise ValueError('incomplete delivery')
    for index, (ns, number) in enumerate(edits):
        # A signal can run after the end hook but before the next tick.
        tick, after = ticks.get(number), ticks.get(number+1)
        if (tick is None or ns < tick.start or after and ns > after.start
                or (ns <= tick.start + tick.elapsed and index >= tick.applied)
                or (ns > tick.start + tick.elapsed and index < tick.applied)):
            raise ValueError(f'edit outside recorded tick at {index}')
    first = min(edits[0][1], next(t.number for t in ticks.values() if t.issued))
    last = edits[-1][1]
    active = [ticks[k] for k in range(first, last + 1)]
    if last + 1 not in ticks:
        raise ValueError("missing tick after final delivery")
    return dict(ticks=len(active), edits=len(edits),
                wall_ms=percentiles(t.elapsed for t in active),
                start_interval_ms=percentiles(ticks[t.number+1].start - t.start for t in active),
                cpu_ms=percentiles(t.cpu for t in active),
                over_50ms=sum(t.elapsed > 50_000_000 for t in active),
                server_allocated_bytes=sum(t.allocated for t in active),
                delivery_span_ms=(edits[-1][0]-edits[0][0])/1e6)


if __name__ == '__main__':
    with open(sys.argv[1]) as stream:
        print(json.dumps(summarize(stream), indent=2))
