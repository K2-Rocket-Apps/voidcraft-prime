import unittest

from ridge_visibility import approach


class RidgeVisibility(unittest.TestCase):
    def test_control_has_resident_but_unbuilt_terrain(self):
        trace = ['HELMVIEW 330 6 15 15 0 (-2170, 156, -2781)',
                 'HELMVIEW 335 6 15 15 0 (-2170, 156, -2769)',
                 'HELMVIEW 340 6 15 15 0 (-2170, 156, -2747)',
                 'HELMVIEW 345 6 15 15 0 (-2169, 156, -2721)',
                 'LAND STEP 49166 135 135 -2659 1420295',
                 'HELMVIEW 350 6 15 15 1 (-2167, 156, -2685)']
        with self.assertRaisesRegex(ValueError, 'unbuilt'):
            approach(trace)
        built = [line.replace('15 15 0', '15 15 15') for line in trace]
        self.assertEqual(approach(built), (330, 345, 60))
        for bad in [built[1:], built[:2] + built[1:], built[:4],
                    [line.replace('345 6', '345 7') for line in built],
                    [line.replace('15 15 15', '15 0 0') for line in built]]:
            with self.assertRaises(ValueError):
                approach(bad)
