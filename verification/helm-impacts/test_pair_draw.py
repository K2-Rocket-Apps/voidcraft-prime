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

    def test_released_pair_must_return_both_renderers_without_freezing_the_last_pose(self):
        from pair_draw import verify_release
        frozen = ['VCDRAWREADY 6 7', 'VCERODE RETURN true 246 pair', 'VCBATCH 40 41 123', self.last]
        clean = frozen + ['VCUNMASK 41', 'VCNATIVE 7 3', 'VCNATIVE 6 9']
        self.assertEqual(41, verify_release(clean))
        for trace in [frozen + [self.last] * 50, clean[:-1], clean + [self.last],
                      clean + ['VCBATCH 42 43 123'], frozen + ['VCUNMASK 40'] + clean[-2:],
                      clean[:-1] + ['VCNATIVE 6 0'], clean[:-1] + ['VCNATIVE 5 2']]:
            with self.subTest(trace=trace), self.assertRaises(ValueError):
                verify_release(trace)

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
        self.assertEqual([40, 41], before_turn(trace + [turn], 307, 2))
        for rows in (trace, trace + [turn, turn], trace[:-1] + [first, turn, last],
                     trace[:5] + [turn, first, last], trace[5:] + [turn]):
            with self.subTest(rows=rows), self.assertRaises(ValueError):
                before_turn(rows, 307, 2)

    def test_two_minor_changes_cannot_hide_the_main_crush_until_after_reversal(self):
        from pair_draw import before_turn
        # Endeavour 5 vs 5, vs5ag. Both sets of survivors were independently verified.
        rows = ['VCSHAPE '] * 4872 + [
            'VCDRAW MAIN 3102 3102 2436 3382598899 2436 1447339064',
            'VCDRAW MAIN 3107 3107 2435 3217143021 2435 3812529808',
            'VCDRAW MAIN 3109 3109 2431 3995621682 2431 1992912365',
            'VCPAIR LOCAL 18761 3127',
        ]
        with self.assertRaisesRegex(ValueError, '10 of 602'):
            before_turn(rows, 18761, 602)
        self.assertEqual([3107, 3109], before_turn(rows, 18761, 19))
        for impossible in (9, 0, -1, 20):
            with self.subTest(failures=impossible), self.assertRaises(ValueError):
                before_turn(rows, 18761, impossible)

    def test_viewscreen_and_unlabelled_draws_cannot_prove_visible_crushing(self):
        from pair_draw import before_turn
        turn = 'VCPAIR LOCAL 307 42'
        rows = ['VCDRAW 39 39 2 50 2 70', self.first, self.last]
        with self.assertRaises(ValueError):
            before_turn(self.lines + rows + [turn], 307, 2)
        initial, first, last = [row.replace('VCDRAW ', 'VCDRAW MAIN ') for row in rows]
        aux = first.replace('MAIN', 'SECONDARY')
        with self.assertRaisesRegex(ValueError, 'insufficient'):
            before_turn(self.lines + [initial, aux, last, turn], 307, 2)
        with self.assertRaisesRegex(ValueError, 'intact'):
            before_turn(self.lines + [initial.replace('MAIN', 'SECONDARY'), first, last, turn], 307, 2)
        self.assertEqual([40, 41], before_turn(self.lines + [initial, aux, first, last, turn], 307, 2))
        self.assertEqual((2, [40, 41]), self.verify(self.lines + [aux, first, last], self.data))
        with self.assertRaisesRegex(ValueError, 'differently'):
            self.verify(self.lines + [aux + '1', first, last], self.data)

    def test_correct_survivors_do_not_excuse_stale_or_collapsed_render_positions(self):
        from pair_draw import camera_gaps
        from accepted_shapes import HEADER
        origin = [0.] * 9 + [1.]
        left = [12., *origin[1:]]
        right = [6., *origin[1:]]
        # In the second frame the mass origin shifts one metre to the right.
        # The model itself only moved five metres to the right.
        right[3] = 1.
        data = HEADER.pack(40, *left, *origin, 0) + HEADER.pack(41, *left, *right, 0)
        rows = ['VCCAMERA 40 7 0 14 0 12 0 0', 'VCCAMERA 40 9 0 2 0 0 0 0',
                self.first.replace('VCDRAW ', 'VCDRAW MAIN '),
                'VCCAMERA 41 7 0 14 0 12 0 0', 'VCCAMERA 41 9 0 8 0 6 0 0',
                self.last.replace('VCDRAW ', 'VCDRAW MAIN ')]
        secondary = [s.replace('MAIN', 'SECONDARY') for s in rows[3:]]
        self.assertEqual([(40, 41, 5., 1)], camera_gaps(rows[:3] + secondary + rows[3:], data))
        for invalid in ('41 9 0 14 0 6 0 0', '41 9 0 2 0 0 0 0', '41 9 0 nan 0 6 0 0',
                        '40 9 0 8 0 6 0 0', '41 7 0 8 0 6 0 0'):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                camera_gaps(rows[:4] + ['VCCAMERA ' + invalid, rows[5]], data)

    def test_distinguish_coalesced_physics_steps_from_skipped_render_batches(self):
        from pair_draw import stage_counts
        from accepted_shapes import CHANGE, HEADER
        pose = [0.] * 9 + [1.]
        def loss(x):
            return CHANGE.pack(1, x, 0, 0, 0., 1., 1., 1., 0., 0., 0.)

        data = b''.join(HEADER.pack(i, *pose, *pose, 1) + loss(i) for i in range(38, 42))
        batches = ['VCBATCH 38 39 200', 'VCBATCH 40 40 150', 'VCBATCH 41 41 150']
        rows = [self.first.replace('VCDRAW ', 'VCDRAW SECONDARY '),
                self.last.replace('VCDRAW ', 'VCDRAW MAIN ')]
        self.assertEqual((4, 3, 1), stage_counts(batches + rows + rows, data))
        with self.assertRaises(ValueError):
            stage_counts(batches[:1] + batches[2:] + rows, data)
        with self.assertRaises(ValueError):
            stage_counts(batches + [rows[1].replace('41 41', '38 38')], data)

    def test_wire_bytes_charge_only_the_last_shape_per_side_and_cell(self):
        from accepted_shapes import HEADER, CHANGE
        from pair_draw import wire_cost
        pose = [0.] * 9 + [1.]
        data = self.data + HEADER.pack(42, *pose, *pose, 1) + CHANGE.pack(
            1, 1, 0, 0, 1., .25, 1., 1., .375, -0., 0.)
        # Two losses at the same coordinates on opposite ships, one surviving cut.
        self.assertEqual((385, 217, 385, 217), wire_cost(['VCBATCH 40 42 217'], data))
        self.assertEqual((634, 418, 317, 213), wire_cost(
            ['VCBATCH 40 40 317', 'VCBATCH 41 42 317'], data))
        for bad in ([], ['VCBATCH 40 42 209'], ['VCBATCH 40 40 317', 'VCBATCH 41 42 213'],
                    ['VCBATCH 41 42 317'], ['VCBATCH 40 99999 181']):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                wire_cost(bad, data)

    def test_an_entire_crush_front_must_not_collapse_to_one_main_frame(self):
        from pair_draw import verify_progression
        # Measured vs5ah step losses. The third damaged view alone
        # accounts for 359 of 614. A secondary pass cannot fill the gap.
        draws = ['VCDRAW MAIN %d %d 0 0 0 0' % (k, k) for k in (3047, 3053, 3054, 3060, 3067, 3085)]
        losses = {3052: 2, 3053: 4, 3054: 3, 3055: 51, 3056: 58, 3057: 62, 3058: 59, 3059: 83,
                  3060: 46, 3061: 37, 3062: 44, 3063: 41, 3064: 38, 3065: 1, 3066: 40, 3068: 26, 3069: 19}
        extra = 'VCDRAW MAIN 3057 3057 0 0 0 0'
        with self.assertRaisesRegex(ValueError, '359 of 614'):
            verify_progression(draws[:3] + [extra.replace('MAIN', 'SECONDARY')] + draws[3:], losses, 614)
        verify_progression(draws[:3] + [extra] + draws[3:], losses, 614)
        # A real one-step failure is allowed. Never demand invented intermediate frames.
        verify_progression(draws, {3052: 4, 3057: 610}, 614)
