import unittest

from contact_cost import summarize


class ContactCost(unittest.TestCase):
    def setUp(self):
        self.trace = [
            'VCERODE TICK 20 10 20000000 4000000 500 0 0',
            'VCERODE TICK 21 50000010 60000000 10000000 600 1 2',
            'VCERODE TICK 22 110000010 30000000 28000000 500 2 2',
            'VCERODE TICK 23 150000010 5000000 5000000 1 2 2',
            'VCERODE EDIT 56000010 0 0 1 55 21 500000',
            'VCERODE EDIT 111000010 1 1 0 22 22 100000']

    def test_only_whole_ticks_exposed_to_delivery(self):
        result = summarize(self.trace)
        self.assertEqual(result['ticks'], 2)
        self.assertEqual(result['wall_ms'], dict(p50=30, p95=60, p99=60, maximum=60))
        self.assertEqual(result['over_50ms'], 1)
        self.assertEqual(result["start_interval_ms"], dict(p50=40, p95=60, p99=60, maximum=60))
        self.assertEqual(result['server_allocated_bytes'], 1100)
        self.assertEqual(result['edits'], 2)
        self.assertEqual(result['delivery_span_ms'], 55)

    def test_gap_reversal_overwrite_or_unflushed_record_is_not_a_fast_run(self):
        for i, old, new in [(1, '21 ', '27 '), (1, '600 1 2', '600 3 2'),
                            (2, '500 2', '500 0'), (2, '110000010', '500'),
                            (4, '56000010', '1'), (5, '1 1 0', '0 1 0')]:
            lines = self.trace.copy()
            lines[i] = lines[i].replace(old, new)
            with self.subTest(i=i), self.assertRaises(ValueError):
                summarize(lines)
        with self.assertRaises(ValueError):
            summarize(self.trace[:-1])
