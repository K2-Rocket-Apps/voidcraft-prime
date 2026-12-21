import unittest
from impact_ledger import audit


def log():
    return [
        'HELMENERGY 10 1 120 20 3 2 -1 2 2 2 false 200 200',
        'HELMBALANCE ce-1-1 10 5 1 ground 150 150 0 0 0 {}',
        'HELMPAID ce-1-1 1 5 30 1 COMMITTED',
        'HELMBALANCE ce-1-1 10 5 1 ground 150 119 0 31 0 {}',
        'HELMPAID ce-1-1 2 7 20 0 COMMITTED',
        'HELMBALANCE ce-1-1 10 7 1 ground 150 0 0 51 99 {RESPONSE_LIMIT=50, RESISTED=49}',
    ]


class LedgerTest(unittest.TestCase):
    def test_work_is_scoped_to_the_strike_and_sides(self):
        rows = log() + ['HELMBALANCE ce-1-2 20 8 1 ground 10 10 0 0 0 {}']
        first, second = audit(rows)
        self.assertEqual((100, 31, 50, 1, 99), (first['kinetic_drop'], first['first_tick'],
                         first['paid_a'], first['paid_b'], first['released']))
        self.assertIsNone(second['kinetic_drop'])
        self.assertEqual(10, second['pending'])

    def test_unbalanced_energy_is_rejected_even_before_final_settlement(self):
        rows = log()
        rows[3] = rows[3].replace('119', '118')
        with self.assertRaisesRegex(ValueError, 'balance'):
            audit(rows)

    def test_cannot_pay_twice_for_one_slice(self):
        with self.assertRaisesRegex(ValueError, 'duplicate'):
            audit(log() + [log()[2]])

    def test_missing_receipt_is_rejected(self):
        with self.assertRaisesRegex(ValueError, 'receipts'):
            audit(log()[0:2] + log()[3:])

    def test_pair_needs_both_samples_with_unchanged_mass_and_revisions(self):
        rows = [row.replace('1 ground', '1 2') for row in log()]
        self.assertIsNone(audit(rows)[0]['kinetic_drop'])
        other = rows[0].replace('10 1 ', '10 2 ').replace('120 20', '20 60')
        self.assertEqual(60, audit(rows + [other])[0]['kinetic_drop'])
        for changed in [other.replace('200 200', '200 199'), other.replace('2 2 2 false', '2 2 3 true')]:
            self.assertIsNone(audit(rows + [changed])[0]['kinetic_drop'])

    def test_no_normal_allowance_inferred_from_sliding_or_unmatched_impact(self):
        self.assertNotIn('allowance', audit(log())[0])

    def test_release_categories_must_reconcile(self):
        rows = log()
        rows[-1] = rows[-1].replace('RESISTED=49', 'RESISTED=1')
        with self.assertRaisesRegex(ValueError, 'balance'):
            audit(rows)

    def test_a_missing_ending_cannot_hide_a_reserved_slice(self):
        rows = log()[:2] + ['HELMBALANCE ce-1-1 10 5 1 ground 150 120 30 0 0 {}']
        self.assertEqual(30, audit(rows)[0]['reserved'])

    def test_completed_receipts_cannot_mask_a_missing_intermediate_receipt(self):
        rows = log()
        rows[4] = rows[4].replace('1 2 7', '1 3 7')
        with self.assertRaisesRegex(ValueError, 'sequence'):
            audit(rows)

    def test_overlapping_physics_samples_do_not_supply_a_usable_response_bound(self):
        self.assertIsNone(audit(log() + [log()[0]])[0]['kinetic_drop'])

    def test_generated_work_cannot_disappear_between_balanced_samples(self):
        rows = log()
        rows[1] = rows[1].replace('150 150', '160 160')
        with self.assertRaisesRegex(ValueError, 'history'):
            audit(rows)

    def test_released_work_cannot_be_reclassified_as_consumed(self):
        rows = log()
        rows[3] = rows[3].replace('119 0 31 0 {}', '49 0 31 70 {RESISTED=70}')
        with self.assertRaisesRegex(ValueError, 'history'):
            audit(rows)

    def test_duplicate_release_names_cannot_mask_a_malformed_balance(self):
        rows = log()
        rows[-1] = rows[-1].replace('RESISTED=49', 'RESISTED=12, RESISTED=49')
        with self.assertRaisesRegex(ValueError, 'balance'):
            audit(rows)

    def test_only_committed_receipts_can_pay_for_edits(self):
        for outcome in ('REFUSED', 'ROLLED_BACK', 'UNKNOWN'):
            rows = log()
            rows[2] = rows[2].replace('COMMITTED', outcome)
            with self.subTest(outcome=outcome), self.assertRaisesRegex(ValueError, 'payment'):
                audit(rows)


class HullProgressTest(unittest.TestCase):
    def pair(self):
        return [s.replace('1 ground', '1 2') for s in log()] + [
            'HELMSPLIT ce-1-1 5 100 50 0 0 split yielded retained=0 pressure=9/4',
            'HELMPAGE ce-1-1 5 LAYER_BOUNDARY LAYER_BOUNDARY',
            'HELMSPLIT ce-1-1 5 30 1 1 1 committed on both',
            'HELMSPLIT ce-1-1 7 20 0 2 0 committed on A',
            'HELMSPLIT ce-1-1 8 0 0 0 0 no connected backing']

    def test_paid_cells_exclude_offers_and_preserve_stop_reason(self):
        record, = audit(self.pair())
        self.assertEqual((3, 1), (record['crushed_a'], record['crushed_b']))
        self.assertEqual(51, record['consumed'])
        self.assertEqual('no connected backing', record['front'][-1]['detail'])
        self.assertEqual('LAYER_BOUNDARY LAYER_BOUNDARY', record['front'][1]['detail'])

    def test_front_cannot_lie_about_timing_sides_or_cells(self):
        for old, new in [('5 30 1 1 1 committed', '5 1 30 1 1 committed'),
                         ('7 20 0 2 0 committed', '6 20 0 2 0 committed'),
                         ('7 20 0 2 0 committed', '7 20 0 2 1 committed'),
                         ('100 50 0 0 split', '100 50 4 0 split')]:
            with self.subTest(new=new), self.assertRaises(ValueError):
                audit([s.replace(old, new) for s in self.pair()])

    def test_no_lost_or_duplicate_front_receipt(self):
        rows = self.pair()
        for changed in (rows[:-2], rows + [rows[-2]], rows + ['HELMPAGE ce-9-2 9 absent STOP']):
            with self.assertRaises(ValueError):
                audit(changed)
