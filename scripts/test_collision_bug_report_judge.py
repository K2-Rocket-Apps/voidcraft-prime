#!/usr/bin/env python3
"""The ZIP check refuses missing, unjoined, or reordered collision events."""
import importlib.util
import json
import pathlib
import tempfile
import unittest
import zipfile

spec = importlib.util.spec_from_file_location("recorder_judge", pathlib.Path(__file__).with_name(
    "bug-recorder-judge.py"))
judge = importlib.util.module_from_spec(spec)
spec.loader.exec_module(judge)


class CollisionBugReportJudgeTest(unittest.TestCase):
    def test_checks_actual_zip_and_shared_identity(self):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory) / "report.zip"
            events = [{"kind": "server.button", "server_tick": 9,
                       "fields": {"console": "voidcraft:helm", "ship": "ship#4"}},
                      {"kind": "server.collision_open", "server_tick": 10,
                       "fields": {"episode": "ce-1-1", "ship_a": "7", "ship_b": "terrain"}},
                      {"kind": "server.collision_close", "server_tick": 11,
                       "fields": {"episode": "ce-1-1", "ship_a": "7", "ship_b": "terrain"}}]

            def write():
                with zipfile.ZipFile(path, "w") as archive:
                    archive.writestr("recording.json", json.dumps({"events": events}))
                    archive.writestr("steps.md", "Helm Forward\nserver collision open ce-1-1\n"
                                                 "server collision close ce-1-1\n")
            write()
            self.assertTrue(judge.collision_zip_valid(path))
            evidence = judge.collision_zip_evidence(path)
            self.assertEqual("ce-1-1", evidence["episode"])
            self.assertEqual("7", evidence["ship_a"])
            self.assertEqual(10, evidence["open_tick"])
            self.assertEqual(11, evidence["close_tick"])
            self.assertEqual(64, len(evidence["zip_sha256"]))
            events[2]["fields"]["episode"] = "ce-1-2"
            write()
            self.assertFalse(judge.collision_zip_valid(path))
            events[2]["fields"]["episode"] = "ce-1-1"
            events.reverse()
            write()
            self.assertFalse(judge.collision_zip_valid(path))


if __name__ == "__main__":
    unittest.main()
