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

    def test_pair_loss_uses_local_clock_and_external_host_mass(self):
        lines = trace()[:7] + [
            'VCPAIR LOCAL 391 90',
            'VCERODE EXTERNAL 391 2500 3000 0 0 0 0 0 0',
            'VCPAIR RESULT 391 32 32 9 6 0 1 0 1 800 0 0 0',
            'VCPAIR LOCAL 395 91',
            'VCERODE EXTERNAL 395 2500 3000 0 0 0 0 0 0',
            'VCPAIR RESULT 395 16 16 0 3 1 1 1 2 700 0 0 0',
            'VCPAIR LOCAL 403 92',
            'VCERODE EXTERNAL 403 1500 3000 0 0 0 0 0 0',
            'VCPAIR RESULT 403 0 0 0 1 1 1 1 2 700 0 0 0']
        without_survivors = lines.copy()
        for i, step, kg in [(14,403,1500), (11,395,1500), (8,391,2500)]:
            lines.insert(i, f'VCERODE ACTIVE {step} {kg} 3000' + ' 0' * 18)
        samples = audit(iter(lines))
        self.assertEqual([s.step for s in samples[::2]], [391, 395, 403])
        self.assertEqual([s[1:] for s in samples], [s[1:] for s in audit(trace())])
        for i, old, new in [(6,'90','391'), (7,' 90',' 91'), (9,'391','395'), (9,'3000','nan'),
                            (10,'0 1 0','0 1 1'), (11,'395','391'), (13,'2500','0'),
                            (14,'3 1 1','3 0 1'), (15,'92','93'), (18,'403','402'),
                            (12,'1500','2500'), (12,'395','391'), (12,'3000','nan')]:
            changed = lines.copy()
            changed[i] = changed[i].replace(old,new)
            with self.subTest(i=i), self.assertRaises(ValueError):
                audit(changed)
        for bad in [without_survivors, lines[:-1], lines[:8]+lines[9:], lines + [lines[-1]], lines+trace()[-1:]]:
            with self.assertRaises(ValueError):
                audit(bad)
