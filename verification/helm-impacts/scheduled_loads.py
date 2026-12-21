"""Audit an isolated two-ship trace at the Java physics wrapper boundary.

Supply the two native body indices in survey order, independently of VS
ship IDs. ADD contains every nonzero load recorded at the end of the
wrapper call. END marks dispatch to the host. Predictions never read
the next velocity, assumed drag or the solver's intended impulse.
"""
import math
from typing import NamedTuple

from host_balance import cross, rotate


class Residual(NamedTuple):
    step: int
    body: int
    linear: float
    angular: float


def advance(v, w, mass, moment, q, loads, *, orientation=False):
    if min(mass, moment) <= 0 or abs(math.hypot(*q) - 1) > 1e-8:
        raise ValueError('invalid body')
    v, w = list(v), list(w)
    for _ in range(20):
        f, t = [0., -10 * mass, 0.], [0., 0., 0.]
        for kind, vec, arm in loads:
            a = rotate(q, vec) if kind.startswith('R') else vec
            out = t if kind.endswith('T') else f
            for i in range(3):
                out[i] += a[i]
            if arm:
                m = cross(rotate(q, arm), a)
                for i in range(3):
                    t[i] += m[i]
        v = [x + y / (1200 * mass) for x, y in zip(v, f)]
        raw = [x + y / (1200 * moment) for x, y in zip(w, t)]
        scale = math.hypot(2400., *raw)
        w = [x * 2400 / scale for x in raw]
        axis = [x / scale for x in raw]
        s = 2400 / scale
        turn = cross(axis, q[:3])
        q = [s*q[i] + q[3]*axis[i] + turn[i] for i in range(3)] + [
            s*q[3] - math.fsum(axis[i]*q[i] for i in range(3))]
    if not all(map(math.isfinite, v + w)):
        raise ValueError('invalid integration')
    return q if orientation else (v, w)


def pair(lines, ids):
    return audit(lines, ids, landing=False)


def ground(lines, ids):
    return audit(lines, ids, landing=True)


def audit(lines, ids, *, landing):
    if len(ids) != 2 or ids[0] == ids[1]:
        raise ValueError('need distinct native bodies')
    frames, loads = {}, {}
    current = None
    last = None
    for line in lines:
        record = line.partition('LAND ' if landing else 'VCERODE ')[2].split()
        if landing and record and record[0] == 'INPUT':
            _, k, *raw = record
            if int(k) in frames or len(raw) != 33:
                raise ValueError('invalid landing sample')
            data = list(map(float, raw))
            if not all(map(math.isfinite, data)):
                raise ValueError('nonfinite landing sample')
            frames[int(k)] = data
        if landing:
            record = []
        if record and record[0] in ('HOST', 'EXTERNAL', 'INPUT', 'DRIVE'):
            name, step, *values = record
            frame = frames.setdefault(int(step), {})
            data = list(map(float, values))
            if (len(data) != dict(HOST=8, EXTERNAL=8, INPUT=28, DRIVE=18)[name]
                    or not all(map(math.isfinite, data)) or name in frame):
                raise ValueError('invalid native body sample')
            frame[name] = data
        p = line.partition('VCLOAD ')[2].split()
        if not p:
            continue
        kind, batch, step, *fields = p
        batch, step = int(batch), int(step)
        if last is not None and batch != last + 1:
            raise ValueError('dispatch gap')
        if current is None:
            current = (batch, step, {key: [] for key in ids})
        if current[:2] != (batch, step):
            raise ValueError('mixed batch')
        if kind == 'END':
            if len(fields) != 2 or int(fields[0]) != 1 or float(fields[1]) != 1/60:
                raise ValueError('wrong dispatch')
            if any(current[2].values()) and step in frames:
                if step in loads:
                    raise ValueError('multiple loaded batches')
                loads[step] = current[2]
            current, last = None, batch
        elif kind == 'ADD':
            body, key, *raw = fields
            vec = list(map(float, raw))
            if (key not in ('F', 'T', 'RF', 'RT', 'P') or int(body) not in ids
                    or len(vec) != (6 if key == 'P' else 3) or not all(map(math.isfinite, vec))):
                raise ValueError('invalid native load')
            current[2][int(body)].append((key, vec[:3], vec[3:]))
        else:
            raise ValueError('unknown wrapper event')
    if current is not None:
        raise ValueError('incomplete dispatch')
    out = []
    for k in list(frames)[:-1]:
        if k + 6 not in frames or k not in loads:
            raise ValueError(f'missing sample or batch at {k}')
        batch = loads[k]
        for body in ids[:1] if landing else ids:
            if not batch[body]:
                raise ValueError(f'missing native loads at {k} on body {body}')
        if landing:
            a, b = frames[k], frames[k+6]
            v, w = advance(a[3:6], a[6:9], a[24], a[25], a[29:33], batch[ids[0]])
            out.append(Residual(k, ids[0], math.dist(v, b[3:6]), math.dist(w, b[6:9])))
            continue
        if set(frames[k]) != {'EXTERNAL', 'HOST', 'DRIVE', 'INPUT'} or 'DRIVE' not in frames[k+6]:
            raise ValueError('incomplete pair frame')
        before, after = frames[k], frames[k+6]['DRIVE']
        start = before['DRIVE']
        for i, body in enumerate(ids):
            j = i*3
            v, w = advance(start[j:j+3], start[6+j:9+j], before['EXTERNAL'][i],
                           before['HOST'][6+i], before['INPUT'][18+4*i:22+4*i], batch[body])
            out.append(Residual(k, body, math.dist(v, after[j:j+3]), math.dist(w, after[6+j:9+j])))
    if not out:
        raise ValueError('no measured intervals')
    return out


