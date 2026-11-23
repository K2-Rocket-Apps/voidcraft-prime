"""Executable failure cases for the deterministic Blockbench asset pipeline."""

import base64
import json
import os
from pathlib import Path
import shutil
import struct
import tempfile
import unittest
from unittest.mock import patch
import zlib

from scripts import asset_pipeline
from scripts.asset_pipeline import AssetError, export_asset, verify_asset


ROOT = Path(__file__).resolve().parents[2]


class AssetPipelineTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.source = self.root / "art" / "blockbench" / "beam_mount"
        self.source.mkdir(parents=True)
        self.legacy_manifest = {
            "namespace": "voidcraft", "name": "beam_mount", "model": "beam_mount.bbmodel",
            "textures": ["beam_mount_front.png", "beam_mount_side.png"],
            "facings": asset_pipeline.FACINGS,
        }
        self.legacy_model = {
            "meta": {"format_version": "5.0", "model_format": "java_block", "box_uv": False},
            "name": "beam_mount", "resolution": {"width": 16, "height": 16},
            "elements": [{"name": "mount housing", "type": "cube", "uuid": "legacy-cube",
                          "from": [0, 0, 0], "to": [16, 16, 16],
                          "faces": {direction: {"uv": [0, 0, 16, 16],
                                                "texture": 0 if direction == "north" else 1}
                                    for direction in asset_pipeline.DIRECTIONS}}],
            "textures": [{"name": name, "id": str(index), "relative_path": name}
                         for index, name in enumerate(self.legacy_manifest["textures"])],
            "outliner": ["legacy-cube"],
        }
        self._write_manifest(self.legacy_manifest)
        self._write_model(self.legacy_model)
        for texture in self.legacy_manifest["textures"]:
            (self.source / texture).write_bytes(self._png(16))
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

    def test_gecko_keyframe_export_and_rig_must_match_editor(self):
        name = "repair_drone_poc"
        source = asset_pipeline.SOURCE_ROOT / name
        for folder in ("geo", "animations", "textures"):
            dest = self.output / folder / "block"
            dest.mkdir(parents=True, exist_ok=True)
            for file in (asset_pipeline.OUTPUT / folder / "block").glob(name + "*"):
                shutil.copyfile(file, dest / file.name)
        asset_pipeline._verify_gecko_project(source, self.output)
        clip_path = self.output / "animations" / "block" / f"{name}.animation.json"
        animations = json.loads(clip_path.read_text())
        clip = next(iter(animations["animations"].values()))
        del clip["bones"][next(iter(clip["bones"]))]
        clip_path.write_text(json.dumps(animations))
        with self.assertRaisesRegex(AssetError, "stale tracks"):
            asset_pipeline._verify_gecko_project(source, self.output)

    def _bytes(self):
        return {p.relative_to(self.output).as_posix(): p.read_bytes()
                for p in self.output.rglob("*") if p.is_file()}

    def _kit(self):
        manifest = json.loads(json.dumps(self.legacy_manifest))
        manifest.update(resolution=16, quad_budget=6)
        self._write_manifest(manifest)
        model = json.loads(json.dumps(self.legacy_model))
        for direction, face in model["elements"][0]["faces"].items():
            face["cullface"] = direction
        self._write_model(model)
        return manifest, model

    def test_kit_boundary_faces_and_budget(self):
        self._kit()
        files = export_asset(self.source, self.output)
        model = json.loads(files["models/block/beam_mount.json"])
        self.assertEqual(6, sum(len(e["faces"]) for e in model["elements"]))
        for direction, face in model["elements"][0]["faces"].items():
            self.assertEqual(direction, face["cullface"])
        report = json.loads(files["contact_sheets/beam_mount.metrics.json"])
        self.assertEqual(6, report["quads"])
        self.assertEqual(2048, report["texture_rgba_bytes"])

    def test_kit_missing_wrong_and_interior_cullface_rejected(self):
        for kind in ("missing", "wrong", "interior"):
            with self.subTest(kind=kind):
                _, model = self._kit()
                face = model["elements"][0]["faces"]["north"]
                if kind == "missing":
                    del face["cullface"]
                elif kind == "wrong":
                    face["cullface"] = "south"
                else:
                    model["elements"][0]["from"][2] = 1
                self._write_model(model)
                with self.assertRaisesRegex(AssetError, "cullface"):
                    export_asset(self.source, self.output)

    def test_kit_budget_is_bounded_integer_and_enforced(self):
        for budget in (True, 0, -1, 1.5, "6", 513, float("inf"), 5):
            with self.subTest(budget=budget):
                manifest, _ = self._kit()
                manifest["quad_budget"] = budget
                self._write_manifest(manifest)
                with self.assertRaisesRegex(AssetError, "quad budget"):
                    export_asset(self.source, self.output)

    def test_kit_covered_faces_must_be_omitted(self):
        manifest, model = self._kit()
        manifest["quad_budget"] = 12
        self._write_manifest(manifest)
        first = model["elements"][0]
        first["to"][0] = 8
        del first["faces"]["east"]["cullface"]
        second = json.loads(json.dumps(first))
        second["uuid"] = "second"
        second["from"][0], second["to"][0] = 8, 16
        second["faces"]["east"]["cullface"] = "east"
        del second["faces"]["west"]["cullface"]
        model["elements"].append(second)
        model["outliner"].append("second")
        self._write_model(model)
        with self.assertRaisesRegex(AssetError, "self-hidden"):
            export_asset(self.source, self.output)
        del first["faces"]["east"]
        second["faces"]["west"] = {"texture": None}
        self._write_model(model)
        files = export_asset(self.source, self.output)
        output = json.loads(files["models/block/beam_mount.json"])
        self.assertEqual(10, sum(len(e["faces"]) for e in output["elements"]))

    def test_kit_scalar_states_variants_and_offline_item(self):
        manifest, model = self._kit()
        del manifest["facings"]
        manifest["variants"] = {"offline": {"model": "beam_mount_offline.bbmodel",
                                             "textures": manifest["textures"]}}
        manifest["blockstates"] = {f"heat={heat}": "offline" if heat == 0 else "default"
                                   for heat in range(4)}
        manifest["item_variant"] = "offline"
        self._write_manifest(manifest)
        model["name"] = "beam_mount_offline"
        (self.source / "beam_mount_offline.bbmodel").write_text(json.dumps(model))
        files = export_asset(self.source, self.output)
        states = json.loads(files["blockstates/beam_mount.json"])["variants"]
        self.assertEqual({"model": "voidcraft:block/beam_mount_offline"}, states["heat=0"])
        self.assertEqual({"parent": "voidcraft:block/beam_mount_offline"},
                         json.loads(files["models/item/beam_mount.json"]))
        for selector in ("power=true", "heat=wrong", "facing=diagonal", "open=yes"):
            manifest["blockstates"] = {selector: "default"}
            self._write_manifest(manifest)
            with self.assertRaisesRegex(AssetError, "blockstate"):
                export_asset(self.source, self.output)

    def test_kit_resolution_scales_uvs_and_rejects_texture_drift(self):
        for resolution in (32, 64, 128):
            with self.subTest(resolution=resolution):
                manifest, model = self._kit()
                manifest["resolution"] = resolution
                self._write_manifest(manifest)
                model["resolution"] = {"width": resolution, "height": resolution}
                for face in model["elements"][0]["faces"].values():
                    face["uv"] = [0, 0, resolution, resolution]
                self._write_model(model)
                with self.assertRaisesRegex(AssetError, "UV resolution"):
                    export_asset(self.source, self.output)
                for texture in manifest["textures"]:
                    (self.source / texture).write_bytes(self._png(resolution))
                files = export_asset(self.source, self.output)
                emitted = json.loads(files["models/block/beam_mount.json"])
                self.assertEqual([0, 0, 16, 16], emitted["elements"][0]["faces"]["north"]["uv"])
                for texture in manifest["textures"]:
                    (self.source / texture).write_bytes(self._png(16))

    @staticmethod
    def _png(size):
        def chunk(kind, data):
            return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
        return (asset_pipeline.PNG_SIGNATURE
                + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0))
                + chunk(b"IDAT", zlib.compress((b"\0" + b"\xff" * (size * 4)) * size))
                + chunk(b"IEND", b""))

    def test_kit_complete_directional_condition_lattice(self):
        manifest, _ = self._kit()
        states = {f"facing={direction},condition={condition}": "default"
                  for direction in asset_pipeline.DIRECTIONS
                  for condition in ("active", "offline", "damaged")}
        manifest["blockstates"] = states
        self._write_manifest(manifest)
        files = export_asset(self.source, self.output)
        emitted = json.loads(files["blockstates/beam_mount.json"])["variants"]
        self.assertEqual(18, len(emitted))
        self.assertEqual(270, emitted["facing=up,condition=active"]["x"])
        del states["facing=up,condition=damaged"]
        self._write_manifest(manifest)
        with self.assertRaisesRegex(AssetError, "incomplete blockstate"):
            export_asset(self.source, self.output)

    def test_kit_self_hidden_union_and_partial_exposure(self):
        manifest, model = self._kit()
        manifest["quad_budget"] = 32
        self._write_manifest(manifest)
        first = model["elements"][0]
        first["to"][0] = 8
        del first["faces"]["east"]["cullface"]
        for index in range(2):
            cube = json.loads(json.dumps(first))
            cube["uuid"] = f"cover{index}"
            cube["from"] = [8, index * 8, 0]
            cube["to"] = [16, (index + 1) * 8, 16]
            del cube["faces"]["west"]
            cube["faces"]["east"]["cullface"] = "east"
            del cube["faces"]["up" if index == 0 else "down"]
            model["elements"].append(cube)
            model["outliner"].append(cube["uuid"])
        self._write_model(model)
        with self.assertRaisesRegex(AssetError, "self-hidden"):
            export_asset(self.source, self.output)
        model["elements"][2]["from"][1] = 9
        self._write_model(model)
        export_asset(self.source, self.output)

    def test_closed_three_cube_union_hides_face_without_middle_outward_face(self):
        manifest, model = self._kit()
        manifest["quad_budget"] = 32
        self._write_manifest(manifest)
        prototype = model["elements"][0]
        cubes = []
        for index, (left, right) in enumerate(((0, 4), (4, 8), (8, 16))):
            cube = json.loads(json.dumps(prototype))
            cube.update(uuid=f"closed{index}", **{"from": [left, 0, 0], "to": [right, 16, 16]})
            if index:
                del cube["faces"]["west"]
            if index == 0:
                del cube["faces"]["east"]["cullface"]
            elif index == 1:
                del cube["faces"]["east"]
            cubes.append(cube)
        model["elements"] = cubes
        model["outliner"] = [cube["uuid"] for cube in cubes]
        self._write_model(model)
        with self.assertRaisesRegex(AssetError, "self-hidden"):
            export_asset(self.source, self.output)
        cubes[2]["to"][0] = 12
        del cubes[2]["faces"]["east"]["cullface"]
        open_detail = json.loads(json.dumps(cubes[2]))
        open_detail.update(uuid="open-detail", **{"from": [12, 0, 0], "to": [16, 16, 16]})
        open_detail["faces"] = {"east": {"uv": [0, 0, 16, 16], "texture": 1, "cullface": "east"}}
        cubes.append(open_detail)
        model["outliner"].append("open-detail")
        self._write_model(model)
        with self.assertRaisesRegex(AssetError, "self-hidden"):
            export_asset(self.source, self.output)
        del cubes[0]["faces"]["east"]
        self._write_model(model)
        export_asset(self.source, self.output)

    def test_adjacent_open_east_surface_cannot_hide_east_face(self):
        manifest, model = self._kit()
        manifest["quad_budget"] = 32
        self._write_manifest(manifest)
        first = model["elements"][0]
        first["to"][0] = 8
        del first["faces"]["east"]["cullface"]
        other = json.loads(json.dumps(first))
        other.update(uuid="open", **{"from": [8, 0, 0], "to": [16, 16, 16]})
        other["faces"] = {"east": {"uv": [0, 0, 16, 16], "texture": 1, "cullface": "east"}}
        model["elements"].append(other)
        model["outliner"].append("open")
        self._write_model(model)
        files = export_asset(self.source, self.output)
        self.assertIn("east", json.loads(files["models/block/beam_mount.json"])["elements"][0]["faces"])

    def test_occlusion_proof_work_is_bounded_and_failure_precedes_writes(self):
        self._kit()
        with patch.object(asset_pipeline, "MAX_OCCLUSION_WORK", 1, create=True):
            with self.assertRaisesRegex(AssetError, "occlusion proof work budget"):
                export_asset(self.source, self.output)
        self.assertFalse(self.output.exists())

    def test_kit_source_only_has_no_block_or_item_registration(self):
        manifest, _ = self._kit()
        manifest["source_only"] = True
        self._write_manifest(manifest)
        files = export_asset(self.source, self.output)
        self.assertNotIn("models/item/beam_mount.json", files)
        self.assertNotIn("blockstates/beam_mount.json", files)

    def test_malformed_editor_objects_report_asset_error(self):
        for key, value in (("meta", []), ("textures", [None]), ("elements", [None])):
            with self.subTest(key=key):
                self._kit()
                model = self._model()
                model[key] = value
                self._write_model(model)
                with self.assertRaises(AssetError):
                    export_asset(self.source, self.output)

    def test_kit_invalid_source_values_report_asset_error(self):
        for field, value in (("resolution", True), ("resolution", 24), ("source_only", 1),
                             ("variants", {"bad": {"model": "../escape.bbmodel", "textures": []}}),
                             ("item_variant", "absent"), ("textures", [[]])):
            with self.subTest(field=field):
                manifest, _ = self._kit()
                manifest[field] = value
                self._write_manifest(manifest)
                with self.assertRaises(AssetError):
                    export_asset(self.source, self.output)
        for field in ("uv", "from"):
            for number in (float("nan"), float("inf")):
                with self.subTest(field=field, number=number):
                    _, model = self._kit()
                    element = model["elements"][0]
                    vector = element["faces"]["north"]["uv"] if field == "uv" else element[field]
                    vector[0] = number
                    self._write_model(model)
                    with self.assertRaises(AssetError):
                        export_asset(self.source, self.output)

    def test_kit_uv_and_material_resolution_metadata_drift_rejected(self):
        for field in ("width", "height", "uv_width", "uv_height"):
            with self.subTest(field=field):
                _, model = self._kit()
                model["textures"][0][field] = 32
                self._write_model(model)
                with self.assertRaisesRegex(AssetError, "unsupported texture"):
                    export_asset(self.source, self.output)

    def test_shared_variant_texture_does_not_duplicate_memory_within_model(self):
        manifest, model = self._kit()
        manifest["variants"] = {"offline": {"model": "beam_mount_offline.bbmodel",
                                             "textures": manifest["textures"]}}
        self._write_manifest(manifest)
        model["name"] = "beam_mount_offline"
        (self.source / "beam_mount_offline.bbmodel").write_text(json.dumps(model))
        files = export_asset(self.source, self.output)
        self.assertEqual(2, len([path for path in files if path.startswith("textures/")]))
        report = json.loads(files["contact_sheets/beam_mount_offline.metrics.json"])
        self.assertEqual(2048, report["texture_rgba_bytes"])
        first = dict(files)
        self.assertEqual(first, export_asset(self.source, self.output))

    def test_legacy_manifest_still_requires_six_facings(self):
        manifest = self._manifest()
        del manifest["facings"]
        self._write_manifest(manifest)
        with self.assertRaisesRegex(AssetError, "facing"):
            export_asset(self.source, self.output)

    def test_explicit_null_facings_is_rejected_but_scalar_omission_is_valid(self):
        for strict in (False, True):
            with self.subTest(strict=strict):
                manifest = self._kit()[0] if strict else self._manifest()
                manifest["facings"] = None
                self._write_manifest(manifest)
                with self.assertRaisesRegex(AssetError, "facing"):
                    export_asset(self.source, self.output)
        manifest, _ = self._kit()
        del manifest["facings"]
        self._write_manifest(manifest)
        files = export_asset(self.source, self.output)
        self.assertEqual({"": {"model": "voidcraft:block/beam_mount"}},
                         json.loads(files["blockstates/beam_mount.json"])["variants"])

    def test_kit_empty_or_null_faces_cannot_export_zero_quads(self):
        for faces in ({}, {direction: {"texture": None} for direction in asset_pipeline.DIRECTIONS}):
            with self.subTest(faces=faces):
                _, model = self._kit()
                model["elements"][0]["faces"] = faces
                self._write_model(model)
                with self.assertRaisesRegex(AssetError, "no emitted faces"):
                    export_asset(self.source, self.output)

    def test_faceless_cube_is_rejected_before_it_can_occlude_visible_geometry(self):
        manifest, model = self._kit()
        manifest["quad_budget"] = 32
        self._write_manifest(manifest)
        first = model["elements"][0]
        first["to"][0] = 8
        del first["faces"]["east"]["cullface"]
        invisible = {**first, "uuid": "invisible", "from": [8, 0, 0],
                     "to": [16, 16, 16], "faces": {}}
        model["elements"].append(invisible)
        model["outliner"].append("invisible")
        self._write_model(model)
        with self.assertRaisesRegex(AssetError, "no emitted faces"):
            export_asset(self.source, self.output)
        invisible["faces"] = {"north": {"texture": 0, "uv": [0, 0, 16, 16], "cullface": "north"}}
        self._write_model(model)
        export_asset(self.source, self.output)

    def test_kit_one_face_slab_still_exports(self):
        _, model = self._kit()
        model["elements"][0]["to"][2] = 0.25
        model["elements"][0]["faces"] = {"north": model["elements"][0]["faces"]["north"]}
        self._write_model(model)
        files = export_asset(self.source, self.output)
        report = json.loads(files["contact_sheets/beam_mount.metrics.json"])
        self.assertEqual(1, report["quads"])

    def test_kit_generated_metrics_are_owned_and_verified(self):
        self._kit()
        files = asset_pipeline.export_all(self.source.parent, self.output)
        metric = "contact_sheets/beam_mount.metrics.json"
        self.assertIn(metric, json.loads(files[asset_pipeline.INDEX])["generated"])
        asset_pipeline.verify_all(self.source.parent, self.output)
        (self.output / metric).write_bytes(b"{}\n")
        with self.assertRaisesRegex(AssetError, "stale export"):
            asset_pipeline.verify_all(self.source.parent, self.output)

    def test_kit_selector_types_duplicates_and_rotations_rejected(self):
        for states in ([], {"open=false": []}, {"open=false,open=false": "default"},
                       {"facing=north,y=90": "default"},
                       {"heat=0": "default", "load=1": "default"}):
            with self.subTest(states=states):
                manifest, _ = self._kit()
                manifest["blockstates"] = states
                self._write_manifest(manifest)
                with self.assertRaisesRegex(AssetError, "blockstate"):
                    export_asset(self.source, self.output)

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
