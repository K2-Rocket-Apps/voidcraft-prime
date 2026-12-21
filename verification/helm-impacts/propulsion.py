"""Compare installed thrust directions with the saved shipyard after a two-ship flight."""

import re
import sys
from collections import Counter

from hull_audit import _apply_edit, _plate, census_states

ENGINES = {'voidcraft:thruster', 'voidcraft:lift_engine', 'voidcraft:main_engine'}
OPPOSITE = {'north': 'south', 'south': 'north', 'east': 'west', 'west': 'east',
            'up': 'down', 'down': 'up'}
PLACEMENT = re.compile(r'SetBlock\[cell=cell\(([^)]+)\), type=([^,\]]+), facing=Optional\[([A-Z]+)\]')


def inventory(lines, path):
    """Count physical nozzles by ship, type and local force direction. Power is separate."""
    installed = {}
    ships = set()
    hulls = {'1': {}, '2': {}}
    for line in lines:
        _plate(line, hulls)
        if 'HELMCHANGE ' not in line:
            continue
        _, ship, old, new, edits = line.split('HELMCHANGE ', 1)[1].strip().split(maxsplit=4)
        if (old, new) != ('1', '2'):
            continue
        if ship not in hulls or ship in ships:
            raise ValueError('ambiguous or incomplete initial fit')
        ships.add(ship)
        _apply_edit(hulls[ship], 1, old, new, edits)
        expected = sum(edits.count('type=' + name + ',') for name in ENGINES)
        for xyz, name, facing in PLACEMENT.findall(edits):
            if name not in ENGINES:
                continue
            p = tuple(map(int, xyz.split(',')))
            if len(p) != 3 or p in installed or facing.lower() not in OPPOSITE:
                raise ValueError('invalid propulsion placement')
            installed[p] = ship, name, facing.lower()
            expected -= 1
        if expected:
            raise ValueError('missing propulsion facing')
    if ships != {'1', '2'}:
        raise ValueError('expected both ship fits')

    saved = census_states(path)
    if hulls['1'].keys() & hulls['2'].keys():
        raise ValueError('overlapping hulls')
    solid = {p for p, (name, _) in saved.items() if name != 'voidcraft:breach_field'}
    if any(not solid.intersection(hull) for hull in hulls.values()):
        raise ValueError('cannot verify both shipyards')
    surviving = Counter()
    for p, (name, properties) in saved.items():
        if name not in ENGINES:
            if p in installed and name != 'voidcraft:breach_field':
                raise ValueError('unexpected replacement at engine position')
            continue
        facing = re.findall(r'(?:\[|,)\s*facing=([a-z]+)(?=,|\])', properties)
        if p not in installed or len(facing) != 1 or (name, facing[0]) != installed[p][1:]:
            raise ValueError('unexpected engine or orientation in save')
        surviving[installed[p]] += 1
    return {(ship, name.split(':')[1], OPPOSITE[face]): (n, surviving[ship, name, face])
            for (ship, name, face), n in Counter(installed.values()).items()}


if __name__ == '__main__':
    with open(sys.argv[1]) as trace:
        counts = inventory(trace, sys.argv[2])
    for key, (before, after) in sorted(counts.items()):
        print(*key, f'{after}/{before}')
