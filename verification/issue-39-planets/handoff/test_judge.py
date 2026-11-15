"""Seeded failures for the real-client handoff evidence judge; fixtures are synthetic, not evidence."""
import copy
import importlib.util
from pathlib import Path
import unittest
from PIL import Image

ROOT = Path(__file__).resolve().parents[3]
PATH = ROOT / "scripts/planet-handoff-judge.py"
judge = None
if PATH.exists():
    spec = importlib.util.spec_from_file_location("handoff_judge", PATH)
    judge = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(judge)


def fixture():
    server = [{"event": "scenario", "clients": ["A", "B"], "engine_id": 7}]
    clients = {"A": [], "B": []}
    for crossing, source, destination in (("outbound", "minecraft:overworld", "voidcraft:space"),
                                           ("return", "voidcraft:space", "minecraft:overworld")):
        server.append({"event": "result", "crossing": crossing, "engine_id": 7,
                       "dimension": destination, "hulls": 1, "cargo": 13, "source_cargo": 0,
                       "hull_blocks": 50, "source_blocks": 0})
        server.append({"event": "engine_call", "crossing": crossing, "velocity_x": 0.25, "static": False})
        server.append({"event": "inject_duplicate", "request": 180 if crossing == "outbound" else 320,
                       "engine_id": 7})
        for name, frames in clients.items():
            for index in range(8):
                frames.append({"event": "frame", "crossing": crossing, "index": index,
                               "nano": index * 33_333_333, "dimension": source if index < 4 else destination,
                               "screen": "game", "engine_id": 7, "hulls": 1,
                               "hull_pixels": 200, "terrain_pixels": 400, "world_ready": True,
                               "camera_yaw": index * 2.0, "image_hash": f"{name}-{crossing}-{index}",
                               "input_sent": index + 1, "input_ack": index, "preview": 2 <= index <= 5,
                               "hull_x": index * 0.1, "native_hulls": 1, "server_yaw": index * 1.5,
                               "all_native_hulls": 1, "hull_blocks": 50, "native_dimension_matches": True})
    for frames in clients.values():
        frames.extend([{"event": "lifecycle", "phase": "resize", "active_before": True,
                        "active_after": True, "width": 800, "height": 450},
                       {"event": "lifecycle", "phase": "reload", "active_before": True, "active_after": False},
                       {"event": "lifecycle", "phase": "disconnect", "active_before": True, "active_after": False}])
        for request in (180, 320):
            frames.append({"event": "duplicate_remove_absent", "request": request, "present": False,
                           "active": True, "current_world": True, "scope_matches": True})
            for reason in ("wrong-source", "stale-request", "wrong-epoch", "wrong-ship"):
                frames.append({"event": "packet_refused", "request": request, "reason": reason,
                               "active_before": True, "active_after": True})
    return server, clients


