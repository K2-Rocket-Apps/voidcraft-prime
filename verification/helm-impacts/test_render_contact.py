import gzip
from pathlib import Path
import base64
import unittest

import render_contact as contact


def pose(x, turn=False):
    axes = '0 0 1 0 1 0 -1 0 0' if turn else '1 0 0 0 1 0 0 0 1'
    return f'{x} 0 0 {axes}'


def frame(tick, distance, remaining=3):
    b = base64.b64encode(bytes([remaining])).decode()
    return [f'HELMPOSE {tick} {pose(0)} {pose(distance, True)}',
            f'HELMHULL {tick} 2 Aw== {b}']


class RenderContact(unittest.TestCase):
    def test_passing_through_intact_hull_is_red_even_with_correct_last_frame(self):
        # The rotated target's second cell points back towards the attacker.
        lines = frame(1, 3) + frame(2, 1.25) + frame(3, 1.25, 1)
        hits = contact.measure(lines, 3, 3)
        self.assertEqual((2, 1, .75), hits[1])
        with self.assertRaisesRegex(ValueError, 'tick 2'):
            contact.require_clear(hits)

    def test_open_space_is_traversable_and_face_touch_is_legal(self):
        lines = frame(1, 2) + frame(2, 1.25, 1)
        contact.require_clear(contact.measure(lines, 3, 3))

    def test_no_credit_for_unknown_pose_or_invalid_replica(self):
        start = frame(1, 3)
        for data in ([], start[:1], start[1:], start + start, start + frame(3, 3),
                     [start[0].replace(' 3 ', ' nan '), start[1]],
                     [start[0].replace('1 0 0', '0 0 0'), start[1]],
                     frame(1, 2, 1), start + frame(2, 2, 4)):
            with self.subTest(data=data), self.assertRaises(ValueError):
                contact.measure(data, 3, 3)
        with self.assertRaises(ValueError):
            contact.require_clear([])

    def test_nonparallel_glancing_corners_use_face_normals(self):
        # Rotated cube has an x extent of sqrt(1/2) on either side.
        for x, expected in ((1.18, 1), (1.21, 0)):
            data = frame(1, x, 1)
            data[0] = f'HELMPOSE 1 {pose(0)} {x} 0 0 .707106781 0 .707106781 0 1 0 -.707106781 0 .707106781'
            self.assertEqual(contact.measure(data, 3, 1)[0].pairs, expected)

    def test_full_flights_fail_even_when_all_future_removals_are_already_empty(self):
        for tag, n, first, peak, residual, last in [
            ('vs3f', 429, 158, 1251, 500, 352),
            ('vs5f', 428, 114, 1292, 416, 283),
        ]:
            with self.subTest(flight=tag):
                with gzip.open(Path(__file__).with_name(tag + '-render.txt.gz'), 'rt') as file:
                    lines = file.readlines()
                samples = contact.flight(lines)
                self.assertEqual(n, len(samples))
                with self.assertRaisesRegex(ValueError, f'tick {first}:'):
                    contact.require_clear(samples)
                self.assertEqual(max(s.pairs for s in samples), peak)
                survivors = contact.flight(lines, survivors_only=True)
                self.assertEqual(max(s.pairs for s in survivors), residual)
                self.assertEqual(samples[-1].pairs, last)
                self.assertEqual(samples[-1], survivors[-1])
                with self.assertRaises(ValueError):
                    contact.require_clear(survivors)

    def test_invalid_or_missing_shape_data_is_not_empty_space(self):
        with gzip.open(Path(__file__).with_name('vs3f-render.txt.gz'), 'rt') as file:
            lines = file.readlines()
        i = next(i for i, line in enumerate(lines) if 'VCSHAPE ' in line)
        for tail in ['0 0 0 1 1', '0 0 nan 1 1 1', '0 0 0 0 1 1']:
            lines[i] = ' '.join(lines[i].split()[:5]) + ' ' + tail
            with self.assertRaisesRegex(ValueError, 'invalid shape'):
                contact.flight(lines)
