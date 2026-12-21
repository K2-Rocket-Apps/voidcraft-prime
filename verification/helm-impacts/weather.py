"""Audit a completed instrumented helm flight into unloaded projected terrain."""
from collections import Counter
import re
import sys


def check(lines):
    active = done = False
    counts = Counter()
    for line in lines:
        if 'ASCENTTOUR KEY voidcraft.helm.forward pressed' in line:
            active = True
        if not active:
            continue
        if 'ASCENTTOUR DONE' in line:
            done = True
            break
        if 'HELMWEATHER ' in line:
            mark, *coords = line.split('HELMWEATHER ')[1].split()
            if mark == 'skipped' and (len(coords) != 2 or not all(abs(float(v)) < 100000 for v in coords)):
                raise ValueError('unexpected ridge projection into shipyard space')
            counts[mark] += 1
        if 'HELMCHUNK ' in line and re.search(r'valkyrienskies\$(occlude|useBiomeAtWorldPos)', line):
            start, end, x, z, status, create, *_ = line.split('HELMCHUNK ')[1].split()
            if create == 'true' and int(end) - int(start) >= 5_000_000:
                raise ValueError(f'slow weather request at {x},{z} for {status}')
    if not done or not counts['resident'] or not counts['skipped'] or counts['sentinel'] < counts['skipped']:
        raise ValueError(f'incomplete projected weather coverage {counts}')
    return counts['resident'], counts['skipped'], counts['sentinel']


if __name__ == '__main__':
    with open(sys.argv[1]) as source:
        print('resident, deferred, below-world', check(source))
