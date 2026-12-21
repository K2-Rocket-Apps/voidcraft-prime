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


class MotionResidual(NamedTuple):
    step: int
    body: int
    linear: float
    angular: float
    position: float
    rotation: float


def advance(v, w, mass, moment, q, loads, *, orientation=False, gravity_y=-10.):
    linear, angular, turn, _ = _integrate(v, w, mass, moment, q, loads, gravity_y)
    return turn if orientation else (linear, angular)


def _integrate(v, w, mass, moment, q, loads, gravity_y, observe=None, record=None):
    displacement = [0., 0., 0.]
    if min(mass, moment) <= 0 or abs(math.hypot(*q) - 1) > 1e-8:
        raise ValueError('invalid body')
    v, w = list(v), list(w)
    for _ in range(20):
        f, t = [0., gravity_y * mass, 0.], [0., 0., 0.]
        for kind, vec, arm in loads:
            a = rotate(q, vec) if kind.startswith('R') else vec
            out = t if kind.endswith('T') else f
            for i in range(3):
                out[i] += a[i]
            if arm:
                m = cross(rotate(q, arm), a)
                for i in range(3):
                    t[i] += m[i]
        if observe is not None:
            initial = v + w
        v = [x + y / (1200 * mass) for x, y in zip(v, f)]
        for i in range(3):
            displacement[i] += v[i] / 1200
        raw = [x + y / (1200 * moment) for x, y in zip(w, t)]
        scale = math.hypot(2400., *raw)
        w = [x * 2400 / scale for x in raw]
        if observe is not None:
            observe(initial, v + w, q, f + t, raw)
        axis = [x / scale for x in raw]
        s = 2400 / scale
        turn = cross(axis, q[:3])
        q = [s*q[i] + q[3]*axis[i] + turn[i] for i in range(3)] + [
            s*q[3] - math.fsum(axis[i]*q[i] for i in range(3))]
        if record is not None:
            record(displacement, q)
    if not all(map(math.isfinite, v + w)):
        raise ValueError('invalid integration')
    return v, w, q, displacement


def pair(lines, ids):
    return audit(lines, ids, landing=False)


def ground(lines, ids):
    return audit(lines, ids, landing=True)


def coupled(lines, ids):
    """Integrated zero-gravity pair. MOTION is sampled before native integration.

    Compare host velocities to the next observed sample. Use the wrapper's
    actual force queues, including both applied thrust and any response.
    """
    return audit(lines, ids, landing=False, coupled_space=True)


def classic_path(lines, ids, first, last):
    """Replay measured zero-gravity loads through Classic's 20 velocity updates.

    Keyed by local solver interval. Require the following observed host sample,
    including any origin rebase, to agree before using the reconstructed path.
    """
    if first > last:
        raise ValueError('empty substep range')
    path = {}

    def save(step, side, origin, local, travel, rotation):
        if first <= step <= last:
            point = [a+b for a, b in zip(origin, travel)]
            path.setdefault(step, [[], []])[side].append(point + local + rotation)

    rows = audit(lines, ids, landing=False, coupled_space=True, on_pose=save)
    if list(path) != list(range(first, last+1)):
        raise ValueError('incomplete substep range')
    host = {int(s.split()[0]): int(s.split()[1]) for line in lines
            if (s := line.partition('VCPAIR LOCAL ')[2])}
    for row in rows:
        if host[row.step] in path and (row.linear > 1e-6 or row.angular > 1e-8
                or row.position > 1e-5 or row.rotation > 1e-7):
            raise ValueError(f'unverified substeps at {row.step}')
    return {k: list(zip(*sides, strict=True)) for k, sides in path.items()}


