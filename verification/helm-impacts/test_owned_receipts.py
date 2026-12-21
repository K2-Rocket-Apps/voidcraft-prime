import unittest

from owned_receipts import audit


class OwnedReceipts(unittest.TestCase):
    trace = """ VCERODE CLAIM true 5
 VCERODE STEP 5 12 400 1 0 0 0 4 21000
 VCERODE EDIT 1000 0 1 0 300 7 200
 VCERODE STEP 11 -1 50 2 1 0 0 3 22000
 VCERODE CUBES 17 0 2 1
 VCERODE STEP 17 -2 0 2 1 0 0 1 20000
 VCERODE EDIT 2000 1 0 1 50 8 300
 VCERODE RETURN true 23 .1
 MPART 0 -1 2 3 75
 MPART 1 -1 2 3 25
"""

    def test_native_thread_crash_invalidates_even_a_complete_edit_ledger(self):
        # The integrated server in orbit155 completed its save and the
        # Gradle launch succeeded after the native physics thread died.
        crash = '[Physics thread/ERROR] (FM) !!!!!!! VS PHYSICS THREAD CRASHED !!!!!!!'
        with self.assertRaisesRegex(ValueError, 'physics thread'):
            audit((self.trace + crash + '\nAll dimensions are saved\nBUILD SUCCESSFUL').splitlines())

    def test_final_edit_can_land_between_last_sample_and_release(self):
        r = audit(self.trace.splitlines())
        self.assertEqual((r.work, r.removed, r.partial), (450, 350, 100))
        self.assertEqual((r.failures, r.applied_at_last_load, r.pending_at_last_load), (2, 1, 1))
        self.assertEqual(r.edit_ticks, 2)
        self.assertEqual(r.edit_span_ns, 1000)

    def test_refuses_incomplete_or_inconsistent_evidence(self):
        for old, new in (
            ("EDIT 2000 1", "EDIT 2000 0"), ("EDIT 2000", "LOST 2000"),
            ("RETURN true", "RETURN false"), ("RETURN true 23", "RETURN true 29"),
            ("RETURN true", "MISSING true"), ("true 23 .1", "true 23 nan"),
            ("CUBES 17 0", "CUBES 17 1"), ("MPART 1", "MPART 0"),
            ("2 3 25", "2 3 nan"), ("2 3 25", "2 3 24"),
            ("STEP 11", "STEP 12"), ("50 2 1", "50 2 3"),
            ("50 2 1", "50 2 2"), ("0 1 50", "1 1 50"),
            ("0 1 50", "0 1 51"), ("CLAIM true", "CLAIM false"),
        ):
            with self.subTest(old=old, new=new), self.assertRaises(ValueError):
                audit(self.trace.replace(old, new).splitlines())

    def test_late_or_duplicate_receipts_are_not_damage(self):
        rows = self.trace.splitlines()
        rows[6], rows[7] = rows[7], rows[6]
        with self.assertRaises(ValueError):
            audit(rows)
        with self.assertRaises(ValueError):
            audit(self.trace.splitlines() * 2)

    def test_stale_motion_requires_every_previously_issued_cut(self):
        from owned_receipts import audit_drain
        interrupted = self.trace.split(' VCERODE EDIT 2000')[0] + (
            ' VCERODE FAULT stale 23 2 1 -274.21 false true\n')
        with self.assertRaisesRegex(ValueError, 'incomplete'):
            audit_drain(interrupted.splitlines(), (1, 0))
        recovered = interrupted + ' VCERODE EDIT 2000 1 0 1 50 8 300\n VCERODE DRAIN 2 9\n'
        with self.assertRaisesRegex(ValueError, 'solver fault'):
            audit(recovered.splitlines())
        result = audit_drain(recovered.splitlines(), (1, 1))
        self.assertEqual((2, 350, 1), (result.failures, result.removed, result.applied_before_fault))
        with self.assertRaises(ValueError):
            audit_drain(recovered.splitlines(), (0, 2))
        for old, new in (
            ('23 2 1', '23 1 1'), ('23 2 1', '23 2 0'), ('stale', 'convergence'),
            ('DRAIN 2 9', 'DRAIN 1 9'), ('DRAIN 2 9', 'DRAIN 2 6'),
            ('EDIT 2000 1', 'EDIT 2000 0'), ('false true', 'false false'),
            ('DRAIN', 'NO_CONFIRMATION'), ('23 2 1', '29 2 1'),
        ):
            with self.subTest(old=old, new=new), self.assertRaises(ValueError):
                audit_drain(recovered.replace(old, new).splitlines(), (1, 1))
        for suffix in [' VCERODE RETURN true 23 .1', ' VCERODE DRAIN 2 10',
                       ' VCERODE STEP 23 -1 0 2 2 0 0 1 5000']:
            with self.assertRaises(ValueError):
                audit_drain((recovered + suffix).splitlines(), (1, 1))

    def test_shutdown_trace_requires_original_timers_and_acknowledged_batches(self):
        rows = self.trace.splitlines()
        tail = [' VCERODE ECPU 0 180 plate', rows[2], ' VCERODE ECPU 1 220 plate', rows[6]]
        rows[2] = ' VCERODE BATCH 0 1 204'
        rows[6] = ' VCERODE BATCH 1 2 380'
        rows[4] = rows[4].replace('0 2 1', '0 2 2')
        rows[5] = rows[5].replace('0 2 1', '0 2 2')
        data = rows + [' VCERODE TICK 7 100 1000 500 1 1 1',
                       ' VCERODE TICK 8 1200 1000 500 1 2 2',
                       ' VCERODE TICK 9 2300 1000 500 1 2 2'] + tail
        self.assertEqual(audit(self.trace.splitlines()), audit(data))
        for old, new in [('ECPU 1', 'SKIP 1'), ('BATCH 0', 'SKIP 0'), ('0 2 2','0 2 1'),
                         ('EDIT 2000','EDIT 2500'), ('BATCH 1 2 380','BATCH 1 2 110'),
                         ('ECPU 0', 'ECPU 1'), ('RETURN true', 'SKIP true')]:
            with self.subTest(old=old), self.assertRaises(ValueError):
                audit([line.replace(old, new) for line in data])
        with self.assertRaises(ValueError):
            audit(data[:6] + data[7:] + data[6:7])

    def test_stalled_host_keeps_issued_edits_until_last_server_confirmation(self):
        from owned_receipts import audit_drain
        rows = self.trace.splitlines()
        log = rows[:2] + [' VCERODE BATCH 0 1 204'] + rows[3:6] + [
            ' VCERODE FAULT stale 23 2 1 -274.21 false true',
            ' VCERODE BATCH 1 2 380', ' VCERODE SIGNAL 8 1 2', ' VCERODE DRAIN 2 9',
            ' VCERODE TICK 7 100 1000 500 1 1 1',
            ' VCERODE TICK 8 1200 1000 500 1 2 2',
            ' VCERODE TICK 9 2300 1000 500 1 2 2',
            ' VCERODE ECPU 0 180 plate', rows[2], ' VCERODE ECPU 1 220 plate', rows[6]]
        self.assertEqual(1, audit_drain(log, (1, 1)).applied_before_fault)
        with self.assertRaises(ValueError):
            audit(log)
        for a, b in [('BATCH 1', 'NO 1'), ('DRAIN 2 9', 'DRAIN 2 7'),
                     ('SIGNAL 8 1 2', 'STEP 23 0 0 2 2'), ('DRAIN', 'SKIP'),
                     ('ECPU 1', 'SKIP'), ('2 1 -274', '2 3 -274')]:
            with self.subTest(a=a), self.assertRaises(ValueError):
                audit_drain([s.replace(a, b) for s in log], (1, 1))
        with self.assertRaises(ValueError):
            audit_drain(log[:7]+[log[9]]+log[7:9]+log[10:], (1, 1))
        observed = log[:7] + [' VCERODE OWNED 23'] + log[7:] + [' VCERODE OWNED 29']
        self.assertEqual(2, audit_drain(observed, (1, 1)).failures)
        for bad in [' VCERODE OWNED 35', ' VCERODE MISSING 29', ' VCERODE RESPONSE 29 mapped']:
            with self.assertRaises(ValueError):
                audit_drain(observed[:-1] + [bad], (1, 1))

    def test_saved_coordinates_prove_the_removed_cells_even_when_counts_match(self):
        from owned_receipts import saved_losses
        lines = ['VCERODE STOCK 0 10 12 14', 'VCERODE STOCK 0 10 12 15',
                 'VCERODE STOCK 1 2 3 4', 'VCERODE STOCK 1 2 3 5',
                 'VCERODE STEP 5 100 400 1 0', 'VCERODE STEP 11 60 300 2 0',
                 'VCERODE LOSS 5 0 1 2 3 4', 'VCERODE LOSS 11 1 0 10 12 14',
                 'VCERODE EDIT 15 0 0 1 400 7 9', 'VCERODE EDIT 24 1 1 0 300 7 18']
        saved = {(10, 12, 15), (2, 3, 5)}
        self.assertEqual((1, 1), saved_losses(lines, saved))
        for wrong in [{(10, 12, 14), (2, 3, 5)}, saved | {(9, 9, 9)}, set()]:
            with self.assertRaises(ValueError):
                saved_losses(lines, wrong)
        for old, new in [('11 1 0 10', '5 1 0 10'), ('0 0 1 400', '0 1 0 400'),
                         ('11 1 0 10', '11 1 1 10'), ('LOSS 5', 'SKIP 5'),
                         ('EDIT 24', 'SKIP 24'), ('EDIT 15 0', 'EDIT 15 1')]:
            with self.subTest(old=old), self.assertRaises(ValueError):
                saved_losses([s.replace(old,new) for s in lines], saved)
        with self.assertRaises(ValueError):
            saved_losses(lines + [lines[0]], saved)

    def test_filter_holds_without_contact_work_across_stale_steps(self):
        rows = self.trace.splitlines()
        pause = ' VCERODE PAUSED 23 2 2 -241 false true false false false false 0 0 90 0 0 380 10 20'
        trace = rows[:7] + [' VCERODE OWNED 5',' VCERODE OWNED 11',' VCERODE OWNED 17',
                pause, ' VCERODE OWNED 23', ' VCERODE RESUME 29 2 2 -243',
                ' VCERODE RETURN true 29 .1'] + rows[8:]
        self.assertEqual(audit(rows), audit(trace))
        for old, new in [('PAUSED 23','PAUSED 22'), ('RESUME 29','RESUME 35'),
                         ('OWNED 23','MISSING 23'), ('OWNED 17','OWNED 23'),
                         ('2 2 -241','2 3 -241'), ('2 2 -243','2 1 -243'),
                         ('false true','false false'), ('-241','241'),
                         ('0 380','0 nan'), ('-243','inf'), ('RESUME','NONE'),
                         ('17 -2 0','17 -2 1'), ('17 0 2','17 4 2')]:
            with self.subTest(old=old), self.assertRaises(ValueError):
                audit([row.replace(old,new) for row in trace])
        for kind in ('RESPONSE','MAPPED','PRECHECK','REVIEWED','STEP'):
            with self.subTest(kind=kind), self.assertRaises(ValueError):
                audit(trace[:11]+[' VCERODE '+kind+' 23 0 0 2 2']+trace[11:])

    def test_pair_termination_uses_actual_dimension_steps_and_final_acknowledgements(self):
        from owned_receipts import audit_pair_stop
        # Orbit 169's last power conduit. Local 5442 is global callback 32651.
        rows = [
            'VCERODE STOCK 0 -28669950 129 12290035', 'VCERODE STOCK 1 15 7 30',
            'VCPAIR LOCAL 32645 5441', 'VCERODE CLAIM true 32645 pair',
            'VCPAIR RESULT 32645 0 0 0 1 0 0 0 0 35 0 0 0',
            'VCPAIR LOCAL 32651 5442', 'VCERODE PRECHECK 5442 true 40 0',
            'VCERODE SENT 5442 true 0 0', 'VCPAIR RESULT 32651 40 40 8 9 0 1 0 5 83 0 0 3',
            'VCPAIR STOP 0 1 1 true', 'VCERODE LOSS 5442 0 0 -28669950 129 12290035',
            'VCERODE EDIT 850 0 1 0 100 90 400']
        saved = {(15, 7, 30)}
        self.assertEqual(audit_pair_stop(rows, saved), (40, 8, 1, (1, 0)))
        for old, new in [('STOP 0 1 1 true','STOP 0 1 0 false'), ('STOP','NO'),
                         ('LOCAL 32651 5442', 'LOCAL 32651 5443'), ('SENT 5442 true','SENT 5442 false'),
                         ('LOSS 5442','LOSS 32651'), ('RESULT 32651','RESULT 32650'), ('40 40','40 20'),
                         ('40 40','40 nan'), ('8 9 0 1', '8 9 1 1'), ('EDIT','NO'), ('PRECHECK','NO')]:
            with self.subTest(old=old), self.assertRaises(ValueError):
                audit_pair_stop([line.replace(old, new) for line in rows], saved)
        for extra in (rows[5], rows[7], rows[8], 'VCERODE FAULT pair 32657 1 0', 'PHYSICS THREAD CRASHED'):
            with self.assertRaises(ValueError):
                audit_pair_stop(rows + [extra], saved)
        with self.assertRaises(ValueError):
            audit_pair_stop(rows, saved | {(-28669950, 129, 12290035)})
