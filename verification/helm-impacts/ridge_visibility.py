"""Client section readiness over the final four probes before first material work."""
from collections import deque
import math
import sys


def approach(lines):
    samples = deque(maxlen=4)
    for line in lines:
        if 'HELMVIEW ' in line:
            row = line.partition('HELMVIEW ')[2].split()
            tick, ship, count, resident, compiled = map(int, row[:5])
            samples.append((tick, ship, count, resident, compiled))
        if 'LAND STEP ' in line:
            work = float(line.partition('LAND STEP ')[2].split()[4])
            if not math.isfinite(work) or work < 0:
                raise ValueError('invalid work')
            if work:
                break
    else:
        raise ValueError('no loaded interval')
    if len(samples) < 4:
        raise ValueError('short approach')
    first, vessel = samples[0][:2]
    for index, (tick, ship, count, resident, compiled) in enumerate(samples):
        if tick != first + index * 5 or ship != vessel:
            raise ValueError('inconsistent helm observations')
        if count != 15 or resident != count:
            raise ValueError(f'incomplete terrain at {tick}')
        if compiled != count:
            raise ValueError(f'unbuilt sections at {tick}, compiled {compiled}/{count}')
    return first, samples[-1][0], sum(r[-1] for r in samples)


if __name__ == '__main__':
    print(approach(sys.stdin))
