"""Sculpted prototypes must have real recesses, strict shells and centered functional axes."""

import importlib.util
import json
from pathlib import Path
import struct
import tempfile
import unittest
import zlib

from scripts import asset_pipeline
from scripts.mesh_geometry import validate_mesh


ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location("sculpted_sources", ROOT / "art/machinery-kit/author_sculpted.py")
AUTHOR = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(AUTHOR)


class SculptedPrototypeTest(unittest.TestCase):

    def test_author_emits_repository_lf_source_on_every_platform(self):
        with tempfile.TemporaryDirectory() as temporary:
            AUTHOR.author("beam_mount", temporary)
            sources = [Path(temporary) / "beam_mount" / "asset.json"]
            sources.extend((Path(temporary) / "beam_mount").glob("*.bbmodel"))
            self.assertGreater(len(sources), 1)
            for source in sources:
                with self.subTest(source=source.name):
                    self.assertTrue(b"\r" not in source.read_bytes(), "repository source must use LF")

    def test_all_existing_manifests_export_with_exact_selectors_and_source_resolution(self):
        assets = json.loads((ROOT / "art/machinery-kit/kit.json").read_text())["assets"]
        self.assertEqual(53, len(assets))
        with tempfile.TemporaryDirectory() as temporary:
            source, output = Path(temporary) / "sources", Path(temporary) / "output"
            for asset in assets:
                name = asset["id"]
                with self.subTest(asset=name):
                    old = json.loads((ROOT / "art/blockbench" / name / "asset.json").read_text())
                    AUTHOR.author(name, source)
                    generated = json.loads((source / name / "asset.json").read_text())
                    self.assertEqual({**old, "format": "voidcraft_mesh_v1"}, generated)
                    files = asset_pipeline.export_asset(source / name, output)
                    asset_pipeline.verify_asset(source / name, output)
                    self.assertEqual(old["source_only"] if "source_only" in old else False,
                                     f"blockstates/{name}.json" not in files)
                    if not old.get("source_only", False):
                        states = json.loads(files[f"blockstates/{name}.json"])["variants"]
                        self.assertEqual(set(old["blockstates"]), set(states))
                    geometry = AUTHOR.geometry(name)
                    validate_mesh(geometry[0], geometry[1], old["quad_budget"])

    def test_scalar_bands_change_visible_surface_pixels_instead_of_unused_atlas_tiles(self):
        def surface_pixels(png, size, materials):
            offset, compressed = 8, bytearray()
            while offset < len(png):
                length = struct.unpack_from(">I", png, offset)[0]
                if png[offset + 4:offset + 8] == b"IDAT":
                    compressed.extend(png[offset + 8:offset + 8 + length])
                offset += length + 12
            pixels = zlib.decompress(compressed)
            tile = size // 4
            return tuple(pixels[(ty * tile + tile // 2) * (size * 4 + 1)
                                + 1 + (tx * tile + tile // 2) * 4:
                                (ty * tile + tile // 2) * (size * 4 + 1)
                                + 1 + (tx * tile + tile // 2) * 4 + 4]
                         for tx, ty in [AUTHOR.TILES[material] for material in sorted(set(materials))])

        for name, size in (("reactor_core", 64), ("power_conduit", 32)):
            with self.subTest(asset=name):
                materials = AUTHOR.geometry(name)[2]
                appearances = {surface_pixels(AUTHOR.texture("active", False, size, band), size, materials)
                               for band in range(4)}
                self.assertEqual(4, len(appearances), "scalar state changes must affect visible model surfaces")
    def test_bell_is_a_closed_recessed_shell_with_a_visible_inner_wall(self):
        vertices, faces, materials = AUTHOR.geometry("main_engine")
        result = validate_mesh(vertices, faces, 112)
        self.assertLessEqual(len(faces), 112)
        self.assertEqual(len(faces), len(materials))
        mouth = [vertices[i] for face in faces for i in face if vertices[i][2] == 0]
        self.assertTrue(mouth)
        self.assertFalse(any(vertices[i] == [8, 8, 0] for face in faces for i in face),
                         "an opaque front center closes the nozzle instead of recessing it")
        self.assertIn([8, 8, 10], vertices, "the actual recessed throat must lie on the functional axis")
        self.assertTrue(any(material == "dark" for material in materials))
        self.assertTrue(any(cull == "north" for cull in result.cullfaces), "the lip is on the front boundary")

    def test_phaser_has_a_centered_thin_emitter_and_a_distinct_chamfered_profile(self):
        vertices, faces, materials = AUTHOR.geometry("phaser_array")
        validate_mesh(vertices, faces, 80)
        front = [point for point in vertices if point[2] == 0]
        self.assertEqual(8, (min(point[0] for point in front) + max(point[0] for point in front)) / 2)
        self.assertEqual(8, (min(point[1] for point in front) + max(point[1] for point in front)) / 2)
        self.assertLess(max(point[1] for point in front) - min(point[1] for point in front), 4)
        self.assertGreater(max(point[0] for point in front) - min(point[0] for point in front), 10)
        self.assertIn("light", materials)

    def test_monitor_has_a_thin_panel_and_mount_without_disconnected_buried_parts(self):
        vertices, faces, _ = AUTHOR.geometry("monitor_prototype")
        validate_mesh(vertices, faces, 80)
        panel = [point for point in vertices if abs(point[0] - 8) > 4]
        self.assertLessEqual(max(point[2] for point in panel) - min(point[2] for point in panel), 1)


if __name__ == "__main__":
    unittest.main()
