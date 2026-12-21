"""Reconstruct the mapped terrain command at 60 Hz. This does not certify the next host sample."""
import json
import math
import sys
from typing import NamedTuple
from host_balance import cross, rotate


class Result(NamedTuple):
    steps: int
    work: float
    exported: float
    last_mass: float


def require(ok, message):
    if not ok:
        raise ValueError(message)


def numeric(row, length):
    require(len(row) == length, "incorrect record width")
    values = list(map(float, row))
    require(all(map(math.isfinite, values)), "invalid measurement")
    return values


def sub(a, b):
    return [x-y for x,y in zip(a,b,strict=True)]


def measure(lines):
    return measure_records(line.partition('LAND ')[2].split() for line in lines)


def measure_records(records):
    width = dict(INPUT=33, STEP=15, LOAD=16, MAPPED=13, RESPONSE=2, SURVIVOR=24)
    frames = {}
    claims, returns, owned = {}, {}, set()
    for row in records:
        if row and row[0] in ('CLAIM', 'RETURN'):
            start = row[0] == 'CLAIM'
            values = numeric(row[2:], 7 if start else 2)
            if start:
                values[2:4] = [int(row[4]), int(row[5])]
            require(row[1] == 'true' and values[1] > 0, 'invalid ownership event')
            mark = int(row[2])
            require(mark not in claims and mark not in returns, 'duplicate ownership event')
            (claims if start else returns)[mark] = values
            continue
        if row and row[0] == 'OWNED':
            require(len(row) == 2 and int(row[1]) not in owned, 'duplicate ownership')
            owned.add(int(row[1]))
            continue
        if not row or row[0] not in width:
            continue
        require(len(row) >= 2, 'empty measurement')
        name, k = row[0], int(row[1])
        f = frames.setdefault(k, {})
        require(name not in f, f'duplicate {name} at {k}')
        f[name] = numeric(row[2:], width[name])
        if name == 'RESPONSE':
            f[name] = [int(row[2]), int(row[3])]
    require(frames, 'no ownership samples')
    mass = inertia = previous = None
    spent = exported = 0.
    marked = bool(claims or owned or returns)
    if marked:
        require(owned == {k for k,f in frames.items() if 'STEP' in f}, 'missing ownership proof')
        require(claims.keys() <= owned and returns.keys() <= frames.keys(), 'unpaired transition')
    active = False
    identity = last = previous_arm = None
    for k,f in frames.items():
        require(last is None or k > last, 'backwards sample')
        last = k
        if k in claims:
            require(not active, 'claim without release')
            current = claims[k][2:4]
            require(current[0] != current[1] and all(-(1 << 63) <= x < 1 << 63 for x in current), 'invalid body ids')
            require(identity is None or identity == current, 'different body on reentry')
            identity = current
            active = True
        if k in returns:
            require(active and set(f) == {'INPUT'} and previous is not None and k == previous+6,
                    'invalid release frame')
            active = False
            previous = None
            continue
        require(active or not marked, 'sample outside ownership')
        require(set(f) >= width.keys()-{'RESPONSE'}, f'unpaired sample {k}')
        require(previous is None or previous+6 == k, f'missing sample before {k}')
        previous = k
        host, step, load, mapped, s = [f[name] for name in ('INPUT','STEP','LOAD','MAPPED','SURVIVOR')]
        if marked and 'RESPONSE' in f:
            # Claims list ground then vessel. Commands list vessel then ground.
            require(f['RESPONSE'] == identity[::-1], f'wrong response recipient at {k}')
        require(host[5] == step[0] and s[15] == step[1], f'longitudinal velocity at {k}')
        require(min(load[12:]) >= 0 and step[3] >= 0, f'negative mass or work at {k}')
        native, m, after, total = mapped[:4]
        i, new_i = s[6], s[19]
        require(host[24] == native >= m >= after > 0 and host[25] > 0 and i >= new_i > 0,
                f'nonphysical mass or inertia at {k}')
        require(mass is None or (m == mass and i == inertia), f'survivor changed at {k}')
        mass, inertia = after, new_i
        speed, spin = s[13:16], s[16:19]
        j, torque = load[:3], load[3:6]
        require(math.dist(j, [a+b for a,b in zip(load[6:9],load[9:12])]) < .001,
                f'ground and debris momentum at {k}')
        require(math.dist(j, [m*x for x in sub(s[:3],speed)]) < .001
                and math.dist(torque, [i*x for x in sub(s[3:6],spin)]) < .01, f'impulse at {k}')
        work = .5*(m*(math.hypot(*s[:3])**2-math.hypot(*speed)**2)
                   + i*(math.hypot(*s[3:6])**2-math.hypot(*spin)**2))
        require(abs(work-step[3]) < .01 and abs(sum(load[13:])-work) < .01, f'work at {k}')
        spent += step[3]
        exported += .5*((m-after)*math.hypot(*speed)**2+(i-new_i)*math.hypot(*spin)**2)
        require(abs(exported-total) < .01, f'export at {k}')
        start, end = host[-4:], s[-4:]
        require(all(abs(math.hypot(*q)-1) < 1e-8 for q in (start,end)), 'invalid orientation')
        arm = sub(s[7:10],host[26:29])
        require(previous_arm is None or previous_arm == s[10:13], f'discontinuous origin at {k}')
        previous_arm = arm
        offset = rotate(start,arm)
        turn = [-x/i for x in torque]
        dv = sub([-x/m for x in j],cross(turn,offset))
        jump = cross(host[6:9],rotate(start,sub(s[10:13],arm)))
        require(math.dist(jump, mapped[10:13]) < 1e-8, f'origin correction at {k}')
        sweep = cross(spin,sub(rotate(end,arm),offset))
        expected = [60*native*(a+b-c) for a,b,c in zip(dv,jump,sweep)]
        require(math.dist(expected, mapped[4:7]) < .01
                and math.dist([60*host[25]*x for x in turn], mapped[7:10]) < .01,
                f'native force or torque at {k}')
        require(('RESPONSE' in f) == (step[3] > 0 or any(mapped[4:10])), f'response count at {k}')
    require(mass is not None, 'no complete steps')
    return Result(sum('STEP' in f for f in frames.values()), spent, exported, mass)


if __name__ == '__main__':
    with open(sys.argv[1]) as stream:
        print(json.dumps(measure(stream)._asdict()))
