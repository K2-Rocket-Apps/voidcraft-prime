import unittest
from range_digest import check


class RangeDigestTest(unittest.TestCase):
    def test_same_count_different_projected_property(self):
        cells = ["-2,7,5=Block{voidcraft:engineering_console}[alert_level=0,facing=west]"]
        row = dict(type="blocks", ship=1, fullCensus=True, count=1,
                   digest="1c680111da48cd656496a8aeb42a92a98e934c26fbd05dcfe1ecf22447a4833a")
        check([row], 1, cells)
        with self.assertRaisesRegex(ValueError, "digest"):
            check([row], 1, [cells[0].replace("level=0", "level=1")])

    def test_rejects_missing_or_partial_census(self):
        for rows in [[], [dict(type="blocks", ship=1, fullCensus=False)]]:
            with self.assertRaisesRegex(ValueError, "whole"):
                check(rows, 1, [])

    def test_duplicate_coordinate_does_not_hide_another_opening(self):
        cell = "-2,7,5=Block{voidcraft:hull_plate}"
        with self.assertRaisesRegex(ValueError, "duplicate"):
            check([dict(type="blocks", ship=1, fullCensus=True, count=2)], 1, [cell, cell])
