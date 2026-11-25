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
                                           repairs={'complete': True}, finalFleet={'docked': 6}))

    def test_incomplete_or_absent_final_receipts_fail(self):
        for missing in ('flight', 'repairs', 'finalFleet', 'timedOut'):
            summary = dict(timedOut=False, flight={'complete': True},
                           repairs={'complete': True}, finalFleet={'docked': 6})
            summary.pop(missing)
            with self.subTest(missing=missing), self.assertRaises(exercise.EvidenceError):
                exercise.require_complete(summary)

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
    def execute_fixture(self, redock):
        class FixtureConsole:
            def __init__(self, run):
                self.damaged = False

            def expect(self, pattern, *args, **kwargs):
                return None

            def fleet(self, ship, units):
                return exercise.fleet_receipt(fleet_text(), ship, units)

            def ask(self, command, *args, **kwargs):
                if command.startswith('voidcraftdev damage inject'):
                    self.damaged = True
                return None

            def samples(self, filename, *args):
                if filename == 'fleet-ticks.csv':
                    rows = [tick(n, commits=0) for n in range(1, 161)]
                    if self.damaged:
                        rows += [tick(161, 6)] + [tick(n, 0 if redock else 6) for n in range(162, 221)]
                    return rows
                if filename == 'panels.csv':
                    rows = [panel(160, index=i) for i in range(6)]
                    if self.damaged:
                        rows += [panel(180, 'minecraft:air', i) for i in range(6)]
                        rows += [panel(220, index=i) for i in range(6)]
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
                if redock:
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

    def test_timeout_after_six_repairs_is_reported_as_failed_with_evidence(self):
        result = self.execute_fixture(False)
        self.assertEqual('FAIL', result['status'])
        self.assertTrue(result['timedOut'])
        self.assertTrue(result['repairs']['complete'])
        self.assertFalse(result['flight']['complete'])
        self.assertIn('incomplete', result['error'])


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
