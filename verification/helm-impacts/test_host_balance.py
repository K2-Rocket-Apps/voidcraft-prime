import math
import unittest

from host_balance import audit


def pair():
    # A 4 Ns contact between two 2 kg bodies exports the kinetic energy of one
    # detached kg. The second command must accelerate that survivor through
    # a host that still carries the failed cell.
    lines = [
        'VCERODE STOCK 0 0 0 0', 'VCERODE MASS 0 0 0 1 plate',
        'VCERODE STOCK 0 1 0 0', 'VCERODE MASS 1 0 0 1 plate',
        'VCERODE STOCK 1 2 0 0', 'VCERODE MASS 2 0 0 2 plate',
        'VCERODE LOSS 0 0 0 0 0 0']
    for k, a, b, m, j, work in [(0, 5, -5, 2, 4, 32), (6, 3, -3, 1, 2, 9), (12, 1, -2, 1, 0, 0)]:
        speed = f'{a} 0 0 {b} 0 0 '
        lines.extend([
            f'VCERODE DRIVE {k} ' + speed + '0 ' * 12,
            f'VCERODE ACTIVE {k} {m} 2 ' + '0 ' * 6 + speed + '0 ' * 6,
            f'VCERODE HOST {k} ' + '0 ' * 6 + '2 2',
            f'VCERODE INPUT {k} ' + '0 ' * 6 + speed + '0 ' * 6 + '0 0 0 1 ' * 2 + f'{m} 2',
            f'VCERODE SPIN {k} ' + '0 ' * 6,
            f'VCERODE EXPORTED {k} 1 2 4.5 0 3 0 0 ' + '0 ' * 9,
            f'VCERODE STEP {k} {a-b} {work} 1 0 0 0 3 100 2 2 ' + '0 ' * 12 + f'{j} 0 0'])
        if j:
            lines.append(f'VCERODE MAPPED {k} -4 0 0 {j} 0 0 ' + '0 ' * 6)
    return lines


