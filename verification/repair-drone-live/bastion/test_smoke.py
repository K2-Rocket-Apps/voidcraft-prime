"""Synthetic judge regressions; these samples are not live packet evidence."""
import csv
from contextlib import redirect_stdout
import importlib.util
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, call, patch

spec = importlib.util.spec_from_file_location(
    'repair_drone_smoke', Path(__file__).resolve().parents[3] / 'scripts/repair-drone-smoke.py')
smoke = importlib.util.module_from_spec(spec)
spec.loader.exec_module(smoke)


class FailureDiagnosticsTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.directory = Path(temporary.name)
        self.selected = dict(run='failed-space', ship=1, phase='space', startTick=100,
                             status='FAIL', flight={'lastTick': 120})
        (self.directory / 'exercise-space.json').write_text(json.dumps(self.selected))
        (self.directory / 'failure-space-drones.txt').write_text('fleet ship#1 drones=6\n17 DISABLED_ADRIFT\n')
        self.write_csv('fleet-ticks.csv', [self.fleet_row(121)])
        self.write_csv('drone-navigation.csv', [dict(run='failed-space', ship=1, tick=121, drone=17, bay=1,
                                                    state='DOCKING', navigation='WAITING_TRAFFIC', task=1,
                                                    fault='NONE', bayFault='NONE', batteryPercent=20)])
        self.write_csv('bay-pump.csv', [dict(run='failed-space', ship=1, tick=121, bay=1, drone=17, task=1,
                                           attemptTick=110, intent='RECOVER', done='false', fault='BAY_INTERLOCK',
                                           progressed='true', target='CABIN', poseChanged='false')])
        self.write_csv('bay-obstructions.csv', [dict(run='failed-space', ship=1, tick=121, bay=1, blockerDrone=18)])

    @staticmethod
    def fleet_row(tick, **changes):
        return dict(dict(run='failed-space', ship=1, tick=tick, adrift=0, destroyed=0, healthMin=250), **changes)

    def write_csv(self, name, rows):
        with (self.directory / name).open('w', newline='') as output:
            writer = csv.DictWriter(output, fieldnames=rows[0].keys())
            writer.writeheader()
            writer.writerows(rows)

    def capture(self):
        output = io.StringIO()
        with redirect_stdout(output), patch.object(smoke.subprocess, 'Popen') as start:
            smoke.print_failure_diagnostics(self.directory)
        start.assert_not_called()
        text = output.getvalue()
        return text, [json.loads(line.removeprefix('DRONE_FAILURE_DIAGNOSTIC ')) for line in text.splitlines()]

    @staticmethod
    def find(records, kind, filename=None):
        return next(row for row in records if row['kind'] == kind
                    and (filename is None or row.get('file') == filename))

    def test_captured_report_and_first_catastrophe_survive_the_stale_flight_frontier(self):
        self.write_csv('fleet-ticks.csv', [self.fleet_row(130, run='old-run', adrift=1),
                                         self.fleet_row(130, ship=2, adrift=1), self.fleet_row(100, adrift=1),
                                         self.fleet_row(121), self.fleet_row(130, adrift=1),
                                         self.fleet_row(131, adrift=1)])
        (self.directory / 'exercise.json').write_text(json.dumps(dict(self.selected, run='old-run', phase='overworld')))
        _, records = self.capture()
        self.assertIn('17 DISABLED_ADRIFT', self.find(records, 'console-report')['text'])
        bad = self.find(records, 'first-catastrophic-in-scan')
        self.assertEqual('observed', bad['status'])
        self.assertEqual('130', json.loads(bad['text'])['tick'])
        self.assertFalse(bad['prefixTruncated'])
        tail = self.find(records, 'final-rows', 'fleet-ticks.csv')
        self.assertEqual(3, tail['rowsSelected'])
        self.assertTrue(all(row['run'] == 'failed-space' for row in records))

    def test_each_actual_catastrophic_predicate_is_visible(self):
        for fields in ({'adrift': 1}, {'destroyed': 1}, {'healthMin': 0}):
            with self.subTest(fields=fields):
                self.write_csv('fleet-ticks.csv', [self.fleet_row(130, **fields)])
                _, records = self.capture()
                row = json.loads(self.find(records, 'first-catastrophic-in-scan')['text'])
                self.assertEqual({key: str(value) for key, value in fields.items()},
                                 {key: row[key] for key in fields})

    def test_recent_per_drone_transitions_survive_a_long_unchanged_wait(self):
        rows = []
        for tick, state in ((110, 'TRANSIT'), (120, 'RETURN_APPROACH'),
                            (130, 'EMERGENCY_RECALL'), (140, 'DISABLED_ADRIFT')):
            rows.extend(dict(run='failed-space', ship=1, tick=tick, drone=unit, bay=unit - 16,
                             state=state, navigation='WAITING_TRAFFIC', task=1, fault='NONE', bayFault='NONE')
                        for unit in (17, 18))
        last = rows[-2:]
        rows.extend(dict(row, tick=tick) for tick in range(150, 201) for row in last)
        self.write_csv('drone-navigation.csv', rows)
        _, records = self.capture()
        transitions = self.find(records, 'recent-transitions', 'drone-navigation.csv')
        changed = [json.loads(line) for line in transitions['text'].splitlines()]
        for unit in (17, 18):
            self.assertEqual(['140', '130', '120'], [row['tick'] for row in changed if row['drone'] == str(unit)])
        self.assertEqual(2, transitions['transitionRowsOmittedInScan'])
        self.assertEqual(24, self.find(records, 'final-rows', 'drone-navigation.csv')['rowsSelected'])

    def test_final_rows_are_bounded_without_losing_an_earlier_trigger_in_the_scan(self):
        self.write_csv('fleet-ticks.csv', [self.fleet_row(tick, adrift=int(tick == 125))
                                         for tick in range(101, 201)])
        _, records = self.capture()
        self.assertEqual('125', json.loads(self.find(records, 'first-catastrophic-in-scan')['text'])['tick'])
        tail = self.find(records, 'final-rows', 'fleet-ticks.csv')
        self.assertEqual(24, tail['rowsSelected'])
        self.assertEqual(76, tail['rowsOmittedInScan'])
        self.assertEqual(['200', '199'], [json.loads(line)['tick'] for line in tail['text'].splitlines()[:2]])

    def test_a_bounded_file_window_reports_its_missing_prefix(self):
        self.write_csv('fleet-ticks.csv', [self.fleet_row(tick, adrift=int(tick in (101, 400)))
                                         for tick in range(101, 401)])
        with patch.object(smoke, 'FAILURE_SCAN_BYTES', 512):
            _, records = self.capture()
        bad = self.find(records, 'first-catastrophic-in-scan')
        self.assertTrue(bad['prefixTruncated'])
        self.assertGreater(bad['scannedFromByte'], 0)
        self.assertEqual('400', json.loads(bad['text'])['tick'])

    def test_unicode_reports_and_long_routes_obey_the_actual_stdout_byte_budget(self):
        (self.directory / 'failure-space-drones.txt').write_text('\u4e2d\n' * 20_000)
        self.write_csv('drone-navigation.csv', [dict(run='failed-space', ship=1, tick=130, drone=17,
                                                    state='RETURN_APPROACH', route='\u4e2d' * 30_000)])
        output, records = self.capture()
        self.assertLessEqual(len(records), 9)
        self.assertLessEqual(len(output.encode('utf-8')), 9 * smoke.FAILURE_RECORD_BYTES)
        self.assertTrue(all(len(line.encode('utf-8')) + 1 <= smoke.FAILURE_RECORD_BYTES
                            for line in output.splitlines()))
        report = self.find(records, 'console-report')
        self.assertTrue(report['readTruncated'])
        self.assertTrue(report['textTruncated'])
        self.assertTrue(self.find(records, 'final-rows', 'drone-navigation.csv')['textTruncated'])

    def test_missing_and_malformed_files_are_reported_without_replacing_the_original_failure(self):
        (self.directory / 'failure-space-drones.txt').unlink()
        self.write_csv('fleet-ticks.csv', [self.fleet_row(130, healthMin='invalid')])
        with self.assertRaisesRegex(RuntimeError, 'original fatal fleet evidence'):
            try:
                raise RuntimeError('original fatal fleet evidence')
            finally:
                _, records = self.capture()
        self.assertEqual('unavailable', self.find(records, 'console-report')['status'])
        self.assertEqual('unavailable', self.find(records, 'final-rows', 'fleet-ticks.csv')['status'])
        self.assertEqual('captured', self.find(records, 'final-rows', 'bay-pump.csv')['status'])
        self.assertEqual(self.selected, json.loads((self.directory / 'exercise-space.json').read_text()))

    def test_malformed_latest_selection_cannot_fall_back_to_an_old_success(self):
        (self.directory / 'exercise-space.json').write_text('{')
        (self.directory / 'exercise.json').write_text(json.dumps(dict(self.selected, phase='overworld')))
        _, records = self.capture()
        self.assertEqual(1, len(records))
        self.assertEqual('unavailable', records[0]['status'])

    def test_missing_selection_is_explicit(self):
        (self.directory / 'exercise-space.json').unlink()
        _, records = self.capture()
        self.assertEqual(1, len(records))
        self.assertEqual('missing', records[0]['status'])

    def test_a_report_captured_before_damage_does_not_invent_a_csv_start_tick(self):
        self.selected.pop('startTick')
        (self.directory / 'exercise-space.json').write_text(json.dumps(self.selected))
        _, records = self.capture()
        self.assertIn('17 DISABLED_ADRIFT', self.find(records, 'console-report')['text'])
        self.assertIsNone(records[0]['startTick'])
        self.assertEqual('unavailable', self.find(records, 'csv-scope')['status'])
        self.assertFalse(any(row['kind'] == 'first-catastrophic-in-scan' for row in records))

    def test_broken_stdout_cannot_replace_the_original_mission_failure(self):
        with patch('builtins.print', side_effect=BrokenPipeError('closed Actions stdout')):
            with self.assertRaisesRegex(RuntimeError, 'original fatal fleet evidence'):
                try:
                    raise RuntimeError('original fatal fleet evidence')
                finally:
                    smoke.print_failure_diagnostics(self.directory)