class HandoffJudgeTest(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(judge, "handoff judge has not been implemented")
        self.server, self.clients = fixture()

    def failures(self):
        return judge.judge(self.server, self.clients)

    def test_complete_synthetic_fixture_exercises_success_path(self):
        self.assertEqual([], self.failures())

    def test_missing_client_cannot_pass(self):
        del self.clients["B"]
        self.assertIn("missing client B", self.failures())

    def test_empty_or_missing_return_frames_cannot_pass(self):
        self.clients["B"] = self.clients["B"][:8]
        self.assertIn("B return: missing frames", self.failures())

    def test_duplicate_native_create_is_a_failure_even_if_cargo_survives(self):
        self.clients["A"].append({"event": "error", "message": "duplicate-create"})
        self.assertIn("A: client error duplicate-create", self.failures())

    def test_loading_screen_cannot_pass(self):
        self.clients["A"][4]["screen"] = "ReceivingLevelScreen"
        self.assertIn("A outbound: loading or interrupted screen", self.failures())

    def test_frozen_capture_cannot_pass_with_fabricated_camera_motion(self):
        for frame in self.clients["A"][:8]:
            frame["image_hash"] = "frozen"
        self.assertIn("A outbound: frozen image", self.failures())

    def test_missing_destination_terrain_fails(self):
        self.clients["B"][5]["terrain_pixels"] = 0
        self.assertIn("B outbound: missing terrain", self.failures())

    def test_wrong_dimension_packet_fails(self):
        self.clients["A"].append({"event": "error", "message": "wrong-dimension-packet"})
        self.assertIn("A: client error wrong-dimension-packet", self.failures())

    def test_acknowledgement_without_rendered_hull_fails(self):
        self.clients["A"][4]["hull_pixels"] = 0
        self.assertIn("A outbound: missing hull", self.failures())

    def test_duplicate_hull_is_not_success(self):
        self.clients["B"][3]["hulls"] = 2
        self.assertIn("B outbound: ship ownership count", self.failures())

    def test_input_must_reach_server(self):
        for frame in self.clients["A"][:8]:
            frame["input_ack"] = 0
        self.assertIn("A outbound: input not acknowledged", self.failures())

    def test_source_inventory_copy_is_failure(self):
        self.server[1]["source_cargo"] = 13
        self.assertIn("outbound: cargo ownership", self.failures())

    def test_missing_server_operation_cannot_pass(self):
        self.server = [e for e in self.server if not (e["event"] == "result" and e["crossing"] == "return")]
        self.assertIn("return: missing server result", self.failures())

    def test_no_actual_destination_frames_cannot_pass(self):
        for frame in self.clients["A"][:8]:
            frame["dimension"] = "minecraft:overworld"
        self.assertIn("A outbound: missing destination scene", self.failures())

    def test_bad_data_is_a_failure_not_a_crash(self):
        self.clients["A"][0] = {"event": "frame", "crossing": "outbound"}
        self.assertIn("A outbound: malformed frame", self.failures())

    def test_preview_must_hand_back_to_real_destination(self):
        for frame in self.clients["A"][:8]:
            frame["preview"] = True
            frame["native_hulls"] = 0
        self.assertIn("A outbound: destination never became native", self.failures())

    def test_heartbeat_ack_is_not_proof_of_game_input(self):
        for frame in self.clients["A"][:8]:
            frame["server_yaw"] = 0
        self.assertIn("A outbound: game input did not reach server", self.failures())

    def test_dark_terrain_is_measured_by_colour_inside_expected_footprint(self):
        image = Image.new("RGB", (40, 40), (12, 26, 5))
        self.assertTrue(hasattr(judge, "footprint_coverage"), "footprint measurement missing")
        self.assertEqual(1.0, judge.footprint_coverage(image, [(0, 0), (40, 0), (40, 40), (0, 40)]))

    def test_partial_terrain_cannot_be_hidden_by_one_visible_corner(self):
        image = Image.new("RGB", (40, 40), (0, 0, 0))
        for x in range(20):
            for y in range(40):
                image.putpixel((x, y), (12, 26, 5))
        self.assertTrue(hasattr(judge, "footprint_coverage"), "footprint measurement missing")
        self.assertAlmostEqual(0.5, judge.footprint_coverage(image, [(0, 0), (40, 0), (40, 40), (0, 40)]))

    def test_background_colour_cannot_substitute_for_expected_hull(self):
        image = Image.new("RGB", (40, 40), (160, 40, 160))
        for x in range(10, 30):
            for y in range(10, 30):
                image.putpixel((x, y), (0, 0, 0))
        self.assertTrue(hasattr(judge, "hull_coverage"), "hull measurement missing")
        self.assertEqual(0.0, judge.hull_coverage(image, (10, 10, 30, 30)))

    def test_acknowledged_but_missing_native_source_is_rejected(self):
        for frame in self.clients["A"][:4]:
            frame["preview"] = True
        self.assertIn("A outbound: missing native source", self.failures())

    def test_native_removal_exception_is_not_a_clean_transfer(self):
        self.assertTrue(hasattr(judge, "log_failures"), "native log gate missing")
        self.assertIn("native ship removal failure", judge.log_failures(
            "java.lang.IllegalArgumentException: Removing ship id:4 failed because it couldn't be found."))

    def test_moving_camera_cannot_hide_a_frozen_hull_preview(self):
        for frame in self.clients["B"][:8]:
            if frame["preview"]:
                frame["hull_x"] = 0
        self.assertIn("B outbound: hull preview not moving", self.failures())

    def test_visual_motion_cannot_substitute_for_a_moving_engine_body(self):
        next(e for e in self.server if e["event"] == "engine_call")["static"] = True
        self.assertIn("outbound: engine body not moving", self.failures())

    def test_cleanup_must_be_exercised_not_just_documented(self):
        self.clients["B"] = [e for e in self.clients["B"] if e.get("phase") != "reload"]
        self.assertIn("B: missing reload lifecycle check", self.failures())

    def test_disconnected_preview_must_be_released(self):
        next(e for e in self.clients["A"] if e.get("phase") == "disconnect")["active_after"] = True
        self.assertIn("A: disconnect retained preview", self.failures())

    def test_native_identity_with_missing_blocks_is_rejected(self):
        self.clients["A"][6]["hull_blocks"] = 49
        self.assertIn("A outbound: incomplete native hull", self.failures())

    def test_hull_in_wrong_native_dimension_is_rejected(self):
        self.clients["B"][6]["native_dimension_matches"] = False
        self.assertIn("B outbound: incomplete native hull", self.failures())

    def test_an_extra_engine_id_is_a_duplicate_even_if_expected_id_exists(self):
        self.clients["A"][3]["all_native_hulls"] = 2
        self.assertIn("A outbound: duplicate native hull", self.failures())

    def test_empty_source_chest_does_not_hide_duplicated_hull_blocks(self):
        self.server[1]["source_blocks"] = 49
        self.assertIn("outbound: hull block ownership", self.failures())

    def test_wrong_dimension_rejection_requires_executed_evidence(self):
        self.clients["A"] = [e for e in self.clients["A"] if e.get("reason") != "wrong-source"]
        self.assertIn("A: missing wrong-source packet check", self.failures())

    def test_stale_packet_must_not_clear_a_valid_active_scene(self):
        next(e for e in self.clients["B"] if e.get("reason") == "stale-request")["active_after"] = False
        self.assertIn("B: stale-request changed active preview", self.failures())

    def test_early_guard_requires_unchanged_files_and_developer_commands_off(self):
        self.assertTrue(hasattr(judge, "guard_failures"), "guard evidence gate missing")
        valid = {"passed": True, "files": {"level.dat": "a" * 64},
                 "developer_commands": False, "exit_code": 1}
        self.assertEqual([], judge.guard_failures(valid))
        for key, value in (("passed", False), ("files", {}), ("developer_commands", True), ("exit_code", 0)):
            broken = dict(valid, **{key: value})
            self.assertTrue(judge.guard_failures(broken), key)

    def test_duplicate_removal_experiment_is_required_in_both_directions(self):
        self.clients["B"] = [e for e in self.clients["B"] if e.get("event") != "duplicate_remove_absent"]
        self.assertIn("B: missing absent-hull duplicate check", self.failures())

    def test_present_hull_removal_must_never_be_suppressed(self):
        next(e for e in self.clients["A"] if e.get("event") == "duplicate_remove_absent")["present"] = True
        self.assertIn("A: unsafe native removal suppression", self.failures())

    def test_client_duplicate_report_requires_server_injection_evidence(self):
        self.server = [e for e in self.server if e.get("event") != "inject_duplicate"]
        self.assertIn("missing native duplicate injection", self.failures())


if __name__ == "__main__":
    unittest.main()
