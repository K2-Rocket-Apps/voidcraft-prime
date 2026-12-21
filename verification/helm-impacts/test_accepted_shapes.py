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
