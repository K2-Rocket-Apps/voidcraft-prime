#!/usr/bin/env python3
"""Small, build-free checks of the mutation runner's result classification."""

import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest


SCRIPT = Path(__file__).with_name("mutate.py")
SOURCE = Path("modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/VsCapitalDragState.java")


class MutationHarnessTests(unittest.TestCase):
    def test_gradle_failure_before_tests_is_not_a_surviving_mutation(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            copied_script = root / "verification/issue-338-drag-queue/mutate.py"
            copied_script.parent.mkdir(parents=True)
            shutil.copyfile(SCRIPT, copied_script)
            source = root / SOURCE
            source.parent.mkdir(parents=True)
            original = "package dev.voidcraft.adapter.vs;\n"
            source.write_text(original)
            gradle = root / "gradlew"
            gradle.write_text("#!/bin/sh\necho 'Could not resolve dependency' >&2\nexit 1\n")
            gradle.chmod(0o755)

            result = subprocess.run(
                [sys.executable, str(copied_script), "M0"], cwd=root,
                capture_output=True, text=True, check=True,
            )
            outcome = json.loads(result.stdout.strip())
            self.assertEqual("GRADLE-ERROR", outcome["status"])
            self.assertEqual(1, outcome["rc"])
            self.assertEqual(0, outcome["tests"])
            self.assertEqual(original, source.read_text())

    def test_successful_gradle_without_test_results_is_not_a_surviving_mutation(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            copied_script = root / "verification/issue-338-drag-queue/mutate.py"
            copied_script.parent.mkdir(parents=True)
            shutil.copyfile(SCRIPT, copied_script)
            source = root / SOURCE
            source.parent.mkdir(parents=True)
            source.write_text("package dev.voidcraft.adapter.vs;\n")
            gradle = root / "gradlew"
            gradle.write_text("#!/bin/sh\nexit 0\n")
            gradle.chmod(0o755)

            result = subprocess.run(
                [sys.executable, str(copied_script), "M0"], cwd=root,
                capture_output=True, text=True, check=True,
            )
            outcome = json.loads(result.stdout.strip())
            self.assertEqual("NO-TESTS", outcome["status"])
            self.assertEqual(0, outcome["rc"])
            self.assertEqual(0, outcome["tests"])

    def test_all_skipped_tests_are_not_a_surviving_mutation(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            copied_script = root / "verification/issue-338-drag-queue/mutate.py"
            copied_script.parent.mkdir(parents=True)
            shutil.copyfile(SCRIPT, copied_script)
            source = root / SOURCE
            source.parent.mkdir(parents=True)
            source.write_text("package dev.voidcraft.adapter.vs;\n")
            gradle = root / "gradlew"
            gradle.write_text(
                "#!/bin/sh\n"
                "mkdir -p build/test-results/test\n"
                "printf '%s\\n' '<testsuite name=\"dev.voidcraft.adapter.vs.FakeTest\" tests=\"1\" "
                "skipped=\"1\" failures=\"0\" errors=\"0\"/>' "
                "> build/test-results/test/TEST-dev.voidcraft.adapter.vs.FakeTest.xml\n"
            )
            gradle.chmod(0o755)

            result = subprocess.run(
                [sys.executable, str(copied_script), "M0"], cwd=root,
                capture_output=True, text=True, check=True,
            )
            outcome = json.loads(result.stdout.strip())
            self.assertEqual("NO-TESTS", outcome["status"])
            self.assertEqual(1, outcome["tests"])


if __name__ == "__main__":
    unittest.main()
