"""Compare the protected-floor trial with the next measured host state.

The trial records scalar inertia for an isotropic ship and a 60 Hz callback
every six recorder steps. Never turn an unexplained impulse into damage.
"""
from collections import namedtuple
import csv
import math
import sys
from typing import NamedTuple


class Interval(NamedTuple):
    step: int
    kind: str
    model: float
    contact: float
    external: float
    unknown: float
    mass_change: float
    change: float
    linear_error: float
    angular_error: float


GroundInterval = namedtuple('GroundInterval', Interval._fields + (
    'integration_work', 'unexplained_work', 'predicted_spin_error'))


def cross(a, b):
    return [a[i-2] * b[i-1] - a[i-1] * b[i-2] for i in range(3)]


def integrated_spin(a, moment):
    """Apply the measured drive and contact to the host's isotropic 20-step rotation."""
    omega, lever = a[7:10], a[16:19]
    force = [f / (60 * a[26]) for f in a[10:13]]
    torque = [t / (60 * a[26]) - m for t, m in zip(a[13:16], cross(lever, force))]
    for _ in range(20):
        arm = cross(lever, force)
        raw = [w + (arm[i] + torque[i] + moment[i] / a[26]) / 20 for i, w in enumerate(omega)]
        half = [w / 2400 for w in raw]
        norm2 = 1 + math.fsum(v*v for v in half)
        omega = [w / math.sqrt(norm2) for w in raw]
        # Rotate body-fixed vectors by the normalized (half, 1) quaternion.
        for vector in (lever, torque):
            once = cross(half, vector)
            twice = cross(half, once)
            for i in range(3):
                vector[i] += 2 * (once[i] + twice[i]) / norm2
    return omega


def compare(a, b, kind, model, applied):
    # Credit the recorded drive, gravity and the air forecast that was
    # actually used, without attributing all unexplained work to drag.
    external = [(a[10+i] + a[19+i]) / 60 for i in range(3)]
    external[1] -= 10 * a[25] / 60
    external.extend(a[13+i] / 60 + a[26] * a[22+i] for i in range(3))
    row = reconcile(a, b, kind, model, applied, external)
    # Preserve the direct ledger, then split its residual. Air is a forecast,
    # never a measured drive. Do not fit the integration term to the next state.
    spin = integrated_spin(a, applied[3:])
    direct = [a[7+i] + (a[13+i] / 60 + applied[3+i]) / a[26] for i in range(3)]
    correction = math.fsum(.5 * (a[7+i] + b[7+i]) * a[26] * (spin[i] - direct[i])
                           for i in range(3))
    error = math.dist(b[7:10], [spin[i] + a[22+i] for i in range(3)])
    if not math.isfinite(correction) or not math.isfinite(error):
        raise ValueError('invalid rotation forecast')
    return GroundInterval(*row, correction, row.unknown - correction, error)


def reconcile(a, b, kind, model, applied, external):
    work, drive, unknown, mass, change, residual = [], [], [], [], [], []
    for i, (p, q) in enumerate(zip(a[4:10], b[4:10])):
        j = 25 if i < 3 else 26
        mean = (p + q) / 2
        error = a[j] * (q - p) - applied[i] - external[i]
        work.append(-mean * applied[i])
        drive.append(mean * external[i])
        unknown.append(mean * error)
        mass.append(.5 * (b[j] - a[j]) * q * q)
        change.append(.5 * (b[j] * q * q - a[j] * p * p))
        residual.append(error / a[j])
    row = Interval(int(a[0]), kind, model, *map(math.fsum, (work, drive, unknown, mass, change)),
                   math.hypot(*residual[:3]), math.hypot(*residual[3:]))
    if not all(map(math.isfinite, row[2:])) or abs(
            row.external - row.contact + row.unknown + row.mass_change - row.change) > .01:
        raise ValueError(f"nonclosing host ledger at {row.step}")
    return row


def audit(lines):
    lengths = {'INPUT': 34, 'STEP': 16, 'LOAD': 17, 'STATIC': 18, 'SPRING': 4}
    frames = {}
    for line in lines:
        fields = line.partition('LAND ')[2].split()
        if not fields or fields[0] not in lengths:
            continue
        kind = fields[0]
        data = list(map(float, fields[1:]))
        if (len(data) != lengths[kind] or not all(map(math.isfinite, data)) or not data[0].is_integer()
                or (kind == 'INPUT' and min(data[25:27]) <= 0)):
            raise ValueError(f"invalid {kind}")
        frame = frames.setdefault(data[0], {})
        if kind in frame:
            raise ValueError(f"duplicate {kind} at {data[0]}")
        frame[kind] = data
    ordered = list(frames)
    if len(ordered) < 2 or frames[ordered[-1]].keys() != {'INPUT'}:
        raise ValueError("need the next measured input for every interval")
    result = []
    stored = 0.0
    for k, end in zip(ordered, ordered[1:]):
        frame = frames[k]
        if end != k + 6 or 'INPUT' not in frames[end]:
            raise ValueError(f"missing next state for {k}")
        _, before, after, loss = frame.pop('SPRING', (k, 0, 0, 0))
        if min(before, after, loss) < 0 or before != stored:
            raise ValueError(f"discontinuous spring energy at {k}")
        stored = after
        if frame.keys() == {'STEP', 'LOAD', 'INPUT'}:
            if after or loss != before:
                raise ValueError(f"unaccounted release at {k}")
            load = frame['LOAD']
            model = frame['STEP'][4]
            if min(load[14:]) < 0 or abs(model - math.fsum(load[14:])) > .01:
                raise ValueError(f"invalid material balance at {k}")
            kind = 'dynamic'
            applied = [-x for x in load[1:7]]
        elif frame.keys() == {'STATIC', 'INPUT'}:
            brake = frame['STATIC']
            a = frame['INPUT']
            kinetic = .5 * math.fsum(a[25 if i < 3 else 26] * v * v for i, v in enumerate(a[4:10]))
            if (loss or min(brake[7], brake[9]) < 0
                    or abs(kinetic + brake[8] + before - after - brake[7] - brake[9]) > .001):
                raise ValueError(f"invalid arrest balance at {k}")
            kind = 'support'
            model = 0.0
            applied = brake[1:7]
        else:
            raise ValueError(f"incomplete or conflicting frame at {k}")
        result.append(compare(frame['INPUT'], frames[end]['INPUT'], kind, model, applied))
    return result


