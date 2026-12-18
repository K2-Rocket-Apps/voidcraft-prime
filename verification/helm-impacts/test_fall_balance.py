import unittest

from fall_balance import audit


def sample(k, velocity, mass=2):
    # Cancel gravity with drive. Use the same mass for all three moments.
    return f"LAND INPUT {k} " + " ".join(map(str, [
        0, 0, 0, velocity, 0, 0, 0, 0, 0, 0, mass * 10, 0,
        *([0] * 12), mass, mass, 0, 0, 0, 0, 0, 0, 1]))


def flight(v=3, mass=2):
    return [sample(0, 5), 'LAND STEP 0 0 0 0 16 0 0 0 0 0 0 1 1 0 4 120',
            'LAND LOAD 0 4 0 0 0 0 0 0 0 0 4 0 0 0 16 0 0', sample(6, v, mass)]


class FallBalanceTest(unittest.TestCase):
    def test_observed_motion(self):
        row, = audit(flight())
        self.assertEqual((16, 16, 0), (row.model, row.contact, row.unknown))
        self.assertEqual(0, row.linear_error)
        self.assertEqual(0, row.angular_error)

    def test_extra_impulse_and_mass_change_are_not_crush_work(self):
        row, = audit(flight(2, 1))
        self.assertEqual((16, 14, -7, -2), (row.model, row.contact, row.unknown, row.mass_change))
        self.assertEqual(1, row.linear_error)
        self.assertEqual(-23, row.change)
        self.assertAlmostEqual(row.change, row.external - row.contact + row.unknown + row.mass_change)

    def test_support_does_not_bill_crush_and_rotation_is_measured(self):
        a = sample(0, 0).split()
        a[2 + 7] = '2'
        stop = 'LAND STATIC 0 0 0 0 -4 0 0 3.8 0 .2 0 0 0 0 0 0 2 0'
        row, = audit([' '.join(a), stop, sample(6, 0)])
        self.assertEqual(('support', 0, 4, -4, 0),
                         (row.kind, row.model, row.contact, row.change, row.angular_error))
        with self.assertRaises(ValueError):
            audit([' '.join(a), stop.replace('3.8', '2.8'), sample(6, 0)])

    def test_no_credit_for_broken_trace(self):
        lines = flight()
        for bad in [lines[:3], lines[:2] + lines[3:], lines + [lines[1]], lines[:3] + [sample(12, 3)],
                    lines[:3] + [sample(6, float('nan'))], lines[:3] + [sample(6, 3, 0)],
                    [lines[0], lines[1], lines[2].replace('16', '15'), lines[3]]]:
            with self.subTest(trace=bad), self.assertRaises(ValueError):
                audit(bad)

    def test_spring_cannot_create_or_lose_energy(self):
        trace = [sample(0, 2), 'LAND STATIC 0 -4 0 0 0 0 0 2.8 0 .2 0 0 0 0 0 2 0 0',
                 'LAND SPRING 0 0 1 0', sample(6, 0),
                 'LAND STATIC 6 0 0 0 0 0 0 0 -.1 0 0 0 0 0 0 0 0 0',
                 'LAND SPRING 6 1 .9 0', sample(12, 0)]
        self.assertEqual(len(audit(trace)), 2)
        for bad in ('6 2 1.9 0', '6 1 1 0', '6 1 -.1 0', '6 1 .9 1'):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                audit(trace[:5] + ['LAND SPRING ' + bad] + trace[6:])
        with self.assertRaises(ValueError):
            audit(trace[:5] + trace[6:])

    def test_native_normalization_is_not_contact_or_air_work(self):
        # Unassisted ground spin from air41 at recorder steps 30854 and 30860.
        from fall_balance import compare
        a = [0.] * 34
        a[0] = 30854
        a[7:10] = -1.7548096595277316, -.14189134085434105, 1.306694501421452
        a[25:27] = 731400., 9.538555501858972e7
        b = list(a)
        b[5] -= 10 / 60
        b[7:10] = -1.0804449663881373, -.12824894146790322, 1.3327295197825493
        impulse = [0., 0., 0., 6.432376108253367e7, 1301203.5708539162, 2484186.558331104]
        row = compare(a, b, "dynamic", 0, impulse)
        self.assertGreater(row.angular_error, 1e-5)
        self.assertLess(row.predicted_spin_error, 1e-9)
        self.assertLess(row.integration_work, -1000.)
        self.assertAlmostEqual(row.unknown, row.integration_work + row.unexplained_work, places=5)
        self.assertLess(abs(row.unexplained_work), .3)
        a[22] = 1.0
        forecast = compare(a, b, "dynamic", 0, impulse)
        self.assertEqual(row.integration_work, forecast.integration_work)
        self.assertGreater(forecast.predicted_spin_error, .99)

    def test_lever_rotates_under_fixed_force(self):
        from fall_balance import integrated_spin
        a = [0.] * 34
        a[26] = 1.
        a[9], a[11], a[15], a[16] = 10., 60., 60., 1.
        driven = integrated_spin(a, [0., 0., 0.])
        a[16] = 0.
        direct = integrated_spin(a, [0., 0., 0.])
        self.assertLess(driven[2], direct[2] - .003)
        self.assertGreater(driven[2], 10.98)

    def test_terrain_release_uses_the_actual_terminal_sample(self):
        from fall_balance import ridge
        first = ['LAND CLAIM true 0 0.72 0 6', *flight(), 'LAND RETURN true 6 2.3']
        second = ['LAND CLAIM true 18 0.4 0 6',
                  sample(18, 5), flight()[1].replace('STEP 0', 'STEP 18'),
                  flight()[2].replace('LOAD 0', 'LOAD 18'), sample(24, 2, 1), 'LAND RETURN true 24 2.3']
        a, b = ridge(first + second)
        self.assertEqual((0, 18), (a.step, b.step))
        self.assertEqual((0, -7), (a.unknown, b.unknown))
        for bad in [first[:-2] + first[-1:], first[:-1], first[:-1] + second,
                    first + [sample(12, 7)], first + second[:-1] + ['LAND RETURN true 30 2.3']]:
            with self.assertRaises(ValueError):
                ridge(bad)

    def test_forecast_must_only_use_previous_motion_and_measured_drive(self):
        from fall_balance import forecast_comparison
        # 5 -> 2 after an impulse of -4 at mass 2 leaves an observed
        # residual of -120 N. Carry force across the mass change.
        end = sample(6, 2, 1).split()
        end[2 + 19] = '-120'
        rows = ['LAND CLAIM true 0 1 0 6', 'LAND REPORTED 0 0 0 0', *flight(2, 1)[:-1],
                'LAND REPORTED 6 0 0 0', ' '.join(end),
                'LAND STEP 6 0 0 0 0 0 0 0 0 0 0 1 1 0 4 120',
                'LAND LOAD 6 ' + '0 ' * 16,
                'LAND REPORTED 12 0 0 0', ' '.join(end).replace('INPUT 6', 'INPUT 12').replace('0 0 0 2 ', '0 0 0 0 ', 1),
                'LAND RETURN true 12 1']
        comparison = forecast_comparison(rows)
        self.assertTrue(comparison.released)
        self.assertEqual((1, 0), tuple(row.linear_error for row in comparison.forecast))
        self.assertEqual((1, 2), tuple(row.linear_error for row in comparison.reported))
        partial = forecast_comparison(rows[:-3])
        self.assertFalse(partial.released)
        self.assertEqual(1, len(partial.reported))
        self.assertEqual(6, partial.unmeasured)
        for bad in (rows[0:1] + rows[2:], rows[:2] + rows[1:], rows[:-2] + [sample(12, 0, 1), rows[-1]],
                    rows[:5] + ['LAND REPORTED 6 nan 0 0'] + rows[6:],
                    [s.replace('INPUT 6 ', 'INPUT 9 ') for s in rows],
                    [s.replace('-120', '-100') for s in rows],
                    [s.replace('RETURN true', 'RETURN false') for s in rows]):
            with self.assertRaises(ValueError):
                forecast_comparison(bad)
