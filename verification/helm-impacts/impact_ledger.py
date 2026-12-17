"""Reconcile one uninterrupted disposable helm run. Response bounds are never damage grants."""
import collections
import json
import math
import re
import sys


def audit(lines):
    energy = {}
    books = {}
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
            reasons = {k: int(v) for k, v in re.findall(r'([A-Z_]+)=(\d+)', fields[5])}
            if (min(pending, reserved, consumed, released) < 0 or released != sum(reasons.values())
                    or generated != pending + reserved + consumed + released):
                raise ValueError(f'{key} balance mismatch at {tick}')
            source = step, a, b
            first, prior = books.get(key, (int(tick), {'source': source}))
            if prior['source'] != source or prior.get('consumed', 0) > consumed:
                raise ValueError(f'{key} inconsistent history')
            books[key] = first, dict(source=source, episode=key, generated=generated, pending=pending,
                                     reserved=reserved, consumed=consumed, released=released, reasons=reasons)
        if 'HELMPAID ' in line:
            key, seq, tick, a, b, outcome = line.split('HELMPAID ')[1].split()
            if seq in slices[key]:
                raise ValueError(f'{key} duplicate slice {seq}')
            if min(int(a), int(b)) < 0 or outcome == 'ROLLED_BACK' and (int(a) or int(b)):
                raise ValueError(f'{key} invalid payment')
            slices[key][seq] = int(tick), int(a), int(b)
    if not books or slices.keys() - books.keys():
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
        result.append(dict(record, kinetic_drop=None if None in changes else sum(changes),
                           opened=first, paid_a=paid_a, paid_b=paid_b,
                           by_next_tick_a=sum(x for t, x, _ in payments if t <= first + 1),
                           by_next_tick_b=sum(y for t, _, y in payments if t <= first + 1),
                           first_tick=sum(x + y for t, x, y in payments if t == first)))
    return result


if __name__ == '__main__':
    with open(sys.argv[1]) as trace:
        print(json.dumps(audit(trace), indent=2, allow_nan=False))