def before_contact(lines, step, ships):
    """Split contact commands from forces already scheduled before the solve."""
    by_ship, incoming, outgoing = {}, {}, {}
    frame = {}
    dispatch = None
    for line in lines:
        p = line.partition('VCLOAD ADD ')[2].split()
        if p and int(p[1]) == step:
            batch, _, body, key, *raw = p
            if dispatch is not None and dispatch != batch:
                raise ValueError('multiple physics batches')
            dispatch = batch
            vec = list(map(float, raw))
            if (key not in ('P', 'T', 'RT', 'F') or len(vec) != (6 if key == 'P' else 3)
                    or not all(map(math.isfinite, vec))):
                raise ValueError('invalid force')
            target = outgoing if by_ship else incoming
            target.setdefault(int(body), []).append((key, vec[:3], vec[3:]))
        p = line.partition('VCLOADMAP ')[2].split()
        if p and int(p[0]) == step:
            ship, body = map(int, p[1:3])
            if ship in by_ship or len(p) != 9:
                raise ValueError('duplicate or incomplete binding')
            by_ship[ship] = body, list(map(float, p[3:]))
        p = line.partition('VCERODE ')[2].split()
        if p and p[0] in ('INPUT', 'EXTERNAL', 'MAPPED') and int(p[1]) == step:
            if p[0] in frame:
                raise ValueError('duplicate frame')
            frame[p[0]] = list(map(float, p[2:]))
            if len(frame[p[0]]) != dict(INPUT=28, EXTERNAL=8, MAPPED=12)[p[0]] or not all(
                    map(math.isfinite, frame[p[0]])):
                raise ValueError("invalid scheduled frame")
    if (set(by_ship) != set(ships) or len(set(ships)) != 2 or len(ships) != 2
            or len(incoming) != 2 or {v[0] for v in by_ship.values()} != incoming.keys()
            or not outgoing.keys() <= incoming.keys() or not {'INPUT', 'EXTERNAL'} <= frame.keys()):
        raise ValueError(f'incomplete body binding at {step}')
    result = []
    for side, ship in enumerate(ships):
        body, expected = by_ship[ship]
        i = side * 3
        q = frame['INPUT'][18+4*side:22+4*side]
        force, torque = [0.]*3, [0.]*3
        for kind, vec, arm in incoming[body]:
            load = rotate(q, vec) if kind == 'RT' else vec
            total = torque if kind.endswith('T') else force
            for j in range(3):
                total[j] += load[j]
            if arm:
                torque = [x+y for x, y in zip(torque, cross(rotate(q, arm), vec))]
        if not (math.dist(force+torque, expected) < 1e-5 and
                math.dist(force, frame['EXTERNAL'][2+i:5+i]) < 1e-5):
            raise ValueError(f'incorrect external force or torque at {step}')
        mapped = frame.get('MAPPED', [0.]*12)
        wanted = {key: mapped[j:j+3] for key, j in [('P', i), ('T', i+6)] if any(mapped[j:j+3])}
        for key, vec, arm in outgoing.get(body, ()):
            if (key not in wanted or math.hypot(*arm) > 1e-6 or
                    not math.dist([x/60 for x in vec], wanted.pop(key)) < 1e-6):
                raise ValueError(f'wrong or repeated contact load at {step}')
        if wanted:
            raise ValueError(f'missing reaction at {step}')
        result.append(incoming[body])
    return result
