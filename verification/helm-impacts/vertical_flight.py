"""Strict check for an uninterrupted, untowed, seated underside strike and fall.

Checks measured intervals only. The final support command has no successor.
The world census and client video remain independent acceptance checks.
"""
from collections import Counter
import json
import math
import sys

import fall_balance
import host_balance
import scheduled_loads
import owned_receipts


def require(condition, message):
    if not condition:
        raise ValueError(message)


def check_terrain_owner(lines, *, require_registry=False):
    """A second ship may remain visible after the pair filter is released."""
    owner = current = ground_id = registration = None
    world = 'minecraft:dimension:minecraft:overworld'
    registry = None
    seen = set()
    mapped, identities = {}, {}
    strict = any('LAND MAPPED ' in l or 'LAND IDENTITY ' in l for l in lines)

    def complete():
        if strict and current is not None:
            # VS reports claims only for filtered bodies. The other visible
            # ship must be present in both observations and have no claim.
            require(seen == identities.keys() and mapped.keys() == {owner}, 'incomplete identity evidence')
            for ship in seen:
                sampled, live = identities[ship]
                if ship != owner:
                    require(0 <= sampled <= live, 'invalid observer generation')
                    continue
                first, at_filter = mapped[ship]
                require(first == sampled and 0 <= first <= at_filter <= live, 'inconsistent motion generations')

    for line in lines:
        if 'VCGROUND IDS ' in line:
            data = line.partition('VCGROUND IDS ')[2].strip()
            require(data.startswith('{') and data.endswith('}'), 'invalid ground registry')
            registry = {}
            for item in data[1:-1].split(', '):
                name, value = item.split('=')
                require(name and name not in registry, 'duplicate ground registration')
                registry[name] = int(value)
            require(registration is None or registry.get(world) == registration[1],
                    'terrain changed during contact')
            continue
        proof = line.partition('VCGROUND HIT ')[2].split()
        if proof:
            require(owner is None and registration is None and len(proof) >= 8,
                    'misplaced or incomplete ground observation')
            step, candidate, registered = int(proof[0]), int(proof[2]), int(proof[3])
            require(proof[1] == world and registry is not None and registry.get(world) == registered,
                    'unconfirmed overworld terrain')
            require(candidate == registered and proof[4] == 'true' and 0 <= float(proof[7]) < math.inf,
                    'ground ray disagrees with registration')
            registration = step, registered
            continue
        p = line.partition('LAND ')[2].split()
        if not p:
            continue
        if p[0] == 'CLAIM':
            require(owner is None and len(p) == 9 and p[1] == 'true', 'invalid claim')
            first, owner = int(p[2]), int(p[5])
            ground_id = int(p[4])
            if registration is not None:
                require(registration == (first, ground_id), 'unverified ground claim')
            require(owner != ground_id and 0 < float(p[3]) < math.inf, 'invalid ground binding')
        elif p[0] == 'INPUT':
            require(owner is not None and len(p) >= 2, 'unclaimed interval')
            step = int(p[1])
            require(step == (first if current is None else current + 6)
                    and (current is None or owner in seen), 'missing ground witness')
            complete()
            current = step
            seen.clear()
            mapped.clear()
            identities.clear()
        elif p[0] == 'MAPPED':
            require(len(p) == 7 and int(p[1]) == current, 'wrong filter snapshot')
            ship = int(p[2])
            require(ship not in mapped and p[3] == ('true' if ship == owner else 'false')
                    and int(p[4]) == 0, 'wrong live terrain binding')
            mapped[ship] = int(p[5]), int(p[6])
        elif p[0] == 'IDENTITY':
            require(len(p) == 6 and int(p[1]) == current and p[3] == 'true', 'body changed during solve')
            ship = int(p[2])
            require((ship != owner or ship in mapped) and ship not in identities, 'ambiguous body')
            identities[ship] = int(p[4]), int(p[5])
        elif p[0] == 'WITNESS':
            require(len(p) == 5 and int(p[1]) == current, 'wrong ground interval')
            ship = int(p[2])
            require(ship != ground_id, 'ground was also a visible ship')
            require(ship not in seen and p[3] == ('true' if ship == owner else 'false')
                    and int(p[4]) == 0, 'misattributed terrain ownership')
            seen.add(ship)
        elif p[0] == 'MISSING':
            raise ValueError('missing native filter')
    complete()
    require(registration is not None or (registry is None and not require_registry), 'missing ground observation')
    require(current is not None and owner in seen, 'missing final ground witness')


