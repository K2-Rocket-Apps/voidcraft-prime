"""Trace checks must not pass a second wall collision off as a ram."""
import json
from pathlib import Path
import tempfile
import unittest

from measure import acceptance, read_case


class EvidenceTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.folder = Path(directory.name)
        self.case = dict(report="trace.jsonl", request="ram 1 2 15", dimension="voidcraft:space",
                         label="endeavour-pair-30")
        snapshot = "components: live=375\npower: networks=1\n"
        inspect = "defense ship#{}: polarize=off\nfield 1 STABLE cells=2\n" + snapshot + "4 achieved:F=(0,0,0)\n"
        self.log = ("collision reset ships=0\ncollision shields ship=1 up=false\ncollision shields ship=2 up=false\n"
                    + snapshot * 2 + "collision started report=trace.jsonl\n"
                    "open ce-1-1 space ship#1@1 vs ship#2@1 state=PARTIALLY_PENDING separated=true "
                    "J generated=100 pending=60 reserved=0 consumed=30 released{cap=10}\n"
                    "kinematics #646: normal=x closing=30.000 sliding=0.000 effective-mass=1.0\n"
                    "physics J #646: available=100.0 authorized=100 basis=IDEAL_ONLY\n"
                    + inspect.format(1) + inspect.format(2) + "4 achieved:F=(0,0,20)\n" * 2)
        frame = dict(preStep=1, preResponseStep=1, postStep=2)
        self.hit = dict(type="collisionWitness", classification="VALIDATED", ship=1, shipB=2,
                        bodyA=frame, bodyB=frame, worldNormal=dict(x=0, y=0, z=-1), closingSpeed=30)
        self.rows = [dict(type="start", command=self.case["request"], dimension=self.case["dimension"],
                          bodies=[1, 2], ticks=1), self.hit]
        for ship in (1, 2):
            for step in (1, 2):
                self.rows.append(dict(type="physics", ship=ship, step=step, mass=10, spin=[0, 0, 0],
                                      velocity=[0, 0, 15 if step == 1 else -4]))
            self.rows.append(dict(type="blocks", ship=ship, count=2436))
            self.rows.append(dict(type="crush", ship=ship, cells=2, opened=2, bowDepth=1, spent=15,
                                  area=1.8, pressure=100, stop="WORK_EXHAUSTED", units=4, components=[]))
        self.rows.append(dict(type="end", reason="complete", ticks=1, dropped=0, contactsDropped=0, writerDropped=0))

    def read(self):
        (self.folder / self.case["report"]).write_text("\n".join(map(json.dumps, self.rows)))
        return read_case(self.folder, self.log, self.case)

    def test_measures_commits_even_with_an_unchanged_census(self):
        result = self.read()
        self.assertEqual([], result["problems"])
        self.assertEqual(10, result["episodes"][0]["released"])
        self.assertEqual(2, result["bodies"][0]["cells"])
        self.assertEqual(0, result["bodies"][0]["netLost"])
        self.assertEqual(2, result["bodies"][0]["sealed"])

    def test_rejects_wall_in_pair_lane_and_a_false_slow_hit(self):
        self.hit.pop("shipB")
        self.assertIn("terrain contact during pair run", self.read()["problems"])
        self.hit.update(shipB=2, closingSpeed=0.001)
        self.assertIn("closing speed differs from command by over 2%", self.read()["problems"])

    def test_rejects_dropped_rows_and_unbalanced_work(self):
        self.rows[-1]["writerDropped"] = 1
        with self.assertRaisesRegex(ValueError, "Incomplete trace"):
            self.read()
        self.rows[-1]["writerDropped"] = 0
        self.log = self.log.replace("pending=60", "pending=61")
        with self.assertRaisesRegex(ValueError, "Unbalanced ledger"):
            self.read()

    def test_one_block_or_unspent_work_does_not_pass(self):
        sample = self.read()
        sample["case"] = "endeavour-pair-100"
        for body in sample["bodies"]:
            body.update(removed=1, commits=1, bowDepth=1, disabled=1)
        problems = list(acceptance(sample))
        self.assertIn("impact failed to progress beyond the exterior fittings", problems)
        self.assertIn("unresolved impact energy", problems)
        self.assertIn("no progressive removals on distinct ticks", problems)
        self.assertIn("damage exceeds measured loss", problems)
        sample["case"] = "endeavour-pair-2"
        self.assertIn("settling contact damaged a hull", list(acceptance(sample)))

    def test_rolling_or_secondary_damage_cannot_qualify_the_primary_drop(self):
        import runpy
        driver = runpy.run_path(str(Path(__file__).resolve().parents[2] / "scripts/collision-range-drive.py"))
        trace = [dict(type="crush", ship=1, scrape=scrape, episode=episode, spent=12, opened=1,
                      destroyed=[dict(x=0, y=tick, z=0)], tick=tick)
                 for tick, episode, scrape in ((1, 1, False), (2, 1, True), (3, 2, False))]
        self.assertEqual(dict(normalOpenings=1, normalLayers=1, normalTicks=1, normalWork=12),
                         driver["normal_failures"](trace, 1))

    def test_pair_after_reversal_must_fail_even_with_many_openings(self):
        self.rows[0]["alignedCrushTicks"] = True
        self.hit.update(tick=9, globalStep=2, geometry="SHIP", reason="MEASURED")
        for row in self.rows:
            if row["type"] == "physics":
                row.update(globalStep=row["step"], tick=7+row["step"])
                if row["ship"] == 2:
                    row["velocity"][2] *= -1
            if row["type"] == "crush":
                row.update(tick=10)
        late = self.read()
        for body in late["bodies"]:
            body.update(removed=100, commits=5, bowDepth=8, disabled=10, failureTicks=5)
        self.assertIn("most work followed the approach", list(acceptance(late)))
        self.assertEqual(0, late["timing"]["paidDuringApproach"])
        for row in self.rows:
            if row["type"] == "crush":
                row.update(tick=9)
        self.assertNotIn("most work followed the approach", list(acceptance(self.read())))

    def test_pair_missing_timing_cannot_pass(self):
        self.assertIn("missing axial approach timing", list(acceptance(self.read())))
