import unittest
from helm_recovery import drive, keys


class Recovery(unittest.TestCase):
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
