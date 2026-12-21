import unittest
from helm_recovery import drive, keys, force_windows


class Recovery(unittest.TestCase):
    def test_release_delegates_after_clearing_the_held_key_in_the_helm(self):
        lines = ['SUITCONTROL 615 X down true',
                 'SUITED 616 20.0 [suit] bridge.HelmConsoleScreen@a1 (0,0,0)',
                 'SUITCONTROL 616 X up false', 'SUITCONTROL 650 S down true',
                 'SUITED 745 20.0 [suit] bridge.HelmConsoleScreen@a1 (0,0,0)',
                 'SUITCONTROL 745 S up false']
        self.assertEqual(keys(lines), (615,616,650,745))
        for old,new in [('HelmConsoleScreen', 'DeathScreen'), ('SUITED 616', 'SUITED 615'),
                        ('down true','down false'), ('up false','up unknown')]:
            with self.subTest(old=old), self.assertRaises(ValueError):
                keys([row.replace(old,new) for row in lines])

    def test_key_handler_proof_does_not_accept_missing_or_refused_keys(self):
        rows = ['SUITCONTROL 15 X down true','SUITCONTROL 16 X up true',
                'SUITCONTROL 50 S down true','SUITCONTROL 90 S up true']
        self.assertEqual(keys(rows), (15,16,50,90))
        for changed in (rows[:3], rows*2, rows[:3]+[rows[3].replace('true','false')],
                        rows[:3]+[rows[3].replace('90','50')], rows[::-1]):
            with self.assertRaises(ValueError):
                keys(changed)

    def test_subtract_air_and_centre_rotation_before_measuring_reverse(self):
        # At spin change (0,2,0) and arm (1,0,0), the z velocity
        # increment from rotation alone is -2. Air adds 3 N.
        pose = [0.]*21
        pose[6] = 1
        start = [0.]*29
        start[17] = 2*.525
        start[12] = (-2 + 3/(10*60))*.525
        start[26] = 1
        native = [0.]*19
        air = [0.]*7
        air[6] = 3
        self.assertAlmostEqual(drive(pose,start,native,air,10),0)
        start[12] -= .525
        self.assertAlmostEqual(drive(pose,start,native,air,10),-600)
        start[26] = 0
        with self.assertRaises(ValueError):
            drive(pose,start,native,air,10)

    def test_partial_controls_cannot_label_a_reverse_window(self):
        events = ['VCERODE STEP 1 0 1 0 0 0 0 0 0 0 5', 'SUITCONTROL 1 X down true',
                  'SUITCONTROL 2 X up false', 'SUITCONTROL 3 S down true',
                  'VCERODE STEP 2 0 1 0 0 0 0 0 0 0 5']
        with self.assertRaisesRegex(ValueError, 'control count'):
            force_windows(events)


