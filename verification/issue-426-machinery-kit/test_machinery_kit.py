"""The production machinery kit, not a parallel mock gallery, satisfies its contracts."""

import itertools
import json
from pathlib import Path
import unittest

from scripts import asset_pipeline
from scripts.mesh_geometry import validate_mesh


ROOT = Path(__file__).resolve().parents[2]
SOURCES = ROOT / "art" / "blockbench"
RESOURCES = asset_pipeline.OUTPUT
GRADED = (
    "beam_mount", "phaser_array", "launcher_mount", "launcher_magazine", "pointdefense_mount",
    "thruster", "main_engine", "lift_engine", "power_storage", "reactor_core", "shield_emitter",
    "search_array", "survey_array", "jammer_array", "decoy_launcher",
)
PLAIN = ("spinal_mount", "spinal_mount_capital", "power_generator", "power_consumer",
         "power_breaker", "power_conduit")
EXPECTED = tuple(sorted((*PLAIN, *(name + suffix for name, suffix in
                                 itertools.product(GRADED, ("", "_light", "_capital"))))))


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


class MachineryKitTest(unittest.TestCase):
    def test_functional_centerline_reaches_a_centered_aperture(self):
        # These components fire/exhaust on the cell-center axis, not a second visual barrel axis.
        for base in ("pointdefense_mount", "main_engine", "lift_engine", "phaser_array"):
            for suffix in ("", "_light", "_capital"):
                name = base + suffix
                with self.subTest(block=name):
                    model = read(SOURCES / name / (name + ".bbmodel"))
                    if read(SOURCES / name / "asset.json").get("format") == "voidcraft_mesh_v1":
                        element = model["elements"][0]
                        points = list(element["vertices"].values())
                        minimum_z = min(point[2] for point in points)
                        mouth = [point for point in points if point[2] == minimum_z]
                        for axis in (0, 1):
                            self.assertEqual(8, (min(point[axis] for point in mouth)
                                                 + max(point[axis] for point in mouth)) / 2,
                                             "the visual mouth must center on the functional axis")
                        if base != "phaser_array":
                            self.assertNotIn([8, 8, minimum_z], mouth,
                                             "an opaque front cap would cover the recessed center path")
                        else:
                            self.assertLess(max(point[1] for point in mouth)
                                            - min(point[1] for point in mouth), 4)
                            self.assertGreater(max(point[0] for point in mouth)
                                               - min(point[0] for point in mouth), 8)
                        continue
                    on_axis = [element for element in model["elements"]
                               if "north" in element["faces"]
                               and all(element["from"][axis] < 8 < element["to"][axis] for axis in (0, 1))]
                    self.assertTrue(on_axis, "the functional axis passes between visual apertures")
                    front = min(on_axis, key=lambda element: element["from"][2])
                    self.assertEqual([8, 8], [(front["from"][axis] + front["to"][axis]) / 2
                                              for axis in (0, 1)])
                    if base != "phaser_array":
                        self.assertGreater(front["from"][2], 0, "the mouth must open into a recessed throat")
                    else:
                        self.assertEqual(0, front["from"][2])

    def test_every_registered_family_has_editable_operational_variants(self):
        missing = [name for name in EXPECTED if not (SOURCES / name / "asset.json").is_file()]
        self.assertEqual([], missing, "registered machinery is still using interim assets")
        for name in EXPECTED:
            with self.subTest(block=name):
                manifest = read(SOURCES / name / "asset.json")
                self.assertIn(manifest["resolution"], (32, 64))
                self.assertLessEqual(manifest["quad_budget"], 128)
                self.assertEqual("offline", manifest["item_variant"])
                self.assertIn("offline", manifest["variants"])
                self.assertIn("damaged", manifest["variants"])
                self.assertEqual({"active", "offline", "damaged"}, {
                    part.split("=", 1)[1] for selector in manifest["blockstates"]
                    for part in selector.split(",") if part.startswith("condition=")})
                asset_pipeline.verify_asset(SOURCES / name, RESOURCES)

    def test_facing_and_scalar_states_survive_condition_variants(self):
        for name in EXPECTED:
            with self.subTest(block=name):
                path = SOURCES / name / "asset.json"
                self.assertTrue(path.is_file(), name)
                selectors = set(read(path)["blockstates"])
                if name.startswith("reactor_core"):
                    self.assertEqual(12, len(selectors))
                    self.assertEqual({"0", "1", "2", "3"}, {
                        p[5:] for s in selectors for p in s.split(",") if p.startswith("heat=")})
                elif name == "power_conduit":
                    self.assertEqual(12, len(selectors))
                elif name == "power_breaker":
                    self.assertEqual(6, len(selectors))
                elif name.startswith(("beam_mount", "spinal_mount", "phaser_array", "launcher_mount",
                                      "pointdefense_mount", "thruster", "main_engine", "lift_engine",
                                      "search_array", "survey_array")):
                    self.assertEqual(18, len(selectors))
                    for facing in ("north", "east", "south", "west", "up", "down"):
                        self.assertTrue(any("facing=" + facing in s for s in selectors), facing)
                else:
                    self.assertEqual(3, len(selectors))

    def test_sources_are_distinct_three_dimensional_families(self):
        fingerprints = set()
        for name in GRADED + ("spinal_mount", "power_generator", "power_consumer", "power_breaker"):
            path = SOURCES / name / (name + ".bbmodel")
            self.assertTrue(path.is_file(), name)
            model = read(path)
            if read(SOURCES / name / "asset.json").get("format") == "voidcraft_mesh_v1":
                element = model["elements"][0]
                keys = list(element["vertices"])
                vertices = list(element["vertices"].values())
                faces = [[keys.index(key) for key in face["vertices"]] for face in element["faces"].values()]
                validate_mesh(vertices, faces, read(SOURCES / name / "asset.json")["quad_budget"])
                self.assertGreaterEqual(len(faces), 24, name + " has no readable sculpted profile")
                geometry = [vertices, faces]
            else:
                geometry = [(e["from"], e["to"], sorted(e["faces"])) for e in model["elements"]]
                self.assertGreaterEqual(len(geometry), 12, name + " has no readable machinery detail")
            fingerprint = json.dumps(geometry, sort_keys=True)
            self.assertNotIn(fingerprint, fingerprints, name + " duplicates another family's shape")
            fingerprints.add(fingerprint)

    def test_gimbals_and_sockets_are_sources_without_registered_world_variants(self):
        for name in ("mount_socket", "thruster_gimbal"):
            path = SOURCES / name / "asset.json"
            self.assertTrue(path.is_file(), name)
            self.assertTrue(read(path)["source_only"])
            self.assertFalse((RESOURCES / "blockstates" / (name + ".json")).exists())
            self.assertFalse((RESOURCES / "models" / "item" / (name + ".json")).exists())


if __name__ == "__main__":
    unittest.main()
