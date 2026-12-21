"""Compare surviving hull work and outgoing energy to the measured VS response.

The live probe replaces a contact command while native mass is stale. HOST
and DRIVE describe the native body. ACTIVE describes the survivor before
external loads, INPUT after .525 of the forecast. Never combine native
command work with physical work. The final sample has no measured successor.
"""
import argparse
import csv
import math
import sys
from typing import NamedTuple

import mass_timing


class Result(NamedTuple):
    step: int
    work: float
    exported: float
    excess: float
    velocity_error: float | None
    spin_error: float | None
    survivor_error: float | None
    energy_error: float | None
    position_error: float | None = None


def cross(a, b):
    return [a[i-2]*b[i-1] - a[i-1]*b[i-2] for i in range(3)]


def rotate(q, v):
    twice = [2*x for x in cross(q[:3], v)]
    return [a + q[3]*b + c for a,b,c in zip(v, twice, cross(q[:3], twice))]


def position_error(f, nxt, side):
    """Track the previous survivor origin through mass changes, in world metres."""
    i, q = side*3, 19 + side*4
    rotation = nxt['INPUT'][q:q+4]
    if len(rotation) != 4 or not abs(math.hypot(*rotation)-1) < 1e-8:
        raise ValueError('invalid measured orientation')
    shift = [nxt['INPUT'][1+i+t]-f['INPUT'][1+i+t] for t in range(3)]
    rotated = rotate(rotation, shift)
    measured = [nxt['ACTIVE'][3+i+t]-rotated[t] for t in range(3)]
    return math.dist(measured, f['STEP'][17+i:20+i])


def survivor_end(f, side, loads, gravity_y=-10.):
    """Rebuild the survivor endpoint without MAPPED or the next measurement.

    Scheduled traces use Classic at 60 Hz and the test world's gravity.
    Resolve the contact turn on the survivor. Integrate it with the queued
    loads on the carrier, then transfer only the external change in spin
    to the survivor centre. Never add a second copy of the contact moment.
    """
    from scheduled_loads import advance
    pose, start = f['ACTIVE'], f['INPUT']
    i, j = 3*side, 19+4*side
    mass, inertia = f['EXTERNAL'][1+side], f['HOST'][7+side]
    turn = [f['SPIN'][1+i+t] - start[13+i+t] for t in range(3)]
    initial = pose[15+i:18+i]
    reaction = ('T', [v * 60 * inertia for v in turn], [])
    linear, spin = advance([0.]*3, initial, mass, inertia, start[j:j+4], loads+[reaction], gravity_y=gravity_y)
    lever = [pose[3+i+t] - f['DRIVE'][13+i+t] for t in range(3)]
    external = cross([spin[t]-initial[t]-turn[t] for t in range(3)], lever)
    sign = (2*side-1)/pose[1+side]
    return [pose[9+i+t] + linear[t] + external[t] + sign*f['STEP'][-3+t] for t in range(3)], spin


def coast_sweep(f, side, mass, inertia, scheduled=None):
    # Preserve the velocity at the rotating survivor centre while native
    # geometry still carries removed mass. Reconstruct the twenty Classic
    # orientation increments from the pre-contact drive, never from MAPPED.
    i = 3 * side
    start, drive, pose = f['INPUT'], f['DRIVE'], f['ACTIVE']
    arm = [start[1+i+t] - f['HOST'][1+i+t] for t in range(3)]
    if not any(arm):
        return arm
    q = start[19+4*side:23+4*side]
    if abs(math.hypot(*q)-1) > 1e-8:
        raise ValueError('invalid survivor rotation')
    initial = current = rotate(q, arm)
    omega = drive[7+i:10+i]
    if scheduled is not None:
        from scheduled_loads import advance
        orientation = advance([0.]*3, omega, mass, inertia, q, scheduled, orientation=True)
        current = rotate(orientation, arm)
        return cross(f.get('TERMINAL', f['SPIN'])[1+i:4+i], [a-b for a,b in zip(initial, current)])
    change = [(start[13+i+t] - omega[t]) / .525 for t in range(3)]
    lever = f.get('OFFSET', [0.]*13)[1+i:4+i]
    air = f.get('AIR', [0.]*7)[1+i:4+i]
    offset = cross(change, initial)
    force = [((start[7+i+t]-pose[9+i+t])/.525 - offset[t]) * mass/inertia
             - air[t]/(60*inertia) for t in range(3)]
    # Gravity and aerodynamic drag act centrally. Only the measured drive
    # force is attached to the rotating engine lever.
    if 'EXTERNAL' in f:
        force = [v / (60 * inertia) for v in f['EXTERNAL'][3+i:6+i]]
    torque = [a-b for a,b in zip(change, cross(lever, force))]
    for _ in range(20):
        omega = [x+(y+z)/20 for x,y,z in zip(omega, torque, cross(lever, force))]
        scale = math.hypot(2400., *omega)
        step = [x/scale for x in omega] + [2400./scale]
        current, lever, torque = (rotate(step, vec) for vec in (current, lever, torque))
        omega = [x*step[3] for x in omega]
    return cross(f['SPIN'][1+i:4+i], [a-b for a,b in zip(initial, current)])


