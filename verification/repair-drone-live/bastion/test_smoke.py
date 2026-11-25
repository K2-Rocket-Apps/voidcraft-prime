"""Synthetic judge regressions; these samples are not live packet evidence."""
import csv
import importlib.util
from pathlib import Path
import tempfile
import unittest

spec = importlib.util.spec_from_file_location(
    'repair_drone_smoke', Path(__file__).resolve().parents[3] / 'scripts/repair-drone-smoke.py')
smoke = importlib.util.module_from_spec(spec)
spec.loader.exec_module(smoke)


class WireEvidenceTest(unittest.TestCase):
    def setUp(self):
        self.summary = {'run': 'selected-run', 'ship': 1, 'startTick': 160, 'flight': {'lastTick': 260}}
        self.rows = [dict(run='selected-run', ship=1, tick=t, bytes=8000, tasks=30,
                          omittedTasks=50, bulkheads=64, sources=32) for t in range(140, 261, 20)]

    def verify(self):
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / 'wire.csv'
            with path.open('w') as output:
                writer = csv.DictWriter(output, fieldnames=self.rows[0].keys())
                writer.writeheader()
                writer.writerows(self.rows)
            return smoke.verify_wire(path, self.summary)

    def test_bounded_packets_covering_the_actual_repair_cycle_pass(self):
        result = self.verify()
        self.assertEqual(8000, result['maxEncodedBytes'])
        self.assertEqual(50, result['maxOmittedTasks'])

    def test_one_oversized_packet_fails(self):
        self.rows[3]['bytes'] = 8193
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_packet_observation_gap_fails(self):
        self.rows.pop(3)
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_duplicate_packet_tick_fails(self):
        self.rows[3]['tick'] = self.rows[2]['tick']
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_wrong_ship_cannot_contribute_to_a_selected_run(self):
        self.rows[3]['ship'] = 2
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_missing_post_damage_packets_fails(self):
        self.rows = self.rows[:2]
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_missing_recovery_packet_observations_fails(self):
        self.rows = self.rows[:-2]
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_post_damage_packets_must_include_damage_tasks(self):
        for row in self.rows:
            if row['tick'] > self.summary['startTick']:
                row['tasks'] = 0
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_other_run_is_ignored(self):
        self.rows.insert(0, dict(self.rows[0], run='old-run', bytes=9000, ship=2))
        self.assertEqual(8000, self.verify()['maxEncodedBytes'])


if __name__ == '__main__':
    unittest.main()