class HostBalance(unittest.TestCase):
    def test_upward_drive_and_gravity_must_match_both_live_masses(self):
        # Two 2 kg native hosts. The left projected survivor is only 1 kg
        # after the first interval. Central air load supports half the right.
        controls = []
        for step in (0, 6, 12):
            controls.extend([f'VCERODE EXTERNAL {step} 2 2 0 20 0 0 10 0',
                             f'VCERODE AIR {step} 0 0 0 0 10 0'])
        self.assertEqual(audit(pair()), audit(pair() + controls, gravity_y=-10))
        for changed in (controls[1:], controls + controls[:1], controls[:-1],
                        [c.replace('2 2 0 20', '1 2 0 20') for c in controls],
                        [c.replace('0 10 0', '0 11 0') for c in controls]):
            with self.assertRaises(ValueError):
                audit(pair() + changed, gravity_y=-10)
        with self.assertRaises(ValueError):
            audit(pair() + controls, gravity_y=0)
        with self.assertRaises(ValueError):
            audit(pair(), gravity_y=-10)

    def test_owned_commands_must_match_the_adapter_and_be_submitted_once(self):
        replies = ['VCERODE PARITY 0 1e-9 0 0 0', 'VCERODE RESPONSE 0 balanced',
                   'VCERODE PARITY 6 0 0 0 5.76e-9', 'VCERODE RESPONSE 6 mapped']
        self.assertEqual(audit(pair()), audit(pair() + replies))
        for bad in (replies[1:], replies[:-1], replies + replies[:1], replies + replies[-1:],
                    replies + ['VCERODE RESPONSE 12 mapped'], replies + ['VCERODE INVALID 12'],
                    replies[:-1] + ['VCERODE RESPONSE 6 fallback'],
                    replies[1:] + ['VCERODE PARITY 0 0 nan 0 0'],
                    replies[1:] + ['VCERODE PARITY 0 0 0 1e-4 0']):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                audit(pair() + bad)


    def test_acceptance_precedes_publication_with_identical_prefixes(self):
        rows = []
        for line in pair():
            if ' MAPPED ' in line:
                k = int(line.split()[2])
                start, end, work = (0, 1, 32) if k == 0 else (1, 1, 9)
                step = rows.pop()
                rows.extend([f'VCERODE PRECHECK {k} true {work} {start}',
                             f'VCERODE SENT {k} true {start} {start}',
                             f'VCERODE REVIEWED {k} {start} {end} {work}', line,
                             f'VCERODE PARITY {k} 0 0 0 0', f'VCERODE RESPONSE {k} mapped', step])
            else:
                if ' STEP 12 ' in line:
                    rows.append('VCERODE REVIEWED 12 1 1 0')
                rows.append(line)
        self.assertEqual(audit(rows), audit(pair()))
        i = rows.index('VCERODE SENT 0 true 0 0')
        for replacement in ('', '0 false 0 0', '0 true 1 0', '0 true 0 1', '6 true 0 0', '0 true 0'):
            changed = rows.copy()
            changed[i] = 'VCERODE SENT ' + replacement if replacement else ''
            with self.subTest(replacement=replacement), self.assertRaises(ValueError):
                audit(changed)
        for pos in (i-1, i+1):
            changed = rows.copy()
            changed[i], changed[pos] = changed[pos], changed[i]
            with self.assertRaises(ValueError):
                audit(changed)
        with self.assertRaises(ValueError):
            audit(rows + [rows[i]])
        with self.assertRaises(ValueError):
            audit([s for s in rows if " SENT " not in s], require_submission=True)

    def test_rejected_or_late_preflight_cannot_certify_an_impulse(self):
        before = 'VCERODE PRECHECK 0 true 32 0'
        other = 'VCERODE PRECHECK 6 true 9 1'
        lines = []
        for line in pair():
            if 'MAPPED ' in line:
                first = 'MAPPED 0' in line
                k = 0 if first else 6
                step = lines.pop()
                lines.extend([before if first else other, line,
                              f'VCERODE PARITY {k} 0 0 0 0', f'VCERODE RESPONSE {k} mapped', step])
            else:
                lines.append(line)
        self.assertEqual(audit(pair()), audit(lines))
        for changed in [before.replace('true', 'false'), before.replace('32', '31'),
                        before.replace('32 0', '32 1'), before.replace(' 0 true', ' 6 true'), '', 'VCERODE PRECHECK 0 true nan 0']:
            with self.subTest(changed=changed), self.assertRaises(ValueError):
                audit([changed if line == before else line for line in lines])
        with self.assertRaises(ValueError):
            audit([line for line in lines if line != before] + [before])

    def test_physical_work_and_single_replacement(self):
        rows = audit(pair())
        self.assertEqual([r.work for r in rows], [32, 9, 0])
        self.assertEqual([r.exported for r in rows], [4.5, 0, 0])
        self.assertEqual([r.velocity_error for r in rows], [0, 0, None])
        self.assertEqual(rows[1].excess, 1)

    def test_survivor_drift_is_not_hidden_by_perfect_native_response(self):
        rows = audit([l.replace('ACTIVE 12 1 2 ' + '0 ' * 6 + '1 0 0',
                                'ACTIVE 12 1 2 ' + '0 ' * 6 + '2 0 0') for l in pair()])
        self.assertEqual(rows[1].velocity_error, 0)
        self.assertEqual(rows[1].survivor_error, 1)
        self.assertEqual(rows[1].energy_error, 1.5)
        self.assertIsNone(rows[-1].energy_error)

    def test_coast_rebase_requires_one_disclosed_command(self):
        data = pair() + ['VCERODE REBASE ' + str(k) + ' ' + '0 ' * 6 for k in (0, 6)]
        data += ['VCERODE REBASE 12 1 0 0 0 0 0']
        with self.assertRaises(ValueError):
            audit(data)
        data += ['VCERODE MAPPED 12 2 ' + '0 ' * 11]
        self.assertEqual(audit(data)[-1].work, 0)
        with self.assertRaises(ValueError):
            audit(data[:-1] + ['VCERODE MAPPED 12 4 ' + '0 ' * 11])
        with self.assertRaises(ValueError):
            audit(data[0:-3] + data[-2:])

    def test_coasting_with_a_rotating_survivor_arm(self):
        # A 1 m centre offset turns about Z at 1 rad/s. No mass changes
        # in this interval. The moving centre needs a linear correction
        # but no extra work or angular impulse.
        data = []
        for line in pair():
            row = line.split()
            if row[2] == '12':
                if row[1] == 'INPUT':
                    row[3], row[17], row[24] = '1', '1', '1'
                if row[1] in ('DRIVE', 'SPIN', 'ACTIVE'):
                    row[{'DRIVE': 11, 'SPIN': 5, 'ACTIVE': 19}[row[1]]] = '1'
            data.append(' '.join(row))
        omega = 1.
        angle = 0.
        for _ in range(20):
            angle += 2 * math.atan(omega/2400)
            omega /= math.hypot(1, omega/2400)
        x, y = 2 * math.sin(angle), 2 * (1 - math.cos(angle))
        command = f'VCERODE MAPPED 12 {x} {y} ' + '0 ' * 10
        self.assertEqual(audit(data + [command])[-1].work, 0)
        for other in ([], [command.replace(str(x), '0')], [command[:-2] + '1']):
            with self.assertRaises(ValueError):
                audit(data + other)

    def test_native_residual_is_visible(self):
        rows = audit([l.replace('DRIVE 12 1', 'DRIVE 12 0') for l in pair()])
        self.assertEqual(rows[1].velocity_error, 1)

    def test_inconsistent_receipts_and_duplicate_or_missing_commands(self):
        for old, new in [('ACTIVE 6 1', 'ACTIVE 6 2'), ('6 9 1', '6 11 1'),
                         ('EXPORTED 0 1 2 4.5', 'EXPORTED 0 1 2 5.5'),
                         ('MAPPED 0', 'SKIP 0'), ('MAPPED 6 -4', 'MAPPED 6 nan')]:
            with self.subTest(old=old), self.assertRaises(ValueError):
                audit([l.replace(old, new) for l in pair()])
        with self.assertRaises(ValueError):
            audit(pair() + [next(l for l in pair() if 'MAPPED' in l)])

    def test_reviewed_work_and_failure_prefix_must_reach_the_same_host_step(self):
        data = []
        reviews = {0: '0 1 32', 6: '1 1 9', 12: '1 1 0'}
        for line in pair():
            if ' STEP ' in line:
                k = int(line.split()[2])
                data.append(f'VCERODE REVIEWED {k} {reviews[k]}')
            data.append(line)
        # The live adapter maps the reaction before publishing STEP.
        for i, row in enumerate(data):
            if " MAPPED " in row:
                data[i-1], data[i] = row, data[i-1]
        self.assertEqual(audit(data), audit(pair()))
        first = 'VCERODE REVIEWED 0 0 1 32'
        index = data.index(first)
        for replacement in ('', '0 0 0 32', '0 1 1 32', '0 0 1 nan', '0 0 1 33', '6 0 1 32'):
            changed = data.copy()
            changed[index] = 'VCERODE REVIEWED ' + replacement if replacement else ''
            with self.subTest(replacement=replacement), self.assertRaises(ValueError):
                audit(changed)
        for bad in (data + [first], data + ['VCERODE REVIEWED 18 1 1 0'],
                    data[:index] + data[index+1:] + [first]):
            with self.assertRaises(ValueError):
                audit(bad)


class Position(unittest.TestCase):
    def test_previous_crash_passed_velocities_but_missed_the_hull(self):
        from host_balance import position_error
        from pathlib import Path
        lines = (Path(__file__).parent/'contact-replay'/'keel138-path.txt').read_text().splitlines()

        def extract(step):
            return {f[1]: list(map(float, f[2:])) for line in lines if line.startswith("VCERODE ")
                    and (f := line.split())[2] == str(step)}
        now, end = extract(26786), extract(26792)
        self.assertAlmostEqual(position_error(now, end, 0), .0133077281, places=8)
        self.assertLess(position_error(extract(26708), extract(26714), 0), 1e-7)

    def test_model_origin_rotates_with_the_next_observation(self):
        from host_balance import position_error
        now = {'INPUT': [0, 15, 14, -3], 'STEP': [0]*17+[2, 3, 6]}
        end = {'INPUT': [0, 14, 14, -3]+[0]*15+[0, 0, 1, 0], 'ACTIVE': [0, 0, 0, 3, 3, 6]}
        self.assertEqual(position_error(now, end, 0), 0)
        end['INPUT'][-2] = 0
        with self.assertRaises(ValueError):
            position_error(now, end, 0)
