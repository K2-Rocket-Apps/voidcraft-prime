import unittest

import impact_ledger


class SecondaryTest(unittest.TestCase):
    opening = 'HELMBALANCE ce-1-2 25742 1472 1 ground 200 200 0 0 0 {}'
    line = 'HELMSUPPRESSED ce-1-2 25742 25802 25796 25802 1200 1100 40 1060 WorldPoint[x=16, y=-60, z=-154]'

    def test_one_response_cannot_be_counted_per_cell_or_used_as_a_payment(self):
        rows = [self.opening, self.line, self.line.replace('1200 1100 40 1060', '990 1100 60 990')]
        record, = impact_ledger.audit(rows)
        self.assertEqual(200, record['generated'])
        self.assertEqual(0, record['consumed'])
        self.assertEqual([dict(before=25796, after=25802, patches=2, max_normal=1060)],
                         record['suppressed_responses'])

    def test_unrelated_or_impossible_windows_fail_closed(self):
        for old, new in [('25742', '25741'), ('ce-1-2', 'ce-1-3'), ('25796', '25802'),
                         ('1100', '1099'), ('1200', '1059'), ('40 1060', '-1 1060')]:
            with self.subTest(old=old), self.assertRaises(ValueError):
                impact_ledger.audit([self.opening, self.line.replace(old, new)])

    def test_legacy_traces_make_no_claim_about_suppression(self):
        row, = impact_ledger.audit([self.opening])
        self.assertNotIn('suppressed_responses', row)
