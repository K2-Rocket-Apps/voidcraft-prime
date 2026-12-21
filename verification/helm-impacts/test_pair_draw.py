"""Paid changes must match both independently counted render submissions."""
import importlib.util
import unittest
import zlib


@unittest.skipUnless(importlib.util.find_spec('scipy'), 'optional offline SciPy geometry check')
class PairDraw(unittest.TestCase):
    def setUp(self):
        from accepted_shapes import CHANGE, HEADER
        import pair_draw as draw
        self.verify = draw.verify
        pose = [0.] * 9 + [1.]
        cube = [1., 1., 1., 0., 0., 0.]
        half = [.5, 1., 1., .25, 0., 0.]
        self.lines = [f'VCSHAPE {s} {x} 0 0 0 0 0 1 1 1' for s in range(2) for x in range(2)]
        self.data = (HEADER.pack(40, *pose, *pose, 2) +
                     CHANGE.pack(0, 0, 0, 0, 0., *cube) +
                     CHANGE.pack(1, 1, 0, 0, 2., *half) +
                     HEADER.pack(41, *pose, *pose, 1) + CHANGE.pack(1, 0, 0, 0, 0., *cube))
        a = draw.BOX.pack(1, 0, 0, *cube)
        b = draw.BOX.pack(1, 0, 0, *half)
        c = draw.BOX.pack(0, 0, 0, *cube)
        self.first = f'VCDRAW 40 40 1 {zlib.crc32(a)} 2 {zlib.crc32(c+b)}'
        self.last = f'VCDRAW 41 41 1 {zlib.crc32(a)} 1 {zlib.crc32(b)}'

    def test_both_bodies_must_match_each_paid_step(self):
        self.assertEqual((2, [40, 41]), self.verify(self.lines + [self.first, self.first, self.last], self.data))
        for trace in ([], [self.last], [self.first], [self.last, self.first],
                      [self.first.replace('40 40', '40 41'), self.last],
                      [self.first, self.last + '0'], [self.first, self.last, self.last.replace('41 41', '42 42')]):
            with self.subTest(trace=trace), self.assertRaises(ValueError):
                self.verify(self.lines + trace, self.data)

    def test_two_poses_of_one_broken_shape_are_not_two_stages_of_crushing(self):
        from accepted_shapes import HEADER, CHANGE
        pose = [0.] * 9 + [1.]
        split = HEADER.size + 2 * CHANGE.size
        data = (self.data[:split] + HEADER.pack(41, *pose, *pose, 0) +
                HEADER.pack(42, *pose, *pose, 1) + self.data[-CHANGE.size:] +
                HEADER.pack(43, *pose, *pose, 0))
        stalled = self.first.replace('40 40', '41 41')
        after = self.last.replace('41 41', '43 43')
        with self.assertRaisesRegex(ValueError, 'progressive'):
            self.verify(self.lines + [self.first, stalled, after], data)

    def test_live_endeavour_pair_until_the_first_draw_after_failure(self):
        import gzip
        from pathlib import Path
        here = Path(__file__).parent
        with gzip.open(here / 'vs3f-render.txt.gz', 'rt') as log:
            survey = [line for line in log if line.startswith('VCSHAPE ')]
        data = gzip.decompress((here / 'vs3k-frames.bin.gz').read_bytes())
        draws = (here / 'vs3k-draw.txt').read_text().splitlines()
        self.assertEqual((5, [3057, 3070, 3086]), self.verify(survey + draws, data))
        with self.assertRaisesRegex(ValueError, 'progressive'):
            self.verify(survey + [row for row in draws if ' 3070 ' not in row and ' 3086 ' not in row], data)

    def test_integrated_log_rejects_delayed_or_unchanged_draws_before_reversal(self):
        from pair_draw import before_turn
        initial = 'VCDRAW MAIN 39 39 2 50 2 70'
        turn = 'VCPAIR LOCAL 307 42'
        first, last = [line.replace('VCDRAW ', 'VCDRAW MAIN ') for line in (self.first, self.last)]
        trace = self.lines + [initial, first, last]
        self.assertEqual([40, 41], before_turn(trace + [turn], 307))
        for rows in (trace, trace + [turn, turn], trace[:-1] + [first, turn, last],
                     trace[:5] + [turn, first, last], trace[5:] + [turn]):
            with self.subTest(rows=rows), self.assertRaises(ValueError):
                before_turn(rows, 307)

    def test_viewscreen_and_unlabelled_draws_cannot_prove_visible_crushing(self):
        from pair_draw import before_turn
        turn = 'VCPAIR LOCAL 307 42'
        rows = ['VCDRAW 39 39 2 50 2 70', self.first, self.last]
        with self.assertRaises(ValueError):
            before_turn(self.lines + rows + [turn], 307)
        initial, first, last = [row.replace('VCDRAW ', 'VCDRAW MAIN ') for row in rows]
        aux = first.replace('MAIN', 'SECONDARY')
        with self.assertRaisesRegex(ValueError, 'insufficient'):
            before_turn(self.lines + [initial, aux, last, turn], 307)
        with self.assertRaisesRegex(ValueError, 'intact'):
            before_turn(self.lines + [initial.replace('MAIN', 'SECONDARY'), first, last, turn], 307)
        self.assertEqual([40, 41], before_turn(self.lines + [initial, aux, first, last, turn], 307))
        self.assertEqual((2, [40, 41]), self.verify(self.lines + [aux, first, last], self.data))
        with self.assertRaisesRegex(ValueError, 'differently'):
            self.verify(self.lines + [aux + '1', first, last], self.data)
