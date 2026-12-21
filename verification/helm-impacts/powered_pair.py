"""Native kinetic energy over measured compression for isolated space pairs.

Use the wrapper's load fence to split pre-existing commands from reactions
(including changes of reference point). Track discrete host mass rebuilds
separately. These are native accounts. Adding the solver's shed-mass energy
or fracture receipts again would double count losses.
"""
import json
import math
import sys
from collections import defaultdict

import hull_advance
from host_balance import cross, rotate
from scheduled_loads import _integrate, coupled, split_loads, total_loads


def commands(lines):
    dispatch = defaultdict(list)
    for line in lines:
        if 'VCLOAD ADD ' in line or 'VCLOADMAP ' in line:
            step = int(line.partition('VCLOAD ADD ')[2].split()[1] if 'VCLOAD ADD ' in line
                       else line.partition('VCLOADMAP ')[2].split()[0])
            dispatch[step].append(line)
    return dispatch


def measure(lines, ids, start, stop):
    rows = coupled(lines, ids)
    samples, dispatch = {}, commands(lines)
    for line in lines:
        for prefix, key in [('VCERODE EXTERNAL ', 'mass'), ('VCERODE HOST ', 'inertia'),
                            ('VCERODE INPUT ', 'pose'), ('VCPAIR MOTION ', 'motion')]:
            if prefix in line:
                k, *values = line.partition(prefix)[2].split()
                samples.setdefault(int(k), {})[key] = list(map(float, values))
    if start not in samples or stop not in samples or start >= stop:
        raise ValueError('missing compression endpoints')
    if any(r.linear > 1e-6 or r.angular > 1e-8 or r.position > 1e-5 or r.rotation > 1e-7
           for r in rows if start <= r.step < stop):
        raise ValueError('unaccounted native motion')

    def state(sample, side):
        j = 7 + 3*side
        velocity = sample['motion'][j:j+3] + sample['motion'][j+6:j+9]
        mass = sample['mass'][side]
        inertia = sample['inertia'][6+side]
        if min(mass, inertia) <= 0:
            raise ValueError('invalid body')
        return velocity, [mass]*3 + [inertia]*3

    def energy(sample):
        return .5*math.fsum(m*v*v for i in range(2) for v, m in zip(*state(sample, i)))

    totals = dict(initial=energy(samples[start]), external=0., response=0., spin_normalization=0.,
                  rebuild=0., final=energy(samples[stop]))
    keys = [k for k in samples if start <= k <= stop]
    binding = None
    for step, end in zip(keys, keys[1:]):
        sample = samples[step]
        mapping, incoming, outgoing, _ = split_loads(dispatch[step], step)
        pairs = {ship: data[0] for ship, data in mapping.items()}
        if len(pairs) != 2 or set(pairs.values()) != set(ids) or binding is not None and binding != pairs:
            raise ValueError('missing or changed native binding')
        binding = pairs
        for i, body in enumerate(ids):
            v, mass = state(sample, i)
            after, next_mass = state(samples[end], i)
            q = sample['pose'][18+4*i:22+4*i]
            pre = incoming.get(body, [])
            f, t = total_loads(pre, q)
            expected = next(data[1] for data in mapping.values() if data[0] == body)
            if not (math.dist(f+t, expected) < 1e-5 and
                    math.dist(f, sample['mass'][2+3*i:5+3*i]) < 1e-5):
                raise ValueError('pre-contact load mismatch')

            def observe(a, b, orientation, all_loads, raw_spin):
                force, torque = total_loads(pre, orientation)
                for j, external in enumerate(force + torque):
                    midpoint = .5*(a[j]+b[j])
                    totals['external'] += midpoint*external/1200
                    totals['response'] += midpoint*(all_loads[j]-external)/1200
                    if j >= 3:
                        totals['spin_normalization'] += mass[j]*midpoint*(b[j]-raw_spin[j-3])

            _integrate(v[:3], v[3:], mass[0], mass[3], q, pre+outgoing.get(body, []), 0., observe)
            totals['rebuild'] += .5*math.fsum((new-old)*x*x for old, new, x in zip(mass, next_mass, after))
    totals['residual'] = math.fsum(v if k != 'final' else -v for k, v in totals.items())
    return totals


