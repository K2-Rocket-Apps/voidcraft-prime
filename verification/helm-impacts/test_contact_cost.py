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

    def test_batch_durations_are_cumulative_and_ticks_can_have_multiple_drains(self):
        trace = self.trace[:3] + [
            'VCERODE TICK 23 150000010 5000000 5000000 1 2 2',
            'VCERODE BATCH 0 1 700000', 'VCERODE BATCH 1 2 500000',
            'VCERODE ECPU 0 300000 Block{a}', self.trace[4],
            'VCERODE ECPU 1 80000 Block{b}', self.trace[5]]
        cost = summarize(trace)['mutation']
        self.assertEqual(cost['cpu_ms'], .38)
        self.assertEqual(cost['wall_ms'], 1.2)
        self.assertEqual(cost['per_cell_cpu_ms']['maximum'], .3)
        trace[1] = trace[1].replace('600 1 2', '600 2 2')
        trace[-1] = "VCERODE EDIT 56200010 1 1 0 22 21 100000"
        self.assertEqual(summarize(trace)["mutation"]["batches"], 2)
        trace[4:6] = ['VCERODE BATCH 0 2 900000']
        trace[-2:] = ['VCERODE ECPU 1 330000 Block{b}',
                      'VCERODE EDIT 56200010 1 1 0 22 21 700000']
        cost = summarize(trace)['mutation']
        self.assertEqual(cost['cpu_ms'], .33)
        self.assertEqual(cost['per_cell_cpu_ms']['p50'], .03)
        self.assertEqual(cost['per_cell_wall_ms']['p50'], .2)
        for i, old, new in [(4,'0 2','1 2'),(4,'900000','600000'),(7,'330000','200000'),
                            (7,'1 ','2 '),(8,'700000','700001')]:
            changed = trace.copy()
            changed[i] = changed[i].replace(old,new)
            with self.subTest(i=i), self.assertRaises(ValueError):
                summarize(changed)
        with self.assertRaises(ValueError):
            summarize(trace[:4]+trace[5:])


class SolverCost(unittest.TestCase):
    def setUp(self):
        self.trace = [
            'VCERODE TIME 20 900000 800000',
            'VCERODE STEP 20 140 0 0 0 0 0 1 1600000',
            'VCERODE TIME 26 55000000 28000000',
            'VCERODE STEP 26 110 100 12 7 0 0 5 62000000',
            'VCERODE TIME 32 1000000 900000',
            'VCERODE STEP 32 -4 600 15 15 0 0 3 2100000']

    def test_impact_and_free_callbacks_have_separate_denominators(self):
        from contact_cost import physics
        result = physics(iter(self.trace))
        self.assertEqual(result['intervals'], 3)
        self.assertEqual(result['loaded'], 2)
        self.assertEqual(result['loaded_solver_wall_ms'], dict(p50=1, p95=55, p99=55, maximum=55))
        self.assertEqual(result['loaded_solver_cpu_ms']['maximum'], 28)
        self.assertEqual(result['loaded_callback_ms']['maximum'], 62)
        self.assertEqual(result['loaded_over_interval'], 1)
        self.assertEqual(result['peak_step'], 26)

    def test_rejects_incomplete_costs_and_impossible_spans(self):
        from contact_cost import physics
        for rows in ([], self.trace[:2], self.trace[:-1], self.trace[1:],
                     self.trace + self.trace, self.trace[:2] + self.trace[3:],
                     [s.replace('55000000', '95000000') for s in self.trace],
                     [s.replace('28000000', '-1') for s in self.trace],
                     [s.replace('110 100', '110 NaN') for s in self.trace]):
            with self.subTest(rows=rows), self.assertRaises(ValueError):
                physics(rows)


class TerrainCost(unittest.TestCase):
    def setUp(self):
        self.rows = [
            'VCERODE TICK 20 10 20000000 4000000 500 2 2',
            'VCERODE TICK 21 50000010 60000000 10000000 600 2 2',
            'VCERODE TICK 22 110000010 30000000 28000000 500 2 2',
            'LAND STEP 18 0 0 0 0 0 0 0 0 0 0 0 0 0 1 40000000',
            'LAND STEP 24 0 0 0 12 0 0 0 0 0 0 2 0 0 5 17000000',
            'LAND EDIT 21 0 0 51000010 1 2 3 Block{test:hull}',
            'LAND EDIT 21 0 1 53000010 1 2 4 Block{test:hull}']

    def test_after_pair_release_world_clocks_are_independent_of_pair_totals(self):
        from contact_cost import terrain
        report = terrain(self.rows)
        self.assertEqual((2, 1, 1), (report['edits'], report['ticks'], report['over_50ms']))
        self.assertEqual(60, report['wall_ms']['maximum'])
        self.assertEqual(10, report['cpu_ms']['maximum'])
        self.assertEqual(1, report['loaded_over_interval'])
        self.assertEqual(24, report['peak_step'])
        self.assertEqual(17, report['loaded_callback_ms']['maximum'])

    def test_missing_expensive_sample_invalidates_timing(self):
        from contact_cost import terrain
        for bad in [self.rows[:-1], self.rows[0:1] + self.rows[2:], self.rows + self.rows[-1:],
                    self.rows[:4] + [self.rows[4].replace('17000000', '-1')] + self.rows[5:],
                    self.rows[:-1] + [self.rows[-1].replace('53000010', '30000000')]]:
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                terrain(bad)


class PairCost(unittest.TestCase):
    def setUp(self):
        self.rows = [
            'VCPAIR TIME 30 26000000 16000000',
            'VCPAIR RESULT 30 0 0 0 1 0 0 0 0 29000000 0 0 0',
            'VCPAIR TIME 36 1000000 700000',
            'VCPAIR RESULT 36 5 5 0 3 0 1 0 0 19000000 0 0 0',
            'VCPAIR TIME 42 18000000 12000000',
            'VCPAIR RESULT 42 4 4 0 4 1 1 0 1 22000000 0 0 0']

    def test_pair_ownership_includes_cold_acquisition_without_counting_it_as_work(self):
        from contact_cost import pair
        cost = pair(self.rows)
        self.assertEqual((3, 2), (cost['intervals'], cost['loaded']))
        self.assertEqual(29, cost['instrumented_callback_ms']['maximum'])
        self.assertEqual(22, cost['loaded_callback_ms']['maximum'])
        self.assertEqual(18, cost['loaded_solve_ms']['maximum'])
        self.assertEqual(12, cost['loaded_cpu_ms']['maximum'])
        self.assertEqual(1, cost['loaded_solve_over_interval'])
        self.assertEqual(2, cost['loaded_callback_over_interval'])
        old = pair(self.rows[1::2])
        self.assertNotIn('loaded_solve_ms', old)
        self.assertEqual(cost['loaded_callback_ms'], old['loaded_callback_ms'])

    def test_rejects_missing_duplicate_or_corrupt_physics_samples(self):
        from contact_cost import pair
        for bad in [[], self.rows[:2], self.rows[:2]+self.rows[4:], self.rows[:-1],
                    self.rows[1:], self.rows + self.rows, self.rows[:2]+self.rows[3:]]:
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                pair(bad)
        for old, new in [('1000000 ', '31000000 '), ('700000','-1'), ('5 5','nan 5'),
                         ('29000000','0'), ('TIME 36','TIME 42')]:
            with self.subTest(old=old), self.assertRaises(ValueError):
                pair([row.replace(old,new) for row in self.rows])
