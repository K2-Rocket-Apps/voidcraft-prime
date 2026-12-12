"""Deterministic gate regressions; these fixtures are not live Minecraft evidence."""
import contextlib
import copy
import io
import json
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import exercise

ROSTER = ';'.join(str(i) for i in range(17, 23))
DOCK_SITES = ';'.join(f'{16 + i}:{i}:{1.0 + (i - 1) * 8}:2.0:3.0' for i in range(1, 7))


def tick(number, away=0, **overrides):
    row = dict(tick=str(number), commits='6', units='6', roster=ROSTER, away=str(away),
               docked=str(6 - away), transit=str(away), onStation='0', docking='0',
               adrift='0', destroyed='0', faults='0', batteryMin='75', healthMin='250',
               dockPoseMismatches='0', dockSites=DOCK_SITES)
    row.update({k: str(v) for k, v in overrides.items()})
    return row


def panel(number, material='voidcraft:ablative_plate', index=0):
    return dict(tick=str(number), panel=str(index), localX=str(-28650000 + index), localY='140',
                localZ='12290000', worldX=str(index + 0.5), worldY='10.5', worldZ='0.5', material=material)


def receipt(number=200, index=0, **overrides):
    row = dict(tick=str(number), drone=str(17 + index), action='1', task=str(index + 1),
               localX=str(-28650000 + index), localY='140', localZ='12290000',
               material='voidcraft:hull_plating', count='1')
    row.update({k: str(v) for k, v in overrides.items()})
    return row


def queue(number, tasks=0, omitted=0):
    return dict(tick=str(number), tasks=str(tasks), omittedTasks=str(omitted))


def fleet_text(state='DOCKED_CHARGING', docked=6, fault='Optional.empty', health=250, battery=75, ship=1):
    lines = [
        f'drone USS Bastion {i} grade=CAPITAL bay={i} state={state} '
        f'pose=ModelPoint[x={1.0 + (i - 1) * 8}, y=2.0, z=3.0] task=Optional.empty '
        f'held=0 battery={battery} health={health} fault={fault}'
        for i in range(1, 7)]
    lines.append(f'fleet ship#{ship} drones=6 active=0 docked={docked} locker=0 capacity=1536 locked=false')
    return '\n'.join(lines)


