"""Acceptance tests for the full-hull collision range and its evidence."""
from pathlib import Path
import runpy
import unittest

driver = runpy.run_path(str(Path(__file__).with_name("collision-range-drive.py")))


class QualificationTest(unittest.TestCase):
    def test_full_hulls_use_real_game_speeds(self):
        for hull in ("endeavour", "strake", "tempest", "cosco"):
            for speed in (2, 5, 10, 30, 50, 100, 200, 300):
                self.assertIn(f"qualify-belly-{hull}-{speed}", driver["QUALIFICATION_CASES"])
                if hull != "cosco":
                    for mode in ("direct", "overhead", "glance", "rotate"):
                        self.assertIn(f"qualify-{mode}-{hull}-{speed}", driver["QUALIFICATION_CASES"])
        self.assertIn("qualify-intercept-tempest-100", driver["QUALIFICATION_CASES"])

    def test_free_fall_finishes_at_requested_speed_in_ideal_gravity(self):
        for speed in (2, 5, 10, 30, 100, 300):
            height, velocity = driver["drop_approach"](speed)
            self.assertTrue(0 < height <= 20)
            self.assertLessEqual(velocity, 0)
            self.assertAlmostEqual(speed ** 2, velocity ** 2 + 2 * 9.81 * height)

    def test_impact_direction_is_measured_in_both_frames(self):
        for mode, normal, local in (("belly", 1, {"y": 1}), ("overhead", -1, {"y": -1}),
                                    ("nose", 1, {"z": -1}), ("tail", 1, {"z": 1})):
            hit = {"worldNormal": {"y": normal}, "bodyA": {"modelNormal": local}}
            self.assertTrue(driver["vertical_contact"](mode, hit))
            self.assertFalse(driver["vertical_contact"](mode, dict(hit, worldNormal={"y": -normal})))
            other = {k: -v for k, v in local.items()}
            self.assertFalse(driver["vertical_contact"](mode, dict(hit, bodyA={"modelNormal": other})))

    def test_unpaid_slip_or_single_scrape_does_not_qualify_tearing(self):
        def scrape(tick, x, episode="ce-1-1"):
            return dict(type="crush", ship=1, episode=episode, tick=tick, spent=500, scrape=True,
                        destroyed=[dict(x=x, y=2, z=4)])
        first = scrape(15, 0)
        trail = driver["scrape_trail"]
        self.assertFalse(trail([dict(first, scrape=False)]))
        self.assertFalse(trail([first, scrape(15, 1)]))
        self.assertFalse(trail([first, scrape(16, 0)]))
        self.assertFalse(trail([first, scrape(16, 1, "ce-1-2")]))
        self.assertFalse(trail([first, dict(scrape(16, 1), ship=2)]))
        self.assertTrue(trail([first, scrape(16, 1)]))

    def test_traces_must_prove_settlement(self):
        ledger = dict(generated=100, pending=0, reserved=0, consumed=80, released={"resisted": 20})
        settled = driver["qualification_settled"]
        self.assertTrue(settled(ledger, 80))
        self.assertFalse(settled(ledger, 79))
        self.assertFalse(settled(dict(ledger, pending=1), 80))
        self.assertFalse(settled(dict(ledger, released={"refused": 20}), 80))
        self.assertFalse(settled(dict(ledger, generated=101), 80))

    def test_pitch_drops_start_above_the_pad_and_rotate_freely(self):
        for mode, sign in (("nose", 1), ("tail", -1)):
            cmd = driver["pitch_launch"]("5", (1, 180, 120), mode, 100, 24, 100)
            words = cmd.split()
            self.assertEqual(["ram", "5", "1", "100", "120", "100", "offset", "0"], words[:8])
            self.assertEqual(["0", "spin", str(float(words[11])), "0", "0"], words[9:])
            t = (180 + float(words[8]) - 100 - 24) / 100
            self.assertGreater(t, 0)
            self.assertAlmostEqual(t * float(words[11]), sign * 1.5707963267948966, places=5)

    def test_capital_server_heap_only_for_capital_runs(self):
        heap = driver["range_heap"]
        self.assertEqual([], heap(["drop", "speed300"]))
        self.assertEqual([], heap(["qualify-direct-strake-100"]))
        self.assertEqual(["-Dvoidcraft.runHeap=6G"], heap(["qualify-belly-cosco-100"]))
        self.assertEqual(["-Dvoidcraft.runHeap=6G"], heap(["qualify-direct-tempest-100"]))

    def test_reconnect_checks_repair_causes_and_prejoin_digest(self):
        import hashlib
        root = Path(__file__).resolve().parents[1]
        explain = runpy.run_path(str(root / "verification/progressive-collisions/reconnect.py"))["explain"]
        blocks = ["1,1,1=Block{voidcraft:hull_plating}", "1,1,2=Block{voidcraft:breach_field}[phase=stable]"]
        digest = hashlib.sha256(("\n".join(blocks) + "\n").encode()).hexdigest()[:16]
        after = dict(blocks=2, digest=digest)
        damage = {cell: ("voidcraft:hull_plating", "collision:ce-1-1:1") for cell in ("1,1,1", "1,1,2", "1,1,3")}
        tasks = [f"TASK {cell} collision:ce-1-1:1" for cell in ("1,1,2", "1,1,3")]
        result = explain(blocks + tasks, damage, dict(blocks=1), after, digest)
        self.assertEqual((1, 1, 2), (result["breachFields"], result["air"], result["pendingRepairs"]))
        self.assertEqual({"1,1,1": "voidcraft:hull_plating"}, result["restored"])
        with self.assertRaises(ValueError):
            explain(blocks + tasks, damage, dict(blocks=1), after, "different")
        with self.assertRaises(ValueError):
            explain(blocks + tasks[:-1], damage, dict(blocks=1), after, digest)
        with self.assertRaises(ValueError):
            explain(blocks + tasks, damage, dict(blocks=2), after, digest)

    def test_partial_census_is_not_a_whole_ship_count(self):
        check = driver["valid_census"]
        self.assertTrue(check(dict(fullCensus=False, count=-1, digest="", regionCells=729, regionDigest="a")))
        self.assertFalse(check(dict(fullCensus=False, count=250, digest="a", regionCells=729, regionDigest="a")))
        self.assertFalse(check(dict(fullCensus=True, count=-1, digest="", regionCells=729, regionDigest="a")))
