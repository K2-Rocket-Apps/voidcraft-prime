import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


SCRIPT = Path(__file__).with_name("solo-skirmish-network-report.py")


class NetworkReportTest(unittest.TestCase):
    def run_report(self, content):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "server.log"
            lines = []
            for line in content.splitlines():
                if line.startswith("SKIRMISH-NET"):
                    clock = "12:00:02" if "window=end" in line else "12:00:00"
                    line = f"[{clock}] [Server thread/INFO] (voidcraft/skirmish-network-probe) " + line
                elif line.endswith(" joined the game"):
                    line = "[12:00:00] [Server thread/INFO] (Minecraft) " + line
                lines.append(line)
            path.write_text("\n".join(lines) + "\n", encoding="utf-8")
            return subprocess.run(
                [sys.executable, str(SCRIPT), str(path), "--observer", "pilot-a",
                 "--start-tick", "10", "--end-tick", "14", "--seconds", "2"],
                text=True, capture_output=True, check=False,
            )

    def test_reports_only_observer_voidcraft_payloads_with_empty_ticks(self):
        result = self.run_report(
            "SKIRMISH-NET-PROBE-ACTIVE\n"
            "pilot-a joined the game\n"
            "SKIRMISH-NET-MARKER window=begin tick=10\n"
            "SKIRMISH-NET tick=10 observer=pilot-a channel=voidcraft:one bytes=1024\n"
            "SKIRMISH-NET tick=10 observer=pilot-a channel=voidcraft:two bytes=512\n"
            "SKIRMISH-NET tick=12 observer=pilot-a channel=voidcraft:one bytes=512\n"
            "SKIRMISH-NET tick=11 observer=pilot-b channel=voidcraft:one bytes=9000\n"
            "SKIRMISH-NET tick=11 observer=pilot-a channel=other:one bytes=9000\n"
            "SKIRMISH-NET tick=14 observer=pilot-a channel=voidcraft:one bytes=9000\n"
            "SKIRMISH-NET-MARKER window=end tick=14\n"
        )
        self.assertEqual(result.returncode, 0, result.stderr)
        report = json.loads(result.stdout)
        self.assertEqual(report["total_payload_bytes"], 2048)
        self.assertEqual(report["mean_kib_per_second"], 1.0)
        self.assertEqual(report["max_tick_bytes"], 1536)
        self.assertEqual(report["ticks"], 4)

    def test_rejects_missing_probe_marker(self):
        result = self.run_report("SKIRMISH-NET tick=10 observer=pilot-a channel=voidcraft:a bytes=1\n")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("probe", result.stderr.lower())

    def test_rejects_wrong_observer_instead_of_reporting_zero(self):
        result = self.run_report(
            "SKIRMISH-NET-PROBE-ACTIVE\n"
            "SKIRMISH-NET tick=10 observer=pilot-b channel=voidcraft:a bytes=10\n"
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("observer", result.stderr.lower())

    def test_rejects_untrusted_chat_messages_that_look_like_probe_events(self):
        result = self.run_report(
            "[Server thread/INFO] (Minecraft) <attacker> SKIRMISH-NET-PROBE-ACTIVE\n"
            "[Server thread/INFO] (Minecraft) <attacker> SKIRMISH-NET tick=10 "
            "observer=pilot-a channel=voidcraft:a bytes=9000\n"
        )
        self.assertNotEqual(result.returncode, 0)

    def test_reports_p95_per_wall_second_including_quiet_seconds(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "server.log"
            path.write_text(
                "[23:59:59] [Server thread/INFO] (voidcraft/skirmish-network-probe) SKIRMISH-NET-PROBE-ACTIVE\n"
                "[23:59:59] [Server thread/INFO] (Minecraft) pilot-a joined the game\n"
                "[23:59:59] [Server thread/INFO] (voidcraft/skirmish-network-probe) SKIRMISH-NET-MARKER window=begin tick=10\n"
                "[23:59:59] [Server thread/INFO] (voidcraft/skirmish-network-probe) SKIRMISH-NET tick=10 observer=pilot-a channel=voidcraft:a bytes=1024\n"
                "[00:00:01] [Server thread/INFO] (voidcraft/skirmish-network-probe) SKIRMISH-NET tick=12 observer=pilot-a channel=voidcraft:a bytes=2048\n"
                "[00:00:02] [Server thread/INFO] (voidcraft/skirmish-network-probe) SKIRMISH-NET-MARKER window=end tick=14\n",
                encoding="utf-8",
            )
            result = subprocess.run(
                [sys.executable, str(SCRIPT), str(path), "--observer", "pilot-a",
                 "--start-tick", "10", "--end-tick", "14", "--seconds", "3",
                 "--start-clock", "23:59:59"], text=True, capture_output=True, check=False,
            )
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertEqual(json.loads(result.stdout)["p95_kib_per_second"], 2.0)

    def test_rejects_unknown_observer(self):
        result = self.run_report(
            "SKIRMISH-NET-PROBE-ACTIVE\nSKIRMISH-NET-MARKER window=begin tick=10\n"
            "pilot-b joined the game\nSKIRMISH-NET tick=11 observer=pilot-b channel=voidcraft:a bytes=1\n"
            "SKIRMISH-NET-MARKER window=end tick=14\n"
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("observer", result.stderr.lower())

    def test_rejects_a_log_that_does_not_reach_the_end_tick(self):
        result = self.run_report(
            "SKIRMISH-NET-PROBE-ACTIVE\nSKIRMISH-NET-MARKER window=begin tick=10\n"
            "pilot-a joined the game\nSKIRMISH-NET tick=11 observer=pilot-a channel=voidcraft:a bytes=1\n"
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("marker", result.stderr.lower())

    def test_rejects_forged_probe_messages_in_chat(self):
        result = self.run_report(
            "[12:00:00] [Server thread/INFO] (Minecraft) <attacker> SKIRMISH-NET-PROBE-ACTIVE\n"
            "[12:00:00] [Server thread/INFO] (Minecraft) <attacker> SKIRMISH-NET-MARKER window=begin tick=9\n"
            "pilot-a joined the game\n"
            "[12:00:00] [Server thread/INFO] (Minecraft) <attacker> SKIRMISH-NET tick=10 observer=pilot-a channel=voidcraft:a bytes=1\n"
            "[12:00:00] [Server thread/INFO] (Minecraft) <attacker> SKIRMISH-NET-MARKER window=end tick=14\n"
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("probe", result.stderr.lower())

    def test_rejects_huge_tick_interval_before_allocating(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "server.log"
            path.write_text("", encoding="utf-8")
            result = subprocess.run(
                [sys.executable, str(SCRIPT), str(path), "--observer", "pilot-a", "--start-tick", "0",
                 "--end-tick", "1000001", "--seconds", "2"],
                text=True, capture_output=True, check=False, timeout=5,
            )
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("tick span exceeds", result.stderr.lower())

    def test_rejects_join_during_a_steady_window(self):
        result = self.run_report(
            "SKIRMISH-NET-PROBE-ACTIVE\nSKIRMISH-NET-MARKER window=begin tick=10\n"
            "pilot-a joined the game\nSKIRMISH-NET tick=11 observer=pilot-a channel=voidcraft:a bytes=1\n"
            "SKIRMISH-NET-MARKER window=end tick=14\n"
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("connected", result.stderr.lower())

    def test_rejects_disconnect_and_rejoin_during_a_window(self):
        result = self.run_report(
            "SKIRMISH-NET-PROBE-ACTIVE\npilot-a joined the game\n"
            "SKIRMISH-NET-MARKER window=begin tick=10\n"
            "SKIRMISH-NET tick=11 observer=pilot-a channel=voidcraft:a bytes=1\n"
            "[12:00:01] [Server thread/INFO] (Minecraft) pilot-a lost connection: disconnected\n"
            "pilot-a joined the game\nSKIRMISH-NET-MARKER window=end tick=14\n"
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("disconnect", result.stderr.lower())

    def test_join_window_allows_the_observer_to_join_after_its_start(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "server.log"
            path.write_text(
                "[00:00:00] [Server thread/INFO] (voidcraft/skirmish-network-probe) SKIRMISH-NET-PROBE-ACTIVE\n"
                "[00:00:00] [Server thread/INFO] (voidcraft/skirmish-network-probe) SKIRMISH-NET-MARKER window=before tick=9\n"
                "[00:00:01] [Server thread/INFO] (voidcraft/skirmish-network-probe) SKIRMISH-NET tick=10 observer=pilot-a channel=voidcraft:a bytes=1\n"
                "[00:00:01] [Server thread/INFO] (Minecraft) pilot-a joined the game\n"
                "[00:00:03] [Server thread/INFO] (voidcraft/skirmish-network-probe) SKIRMISH-NET-MARKER window=end tick=14\n",
                encoding="utf-8",
            )
            cmd = [sys.executable, str(SCRIPT), str(path), "--observer", "pilot-a", "--start-tick", "10",
                   "--end-tick", "14", "--seconds", "2", "--include-join"]
            result = subprocess.run(cmd, text=True, capture_output=True, check=False)
            self.assertEqual(result.returncode, 0, result.stderr)

    def test_rejects_a_probe_overflow(self):
        result = self.run_report(
            "SKIRMISH-NET-PROBE-ACTIVE\npilot-a joined the game\n"
            "SKIRMISH-NET-MARKER window=begin tick=10\n"
            "SKIRMISH-NET tick=11 observer=pilot-a channel=voidcraft:a bytes=1\n"
            "SKIRMISH-NET-PROBE-OVERFLOW\nSKIRMISH-NET-MARKER window=end tick=14\n"
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("overflow", result.stderr.lower())

    def test_rejects_a_duration_that_disagrees_with_markers(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "server.log"
            path.write_text(
                "[00:00:00] [Server thread/INFO] (voidcraft/skirmish-network-probe) SKIRMISH-NET-PROBE-ACTIVE\n"
                "[00:00:00] [Server thread/INFO] (Minecraft) pilot-a joined the game\n"
                "[00:00:00] [Server thread/INFO] (voidcraft/skirmish-network-probe) SKIRMISH-NET-MARKER window=begin tick=10\n"
                "[00:00:00] [Server thread/INFO] (voidcraft/skirmish-network-probe) SKIRMISH-NET tick=10 observer=pilot-a channel=voidcraft:a bytes=1\n"
                "[00:00:02] [Server thread/INFO] (voidcraft/skirmish-network-probe) SKIRMISH-NET-MARKER window=end tick=14\n",
                encoding="utf-8",
            )
            cmd = [sys.executable, str(SCRIPT), str(path), "--observer", "pilot-a", "--start-tick", "10",
                   "--end-tick", "14", "--seconds", "200"]
            result = subprocess.run(cmd, text=True, capture_output=True, check=False)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("duration", result.stderr.lower())


if __name__ == "__main__":
    unittest.main()