class EvidenceGateTest(unittest.TestCase):
    def setUp(self):
        self.target = [exercise.DEFAULT_TARGETS[0]]
        self.base = {0: panel(160)}
        self.panels = [panel(160), panel(180, 'minecraft:air'), panel(220)]
        self.consumed = [receipt()]

    def repairs(self, panels=None, consumed=None):
        return exercise.repair_result(self.panels if panels is None else panels,
                                      self.consumed if consumed is None else consumed,
                                      self.base, self.target, 160, ROSTER)

    def test_correct_repair_receipts_pass(self):
        self.assertTrue(self.repairs()['complete'])

    def test_slow_motion_server_tick_is_not_mixed_with_simulation_tick(self):
        panels = [dict(row, serverTick=str(int(row['tick']) * 10)) for row in self.panels]
        self.assertTrue(self.repairs(panels=panels)['complete'])

    def test_six_commits_with_drones_still_out_is_incomplete(self):
        rows = [tick(t, away=6) for t in range(161, 401)]
        self.assertFalse(exercise.flight_result(rows, 160, 6, 6, ROSTER)['complete'])

    def test_healthy_sustained_redocking_passes(self):
        rows = [tick(161, away=6)] + [tick(t) for t in range(162, 182)]
        self.assertTrue(exercise.flight_result(rows, 160, 6, 6, ROSTER)['complete'])

    def test_flight_and_queue_use_a_common_frontier_without_poll_phase_coincidence(self):
        rows = [tick(161, away=6)] + [tick(t) for t in range(162, 240)]
        flight = exercise.flight_result(rows, 160, 6, 6, ROSTER, through_tick=220)
        self.assertTrue(flight['complete'])
        self.assertEqual(220, flight['lastTick'])
        self.assertEqual(239, flight['observedThroughTick'])
        self.assertTrue(exercise.repair_queue_result([queue(200), queue(220)], 160, 239)['complete'])

    def test_catastrophic_flight_after_queue_frontier_still_fails(self):
        rows = [tick(161, 6)] + [tick(t) for t in range(162, 240)] + [tick(240, adrift=1)]
        with self.assertRaisesRegex(exercise.EvidenceError, 'adrift'):
            exercise.flight_result(rows, 160, 6, 6, ROSTER, through_tick=220)

    def test_missing_fleet_coverage_or_twenty_docked_samples_at_frontier_waits(self):
        rows = [tick(161, 6)] + [tick(t) for t in range(162, 201)]
        self.assertFalse(exercise.flight_result(rows, 160, 6, 6, ROSTER, through_tick=220)['complete'])
        self.assertFalse(exercise.flight_result(rows, 160, 6, 6, ROSTER, through_tick=180)['complete'])

    def test_one_docked_sample_is_not_sustained_recovery(self):
        self.assertFalse(exercise.flight_result([tick(161, 6), tick(162)], 160, 6, 6, ROSTER)['complete'])

    def test_missing_or_old_flight_samples_cannot_pass(self):
        for rows in ([], [tick(159), tick(160)]):
            self.assertFalse(exercise.flight_result(rows, 160, 6, 6, ROSTER)['complete'])

    def test_destroyed_and_adrift_drones_fail_even_when_away_is_zero(self):
        for change in ({'destroyed': 6, 'healthMin': 0}, {'adrift': 6}):
            with self.subTest(change=change), self.assertRaises(exercise.EvidenceError):
                exercise.flight_result([tick(161, **change)], 160, 6, 6, ROSTER)

    def test_roster_replacement_and_missing_drone_fail(self):
        for row in (tick(161, roster='17;18;19;20;21;23'), tick(161, units=5)):
            with self.subTest(row=row), self.assertRaises(exercise.EvidenceError):
                exercise.flight_result([row], 160, 6, 6, ROSTER)

    def test_rewound_or_duplicated_ticks_fail(self):
        for rows in ([tick(161), tick(161)], [tick(162), tick(161)]):
            with self.subTest(rows=rows), self.assertRaises(exercise.EvidenceError):
                exercise.flight_result(rows, 160, 6, 6, ROSTER)

    def test_missing_middle_tick_cannot_hide_adrift_or_destruction(self):
        rows = [tick(161, 6)] + [tick(t) for t in range(180, 201)]
        with self.assertRaises(exercise.EvidenceError):
            exercise.flight_result(rows, 160, 6, 6, ROSTER)

    def test_battery_and_final_fault_prevent_success(self):
        for change in ({'batteryMin': 0}, {'faults': 1}):
            rows = [tick(161, 6)] + [tick(t, **change) for t in range(162, 182)]
            self.assertFalse(exercise.flight_result(rows, 160, 6, 6, ROSTER)['complete'])

    def test_nominally_docked_body_off_cradle_fails(self):
        rows = [tick(161, 6)] + [tick(t, dockPoseMismatches=1) for t in range(162, 182)]
        with self.assertRaises(exercise.EvidenceError):
            exercise.flight_result(rows, 160, 6, 6, ROSTER)

    def test_reassignment_and_missing_dock_identity_fail(self):
        swapped = DOCK_SITES.replace('17:1:', '18:1:').replace('18:2:', '17:2:')
        for mapping in (swapped, '', DOCK_SITES.replace(':2.0:', ':nan:', 1)):
            with self.subTest(mapping=mapping), self.assertRaises(exercise.EvidenceError):
                exercise.timing_samples([tick(160), tick(161, dockSites=mapping)], 6)

    def test_untouched_panels_are_not_repairs(self):
        self.assertFalse(self.repairs(panels=[panel(160), panel(220)])['complete'])

    def test_unknown_panel_read_is_not_observed_damage(self):
        self.assertFalse(self.repairs(panels=[panel(160), panel(180, 'unknown'), panel(220)])['complete'])

    def test_production_ablative_slag_then_exact_consumption_and_restoration_is_repair(self):
        self.assertTrue(self.repairs(panels=[panel(160), panel(180, 'voidcraft:slag'), panel(220)])['complete'])

    def test_slag_restoration_without_material_consumption_is_incomplete(self):
        self.assertFalse(self.repairs(panels=[panel(160), panel(180, 'voidcraft:slag'), panel(220)],
                                     consumed=[])['complete'])

    def test_unlisted_block_replacement_does_not_count_as_damage(self):
        self.assertFalse(self.repairs(panels=[panel(160), panel(180, 'minecraft:stone'), panel(220)])['complete'])

    def test_omitted_damage_remnant_preserves_air_only_compatibility(self):
        self.target = copy.deepcopy(self.target)
        self.target[0].pop('damageRemnant')
        self.assertTrue(self.repairs()['complete'])
        self.assertFalse(self.repairs(panels=[panel(160), panel(180, 'voidcraft:slag'), panel(220)])['complete'])

    def test_five_slag_repairs_cannot_qualify_a_six_target_mission(self):
        targets = exercise.DEFAULT_TARGETS
        baseline = {i: panel(160, index=i) for i in range(6)}
        panels = [panel(160, index=i) for i in range(6)]
        panels += [panel(180, 'voidcraft:slag', i) for i in range(6)]
        panels += [panel(220, 'voidcraft:ablative_plate' if i < 5 else 'voidcraft:slag', i) for i in range(6)]
        result = exercise.repair_result(panels, [receipt(index=i) for i in range(5)],
                                        baseline, targets, 160, ROSTER)
        self.assertFalse(result['complete'])
        self.assertEqual([t['label'] for t in targets[:5]], result['restoredTargets'])

    def test_restoration_without_material_consumption_is_incomplete(self):
        self.assertFalse(self.repairs(consumed=[])['complete'])

    def test_wrong_material_fails(self):
        with self.assertRaises(exercise.EvidenceError):
            self.repairs(consumed=[receipt(material='voidcraft:ablative_plate')])

    def test_hull_plating_recipe_restores_ablative_block_without_equating_their_ids(self):
        self.assertNotEqual(self.target[0]['material'], self.target[0]['repairMaterial'])
        self.assertTrue(self.repairs(consumed=[receipt(material='voidcraft:hull_plating')])['complete'])
        self.assertFalse(self.repairs(panels=[panel(160), panel(180, 'minecraft:air'),
                                             panel(220, 'voidcraft:hull_plating')])['complete'])

    def test_same_material_recipes_remain_compatible_when_repair_material_is_omitted(self):
        self.target = [dict(self.target[0])]
        self.target[0].pop('repairMaterial')
        self.assertTrue(self.repairs(consumed=[receipt(material='voidcraft:ablative_plate')])['complete'])

    def test_wrong_recipe_quantity_fails(self):
        with self.assertRaises(exercise.EvidenceError):
            self.repairs(consumed=[receipt(count=2)])

    def test_duplicate_consumption_and_multiple_actions_fail(self):
        for receipts in ([receipt(), receipt()], [receipt(), receipt(action=2)]):
            with self.subTest(receipts=receipts), self.assertRaises(exercise.EvidenceError):
                self.repairs(consumed=receipts)

    def test_different_target_commit_cannot_pass(self):
        self.assertFalse(self.repairs(consumed=[receipt(localX=-28650100)])['complete'])

    def test_different_drone_commit_fails(self):
        with self.assertRaises(exercise.EvidenceError):
            self.repairs(consumed=[receipt(drone=33)])

    def test_consumption_before_damage_or_after_latest_observation_cannot_pass(self):
        for number in (170, 240):
            self.assertFalse(self.repairs(consumed=[receipt(number)])['complete'])

    def test_changed_target_identity_fails(self):
        rows = copy.deepcopy(self.panels)
        rows[-1]['localX'] = '-28650001'
        with self.assertRaises(exercise.EvidenceError):
            self.repairs(panels=rows)

    def test_partial_final_csv_write_is_ignored(self):
        self.assertEqual([{'tick': '1', 'away': '0'}],
                         exercise.csv_rows('tick,away\n1,0\n2,'))

    def test_completed_malformed_csv_row_fails(self):
        for text in ('tick,away\n1\n', 'tick,away\n1,0,extra\n', 'tick,tick\n1,1\n'):
            with self.subTest(text=text), self.assertRaises(exercise.EvidenceError):
                exercise.csv_rows(text)

    def test_old_run_is_ignored_but_same_run_wrong_ship_fails(self):
        self.assertEqual([], exercise.scoped([{'run': 'old', 'ship': '2'}], 'new', 1))
        with self.assertRaises(exercise.EvidenceError):
            exercise.scoped([{'run': 'new', 'ship': '2'}], 'new', 1)
        with self.assertRaises(exercise.EvidenceError):
            exercise.scoped([{'tick': '1'}], 'new', 1)

    def test_true_fleet_receipt_passes(self):
        sites = exercise.dock_sites(DOCK_SITES, ROSTER)
        self.assertEqual(6, exercise.fleet_receipt(fleet_text(), 1, 6, sites)['docked'])

    def test_final_docked_state_at_wrong_cradle_pose_fails(self):
        sites = exercise.dock_sites(DOCK_SITES, ROSTER)
        with self.assertRaises(exercise.EvidenceError):
            exercise.fleet_receipt(fleet_text().replace('x=1.0,', 'x=1.25,', 1), 1, 6, sites)

    def test_destroyed_preflight_empty_battery_fault_and_wrong_ship_fleet_fail(self):
        cases = [dict(state='DESTROYED', docked=0, health=0), dict(state='PREFLIGHT'), dict(state='CLAMPED'),
                 dict(battery=0), dict(fault='Optional[NO_PATH]'), dict(ship=2)]
        for options in cases:
            with self.subTest(options=options), self.assertRaises(exercise.EvidenceError):
                exercise.fleet_receipt(fleet_text(**options), 1, 6)

    def test_missing_individual_fleet_lines_fail(self):
        with self.assertRaises(exercise.EvidenceError):
            exercise.fleet_receipt('fleet ship#1 drones=6 active=0 docked=6', 1, 6)

    def test_timeout_never_passes_even_if_all_other_counters_succeeded(self):
        with self.assertRaises(exercise.EvidenceError):
            exercise.require_complete(dict(timedOut=True, flight={'complete': True},
                                           repairs={'complete': True}, queue={'complete': True},
                                           finalFleet={'docked': 6}))

    def test_incomplete_or_absent_final_receipts_fail(self):
        for missing in ('flight', 'repairs', 'queue', 'finalFleet', 'timedOut'):
            summary = dict(timedOut=False, flight={'complete': True},
                           repairs={'complete': True}, queue={'complete': True}, finalFleet={'docked': 6})
            summary.pop(missing)
            with self.subTest(missing=missing), self.assertRaises(exercise.EvidenceError):
                exercise.require_complete(summary)

    def test_complete_queue_requires_two_fresh_empty_samples(self):
        result = exercise.repair_queue_result([queue(180, 3), queue(200), queue(220)], 160, 220)
        self.assertTrue(result['complete'])
        self.assertEqual(0, result['pendingTasks'])

    def test_visible_or_omitted_collateral_tasks_prevent_completion(self):
        for last in (queue(220, 1), queue(220, omitted=1)):
            with self.subTest(last=last):
                result = exercise.repair_queue_result([queue(200), last], 160, 220)
                self.assertFalse(result['complete'])
                self.assertEqual(1, result['pendingTasks'])

    def test_one_empty_sample_after_pending_work_does_not_settle_queue(self):
        self.assertFalse(exercise.repair_queue_result([queue(200, 1), queue(220)], 160, 220)['complete'])

    def test_stale_missing_or_nonconsecutive_empty_queue_cannot_complete(self):
        cases = ([], [queue(140), queue(160)], [queue(220)], [queue(180), queue(220)],
                 [queue(160), queue(180)], [queue(220), queue(240)])
        for rows in cases:
            with self.subTest(rows=rows):
                self.assertFalse(exercise.repair_queue_result(rows, 160, 220)['complete'])

    def test_empty_queue_older_than_its_cadence_is_stale(self):
        rows = [queue(200), queue(220)]
        self.assertTrue(exercise.repair_queue_result(rows, 160, 240)['complete'])
        self.assertFalse(exercise.repair_queue_result(rows, 160, 241)['complete'])

    def test_invalid_or_rewound_complete_queue_evidence_fails(self):
        cases = ([queue(200), queue(200)], [queue(220), queue(200)], [queue(220, -1)],
                 [queue(220, omitted=-1)], [dict(tick='220', tasks='0')])
        for rows in cases:
            with self.subTest(rows=rows), self.assertRaises(exercise.EvidenceError):
                exercise.repair_queue_result(rows, 160, 220)

    def test_missing_target_snapshot_and_nonfinite_world_position(self):
        self.assertIsNone(exercise.panel_snapshot([], self.target))
        row = panel(1)
        row['worldX'] = 'nan'
        with self.assertRaises(exercise.EvidenceError):
            exercise.panel_snapshot([row], self.target)

    def test_duplicate_target_cells_refused(self):
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / 'targets.json'
            path.write_text(json.dumps([self.target[0], dict(self.target[0], label='duplicate')]))
            with self.assertRaises(exercise.EvidenceError):
                exercise.targets_from(path)

    def test_damage_remnant_must_be_an_exact_distinct_material(self):
        for remnant in ('unknown', 'voidcraft:ablative_plate', None):
            with self.subTest(remnant=remnant), tempfile.TemporaryDirectory() as temporary:
                path = Path(temporary) / 'targets.json'
                path.write_text(json.dumps([dict(self.target[0], damageRemnant=remnant)]))
                with self.assertRaises(exercise.EvidenceError):
                    exercise.targets_from(path)

    def test_run_selection_is_explicit_and_atomic(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            exercise.select_run(root, 'e1dc4a62-0b4e-4b18-ad5d-76108cd8f49d', 9, self.target)
            text = (root / 'drone-witness.properties').read_text()
            self.assertIn('ship=9\n', text)
            self.assertIn('targets=1\n', text)
            self.assertFalse((root / 'drone-witness.properties.tmp').exists())


class FakeClock:
    def __init__(self):
        self.value = 0

    def monotonic(self):
        self.value += 0.1
        return self.value

    def sleep(self, seconds):
        self.value += seconds


class RunControlTest(unittest.TestCase):
    def execute_fixture(self, redock, adrift=False, pending_tasks=0, queue_clears=False, crashed=False):
        class FixtureConsole:
            def __init__(self, run, **kwargs):
                self.damaged = False
                self.queue_polls = 0

            def expect(self, pattern, *args, **kwargs):
                return None

            def fleet(self, ship, units):
                return exercise.fleet_receipt(fleet_text(), ship, units)

            def ask(self, command, *args, **kwargs):
                if command.startswith('voidcraftdev damage inject'):
                    self.damaged = True
                if command.startswith('voidcraftdev drones'):
                    return SimpleNamespace(string='navigation drone=20 status=WAITING_TRAFFIC\n'
                                           'fleet ship#1 drones=6 active=5 docked=0\n')
                return None

            def samples(self, filename, *args):
                if self.damaged and crashed:
                    raise exercise.EvidenceError('Dedicated server wrote crash report watchdog-server.txt')
                if filename == 'fleet-ticks.csv':
                    rows = [tick(n, commits=0) for n in range(1, 161)]
                    if self.damaged:
                        final_tick = 260 if queue_clears and self.queue_polls else 220
                        rows += [tick(161, 6)] + [tick(n, 0 if redock else 6) for n in range(162, final_tick + 1)]
                        if adrift:
                            rows[-1] = tick(220, 5, adrift=1, batteryMin=0)
                    return rows
                if filename == 'panels.csv':
                    rows = [panel(160, index=i) for i in range(6)]
                    if self.damaged:
                        rows += [panel(180, 'minecraft:air', i) for i in range(6)]
                        rows += [panel(220, index=i) for i in range(6)]
                    return rows
                if filename == 'decompression-wire.csv':
                    if not self.damaged:
                        return [queue(140), queue(160)]
                    self.queue_polls += 1
                    rows = [queue(180, 12), queue(200, pending_tasks), queue(220, pending_tasks)]
                    if queue_clears and self.queue_polls > 1:
                        rows += [queue(240), queue(260)]
                    return rows
                return [receipt(index=i) for i in range(6)] if self.damaged else []

        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            (directory / 'bastion-live/voidcraft').mkdir(parents=True)
            options = SimpleNamespace(run=directory, spawn=False, ship='1', energy=96, seconds=2,
                                      units=6, peak_away=6, targets=None)
            clock = FakeClock()
            with patch.object(exercise, 'Console', FixtureConsole), patch.object(
                    exercise.time, 'monotonic', clock.monotonic), patch.object(
                    exercise.time, 'sleep', clock.sleep), contextlib.redirect_stdout(io.StringIO()):
                if redock and (not pending_tasks or queue_clears) and not crashed:
                    exercise.run(options)
                else:
                    with self.assertRaises(exercise.EvidenceError):
                        exercise.run(options)
            return json.loads((directory / 'exercise.json').read_text())

    def test_success_requires_complete_route_repair_and_redock_evidence(self):
        result = self.execute_fixture(True)
        self.assertEqual('PASS', result['status'])
        self.assertFalse(result['timedOut'])
        self.assertEqual(6, result['finalFleet']['docked'])
        self.assertTrue(result['queue']['complete'])

    def test_six_named_repairs_and_docked_fleet_cannot_hide_collateral_work(self):
        result = self.execute_fixture(True, pending_tasks=3)
        self.assertEqual('FAIL', result['status'])
        self.assertTrue(result['timedOut'])
        self.assertTrue(result['repairs']['complete'])
        self.assertTrue(result['flight']['complete'])
        self.assertFalse(result['queue']['complete'])
        self.assertEqual(3, result['queue']['pendingTasks'])
        self.assertNotIn('finalFleet', result)

    def test_pending_collateral_work_waits_and_can_finish_before_deadline(self):
        result = self.execute_fixture(True, pending_tasks=3, queue_clears=True)
        self.assertEqual('PASS', result['status'])
        self.assertFalse(result['timedOut'])
        self.assertEqual(0, result['queue']['pendingTasks'])

    def test_timeout_after_six_repairs_is_reported_as_failed_with_evidence(self):
        result = self.execute_fixture(False)
        self.assertEqual('FAIL', result['status'])
        self.assertTrue(result['timedOut'])
        self.assertTrue(result['repairs']['complete'])
        self.assertFalse(result['flight']['complete'])
        self.assertIn('incomplete', result['error'])
        self.assertEqual('failure-overworld-drones.txt', result['failureDroneReport'])

    def test_early_adrift_failure_is_not_labeled_as_a_timeout(self):
        result = self.execute_fixture(False, adrift=True)
        self.assertEqual('FAIL', result['status'])
        self.assertFalse(result['timedOut'])
        self.assertIn('adrift', result['error'])
        self.assertEqual('failure-overworld-drones.txt', result['failureDroneReport'])

    def test_server_crash_fails_before_repair_deadline_and_is_not_a_timeout(self):
        result = self.execute_fixture(False, crashed=True)
        self.assertEqual('FAIL', result['status'])
        self.assertFalse(result['timedOut'])
        self.assertIn('watchdog-server.txt', result['error'])

    def test_failure_report_records_unhealthy_fleet_without_issuing_orders(self):
        calls = []
        class Diagnostics:
            def ask(self, command, pattern, timeout):
                calls.append(command)
                return SimpleNamespace(string='drone state=DISABLED_ADRIFT battery=0\n'
                                       'fleet ship#1 drones=6 active=5 docked=0\n')
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            report = exercise.capture_failure_report(Diagnostics(), root, 1, 'overworld')
            self.assertIn('DISABLED_ADRIFT', (root / report).read_text())
            self.assertEqual(['voidcraftdev drones 1'], calls)


class ConsoleLivenessTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.run = self.root / 'run'
        self.run.mkdir()
        self.log = self.root / 'server.log'
        self.log.write_text('[Server thread/INFO] Done (1.0s)!\n')

    def test_crash_report_invalidates_old_csv_even_while_wrapper_is_alive(self):
        crashes = self.run / 'crash-reports'
        crashes.mkdir()
        (crashes / 'watchdog-server.txt').write_text('Description: Watching Server\n')
        server = exercise.Console(self.run, process=SimpleNamespace(poll=lambda: None))
        with self.assertRaisesRegex(exercise.EvidenceError, 'watchdog-server.txt'):
            server.samples('fleet-ticks.csv', 'old-run', 1)

    def test_watchdog_log_fails_before_a_crash_report_has_finished_writing(self):
        self.log.write_text('[Server Watchdog/ERROR] A single server tick took 60.00 seconds\n')
        with self.assertRaisesRegex(exercise.EvidenceError, 'single server tick'):
            exercise.Console(self.run).check_alive()

    def test_failed_gradle_child_is_detected_without_a_process_handle(self):
        self.log.write_text('> Task :runServer FAILED\n')
        with self.assertRaisesRegex(exercise.EvidenceError, 'runServer FAILED'):
            exercise.Console(self.run).check_alive()

    def test_any_process_exit_before_mission_completion_fails(self):
        for code in (0, 1, -9):
            with self.subTest(code=code):
                server = exercise.Console(self.run, process=SimpleNamespace(poll=lambda: code))
                with self.assertRaisesRegex(exercise.EvidenceError, f'exited {code}'):
                    server.check_alive()

    def test_old_startup_success_cannot_hide_a_crashed_server(self):
        server = exercise.Console(self.run, process=SimpleNamespace(poll=lambda: 1))
        with self.assertRaisesRegex(exercise.EvidenceError, 'exited 1'):
            server.expect(r'Done \(')

    def test_commands_are_not_written_after_process_exit(self):
        server = exercise.Console(self.run, process=SimpleNamespace(poll=lambda: 1))
        with self.assertRaisesRegex(exercise.EvidenceError, 'exited 1'):
            server.send('voidcraftdev drones 1')

    def test_nonfatal_optional_compatibility_warnings_do_not_fail_liveness(self):
        self.log.write_text('[main/WARN] Error loading class: optional.compat.Class\n'
                            '[main/ERROR] No data fixer registered for valkyrienskies:ship_mounting_entity\n'
                            '[Server thread/INFO] Done (1.0s)!\n')
        server = exercise.Console(self.run, process=SimpleNamespace(poll=lambda: None))
        server.check_alive()
        self.assertEqual('Done (', server.expect(r'Done \(')[0])


class SpaceResidencyTest(unittest.TestCase):
    def test_actual_transformed_bounds_with_margin_are_covered(self):
        bounds = dict(dimension='voidcraft:space', minX=1234.5, minZ=-9876.25, maxX=1314.5, maxZ=-9686.25)
        commands = exercise.space_forceload_commands(bounds)
        self.assertEqual(1, len(commands))
        left, rear, right, front = map(int, commands[0].split()[-4:])
        self.assertLessEqual(left, bounds['minX'] - 16)
        self.assertLessEqual(rear, bounds['minZ'] - 16)
        self.assertGreaterEqual(right, bounds['maxX'] + 15)
        self.assertGreaterEqual(front, bounds['maxZ'] + 15)

    def test_large_observed_box_is_tiled_within_vanilla_command_limit(self):
        bounds = dict(dimension='voidcraft:space', minX=-230, minZ=-230, maxX=230, maxZ=230)
        commands = exercise.space_forceload_commands(bounds)
        self.assertEqual(4, len(commands))
        chunks = set()
        for command in commands:
            left, rear, right, front = map(int, command.split()[-4:])
            tile = {(x, z) for x in range(left // 16, right // 16 + 1)
                    for z in range(rear // 16, front // 16 + 1)}
            self.assertLessEqual(len(tile), 256)
            self.assertFalse(chunks & tile)
            chunks |= tile
        self.assertEqual(1024, len(chunks))

    def test_wrong_dimension_and_nonfinite_bounds_fail(self):
        bounds = dict(dimension='minecraft:overworld', minX=0, minZ=0, maxX=80, maxZ=190)
        with self.assertRaises(exercise.EvidenceError):
            exercise.space_forceload_commands(bounds)
        bounds.update(dimension='voidcraft:space', minX=float('nan'))
        with self.assertRaises(exercise.EvidenceError):
            exercise.space_forceload_commands(bounds)

    def test_unbounded_residency_request_fails(self):
        with self.assertRaises(exercise.EvidenceError):
            exercise.space_forceload_commands(dict(dimension='voidcraft:space', minX=-1000, minZ=-1000,
                                                   maxX=1000, maxZ=1000))


if __name__ == '__main__':
    unittest.main()