class RecoveryTrace(unittest.TestCase):
    def setUp(self):
        self.rows = [
            'VCPAIR BOUND 101 6 7',
            'VCMANEUVER 175 10 voidcraft:helm Optional[CommandAcknowledgement[session=session#456/1, sequence=2, kind=voidcraft:helm.set_intent, status=ACCEPTED, reason=Optional.empty, tick=7, auditSequence=0]]',
            'VCENGINE 200 120 7 1 false 1500 1499 100',
            'VCERODE CLAIM true 131 pair',
            'VCPAIR RESULT 137 10 2 1 1 0 2 0 0',
            'VCENGINE 300 150 7 2 false 0 0 87',
            'ASCENTTOUR FLIGHT KEY S accepted=true maneuver=OptionalInt[11]',
            'VCMANEUVER 310 11 voidcraft:helm Optional[CommandAcknowledgement[session=session#456/1, sequence=4, kind=voidcraft:helm.set_intent, status=ACCEPTED, reason=Optional.empty, tick=9, auditSequence=0]]',
            'VCENGINE 320 180 7 2 false -1 -1 86',
            'VCENGINE 330 210 7 3 true -300 0 85',
            'VCENGINE 340 240 7 4 false -50 -45 84']

    def test_queued_is_separate_from_fresh_reverse_thrust(self):
        from helm_recovery import engine_trace
        trace = engine_trace([s + "\n" for s in self.rows])
        self.assertEqual('ACCEPTED', trace['status'])
        self.assertEqual(1, trace['fresh'])
        self.assertEqual(1, trace['expired'])
        self.assertEqual(-50, trace['min_model_z_n'])
        self.assertEqual(-45, trace['min_world_z_n'])
        self.assertEqual(84, trace['end_vz'])
        self.assertEqual(1, trace['reverse_samples'])
        self.rows[-1] = 'VCENGINE 340 240 7 4 false 0 -45 84'
        self.assertEqual(0, engine_trace(self.rows)['reverse_samples'])

    def test_does_not_credit_a_refusal_or_absent_evidence(self):
        from helm_recovery import engine_trace
        for old, new in [('ACCEPTED','REJECTED'), ('S accepted=true','S accepted=false'),
                         (' 240 7 ',' 240 6 '),(' 240 7 ',' 210 7 '),(' -50 ',' nan '),
                         ('VCPAIR RESULT','absent'), (' 310 11 ',' 310 18 '),(' 340 ',' 300 ')]:
            with self.subTest(old=old), self.assertRaises(ValueError):
                engine_trace([s.replace(old,new) for s in self.rows])
        for rows in (self.rows[:-1], self.rows + [self.rows[7]], self.rows[1:]):
            with self.assertRaises(ValueError):
                engine_trace(rows)


    def test_require_same_authorized_helm_and_working_drive_before_impact(self):
        from helm_recovery import engine_trace
        for old, new in [('session#456', 'session#457'), ('sequence=4', 'sequence=2'),
                         ('11 voidcraft:helm', '11 voidcraft:other'), ('tick=9', 'tick=5'),
                         ('helm.set_intent', 'helm.set_throttle'), ('310 11', '160 11')]:
            with self.subTest(old=old), self.assertRaises(ValueError):
                engine_trace([s.replace(old, new) if '310 11' in s else s for s in self.rows])
        for old, new in [('175 10', '175 18'), ('175 10', '201 10'),
                         ('1500 1499', '0 0'), ('1 false 1500', '1 true 1500')]:
            with self.subTest(old=old), self.assertRaises(ValueError):
                engine_trace([s.replace(old, new) for s in self.rows])

    def test_match_reverse_drive_to_paid_edits_and_survivors(self):
        from helm_recovery import reverse_inventory
        rows = [
            'VCERODE STOCK 0 6 7 8', 'VCERODE STOCK 1 1 2 3', 'VCERODE STOCK 1 4 5 6',
            'VCERODE MASS 6 7 8 10 Block{voidcraft:thruster}[facing=south]',
            'VCERODE MASS 1 2 3 20 Block{voidcraft:thruster_strategic}[facing=south]',
            'VCERODE MASS 4 5 6 20 Block{voidcraft:thruster_strategic}[facing=west]',
            'VCPAIR LOCAL 32645 5441', 'VCERODE CLAIM true 32645 pair',
            'VCPAIR RESULT 32645 0 0 0 1 0 0 0 0 35 0 0 0',
            'VCPAIR LOCAL 32651 5442', 'VCERODE PRECHECK 5442 true 40 0',
            'VCERODE SENT 5442 true 0 0', 'VCPAIR RESULT 32651 40 40 8 9 0 1 0 5 83 0 0 3',
            'VCPAIR STOP 0 1 1 true', 'VCERODE LOSS 5442 0 1 1 2 3',
            'VCERODE EDIT 850 0 0 1 100 90 400']
        saved = {(6, 7, 8), (4, 5, 6)}
        self.assertEqual(reverse_inventory(rows, saved, 900), (1, 1, 0))
        self.assertEqual(reverse_inventory(rows, saved, 840), (1, 0, 0))
        with self.assertRaises(ValueError):
            reverse_inventory(rows, saved | {(1, 2, 3)}, 900)
        for subset in [rows[:-1], rows[:4] + rows[5:], rows + [rows[4]]]:
            with self.assertRaises(ValueError):
                reverse_inventory(subset, saved, 900)
