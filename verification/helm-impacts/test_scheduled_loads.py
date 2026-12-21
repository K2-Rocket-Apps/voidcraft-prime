from pathlib import Path
import unittest

import scheduled_loads


class Loads(unittest.TestCase):
    def setUp(self):
        self.lines = Path(__file__).with_name('keel125-loads.txt').read_text().splitlines()

    def test_orbit143_stationary_target_has_no_scheduled_load_before_contact(self):
        lines = Path(__file__).with_name('orbit143-approach.txt').read_text().splitlines()
        left, right = scheduled_loads.before_contact(lines, 31031, (6, 7))
        self.assertEqual(0, len(left))
        self.assertEqual(2, len(right))
        empty = 'VCQUEUE 31031 6 0.0 0.0'
        for bad in [[s for s in lines if s != empty], lines + [empty],
                    [s.replace(empty, 'VCQUEUE 31031 6 0.0 0.1') for s in lines],
                    [s.replace(empty, 'VCQUEUE 31031 6 nan 0.0') for s in lines],
                    [s.replace('31031 6 1 0.0', '31031 6 1 1.0') for s in lines],
                    [s.replace('31031 6 1 ', '31031 6 2 ') for s in lines],
                    [s for s in lines if ' 2 RT ' not in s],
                    ['VCLOAD ADD 20190 31031 3 F 0 0 0'] + lines]:
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                scheduled_loads.before_contact(bad, 31031, (6, 7))

    def test_step_uses_measured_gravity_including_space(self):
        zero = [0.] * 3
        for g in (0., -10., -1.6):
            speed, spin = scheduled_loads.advance(zero, zero, 2516200., 1.e9, [0., 0., 0., 1.], [], gravity_y=g)
            self.assertAlmostEqual(speed[1], g / 60)
            self.assertEqual(spin, zero)
        with self.assertRaises(ValueError):
            scheduled_loads.advance(zero, zero, 1., 1., [0., 0., 0., 1.], [], gravity_y=float('nan'))

    def test_native_submission_matches_both_next_velocities(self):
        rows = scheduled_loads.pair(self.lines, (1, 2))
        self.assertEqual([(26228, 1), (26228, 2)], [(r.step, r.body) for r in rows])
        for r in rows:
            self.assertLess(r.linear, 1e-6)
            self.assertLess(r.angular, 1e-9)

    def test_wrong_body_duplicate_and_missing_force_are_visible(self):
        for rows, ids in [(self.lines, (2, 1)), (self.lines[:8] + self.lines[7:], (1, 2)),
                          ([s for s in self.lines if ' 2 RT ' not in s], (1, 2))]:
            self.assertTrue(any(max(r.linear, r.angular) > .0001 for r in scheduled_loads.pair(rows, ids)))

    def test_ground_ship_with_a_second_flying_body(self):
        lines = Path(__file__).with_name("keel125-ground.txt").read_text().splitlines()
        row, = scheduled_loads.ground(lines, (1, 2))
        self.assertEqual((30332, 1), (row.step, row.body))
        self.assertLess(max(row.linear, row.angular), 1e-9)
        with self.assertRaises(ValueError):
            scheduled_loads.ground([l for l in lines if " 30332 1 " not in l], (1, 2))

    def test_incomplete_or_corrupt_batch(self):
        for lines in ([l for l in self.lines if not l.startswith('VCLOAD END')],
                      [l.replace('ADD 0 ', 'ADD 1 ') for l in self.lines],
                      [l.replace(' 1 RT ', ' 1 UNKNOWN ') for l in self.lines],
                      [l.replace(' 2 P ', ' 2 P nan ') for l in self.lines]):
            with self.assertRaises(ValueError):
                scheduled_loads.pair(lines, (1, 2))


class Coast(unittest.TestCase):
    def test_measured_arms_predict_the_actual_coast_correction(self):
        from host_balance import coast_sweep
        lines = Path(__file__).with_name('keel126-coast.txt').read_text().splitlines()
        f = {s.split()[1]: list(map(float, s.split()[2:])) for s in lines if s.startswith('VCERODE ')}
        loads = scheduled_loads.before_contact(lines, 26738, (6, 7))
        for side in range(2):
            mass, moment = f['EXTERNAL'][1+side], f['HOST'][7+side]
            sweep = coast_sweep(f, side, mass, moment, loads[side])
            for i in range(3):
                j = 1+3*side+i
                self.assertAlmostEqual(f['MAPPED'][j], mass*(f['REBASE'][j]+sweep[i]), delta=1e-6)
        for bad in [[s.replace("VCERODE INPUT 26738 ", "VCERODE INPUT 26738 0 ") for s in lines],
                    lines[:-1]+lines[-2:], [s for s in lines if ' 2 RT ' not in s],
                    [s.replace('26738 7 2 ', '26738 6 2 ') for s in lines]]:
            with self.assertRaises(ValueError):
                scheduled_loads.before_contact(bad, 26738, (6, 7))


