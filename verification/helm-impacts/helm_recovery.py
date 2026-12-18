"""Post-crash control probe for the isolated pair. Ship B faces model +Z.

Keyboard handling, commanded force and movement are separate observations.
Group samples by log order, not an assumed synchronous client/server clock.
"""
import json
import math
import sys

from host_balance import audit, cross, rotate


def keys(lines):
    observations = []
    last_helm = None
    for line in lines:
        if 'SUITED ' in line:
            last_helm = (line.partition('SUITED ')[2].split()[0]
                         if '.HelmConsoleScreen@' in line else None)
        if 'SUITCONTROL ' not in line:
            continue
        row = line.partition('SUITCONTROL ')[2].split()
        if len(row) != 4 or row[3] not in ('true', 'false'):
            raise ValueError('invalid key sample')
        # HelmConsoleScreen clears held before delegating keyReleased to
        # super. A false return alone does not prove the screen was present.
        if row[3] == 'false' and (row[2] != 'up' or last_helm != row[0]):
            raise ValueError('refused key or unconfirmed release')
        observations.append(row)
    expected = ['X down', 'X up', 'S down', 'S up']
    if [' '.join(row[1:3]) for row in observations] != expected:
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
    return dict(controls=ticks, windows=force_windows(rows))


def force_windows(rows):
    """Measure forces alone. This cannot certify inputs or the state of the helm."""
    rows = list(rows)
    if sum('SUITCONTROL ' in line for line in rows) != 4:
        raise ValueError('invalid control count')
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
            if not {"ACTIVE", "INPUT", "DRIVE", "AIR"} <= frame.keys():
                raise ValueError("missing pre-contact control measurements")
            force = drive(frame['ACTIVE'], frame['INPUT'], frame['DRIVE'], frame['AIR'], frame['STEP'][10])
            windows[phase].append((key, force, frame['DRIVE'][6]))
    if len(audited) != sum(map(len, windows)) or not windows[3]:
        raise ValueError('missing reverse interval')
    return [
        dict(first_step=w[0][0], last_step=w[-1][0], samples=len(w),
             min_command_n=min(x[1] for x in w), max_command_n=max(x[1] for x in w),
             start_vz=w[0][2], end_vz=w[-1][2]) if w else None for w in windows]


if __name__ == '__main__':
    with open(sys.argv[1]) as source:
        print(json.dumps(report(source), indent=2))
