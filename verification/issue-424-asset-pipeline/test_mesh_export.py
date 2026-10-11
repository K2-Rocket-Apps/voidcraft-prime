"""Generic Blockbench meshes retain strict source, UV, ownership and culling contracts."""

import copy
import json
import unittest

from scripts.asset_pipeline import AssetError, export_asset, verify_asset
import test_asset_pipeline as fixtures


class MeshExportTest(unittest.TestCase):
    def setUp(self):
        self.fixture = fixtures.AssetPipelineTest()
        self.fixture.setUp()
        self.addCleanup(self.fixture.doCleanups)
        self.source, self.output = self.fixture.source, self.fixture.output
        manifest = self.fixture._manifest()
        manifest.update(format="voidcraft_mesh_v1", resolution=16, quad_budget=80)
        self.fixture._write_manifest(manifest)
        self.model = self.fixture._model()
        self.model["meta"]["model_format"] = "free"
        points = [[0, 0, 0], [16, 0, 0], [16, 16, 0], [0, 16, 0],
                  [0, 0, 16], [16, 0, 16], [16, 16, 16], [0, 16, 16]]
        faces = [[0, 3, 2, 1], [4, 5, 6, 7], [0, 4, 7, 3],
                 [1, 2, 6, 5], [0, 1, 5, 4], [3, 7, 6, 2]]
        self.model["elements"] = [{
            "name": "original mesh", "type": "mesh", "uuid": "mesh-source",
            "vertices": {f"v{i}": value for i, value in enumerate(points)},
            "faces": {f"f{i}": {
                "vertices": [f"v{v}" for v in indices], "texture": 0,
                "uv": {f"v{v}": uv for v, uv in zip(indices, [[0, 0], [0, 16], [16, 16], [16, 0]])}
            } for i, indices in enumerate(faces)},
        }]
        self.model["outliner"] = ["mesh-source"]
        self.fixture._write_model(self.model)

    def test_mesh_export_is_deterministic_with_explicit_item_mesh_and_boundary_culling(self):
        first = export_asset(self.source, self.output)
        self.assertEqual(first, export_asset(self.source, self.output))
        verify_asset(self.source, self.output)
        block = json.loads(first["models/block/beam_mount.json"])
        item = json.loads(first["models/item/beam_mount.json"])
        self.assertEqual(block["voidcraft_mesh_v1"], item["voidcraft_mesh_v1"])
        self.assertEqual(block["textures"], item["textures"])
        faces = block["voidcraft_mesh_v1"]["faces"]
        self.assertEqual({"north", "south", "east", "west", "up", "down"},
                         {face["cullface"] for face in faces})
        self.assertEqual(6, json.loads(first["contact_sheets/beam_mount.metrics.json"])["quads"])

    def test_mesh_uvs_and_materials_cannot_be_silently_omitted(self):
        for mutation in ("missing", "outside", "material", "zero"):
            with self.subTest(mutation=mutation):
                model = copy.deepcopy(self.model)
                face = model["elements"][0]["faces"]["f0"]
                if mutation == "missing":
                    del face["uv"]["v0"]
                elif mutation == "outside":
                    face["uv"]["v0"] = [-1, 0]
                elif mutation == "material":
                    face["texture"] = 99
                else:
                    face["uv"] = {key: [0, 0] for key in face["vertices"]}
                self.fixture._write_model(model)
                with self.assertRaises(AssetError):
                    export_asset(self.source, self.output)
                self.assertFalse(self.output.exists(), "invalid source must fail before any writes")

    def test_editor_transforms_or_animation_cannot_disappear_during_export(self):
        for field, value in (("rotation", [0, 45, 0]), ("scale", [2, 1, 1]), ("visibility", False)):
            with self.subTest(field=field):
                model = copy.deepcopy(self.model)
                model["elements"][0][field] = value
                self.fixture._write_model(model)
                with self.assertRaises(AssetError):
                    export_asset(self.source, self.output)

    def test_mesh_source_opt_in_is_explicit(self):
        manifest = self.fixture._manifest()
        del manifest["format"]
        self.fixture._write_manifest(manifest)
        with self.assertRaises(AssetError):
            export_asset(self.source, self.output)

    def test_duplicate_source_fields_fail_before_write_instead_of_losing_editor_data(self):
        raw = json.dumps(self.model).replace('"type": "mesh"', '"type": "cube", "type": "mesh"', 1)
        (self.source / "beam_mount.bbmodel").write_text(raw, encoding="utf-8")
        with self.assertRaisesRegex(AssetError, "duplicate"):
            export_asset(self.source, self.output)
        self.assertFalse(self.output.exists())

    def test_blockbench_50_saved_default_mesh_properties_remain_exportable(self):
        # Official Mesh.getSaveCopy copies these declared default properties.
        # This models their serialized data; it is not a claim of a manual editor run.
        model = copy.deepcopy(self.model)
        model["elements"][0].update(shading="flat", export=True)
        self.fixture._write_model(model)
        exported = export_asset(self.source, self.output)
        self.assertEqual(6, len(json.loads(exported["models/block/beam_mount.json"])
                                ["voidcraft_mesh_v1"]["faces"]))
        verify_asset(self.source, self.output)

    def test_nondefault_or_malformed_mesh_editor_properties_fail_before_write(self):
        for field, value in (("shading", "smooth"), ("shading", True), ("shading", 0),
                             ("shading", None), ("export", False), ("export", 1),
                             ("export", "true"), ("export", None)):
            with self.subTest(field=field, value=value):
                model = copy.deepcopy(self.model)
                model["elements"][0][field] = value
                self.fixture._write_model(model)
                with self.assertRaises(AssetError):
                    export_asset(self.source, self.output)
                self.assertFalse(self.output.exists(), "invalid source must fail before any writes")

    def test_mesh_requires_explicit_resolution_in_manifest(self):
        manifest = self.fixture._manifest()
        del manifest["resolution"]
        self.fixture._write_manifest(manifest)
        with self.assertRaises(AssetError):
            export_asset(self.source, self.output)
        self.assertFalse(self.output.exists(), "invalid source must fail before any writes")

    def test_raw_json_mesh_numbers_cannot_round_into_bounds_or_onto_grid(self):
        for target, literal in (("vertex-high", "16.0000000000000000001"),
                                ("vertex-low", "1e-400"), ("vertex-low", "-1e-400"),
                                ("uv-high", "16.0000000000000000001"),
                                ("uv-low", "-1e-400"), ("uv-low", "1e-400")):
            with self.subTest(target=target, literal=literal):
                model = copy.deepcopy(self.model)
                element = model["elements"][0]
                if target.startswith("vertex"):
                    element["vertices"]["v1" if target.endswith("high") else "v0"][0] = "RAW_NUMBER"
                else:
                    element["faces"]["f0"]["uv"]["v2" if target.endswith("high") else "v0"][0] = "RAW_NUMBER"
                raw = json.dumps(model).replace('"RAW_NUMBER"', literal)
                (self.source / "beam_mount.bbmodel").write_text(raw, encoding="utf-8")
                with self.assertRaises(AssetError):
                    export_asset(self.source, self.output)
                self.assertFalse(self.output.exists(), "invalid source must fail before any writes")

    def test_mesh_exact_number_work_limits_and_rounded_interior_coordinate(self):
        for literal in ("1.0000000000000000001", "1e-1000000000", "1e1000000000",
                        "1."+"0"*130, "NaN", "Infinity"):
            with self.subTest(literal=literal):
                model = copy.deepcopy(self.model)
                points = model["elements"][0]["vertices"]
                # A box from 1..16 remains valid if the first literal rounds to 1.
                for key, point in points.items():
                    points[key] = [1 if value == 0 else value for value in point]
                points["v0"][0] = "RAW_NUMBER"
                raw = json.dumps(model).replace('"RAW_NUMBER"', literal)
                (self.source / "beam_mount.bbmodel").write_text(raw, encoding="utf-8")
                with self.assertRaises(AssetError):
                    export_asset(self.source, self.output)
                self.assertFalse(self.output.exists())

    def test_exact_grid_literals_and_normal_decimal_uv_remain_supported(self):
        model = copy.deepcopy(self.model)
        for key, point in model["elements"][0]["vertices"].items():
            model["elements"][0]["vertices"][key] = [1/1024 if value == 0 else value for value in point]
        model["elements"][0]["faces"]["f0"]["uv"]["v0"] = [0.1, 0.1]
        self.fixture._write_model(model)
        export_asset(self.source, self.output)
        verify_asset(self.source, self.output)

    def test_saved_uv_seam_metadata_on_actual_edges_is_editor_only(self):
        baseline = export_asset(self.source, self.output)
        model = copy.deepcopy(self.model)
        model["elements"][0]["seams"] = {"v0_v1": "divide", "v0_v3": "join"}
        self.fixture._write_model(model)
        self.assertEqual(baseline, export_asset(self.source, self.output))

    def test_invalid_seams_are_rejected_before_write(self):
        for seams in ({"v0_v2": "divide"}, {"v1_v0": "join"}, {"missing_v0": "divide"},
                      {"v0_v1": "auto"}, {"v0_v1": True}, [], {"v0_v1": "unknown"}):
            with self.subTest(seams=seams):
                model = copy.deepcopy(self.model)
                model["elements"][0]["seams"] = seams
                self.fixture._write_model(model)
                with self.assertRaises(AssetError):
                    export_asset(self.source, self.output)
                self.assertFalse(self.output.exists())


if __name__ == "__main__":
    unittest.main()
