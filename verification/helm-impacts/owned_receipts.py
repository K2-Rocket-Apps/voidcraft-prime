"""Audit one isolated two-hull flight with zero initial deformation."""

from dataclasses import asdict, dataclass
import json
import math
import re
import sys


@dataclass(frozen=True)
class Ledger:
    work: float
    removed: int
    partial: float
    surviving_cuts: int
    failures: int
    applied_at_last_load: int
    pending_at_last_load: int
    edit_ticks: int
    edit_span_ns: int


def require(ok, message):
    if not ok:
        raise ValueError(message)


@dataclass(frozen=True)
class Drain:
    failures: int
    applied_before_fault: int
    removed: int


def audit(lines):
    return _audit(lines, None)


def saved_losses(lines, saved):
    """Reconcile a pair's complete shipyard census, including deferred receipt output."""
    stock, lost = {}, set()
    counts = [0, 0]
    failures, edits, batches = [], [], []
    for line in lines:
        row = line.partition('VCERODE ')[2].split()
        if not row:
            continue
        if row[0] == 'STOCK':
            side, x, y, z = map(int, row[1:])
            require(side in (0, 1) and (x, y, z) not in stock, 'invalid stock identity')
            stock[x, y, z] = side
        elif row[0] == 'STEP':
            batches.append((int(row[1]), int(row[4])))
        elif row[0] == 'LOSS':
            step, index, side, x, y, z = map(int, row[1:])
            key = x, y, z
            require(index == len(failures) and key not in lost and stock.get(key) == side,
                    'invalid loss identity')
            failures.append((step, side))
            counts[side] += 1
            lost.add(key)
        elif row[0] == 'EDIT':
            _, index, a, b, cost, _, _ = map(int, row[1:])
            require(index == len(edits) and (a, b) in ((0, 1), (1, 0)) and cost > 0, 'invalid edit')
            edits.append(b)
    require(set(stock.values()) == {0, 1} and stock.keys() - lost == set(saved), 'incorrect saved cells')
    cursor = 0
    for step, end in batches:
        require(cursor <= end <= len(failures), 'invalid failure prefix')
        for i in range(cursor, end):
            require(i < len(edits) and failures[i] == (step, edits[i]), 'misattributed edit')
        cursor = end
    require(cursor == len(failures) == len(edits), 'unconfirmed failures')
    return tuple(counts)


def audit_drain(lines, saved_losses):
    """Confirm stale-stop delivery only. Counts come from the two independent saved hull censuses."""
    return _audit(lines, tuple(saved_losses))


