import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
BASH = shutil.which("bash") or r"C:\Program Files\Git\bin\bash.exe"


class NetworkWrapperTest(unittest.TestCase):
    def test_restores_instrumentation_when_measurement_fails(self):
        self.assertTrue((ROOT / "scripts/solo-skirmish-network-measure.sh").is_file(),
                        "the network measurement wrapper is missing")
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            scripts = root / "scripts"
            evidence = root / "verification/alpha-roster/solo"
            bootstrap = root / "modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap"
            mixin = root / "modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/mixin"
            resources = root / "modules/voidcraft-bootstrap/src/main/resources"
            for path in (scripts, evidence, bootstrap, mixin, resources):
                path.mkdir(parents=True)
            shutil.copy(ROOT / "scripts/solo-skirmish-network-measure.sh", scripts)
            for name in ("SkirmishNetworkMarkers.java.txt", "SkirmishNetworkProbeMixin.java.txt"):
                shutil.copy(ROOT / "verification/alpha-roster/solo" / name, evidence)
            source = bootstrap / "VoidcraftBootstrap.java"
            source.write_text("class X { public void onInitialize() {} }\n", encoding="utf-8")
            config = resources / "voidcraft.mixins.json"
            config.write_text('{"mixins": []}\n', encoding="utf-8")
            (scripts / "solo-skirmish-measure.sh").write_text(
                '#!/bin/bash\nset -e\ngrep -q SkirmishNetworkMarkers.register '
                'modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java\n'
                'grep -q SkirmishNetworkProbeMixin modules/voidcraft-bootstrap/src/main/resources/'
                'voidcraft.mixins.json\nexit 7\n', encoding="utf-8")
            before = (source.read_bytes(), config.read_bytes())
            result = subprocess.run([BASH, str(scripts / "solo-skirmish-network-measure.sh"), "4"],
                                    cwd=root, capture_output=True, text=True, env=os.environ.copy())
            self.assertEqual(result.returncode, 7, result.stderr)
            self.assertEqual((source.read_bytes(), config.read_bytes()), before)
            self.assertFalse((bootstrap / "SkirmishNetworkMarkers.java").exists())
            self.assertFalse((mixin / "SkirmishNetworkProbeMixin.java").exists())

    def test_preserves_a_concurrent_edit_and_keeps_recovery_files(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for name in ("scripts", "verification/alpha-roster/solo",
                         "modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap",
                         "modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/mixin",
                         "modules/voidcraft-bootstrap/src/main/resources"):
                (root / name).mkdir(parents=True)
            shutil.copy(ROOT / "scripts/solo-skirmish-network-measure.sh", root / "scripts")
            for name in ("SkirmishNetworkMarkers.java.txt", "SkirmishNetworkProbeMixin.java.txt"):
                shutil.copy(ROOT / "verification/alpha-roster/solo" / name, root / "verification/alpha-roster/solo")
            bootstrap = root / "modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java"
            bootstrap.write_text("class X { public void onInitialize() {} }\n", encoding="utf-8")
            (root / "modules/voidcraft-bootstrap/src/main/resources/voidcraft.mixins.json").write_text(
                '{"mixins": []}\n', encoding="utf-8")
            (root / "scripts/solo-skirmish-measure.sh").write_text(
                '#!/bin/bash\necho "// concurrent edit" >> '
                'modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java\n',
                encoding="utf-8")
            result = subprocess.run([BASH, str(root / "scripts/solo-skirmish-network-measure.sh"), "4"],
                                    cwd=root, capture_output=True, text=True, env=os.environ.copy())
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("concurrent edit", bootstrap.read_text(encoding="utf-8"))
            self.assertIn("recovery", result.stderr.lower())
            self.assertTrue((root / ".gradle/solo-skirmish-network.lock/backup/bootstrap").exists())

    def test_refuses_an_existing_checkout_lock(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "scripts").mkdir()
            shutil.copy(ROOT / "scripts/solo-skirmish-network-measure.sh", root / "scripts")
            (root / ".gradle/solo-skirmish-network.lock").mkdir(parents=True)
            result = subprocess.run([BASH, str(root / "scripts/solo-skirmish-network-measure.sh"), "4"],
                                    cwd=root, capture_output=True, text=True, env=os.environ.copy())
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("lock", result.stderr.lower())


if __name__ == "__main__":
    unittest.main()