def ground(lines):
    measured = []
    last = None
    last_static = None
    for line in lines:
        p = line.partition('LAND ')[2].split()
        if not p:
            continue
        require(p[0] not in ('TOW', 'MISSING', 'FAULT', 'RETURN', 'AIR_DISABLED'), 'interrupted, assisted or modified fall')
        if p[0] == 'INPUT':
            last = int(p[1])
        elif p[0] == 'STATIC':
            last_static = int(p[1])
        if p[0] in ('INPUT', 'STEP', 'SPRING', 'LOAD', 'STATIC'):
            measured.append((p[0], int(p[1]), line))
    require(last is not None and last_static == last, 'missing terminal support')
    require([kind for kind, step, _ in measured if step == last] == ['INPUT', 'SPRING', 'STATIC'],
            'incomplete final support sample')
    rows = fall_balance.audit(line for kind, step, line in measured if step != last or kind == 'INPUT')
    require(len(rows) >= 120 and all(r.kind == 'support' for r in rows[-120:]),
            'need two continuous seconds of measured support')
    return rows


def require_motion(rows):
    for name in ('linear_error', 'angular_error'):
        worst = max(rows, key=lambda r: getattr(r, name))
        require(getattr(worst, name) < 1e-6,
                f'{name} {getattr(worst, name)} at {worst.step}')


def verify_landing(lines, rows, owner):
    # The instantaneous comparison holds arms fixed. In the measured
    # dispatch, local arms and torques rotate throughout the 20 substeps.
    measured = scheduled_loads.landing(lines, owner)
    require([r.step for r in measured] == [r.step for r in rows], 'incomplete dispatch history')
    for r in measured:
        require(r.linear < 1e-6 and r.angular < 1e-6, f'unexplained ground impulse at {r.step}')
    return max(r.linear for r in measured), max(r.angular for r in measured)


def verify_queues(lines):
    queued, mapped = set(), set()
    for line in lines:
        p = line.partition('VCQUEUE ')[2].split()
        if p:
            key = tuple(map(int, p[:2]))
            require(len(p) == 4 and key not in queued and all(0 <= float(v) < 1e-5 for v in p[2:]),
                    'mismatched or repeated queue')
            queued.add(key)
        p = line.partition('VCLOADMAP ')[2].split()
        if p:
            key = tuple(map(int, p[:2]))
            require(len(p) == 9 and key in queued and key not in mapped, 'unpaired queue')
            mapped.add(key)
    require(queued and mapped == queued, 'missing queue or mapping')
    return len(mapped)


def verify_survivors(rows):
    require(len(rows) >= 2 and rows[-1].survivor_error is None and rows[-1].energy_error is None,
            'missing end of survivor trace')
    measured = rows[:-1]
    for r in measured:
        require(r.survivor_error is not None and 0 <= r.survivor_error < 1e-6
                and r.energy_error is not None and math.isfinite(r.energy_error),
                f'unexplained survivor motion at {r.step}')
    return max(r.survivor_error for r in measured), math.fsum(r.energy_error for r in measured)


def survivor_census(lines, counts, saved=None, expected=None):
    """Reconcile receipts and the handoff by shipyard position, independent of log flush order."""
    def events(key):
        for line in lines:
            if key + ' ' in line:
                yield line.partition(key + ' ')[2].split()

    def block(state):
        # A pressure door can change state between surveys.
        require(state.startswith('Block{') and '}' in state, 'invalid block identity')
        return state[6:state.index('}')]

    def xyz(values):
        require(len(values) == 3, 'missing coordinates')
        return tuple(map(int, values))

    sides, stock, mass = {}, {}, {}
    for r in events('VCERODE STOCK'):
        at = xyz(r[1:])
        require(at not in sides and r[0] in ('0', '1'), 'invalid survey membership')
        sides[at] = int(r[0])
    for r in events('VCERODE MASS'):
        at = xyz(r[:3])
        require(len(r) == 5 and at not in mass and 0 < float(r[3]) < math.inf, 'invalid voxel mass')
        stock[at], mass[at] = block(r[4]), float(r[3])
    require(stock and sides.keys() == stock.keys(), 'incomplete voxel census')
    if expected is not None:
        require(Counter(sides.values()) == {0: expected, 1: expected}, 'incomplete hull survey')

    pair = [Counter(), Counter()]
    for i, r in enumerate(events('VCERODE LOSS')):
        at = xyz(r[3:])
        require(at in stock and int(r[1]) == i and int(r[2]) == sides[at], 'misattributed pair removal')
        pair[sides[at]][stock.pop(at)] += 1
    require([sum(c.values()) for c in pair] == counts, 'pair count mismatch')
    landing = {}
    for r in events('LAND HULL'):
        at = xyz(r[:3])
        require(len(r) == 4 and at not in landing, 'ambiguous landing geometry')
        landing[at] = block(r[3])
    require(landing == {at: name for at, name in stock.items() if sides[at] == 0}, 'wrong surviving hull')

    fall = Counter()
    for i, r in enumerate(events('LAND EDIT')):
        at = xyz(r[4:7])
        require(len(r) == 8 and r[1] == '0' and int(r[2]) == i and at in landing
                and stock.get(at) == block(r[7]), 'misattributed ground removal')
        fall[stock.pop(at)] += 1
    require(saved is not None, 'missing saved census')
    final = {}
    for line in saved:
        position, _, state = line.strip().partition('=')
        at = xyz(position.split(','))
        require(at not in final, 'duplicate saved position')
        final[at] = block(state)
    require(final == stock, 'saved cells disagree with paid removals')
    return dict(pair_blocks=pair, fall_blocks=fall, save_checked=saved is not None,
                surviving_kg=[math.fsum(mass[p] for p in stock if sides[p] == side) for side in (0, 1)])