class ServerShutdownTest(unittest.TestCase):
    def test_watchdog_gets_bounded_time_to_finish_its_crash_report(self):
        process = Mock(pid=123, returncode=1)
        process.poll.return_value = None
        process.wait.return_value = 1
        console = Mock()
        console.send.side_effect = RuntimeError('Dedicated server failed: watchdog')
        with patch.object(smoke.os, 'killpg') as kill:
            self.assertEqual(1, smoke.stop_server(process, console))
        process.wait.assert_called_once_with(timeout=5)
        kill.assert_not_called()

    def test_a_failed_wrapper_still_running_after_grace_is_terminated(self):
        process = Mock(pid=123)
        process.poll.return_value = None
        process.wait.side_effect = [smoke.subprocess.TimeoutExpired('runServer', 5), -15]
        console = Mock()
        console.send.side_effect = RuntimeError('Dedicated server failed: watchdog')
        with patch.object(smoke.os, 'killpg') as kill:
            with self.assertRaisesRegex(RuntimeError, 'did not stop cleanly'):
                smoke.stop_server(process, console)
        self.assertEqual([call(timeout=5), call(timeout=30)], process.wait.call_args_list)
        kill.assert_called_once_with(123, smoke.signal.SIGTERM)

    def test_an_already_exited_server_returns_its_actual_code_without_console_io(self):
        process = Mock(returncode=1)
        process.poll.return_value = 1
        console = Mock()
        self.assertEqual(1, smoke.stop_server(process, console))
        console.send.assert_not_called()
        process.wait.assert_not_called()

    def test_live_server_still_uses_normal_clean_shutdown(self):
        process = Mock()
        process.poll.return_value = None
        process.wait.return_value = 0
        console = Mock()
        with patch.object(smoke.os, 'killpg') as kill:
            self.assertEqual(0, smoke.stop_server(process, console))
        console.send.assert_called_once_with('stop')
        process.wait.assert_called_once_with(timeout=120)
        kill.assert_not_called()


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

    def test_later_relocation_observations_cannot_change_a_completed_phase(self):
        self.rows.append(dict(self.rows[-1], tick=400, tasks=0))
        self.assertEqual(7, self.verify()['samples'])


