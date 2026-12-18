"""Post-crash control probe for the isolated pair. Ship B faces model +Z.

Keyboard handling, commanded force and movement are separate observations.
Group samples by log order, not an assumed synchronous client/server clock.
"""
import json
import math
import sys

from host_balance import audit, cross, rotate


def keys(lines):
    observations = [s.partition('SUITCONTROL ')[2].split() for s in lines if 'SUITCONTROL ' in s]
    expected = ['X down true', 'X up true', 'S down true', 'S up true']
    if [' '.join(row[1:]) for row in observations] != expected:
        raise ValueError('missing or refused flight-view control')
    ticks = tuple(int(row[0]) for row in observations)
    if ticks[0] < 0 or any(a >= b for a,b in zip(ticks,ticks[1:])):
        raise ValueError('out of order controls')
    return ticks


def drive(active, start, native, air, mass):
    rotation = start[23:27]
    if not abs(math.hypot(*rotation)-1) < 1e-8 or not mass > 0:
        raise ValueError('invalid hull state')
    arm = [active[6+i] - native[16+i] for i in range(3)]
    angular = [(start[16+i]-active[18+i])/.525 for i in range(3)]
    extra = cross(angular, arm)
    force = [(start[10+i]-active[12+i])/.525 - extra[i] for i in range(3)]
    forward = rotate(rotation, [0,0,1])
    result = math.fsum((force[i]*60*mass-air[4+i])*forward[i] for i in range(3))
    if not math.isfinite(result):
        raise ValueError('nonfinite command')
    return result


def report(lines):
    rows = list(lines)
    ticks = keys(rows)
    audited = audit(rows, require_submission=True)
    windows = [[], [], [], [], []]
    phase = 0
    frames = {}
    loaded = False
    for line in rows:
        if 'SUITCONTROL ' in line:
            if not loaded:
                raise ValueError('control before load')
            phase += 1
        event = line.partition('VCERODE ')[2].split()
        if not event or event[0] not in ('DRIVE', 'ACTIVE', 'INPUT', 'AIR', 'STEP'):
            continue
        key = int(event[1])
        frame = frames.setdefault(key, {})
        frame[event[0]] = list(map(float, event[1:]))
        if event[0] == 'STEP':
            loaded |= frame['STEP'][2] > 0
            force = drive(frame['ACTIVE'], frame['INPUT'], frame['DRIVE'], frame['AIR'], frame['STEP'][10])
            windows[phase].append((key, force, frame['DRIVE'][6]))
    if len(audited) != sum(map(len, windows)) or not windows[3]:
        raise ValueError('missing reverse interval')
    return dict(controls=ticks, windows=[
        dict(first_step=w[0][0], last_step=w[-1][0], samples=len(w),
             min_command_n=min(x[1] for x in w), max_command_n=max(x[1] for x in w),
             start_vz=w[0][2], end_vz=w[-1][2]) if w else None for w in windows])


if __name__ == '__main__':
    with open(sys.argv[1]) as source:
        print(json.dumps(report(source), indent=2))