def audit(lines, ids, *, landing, coupled_space=False, on_pose=None):
    if len(ids) != 2 or ids[0] == ids[1]:
        raise ValueError('need distinct native bodies')
    frames, loads = {}, {}
    local = {}
    current = None
    last = None
    for line in lines:
        record = line.partition('LAND ' if landing else 'VCERODE ')[2].split()
        if coupled_space:
            row = line.partition('VCPAIR ')[2].split()
            if row[:1] == ['LOCAL']:
                step, tick = map(int, row[1:])
                if step in local or (local and tick != local[next(reversed(local))]+1):
                    raise ValueError('invalid local step sequence')
                local[step] = tick
            elif row[:1] == ['MOTION']:
                step, closing, *pose = row[1:]
                if len(pose) != 18 or int(step) not in local or not math.isfinite(float(closing)):
                    raise ValueError('missing host pose')
                record = ['DRIVE', step, *pose[6:], *pose[:6]]
            elif record[:1] == ['DRIVE']:
                raise ValueError('mixed host formats')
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
    if coupled_space and (list(local) != list(frames) or any(
            set(f) != {'EXTERNAL', 'HOST', 'DRIVE', 'INPUT'} for f in frames.values())):
        raise ValueError('missing pair sample')
    out = []
    for k, end in zip(frames, list(frames)[1:]):
        if end <= k or (not coupled_space and end != k + 6) or k not in loads:
            raise ValueError(f'missing sample or batch at {k}')
        batch = loads[k]
        for body in ids[:1] if landing else ids:
            if not coupled_space and not batch[body]:
                raise ValueError(f'missing native loads at {k} on body {body}')
        if landing:
            a, b = frames[k], frames[end]
            v, w = advance(a[3:6], a[6:9], a[24], a[25], a[29:33], batch[ids[0]])
            out.append(Residual(k, ids[0], math.dist(v, b[3:6]), math.dist(w, b[6:9])))
            continue
        if set(frames[k]) != {'EXTERNAL', 'HOST', 'DRIVE', 'INPUT'} or 'DRIVE' not in frames[end]:
            raise ValueError('incomplete pair frame')
        before, after = frames[k], frames[end]['DRIVE']
        start = before['DRIVE']
        for i, body in enumerate(ids):
            j = i*3
            def capture(displacement, orientation):
                on_pose(local[k], i, start[12+j:15+j], before['HOST'][j:j+3], displacement, orientation)

            velocity, spin, q, travel = _integrate(
                start[j:j+3], start[6+j:9+j], before['EXTERNAL'][i], before['HOST'][6+i],
                before['INPUT'][18+4*i:22+4*i], batch[body], 0. if coupled_space else -10.,
                record=capture if on_pose is not None else None)
            linear = math.dist(velocity, after[j:j+3])
            angular = math.dist(spin, after[6+j:9+j])
            if not coupled_space:
                out.append(Residual(k, body, linear, angular))
                continue
            # Compare the same model point across a native centre-of-mass rebuild.
            # Rotation is measured in radians and respects the quaternion double cover.
            nxt = frames[end]
            target = nxt['INPUT'][18+4*i:22+4*i]
            if abs(math.hypot(*target)-1) > 1e-8:
                raise ValueError('invalid measured rotation')
            chord = min(math.dist(target, q), math.dist(target, [-v for v in q]))
            rotation = 4*math.asin(chord/2)
            shift = [nxt['HOST'][j+t] - before['HOST'][j+t] for t in range(3)]
            world = rotate(target, shift)
            predicted = [start[12+j+t] + travel[t] + world[t] for t in range(3)]
            position = math.dist(predicted, after[12+j:15+j])
            out.append(MotionResidual(k, body, linear, angular, position, rotation))
    if not out:
        raise ValueError('no measured intervals')
    return out


def before_contact(lines, step, ships):
    """Split contact commands from forces already scheduled before the solve."""
    by_ship, incoming, outgoing, _ = split_loads(lines, step)
    frame = {}
    for line in lines:
        p = line.partition('VCERODE ')[2].split()
        if p and p[0] in ('INPUT', 'EXTERNAL', 'MAPPED') and int(p[1]) == step:
            if p[0] in frame:
                raise ValueError('duplicate frame')
            frame[p[0]] = list(map(float, p[2:]))
            if len(frame[p[0]]) != dict(INPUT=28, EXTERNAL=8, MAPPED=12)[p[0]] or not all(
                    map(math.isfinite, frame[p[0]])):
                raise ValueError("invalid scheduled frame")
    # The wrapper only emits ADD for an actual command. A resting target
    # can have none. Require the independent queue comparison and a zero
    # native force and moment for that same body on that exact step.
    if len(incoming) < 2:
        for ship, (body, expected) in by_ship.items():
            if body in incoming or any(expected):
                continue
            checks = [line.partition('VCQUEUE ')[2].split() for line in lines if 'VCQUEUE ' in line]
            checks = [row for row in checks if row[:2] == [str(step), str(ship)]]
            if len(checks) == 1 and len(checks[0]) == 4 and all(float(v) == 0 for v in checks[0][2:]):
                incoming[body] = []
    if (set(by_ship) != set(ships) or len(set(ships)) != 2 or len(ships) != 2
            or len(incoming) != 2 or {v[0] for v in by_ship.values()} != incoming.keys()
            or not outgoing.keys() <= incoming.keys() or not {'INPUT', 'EXTERNAL'} <= frame.keys()):
        raise ValueError(f'incomplete body binding at {step}')
    result = []
    for side, ship in enumerate(ships):
        body, expected = by_ship[ship]
        i = side * 3
        q = frame['INPUT'][18+4*side:22+4*side]
        force, torque = total_loads(incoming[body], q)
        if not (math.dist(force+torque, expected) < 1e-5 and
                math.dist(force, frame['EXTERNAL'][2+i:5+i]) < 1e-5):
            raise ValueError(f'incorrect external force or torque at {step}')
        mapped = frame.get('MAPPED', [0.]*12)
        check_reaction(outgoing.get(body, ()), mapped, i, step)
        result.append(incoming[body])
    return result