class VacuumPumpEvidenceTest(unittest.TestCase):
    def setUp(self):
        self.summary = {'run': 'vacuum-run', 'ship': 1, 'startTick': 160, 'flight': {'lastTick': 3000}}
        self.rows = []
        chamber, cabin = 101325.0, 101325.0
        molar_pressure = 8.314462618 * 293.15
        tick = 200
        while chamber > 5000:
            # A normal continuing attempt may have brief no-transfer power/topology waits.
            moved = 0 if tick % 50 == 0 else 2.0
            after_chamber = chamber - moved * molar_pressure / 64
            after_cabin = cabin + moved * molar_pressure / 1509
            self.rows.append(dict(run='vacuum-run', ship=1, tick=tick, bay=1, drone=1, task=11,
                                  attemptTick=180, intent='LAUNCH', done='false', fault='BAY_INTERLOCK',
                                  progressed='true' if moved else 'false', dimension='voidcraft:space',
                                  valid='true', chamberVolume=64, cabinVolume=1509,
                                  chamberBefore=chamber, chamberAfter=after_chamber,
                                  cabinBefore=cabin, cabinAfter=after_cabin,
                                  exterior=0, molarPressure=molar_pressure, pumpRate=2.0,
                                  interlockThreshold=5000, target='EXTERIOR', poseChanged='false'))
            chamber, cabin = after_chamber, after_cabin
            tick += 1
        self.rows.append(dict(self.rows[-1], tick=tick + 10, done='true', fault='NONE', progressed='false',
                              chamberBefore=chamber, chamberAfter=chamber, cabinBefore=cabin,
                              cabinAfter=cabin, poseChanged='true'))

    def verify(self):
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / 'pump.csv'
            with path.open('w') as output:
                writer = csv.DictWriter(output, fieldnames=self.rows[0].keys())
                writer.writeheader()
                writer.writerows(self.rows)
            return smoke.verify_vacuum_pump(path, self.summary)

    def test_actual_long_conserved_transfer_and_later_launch_completion_pass(self):
        result = self.verify()['qualifiedLaunches'][0]
        self.assertEqual(1265, result['positiveTransferTicks'])
        self.assertAlmostEqual(2530, result['movedMoles'])
        self.assertEqual(self.rows[-1]['tick'], result['launchDoneTick'])
        self.assertLessEqual(result['finalPressurePascals'], 5000)

    def test_pump_requests_without_actual_gas_work_fail(self):
        for row in self.rows:
            row['progressed'] = 'false'
            row['chamberAfter'] = row['chamberBefore']
            row['cabinAfter'] = row['cabinBefore']
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_a_false_progress_flag_cannot_substitute_for_gas_transfer(self):
        self.rows[1]['chamberAfter'] = self.rows[1]['chamberBefore']
        self.rows[1]['cabinAfter'] = self.rows[1]['cabinBefore']
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_nonconserved_transfer_fails(self):
        self.rows[1]['cabinAfter'] = self.rows[1]['cabinBefore']
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_invalid_topology_cannot_claim_progress(self):
        self.rows[1]['valid'] = 'false'
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_brief_dirty_topology_without_transfer_does_not_split_a_launch(self):
        for row in self.rows:
            if row['progressed'] == 'false' and row['done'] == 'false':
                row['valid'] = 'false'
                row['chamberBefore'] = row['chamberAfter'] = 'NaN'
        self.assertEqual(1265, self.verify()['qualifiedLaunches'][0]['positiveTransferTicks'])

    def test_overworld_pressure_cannot_qualify_as_vacuum(self):
        self.rows[1]['dimension'] = 'minecraft:overworld'
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_aborted_and_retried_launches_cannot_pool_pumping(self):
        for index, row in enumerate(self.rows):
            row['attemptTick'] += (index // 435) * 435
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_a_changed_assignment_cannot_pool_pumping(self):
        for index, row in enumerate(self.rows):
            row['task'] += index // 435
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_pumping_without_eventual_physical_launch_fails(self):
        self.rows[-1]['done'] = 'false'
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_reported_done_without_observed_post_pump_motion_fails(self):
        self.rows[-1]['poseChanged'] = 'false'
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_short_pumping_holds_separated_by_normal_motion_cannot_pool_work(self):
        for index in (435, 870):
            self.rows[index].update(progressed='false', poseChanged='true', fault='NONE')
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_fault_free_steps_also_reset_the_stall_deadline(self):
        for index in (435, 870):
            self.rows[index].update(progressed='false', fault='NONE')
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_premature_launch_above_the_real_interlock_threshold_fails(self):
        self.rows = self.rows[:700]
        last = self.rows[-1]
        self.rows.append(dict(last, tick=last['tick'] + 10, done='true', fault='NONE', progressed='false',
                              chamberBefore=last['chamberAfter'], cabinBefore=last['cabinAfter'],
                              poseChanged='true'))
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_interior_target_pumping_cannot_substitute_for_exterior_vacuum_work(self):
        for row in self.rows:
            row['target'] = 'CABIN'
            row['cabinBefore'] -= 101325
            row['cabinAfter'] -= 101325
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_one_ship_cannot_supply_another_ship_pump_evidence(self):
        self.rows[1]['ship'] = 2
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_duplicate_tick_cannot_inflate_real_work(self):
        self.rows.insert(2, dict(self.rows[1]))
        with self.assertRaises(RuntimeError):
            self.verify()

    def test_previous_run_cannot_contribute_pump_evidence(self):
        self.rows.insert(0, dict(self.rows[1], run='old-run', ship=2, dimension='minecraft:overworld'))
        self.assertEqual(1265, self.verify()['qualifiedLaunches'][0]['positiveTransferTicks'])


if __name__ == '__main__':
    unittest.main()
