import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


SCRIPT = Path(__file__).with_name("solo-skirmish-gc-correlation.py")


class CorrelationTest(unittest.TestCase):
    def test_finds_overlapping_g1_pauses_and_preserves_nonmatches(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            server = root / "server.log"
            gc = root / "gc.log"
            server.write_text(
                "[00:00:01] [Server thread/INFO] (voidcraft/skirmish-network-probe) "
                "SKIRMISH-SLOW-TICK-PROBE-ACTIVE\n"
                "[00:00:02] [Server thread/WARN] (voidcraft/skirmish-network-probe) "
                "SKIRMISH-SLOW-TICK tick=10 start_ms=1735689601000 end_ms=1735689602200 duration_ms=1200.0\n"
                "[00:00:04] [Server thread/WARN] (voidcraft/skirmish-network-probe) "
                "SKIRMISH-SLOW-TICK tick=11 start_ms=1735689603000 end_ms=1735689604200 duration_ms=1200.0\n"
                "[00:00:05] [Server thread/INFO] (voidcraft/combat-tick-probe) "
                "COMBATTICK whole-run ticks=20 meanms=1 p50ms=1 p95ms=1 p99ms=1 maxms=1200 over1000ms=2\n",
                encoding="utf-8",
            )
            gc.write_text(
                "[2025-01-01T00:00:00.000+0000][0s] Using G1\n"
                "[2025-01-01T00:00:01.700+0000][1.7s] GC(1) Pause Young (Normal) 1M->1M(2M) 200.0ms\n"
                "[2025-01-01T00:00:02.800+0000][2.8s] GC(2) Pause Young (Normal) 1M->1M(2M) 50.0ms\n"
                "[2025-01-01T00:00:02.800+0000][2.8s] GC(2) Pause Cleanup 1M->1M(2M) 0.018ms\n"
                "[2025-01-01T00:00:05.000+0000][5s] Heap exit\n",
                encoding="utf-8",
            )
            result = subprocess.run([sys.executable, str(SCRIPT), str(server), str(gc)],
                                    capture_output=True, text=True, check=False)
            self.assertEqual(result.returncode, 0, result.stderr)
            report = json.loads(result.stdout)
            self.assertEqual(len(report["slow_ticks"]), 2)
            self.assertEqual(report["slow_ticks"][0]["overlapping_gc_ids"], [1])
            self.assertEqual(report["slow_ticks"][1]["overlapping_gc_ids"], [])

    def test_rejects_a_log_without_the_slow_tick_probe(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            server, gc = root / "server.log", root / "gc.log"
            server.write_text("", encoding="utf-8")
            gc.write_text("", encoding="utf-8")
            result = subprocess.run([sys.executable, str(SCRIPT), str(server), str(gc)],
                                    capture_output=True, text=True, check=False)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("probe", result.stderr.lower())

    def test_rejects_overflow_instead_of_reporting_incomplete_evidence(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            server, gc = root / "server.log", root / "gc.log"
            server.write_text(
                "[00:00:01] [Server thread/INFO] (voidcraft/skirmish-network-probe) "
                "SKIRMISH-SLOW-TICK-PROBE-ACTIVE\n"
                "[00:00:02] [Server thread/ERROR] (voidcraft/skirmish-network-probe) "
                "SKIRMISH-SLOW-TICK-PROBE-OVERFLOW\n", encoding="utf-8")
            gc.write_text("", encoding="utf-8")
            result = subprocess.run([sys.executable, str(SCRIPT), str(server), str(gc)],
                                    capture_output=True, text=True, check=False)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("overflow", result.stderr.lower())

    def test_rejects_slow_tick_count_mismatch(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            server, gc = root / "server.log", root / "gc.log"
            server.write_text(
                "[00:00:01] [Server thread/INFO] (voidcraft/skirmish-network-probe) "
                "SKIRMISH-SLOW-TICK-PROBE-ACTIVE\n"
                "[00:00:05] [Server thread/INFO] (voidcraft/combat-tick-probe) "
                "COMBATTICK whole-run ticks=20 meanms=1 p50ms=1 p95ms=1 p99ms=1 maxms=1200 over1000ms=1\n",
                encoding="utf-8")
            gc.write_text("[2025-01-01T00:00:01.700+0000][1.7s] Using G1\n"
                          "[2025-01-01T00:00:01.700+0000][1.7s] GC(1) Pause Young 1M->1M(2M) 200.0ms\n",
                          encoding="utf-8")
            result = subprocess.run([sys.executable, str(SCRIPT), str(server), str(gc)],
                                    capture_output=True, text=True, check=False)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("count", result.stderr.lower())

    def test_rejects_a_gc_log_that_does_not_cover_a_slow_tick(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            server, gc = root / "server.log", root / "gc.log"
            server.write_text(
                "[00:00:01] [Server thread/INFO] (voidcraft/skirmish-network-probe) SKIRMISH-SLOW-TICK-PROBE-ACTIVE\n"
                "[00:00:02] [Server thread/WARN] (voidcraft/skirmish-network-probe) "
                "SKIRMISH-SLOW-TICK tick=10 start_ms=1735689601000 end_ms=1735689602200 duration_ms=1200.0\n"
                "[00:00:05] [Server thread/INFO] (voidcraft/combat-tick-probe) "
                "COMBATTICK whole-run ticks=20 meanms=1 p50ms=1 p95ms=1 p99ms=1 maxms=1200 over1000ms=1\n",
                encoding="utf-8")
            gc.write_text("[2025-01-01T00:00:01.700+0000][1.7s] Using G1\n"
                          "[2025-01-01T00:00:01.700+0000][1.7s] GC(1) Pause Young 1M->1M(2M) 200.0ms\n",
                          encoding="utf-8")
            result = subprocess.run([sys.executable, str(SCRIPT), str(server), str(gc)],
                                    capture_output=True, text=True, check=False)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("cover", result.stderr.lower())

    def test_rejects_unreliable_wall_clock_duration(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            server, gc = root / "server.log", root / "gc.log"
            server.write_text(
                "[00:00:01] [Server thread/INFO] (voidcraft/skirmish-network-probe) SKIRMISH-SLOW-TICK-PROBE-ACTIVE\n"
                "[00:00:02] [Server thread/WARN] (voidcraft/skirmish-network-probe) "
                "SKIRMISH-SLOW-TICK tick=10 start_ms=1735689601000 end_ms=1735689601001 duration_ms=1200.0\n"
                "[00:00:05] [Server thread/INFO] (voidcraft/combat-tick-probe) "
                "COMBATTICK whole-run ticks=20 meanms=1 p50ms=1 p95ms=1 p99ms=1 maxms=1200 over1000ms=1\n",
                encoding="utf-8")
            gc.write_text("[2025-01-01T00:00:01.700+0000][1.7s] GC(1) Pause Young 1M->1M(2M) 200.0ms\n",
                          encoding="utf-8")
            result = subprocess.run([sys.executable, str(SCRIPT), str(server), str(gc)],
                                    capture_output=True, text=True, check=False)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("clock", result.stderr.lower())

    def test_rejects_duplicate_tick_records(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            server, gc = root / "server.log", root / "gc.log"
            slow = ("[00:00:02] [Server thread/WARN] (voidcraft/skirmish-network-probe) "
                    "SKIRMISH-SLOW-TICK tick=10 start_ms=1735689601000 end_ms=1735689602200 duration_ms=1200.0\n")
            server.write_text(
                "[00:00:01] [Server thread/INFO] (voidcraft/skirmish-network-probe) SKIRMISH-SLOW-TICK-PROBE-ACTIVE\n"
                + slow + slow + "[00:00:05] [Server thread/INFO] (voidcraft/combat-tick-probe) "
                "COMBATTICK whole-run ticks=20 meanms=1 p50ms=1 p95ms=1 p99ms=1 maxms=1200 over1000ms=2\n",
                encoding="utf-8")
            gc.write_text("[2025-01-01T00:00:01.700+0000][1.7s] GC(1) Pause Young 1M->1M(2M) 200.0ms\n",
                          encoding="utf-8")
            result = subprocess.run([sys.executable, str(SCRIPT), str(server), str(gc)],
                                    capture_output=True, text=True, check=False)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("duplicate", result.stderr.lower())

    def test_accepts_a_covered_g1_log_with_no_collections(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            server, gc = root / "server.log", root / "gc.log"
            server.write_text(
                "[00:00:01] [Server thread/INFO] (voidcraft/skirmish-network-probe) SKIRMISH-SLOW-TICK-PROBE-ACTIVE\n"
                "[00:00:02] [Server thread/WARN] (voidcraft/skirmish-network-probe) "
                "SKIRMISH-SLOW-TICK tick=10 start_ms=1735689601000 end_ms=1735689602200 duration_ms=1200.0\n"
                "[00:00:05] [Server thread/INFO] (voidcraft/combat-tick-probe) "
                "COMBATTICK whole-run ticks=20 meanms=1 p50ms=1 p95ms=1 p99ms=1 maxms=1200 over1000ms=1\n",
                encoding="utf-8")
            gc.write_text("[2025-01-01T00:00:00.000+0000][0s] Using G1\n"
                          "[2025-01-01T00:00:05.000+0000][5s] Heap exit\n", encoding="utf-8")
            result = subprocess.run([sys.executable, str(SCRIPT), str(server), str(gc)],
                                    capture_output=True, text=True, check=False)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertEqual(json.loads(result.stdout)["gc_pause_count"], 0)

    def test_rejects_too_many_slow_tick_records(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            server, gc = root / "server.log", root / "gc.log"
            slow = ("[00:00:02] [Server thread/WARN] (voidcraft/skirmish-network-probe) "
                    "SKIRMISH-SLOW-TICK tick=10 start_ms=1735689601000 end_ms=1735689602200 duration_ms=1200.0\n")
            server.write_text(
                "[00:00:01] [Server thread/INFO] (voidcraft/skirmish-network-probe) SKIRMISH-SLOW-TICK-PROBE-ACTIVE\n"
                + slow * 10001, encoding="utf-8")
            gc.write_text("", encoding="utf-8")
            result = subprocess.run([sys.executable, str(SCRIPT), str(server), str(gc)],
                                    capture_output=True, text=True, check=False, timeout=10)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("limit", result.stderr.lower())

    def test_pause_on_tolerance_boundary_is_uncertain(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            server, gc = root / "server.log", root / "gc.log"
            server.write_text(
                "[00:00:01] [Server thread/INFO] (voidcraft/skirmish-network-probe) SKIRMISH-SLOW-TICK-PROBE-ACTIVE\n"
                "[00:00:02] [Server thread/WARN] (voidcraft/skirmish-network-probe) "
                "SKIRMISH-SLOW-TICK tick=10 start_ms=1735689601000 end_ms=1735689602200 duration_ms=1200.0\n"
                "[00:00:05] [Server thread/INFO] (voidcraft/combat-tick-probe) "
                "COMBATTICK whole-run ticks=20 meanms=1 p50ms=1 p95ms=1 p99ms=1 maxms=1200 over1000ms=1\n",
                encoding="utf-8")
            gc.write_text("[2025-01-01T00:00:00.000+0000][0s] Using G1\n"
                          "[2025-01-01T00:00:01.006+0000][1s] GC(1) Pause Young 1M->1M(2M) 106.0ms\n"
                          "[2025-01-01T00:00:05.000+0000][5s] Heap exit\n", encoding="utf-8")
            result = subprocess.run([sys.executable, str(SCRIPT), str(server), str(gc)],
                                    capture_output=True, text=True, check=False)
            self.assertEqual(result.returncode, 0, result.stderr)
            tick = json.loads(result.stdout)["slow_ticks"][0]
            self.assertEqual(tick["overlapping_gc_ids"], [])
            self.assertEqual(tick["boundary_uncertain_gc_ids"], [1])


if __name__ == "__main__":
    unittest.main()
