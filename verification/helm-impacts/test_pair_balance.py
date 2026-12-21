import unittest

from pair_balance import audit


def trial():
    # Two 2 kg bodies. A 4 N s impulse removes 32 J in the centre of mass frame.
    return [
        'VCERODE DRIVE 0 5 0 0 -5 0 0 ' + '0 ' * 12,
        'VCERODE INPUT 0 ' + '0 ' * 6 + '5 0 0 -5 0 0 ' + '0 ' * 14 + '2 2',
        'VCERODE SPIN 0 ' + '0 ' * 6,
        'VCERODE STEP 0 10 32 0 0 0 0 3 100 2 2 ' + '0 ' * 12 + '4 0 0',
        'VCERODE OFFSET 6 ' + '0 ' * 6 + '2 2 2 2 2 2',
        'VCERODE INPUT 6 ' + '0 ' * 26 + '2 2',
        'VCERODE DRIVE 6 3 0 0 -3 0 0 ' + '0 ' * 12]


class PairBalanceTest(unittest.TestCase):
    def test_equal_opposite_and_measured_motion(self):
        rows = audit(trial())
        self.assertEqual([r.contact for r in rows], [16, 16])
        self.assertEqual(sum(r.unknown for r in rows), 0)
        lines = trial()
        lines[-1] = lines[-1].replace('3 0 0 -3', '4 0 0 -3')
        a, b = audit(lines)
        self.assertEqual((a.contact, a.unknown, a.linear_error, b.unknown), (18, 9, 1, 0))

    def test_bad_balance_missing_frame_and_duplicate(self):
        lines = trial()
        for bad in [lines[:-1], lines + [lines[2]], [s.replace('10 32', '10 42') for s in lines],
                    [s.replace('DRIVE 6', 'DRIVE 12') for s in lines]]:
            with self.subTest(lines=bad), self.assertRaises(ValueError):
                audit(bad)
