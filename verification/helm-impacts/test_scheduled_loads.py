from pathlib import Path
import unittest

import scheduled_loads


class Loads(unittest.TestCase):
    def setUp(self):
        self.lines = Path(__file__).with_name('keel125-loads.txt').read_text().splitlines()

    def test_native_submission_matches_both_next_velocities(self):
        rows = scheduled_loads.pair(self.lines, (1, 2))
        self.assertEqual([(26228, 1), (26228, 2)], [(r.step, r.body) for r in rows])
        for r in rows:
            self.assertLess(r.linear, 1e-6)
            self.assertLess(r.angular, 1e-9)

    def test_wrong_body_duplicate_and_missing_force_are_visible(self):
        for rows, ids in [(self.lines, (2, 1)), (self.lines[:8] + self.lines[7:], (1, 2)),
                          ([s for s in self.lines if ' 2 RT ' not in s], (1, 2))]:
            self.assertTrue(any(max(r.linear, r.angular) > .0001 for r in scheduled_loads.pair(rows, ids)))

    def test_ground_ship_with_a_second_flying_body(self):
        lines = Path(__file__).with_name("keel125-ground.txt").read_text().splitlines()
        row, = scheduled_loads.ground(lines, (1, 2))
        self.assertEqual((30332, 1), (row.step, row.body))
        self.assertLess(max(row.linear, row.angular), 1e-9)
        with self.assertRaises(ValueError):
            scheduled_loads.ground([l for l in lines if " 30332 1 " not in l], (1, 2))

    def test_incomplete_or_corrupt_batch(self):
        for lines in ([l for l in self.lines if not l.startswith('VCLOAD END')],
                      [l.replace('ADD 0 ', 'ADD 1 ') for l in self.lines],
                      [l.replace(' 1 RT ', ' 1 UNKNOWN ') for l in self.lines],
                      [l.replace(' 2 P ', ' 2 P nan ') for l in self.lines]):
            with self.assertRaises(ValueError):
                scheduled_loads.pair(lines, (1, 2))
