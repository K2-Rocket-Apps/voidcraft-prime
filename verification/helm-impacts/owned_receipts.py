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


def audit(lines):
    claimed = released = False
    last = cubes = loaded = None
    failed = applied = removed = 0
    work = []
    edits = []
    partial = {}
    for line in lines:
        marker = re.search(r'\b(?:VCERODE (\w+)|MPART) ', line)
        if not marker:
            continue
        kind = marker[1] or 'MPART'
        v = line[marker.end():].split()
        if kind == 'FAULT':
            raise ValueError('solver fault')
        if kind == 'CLAIM':
            require(not claimed and v[0] == 'true', 'expected one successful claim')
            claimed = True
            first = int(v[1])
        elif kind == 'STEP':
            step, paid = int(v[0]), float(v[2])
            count, acknowledged = int(v[3]), int(v[4])
            require(claimed and not released and step == (first if last is None else last + 6),
                    'missing or unordered physics step')
            require(math.isfinite(paid) and paid >= 0, 'invalid work')
            require(0 <= failed <= count and applied <= acknowledged <= count, 'inconsistent counters')
            require(count == failed or paid > 0, 'unpaid failure')
            work.append(paid)
            if paid > 0:
                loaded = acknowledged
            last, failed, applied = step, count, acknowledged
        elif kind == 'CUBES':
            cubes = tuple(map(int, v))
            require(claimed and not released and len(cubes) == 4, 'invalid native geometry sample')
        elif kind == 'EDIT':
            ns, index, a, b, cost, tick, elapsed = map(int, v)
            require(claimed and not released and index == len(edits), 'out of order edit')
            require((a, b) in ((1, 0), (0, 1)) and cost > 0 and elapsed >= 0, 'invalid edit')
            require(not edits or ns >= edits[-1][0] and tick >= edits[-1][1], 'clock reversal')
            edits.append((ns, tick))
            removed += cost
        elif kind == 'RETURN':
            require(claimed and last is not None and not released, 'unexpected release')
            gap = float(v[2])
            require(v[0] == 'true' and int(v[1]) == last + 6 and math.isfinite(gap) and gap > 0,
                    'unsafe release')
            # The server can apply the tail after the last physics sample. Require the
            # complete ordered edit stream before release, including any intervening tail.
            require(cubes == (last, 0, failed, applied), 'inconsistent final native geometry')
            require(len(edits) == failed and failed > 0, 'incomplete edits')
            released = True
        elif kind == 'MPART':
            key = tuple(map(int, v[:4]))
            value = float(v[4])
            require(released and key[0] in (0, 1) and key not in partial, 'invalid surviving cell')
            require(math.isfinite(value) and value > 0, 'invalid partial work')
            partial[key] = value
    require(released and loaded is not None, 'incomplete impact or no release')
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