def survivors(lines, ids, start, stop):
    """Check the active bodies independently of delayed host mass.

    Reconstruct the .525 drive forecast from wrapper loads. Invert the
    Classic angular acceleration mapping using the submitted world torque.
    The next ACTIVE measurement supplies the surviving mass and inertia.
    """
    frames, loads = {}, commands(lines)
    fields = dict(HOST=8, EXTERNAL=8, ACTIVE=20, INPUT=28, RESULT=12, LOCAL=1)
    for line in lines:
        p = (line.partition('VCERODE ')[2] or line.partition('VCPAIR ')[2]).split()
        if p and p[0] in fields:
            key, step, *raw = p
            frame = frames.setdefault(int(step), {})
            vals = list(map(float, raw))
            if key in frame or len(vals) != fields[key] or not all(map(math.isfinite, vals)):
                raise ValueError('invalid survivor sample')
            frame[key] = vals
    keys = [k for k in frames if start <= k <= stop]
    if not keys or start >= stop or keys[0] != start or keys[-1] != stop or any(
            frames[k].keys() != fields.keys() for k in keys):
        raise ValueError('incomplete survivor window')

    def kinetic(m, v):
        return .5*math.fsum(x*y*y for x, y in zip(m, v))

    def read(frame, side):
        a, p = frame['ACTIVE'], frame['INPUT']
        j = 8+3*side
        return [a[side]]*3 + [p[26+side]]*3, a[j:j+3]+a[j+6:j+9]

    def energy(k):
        return sum(kinetic(*read(frames[k], i)) for i in range(2))

    totals = dict(initial=energy(start), forecast=0., work=0., exported=0., transport=0., final=energy(stop))
    for k, end in zip(keys, keys[1:]):
        frame, nxt = frames[k], frames[end]
        if nxt['LOCAL'][0] != frame['LOCAL'][0]+1:
            raise ValueError('missing local step')
        mapping, _, out, _ = split_loads(loads[k], k)
        pre = {body: expected for body, expected in mapping.values()}
        if (len(mapping) != 2 or set(pre) != set(ids) or not out.keys() <= pre.keys()
                or not all(math.isfinite(x) for values in pre.values() for x in values)):
            raise ValueError('missing load map')
        result = frame['RESULT']
        work = exported = 0.
        for i, body in enumerate(ids):
            j = i*3
            m, v = read(frame, i)
            mass, inertia = frame['EXTERNAL'][i], frame['HOST'][6+i]
            remaining, actual = read(nxt, i)
            if min(*m, *remaining, mass, inertia) <= 0 or remaining[0] > m[0] or m[0] > mass:
                raise ValueError('invalid survivor mass')
            # HOST stores model coordinates. Compute the lever from model
            # origins and rotate it into world axes.
            pose = frame['INPUT']
            arm = rotate(pose[18+4*i:22+4*i], [pose[j+t]-frame['HOST'][j+t] for t in range(3)])
            angular = [.525*x/(60*inertia) for x in pre[body][3:]]
            linear = [.525*x/(60*mass)+a for x, a in zip(pre[body][:3], cross(angular, arm))]
            forecast = [x+y for x, y in zip(v, linear+angular)]
            torque = [0.]*3
            for kind, value, offset in out.get(body, []):
                if kind == 'T':
                    torque = [x+y for x, y in zip(torque, value)]
                elif kind != 'P' or math.hypot(*offset) > 1e-6:
                    raise ValueError('unrecognized native reaction')
            change = [(2*i-1)*x/m[0] for x in result[-3:]]+[x/(60*inertia) for x in torque]
            post = [x+y for x, y in zip(forecast, change)]
            work += kinetic(m, forecast)-kinetic(m, post)
            exported += kinetic(m, post)-kinetic(remaining, post)
            totals['forecast'] += kinetic(m, forecast)-kinetic(m, v)
            totals['transport'] += kinetic(remaining, actual)-kinetic(remaining, post)
        if not max(abs(work-result[0]), abs(work-result[1]), abs(exported-result[2])) <= .01:
            raise ValueError(f'unbalanced at {k}: {work}, {exported} vs {result[:3]}')
        totals['work'] += work
        totals['exported'] += exported
    return totals


if __name__ == '__main__':
    with open(sys.argv[1]) as source:
        trace = source.readlines()
    interval = hull_advance.measure(trace)
    args = trace, tuple(map(int, sys.argv[2:])), interval.start, interval.turn
    print(json.dumps(dict(native=measure(*args), active=survivors(*args)), indent=2))
