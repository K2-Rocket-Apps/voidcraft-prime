import unittest
from hull_audit import reconstruct


def log():
    return ['HELMBALANCE ce-2 60 20 1 ground 10 10 0 0 0 {}',
            'HELMFRONT ce-2 FRONT_STOPPED Joules[value=4] [cell(0, 0, 0):[box]:true]',
            'HELMPAID ce-2 1 20 4 0 COMMITTED',
            'HELMTRACE 21 ship crash #669: committed=1 cellsA=1 cellsB=0 ground crash #651: committed=1 joules=4 cells=1']


class HullAuditTest(unittest.TestCase):
    hull = {(x, 0, 0): 'voidcraft:plate' for x in range(5)}
    remaining = {p: v for p, v in hull.items() if p[0] >= 2}

    def test_restore_only_paid_ground_cells_and_ignore_seal(self):
        saved = {**self.remaining, (1, 0, 0): 'voidcraft:breach_field'}
        self.assertEqual({1: 1}, reconstruct(self.hull, saved, log()))
        self.assertEqual({5: 1}, reconstruct(self.hull, {**saved, (1, 0, 0): 'voidcraft:plate'},
                                            [s.replace('cellsA=1', 'cellsA=0') for s in log()]))

    def test_unreconciled_or_wrong_material_change(self):
        for saved in (self.hull, {}, {**self.remaining, (1, 0, 0): 'other:breach_field'}):
            with self.assertRaises(ValueError):
                reconstruct(self.hull, saved, log())

    def test_no_unpaid_or_foreign_ground_attribution(self):
        for old, new in [('COMMITTED', 'ABORTED'), ('PAID ce-2', 'PAID ce-3'), ('1 ground', '1 2'),
                         ('1 20 4', '1 20 5'), ('0, 0, 0', '4, 0, 0'), ('0, 0, 0', '7, 0, 0'),
                         ('[box]:true', '[box]:false'), ('joules=4', 'joules=2')]:
            with self.subTest(change=new), self.assertRaises(ValueError):
                reconstruct(self.hull, self.remaining, [s.replace(old, new) for s in log()])

    def test_duplicate_front_is_not_an_extra_cell(self):
        rows = log()
        with self.assertRaises(ValueError):
            reconstruct(self.hull, self.remaining, rows[:2] + rows[1:])

    def test_second_ground_episode_and_unpaid_glance(self):
        rows = log()[:-1] + [s.replace('ce-2', 'ce-3').replace('cell(0', 'cell(1') for s in log()[:-1]]
        rows += ['HELMBALANCE ce-4 90 30 1 ground 1 1 0 0 0 {}',
                 'HELMTRACE 31 ship crash #669: committed=1 cellsA=0 cellsB=0 ground crash #651: committed=2 joules=8 cells=2']
        self.assertEqual({5: 2}, reconstruct(self.hull, self.remaining, rows))
        with self.assertRaises(ValueError):
            reconstruct(self.hull, self.remaining, [s.replace('PAID ce-3 1', 'PAID ce-3 2') for s in rows])


class SavedHullTest(unittest.TestCase):
    rows = [
        'HELMCHANGE 1 1 1 2 [SetBlock[cell=cell(0, 0, 0), type=mod:armour, properties={}]]',
        'HELMCHANGE 2 2 1 2 [SetBlock[cell=cell(9, 0, 0), type=mod:helm, properties={}]]',
        'HELMCHANGE 3 1 2 3 [RemoveBlock[cell=cell(0, 0, 0)]]',
        'HELMCHANGE 4 1 3 4 [SetBlock[cell=cell(0, 0, 0), type=voidcraft:breach_field, properties={}]]']
    helm = {(9, 0, 0): 'mod:helm'}

    def test_clean_save_matches_both_hulls_with_or_without_transient_field(self):
        from hull_audit import check_save
        check_save(self.rows, self.helm)
        check_save(self.rows, {**self.helm, (0, 0, 0): 'voidcraft:breach_field'})

    def test_stale_break_missing_ship_relocated_or_changed_material(self):
        from hull_audit import check_save
        for saved in [{**self.helm, (0, 0, 0): 'mod:armour'}, {}, {(8, 0, 0): 'mod:helm'},
                      {(9, 0, 0): 'mod:plate'}]:
            with self.subTest(saved=saved), self.assertRaises(ValueError):
                check_save(self.rows, saved)

    def test_missing_revision_or_placement(self):
        from hull_audit import check_save
        for rows in (self.rows[1:], [self.rows[0], *self.rows[2:]], self.rows[:2]+self.rows[3:]):
            with self.assertRaises(ValueError):
                check_save(rows, self.helm)

    def test_stock_plate_precedes_fitting_in_both_shipyards(self):
        from hull_audit import check_save
        log = [f'[SPAWN] stock assembled as ship=ship#{ship}, plate centre cell({x}, 0, 0)'
               for ship, x in [(1, 0), (2, 9)]] + self.rows
        stones = {(cx+x, 0, z): 'minecraft:stone' for cx in (0, 9)
                  for x in range(-3, 4) for z in range(-3, 4) if x or z}
        check_save(log, {**stones, **self.helm})
        with self.assertRaises(ValueError):
            check_save(log, self.helm)

    def test_support_includes_remaining_stone_and_loses_the_cut_centre(self):
        from hull_audit import landing_support
        rows = ['[SPAWN] stock assembled as ship=ship#1, plate centre cell(0, 0, 0)',
                *self.rows, 'HELMHIT 5 MEASURED 40 bodies=1/ground anchor=cell(3, 0, 3)']
        landing_support(rows, 5, 4)
        with self.assertRaisesRegex(ValueError, 'missing occupied'):
            landing_support([*rows[:-1], rows[-1].replace('3, 0, 3', '0, 0, 0')], 5, 4)
