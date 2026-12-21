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


def mutation_cost(batches, receipts):
    # Each drain resets both timers. ECPU is cumulative inside one drain.
    # The BATCH wall clock also includes cleanup after the last edit.
    cursor = wall = 0
    cpu_steps, wall_steps = [], []
    for start, end, duration in batches:
        if start != cursor or not start < end <= len(receipts):
            raise ValueError('invalid drain range')
        cpu = elapsed = 0
        first, tick, initial, _ = receipts[start]
        for ns, number, wall_ns, used in receipts[start:end]:
            if (number != tick or wall_ns < elapsed or used < cpu or wall_ns > duration
                    or ns - wall_ns != first - initial):
                raise ValueError('inconsistent batch clock')
            cpu_steps.append(used - cpu)
            wall_steps.append(wall_ns - elapsed)
            cpu, elapsed = used, wall_ns
        cursor = end
        wall += duration
    if cursor != len(receipts):
        raise ValueError('missing batch')
    return dict(batches=len(batches), cpu_ms=sum(cpu_steps)/1e6, wall_ms=wall/1e6,
                per_cell_cpu_ms=percentiles(cpu_steps), per_cell_wall_ms=percentiles(wall_steps))


def summarize(lines):
    ticks = {}
    edits, batches, costs, durations = [], [], [], []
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
        elif fields[0] == 'ECPU':
            if len(fields) < 4 or int(fields[1]) != len(costs):
                raise ValueError('invalid CPU ordinal')
            costs.append(int(fields[2]))
        elif fields[0] == 'BATCH':
            batches.append(tuple(map(int, fields[1:])))
        elif fields[0] == 'EDIT':
            ns, index, a, b, work, number, elapsed = map(int, fields[1:])
            if (index != len(edits) or (a,b) not in ((0,1), (1,0)) or work <= 0 or elapsed < 0
                    or edits and (ns < edits[-1][0] or number < edits[-1][1])):
                raise ValueError('invalid receipt')
            edits.append((ns, number))
            durations.append(elapsed)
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
    if costs and len(costs) != len(edits):
        raise ValueError('missing CPU sample')
    mutation = mutation_cost(batches, [(ns, tick, durations[i], costs[i])
                                       for i, (ns, tick) in enumerate(edits)]) if costs else None
    return dict(mutation=mutation, ticks=len(active), edits=len(edits),
                wall_ms=percentiles(t.elapsed for t in active),
                start_interval_ms=percentiles(ticks[t.number+1].start - t.start for t in active),
                cpu_ms=percentiles(t.cpu for t in active),
                over_50ms=sum(t.elapsed > 50_000_000 for t in active),
                server_allocated_bytes=sum(t.allocated for t in active),
                delivery_span_ms=(edits[-1][0]-edits[0][0])/1e6)


def physics(lines, hz=60):
    """Pair solver and enclosing instrumented callback during positive contact work."""
    if not 0 < hz < math.inf:
        raise ValueError('invalid physics frequency')
    pending = None
    previous = intervals = 0
    loaded = []
    for line in lines:
        fields = line.partition('VCERODE ')[2].split()
        if not fields or fields[0] not in ('TIME', 'STEP'):
            continue
        if fields[0] == 'TIME':
            step, wall, cpu = map(int, fields[1:])
            if pending or step <= previous or wall <= 0 or cpu < 0:
                raise ValueError('invalid solver sample')
            pending = step, wall, cpu
            continue
        if not pending or len(fields) < 10 or int(fields[1]) != pending[0]:
            raise ValueError('unmatched solver sample')
        previous, wall, cpu = pending
        pending = None
        spent, callback = float(fields[3]), int(fields[9])
        if not 0 <= spent < math.inf or callback < wall:
            raise ValueError('invalid contact span')
        if spent > 0:
            loaded.append((previous, wall, cpu, callback))
        intervals += 1
    if pending or not loaded:
        raise ValueError('missing contact timing')
    return dict(intervals=intervals, loaded=len(loaded),
                loaded_solver_wall_ms=percentiles(r[1] for r in loaded),
                loaded_solver_cpu_ms=percentiles(r[2] for r in loaded),
                loaded_callback_ms=percentiles(r[3] for r in loaded),
                loaded_over_interval=sum(r[3] * hz > 1e9 for r in loaded),
                peak_step=max(loaded, key=lambda r: r[3])[0])


