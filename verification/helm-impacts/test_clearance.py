import json
import unittest
from pathlib import Path

from clearance import penetration


class ReleaseClearanceTest(unittest.TestCase):
    def setUp(self):
        self.captures = json.loads(Path(__file__).with_name('clearance.json').read_text())

    def test_centred_survivors_interpenetrate_at_nearly_zero_radial_speed(self):
        count, deepest = penetration(self.captures[0]['bodies'])
        self.assertEqual(222, count)
        self.assertAlmostEqual(0.66439482, deepest)

    def test_rotating_pair_still_intersects_after_the_centres_start_separating(self):
        count, deepest = penetration(self.captures[1]['bodies'])
        self.assertEqual(109, count)
        self.assertAlmostEqual(0.95375235, deepest)

    def test_separated_pair(self):
        bodies = self.captures[0]['bodies']
        bodies[1]['position'][2] += 200
        self.assertEqual((0, 0), penetration(bodies))

    def test_missing_cells_do_not_prove_clearance(self):
        bodies = self.captures[0]['bodies']
        bodies[0]['rows'].pop()
        with self.assertRaises(ValueError):
            penetration(bodies)

    def test_duplicate_cells_cannot_hide_missing_cells(self):
        bodies = self.captures[0]['bodies']
        body = bodies[1]
        body['rows'].append(body['rows'][0])
        with self.assertRaises(ValueError):
            penetration(bodies)

    def test_invalid_pose_is_inconclusive(self):
        bodies = self.captures[0]['bodies']
        bodies[0]['rotation'][2] = float('nan')
        with self.assertRaises(ValueError):
            penetration(bodies)

    def test_touching_faces_are_not_penetration(self):
        unit = dict(rotation=[0, 0, 0, 1], localPivot=[0, 0, 0], rows=[[0, 0, 0, 0]], cellCount=1)
        blocks = [dict(unit, position=[0, 0, 0]), dict(unit, position=[1, 0, 0])]
        self.assertEqual((0, 0), penetration(blocks))

    def test_negative_bucket_boundary(self):
        unit = dict(rotation=[0, 0, 0, 1], localPivot=[0, 0, 0], rows=[[0, 0, 0, 0]], cellCount=1)
        blocks = [dict(unit, position=[-0.25, 0, 0]), dict(unit, position=[0.25, 0, 0])]
        self.assertEqual((1, 0.5), penetration(blocks))
