import unittest
from ridge_balance import measure

# Gravity and external loads belong to the host. Test the collision-only
# transition with a stale 10 kg native body and 8 kg remaining at impact.
TRACE = """LAND INPUT 24 0 0 0 0 0 4 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 10 10 0 0 0 0 0 0 1
LAND STEP 24 4 2 0 48 0 0 0 0 0 0 3 0 0 1 100
LAND LOAD 24 0 0 16 0 0 0 0 0 6 0 0 10 2 30 9 9
LAND RESPONSE 24 1 6
LAND MAPPED 24 10 8 6 4 0 0 -1200 0 0 0 0 0 0
LAND SURVIVOR 24 0 0 4 0 0 0 8 0 0 0 0 0 0 0 0 2 0 0 0 6 0 0 0 1"""


class GroundBalance(unittest.TestCase):
    def test_distinct_work_and_export(self):
        r = measure(TRACE.splitlines())
        self.assertEqual((r.steps, r.work, r.exported, r.last_mass), (1, 48, 4, 6))

    def test_reject_corruption(self):
        for old, new in [('30 9 9', '30 8 9'), ('-1200', '-960'), ('-1200', 'nan'),
                         ('8 6 4', '8 6 8'), ('0 10 2 30', '0 11 2 30'),
                         ('LAND RESPONSE', 'HIDDEN'), ('LAND SURVIVOR', 'HIDDEN'),
                         ('LAND RESPONSE', 'LAND RESPONSE 24 1 6\nLAND RESPONSE')]:
            with self.subTest(old=old, new=new), self.assertRaises(ValueError):
                measure(TRACE.replace(old,new).splitlines())
