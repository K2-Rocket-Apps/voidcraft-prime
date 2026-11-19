#!/usr/bin/env python3
"""Regression tests for the client-pack assembler."""
import importlib.util
import hashlib
import io
import json
import subprocess
import tempfile
import unittest
import zipfile
from pathlib import Path


class ClientPackTest(unittest.TestCase):
    @staticmethod
    def module():
        spec = importlib.util.spec_from_file_location("client_pack", Path(__file__).with_name("client_pack.py"))
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        return module

    @staticmethod
    def mod_jar(mod_id, version, depends=None, extra=None, custom=None):
        output = io.BytesIO()
        with zipfile.ZipFile(output, "w") as jar:
            metadata = {"id": mod_id, "version": version, "depends": depends or {}}
            if mod_id == "voidcraft":
                metadata["custom"] = custom if custom is not None else {"voidcraft:dependency_pins": depends or {}}
            jar.writestr("fabric.mod.json", json.dumps(metadata))
            for name, data in (extra or {}).items():
                jar.writestr(name, data)
        return output.getvalue()

    def test_assembler_validates_versions_and_does_not_bundle_vs_inside_voidcraft(self):
        module = self.module()
        expected = {"fabric-api": "0.92.6+1.20.1", "valkyrienskies": "2.4.11"}
        valid = self.mod_jar("voidcraft", "0.1.0+build.1.abc", expected)
        self.assertEqual("0.1.0+build.1.abc", module.validate_voidcraft(valid, expected))
        with self.assertRaises(ValueError):
            module.validate_voidcraft(self.mod_jar("voidcraft", "0.1.0", {"fabric-api": "*"}), expected)
        with self.assertRaises(ValueError):
            module.validate_voidcraft(self.mod_jar("voidcraft", "0.1.0", expected,
                                                  {"org/valkyrienskies/X.class": b"x"}), expected)
        with self.assertRaises(ValueError):
            module.validate_voidcraft(self.mod_jar("voidcraft", "0.1.0", expected,
                                                  {"META-INF/jars/vs.jar": self.mod_jar("valkyrienskies", "2.4.11")}),
                                      expected)
        with self.assertRaises(ValueError):
            module.validate_voidcraft(self.mod_jar("voidcraft", "0.1.0", expected, custom={}), expected)

    def test_pack_references_pinned_dependencies_and_rejects_tampered_input(self):
        module = self.module()
        pins = {"fabric-api": "0.92.6+1.20.1", "valkyrienskies": "2.4.11"}
        inputs = {
            "voidcraft.jar": self.mod_jar("voidcraft", "0.1.0+build.1.abc", pins, {"META-INF/LICENSE": b"terms"}),
            "fabric-api.jar": self.mod_jar("fabric-api", pins["fabric-api"]),
            "valkyrienskies.jar": self.mod_jar("valkyrienskies", pins["valkyrienskies"]),
        }
        hashes = {name: hashlib.sha256(data).hexdigest() for name, data in inputs.items() if name != "voidcraft.jar"}
        third_party = {"LGPL-3.0.txt": b"lgpl", "GPL-3.0.txt": b"gpl", "Apache-2.0.txt": b"apache"}
        package = module.assemble(inputs, hashes, pins, b"instructions", b"terms", third_party)
        self.assertEqual(package, module.assemble(inputs, hashes, pins, b"instructions", b"terms", third_party))
        with zipfile.ZipFile(io.BytesIO(package)) as archive:
            self.assertEqual(inputs["voidcraft.jar"], archive.read("client-overrides/mods/voidcraft.jar"))
            self.assertNotIn("mods/valkyrienskies.jar", archive.namelist())
            index = json.loads(archive.read("modrinth.index.json"))
            self.assertEqual("0.17.2", index["dependencies"]["fabric-loader"])
            self.assertEqual("1.20.1", index["dependencies"]["minecraft"])
            self.assertEqual({"mods/fabric-api.jar", "mods/valkyrienskies.jar"},
                             {entry["path"] for entry in index["files"]})
            for entry in index["files"]:
                data = inputs[entry["path"].split("/")[-1]]
                self.assertEqual(hashlib.sha512(data).hexdigest(), entry["hashes"]["sha512"])
                self.assertTrue(entry["downloads"][0].startswith("https://cdn.modrinth.com/"))
            self.assertEqual(b"instructions", archive.read("INSTALL.md"))
            self.assertEqual(b"lgpl", archive.read("licenses/LGPL-3.0.txt"))
            self.assertEqual(b"apache", archive.read("licenses/Apache-2.0.txt"))
        inputs["fabric-api.jar"] = b"tampered"
        with self.assertRaises(ValueError):
            module.assemble(inputs, hashes, pins, b"instructions", b"terms", third_party)
        inputs["fabric-api.jar"] = self.mod_jar("fabric-api", pins["fabric-api"])
        with self.assertRaises(ValueError):
            module.assemble(inputs, hashes, pins, b"instructions", b"different terms", third_party)

    def test_release_provenance_requires_the_expected_jar_hash_and_commit(self):
        module = self.module()
        pins = {"fabric-api": "0.92.6+1.20.1", "valkyrienskies": "2.4.11"}
        commit = "a" * 40
        jar = self.mod_jar("voidcraft", "0.1.0+build.1." + commit, pins)
        digest = hashlib.sha256(jar).hexdigest()
        module.verify_provenance(jar, digest, commit, pins)
        with self.assertRaises(ValueError):
            module.verify_provenance(jar, "0" * 64, commit, pins)
        with self.assertRaises(ValueError):
            module.verify_provenance(jar, digest, "b" * 40, pins)

    def test_release_requires_a_clean_checkout_of_the_approved_commit(self):
        module = self.module()
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            subprocess.run(["git", "init", "-q", str(root)], check=True)
            (root / "guide.md").write_text("approved", encoding="utf-8")
            subprocess.run(["git", "add", "guide.md"], cwd=root, check=True)
            subprocess.run(["git", "-c", "user.name=Test", "-c", "user.email=test@example.invalid",
                            "commit", "-qm", "fixture"], cwd=root, check=True)
            commit = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=root, text=True).strip()
            module.verify_checkout(root, commit)
            (root / "guide.md").write_text("unapproved", encoding="utf-8")
            with self.assertRaises(ValueError):
                module.verify_checkout(root, commit)


if __name__ == "__main__":
    unittest.main()
