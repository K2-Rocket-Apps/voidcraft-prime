import unittest

from mass_timing import audit


def trace():
    return [
        'VCERODE MASS 0 2 0 1000.0 A',
        'VCERODE MASS 1 2 0 1500.0 A',
        'VCERODE MASS 9 3 0 3000.0 B',
        'VCERODE STOCK 0 0 2 0',
        'VCERODE STOCK 0 1 2 0',
        'VCERODE STOCK 1 9 3 0',
        'VCERODE LOSS 90 0 0 0 2 0',
        'VCERODE STEP 90 10 32 1 0 0 0 3 100 2500 3000 ' + '0 ' * 15,
        'VCERODE STEP 96 8 16 1 1 0 0 3 100 2500 3000 ' + '0 ' * 15,
        'VCERODE STEP 102 -7 0 1 1 0 0 3 100 1500 3000 ' + '0 ' * 15]


class MassTimingTest(unittest.TestCase):
    def test_distinct_failure_edit_and_inertia_samples(self):
        rows = audit(trace())
        self.assertEqual([r.step for r in rows], [90, 90, 96, 96, 102, 102])
        self.assertEqual([r.host for r in rows], [2500, 3000, 2500, 3000, 1500, 3000])
        self.assertEqual([r.before for r in rows], [2500, 3000, 1500, 3000, 1500, 3000])
        self.assertEqual([r.after for r in rows], [1500, 3000, 1500, 3000, 1500, 3000])
        self.assertEqual([r.acknowledged for r in rows], [2500, 3000, 1500, 3000, 1500, 3000])
        self.assertEqual([r.excess for r in rows], [0, 0, 1000, 0, 0, 0])

    def test_incomplete_inconsistent_and_duplicate_receipts(self):
        s = trace()
        for bad in [s[:6]+s[7:], s[:6]+s[5:], s[:6]+s[6:7]+s[6:], s[1:], s[:8]+s[9:],
                    s+[s[0]], s+[s[9]], []]:
            with self.subTest(lines=bad), self.assertRaises(ValueError):
                audit(bad)
        for word, replacement in [('LOSS 90', 'LOSS 96'), ('LOSS 90 0 0', 'LOSS 90 0 1'),
                                  ('1000.0', 'nan'), ('1000.0', '999'), ('1000.0', '0'),
                                  ('1 0 0 0 3', '1 2 0 0 3'), ('2500', 'nan')]:
            with self.subTest(change=replacement), self.assertRaises(ValueError):
                audit([row.replace(word, replacement) for row in s])
