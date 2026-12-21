"""Necessary live acceptance checks, independent of pilot timing or commanded speed."""
import argparse
import math
import re

from impact_ledger import audit
from hull_audit import landing_support


ROCK = {'minecraft:' + material for material in (
    'stone', 'deepslate', 'granite', 'diorite', 'andesite', 'tuff', 'calcite',
    'dripstone_block', 'sandstone', 'red_sandstone', 'basalt', 'blackstone')}



def rebound_errors(samples, step, context, paid, departing=False):
    """Isolated +Z helm pair only. Credit the entire outward tick, including late work."""
    response = [s for s, tick in samples if tick == context and s[1] == step]
    by_ship = {s[2]: s for s in response}
    if len(response) != 2 or set(by_ship) != {'1', '2'}:
        return ['missing pair motion or ambiguous callback']
    target, pilot = by_ship['1'], by_ship['2']
    if pilot[3][2] <= target[3][2]:
        return ['no axial approach at the response']
    separating = target[4][2] - pilot[4][2]
    if separating <= 0.35 and not departing:
        return []  # No immediate axial rebound. This does not certify coupling.
    if context not in paid or context + 1 not in paid:
        return ['missing response tick work counters']
    counters = [v for t, v in sorted(paid.items()) if t >= context]
    if any(a > b for left, right in zip(counters, counters[1:]) for a, b in zip(left, right)):
        return ['pair work counters regressed']
    first = sum(paid[context + 1]) - sum(paid[context])
    total = sum(counters[-1]) - sum(paid[context])
    print('axial separation m/s', separating, 'by outward tick J', first, 'observed J', total)
    if total <= 0 or 2 * first <= total:
        return ['at least half of pair work missing or paid after rebound']
    return []


def mountain_rebound_errors(context, frames):
    """Only the isolated +Z mountain approach. The trace precedes each tick's commits."""
    if context not in frames or context + 1 not in frames:
        return ['missing mountain response tick work counters']
    paid = [frame[1][1] for tick, frame in sorted(frames.items()) if tick >= context]
    if any(b < a for a, b in zip(paid, paid[1:])):
        return ['mountain work counters regressed']
    first = paid[1] - paid[0]
    total = paid[-1] - paid[0]
    print('mountain by outward tick J', first, 'observed J', total)
    if total <= 0 or 2 * first <= total:
        return ['at least half of mountain work missing or paid after rebound']
    return []


