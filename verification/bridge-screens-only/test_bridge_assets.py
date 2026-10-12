"""Source and geometry contracts for exactly seven physical bridge monitors."""

import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

from scripts.asset_pipeline import _render_all
from scripts.mesh_geometry import validate_mesh


ROOT = Path(__file__).resolve().parents[2]
AUTHOR_PATH = ROOT / "art/bridge-kit/author_bridge.py"
SPEC = importlib.util.spec_from_file_location("monitor_author", AUTHOR_PATH)
AUTHOR = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(AUTHOR)
ROLES = ("helm_console", "engineering_console", "tactical_console", "science_console",
         "captain_console", "damage_control_console", "viewscreen_console")


class BridgeScreensAssetTest(unittest.TestCase):
    def test_author_reproduces_only_the_seven_committed_monitors(self):
        self.assertEqual(set(ROLES), set(AUTHOR.STATIONS))
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            for role in ROLES:
                AUTHOR.author(role, output)
            self.assertEqual(set(ROLES), {path.name for path in output.iterdir()})
            for role in ROLES:
                expected = ROOT / "art/blockbench" / role
                self.assertEqual({path.name for path in expected.iterdir()},
                                 {path.name for path in (output / role).iterdir()})
                for source in expected.iterdir():
                    self.assertEqual(source.read_bytes(), (output / role / source.name).read_bytes())

    def test_all_faces_are_closed_bounded_and_have_complete_alert_states(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            for role in ROLES:
                AUTHOR.author(role, output)
            files = _render_all(output)
        signatures = set()
        for role in ROLES:
            manifest = json.loads((ROOT / "art/blockbench" / role / "asset.json").read_text())
            states = json.loads(files[f"blockstates/{role}.json"])["variants"]
            self.assertEqual(16, len(states), role)
            self.assertEqual({f"alert_level={level},facing={facing}"
                              for level in range(4)
                              for facing in ("north", "east", "south", "west")}, set(states), role)
            self.assertEqual(4, len({state["model"] for state in states.values()}), role)
            for suffix in ("", "_alert_1", "_alert_2", "_alert_3"):
                mesh = json.loads(files[f"models/block/{role}{suffix}.json"])["voidcraft_mesh_v1"]
                self.assertLessEqual(len(mesh["faces"]), manifest["quad_budget"])
                validate_mesh(mesh["vertices"], [face["vertices"] for face in mesh["faces"]],
                              manifest["quad_budget"])
                self.assertTrue(all(0 <= coordinate <= 16
                                    for vertex in mesh["vertices"] for coordinate in vertex))
            base = json.loads(files[f"models/block/{role}.json"])["voidcraft_mesh_v1"]
            signatures.add((tuple(tuple(vertex) for vertex in base["vertices"]),
                            tuple(tuple(face["vertices"]) for face in base["faces"])))
            glass = [[base["vertices"][index] for index in face["vertices"]]
                     for face in base["faces"]
                     if all(base["vertices"][index][2] == 6 for index in face["vertices"])]
            self.assertTrue(any(max(vertex[0] for vertex in face) - min(vertex[0] for vertex in face)
                                >= 13.5 and max(vertex[1] for vertex in face)
                                - min(vertex[1] for vertex in face) >= 10 for face in glass), role)
        self.assertEqual(len(ROLES), len(signatures))


if __name__ == "__main__":
    unittest.main()
