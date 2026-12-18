import unittest
from helm_recovery import drive, keys, force_windows


class Recovery(unittest.TestCase):
    def test_release_delegates_after_clearing_the_held_key_in_the_helm(self):
        lines = ['SUITCONTROL 615 X down true',
                 'SUITED 616 20.0 [suit] bridge.HelmConsoleScreen@a1 (0,0,0)',
                 'SUITCONTROL 616 X up false', 'SUITCONTROL 650 S down true',
                 'SUITED 745 20.0 [suit] bridge.HelmConsoleScreen@a1 (0,0,0)',
                 'SUITCONTROL 745 S up false']
        self.assertEqual(keys(lines), (615,616,650,745))
        for old,new in [('HelmConsoleScreen', 'DeathScreen'), ('SUITED 616', 'SUITED 615'),
                        ('down true','down false'), ('up false','up unknown')]:
            with self.subTest(old=old), self.assertRaises(ValueError):
                keys([row.replace(old,new) for row in lines])

    def test_key_handler_proof_does_not_accept_missing_or_refused_keys(self):
        rows = ['SUITCONTROL 15 X down true','SUITCONTROL 16 X up true',
                'SUITCONTROL 50 S down true','SUITCONTROL 90 S up true']
        self.assertEqual(keys(rows), (15,16,50,90))
        for changed in (rows[:3], rows*2, rows[:3]+[rows[3].replace('true','false')],
                        rows[:3]+[rows[3].replace('90','50')], rows[::-1]):
            with self.assertRaises(ValueError):
                keys(changed)

    def test_subtract_air_and_centre_rotation_before_measuring_reverse(self):
        # At spin change (0,2,0) and arm (1,0,0), the z velocity
        # increment from rotation alone is -2. Air adds 3 N.
        pose = [0.]*21
        pose[6] = 1
        start = [0.]*29
        start[17] = 2*.525
        start[12] = (-2 + 3/(10*60))*.525
        start[26] = 1
        native = [0.]*19
        air = [0.]*7
        air[6] = 3
        self.assertAlmostEqual(drive(pose,start,native,air,10),0)
        start[12] -= .525
        self.assertAlmostEqual(drive(pose,start,native,air,10),-600)
        start[26] = 0
        with self.assertRaises(ValueError):
            drive(pose,start,native,air,10)

    def test_partial_controls_cannot_label_a_reverse_window(self):
        events = ['VCERODE STEP 1 0 1 0 0 0 0 0 0 0 5', 'SUITCONTROL 1 X down true',
                  'SUITCONTROL 2 X up false', 'SUITCONTROL 3 S down true',
                  'VCERODE STEP 2 0 1 0 0 0 0 0 0 0 5']
        with self.assertRaisesRegex(ValueError, 'control count'):
            force_windows(events)
