"""Small source and evidence checks for the ship engine world cases."""

import copy
import json
from pathlib import Path
import tempfile
import unittest

import world_rows as board


COMMIT = "3a" * 20


class WorldRowsCoveredTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.folder = Path(tmp.name)
        self.rows = board.read_rows(board.BOARD)
        for row in self.rows:
            row["status"] = "open"

    def evidence(self, row, test=None):
        return {
            "row": row["id"],
            "test": test or row["tests"].split(",")[0],
            "normal": "passed",
            "planted": "failed",
            "defect": row["defect"],
        }

    def report(self, rig, results, commit=COMMIT):
        report = {"rig": rig, "commit": commit, "results": results}
        path = self.folder / (rig + ".json")
        path.write_text(json.dumps(report), encoding="utf-8")
        return path

    def check(self, through=None):
        return board.check(self.rows, self.folder, COMMIT, through)

    def test_every_planned_case_is_present_and_the_two_runs_are_distinct(self):
        self.assertEqual(135, len(self.rows))
        self.assertEqual(121, len(board.due_by(self.rows, "run1")))
        self.assertEqual(130, len(board.due_by(self.rows, "run2")))
        self.assertEqual(135, len(board.due_by(self.rows, "p10")))
        self.assertEqual(0, self.check())

    def test_deleting_renaming_delaying_or_duplicating_a_case_is_an_error(self):
        original = self.rows
        for field, value in (("id", "A99"), ("id", "A2"), ("phases", "0"), ("due", "p9"),
                             ("rig", "laptop"), ("tests", ""), ("tests", "-"), ("defect", ""),
                             ("status", "skip"), ("scenario", "")):
            with self.subTest(field=field):
                self.rows = copy.deepcopy(original)
                self.rows[0][field] = value
                with self.assertRaises(ValueError):
                    self.check()
        self.rows = original[:-1]
        with self.assertRaisesRegex(ValueError, "M8"):
            self.check()

    def test_a_done_row_needs_a_real_run_and_an_exposed_defect_on_the_same_commit(self):
        row = self.rows[0]
        row["status"] = "done"
        result = self.evidence(row)
        with self.assertRaisesRegex(ValueError, "A1"):
            self.check()
        for key, val in (("normal", "skipped"), ("normal", "failed"), ("planted", "passed"),
                         ("planted", "skipped"), ("test", "AnotherTest"), ("defect", "another defect")):
            with self.subTest(key=key):
                self.report(row["rig"], [dict(result, **{key: val})])
                with self.assertRaises(ValueError):
                    self.check()
        self.report(row["rig"], [result], "4a" * 20)
        with self.assertRaisesRegex(ValueError, "commit"):
            self.check()
        self.report(row["rig"], [result])
        self.assertEqual(1, self.check())

    def test_one_rig_cannot_supply_another_rigs_check(self):
        row = self.rows[0]
        result = self.evidence(row)
        path = self.report("build", [result])
        with self.assertRaisesRegex(ValueError, "rig"):
            self.check()
        path.unlink()
        self.report(row["rig"], [result, result])
        with self.assertRaisesRegex(ValueError, "duplicate"):
            self.check()

    def test_a_case_with_multiple_tests_requires_every_one(self):
        row = next(r for r in self.rows if r["id"] == "M2")
        row["status"] = "done"
        results = [self.evidence(row, name) for name in row["tests"].split(",")]
        self.assertEqual(2, len(results))
        self.report(row["rig"], results[:1])
        with self.assertRaisesRegex(ValueError, "OpenFittingWaterTest"):
            self.check()
        self.report(row["rig"], results)
        self.assertEqual(1, self.check())

    def test_each_missing_test_has_its_own_line(self):
        with self.assertRaises(ValueError) as raised:
            self.check("run1")
        detail = str(raised.exception).splitlines()
        self.assertEqual(125, len(detail))
        self.assertTrue(detail[1].startswith("A1 "))

    def test_a_rig_can_replace_a_previous_run_including_when_a_test_failed(self):
        row = self.rows[0]
        row["status"] = "done"
        result = self.evidence(row)
        board.write_report(self.folder, row["rig"], COMMIT, [result])
        self.assertEqual(1, self.check())
        board.write_report(self.folder, row["rig"], COMMIT, [dict(result, normal="failed")])
        with self.assertRaisesRegex(ValueError, "did not pass"):
            self.check()
        with self.assertRaises(ValueError):
            board.write_report(self.folder, "../other", COMMIT, [])
        with self.assertRaises(ValueError):
            board.write_report(self.folder, "server", COMMIT[:7], [])

    def test_duplicate_fields_cannot_hide_a_failure(self):
        path = self.folder / "server.json"
        path.write_text('{"rig":"server","results":[],"results":[]}', encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "duplicate"):
            self.check()

    def test_a_run_checks_its_full_scope_even_if_no_rows_have_been_marked_done(self):
        with self.assertRaisesRegex(ValueError, "A1"):
            self.check("run1")
        by_rig = {}
        for row in board.due_by(self.rows, "run1"):
            for test in row["tests"].split(","):
                by_rig.setdefault(row["rig"], []).append(self.evidence(row, test))
        for rig, results in by_rig.items():
            self.report(rig, results)
        self.assertEqual(121, self.check("run1"))
        with self.assertRaisesRegex(ValueError, "A23"):
            self.check("run2")


if __name__ == "__main__":
    unittest.main()