class Landing(unittest.TestCase):
    def test_ground_prediction_uses_only_the_precontact_queue_and_the_proposed_reaction(self):
        import fall_balance
        lines = Path(__file__).with_name('keel128-landing.txt').read_text().splitlines()
        raw, = fall_balance.audit(lines)
        self.assertGreater(raw.angular_error, 2e-5)
        checked, = scheduled_loads.landing(lines, 6)
        self.assertLess(max(checked.linear, checked.angular), 1e-9)
        copied = next(s for s in lines if ' 1 T -7.083' in s)
        for bad in (lines[:-2] + [copied] + lines[-2:],
                    [s for s in lines if s != copied],
                    [s for s in lines if not s.startswith('VCLOAD END')],
                    [s for s in lines if ' 1 RT ' not in s],
                    [s.replace('31100 6 1 ', '31100 6 2 ') for s in lines]):
            with self.assertRaises(ValueError):
                scheduled_loads.landing(bad, 6)

    def test_at_rest_no_external_force_requires_two_zero_readings_and_a_real_dispatch(self):
        lines = Path(__file__).with_name('keel128-static.txt').read_text().splitlines()
        checked, = scheduled_loads.landing(lines, 6)
        self.assertLess(max(checked.linear, checked.angular), 1e-9)
        for bad in ([s.replace('6 1 0.0', '6 1 1e-10') for s in lines],
                    [s.replace('8.35165270274274E-12 0.0', '8.35165270274274E-12 1e-10') for s in lines],
                    [s for s in lines if '40064 1 T ' not in s],
                    [s for s in lines if '40064 1 P ' not in s]):
            with self.assertRaises(ValueError):
                scheduled_loads.landing(bad, 6)


class Survivor(unittest.TestCase):
    def test_terminal_not_work_spin_controls_the_turning_offset(self):
        from host_balance import survivor_end, rotate, cross
        import math
        lines = Path(__file__).with_name('keel128-sweep.txt').read_text().splitlines()
        frames = {k: {s.split()[1]: list(map(float, s.split()[2:])) for s in lines
                      if s.startswith('VCERODE ') and s.split()[2] == str(k)} for k in (26210, 26216)}
        f = frames[26210]
        loads = scheduled_loads.before_contact(lines, 26210, (6, 7))
        for side in range(2):
            i, j = side*3, 19+4*side
            expected, spin = survivor_end(f, side, loads[side])
            observed = frames[26216]['ACTIVE']
            self.assertLess(math.dist(spin, observed[15+i:18+i]), 2e-9)
            # Flight 128 mapped the carrier using spin at the work
            # instant. Its error is the missing angular rate x arm sweep.
            arm = [a-b for a,b in zip(f['INPUT'][1+i:4+i], f['HOST'][1+i:4+i])]
            start = rotate(f['INPUT'][j:j+4], arm)
            end = rotate(frames[26216]['INPUT'][j:j+4], arm)
            correction = cross([a-b for a,b in zip(spin, f['SPIN'][1+i:4+i])],
                               [a-b for a,b in zip(end, start)])
            velocity = observed[9+i:12+i]
            if not side:
                self.assertGreater(math.dist(expected, velocity), .00046)
            self.assertLess(math.dist(expected, [a-b for a,b in zip(velocity, correction)]), 2e-9)


class CoupledLoads(unittest.TestCase):
    def test_100_mps_helm_crush_actual_dispatched_forces_drive_both_bodies(self):
        data = Path(__file__).with_name("orbit184-host.txt").read_text().splitlines()
        first, second = scheduled_loads.coupled(data, (1, 2))
        self.assertEqual([(31805, 1), (31805, 2)], [(r.step, r.body) for r in (first, second)])
        for row in (first, second):
            self.assertLess(row.linear, 1e-6)
            self.assertLess(row.angular, 1e-8)
        bad = [s for s in data if " 1 P " not in s]
        self.assertGreater(scheduled_loads.coupled(bad, (1, 2))[0].linear, .1)
        for omitted in ("VCPAIR LOCAL 31811", "VCERODE INPUT 31805", "VCPAIR MOTION 31811", "VCLOAD END 20790", "VCERODE INPUT 31811", "VCERODE HOST 31811"):
            with self.assertRaises(ValueError):
                scheduled_loads.coupled([s for s in data if not s.startswith(omitted)], (1, 2))

    def test_a_held_pose_or_unmeasured_rotation_cannot_pass_on_velocity_alone(self):
        data = Path(__file__).with_name("orbit184-host.txt").read_text().splitlines()
        left, right = scheduled_loads.coupled(data, (1, 2))
        for row in (left, right):
            self.assertLess(row.position, 1e-6)
            self.assertLess(row.rotation, 1e-8)
        motion = next(s.split() for s in data if s.startswith("VCPAIR MOTION 31811"))
        original = list(data)
        for prefix, offset in (("VCPAIR MOTION 31811", 4), ("VCERODE INPUT 31811", 21)):
            idx = next(i for i, s in enumerate(data) if s.startswith(prefix))
            fields = data[idx].split()
            if prefix.startswith("VCPAIR"):
                fields[offset] = str(float(motion[offset]) + .1)
            else:
                fields[offset:offset+4] = ['1', '0', '0', '0']
            data[idx] = ' '.join(fields)
            row = scheduled_loads.coupled(data, (1, 2))[0]
            self.assertLess(row.linear, 1e-6)
            self.assertGreater(row.position if offset == 4 else row.rotation, .05)
            data = list(original)
