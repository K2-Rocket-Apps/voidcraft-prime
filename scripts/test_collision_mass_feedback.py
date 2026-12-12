"""Check that the range measures a fixed cell and cannot credit the next cut twice."""
import json
import pathlib
import runpy
import tempfile
import unittest

analyse = runpy.run_path(str(pathlib.Path(__file__).with_name("collision-mass-feedback-analyze.py")))["analyse"]


class MassFeedbackTest(unittest.TestCase):
    def setUp(self):
        self.rows = []
        for step in range(20):
            self.rows.append(dict(type="physics", tick=step, step=step, mass=10000 - 100 * (step // 6),
                                  referenceModel=[1, 0, 0], position=[step // 6, 0, 0],
                                  reference=[1, step / 60, 0], velocity=[0, 1, 0], spin=[0, 0, 0],
                                  deltaSeconds=1/60))
        for tick, count in [(5, 1), (11, 100), (17, 5000)]:
            self.rows.append(dict(type="carve", tick=tick, removed=count, face="side" if count == 5000 else "front"))
        self.rows.append(dict(type="end", reason="complete", ticks=24, dropped=0, writerDropped=0))

    def read(self):
        with tempfile.TemporaryDirectory() as folder:
            path = pathlib.Path(folder) / "trace"
            path.write_text("".join(json.dumps(row) + "\n" for row in self.rows))
            return analyse("fixture", path)

    def test_truncated_transient(self):
        with self.assertRaisesRegex(SystemExit, "truncated"):
            self.read()

    def test_wrong_carve_count(self):
        self.rows[-2]["removed"] = 2335
        with self.assertRaisesRegex(SystemExit, "partial"):
            self.read()

    def test_anchor_is_not_the_reference_block(self):
        self.rows[-2]["tick"] = 15
        for row in self.rows[16:20]:
            row["mass"] = 9700
        self.assertTrue(all(r[-1] < 1e-12 for r in self.read()))

    def test_later_cut_does_not_mask_a_missing_mass_change(self):
        self.rows[-2]["tick"] = 15
        for row in self.rows[16:20]:
            row["mass"] = 9700
        for row in self.rows[6:12]:
            row["mass"] = 10000
        self.assertIsNone(self.read()[0][3])
