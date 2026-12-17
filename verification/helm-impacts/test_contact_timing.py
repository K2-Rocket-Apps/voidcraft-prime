import unittest
from contact_timing import measure


class TimingTest(unittest.TestCase):
    def trace(self):
        return [
            dict(type="start", schema=3),
            dict(type="collisionWitness", reason="MEASURED", closingSpeed=100, worldNormal={"z": -1},
                 globalStep=42, tick=5, ship=1, shipB=2, geometry="SHIP"),
            dict(type="physics", globalStep=42, tick=5, ship=1, velocity=[0, 0, 40]),
            dict(type="physics", globalStep=42, tick=5, ship=2, velocity=[0, 0, 60]),
            dict(type="crush", ship=1, tick=5, spent=100),
        ]

    def test_legacy_trace_crush_is_written_before_the_tick_increment(self):
        report = measure(self.trace())
        self.assertEqual(6, report["firstCommit"])
        self.assertEqual(0, report["paidBeforeRebound"])

    def test_same_tick_is_an_upper_bound(self):
        rows = self.trace()
        rows[0]["alignedCrushTicks"] = True
        self.assertEqual(1, measure(rows)["paidBeforeRebound"])

    def test_no_deceleration_fails(self):
        rows = self.trace()
        rows[2]["velocity"][2] = 160
        with self.assertRaises(ValueError):
            measure(rows)
