import unittest
from delivery import measure, require_delivery


class Delivery(unittest.TestCase):
    # After initial compression a later scrape adds one more loss. It does
    # not count against the progress that was observable before reversal.
    rows = """ VCERODE CLAIM true 11
 VCERODE STEP 11 20 21 2 0 0 0 3 123
 VCERODE EDIT 900 0 1 0 10 10 300
 VCERODE STEP 17 3 10 3 1 0 0 4 234
 VCERODE EDIT 950 1 0 1 10 10 350
 VCERODE STEP 23 -2 5 4 2 0 0 3 111
 VCERODE EDIT 1200 2 1 0 10 11 200
 VCERODE EDIT 1800 3 1 0 5 11 800
 VCERODE STEP 29 -3 0 4 4 0 0 1 113
"""

    def test_disclose_backlog_even_if_every_edit_eventually_lands(self):
        r = measure(self.rows.splitlines())
        self.assertEqual((r.compressed, r.at_turn, r.pending, r.total), (3, 2, 1, 4))
        self.assertEqual((r.peak_pending, r.first_outward, r.compression_span_ns), (2, 23, 300))
        with self.assertRaisesRegex(ValueError, '1 pending'):
            require_delivery(r)

    def test_forward_progress_can_be_complete_before_scrape(self):
        r = measure(self.rows.replace('5 4 2 0', '5 4 3 0').splitlines())
        require_delivery(r)

    def test_refuse_hidden_edits_or_no_reversal(self):
        for old, new in [('23 -2', '23 2'), (' 17 3', ' 18 3'),
                         (' 950 1', ' 950 2'), (' 1200 2', ' 500 2'), (' 21 2 0', ' 21 2 3'),
                         (' 5 4 2', ' 5 4 0'), (' 1800 3', ' 1800 4'), (' 20 21', ' 20 nan')]:
            s = self.rows.replace(old, new)
            if old == '23 -2':
                s = s.replace('29 -3','29 3')
            with self.subTest(old=old), self.assertRaises(ValueError):
                measure(s.splitlines())
