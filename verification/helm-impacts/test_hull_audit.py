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