def _audit(lines, saved_losses):
    lines = list(lines)
    deferred = any('VCERODE ECPU ' in row for row in lines)
    batched = 0
    if deferred:
        # The game thread prints per-cell observations on shutdown. Check
        # their original clocks against the server ticks and drain ranges.
        from contact_cost import summarize
        summarize(lines)
    stopped = None
    drained = False
    drain_tick = None
    ownership_step = None
    losses = [0, 0]
    claimed = released = False
    last = motion = cubes = loaded = None
    pauses, commands, bindings = set(), set(), []
    paused = False
    resumed = None
    motion_ack = 0
    failed = applied = removed = 0
    work = []
    edits = []
    partial = {}
    for line in lines:
        if 'VS PHYSICS THREAD CRASHED' in line and '[Physics thread/ERROR]' in line:
            raise ValueError('host physics thread stopped during flight')
        marker = re.search(r'\b(?:VCERODE (\w+)|MPART) ', line)
        if not marker:
            continue
        kind = marker[1] or 'MPART'
        v = line[marker.end():].split()
        if stopped is not None:
            # A physics fault freezes issuance. The server can still finish
            # its published prefix, then print the per-cell trace on exit.
            if deferred and kind == 'OWNED':
                # The filter stays in effect during the drain. Sampling
                # the binding is allowed, a new response is not.
                require(len(v) == 1 and int(v[0]) == ownership_step, 'invalid stopped binding')
                ownership_step += 6
                continue
            if deferred:
                require(kind in ('TICK', 'ECPU', 'EDIT')
                        or not drained and kind in ('BATCH', 'SIGNAL', 'DRAIN'), 'activity after stop')
            else:
                require(not drained and kind in ('EDIT', 'DRAIN'), 'activity after stop')
        if kind == 'OWNED':
            bindings.append(int(v[0]))
        elif kind in ('MAPPED', 'RESPONSE', 'PRECHECK', 'REVIEWED'):
            commands.add(int(v[0]))
        elif kind in ('MISSING', 'INVALID'):
            raise ValueError('invalid filter or reaction')
        elif kind in ('PAUSED', 'RESUME'):
            hold = kind == 'PAUSED'
            require(claimed and not released and motion is not None and resumed is None
                    and len(v) == (18 if hold else 4) and int(v[0]) == last + 6
                    and int(v[1]) == failed > 0 and applied <= int(v[2]) <= failed
                    and math.isfinite(float(v[3])) and float(v[3]) < 0, 'invalid stopped motion')
            applied = int(v[2])
            if hold:
                require(cubes == (motion, 0, failed, motion_ack) and work[-1] == 0
                        and set(v[4:10]) <= {'true', 'false'} and 'true' in v[4:6]
                        and all(math.isfinite(float(x)) for x in v[10:])
                        and min(map(float, v[-2:])) > 0, 'unproven pause')
                paused = True
                last = int(v[0])
                pauses.add(last)
            else:
                require(paused, 'unmatched resume')
                paused = False
                resumed = int(v[0])
            continue
        if kind == 'FAULT':
            require(saved_losses is not None and len(v) == 7 and v[0] == 'stale', 'solver fault')
            require(claimed and not released and last is not None and int(v[1]) == last + 6
                    and int(v[2]) == failed and applied <= int(v[3]) <= failed
                    and math.isfinite(float(v[4])) and set(v[5:]) <= {'true', 'false'}
                    and 'true' in v[5:], 'invalid stale sample')
            stopped = int(v[3])
            ownership_step = int(v[1])
        elif kind == 'DRAIN':
            confirmed = batched if deferred else len(edits)
            require(stopped is not None and len(v) == 2 and int(v[0]) == failed == confirmed
                    and failed > 0, 'incomplete drain')
            drain_tick = int(v[1])
            drained = True
        if kind == 'CLAIM':
            require(not claimed and v[0] == 'true', 'expected one successful claim')
            claimed = True
            first = int(v[1])
        elif kind == 'STEP':
            step, paid = int(v[0]), float(v[2])
            count, acknowledged = int(v[3]), int(v[4])
            require(claimed and not released and not paused and step == (first if last is None else last + 6),
                    'missing or unordered physics step')
            require(math.isfinite(paid) and paid >= 0, 'invalid work')
            require(0 <= failed <= count and applied <= acknowledged <= count, 'inconsistent counters')
            require(count == failed or paid > 0, 'unpaid failure')
            work.append(paid)
            if paid > 0:
                loaded = acknowledged
            last, failed, applied = step, count, acknowledged
            motion, motion_ack, resumed = step, acknowledged, None
        elif kind == 'CUBES':
            cubes = tuple(map(int, v))
            require(claimed and not released and len(cubes) == 4, 'invalid native geometry sample')
        elif kind == 'BATCH' and deferred:
            start, end, _ = map(int, v)
            require(claimed and not released and start == batched and end > start, 'late or missing batch')
            batched = end
        elif kind == 'EDIT':
            ns, index, a, b, cost, tick, elapsed = map(int, v)
            require(claimed and (not released or deferred) and index == len(edits), 'out of order edit')
            require((a, b) in ((1, 0), (0, 1)) and cost > 0 and elapsed >= 0, 'invalid edit')
            require(not edits or ns >= edits[-1][0] and tick >= edits[-1][1], 'clock reversal')
            edits.append((ns, tick))
            removed += cost
            losses[b] += 1
        elif kind == 'RETURN':
            require(claimed and last is not None and not released, 'unexpected release')
            gap = float(v[2])
            require(v[0] == 'true' and int(v[1]) == last + 6 and math.isfinite(gap) and gap > 0,
                    'unsafe release')
            # The server can apply the tail after the last physics sample. Require the
            # complete ordered edit stream before release, including any intervening tail.
            require(not paused and cubes == (motion, 0, failed, motion_ack), 'inconsistent final native geometry')
            if deferred:
                require(batched == applied == failed and failed > 0, 'unconfirmed shutdown receipts')
            else:
                require(len(edits) == failed and failed > 0, 'incomplete edits')
            released = True
        elif kind == 'MPART':
            key = tuple(map(int, v[:4]))
            value = float(v[4])
            require(released and key[0] in (0, 1) and key not in partial, 'invalid surviving cell')
            require(math.isfinite(value) and value > 0, 'invalid partial work')
            partial[key] = value
    if pauses:
        require(released and not paused and not pauses.intersection(commands)
                and bindings == list(range(first, last + 6, 6)), 'unconfirmed hold or response during pause')
    if saved_losses is not None:
        require(drained and loaded is not None and len(edits) == failed
                and drain_tick >= edits[-1][1] and saved_losses == tuple(losses), 'incomplete saved edits')
        return Drain(failed, stopped, removed)
    require(released and loaded is not None, 'incomplete impact or no release')
    require(len(edits) == failed, "missing edit observations")
    total = math.fsum(work)
    carried = math.fsum(partial.values())
    require(abs(total - removed - carried) <= .01, 'unreconciled material work')
    return Ledger(total, removed, carried, len(partial), failed, loaded, failed - loaded,
                  len({t for _, t in edits}), edits[-1][0] - edits[0][0])


if __name__ == '__main__':
    with open(sys.argv[1], encoding='utf-8') as capture:
        report = audit(capture)
    print(json.dumps(asdict(report), indent=2))
    if report.pending_at_last_load:
        sys.exit('World edits still pending when contact stopped doing work')
