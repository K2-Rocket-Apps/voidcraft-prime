"""Separate the 4 cm safety margin from actual player bounds in single-pilot traces."""
import sys
from typing import NamedTuple
from ridge_receipts import numeric, require


class Clearance(NamedTuple):
    near: tuple[int, ...]
    intersecting: tuple[int, ...]
    minimum: float | None

    @property
    def clear(self):
        return not (self.near or self.intersecting)


def clearance(lines):
    # Relate a pending terrain receipt to its eventual edit. A positive
    # distance is clearance along a separating axis, not a Euclidean norm.
    pending = {}
    near, hit = set(), set()
    minimum = None
    box = tick = None
    seen = blocked = 0
    edits = set()
    for line in lines:
        row = line.partition('LAND ')[2].split()
        if not row:
            continue
        if row[0] == 'BOX':
            require(box is None, 'missing crew observation')
            tick = int(row[1])
            box = numeric(row[2:], 9)
            require(all(box[i]+.08 < box[i+3] for i in range(3)), 'empty crew box')
        elif row[0] == 'BLOCKED':
            receipt = int(row[2])
            require(box is not None and int(row[1]) == tick and receipt >= 0 and receipt not in edits,
                    'stale receipt')
            group = pending.setdefault(receipt, {})
            require(tick not in group, 'duplicate obstruction')
            group[tick] = box
            blocked += 1
        elif row[0] == 'CREW':
            require(box is not None and int(row[1]) == tick and int(row[5]) == blocked,
                    'missing crew box or obstruction')
            seen += 1
            box = None
            blocked = 0
        elif row[0] == 'EDIT':
            receipt = int(row[3])
            require(receipt not in edits, 'duplicate edit')
            edits.add(receipt)
            if receipt not in pending:
                continue
            require(row[2] == '1', 'expected a terrain edit')
            cell = tuple(map(int, row[5:8]))
            require(len(cell) == 3, 'missing terrain position')
            for when, bounds in pending.pop(receipt).items():
                gap = max(max(bounds[i] - (c+1), c - bounds[i+3]) for i, c in enumerate(cell))
                require(when <= int(row[1]) and gap <= 0, 'receipt outside observed box')
                gap += .04
                minimum = gap if minimum is None else min(minimum, gap)
                (near if gap >= 0 else hit).add(when)
    require(seen and not pending and box is None, 'incomplete flight')
    return Clearance(tuple(sorted(near-hit)), tuple(sorted(hit)), minimum)


if __name__ == '__main__':
    result = clearance(sys.stdin)
    print(result)
    sys.exit(0 if result.clear else 1)