def audit(lines, saved=None):
    def event(name):
        return [line.partition(name+' ')[2].split() for line in lines if name+' ' in line]

    require(len(event('KEY voidcraft.helm.up')) >= 2 and any('HELM X brake handled=true' in l for l in lines),
            'missing helm or brake')
    require(any('All dimensions are saved' in l for l in lines) and any('ASCENTTOUR DONE' in l for l in lines)
            and not any('ASCENTTOUR FAILED' in l or 'ASCENTTOUR DONE aborted' in l for l in lines), 'unfinished flight')
    pair = owned_receipts.audit(lines)
    counts = [sum(int(r[i]) for r in event('VCERODE EDIT')) for i in (2,3)]
    require(min(counts) > 0 and sum(counts) == pair.failures, 'missing damage on one hull')
    require(len(event('LAND HULL')) == 2436-counts[0], 'missing surviving material')
    claims = event('LAND CLAIM')
    require(len(claims) == 1 and claims[0][0] == 'true' and
            int(claims[0][1]) > int(event('VCERODE RETURN')[0][1]), 'missing independent ground claim')
    first = next((s for s in event('VCERODE STEP') if float(s[2]) > 0), None)
    require(first is not None, 'no ship strike')
    drive = next(r for r in event('VCERODE DRIVE') if r[0] == first[0])
    require(float(drive[5]) > float(drive[2]) and float(drive[17]) < float(drive[14]),
            'no ascending lower ship')
    check_terrain_owner(lines, require_registry=True)
    rows = ground(lines)
    steps = event('LAND STEP')
    active = [r for r in rows if r.model > 0]
    require(len(active) > 2, 'no progressive fall damage')
    y = next(float(r[5]) for r in event('LAND INPUT') if int(r[0]) == active[0].step)
    require(y < -10, 'missing high-speed descent')
    hits = event('LAND EDIT')
    require(len(hits) == int(steps[-1][11]) > 0 and len({r[0] for r in hits}) > 1 and
            all(int(r[2]) == i and r[1] == '0' for i,r in enumerate(hits))
            and len({tuple(r[4:7]) for r in hits}) == len(hits), 'invalid ground removals')
    require(all(abs(float(r[i])) < tol for r in steps for i,tol in enumerate((.01,.01,.001,.01),5)),
            'unbalanced contact')
    result = dict(pair_losses=counts, ground_losses=len(hits), descent=y,
                  work=math.fsum(r.model for r in active), completed_intervals=len(rows),
                  max_dv=max(r.linear_error for r in rows), max_dw=max(r.angular_error for r in rows))
    if event('VCLOADMAP') or event('VCLOAD') or event('LAND IDENTITY'):
        owner = int(claims[0][4])
        observers = {int(r[1]) for r in event('VCLOADMAP')} - {owner}
        require(len(observers) == 1, 'ambiguous pair')
        pair_rows = host_balance.audit(lines, require_submission=True, gravity_y=-10,
                                       ships=(owner, observers.pop()))
        require(len(pair_rows) > 1 and all(r.velocity_error is not None and r.velocity_error < 1e-6
                and r.spin_error is not None and r.spin_error < 1e-6 for r in pair_rows[:-1]),
                'unexplained ship impulse')
        result['instant_dv'], result['instant_dw'] = result['max_dv'], result['max_dw']
        result['max_dv'], result['max_dw'] = verify_landing(lines, rows, owner)
        result['pair_intervals'] = len(pair_rows) - 1
        if event('VCERODE TERMINAL') or event('VCQUEUE'):
            result['survivor_dv'], result['survivor_delta_j'] = verify_survivors(pair_rows)
        if event('VCQUEUE'):
            result['queue_observations'] = verify_queues(lines)
    else:
        require_motion(rows)
    result.update(survivor_census(lines, counts, saved, expected=2436))
    print(json.dumps(result))
    require(not pair.pending_at_last_load, 'pair still had pending edits')
    return result


if __name__ == '__main__':
    if len(sys.argv) != 3:
        sys.exit('usage: vertical_flight.py client.log census.txt')
    with open(sys.argv[1]) as source, open(sys.argv[2]) as saved:
        audit(source.read().splitlines(), saved)
