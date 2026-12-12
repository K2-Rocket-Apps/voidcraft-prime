"""Negative tests against the client capture for #684."""
import pathlib
import runpy
import unittest

HERE = pathlib.Path(__file__).resolve().parent
judge = runpy.run_path(str(HERE / "collision-audio-judge.py"))["judge"]
LOG = (HERE.parent / "verification/collision-audio/client.log.txt").read_text()


class ClientCaptureTest(unittest.TestCase):
    def test_both_grinds_must_stop(self):
        with self.assertRaisesRegex(SystemExit, "missing scrape stop"):
            judge(LOG.replace("played=22 ticks", "missing"))

    def test_idle_timeout_counts_from_the_last_refresh(self):
        judge(LOG.replace("played=20 ticks", "played=21 ticks"))

    def test_missing_start_cue(self):
        with self.assertRaisesRegex(SystemExit, "missing collision evidence"):
            judge(LOG.replace("COLLISION_SCRAPE_START", "OTHER"))

    def test_overflowing_burst(self):
        with self.assertRaisesRegex(SystemExit, "unexpected burst"):
            judge(LOG.replace("dropped=96", "dropped=95"))
