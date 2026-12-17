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

    def test_through_pass_does_not_credit_edits_after_hulls_clear_in_either_direction(self):
        for direction in (1, -1):
            rows = self.trace()
            rows[1]["worldNormal"]["z"] = -direction
            rows[2]["velocity"][2] = 40 * direction
            rows[3]["velocity"][2] = -40 * direction
            rows[4]["tick"] = 7
            for step, tick, separation in [(42, 5, -1), (43, 6, 2.5), (44, 7, 4)]:
                for i, z in [(2, separation * direction), (3, 0)]:
                    row = dict(rows[i], globalStep=step, tick=tick,
                               bounds=[0, 0, z, 1, 1, z + 2])
                    if step == 42:
                        rows[i] = row
                    else:
                        rows.append(row)
            # Simulate ongoing free flight through the delayed commit.
            rows.extend(dict(row, globalStep=45, tick=8) for row in rows[-2:])
            result = measure(rows)
            self.assertIsNone(result["firstOutward"])
            self.assertEqual(6, result["firstClear"])
            self.assertEqual(0, result["paidDuringApproach"])

    def test_stopped_pair_does_not_credit_delayed_commit(self):
        rows = self.trace()
        rows[2]["velocity"][2] = rows[3]["velocity"][2] = 30
        rows.extend(dict(row, globalStep=43, tick=6) for row in rows[2:4])
        self.assertEqual(0, measure(rows)["paidDuringApproach"])

    def test_unrelated_earlier_work_does_not_pay_for_current_contact(self):
        rows = self.trace()
        rows.append(dict(type="crush", ship=2, tick=2, spent=10000))
        self.assertEqual(100, measure(rows)["paidJ"])

    def test_zero_work_fails_explicitly(self):
        rows = self.trace()
        rows[4]["spent"] = 0
        with self.assertRaisesRegex(ValueError, "positive"):
            measure(rows)

    def test_partial_approach_is_inconclusive(self):
        rows = self.trace()
        rows[2]["velocity"][2] = 90
        with self.assertRaisesRegex(ValueError, "incomplete"):
            measure(rows)
