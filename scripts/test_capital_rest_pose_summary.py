"""Regression checks for the dedicated-server capital rest-pose log summarizer."""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


SUMMARY = Path(__file__).with_name("capital-rest-pose-summary.py")


def pose(second, y):
    return (
        f"[12:00:{second:02d}] 7 body: static=true sleeping=false\n"
        f"[12:00:{second:02d}] 9 pose: at (0.00, {y:.2f}, 0.00) heading 0.0 "
        "pitch +0.00 roll +0.00 deg (up.y 1.00) | v (0.00, 0.00, 0.00) m/s "
        "| omega ship (pitch 0.00, yaw 0.00, roll 0.00) rad/s\n"
    )


def summarize(output, window=8):
    return subprocess.run(
        (sys.executable, str(SUMMARY), str(output), "tempest", "1", "4G", str(window), "4",
         "0", "0", "on", "up", "1.0", "0.1", "0.05", "60"),
        capture_output=True,
        text=True,
        check=False,
    )


class CapitalRestPoseSummaryTest(unittest.TestCase):
    def test_new_run_without_server_exit_status_cannot_pass(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            (output / "run-1.state").write_text(
                "T_COMMAND=1\nT_BUILT=2\nWINDOW_MARKER_EXPECTED=1\n", encoding="utf-8"
            )
            (output / "run-1.log").write_text(
                "USS Tempest held level on her drydock clamps\n"
                "[12:00:00] MARKER-window-start\n"
                + pose(0, 0.00) + pose(4, 0.00) + pose(8, 0.00)
                + "[12:00:09] MARKER-window-end\n", encoding="utf-8"
            )

            result = summarize(output)

            self.assertEqual(1, result.returncode, result.stdout + result.stderr)
            self.assertIn("server's Gradle task did not report an exit status", result.stdout)

    def test_new_run_missing_its_window_start_cannot_use_legacy_rule(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            (output / "run-1.state").write_text(
                "T_COMMAND=1\nT_BUILT=2\nWINDOW_MARKER_EXPECTED=1\n", encoding="utf-8"
            )
            (output / "run-1.log").write_text(
                "USS Tempest held level on her drydock clamps\n"
                + pose(0, 0.00) + pose(4, 0.00) + pose(8, 0.00), encoding="utf-8"
            )

            result = summarize(output)

            self.assertEqual(1, result.returncode, result.stdout + result.stderr)
            self.assertIn("window did not finish", result.stdout)

    def test_marked_window_must_reach_its_end(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            (output / "run-1.state").write_text("T_COMMAND=1\nT_BUILT=2\n", encoding="utf-8")
            (output / "run-1.log").write_text(
                "USS Tempest held level on her drydock clamps\n"
                "[12:00:00] MARKER-window-start\n"
                + pose(0, 0.00) + pose(1, 0.00) + pose(2, 0.00), encoding="utf-8"
            )

            result = summarize(output)

            self.assertEqual(1, result.returncode, result.stdout + result.stderr)
            self.assertIn("window did not finish", result.stdout)

    def test_marked_window_must_last_the_requested_duration(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            (output / "run-1.state").write_text("T_COMMAND=1\nT_BUILT=2\n", encoding="utf-8")
            (output / "run-1.log").write_text(
                "USS Tempest held level on her drydock clamps\n"
                "[12:00:00] MARKER-window-start\n"
                + pose(0, 0.00) + pose(1, 0.00) + pose(2, 0.00)
                + "[12:00:03] MARKER-window-end\n", encoding="utf-8"
            )

            result = summarize(output)

            self.assertEqual(1, result.returncode, result.stdout + result.stderr)
            self.assertIn("window lasted 3 s, under 8 s", result.stdout)

    def test_marked_window_requires_all_expected_samples(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            (output / "run-1.state").write_text("T_COMMAND=1\nT_BUILT=2\n", encoding="utf-8")
            (output / "run-1.log").write_text(
                "USS Tempest held level on her drydock clamps\n"
                "[12:00:00] MARKER-window-start\n"
                + pose(0, 0.00) + pose(4, 0.00) + pose(12, 0.00)
                + "[12:00:13] MARKER-window-end\n", encoding="utf-8"
            )

            result = summarize(output, window=12)

            self.assertEqual(1, result.returncode, result.stdout + result.stderr)
            self.assertIn("only 3 of 4 expected window poses", result.stdout)

    def test_failed_gradle_run_cannot_pass_pose_check(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            (output / "run-1.state").write_text(
                "T_COMMAND=1\nT_BUILT=2\nGRADLE_STATUS=1\n", encoding="utf-8"
            )
            (output / "run-1.log").write_text(
                "USS Tempest held level on her drydock clamps\n"
                + pose(0, 0.00) + pose(4, 0.00) + pose(8, 0.00), encoding="utf-8"
            )

            result = summarize(output)

            self.assertEqual(1, result.returncode, result.stdout + result.stderr)
            self.assertIn("server's Gradle task exited 1", result.stdout)

    def test_unsynchronized_physics_fails_explicitly(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            (output / "run-1.state").write_text(
                "T_COMMAND=1\nT_BUILT=2\nPHYSICS_NOT_READY=1\n", encoding="utf-8"
            )
            (output / "run-1.log").write_text(
                "USS Tempest held level on her drydock clamps\n"
                "[12:00:00] MARKER-preflight-start\n" + pose(0, -12.00),
                encoding="utf-8",
            )

            result = summarize(output)

            self.assertEqual(1, result.returncode, result.stdout + result.stderr)
            self.assertIn("physics frames did not synchronize", result.stdout)

    def test_marked_preflight_poses_are_excluded_from_rest_window(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            (output / "run-1.state").write_text("T_COMMAND=1\nT_BUILT=2\n", encoding="utf-8")
            (output / "run-1.log").write_text(
                "USS Tempest held level on her drydock clamps\n"
                "[12:00:00] MARKER-preflight-start\n"
                + pose(0, -12.00) + pose(1, 0.00)
                + "[12:00:02] MARKER-window-start\n"
                + pose(2, 0.00) + pose(6, 0.00) + pose(10, 0.00)
                + "[12:00:11] MARKER-window-end\n",
                encoding="utf-8",
            )

            result = summarize(output)

            self.assertEqual(0, result.returncode, result.stdout + result.stderr)
            self.assertIn("0.00m", result.stdout)
            self.assertIn("preflight", result.stdout)
            self.assertEqual(2, (output / "run-1.poses.txt").read_text().count("preflight "))
            self.assertEqual(3, (output / "run-1.poses.txt").read_text().count("window "))

    def test_drift_after_window_start_still_fails(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            (output / "run-1.state").write_text("T_COMMAND=1\nT_BUILT=2\n", encoding="utf-8")
            (output / "run-1.log").write_text(
                "USS Tempest held level on her drydock clamps\n"
                "[12:00:00] MARKER-preflight-start\n"
                + pose(0, -12.00) + pose(1, 0.00)
                + "[12:00:02] MARKER-window-start\n"
                + pose(2, 0.00) + pose(6, 0.20) + pose(10, 0.20)
                + "[12:00:11] MARKER-window-end\n",
                encoding="utf-8",
            )

            result = summarize(output)

            self.assertEqual(1, result.returncode, result.stdout + result.stderr)
            self.assertIn("OUTSIDE: drifted 0.20 m", result.stdout)

    def test_held_hull_vertical_anchor_drift_is_outside_tolerance(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            (output / "run-1.state").write_text("T_COMMAND=1\nT_BUILT=2\n", encoding="utf-8")
            samples = []
            for second, y in ((0, 0.00), (4, 0.30), (8, 0.30)):
                samples.extend((
                    f"[12:00:{second:02d}] 7 body: static=true sleeping=false",
                    f"[12:00:{second:02d}] 9 pose: at (0.00, {y:.2f}, 0.00) heading 0.0 "
                    "pitch +0.00 roll +0.00 deg (up.y 1.00) | v (0.00, 0.00, 0.00) m/s "
                    "| omega ship (pitch 0.00, yaw 0.00, roll 0.00) rad/s",
                ))
            (output / "run-1.log").write_text(
                "USS Tempest held level on her drydock clamps\n" + "\n".join(samples) + "\n",
                encoding="utf-8",
            )
            result = summarize(output)

            self.assertEqual(1, result.returncode, result.stdout + result.stderr)
            self.assertIn("OUTSIDE: drifted 0.30 m", result.stdout)


if __name__ == "__main__":
    unittest.main()