def terrain(lines, hz=60):
    """Fall timing. Pair counters stop advancing when the ground takes ownership."""
    if not 0 < hz < math.inf:
        raise ValueError('invalid physics frequency')
    ticks, loaded, edits = {}, [], []
    previous = issued = 0
    for line in lines:
        if 'VCERODE TICK ' in line:
            tick = Tick(*map(int, line.partition('VCERODE TICK ')[2].split()))
            if tick.number in ticks or tick.elapsed <= 0 or tick.cpu < 0:
                raise ValueError('invalid tick')
            ticks[tick.number] = tick
        elif 'LAND STEP ' in line:
            row = line.partition('LAND STEP ')[2].split()
            if len(row) != 16:
                raise ValueError('invalid terrain callback')
            step, cost, work = int(row[0]), int(row[15]), float(row[4])
            if step <= previous or cost <= 0 or not 0 <= work < math.inf or int(row[11]) < issued:
                raise ValueError('inconsistent callback')
            previous, issued = step, int(row[11])
            if work > 0:
                loaded.append((step, cost))
        elif 'LAND EDIT ' in line:
            row = line.partition('LAND EDIT ')[2].split()
            if len(row) != 8 or int(row[2]) != len(edits) or row[1] != '0':
                raise ValueError('invalid ground receipt')
            edits.append((int(row[0]), int(row[3])))
    if not loaded or not edits or len(edits) != issued:
        raise ValueError('incomplete fall')
    for number, ns in edits:
        tick = ticks.get(number)
        if tick is None or not tick.start <= ns <= tick.start + tick.elapsed:
            raise ValueError(f'ground receipt outside tick {number}')
    active = [ticks[n] for n in sorted({n for n, _ in edits})]
    return dict(ticks=len(active), edits=len(edits), loaded=len(loaded),
                wall_ms=percentiles(t.elapsed for t in active),
                cpu_ms=percentiles(t.cpu for t in active),
                over_50ms=sum(t.elapsed > 50_000_000 for t in active),
                loaded_callback_ms=percentiles(cost for _, cost in loaded),
                loaded_over_interval=sum(cost * hz > 1e9 for _, cost in loaded),
                peak_step=max(loaded, key=lambda r: r[1])[0])


def pair(lines, hz=60, stride=6):
    """Single pair, 60 Hz on a six-dimension host clock. TIME excludes the diagnostic overlap scan."""
    if not 0 < hz < math.inf or stride <= 0:
        raise ValueError('invalid pair clock')
    previous = pending = None
    callbacks, loaded, solve, cpu = [], [], [], []
    for line in lines:
        fields = line.partition('VCPAIR ')[2].split()
        if not fields:
            continue
        if fields[0] == 'TIME':
            step, wall, used = map(int, fields[1:])
            if pending or wall <= 0 or used < 0:
                raise ValueError('invalid pair timer')
            pending = step, wall, used
        elif fields[0] == 'RESULT':
            if len(fields) != 14:
                raise ValueError('invalid pair result')
            step, work, elapsed = int(fields[1]), float(fields[2]), int(fields[10])
            if (not math.isfinite(work) or work < 0 or elapsed <= 0
                    or previous is not None and step != previous + stride):
                raise ValueError('missing or invalid pair interval')
            if pending:
                stamp, wall, used = pending
                if stamp != step or wall > elapsed or len(solve) != len(callbacks):
                    raise ValueError('mismatched pair timer')
                solve.append(wall)
                if work > 0:
                    cpu.append(used)
            elif solve:
                raise ValueError('missing pair timer')
            if work > 0:
                loaded.append(len(callbacks))
            callbacks.append(elapsed)
            previous, pending = step, None
    if pending or not loaded:
        raise ValueError('incomplete pair timing')
    result = dict(intervals=len(callbacks), loaded=len(loaded),
                  instrumented_callback_ms=percentiles(callbacks),
                  loaded_callback_ms=percentiles(callbacks[i] for i in loaded),
                  loaded_callback_over_interval=sum(callbacks[i] * hz > 1e9 for i in loaded))
    if solve:
        result.update(solve_ms=percentiles(solve), loaded_cpu_ms=percentiles(cpu),
                      loaded_solve_ms=percentiles(solve[i] for i in loaded),
                      loaded_solve_over_interval=sum(solve[i] * hz > 1e9 for i in loaded))
    return result


if __name__ == '__main__':
    with open(sys.argv[1]) as stream:
        measure = {'--terrain': terrain, '--physics': physics, '--pair': pair}[sys.argv[2]] if len(sys.argv) > 2 else summarize
        report = measure(stream)
        print(json.dumps(report, indent=2))
