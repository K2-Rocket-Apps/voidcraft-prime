"""Client section readiness over the final four probes before first material work."""
from collections import Counter, deque
import math
import sys


def _observations(lines, detailed):
    sections = {}
    samples = deque(maxlen=4)
    for line in lines:
        if detailed and 'LAND MESH ' in line:
            row = line.partition('LAND MESH ')[2].split()
            if len(row) != 9 or set(row[4:]) - {'true', 'false'}:
                raise ValueError('invalid terrain section')
            key = tuple(map(int, row[:4]))
            if key in sections:
                raise ValueError('repeated terrain section')
            valid, lit, dirty, neighbors, done = [v == 'true' for v in row[4:]]
            if not valid:
                reason = 'alias'
            elif done:
                reason = 'compiled'
            elif not lit:
                reason = 'unlit'
            elif not neighbors:
                reason = 'neighbors'
            else:
                reason = 'dirty' if dirty else 'pending'
            sections[key] = reason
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
    return samples, sections


def readiness(lines):
    """Diagnose missing sections. A clean section can still await compilation or upload."""
    samples, sections = _observations(lines, True)
    reasons = Counter()
    for tick, _, count, _, compiled in samples:
        at = Counter(value for key, value in sections.items() if key[0] == tick)
        if sum(at.values()) != count or at['compiled'] != compiled:
            raise ValueError(f'section observations disagree at {tick}')
        reasons.update(at)
    return dict(reasons)


def approach(lines):
    samples, _ = _observations(lines, False)
    for tick, _, count, _, compiled in samples:
        if compiled != count:
            raise ValueError(f'unbuilt sections at {tick}, compiled {compiled}/{count}')
    return samples[0][0], samples[-1][0], sum(r[-1] for r in samples)


if __name__ == '__main__':
    if '--details' in sys.argv[1:]:
        metrics = [line for line in sys.stdin if any(text in line for text in ('HELMVIEW ', 'LAND STEP ', 'LAND MESH '))]
        print(readiness(metrics))
        print(approach(metrics))
    else:
        print(approach(sys.stdin))
