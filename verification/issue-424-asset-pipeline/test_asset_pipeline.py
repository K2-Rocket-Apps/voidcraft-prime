"""Executable failure cases for the deterministic Blockbench asset pipeline."""

import base64
import json
import os
from pathlib import Path
import shutil
import struct
import tempfile
import unittest
import zlib

from scripts import asset_pipeline
from scripts.asset_pipeline import AssetError, export_asset, verify_asset


ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "art" / "blockbench" / "beam_mount"


class AssetPipelineTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.source = self.root / "art" / "blockbench" / "beam_mount"
        shutil.copytree(SOURCE, self.source)
        self.output = self.root / "assets" / "voidcraft"

    def test_second_export_is_byte_identical(self):
        export_asset(self.source, self.output)
        first = self._bytes()
        export_asset(self.source, self.output)
        self.assertEqual(first, self._bytes())
        verify_asset(self.source, self.output)

    def test_incremental_export_does_not_rewrite_unchanged_assets(self):
        export_asset(self.source, self.output)
        model = self.output / "models" / "block" / "beam_mount.json"
        os.utime(model, ns=(1_000_000_000, 1_000_000_000))
        export_asset(self.source, self.output)
        self.assertEqual(1_000_000_000, model.stat().st_mtime_ns)

    def test_missing_texture_is_rejected(self):
        (self.source / "beam_mount_front.png").unlink()
        with self.assertRaisesRegex(AssetError, "missing texture"):
            export_asset(self.source, self.output)

    def test_wrong_facing_is_rejected(self):
        manifest = self._manifest()
        manifest["facings"]["up"]["x"] = 90
        self._write_manifest(manifest)
        with self.assertRaisesRegex(AssetError, "facing up"):
            export_asset(self.source, self.output)

    def test_unrecognized_manifest_field_is_rejected(self):
        manifest = self._manifest()
        manifest["alternate_texture"] = "other.png"
        self._write_manifest(manifest)
        with self.assertRaisesRegex(AssetError, "manifest fields"):
            export_asset(self.source, self.output)

    def test_stale_export_is_rejected(self):
        export_asset(self.source, self.output)
        model = self.output / "models" / "block" / "beam_mount.json"
        model.write_text(model.read_text() + " ", encoding="utf-8")
        with self.assertRaisesRegex(AssetError, "stale export"):
            verify_asset(self.source, self.output)

    def test_out_of_bounds_element_is_rejected(self):
        model = self._model()
        model["elements"][0]["to"][0] = 17
        self._write_model(model)
        with self.assertRaisesRegex(AssetError, "bounds"):
            export_asset(self.source, self.output)

    def test_missing_material_reference_is_rejected(self):
        model = self._model()
        model["elements"][0]["faces"]["north"]["texture"] = 99
        self._write_model(model)
        with self.assertRaisesRegex(AssetError, "material"):
            export_asset(self.source, self.output)

    def test_out_of_range_uv_is_rejected(self):
        model = self._model()
        model["elements"][0]["faces"]["north"]["uv"] = [0, 0, 17, 16]
        self._write_model(model)
        with self.assertRaisesRegex(AssetError, "UV"):
            export_asset(self.source, self.output)

    def test_box_uv_change_cannot_be_silently_ignored(self):
        model = self._model()
        model["meta"]["box_uv"] = True
        self._write_model(model)
        with self.assertRaisesRegex(AssetError, "box_uv"):
            export_asset(self.source, self.output)

    def test_inflated_geometry_cannot_be_silently_ignored(self):
        model = self._model()
        model["elements"][0]["inflate"] = 2
        self._write_model(model)
        with self.assertRaisesRegex(AssetError, "unsupported element"):
            export_asset(self.source, self.output)

    def test_embedded_texture_cannot_override_external_png_unnoticed(self):
        model = self._model()
        model["textures"][0]["source"] = "data:image/png;base64,AAAA"
        self._write_model(model)
        with self.assertRaisesRegex(AssetError, "embedded texture"):
            export_asset(self.source, self.output)

    def test_blockbench_5_editor_defaults_can_round_trip(self):
        model = self._model()
        model.update({
            "parent": "block/block", "java_block_version": "1.9.0",
            "ambientocclusion": True, "front_gui_light": False,
            "visible_box": [1, 1, 0], "variable_placeholders": "",
            "variable_placeholder_buttons": [], "unhandled_root_fields": {},
            "groups": [],
        })
        model["elements"][0].update({
            "box_uv": False, "render_order": "default", "rescale": False,
            "locked": False, "shade": True, "light_emission": 0,
            "allow_mirror_modeling": True, "autouv": 0, "color": 7,
            "origin": [8, 8, 8],
        })
        for index, texture in enumerate(model["textures"]):
            payload = (self.source / texture["name"]).read_bytes()
            texture.update({
                "folder": "block", "namespace": "voidcraft",
                "width": 16, "height": 16, "uv_width": 16, "uv_height": 16,
                "particle": index == 0, "use_as_default": False,
                "layers_enabled": False, "sync_to_project": "",
                "render_mode": "default", "render_sides": "auto",
                "pbr_channel": "color", "frame_time": 1,
                "frame_order_type": "loop", "frame_order": "",
                "frame_interpolate": False, "visible": True,
                "internal": True, "saved": True, "group": "",
                "source": "data:image/png;base64," + base64.b64encode(payload).decode(),
            })
        self._write_model(model)
        export_asset(self.source, self.output)
        rendered = json.loads((self.output / "models/block/beam_mount.json").read_text())
        self.assertEqual("block/block", rendered["parent"])
        verify_asset(self.source, self.output)

    def test_png_without_pixel_data_is_rejected(self):
        def chunk(kind, payload):
            return (struct.pack(">I", len(payload)) + kind + payload
                    + struct.pack(">I", zlib.crc32(kind + payload)))
        header = struct.pack(">IIBBBBB", 16, 16, 8, 2, 0, 0, 0)
        invalid = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IEND", b"")
        (self.source / "beam_mount_front.png").write_bytes(invalid)
        with self.assertRaisesRegex(AssetError, "pixel data"):
            export_asset(self.source, self.output)

    def test_new_asset_source_is_discovered_without_code_changes(self):
        another = self.source.parent / "second_mount"
        shutil.copytree(self.source, another)
        manifest = json.loads((another / "asset.json").read_text())
        manifest["name"] = "second_mount"
        manifest["model"] = "second_mount.bbmodel"
        manifest["textures"] = ["second_mount_front.png", "second_mount_side.png"]
        (another / "asset.json").write_text(json.dumps(manifest))
        model = json.loads((another / "beam_mount.bbmodel").read_text())
        model["name"] = "second_mount"
        for old, new, texture in zip(
                ("beam_mount_front.png", "beam_mount_side.png"),
                manifest["textures"], model["textures"]):
            (another / old).rename(another / new)
            texture["name"] = new
            texture["relative_path"] = new
        (another / "beam_mount.bbmodel").unlink()
        (another / "second_mount.bbmodel").write_text(json.dumps(model))

        files = asset_pipeline.export_all(self.source.parent, self.output)
        self.assertEqual(13, len(files))
        self.assertTrue((self.output / "models/block/second_mount.json").is_file())
        asset_pipeline.verify_all(self.source.parent, self.output)

    def test_two_sources_cannot_claim_same_output(self):
        shutil.copytree(self.source, self.source.parent / "duplicate")
        with self.assertRaisesRegex(AssetError, "duplicate output"):
            asset_pipeline.export_all(self.source.parent, self.output)

    def test_removed_source_leaves_detectable_and_cleanable_exports(self):
        another = self.source.parent / "second_mount"
        shutil.copytree(self.source, another)
        manifest = json.loads((another / "asset.json").read_text())
        manifest["name"] = "second_mount"
        manifest["model"] = "second_mount.bbmodel"
        manifest["textures"] = ["second_mount_front.png", "second_mount_side.png"]
        (another / "asset.json").write_text(json.dumps(manifest))
        model = json.loads((another / "beam_mount.bbmodel").read_text())
        model["name"] = "second_mount"
        for old, new, texture in zip(
                ("beam_mount_front.png", "beam_mount_side.png"),
                manifest["textures"], model["textures"]):
            (another / old).rename(another / new)
            texture["name"] = new
            texture["relative_path"] = new
        (another / "beam_mount.bbmodel").unlink()
        (another / "second_mount.bbmodel").write_text(json.dumps(model))
        asset_pipeline.export_all(self.source.parent, self.output)
        shutil.rmtree(another)
        with self.assertRaisesRegex(AssetError, "stale export"):
            asset_pipeline.verify_all(self.source.parent, self.output)
        stale = list(asset_pipeline._read_index(self.output).keys()
                     - asset_pipeline._render_all(self.source.parent).keys())
        self.assertGreater(len(stale), 1)
        modified = self.output / stale[-1]
        original = modified.read_bytes()
        modified.write_bytes(original + b" ")
        untouched = self.output / stale[0]
        with self.assertRaisesRegex(AssetError, "stale export was modified"):
            asset_pipeline.export_all(self.source.parent, self.output)
        self.assertTrue(untouched.is_file())
        modified.write_bytes(original)
        asset_pipeline.export_all(self.source.parent, self.output)
        self.assertFalse((self.output / "models/block/second_mount.json").exists())
        asset_pipeline.verify_all(self.source.parent, self.output)

    def _bytes(self):
        return {p.relative_to(self.output).as_posix(): p.read_bytes()
                for p in self.output.rglob("*") if p.is_file()}

    def _manifest(self):
        return json.loads((self.source / "asset.json").read_text(encoding="utf-8"))

    def _model(self):
        return json.loads((self.source / "beam_mount.bbmodel").read_text(encoding="utf-8"))

    def _write_manifest(self, value):
        (self.source / "asset.json").write_text(json.dumps(value), encoding="utf-8")

    def _write_model(self, value):
        (self.source / "beam_mount.bbmodel").write_text(json.dumps(value), encoding="utf-8")


if __name__ == "__main__":
    unittest.main()
