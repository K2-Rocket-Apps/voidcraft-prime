import unittest
from ridge_clearance import clearance


class ClearanceTest(unittest.TestCase):
    # door61, server tick 1149. The second rock was at x=-2175.
    rows = [
        "LAND BOX 1149 -2175.42955469802 123.99310462855733 -2571.4248656117916 "
        "-2174.7495546741784 125.87310458087363 -2570.74486558795 -4.306867 -2.517375 -9.52328",
        "LAND BLOCKED 1149 9473 STANDING AABB[...]",
        "LAND BLOCKED 1149 9471 STANDING AABB[...]",
        "LAND CREW 1149 -2175.0895546860993 124.03310462855734 -2571.0848655998707 2 2 9487 9469 20.0 false HelmConsoleMenu",
        "LAND EDIT 1150 1 9473 156841572830464 -2176 123 -2571 Block{minecraft:stone}",
        "LAND EDIT 1150 1 9471 156841572861205 -2175 123 -2571 Block{minecraft:stone}",
    ]

    def test_margin_still_fails(self):
        result = clearance(self.rows)
        self.assertEqual((1149,), result.near)
        self.assertEqual((), result.intersecting)
        self.assertAlmostEqual(.03310462855734, result.minimum)
        self.assertFalse(result.clear)

    def test_one_cell_through_boot(self):
        rows = self.rows.copy()
        rows[-1] = rows[-1].replace(" 123 ", " 124 ")
        result = clearance(rows)
        self.assertEqual((1149,), result.intersecting)
        self.assertLess(result.minimum, 0)
        self.assertFalse(result.clear)

    def test_missing_or_wrong_receipt_or_probe_fails(self):
        for rows in ([], self.rows[1:], self.rows[:-1], self.rows[:2]+self.rows[3:],
                     self.rows+[self.rows[-1]], [self.rows[0].replace("123.99310462855733", "nan")]+self.rows[1:],
                     self.rows[:-1]+[self.rows[-1].replace(" 1 9471 ", " 0 9471 ")],
                     self.rows[:-1]+[self.rows[-1].replace(" 123 ", " 122 ")]):
            with self.assertRaises(ValueError):
                clearance(rows)

    def test_clean(self):
        result = clearance([self.rows[0], self.rows[3].replace(" 2 2 ", " 0 0 ")])
        self.assertTrue(result.clear)
        self.assertIsNone(result.minimum)
