"""Negative controls for the stationary bridge witness."""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


def flight(return_ship="ship#1", sideways_at=None, omit_lane=False, abort="accepted"):
    lines = []
    for request, ship, end in [(1, "ship#1", "ARRIVE"), (2, return_ship, "DROPOUT")]:
        for into in ["corridor", "lane"]:
            if request == 2 and into == "lane":
                command_ship = "ship#8" if abort == "other" else ship
                answer = "BUSY" if abort == "refused" else "NONE"
                command = f"WARP-COMMAND ship={command_ship} intent=ABORT actor=HELM state=TRANSIT answer={answer}"
                if abort == "early":
                    lines.append(command)
                lines.append(f"WARP-DEPART ship={ship} request=2")
                if abort not in ("early", "missing", "late"):
                    lines.append(command)
            if omit_lane and request == 2 and into == "lane":
                continue
            lines.append(f"WARP-MOVE ship={ship} request={request} into={into} "
                         "velocity=WorldVector[x=0.0, y=0.0, z=0.0] riders=1")
        lines.append(f"WARP-{end} ship={ship} request={request}")
        if request == 2 and abort == "late":
            lines.append(command)
    for label in ("sol", "arrival", "dropout"):
        for at in (1, 5, 15):
            x = -5 if label == "arrival" and at == sideways_at else 5
            lines.extend([f"MEASURE {label} {at}",
                          f"WarpWitness has the following entity data: [{x}d, 2d, 0d]",
                          "9 pose: at (0, 0, 0)", f"MEASURED {label} {at}"])
    return "\n".join(lines)


class CrewJudgeTest(unittest.TestCase):
    def judge(self, **options):
        with tempfile.TemporaryDirectory() as directory:
            server = Path(directory) / "server.log"
            client = Path(directory) / "client.log"
            server.write_text(flight(**options), encoding="utf-8")
            client.write_text("VISUALS-WITNESS JOINED", encoding="utf-8")
            return subprocess.run([sys.executable, "-I", str(Path(__file__).with_name("judge.py")), server, client],
                                  text=True, capture_output=True, check=False)

    def test_stationary_bridge(self):
        result = self.judge()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_cannot_change_hulls_between_jumps(self):
        result = self.judge(return_ship="ship#2")
        self.assertEqual(result.returncode, 1)
        self.assertIn("FAIL both jumps", result.stdout)

    def test_same_radius_on_the_wrong_side_is_drift(self):
        for at in (5, 15):
            with self.subTest(at=at):
                result = self.judge(sideways_at=at)
                self.assertEqual(result.returncode, 1)
                self.assertIn("FAIL arrival", result.stdout)

    def test_a_hazard_dropout_cannot_stand_in_for_an_accepted_abort(self):
        for abort in ("missing", "early", "late", "refused", "other"):
            with self.subTest(abort=abort):
                result = self.judge(abort=abort)
                self.assertEqual(result.returncode, 1, result.stdout)
                self.assertIn("FAIL she dropped out on ABORT", result.stdout)

    def test_no_skip_of_the_second_lane_move(self):
        result = self.judge(omit_lane=True)
        self.assertEqual(result.returncode, 1)
        self.assertIn("FAIL request 2", result.stdout)


if __name__ == "__main__":
    unittest.main()
