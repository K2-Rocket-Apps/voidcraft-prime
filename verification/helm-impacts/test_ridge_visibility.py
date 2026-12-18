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

    def test_detail_distinguishes_alias_light_neighbors_and_unfinished_jobs(self):
        from ridge_visibility import readiness
        trace = []
        statuses = ['false true false false false', 'true false true true false',
                    'true true true false false', 'true true true true false',
                    'true true false true false', 'true true false true true']
        for tick in range(310, 335, 5):
            for i in range(15):
                trace.append(f'LAND MESH {tick} {i} 10 0 {statuses[min(i, 5)]}')
            trace.append(f'HELMVIEW {tick} 6 15 15 10')
        trace.append('LAND STEP 49166 135 135 -2659 1420295')
        self.assertEqual(readiness(trace), dict(alias=4, unlit=4, neighbors=4, dirty=4, pending=4, compiled=40))
        for bad in [trace[:-1], trace[:-3] + trace[-2:],
                    trace[:-2] + ['HELMVIEW 330 6 15 15 11', trace[-1]],
                    trace[:-2] + [trace[-3]] + trace[-2:],
                    [s.replace('true true false true true', 'true true false true no') for s in trace]]:
            with self.assertRaises(ValueError):
                readiness(bad)
