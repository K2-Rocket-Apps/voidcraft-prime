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


def reverse_inventory(rows, saved, stamp):
    """Count the Endeavour's south-exhaust thrusters on side 1 in a +Z chase."""
    from owned_receipts import audit_pair_release, audit_pair_stop
    released = any('VCERODE RETURN true' in line for line in rows)
    (audit_pair_release if released else audit_pair_stop)(rows, saved)
    stock, states, lost, applied = set(), {}, {}, {}
    for line in rows:
        row = line.partition('VCERODE ')[2].split()
        if not row:
            continue
        if row[0] == 'STOCK' and row[1] == '1':
            stock.add(tuple(map(int, row[2:])))
        elif row[0] == 'MASS':
            key = tuple(map(int, row[1:4]))
            if key in states:
                raise ValueError('duplicate initial block')
            states[key] = row[5]
        elif row[0] == 'LOSS':
            lost[tuple(map(int, row[4:]))] = int(row[2])
        elif row[0] == 'EDIT':
            applied[int(row[2])] = int(row[1])
    if stock - states.keys():
        raise ValueError('incomplete initial drive inventory')
    drives = {cell for cell in stock if states[cell] in (
        'Block{voidcraft:thruster}[facing=south]',
        'Block{voidcraft:thruster_strategic}[facing=south]')}
    removed = sum(applied[lost[cell]] < stamp for cell in drives if cell in lost)
    return len(drives), removed, len(drives & saved)


def engine_trace(rows, saved=None):
    """Check one integrated +Z chase run, independent of the earlier held-key probe.

    An acknowledgement can mean only that the button was queued. A newer
    actuator version and measured forces are separate observations. Sampling
    does not prove causality or rule out an impulse between observations.
    """
    import re
    rows = list(rows)

    def one(marker):
        found = [line.partition(marker)[2].strip() for line in rows if marker in line]
        if len(found) != 1:
            raise ValueError(f'expected exactly one {marker}')
        return found[0]

    bound, first, ship = map(int, one('VCPAIR BOUND ').split())
    claim = int(one('VCERODE CLAIM true ').split()[0])
    if first == ship or claim < bound:
        raise ValueError('invalid isolated pair')
    if one('ASCENTTOUR FLIGHT KEY S ') != 'accepted=true maneuver=OptionalInt[11]':
        raise ValueError('missing reverse key')
    commands = [line.partition('VCMANEUVER ')[2].strip().split(maxsplit=2)
                for line in rows if 'VCMANEUVER ' in line]
    def accepted(button):
        (stamp, ack), = [(int(t), ack) for t, key, ack in commands if key == button]
        match = re.fullmatch(
            r'voidcraft:helm Optional\[CommandAcknowledgement\[session=(session#-?\d+/\d+), '
            r'sequence=(\d+), kind=voidcraft:helm\.set_intent, status=(ACCEPTED|APPLIED), '
            r'reason=Optional\.empty, tick=(\d+), auditSequence=\d+\]\]', ack)
        if not match:
            raise ValueError('unconfirmed helm intent')
        session, sequence, status, tick = match.groups()
        return stamp, session, int(sequence), status, int(tick)

    forward, session, seq, _, tick = accepted('10')
    stamp, helm, after, status, received = accepted('11')
    if helm != session or seq >= after or forward >= stamp or tick > received:
        raise ValueError('reverse did not follow forward on the same helm')
    samples = []
    impact = None
    for line in rows:
        if 'VCPAIR RESULT ' in line:
            step, work, *_ = line.partition('VCPAIR RESULT ')[2].split()
            if float(work) > 0 and impact is None:
                impact = int(step)
        if 'VCENGINE ' not in line:
            continue
        ns, step, body, version, expired, model, world, vz = line.partition('VCENGINE ')[2].split()
        t, step, version = int(ns), int(step), int(version)
        forces = tuple(map(float, (model, world, vz)))
        if (int(body) != ship or step < bound or expired not in ('true','false')
                or not all(map(math.isfinite, forces)) or samples and
                (t <= samples[-1][0] or step <= samples[-1][1] or version < samples[-1][2])):
            raise ValueError('inconsistent actuator sample')
        samples.append((t, step, version, expired == 'true', *forces))
    before = [s for s in samples if s[0] < stamp]
    if impact is None or impact < claim or not before or before[-1][1] < impact:
        raise ValueError('missing post-impact baseline')
    if not any(s[0] > forward and s[1] < impact and not s[3] and s[4] > 0 and s[5] > 0
               for s in before):
        raise ValueError('missing powered approach')
    newer = [s for s in samples if s[0] > stamp and s[2] > before[-1][2]]
    live = [s for s in newer if not s[3]]
    if not live:
        raise ValueError('no fresh actuator sample after request')
    counts = {}
    if saved is not None:
        initial, removed, remaining = reverse_inventory(rows, saved, stamp)
        counts = dict(reverse_drives_initial=initial, removed_before_ack=removed,
                      reverse_drives_saved=remaining)
    return dict(status=status, **counts, fresh=len(live), expired=len(newer)-len(live),
                min_model_z_n=min(s[4] for s in live), min_world_z_n=min(s[5] for s in live),
                reverse_samples=sum(s[4] < 0 and s[5] < 0 for s in live),
                start_vz=before[-1][-1], end_vz=live[-1][-1])


if __name__ == '__main__':
    with open(sys.argv[1]) as source:
        if sys.argv[2:3] == ["--engine"]:
            saved = None
            if len(sys.argv) == 4:
                with open(sys.argv[3]) as census:
                    saved = {tuple(map(int, row.partition('=')[0].split(','))) for row in census}
            result = engine_trace(source, saved)
        else:
            result = report(source)
        print(json.dumps(result, indent=2))
