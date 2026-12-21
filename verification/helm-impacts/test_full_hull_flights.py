"""Real, isolated Minecraft pair flights from issue #1020."""
import gzip
from pathlib import Path
import unittest

import hull_advance
import owned_receipts


def read(tag):
    with gzip.open(Path(__file__).with_name(tag + '.txt.gz'), 'rt') as f:
        rows = f.read().splitlines()
    return rows, {tuple(map(int, line.split()[1:])) for line in rows if line.startswith('SAVED ')}


class FullHullFlights(unittest.TestCase):
    def test_strake_releases_with_complete_server_delivery(self):
        rows, saved = read('strake1')
        result = hull_advance.measure(rows)
        hull_advance.require_progress(result)
        self.assertAlmostEqual(result.advance, 62.4730322646)
        self.assertEqual((result.failure_steps, result.failed, len(saved)), (56, 3848, 9108))
        work, exported, drained, counts = owned_receipts.audit_pair_release(rows, saved)
        self.assertEqual((drained, counts), (0, (3858, 199)))
        self.assertAlmostEqual(work / 1e9, 22.22260895)
        self.assertAlmostEqual(exported / 1e9, 3.58486326)

    def test_endeavour_shutdown_must_not_pass_as_live_delivery(self):
        rows, saved = read('vs3d')
        # The prefix gives diagnostic measurements. The whole flight must fail.
        end = max(i for i, row in enumerate(rows) if row.startswith('VCPAIR MOTION '))
        result = hull_advance.measure(rows[:end+1])
        self.assertAlmostEqual(result.advance, 39.2567559372)
        self.assertEqual((result.failed, result.applied), (1925, 691))
        with self.assertRaisesRegex(ValueError, '1234 edits'):
            hull_advance.require_progress(result)
        with self.assertRaisesRegex(ValueError, 'aborted flight'):
            hull_advance.measure(rows)
        with self.assertRaises(ValueError):
            owned_receipts.audit_pair_release(rows, saved)

    def test_unexplained_reversal_invalidates_the_physics_result(self):
        rows, _ = read('strake1')
        with self.assertRaisesRegex(ValueError, '18617'):
            hull_advance.require_response(rows, [1, 2])
        rows, _ = read('vs3d')
        self.assertEqual(len(hull_advance.require_response(rows, [1, 2])), 438)

    def test_full_platform_clearance_replays_but_does_not_certify_release(self):
        rows, saved = read('strake2')
        result = hull_advance.measure(rows)
        hull_advance.require_progress(result)
        self.assertAlmostEqual(result.peak_advance, 61.1952543718)
        self.assertEqual((result.failure_steps, result.failed), (58, 3695))
        self.assertEqual(len(hull_advance.require_response(rows, [1, 2])), 1778)
        _, _, drained, counts = owned_receipts.audit_pair_stop(rows, saved)
        self.assertEqual((drained, counts), (0, (3525, 172)))
        with self.assertRaisesRegex(ValueError, 'missing release'):
            owned_receipts.audit_pair_release(rows, saved)
