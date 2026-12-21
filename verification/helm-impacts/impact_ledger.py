"""Reconcile one uninterrupted disposable helm run. Response bounds are never damage grants."""
import collections
import json
import math
import re
import sys


RELEASES = {'GATE_OFF', 'EPISODE_CAP', 'BACKPRESSURE', 'REFUSED', 'CANCELLED',
            'EXPIRED', 'DORMANT_EXPIRED', 'RESPONSE_LIMIT', 'RESISTED'}


def audit(lines):
    energy = {}
    books = {}
    fronts = collections.defaultdict(list)
    suppressed = collections.defaultdict(dict)
    slices = collections.defaultdict(dict)
    for line in lines:
        if 'HELMENERGY ' in line:
            step, ship, *fields = line.split('HELMENERGY ')[1].split()
            pre, post, spin0, spin1, external = map(float, fields[:5])
            drop = pre - post + spin0 - spin1 + external
            key = step, ship
            stable = len(set(fields[5:8])) == 1 and int(fields[5]) > 0 and fields[9] == fields[10]
            energy[key] = drop if stable and math.isfinite(drop) and key not in energy else None
        if 'HELMBALANCE ' in line:
            key, step, tick, a, b, *fields = line.split('HELMBALANCE ')[1].split(maxsplit=10)
            generated, pending, reserved, consumed, released = map(int, fields[:5])
            raw = fields[5].strip()
            entries = re.findall(r'([A-Z_]+)=(\d+)', raw)
            reasons = {k: int(v) for k, v in entries}
            if (not re.fullmatch(r'\{(?:[A-Z_]+=[1-9]\d*(?:, [A-Z_]+=[1-9]\d*)*)?\}', raw)
                    or len(entries) != len(reasons) or not reasons.keys() <= RELEASES
                    or min(pending, reserved, consumed, released) < 0 or released != sum(reasons.values())
                    or generated != pending + reserved + consumed + released):
                raise ValueError(f'{key} balance mismatch at {tick}')
            source = step, a, b
            first, prior = books.get(key, (int(tick), {'source': source}))
            if (prior['source'] != source or prior.get('consumed', 0) > consumed
                    or prior.get('generated', 0) > generated
                    or any(reasons.get(k, 0) < v for k, v in prior.get('reasons', {}).items())):
                raise ValueError(f'{key} inconsistent history')
            books[key] = first, dict(source=source, episode=key, generated=generated, pending=pending,
                                     reserved=reserved, consumed=consumed, released=released, reasons=reasons)
        if 'HELMSUPPRESSED ' in line:
            key, first_step, step, *fields = line.split('HELMSUPPRESSED ')[1].split()
            before, after, ideal, loss, slide, normal = map(int, fields[:6])
            if (key not in books or books[key][1]['source'][0] != first_step or int(step) <= int(first_step)
                    or before >= after or min(ideal, loss, slide, normal) < 0
                    or normal > ideal or normal + slide > loss):
                raise ValueError(f'{key} invalid continuing response at {step}')
            # Multiple surface cells can share one measured velocity change.
            # Keep the largest ceiling for comparison only. Never add it to the ledger.
            window = suppressed[key].setdefault((before, after),
                                                 dict(before=before, after=after, patches=0, max_normal=0))
            window['patches'] += 1
            window['max_normal'] = max(window['max_normal'], normal)
        if 'HELMSPLIT ' in line:
            key, tick, a, b, ca, cb, detail = line.split('HELMSPLIT ')[1].strip().split(maxsplit=6)
            a, b, ca, cb = map(int, (a, b, ca, cb))
            if (min(a, b, ca, cb) < 0 or ca and not a or cb and not b
                    or (ca or cb) and not detail.startswith('committed ')):
                raise ValueError(f'{key} invalid crush counts')
            fronts[key].append(dict(tick=int(tick), detail=detail, a=a, b=b, cells_a=ca, cells_b=cb))
        if 'HELMPAGE ' in line:
            key, tick, a, b = line.split('HELMPAGE ')[1].split()
            fronts[key].append(dict(tick=int(tick), detail=f'{a} {b}'))
        if 'HELMPAID ' in line:
            key, seq, tick, a, b, outcome = line.split('HELMPAID ')[1].split()
            if seq in slices[key]:
                raise ValueError(f'{key} duplicate slice {seq}')
            if (outcome not in ('COMMITTED', 'ROLLED_BACK', 'REFUSED') or min(int(a), int(b)) < 0
                    or outcome != 'COMMITTED' and (int(a) or int(b))):
                raise ValueError(f'{key} invalid payment')
            slices[key][seq] = int(tick), int(a), int(b)
    if not books or (slices.keys() | fronts.keys()) - books.keys():
        raise ValueError('missing episode balances')
    result = []
    for key, (first, record) in books.items():
        step, a, b = record['source']
        changes = [energy.get((step, ship)) for ship in (a, b) if ship != 'ground']
        payments = list(slices[key].values())
        paid_a = sum(x for _, x, _ in payments)
        paid_b = sum(y for _, _, y in payments)
        if record['consumed'] != paid_a + paid_b or any(t < first for t, _, _ in payments):
            raise ValueError(f'{key} receipts do not match the ledger')
        if not record['reserved'] and sorted(map(int, slices[key])) != list(range(1, len(payments) + 1)):
            raise ValueError(f'{key} missing slice sequence')
        if fronts and b != 'ground':
            trace = fronts[key]
            commits = [event for event in trace if event['detail'].startswith('committed ')]
            # A proposed split offers work. Only a committed receipt can explain a crushed cell.
            actual = [(e['tick'], e['a'], e['b']) for e in commits if e['a'] or e['b']]
            if sorted(actual) != sorted(p for p in payments if p[1] or p[2]):
                raise ValueError(f'{key} front does not match paid slices')
            record.update(front=trace, crushed_a=sum(e['cells_a'] for e in commits),
                          crushed_b=sum(e['cells_b'] for e in commits))
        if key in suppressed:
            record['suppressed_responses'] = [suppressed[key][w] for w in sorted(suppressed[key])]
        result.append(dict(record, kinetic_drop=None if None in changes else sum(changes),
                           opened=first, paid_a=paid_a, paid_b=paid_b,
                           by_next_tick_a=sum(x for t, x, _ in payments if t <= first + 1),
                           by_next_tick_b=sum(y for t, _, y in payments if t <= first + 1),
                           first_tick=sum(x + y for t, x, y in payments if t == first)))
    return result


if __name__ == '__main__':
    with open(sys.argv[1]) as trace:
        print(json.dumps(audit(trace), indent=2, allow_nan=False))