def audit(lines, *, require_submission=False, gravity_y=0., ships=None):
    lines = list(lines)
    timing = mass_timing.audit(lines)
    staged = {}
    if ships is not None:
        from scheduled_loads import advance, before_contact
        for line in lines:
            for marker, index in [('VCLOAD ADD ', 1), ('VCLOADMAP ', 0), ('VCQUEUE ', 0), ('VCERODE ', 1)]:
                parts = line.partition(marker)[2].split()
                if parts and (marker != 'VCERODE ' or parts[0] in ('INPUT', 'EXTERNAL', 'MAPPED')):
                    staged.setdefault(int(parts[index]), []).append(line)
                    break
    sizes = dict(ACTIVE=21, DRIVE=19, INPUT=29, HOST=9, SPIN=7, EXPORTED=17, STEP=26, MAPPED=13)
    if not math.isfinite(gravity_y):
        raise ValueError('nonfinite gravity')
    if gravity_y or any(line.partition('VCERODE ')[2].startswith('EXTERNAL ') for line in lines):
        sizes.update(EXTERNAL=9, AIR=7)
    if any(line.partition('VCERODE ')[2].startswith('REBASE ') for line in lines):
        sizes['REBASE'] = 7
    if any('VCERODE OFFSET ' in line for line in lines):
        sizes['OFFSET'] = 13
    if any('VCERODE AIR ' in line for line in lines):
        sizes['AIR'] = 7
    if any('VCERODE TERMINAL ' in line for line in lines):
        sizes['TERMINAL'] = 7
        if ships is None:
            raise ValueError('need scheduled loads and ship identities')
    frames = {}
    parity, responses = set(), set()
    preflight = {}
    submitted = set()
    strict = require_submission or any('VCERODE SENT ' in line for line in lines)
    checked = any('VCERODE PRECHECK ' in line for line in lines)
    reviews = any('VCERODE REVIEWED ' in line for line in lines)
    pending = None
    prior_losses = 0
    for line in lines:
        fields = line.partition('VCERODE ')[2].split()
        if not fields:
            continue
        if fields[0] == 'SENT':
            if len(fields) != 5 or fields[2] != 'true':
                raise ValueError('incomplete or rejected host submission')
            step, published, failed = map(int, (fields[1], fields[3], fields[4]))
            if (pending is not None or step not in preflight or step in submitted
                    or published != prior_losses or failed != prior_losses):
                raise ValueError('unapproved, late or repeated host submission')
            submitted.add(step)
            continue
        if fields[0] == 'REVIEWED':
            if len(fields) != 5 or pending is not None:
                raise ValueError('missing or repeated cut decision')
            step, start, end = map(int, fields[1:4])
            if strict and step in preflight and step not in submitted:
                raise ValueError('cuts committed before host acceptance')
            material = float(fields[4])
            if (start != prior_losses or end < start or not math.isfinite(material)
                    or material < 0 or end > start and material == 0):
                raise ValueError('stale cut decision')
            pending = step, end, material
            continue
        if fields[0] == 'PRECHECK':
            if len(fields) != 5 or fields[2] != 'true':
                raise ValueError('refused or incomplete preflight')
            step, work, losses = int(fields[1]), float(fields[3]), int(fields[4])
            if not math.isfinite(work) or work < 0 or losses != prior_losses or step in preflight:
                raise ValueError('bad proposal or stale loss prefix')
            preflight[step] = work
            continue
        if fields[0] == 'INVALID':
            raise ValueError('rejected survivor mapping')
        if fields[0] in ('PARITY', 'RESPONSE'):
            if len(fields) < 3:
                raise ValueError('short adapter receipt')
            step = int(fields[1])
            if fields[0] == 'PARITY':
                if step in parity or len(fields) != 6 or not all(0 <= float(d) < 1e-6 for d in fields[2:]):
                    raise ValueError('invalid or duplicate mapping comparison')
                parity.add(step)
            else:
                if step in responses or len(fields) != 3 or fields[2] not in ('mapped', 'balanced'):
                    raise ValueError('invalid or duplicate response')
                responses.add(step)
            continue
        if fields[0] not in sizes:
            continue
        name = fields[0]
        data = list(map(float, fields[1:]))
        if len(data) != sizes[name] or not all(map(math.isfinite, data)) or not data[0].is_integer():
            raise ValueError(f'invalid {name}')
        frame = frames.setdefault(int(data[0]), {})
        if name in frame:
            raise ValueError(f'duplicate {name}')
        if checked and name == 'MAPPED' and data[0] not in preflight:
            raise ValueError('mapping before authorization')
        if reviews and name in ('MAPPED', 'STEP'):
            if pending is None or pending[0] != data[0]:
                raise ValueError('missing prior cut review')
            # The ship-pair solver has no terrain or ejecta work channel.
            # Its reviewed material sum must explain all the proposed work.
            if name == 'STEP':
                if pending[1] != data[3] or not math.isclose(pending[2], data[2], rel_tol=1e-12, abs_tol=1e-5):
                    raise ValueError('commit differs from reviewed cuts')
                pending = None
        if name == 'STEP':
            if checked and data[0] in preflight and (data[0] not in responses or data[2] != preflight[data[0]]):
                raise ValueError('commit differs from authorization')
            prior_losses = data[3]
        frame[name] = data
    if pending is not None:
        raise ValueError('uncommitted cut decision')
    if frames.keys() != {r.step for r in timing}:
        raise ValueError('uncommitted or missing frame')
    if strict and (not checked or not reviews or submitted != preflight.keys()):
        raise ValueError('missing host submission proof')
    if checked or parity or responses:
        expected = {k for k, frame in frames.items() if 'MAPPED' in frame}
        if checked and preflight.keys() != expected:
            raise ValueError('unmatched preflight')
        if expected != parity or expected != responses:
            raise ValueError('missing or unsolicited adapter response')
    results = []
    energy = [0., 0.]
    for first, second in zip(timing[::2], timing[1::2]):
        k = first.step
        f, nxt = frames[k], frames.get(k + 6)
        correction = f.get('REBASE', [0.] * 7)
        if sizes.keys() - {'MAPPED'} - f.keys():
            raise ValueError(f'incomplete frame at {k}')
        displaced = f['INPUT'][1:7] != f['HOST'][1:7]
        needs_command = first.work > 0 or any(correction[1:]) or displaced
        if ('MAPPED' in f) != needs_command:
            raise ValueError(f'incomplete frame or wrong command count at {k}')
        if nxt and not {'INPUT', 'DRIVE', 'ACTIVE'} <= nxt.keys():
            raise ValueError(f'missing next measurement at {k}')
        scheduled = [None, None]
        if ships is not None:
            scheduled = before_contact(staged[k], k, ships)
        target = f.get('MAPPED', [0.] * 13)
        pose, host, start = f['ACTIVE'], f['DRIVE'], f['INPUT']
        work = exported = dv = dw = drift = error = distance = 0.
        for sample in (first, second):
            side = sample.side
            i = 3 * side
            mass, moment, native = sample.before, start[27+side], f['HOST'][7+side]
            if (mass != pose[1+side] or sample.after != f['EXPORTED'][1+side]
                    or not 0 < mass <= sample.host or min(moment, native) <= 0):
                raise ValueError(f'inconsistent survivor at {k}')
            v = start[7+i:10+i]
            spin = start[13+i:16+i]
            final_spin = f['SPIN'][1+i:4+i]
            final_v = [u + (2*side-1)*j/mass for u, j in zip(v, f['STEP'][-3:])]
            work += .5 * (mass * (math.hypot(*v)**2 - math.hypot(*final_v)**2)
                          + moment * (math.hypot(*spin)**2 - math.hypot(*final_spin)**2))
            outgoing = f['EXPORTED'][3+side] - energy[side]
            energy[side] += outgoing
            exported += outgoing
            if outgoing < 0 or (sample.after == mass and outgoing != 0):
                raise ValueError(f'invalid exported energy at {k}')
            if 'EXTERNAL' in f:
                # Compare the actual applied load to the solver input on both
                # native bodies, including the final step without a successor.
                force = f['EXTERNAL']
                if sample.host != force[1+side]:
                    raise ValueError(f'wrong drive mass at {k}')
                arm = [pose[3+i+t] - host[13+i+t] for t in range(3)]
                delta = [spin[t] - pose[15+i+t] for t in range(3)]
                turn_motion = cross(delta, arm)
                for t in range(3):
                    acceleration = (force[3+i+t] + f['AIR'][1+i+t]) / sample.host
                    if t == 1:
                        acceleration += gravity_y
                    speed = pose[9+i+t] + .525 / 60 * acceleration + turn_motion[t]
                    if not math.isclose(v[t], speed, rel_tol=1e-12, abs_tol=1e-10):
                        raise ValueError(f'forecast differs from drive and gravity at {k} side {side}')
            if scheduled[side] is not None:
                expected, expected_w = survivor_end(f, side, scheduled[side], gravity_y)
                if 'TERMINAL' in f and not math.dist(f['TERMINAL'][1+i:4+i], expected_w) < 1e-8:
                    raise ValueError(f'invalid terminal rate at {k}')
            if first.work == 0:
                sweep = coast_sweep(f, side, sample.host, native, scheduled[side])
                for t in range(3):
                    change = sample.host * (correction[1+i+t] + sweep[t])
                    if abs(target[1+i+t] - change) > 1e-6 or target[7+i+t] != 0:
                        raise ValueError(f'unexplained coast command at {k}')
            if not nxt:
                continue
            distance = max(distance, position_error(f, nxt, side))
            lost = .5 * ((mass-sample.after) * math.hypot(*final_v)**2
                         + (moment-nxt['INPUT'][27+side]) * math.hypot(*final_spin)**2)
            if abs(lost - outgoing) > .01:
                raise ValueError(f'export mismatch at {k}')
            # A correct native response can still leave a stale centre or
            # a body moving with the wrong retained velocity after a cut.
            # Advance the remaining fraction of the external impulse. Compare
            # at next measured mass and inertia to isolate transfer error.
            if scheduled[side] is None:
                remain = (1 - .525) / .525
                expected = [final_v[t] + remain*(v[t]-pose[9+i+t]) for t in range(3)]
                expected_w = [final_spin[t] + remain*(spin[t]-pose[15+i+t]) for t in range(3)]
            observed = nxt['ACTIVE'][9+i:12+i]
            observed_w = nxt['ACTIVE'][15+i:18+i]
            drift = max(drift, math.dist(expected, observed))
            error += .5 * (sample.after * (math.hypot(*observed)**2 - math.hypot(*expected)**2)
                           + nxt['INPUT'][27+side] * (math.hypot(*observed_w)**2 - math.hypot(*expected_w)**2))
            # Transform the external velocity forecast back to the old centre.
            arm = [pose[3+i+t] - host[13+i+t] for t in range(3)]
            turn = [(spin[t] - pose[15+i+t]) / .525 for t in range(3)]
            offset = cross(turn, arm)
            linear = [(v[t] - pose[9+i+t]) / .525 - offset[t] for t in range(3)]
            predicted = [host[1+i+t] + linear[t] + target[1+i+t]/sample.host for t in range(3)]
            angular = [host[7+i+t] + turn[t] + target[7+i+t]/native for t in range(3)]
            if scheduled[side] is not None:
                # Integrate the measured rotating loads and the mapped world
                # torque once. Keep the survivor work discrepancy independent.
                pre = scheduled[side]
                q = start[19+4*side:23+4*side]
                applied = ('T', [x*60 for x in target[7+i:10+i]], [])
                _, angular = advance(host[1+i:4+i], host[7+i:10+i], sample.host, native, q, pre+[applied],
                                     gravity_y=gravity_y)
            dv = max(dv, math.dist(predicted, nxt['DRIVE'][1+i:4+i]))
            dw = max(dw, math.dist(angular, nxt['DRIVE'][7+i:10+i]))
        if abs(work - first.work) > .01:
            raise ValueError(f'contact mismatch at {k}')
        results.append(Result(k, first.work, exported, first.excess + second.excess,
                              dv if nxt else None, dw if nxt else None,
                              drift if nxt else None, error if nxt else None, distance if nxt else None))
    return results


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument("trace")
    parser.add_argument("--submitted", action="store_true")
    parser.add_argument("--gravity-y", type=float, default=0.)
    parser.add_argument("--ships", type=int, nargs=2, help="require scheduled loads in VS survey order")
    parser.add_argument("--position", action="store_true", help="require measured survivor endpoint agreement")
    args = parser.parse_args()
    with open(args.trace) as source:
        rows = audit(source, require_submission=args.submitted, gravity_y=args.gravity_y, ships=args.ships)
    if args.position and (len(rows) < 2 or any(not 0 <= r.position_error < 1e-7 for r in rows[:-1])):
        raise ValueError('measured survivor path does not match swept geometry')
    out = csv.writer(sys.stdout)
    out.writerow(Result._fields)
    out.writerows(rows)
