"""Regression checks for the dedicated-server capital rest-pose log summarizer."""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


SUMMARY = Path(__file__).with_name("capital-rest-pose-summary.py")


class CapitalRestPoseSummaryTest(unittest.TestCase):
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
            result = subprocess.run(
                (sys.executable, str(SUMMARY), str(output), "tempest", "1", "4G", "8", "4",
                 "0", "0", "on", "up", "1.0", "0.1", "0.05", "60"),
                capture_output=True,
                text=True,
                check=False,
            )

            self.assertEqual(1, result.returncode, result.stdout + result.stderr)
            self.assertIn("OUTSIDE: drifted 0.30 m", result.stdout)


if __name__ == "__main__":
    unittest.main()
