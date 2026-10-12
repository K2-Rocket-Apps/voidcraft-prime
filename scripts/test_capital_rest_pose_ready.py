"""The rest-pose window starts only after the physics snapshot catches up."""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


READY = Path(__file__).with_name("capital-rest-pose-ready.py")


def probe(number, published, consumed, x, y, z, static="true"):
    return (
        f"5 published:v{published}:tick=100\n"
        f"6 physics consumed: engineShip=3 frame=v{consumed} applied=true\n"
        f"7 body: static={static} sleeping=false\n"
        f"9 pose: at ({x:.2f}, {y:.2f}, {z:.2f}) heading 0.0 "
        "pitch +0.00 roll +0.00 deg\n"
        f"MARKER-physics-probe-{number}\n"
    )


def readiness(log, number):
    return subprocess.run((sys.executable, str(READY), str(log), str(number)),
                          capture_output=True, text=True, check=False)


class CapitalRestPoseReadyTest(unittest.TestCase):
    def test_two_caught_up_stable_static_probes_are_required(self):
        with tempfile.TemporaryDirectory() as directory:
            log = Path(directory) / "run.log"
            log.write_text(
                probe(1, 600, 27, -0.54, -15.47, 183.49)
                + probe(2, 620, 620, -0.10, -7.79, 192.99), encoding="utf-8"
            )
            waiting = readiness(log, 2)
            self.assertEqual(1, waiting.returncode, waiting.stdout + waiting.stderr)

            log.write_text(log.read_text() + probe(3, 640, 640, -0.10, -7.79, 192.99),
                           encoding="utf-8")
            ready = readiness(log, 3)
            self.assertEqual(0, ready.returncode, ready.stdout + ready.stderr)

    def test_caught_up_frames_with_pose_jump_are_not_ready(self):
        with tempfile.TemporaryDirectory() as directory:
            log = Path(directory) / "run.log"
            log.write_text(
                probe(1, 600, 600, -0.10, -12.00, 192.99)
                + probe(2, 620, 620, -0.10, -7.79, 192.99), encoding="utf-8"
            )
            result = readiness(log, 2)
            self.assertEqual(1, result.returncode, result.stdout + result.stderr)


if __name__ == "__main__":
    unittest.main()