def split_loads(lines, step):
    by_ship, incoming, outgoing = {}, {}, {}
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
    return by_ship, incoming, outgoing, dispatch


def total_loads(loads, q):
    force, torque = [0.]*3, [0.]*3
    for kind, vec, arm in loads:
        load = rotate(q, vec) if kind == 'RT' else vec
        total = torque if kind.endswith('T') else force
        for j in range(3):
            total[j] += load[j]
        if arm:
            torque = [x+y for x, y in zip(torque, cross(rotate(q, arm), vec))]
    return force, torque


def check_reaction(commands, mapped, i, step):
    wanted = {key: mapped[j:j+3] for key, j in [('P', i), ('T', i+6)] if any(mapped[j:j+3])}
    for key, vec, arm in commands:
        if (key not in wanted or math.hypot(*arm) > 1e-6 or
                not math.dist([x/60 for x in vec], wanted.pop(key)) < 1e-6):
            raise ValueError(f'wrong or repeated contact load at {step}')
    if wanted:
        raise ValueError(f'missing reaction at {step}')


def landing(lines, owner):
    """Predict the falling body's next state from scheduled external loads and the proposed impulse."""
    grouped, inputs, applied = {}, {}, {}
    for line in lines:
        p = line.partition('LAND ')[2].split()
        if p and p[0] in ('INPUT', 'LOAD', 'STATIC'):
            k = int(p[1])
            data = list(map(float, p[2:]))
            if not all(map(math.isfinite, data)):
                raise ValueError('nonfinite ground observation')
            if p[0] == 'INPUT':
                if k in inputs or len(data) != 33:
                    raise ValueError('invalid ground input')
                inputs[k] = data
            else:
                if k in applied or len(data) < 6:
                    raise ValueError('invalid ground reaction')
                applied[k] = data[:6] if p[0] == 'STATIC' else [-v for v in data[:6]]
        words = line.partition('VCLOAD ')[2].split()
        binding = line.partition('VCLOADMAP ')[2].split()
        if words or binding:
            key = int(words[2] if words else binding[0])
            grouped.setdefault(key, []).append(line)
    result = []
    for k in list(inputs)[:-1]:
        if k+6 not in inputs or k not in applied:
            raise ValueError('missing ground interval')
        group = grouped.get(k, [])
        mapping, incoming, outgoing, batch = split_loads(group, k)
        if owner not in mapping or len(mapping) != len({m[0] for m in mapping.values()}):
            raise ValueError('ambiguous native owner')
        body, expected = mapping[owner]
        fence = [n for n, line in enumerate(group) if f'VCLOAD END {batch} {k} ' in line]
        if (len(fence) != 1 or group[fence[0]].split()[-2:] != ['1', str(1/60)]
                or any('VCLOAD ADD ' in l or 'VCLOADMAP ' in l for l in group[fence[0]+1:])
                or not outgoing.keys() <= {body}):
            raise ValueError(f'invalid ground dispatch {k}')
        a, b = inputs[k], inputs[k+6]
        # A stationary body can have no nonzero loads before support.
        if body not in incoming and (any(expected) or any(a[9:15])):
            raise ValueError(f"missing external force at {k}")
        incoming.setdefault(body, [])
        q = a[29:33]
        force, torque = total_loads(incoming[body], q)
        if (not math.dist(force+torque, expected) < 1e-5 or not math.dist(expected, a[9:15]) < 1e-5
                or any(a[18:24])):
            raise ValueError(f'unexplained force at {k}')
        impulse, moment = applied[k][:3], applied[k][3:]
        check_reaction(outgoing.get(body, ()), impulse + [0.]*3 + moment, 0, k)
        trial = incoming[body] + [('F', [60*x for x in impulse], []), ('T', [60*x for x in moment], [])]
        v, w = advance(a[3:6], a[6:9], a[24], a[25], q, trial)
        result.append(Residual(k, body, math.dist(v, b[3:6]), math.dist(w, b[6:9])))
    if not result:
        raise ValueError('missing measured landing')
    return result