def ridge(lines):
    """Close each ground ledger at the last measured host input before filter release."""
    rows, current = [], None
    start = None
    for line in lines:
        fields = line.partition('LAND ')[2].split()
        if not fields:
            continue
        kind = fields[0]
        if kind == 'CLAIM':
            if current is not None or fields[1:2] != ['true'] or len(fields) < 3:
                raise ValueError('invalid terrain acquisition')
            start, current = int(fields[2]), []
        elif kind == 'RETURN':
            if current is None or fields[1:2] != ['true'] or len(fields) < 3:
                raise ValueError('invalid terrain release')
            group = audit(current)
            if group[0].step != start or group[-1].step + 6 != int(fields[2]):
                raise ValueError('host measurements do not span ownership')
            rows.extend(group)
            current = None
        elif kind in ('INPUT', 'LOAD', 'STEP', 'STATIC', 'SPRING'):
            if current is None:
                raise ValueError('measurement outside terrain ownership')
            current.append(line)
        elif kind in ('FAULT', 'MISSING', 'UNCOVERED'):
            raise ValueError('interrupted terrain contact')
    if current is not None or not rows:
        raise ValueError('missing terrain release')
    return rows


class ForecastComparison(NamedTuple):
    reported: list
    forecast: list
    released: bool
    unmeasured: int | None


def _trend(history):
    if len(history) < 3:
        return history[-1]
    result = []
    for a, b, c in zip(*history):
        slope = min(abs(c-b), abs(b-a)) if (c-b) * (b-a) > 0 else 0
        result.append(c + math.copysign(slope, c-b))
    return result


def forecast_comparison(lines):
    """Score a single acquisition. An unfinished tail is diagnostic only."""
    events = []
    for line in lines:
        row = line.partition('LAND ')[2].split()
        if not row:
            continue
        if row[0] in ('FAULT', 'MISSING', 'UNCOVERED', 'STATIC', 'SPRING'):
            raise ValueError('not an isolated dynamic claim')
        if row[0] in ('CLAIM', 'INPUT', 'LOAD', 'STEP', 'REPORTED', 'RETURN'):
            events.append(row)
    if not events or events[0][:2] != ['CLAIM', 'true'] or len(events[0]) < 3:
        raise ValueError('missing acquisition')
    step = int(events[0][2])
    history, reported, forecast = [], [], []
    previous = None
    i = 1
    while i < len(events):
        if i + 1 >= len(events) or events[i][:2] != ['REPORTED', str(step)] or (
                events[i+1][:2] != ['INPUT', str(step)]):
            raise ValueError('incomplete host sample')
        raw = list(map(float, events[i][2:]))
        state = list(map(float, events[i+1][1:]))
        if len(raw) != 3 or not all(map(math.isfinite, raw)) or len(state) != 34:
            raise ValueError('invalid host measurement')
        if previous is not None:
            prior, load = previous
            residual = [((state[4+j] - prior[4+j]) * prior[25] + load[1+j]) * 60
                        - prior[10+j] + (10 * prior[25] if j == 1 else 0) for j in range(3)]
            history = history[-2:] + [residual]
        estimate = _trend(history) if history else raw
        if not math.dist(state[19:22], estimate) < .001:
            raise ValueError('forecast differs from prior motion')
        forecast.append('LAND ' + ' '.join(events[i+1]))
        reported.append('LAND INPUT ' + ' '.join(map(str, state[:19] + raw + state[22:])))
        i += 2
        if i == len(events):
            break
        if events[i][0] == 'RETURN':
            if events[i][:3] != ['RETURN', 'true', str(step)] or i+1 != len(events):
                raise ValueError('invalid return or another claim')
            return ForecastComparison(audit(reported), audit(forecast), True, None)
        if i + 1 >= len(events) or events[i][:2] != ['STEP', str(step)] or (
                events[i+1][:2] != ['LOAD', str(step)] or len(events[i+1]) != 18):
            raise ValueError('incomplete contact load')
        if i+2 == len(events):
            break
        previous = state, list(map(float, events[i+1][1:]))
        for row in events[i:i+2]:
            reported.append('LAND ' + ' '.join(row))
            forecast.append(reported[-1])
        step += 6
        i += 2
    return ForecastComparison(audit(reported), audit(forecast), False, step)


if __name__ == '__main__':
    with open(sys.argv[1], encoding='utf-8') as source:
        if '--compare-forecast' in sys.argv[2:]:
            result = forecast_comparison(source)
            writer = csv.writer(sys.stdout)
            writer.writerow(('source', *GroundInterval._fields))
            for label, intervals in [('reported', result.reported), ('forecast', result.forecast)]:
                writer.writerows((label, *row) for row in intervals)
            if not result.released:
                raise SystemExit(f"incomplete claim at {result.unmeasured}, diagnostic intervals only")
            raise SystemExit(0)
        rows = ridge(source) if '--ridge' in sys.argv[2:] else audit(source)
    writer = csv.writer(sys.stdout)
    writer.writerow(GroundInterval._fields)
    writer.writerows(rows)
