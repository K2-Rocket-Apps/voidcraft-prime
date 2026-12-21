import unittest

import owned_receipts


class ReleasedPair(unittest.TestCase):
    trace = [
        'VCERODE STOCK 0 1 0 3', 'VCERODE STOCK 1 2 0 3',
        'VCPAIR LOCAL 18281 3047', 'VCERODE CLAIM true 18281 pair',
        'VCERODE PRECHECK 3047 true 140 0', 'VCERODE SENT 3047 true 0 0',
        'VCPAIR RESULT 18281 140 140 8 9 0 1 0 5 83 0 0 3',
        'VCERODE OWNED 18281', 'VCPAIR LOCAL 18287 3048',
        'VCPAIR RESULT 18287 0 0 0 1 1 1 1 0 83 0 0 0', 'VCERODE OWNED 18287',
        'VCERODE RETURN true 18293 pair', 'VCPAIR STOP 1 1 1 true',
        'VCERODE LOSS 3047 0 0 1 0 3', 'VCERODE EDIT 850 0 1 0 100 90 400']
    saved = {(2, 0, 3)}

    def test_explicit_handoff_after_last_confirmed_clear_interval(self):
        self.assertEqual(owned_receipts.audit_pair_release(self.trace, self.saved), (140, 8, 0, (1, 0)))
        with self.assertRaises(ValueError):
            owned_receipts.audit_pair_stop(self.trace, self.saved)

    def test_missing_wrong_late_or_duplicated_return_fails(self):
        for i, replacement in [(11, ''), (11, self.trace[11].replace('18293', '18287')),
                               (11, self.trace[11].replace('pair', 'ground')),
                               (11, self.trace[11].replace('true', 'false')),
                               (11, self.trace[11]), (10, ''), (7, 'VCERODE OWNED 18287'),
                               (9, self.trace[9].replace('1 1 1 0', '1 1 0 0')),
                               (9, self.trace[9].replace('1 1 1 0', '1 1 1 5')),
                               (12, 'VCPAIR STOP 0 1 1 true'), (13, self.trace[13].replace('3047', '3048'))]:
            rows = self.trace.copy()
            if replacement == rows[i]:
                rows.insert(i, replacement)
            else:
                rows[i] = replacement
            with self.subTest(row=i, replacement=replacement), self.assertRaises(ValueError):
                owned_receipts.audit_pair_release(rows, self.saved)
