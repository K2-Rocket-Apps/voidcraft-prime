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
