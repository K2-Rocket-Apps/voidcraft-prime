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
