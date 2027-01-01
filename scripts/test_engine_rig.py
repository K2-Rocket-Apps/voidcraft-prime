"""Offline checks for the packaged ship engine rig. These jars are tiny fixtures."""

import copy
import json
from pathlib import Path
import tempfile
import unittest
import zipfile

import engine_rig as rig

HEAD = "1a" * 20
PLANET = "voidcraft.planet.mixins.json"
CLIENT = "voidcraft.client.mixins.json"
OLDER = [
    "voidcraft.mixins.json", "voidcraft.crew-gravity.mixins.json",
    "voidcraft.vs.client.mixins.json", "voidcraft.crew-gravity.client.mixins.json",
    "voidcraft.spawn-check.mixins.json",
]
VERSION = "0.1.0+build.931." + HEAD
LEGACY = "valkyrienskies"


class PackagedEngineTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.old = {
            "fabric.mod.json": {
                "id": "voidcraft", "version": VERSION, "custom": {"voidcraft:engine": "old"},
                "depends": {LEGACY: "*", "minecraft": "1.20.1", "fabric-api": "*", "geckolib": "*"},
                "mixins": [PLANET, {"config": CLIENT, "environment": "client"}, *OLDER],
            },
            CLIENT: {"required": True, "package": "dev.voidcraft.adapter.fabric.client.mixin",
                     "client": ["WorldOpenFlowsMixin"]},
            PLANET: {"required": True, "package": "dev.voidcraft.adapter.fabric.planet.mixin",
                     "mixins": ["LevelStorageSourceMixin"], "server": ["ServerWorldChoiceMixin"]},
            "dev/voidcraft/adapter/fabric/client/mixin/WorldOpenFlowsMixin.class": b"client",
            "dev/voidcraft/adapter/fabric/planet/mixin/LevelStorageSourceMixin.class": b"common",
            "dev/voidcraft/adapter/fabric/planet/mixin/ServerWorldChoiceMixin.class": b"server",
        }
        for i, name in enumerate(OLDER):
            self.old[name] = {"required": True, "package": "dev.fixture", "mixins": ["Old" + str(i)]}
            self.old["dev/fixture/Old%d.class" % i] = b"old"
        self.own = copy.deepcopy(self.old)
        self.mod = self.own["fabric.mod.json"]
        self.mod["version"] = VERSION.replace("931", "101")
        self.mod["custom"]["voidcraft:engine"] = "own"
        self.mod["breaks"] = {LEGACY: "*"}
        del self.mod["depends"][LEGACY]
        for name in OLDER:
            del self.own[name]
            self.mod["mixins"].remove(name)

    def write(self, name, files):
        path = self.root / (name + ".jar")
        with zipfile.ZipFile(path, "w") as jar:
            for entry, data in files.items():
                jar.writestr(entry, data if isinstance(data, bytes) else json.dumps(data))
        return path

    def check(self, head=HEAD):
        return rig.packages(self.write("a", self.old), self.write("b", self.own), head)

    def rejects(self, pattern):
        with self.assertRaisesRegex(ValueError, pattern):
            self.check()

    def test_same_classes_and_source_but_separate_build_numbers(self):
        result = self.check()
        self.assertEqual(8, result["classes"])
        self.assertEqual(HEAD, result["commit"])
        self.assertEqual(2, result["ownMixins"])
        self.assertEqual(7, result["oldMixins"])

    def refmaps(self):
        for jar, suffix in ((self.old, ""), (self.own, "-own")):
            for config, prefix in ((CLIENT, "client-"), (PLANET, "")):
                name = prefix + "voidcraft-prime" + suffix + "-refmap.json"
                jar[config]["refmap"] = name
                jar[name] = {"mappings": {config: {"method": "a"}}}

    def test_loom_names_the_reference_maps_after_the_archive(self):
        self.refmaps()
        self.assertEqual(8, self.check()["classes"])

    def test_reject_missing_reference_map_even_when_both_names_match(self):
        for jar in (self.old, self.own):
            jar[CLIENT]["refmap"] = "client-voidcraft-prime-refmap.json"
        self.rejects("refmap")

    def test_equal_config_and_map_names_cannot_hide_different_remapped_methods(self):
        self.refmaps()
        for config in (PLANET, CLIENT):
            self.own[self.old[config]["refmap"]] = self.old[self.old[config]["refmap"]]
            self.own[config]["refmap"] = self.old[config]["refmap"]
        self.own[self.old[PLANET]["refmap"]] = {"mappings": {PLANET: {"method": "b"}}}
        self.rejects("refmap|mixin")

    def test_same_named_variant_with_one_changed_mapping(self):
        self.refmaps()
        self.own[self.own[CLIENT]["refmap"]]["mappings"][CLIENT]["method"] = "b"
        self.rejects("refmap|mixin")

    def test_same_version_from_a_different_revision(self):
        with self.assertRaisesRegex(ValueError, "commit"):
            self.check("b" * 40)

    def test_mixed_revisions(self):
        self.mod["version"] = VERSION.replace(HEAD, "0" * 40)
        self.rejects("commit")

    def test_both_jars_must_identify_themselves(self):
        del self.old["fabric.mod.json"]["custom"]
        self.rejects("engine")

    def test_disguised_jar(self):
        self.mod["id"] = "other"
        self.rejects("voidcraft")

    def test_missing_class(self):
        del self.own["dev/fixture/Old1.class"]
        self.rejects("class")

    def test_class_contents_changed_but_name_and_size_stayed_the_same(self):
        self.own["dev/fixture/Old1.class"] = b"new"
        self.rejects("Old1.class")

    def test_own_jar_with_old_dependency(self):
        self.mod["depends"][LEGACY] = "*"
        self.rejects("depend")

    def test_old_jar_without_old_dependency(self):
        del self.old["fabric.mod.json"]["depends"][LEGACY]
        self.rejects("depend")

    def test_own_jar_must_explicitly_refuse_old_provider(self):
        self.mod["breaks"] = {LEGACY: "<1"}
        self.rejects("breaks")

    def test_silent_dependency_change(self):
        self.mod["depends"]["minecraft"] = "1.21"
        self.rejects("depend")

    def test_mixins_are_checked_inside_the_jar(self):
        del self.own[CLIENT]
        self.rejects("mixin")

    def test_old_config_cannot_hide_in_own_archive(self):
        self.own[OLDER[0]] = self.old[OLDER[0]]
        self.rejects("mixin")

    def test_own_must_include_the_same_common_mixins(self):
        self.mod["mixins"].pop(0)
        self.rejects("mixin")

    def test_client_mixins_must_keep_the_client_environment(self):
        self.mod["mixins"][1]["environment"] = "server"
        self.rejects("mixin")

    def test_same_stale_pair_cannot_pass_without_both_world_guards(self):
        for kind, field in ((PLANET, "server"), (CLIENT, "client")):
            for jar in (self.old, self.own):
                del jar[kind][field]
            self.rejects("world")
            if kind == PLANET:
                for jar in (self.old, self.own):
                    jar[kind][field] = ["ServerWorldChoiceMixin"]

    def test_missing_mixin_class_in_both_jars(self):
        for jar in (self.old, self.own):
            del jar["dev/voidcraft/adapter/fabric/planet/mixin/ServerWorldChoiceMixin.class"]
        self.rejects("class")