def verify(log, mode, minimum, require_excavation=False, require_shields_down=False, require_clear_pads=False):
    samples, measured, steps, errors = [], [], [], []
    controls, frames, paid = [], {}, {}
    ship = ground = None
    if require_excavation and mode != 'mountain':
        raise ValueError('excavation check requires a terrain-enabled mountain flight')
    missing = {}
    departures = {}
    excavation = {}
    if require_shields_down and mode != 'pair':
        raise ValueError('shield control check requires the two-ship helm run')
    if require_clear_pads and mode != 'pair':
        raise ValueError('pad check requires the two-ship helm run')
    shields = set()
    pads = set()
    sites = set()
    pending_pad = None
    cuts = {}
    tick = None
    drops = 0
    receipts = []
    separated = set()
    paid_before_separation = {}
    terrain_paid = {}
    support = []
    for line in log:
        if mode == "vertical" and any(key in line for key in ("plate centre cell(", "HELMCHANGE ", "HELMSIDE ", "HELMHIT ")):
            support.append(line)
        # The game can consume multiple physics callbacks before a single world commit.
        # Preserve the order of the game-thread separation and receipt notifications.
        if 'HELMAPART ' in line:
            key, _, _, _, count, *_ = line.split('HELMAPART ')[1].split()
            if int(count) >= 3:  # ContactEpisodeBook.SEPARATION_STEPS in recorded flights
                separated.add(key)
        if 'HELMSEPARATED ' in line:
            separated.add(line.split('HELMSEPARATED ')[1].split()[0])
        if 'HELMPAID ' in line:
            key, _, when, a, b, _ = line.split('HELMPAID ')[1].split()
            if require_excavation:
                slot = key, int(when)
                terrain_paid[slot] = terrain_paid.get(slot, 0) + int(b)
            if key not in separated:
                paid_before_separation[key] = paid_before_separation.get(key, 0) + int(a) + int(b)
        if any(marker in line for marker in ('HELMBALANCE ', 'HELMPAID ', 'HELMENERGY ',
                                             'HELMSPLIT ', 'HELMPAGE ', 'HELMSUPPRESSED ')):
            receipts.append(line)
        if require_clear_pads:
            if 'HELMHIT ' in line and '/ground' in line:
                errors.append('ground contact in free-flight pair')
            if not controls:
                site = re.search(r'\[SPAWN\] Arena: x=0 y=-?\d+ z=(-?\d+) .*?pads at y=(-?\d+);', line)
                if site:
                    sites.add((int(site[1]) - 22, int(site[2])))
                if 'No blocks were filled' in line:
                    pending_pad = None
            if not controls and 'ASCENTTOUR command /fill ' in line:
                cmd = line.split('ASCENTTOUR command /fill ')[1].strip()
                match = re.fullmatch(r'-14 (-?\d+) (-?\d+) 14 \1 (-?\d+) minecraft:air replace minecraft:packed_ice', cmd)
                pending_pad = None
                if match and int(match[3]) - int(match[2]) == 56:
                    pending_pad = int(match[2]), int(match[1])
            if pending_pad is not None and 'ASCENTTOUR reply overlay=false: Successfully filled ' in line:
                if line.rstrip().endswith('Successfully filled 1653 block(s)'):
                    pads.add(pending_pad)
                pending_pad = None
        if require_shields_down and 'ASCENTTOUR reply overlay=false: ' in line:
            reply = line.split('ASCENTTOUR reply overlay=false: ', 1)[1].strip()
            ack = re.match(r'collision shields ship=([12]) up=(true|false)\b', reply)
            if ack:
                if ack[2] == 'false':
                    shields.add(ack[1])
                else:
                    shields.discard(ack[1])
                    if controls:
                        errors.append('shields raised after helm input')
            activity = re.match(r'kinetic shields #672: held=(\d+) overloaded=(\d+)', reply)
            if activity and any(map(int, activity.groups())):
                failure = 'kinetic shields active during isolated run'
                if failure not in errors:
                    errors.append(failure)
        if mode == 'pair' and ('SUITCONTROL ' in line or 'ASCENTTOUR HELM UP ' in line or controls and
                               ('ASCENTTOUR KEY ' in line or 'ASCENTTOUR SLIDER ' in line)):
            if 'extra helm input in straight pair flight' not in errors:
                errors.append('extra helm input in straight pair flight')
        if 'ASCENTTOUR KEY ' in line and ' pressed' in line and 'not pressed' not in line:
            if require_clear_pads and not controls:
                starts = {z for z, _ in pads}
                # Older space recordings have no arena line and used fixed Y=120.
                located = pads == sites if sites else all(y == 120 for _, y in pads)
                if not located or len(pads) != 2 or 56 not in starts or min(starts) >= 0:
                    errors.append('missing both complete pad removals before helm input')
            if require_shields_down and not controls and shields != {'1', '2'}:
                errors.append('shields not confirmed down for both Voidcraft ship keys before helm input')
            controls.append(line.split('KEY ')[1].split()[0])
        if 'HELMSTEP ' in line:
            fields = line.split('HELMSTEP ')[1].split()
            xyz = [float(n) for n in re.findall('[xyz]=([-+0-9.E]+)', line)]
            if len(xyz) >= 9:
                steps.append((math.dist(xyz[3:6], xyz[6:9]), int(fields[0]), fields[1],
                              xyz[3:6], xyz[6:9], fields[2:5]))
        if require_excavation and 'HELMEXCAVATION ' in line:
            material, cost = line.split('HELMEXCAVATION ')[1].split()
            cuts.setdefault(tick, []).append((material, int(cost)))
        if 'HELMTRACE ' in line:
            tick = int(line.split('HELMTRACE ')[1].split()[0])
            dropped = re.search(r'\bOVERRUN=(\d+)', line)
            if controls and dropped:
                drops += int(dropped.group(1))
            if controls:
                for kind, n in re.findall(r'\b(STALE_FRAME|STEP_GAP)=(\d+)', line):
                    missing[kind] = missing.get(kind, 0) + int(n)
            samples.extend((s, tick) for s in steps)
            steps.clear()
            ship = re.search(r'ship crash #669: committed=(\d+).*?cellsA=(\d+) cellsB=(\d+)', line)
            ground = re.search(r'ground crash #651: committed=(\d+) joules=(\d+) cells=(\d+)', line)
            work = re.search(r'ship crash #669: committed=\d+ joulesA=(\d+) joulesB=(\d+)', line)
            if work:
                paid[tick] = tuple(map(int, work.groups()))
            if ship and ground:
                terrain = re.search(r'\bterrainJ=(\d+)', line[ground.end():])
                excavation[tick] = int(terrain[1]) if terrain else None
                frames[tick] = (tuple(map(int, ship.groups())), tuple(map(int, ground.groups())))
        if 'HELMHIT ' in line and ' MEASURED ' in line:
            step, _, speed, *_ = line.split('HELMHIT ')[1].split()
            bodies = re.search(r' bodies=(\d+)/(\d+|ground)\b', line)
            if bodies:
                key = int(step), frozenset(bodies.groups())
                marker = re.search(r' departure=(\S+)', line)
                speed_out = float(marker[1]) if marker else None
                departures.setdefault(key, []).append(speed_out)
            measured.append((int(step), float(speed), set(bodies.groups()) if bodies else None))
    if not samples or not ship or not ground:
        raise ValueError("incomplete server trace")
    for kind, count in sorted(missing.items()):
        if count:
            errors.append(f'incomplete physics after controls engaged {kind}={count}')
    if drops:
        errors.append(f'physics stream dropped {drops} steps after controls engaged')
    if mode == 'vertical':
        if controls.count('voidcraft.helm.up') != 2:
            errors.append('missing helm ascent')
        cases = [('underside', lambda s: s[2] == '2' and s[3][1] > 0, ship),
                 ('fall', lambda s: s[2] == '1' and s[3][1] < 0, ground)]
    elif mode == 'mountain':
        cases = [('mountain', lambda s: s[3][2] > 0, ground)]
    else:
        cases = [('pair', lambda s: s[3][2] > 0, ship)]
    if mode != 'vertical' and 'voidcraft.helm.forward' not in controls:
        errors.append('missing helm approach')
    # Historical recordings only support the cumulative checks below. Once any
    # receipt telemetry appears, a partial trace must not silently downgrade.
    episodes = []
    if receipts:
        try:
            episodes = audit(receipts)
        except ValueError as exc:
            errors.append(f'invalid episode ledger: {exc}')
    underside = None
    for label, eligible, receipt in cases:
        candidates = [(s, context) for s, context in samples if eligible(s)]
        if not candidates:
            errors.append(label + ' missing approach')
            continue
        sample, context = max(candidates, key=lambda pair: pair[0][0])
        delta, step, who, before, after, versions = sample
        if label == "fall":
            try:
                landing_support(support, step, versions[0])
            except ValueError as exc:
                errors.append(f"fall support check failed: {exc}")
        # The disposable world assigns Voidcraft ids 1 (target) and 2 (pilot).
        # A ground hit in the same physics step must never stand in for a pair.
        is_ground = label in ('fall', 'mountain')
        target = {who, 'ground'} if is_ground else {'1', '2'}
        if mode == 'vertical':
            if label == 'underside':
                underside = (step, context)
            elif underside is None or step <= underside[0] or context < underside[1]:
                errors.append('fall must follow the underside strike in the same flight')
        # A valid pilot sample cannot certify the geometry of the other ship.
        # Old openings can keep increasing the counters during a refused step.
        for body in sorted(target - {'ground'}):
            motion = [s for s, tick in samples if tick == context and s[1:3] == (step, body)]
            if len(motion) != 1:
                errors.append(f'{label} missing or ambiguous motion for ship {body} at {step}')
            elif any(not v.isdecimal() or int(v) == 0 for v in motion[0][5]):
                errors.append(f'{label} invalid geometry revision for ship {body} at {step}')
            elif len(set(motion[0][5])) != 1:
                errors.append(f'{label} geometry changed for ship {body} at {step}: {motion[0][5]}')
        speed = max((v for i, v, pair in measured if i == step and pair == target), default=0)
        # A hull pivoting around a cliff can leave the contact even though
        # its centre is still approaching. Treat simultaneous points as one
        # manifold. One outward corner cannot speak for a loaded neighbour.
        outgoing = departures.get((step, frozenset(target)), [])
        if any(v is not None for v in outgoing):
            if any(v is None or not math.isfinite(v) for v in outgoing):
                errors.append(f'{label} incomplete contact departure velocities')
            print(label, 'signed point speeds after response m/s', outgoing)
        departing = bool(outgoing) and all(v is not None and v > 0.35 for v in outgoing)
        if any(i == step and pair is None for i, _, pair in measured):
            print(label, 'legacy unbound witness', [v for i, v, pair in measured if i == step and pair is None])
        # HELMTRACE precedes driver execution. Give each ship one server turn
        # to publish its first receipt. Refuse gaps and cumulative-only proof.
        new_work = ()
        if all(t in frames for t in range(context, context + 3)):
            first = frames[context][int(is_ground)]
            last = frames[context + 2][int(is_ground)]
            new_work = tuple(end - start for start, end in zip(first, last))
        print(label, 'callback', step, 'ship', who, 'dv', delta, before, after, 'versions', versions,
              'tick', context, 'witness', speed, 'new', new_work, 'totals', receipt.groups())
        if speed < (minimum if label != 'fall' else 10) or not new_work or min(new_work) <= 0:
            errors.append(label + ' lacks a qualifying witness and committed work')
        terrain_episode = None
        if receipts:
            matches = [row for row in episodes if row['source'][0] == str(step)
                       and set(row['source'][1:]) == target and row['opened'] == context]
            if len(matches) != 1:
                errors.append(f'{label} missing unique episode at {step}')
            else:
                episode = matches[0]
                if episode['kinetic_drop'] is None:
                    errors.append(f'{label} lacks stable pre/post energy samples')
                key = episode['episode']
                if is_ground:
                    terrain_episode = key
                if key in separated and 2 * paid_before_separation.get(key, 0) <= episode['consumed']:
                    errors.append(f'{label} paid at least half of episode work after separation')
                outstanding = episode['pending'] + episode['reserved']
                if outstanding:
                    errors.append(f'{label} episode unsettled at end of capture ({outstanding} J)')
                if episode['first_tick'] <= 0:
                    errors.append(f'{label} missing episode payment on the response tick')
                if not is_ground and min(episode['by_next_tick_a'], episode['by_next_tick_b']) <= 0:
                    errors.append(f'{label} needs payments on both hulls by the next tick')
                if (mode == 'vertical' and (departing or label == 'fall' and after[1] > 0.35)
                        and 2 * episode['first_tick'] <= episode['consumed']):
                    errors.append(f'{label} paid at least half of episode work after rebound')
        if label == 'pair':
            errors.extend(rebound_errors(samples, step, context, paid, departing))
        if require_excavation:
            # As with hull counters, take a difference across the response and its next tick.
            # Only use this in the isolated, operator-enabled exposed-rock scenario.
            values = [excavation[k] for k in sorted(excavation) if k >= context]
            if not all(t in excavation for t in range(context, context + 3)) or None in values:
                errors.append('missing excavation counters')
            elif any(b < a for a, b in zip(values, values[1:])):
                errors.append('excavation counters regressed')
            elif excavation[context + 2] <= excavation[context]:
                errors.append('no fresh excavation by the next tick')
            else:
                # HELMTRACE precedes P8. Every successful edit between counters must
                # be paid in that interval. A tree or a snow cap cannot prove rock failure.
                rock = 0
                for t in (context, context + 1):
                    edits = cuts.get(t, [])
                    if (any(j <= 0 for _, j in edits)
                            or sum(j for _, j in edits) != excavation[t + 1] - excavation[t]):
                        errors.append('rock excavation receipts disagree with terrain work')
                    # In this isolated flight the exact terrain side of the selected
                    # episode must fund every cut in its own tick. Another contact's
                    # receipts or a later settlement cannot certify this approach.
                    if terrain_episode is not None and (
                            terrain_paid.get((terrain_episode, t), 0) != excavation[t + 1] - excavation[t]):
                        errors.append(f'rock payment mismatch for {terrain_episode} at {t}')
                    rock += sum(j for material, j in edits if material in ROCK)
                if rock <= 0:
                    errors.append('missing fresh rock excavation')
        if label == 'mountain' and (departing or after[2] < -0.35):
            errors.extend(mountain_rebound_errors(context, frames))
    if errors:
        raise SystemExit('FAIL ' + ', '.join(errors))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('file')
    parser.add_argument('mode', choices=['vertical', 'mountain', 'pair'])
    parser.add_argument('minimum', type=float)
    parser.add_argument('--require-excavation', action='store_true',
                        help='require fresh terrain work for an operator-enabled exposed-rock mountain run')
    parser.add_argument('--require-shields-down', action='store_true',
                        help='require server replies for both ships before the first pair flight input')
    parser.add_argument('--require-clear-pads', action='store_true',
                        help='require both complete staging pads removed and no ground contacts')
    args = parser.parse_args()
    with open(args.file) as log:
        verify(log, args.mode, args.minimum, args.require_excavation, args.require_shields_down,
               args.require_clear_pads)
