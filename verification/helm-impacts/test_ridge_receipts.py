import unittest

from ridge_receipts import audit


class RidgeReceipts(unittest.TestCase):
    trace = """LAND CLAIM true 11 1 0 6 1 2 3
LAND OWNED 11
LAND STEP 11 130 121 0 30 0 0 0 0 0 0 3 0 0 3 140
LAND LOAD 11 1 2 3 4 5 6 7 8 9 10 11 12 0 20 5 5
LAND CREW 5 0 0 0 0 0 3 0 20 false HelmConsoleMenu
LAND PERMITTED 2
LAND EDIT 5 1 2 50 4 5 6 stone
LAND EDIT 5 0 0 52 1 2 3 plate
LAND OWNED 17
LAND STEP 17 121 110 1 12 0 0 0 0 0 0 4 2 0 3 148
LAND LOAD 17 1 2 3 4 5 6 7 8 9 10 11 12 0 10 1 1
LAND CREW 6 0 0 0 0 0 4 2 20 false HelmConsoleMenu
LAND PERMITTED 1
LAND EDIT 6 1 1 55 1 2 4 dirt
LAND EDIT 6 0 3 57 1 3 3 plate
LAND OWNED 23
LAND STEP 23 110 110 2 0 0 0 0 0 0 0 4 4 0 2 44
LAND LOAD 23 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0
LAND RETURN true 29 0.26"""

    def test_permitted_terrain_can_move_ahead_of_ship_edits(self):
        result = audit(self.trace.splitlines())
        self.assertEqual((result.hull, result.terrain, result.peak_pending), (2, 2, 3))
        self.assertEqual((result.work, result.material, result.inelastic, result.ejecta), (42, 30, 6, 6))

    def test_rejects_incomplete_authority_and_bad_work(self):
        for old, new in [
            ('PERMITTED 2', 'PERMITTED 3'), ('PERMITTED 2', 'PERMITTED 2\nLAND PERMITTED 2'),
            ('2 50 4', '1 50 4'), ('52 1 2 3', '52 1 3 3'),
            ('3 0 20 false', '2 0 20 false'), ('4 2 20 false', '4 1 20 false'),
            ('0 0 3 0 20', '1 0 3 0 20'), ('OWNED 17', 'OWNED 11'),
            ('0 20 5 5', '0 20 6 5'), ('0 20 5 5', '0 20 -1 11'),
            ('0 20 5 5', '0 20 nan 5'), ('RETURN true', 'RETURN false'),
            ('true 29', 'true 30'), ('4 4 0 2', '4 3 0 2'), ('OWNED 23', 'FAULT gone'),
            ('true 11 1', 'true 11 0'), ('1 2 4 dirt', '1 2 4 dirt\nLAND MISSING 17')]:
            with self.subTest(change=old), self.assertRaises(ValueError):
                self.assertIn(old, self.trace)
                audit(self.trace.replace(old, new).splitlines())

    def test_survey_requires_material_for_every_occupied_cell(self):
        from ridge_receipts import materials
        rows = ['LAND SURVEY 70', 'LAND READY 2506',
                'LAND MATERIAL 0 2436 voidcraft:hull_plating 4 6 true 4000000 0.4',
                'LAND MATERIAL 1 65 minecraft:stone 1.5 6 true 256000 0.3390625',
                'LAND MATERIAL 1 5 minecraft:snow 0.1 0.1 false 110100 0.39']
        self.assertEqual((2436, 70, 5), materials(rows))
        for bad in [rows[:-1], rows + rows[2:3], rows[1:], rows[:-1] + [rows[-1].replace('0.39', 'nan')],
                    rows[:-1] + [rows[-1].replace('110100', '0')], [rows[0], rows[1]]]:
            with self.assertRaises(ValueError):
                materials(bad)

    def test_end_tick_publication_cannot_authorize_earlier_edits(self):
        split = self.trace.replace('0 0 3 0 20', '0 0 1 0 20').replace(
            'LAND PERMITTED 2', 'LAND DRAIN 5 3 0\nLAND PERMITTED 2')
        self.assertEqual(audit(split.splitlines()).terrain, 2)
        for bad in (split.replace('DRAIN 5 3 0', 'DRAIN 5 3 1'),
                    split.replace('DRAIN 5 3 0', 'DRAIN 5 2 0'),
                    split.replace('DRAIN 5 3 0', 'DRAIN 5 3 0\nLAND DRAIN 5 3 0'),
                    split.replace('DRAIN 5 3 0\nLAND ', '').replace('LAND OWNED 17', 'LAND DRAIN 5 3 2\nLAND OWNED 17')):
            with self.assertRaises(ValueError):
                audit(bad.splitlines())

    def test_first_publication_at_tick_end(self):
        split = self.trace.replace('CREW 5 0 0 0 0 0 3 0 20 false HelmConsoleMenu', 'DRAIN 5 3 0')
        self.assertEqual(audit(split.splitlines()).terrain, 2)
        with self.assertRaises(ValueError):
            audit(split.replace('CREW 6 0 0 0 0 0 4 2 20 false HelmConsoleMenu', 'DRAIN 6 4 2').splitlines())

    def test_renewed_ground_claim_after_crossing_a_gap(self):
        bridge = """LAND OWNED 23
LAND STEP 23 110 110 2 0 0 0 0 0 0 0 4 4 0 2 44
LAND LOAD 23 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0
LAND RETURN true 29 2.26
LAND CLAIM true 41 0.4 0 6 1 2 3
LAND OWNED 41
LAND STEP 41 110 110 4 0 0 0 0 0 0 0 4 4 0 2 44
LAND LOAD 41 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0
LAND RETURN true 47 2.26"""
        renewed = self.trace.split('LAND OWNED 23')[0] + bridge
        self.assertEqual(audit(renewed.splitlines()), audit(self.trace.splitlines()))
        for old, new in [
            ('4 4 0 2 44\nLAND LOAD 23', '4 2 0 2 44\nLAND LOAD 23'),
            ('41 0.4 0 6', '41 0.4 1 6'),
            ('CLAIM true 41', 'CLAIM true 23'), ('41 0.4 0 6', '41 0.4 0 9'),
            ('RETURN true 29', 'RETURN false 29'), ('RETURN true 47', 'RETURN true 53'),
            ('RETURN true 29 2.26\nLAND CLAIM true 41 0.4 0 6 1 2 3',
             'CLAIM true 41 0.4 0 6 1 2 3\nLAND RETURN true 29 2.26')]:
            with self.subTest(change=old), self.assertRaises(ValueError):
                audit(renewed.replace(old, new).splitlines())


    def test_claim_release_needs_matching_game_thread_receipts(self):
        early = self.trace.split('LAND CREW 6')
        settlement, end = early[1].split('LAND OWNED 23')
        with self.assertRaises(ValueError):
            audit((early[0] + 'LAND OWNED 23' + end + '\nLAND CREW 6' + settlement).splitlines())

    def test_crew_failure_does_not_hide_game_thread_accounting(self):
        from ridge_receipts import delivery
        occupied = self.trace.replace('0 0 3 0 20', '1 1 3 0 20')
        report = delivery(occupied.splitlines())
        self.assertEqual((5,), report.obstructed_ticks)
        self.assertEqual(2, report.receipts.terrain)
        with self.assertRaisesRegex(ValueError, 'obstructed'):
            audit(occupied.splitlines())
        with self.assertRaisesRegex(ValueError, 'publication'):
            delivery(occupied.replace('1 1 3 0 20', '1 1 2 0 20').splitlines())

    def test_signalled_edits_require_real_publication_and_batch_counters(self):
        rows = self.trace.replace("LAND PERMITTED 1", "LAND DRAIN 6 4 2\nLAND PERMITTED 1").replace(
            "LAND EDIT 6 0", "LAND DRAIN 6 4 3\nLAND EDIT 6 0").replace(
            "LAND OWNED 23", "LAND SIGNAL 6 3 4\nLAND SIGNAL 6 4 4\nLAND OWNED 23")
        self.assertEqual(audit(rows.splitlines()).terrain, 2)
        for bad in (rows.replace("LAND SIGNAL 6 3 4\n", ""),
                    rows.replace("SIGNAL 6 3 4", "SIGNAL 6 2 4"),
                    rows.replace("SIGNAL 6 3 4", "SIGNAL 6 3 3"),
                    rows.replace("SIGNAL 6 3 4", "SIGNAL 7 3 4"),
                    rows.replace("SIGNAL 6 4 4", "SIGNAL 6 3 4"),
                    rows.replace("DRAIN 6 4 3", "DRAIN 6 3 3"),
                    rows.replace("LAND OWNED 11", "LAND CREW 4 0 0 0 0 0 2 0 20 false HelmConsoleMenu\nLAND OWNED 11")):
            with self.assertRaises(ValueError):
                audit(bad.splitlines())

    def test_reaction_must_match_each_paid_interval_when_observed(self):
        rows = self.trace.replace('LAND CREW 5', 'LAND RESPONSE 11 6 0\nLAND CREW 5').replace(
            'LAND CREW 6', 'LAND RESPONSE 17 6 0\nLAND CREW 6')
        self.assertEqual(audit(rows.splitlines(), responses=True).work, 42)
        for bad in (self.trace, rows.replace("RESPONSE 17", "RESPONSE 11"),
                    rows.replace("RESPONSE 17", "RESPONSE 23"),
                    rows.replace("RESPONSE 11 6 0", "RESPONSE 11 7 0"),
                    rows.replace("RESPONSE 11 6 0", "RESPONSE 11 6 3")):
            with self.assertRaises(ValueError):
                audit(bad.splitlines(), responses=True)

    def test_load_delivery_can_be_inspected_even_if_exit_fails(self):
        from ridge_receipts import reactions
        rows = self.trace.replace('LAND CREW 5', 'LAND RESPONSE 11 6 0\nLAND CREW 5').replace(
            'LAND CREW 6', 'LAND RESPONSE 17 6 0\nLAND CREW 6').replace('LAND RETURN true 29 0.26', 'LAND FAULT boundary')
        self.assertEqual(reactions(rows.splitlines()), (2, 42))
        with self.assertRaises(ValueError):
            audit(rows.splitlines(), responses=True)
        for bad in (rows.replace("LAND STEP 11", "LAND RESPONSE 11 6 0\nLAND STEP 11").replace(
                "LAND RESPONSE 11 6 0\nLAND CREW", "LAND CREW"),
                    rows.replace("RESPONSE 17", "RESPONSE 11"), rows.replace("RESPONSE 17 6 0", "RESPONSE 17 0 6"),
                    rows.replace("RESPONSE 11", "REMOVED 11"), rows.replace("true 11", "false 11")):
            with self.assertRaises(ValueError):
                reactions(bad.splitlines())

class GroundShutdown(unittest.TestCase):
    def test_issued_after_coverage_stop(self):
        from ridge_receipts import audit_stop
        rows = RidgeReceipts.trace.split('LAND OWNED 23')[0]
        rows = rows.replace('LAND CREW 6', 'LAND STOP boundary 23 4 2\nLAND CREW 6')
        rows += 'LAND DRAINED 6 4\n'
        self.assertEqual(audit_stop(rows.splitlines(), (2, 2)), 4)
        for bad in (rows.split('LAND DRAINED')[0],
                    rows.replace('LAND DRAINED 6 4', 'LAND DRAINED 6 2'),
                    rows.replace('LAND EDIT 6 0 3', 'LAND EDIT 6 0 0'),
                    rows.replace('LAND PERMITTED 1', ''),
                    rows.replace('LAND PERMITTED 1', 'LAND RESPONSE 23 6 0\nLAND PERMITTED 1'),
                    rows.replace('LAND EDIT 6 1 1', 'LAND EDIT 6 1 4')):
            with self.assertRaises(ValueError):
                audit_stop(bad.splitlines(), (2, 2))
        with self.assertRaises(ValueError):
            audit_stop(rows.splitlines(), (3,1))
