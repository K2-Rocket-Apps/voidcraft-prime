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
