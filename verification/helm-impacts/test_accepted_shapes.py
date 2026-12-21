"""Checks for the optional physics frame capture validator."""
import gzip
import importlib.util
from pathlib import Path
import unittest


@unittest.skipUnless(importlib.util.find_spec('scipy'), 'optional offline SciPy geometry check')
class AcceptedShapes(unittest.TestCase):
    def setUp(self):
        import accepted_shapes
        self.check = accepted_shapes
        self.data = gzip.decompress(Path(__file__).with_name('vs3g-frames.bin.gz').read_bytes())
        with gzip.open(Path(__file__).with_name('vs3f-render.txt.gz'), 'rt') as f:
            self.stock = [line for line in f if line.startswith('VCSHAPE ')]

    def test_first_surviving_layers_require_their_paid_geometry(self):
        results = list(self.check.audit(self.stock, self.data))
        self.assertEqual(37, len(results))
        self.assertEqual((2985, 9, 2), results[5][:3])
        self.assertEqual((3016, 133, 2040), results[-1][:3])
        self.assertLess(max(r.depth for r in results), 1e-7)
        self.assertAlmostEqual(.962076587, results[-1].cube_depth, places=7)

    def test_bad_stream_never_counts_as_clear(self):
        for bad in (b'', self.data[:-1], self.data[:172] + self.data, self.data[172:] + self.data[:172]):
            with self.assertRaises(ValueError):
                list(self.check.audit(self.stock, bad))

    def test_next_host_pose_requires_matching_identity_and_no_missing_steps(self):
        c = self.check
        def sample(i):
            g = 1000 + i * 6
            return [f'VCPAIR LOCAL {g} {i}', f'VCERODE HOST {g} 1 2 3 4 5 6 7 8',
                    f'VCERODE INPUT {g} ' + '0 ' * 18 + '0 0 0 1 0 0 0 1 9 10',
                    f'VCPAIR CENTERS {g} {i} 0 0 12 13 14']
        lines = [line for i in range(2980, 3017) for line in sample(i)]
        result = list(c.frames(c.next_host(lines, self.data)))
        self.assertEqual(36, len(result))
        self.assertEqual([2981, 0, 0, 1, 2, 3, 0, 0, 0, 1], result[0][1][0].tolist())
        self.assertEqual([12, 13, 14, 4, 5, 6, 0, 0, 0, 1], result[0][1][1].tolist())
        self.assertEqual(list(c.frames(self.data))[5][2], result[5][2])
        for bad in [[], lines[4:], lines[:8] + lines[12:], lines[:5] + lines[6:],
                    lines[:5] + [lines[9]] + lines[6:], lines + sample(3016)]:
            with self.subTest(length=len(bad)), self.assertRaises(ValueError):
                c.next_host(bad, self.data)

    def test_endpoints_can_miss_passage_through_a_surviving_layer(self):
        c = self.check
        rows = [f'VCSHAPE {s} 0 0 0 0 0 0 1 1 1' for s in (0, 1)]

        def pose(x, local=0):
            return [x, 0., 0., local, 0., 0., 0., 0., 0., 1.]

        first = c.HEADER.pack(8, *pose(0), *pose(-2), 0)
        last = c.HEADER.pack(9, *pose(0), *pose(3), 0)
        crossing = first + last
        self.assertEqual([0., 0.], [r.depth for r in c.audit(rows, crossing)])
        self.assertGreater(max(r.depth for r in c.audit(rows, crossing, interpolate=True)), .9)
        # The moving centre changes when material is lost. A change of local
        # origin alone cannot move the same model point through the other ship.
        shifted = first + c.HEADER.pack(9, *pose(0), *pose(3, 5), 0)
        self.assertEqual(0., max(r.depth for r in c.audit(rows, shifted, interpolate=True)))
        opened = first + c.HEADER.pack(9, *pose(0), *pose(3), 1) + c.CHANGE.pack(
            0, 0, 0, 0, 0., 1., 1., 1., 0., 0., 0.)
        self.assertEqual(0., max(r.depth for r in c.audit(rows, opened, interpolate=True)))

    def test_rotating_tip_cannot_cross_an_intact_cell_between_endpoints_unnoticed(self):
        c = self.check
        rows = ['VCSHAPE 0 3 0 0 0 0 0 1 1 1', 'VCSHAPE 1 0 0 0 0 0 0 1 1 1']
        target = [0., 3., 0., .5, .5, .5, 0., 0., 0., 1.]
        start = [0., 0., 0., .5, .5, .5, 0., 0., 0., 1.]
        end = start[:6] + [0., 0., 1., 0.]
        data = c.HEADER.pack(1, *start, *target, 0) + c.HEADER.pack(2, *end, *target, 0)
        self.assertEqual([0., 0.], [r.depth for r in c.audit(rows, data)])
        self.assertGreater(max(r.depth for r in c.audit(rows, data, interpolate=True)), .85)

    def test_host_substeps_may_cross_even_with_equal_endpoints(self):
        c = self.check
        rows = ['VCSHAPE 0 0 0 0 0 0 0 1 1 1', 'VCSHAPE 1 0 0 0 0 0 0 1 1 1']
        a = [0.] * 9 + [1.]
        b = [1.2] + a[1:]
        end = c.HEADER.pack(1, *a, *b, 0)
        poses = [[a, b]] * 20
        poses[9] = [a, [.9] + a[1:]]
        self.assertAlmostEqual(.1, next(c.audit(rows, end, path={1: poses})).depth)
        opened = c.HEADER.pack(1, *a, *b, 1) + c.CHANGE.pack(0, 0, 0, 0, 0., 1., 1., 1., 0., 0., 0.)
        self.assertEqual(0., next(c.audit(rows, opened, path={1: poses})).depth)
        with self.assertRaises(ValueError):
            list(c.audit(rows, end, path={1: poses[:-1]}))
        with self.assertRaisesRegex(ValueError, 'endpoint'):
            list(c.audit(rows, end, path={1: poses[:-1] + [[a, a]]}))

    def test_native_release_risk_counts_pairs_by_surviving_thickness(self):
        c = self.check
        rows = [f'VCSHAPE {side} {x} 0 0 0 0 0 1 1 1' for side in (0, 1) for x in (0, 2, 4, 6)]
        a = [0.] * 9 + [1.]
        b = [.6] + a[1:]
        data = (c.HEADER.pack(1, *a, *b, 3)
                + c.CHANGE.pack(0, 0, 0, 0, 1., .0002, 1., 1., -.4999, 0., 0.)
                + c.CHANGE.pack(1, 2, 0, 0, 1., .2, 1., 1., .4, 0., 0.)
                + c.CHANGE.pack(0, 4, 0, 0, 0., 1., 1., 1., 0., 0., 0.))
        report = []
        list(c.audit(rows, data, handoff=report.append))
        self.assertEqual([(1, 3, 1, 1)], report)
        report.clear()
        list(c.audit(rows, data + c.HEADER.pack(2, *a, *([10.] + a[1:]), 0), handoff=report.append))
        self.assertEqual([(2, 0, 0, 0)], report)
