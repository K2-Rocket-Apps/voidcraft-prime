#!/usr/bin/env python3
"""Tests for .claude/hooks/session-start.sh, the hook that prepares a fresh Claude Code cloud machine.

The hook fires many times in one session (at the start, after a compaction, for every subagent), so what is tested is
how many Gradle builds a machine ends up running, not what Gradle builds. Every tool the hook calls is a stub in a
temporary directory: nothing is installed, downloaded or built, and the real home directory is never touched.
"""

from __future__ import annotations

import os
import shutil
import signal
import subprocess
import sys
import tempfile
import time
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
HOOK = os.path.join(os.path.dirname(HERE), ".claude", "hooks", "session-start.sh")
ASYNC_LINE = '{"async": true, "asyncTimeout": 900000}'
GRADLEW = """#!/bin/sh
echo "$*" >> "$BUILDS"
sleep "${BUILD_SECONDS:-0}"
exit "${BUILD_RESULT:-0}"
"""


@unittest.skipUnless(sys.platform.startswith("linux") and shutil.which("flock") and shutil.which("git"),
                     "the hook only runs on Linux cloud machines, which have flock and git")
class SessionStartHookTest(unittest.TestCase):

    def setUp(self):
        self.root = tempfile.mkdtemp(prefix="session-start-hook-")
        self.addCleanup(shutil.rmtree, self.root, ignore_errors=True)
        self.project = os.path.join(self.root, "project")
        self.builds = os.path.join(self.root, "builds")
        self.env_file = os.path.join(self.root, "env.sh")
        tools = os.path.join(self.root, "tools")
        for directory in (self.project, tools, os.path.join(self.root, "home")):
            os.makedirs(directory)
        for tool in ("apt-get", "java", "python3", "xvfb-run", "ffmpeg"):
            self.write(os.path.join(tools, tool), "#!/bin/sh\nexit 0\n")
        self.write(os.path.join(self.project, "gradlew"), GRADLEW)
        self.env = {
            "PATH": tools + os.pathsep + os.environ["PATH"],
            "HOME": os.path.join(self.root, "home"),
            "CLAUDE_CODE_REMOTE": "true",
            "CLAUDE_PROJECT_DIR": self.project,
            "CLAUDE_ENV_FILE": self.env_file,
            "BUILDS": self.builds,
            "GIT_CONFIG_GLOBAL": os.devnull,
        }
        self.git("init", "-q")
        self.commit("one")

    @staticmethod
    def write(path, text):
        with open(path, "w", encoding="utf-8") as out:
            out.write(text)
        os.chmod(path, 0o755)

    def git(self, *args):
        subprocess.run(["git", "-c", "user.name=test", "-c", "user.email=test@example.invalid", *args],
                       cwd=self.project, env=self.env, check=True, stdout=subprocess.DEVNULL)

    def commit(self, message):
        self.git("commit", "-q", "--allow-empty", "-m", message)

    def start(self, **env):
        return subprocess.Popen(["bash", HOOK], env={**self.env, **env}, stdin=subprocess.DEVNULL,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)

    def run_hook(self, **env):
        hook = self.start(**env)
        output, _ = hook.communicate(timeout=30)
        return hook.returncode, output

    def built(self):
        if not os.path.exists(self.builds):
            return 0
        with open(self.builds, encoding="utf-8") as lines:
            return len(lines.readlines())

    def wait_for_a_build(self):
        deadline = time.monotonic() + 20
        while self.built() == 0 and time.monotonic() < deadline:
            time.sleep(0.02)
        self.assertEqual(1, self.built())

    def test_three_at_once_start_one_build(self):
        hooks = [self.start(BUILD_SECONDS="2") for _ in range(3)]
        outputs = [hook.communicate(timeout=30)[0] for hook in hooks]
        self.assertEqual([0, 0, 0], [hook.returncode for hook in hooks])
        self.assertEqual(1, self.built())
        self.assertEqual(2, sum("already" in output for output in outputs), outputs)

    def test_the_same_commit_is_not_built_twice(self):
        self.assertEqual(0, self.run_hook()[0])
        code, output = self.run_hook()
        self.assertEqual(0, code)
        self.assertEqual(1, self.built())
        self.assertIn("already", output)

    def test_a_new_commit_is_built(self):
        self.run_hook()
        self.commit("two")
        self.assertEqual(0, self.run_hook()[0])
        self.assertEqual(2, self.built())

    def test_a_build_that_outlives_its_hook_still_counts(self):
        hook = self.start(BUILD_SECONDS="3")
        self.addCleanup(hook.stdout.close)
        self.wait_for_a_build()
        hook.send_signal(signal.SIGKILL)
        hook.wait(timeout=10)
        self.assertEqual(0, self.run_hook()[0])
        self.assertEqual(1, self.built())

    def test_a_failing_build_is_tried_twice_and_then_left_alone(self):
        self.assertNotEqual(0, self.run_hook(BUILD_RESULT="1")[0])
        self.assertNotEqual(0, self.run_hook(BUILD_RESULT="1")[0])
        code, output = self.run_hook(BUILD_RESULT="1")
        self.assertEqual(0, code)
        self.assertEqual(2, self.built())
        self.assertIn("./gradlew build", output)
        self.commit("the fix")
        self.assertEqual(0, self.run_hook()[0])
        self.assertEqual(3, self.built())

    def test_the_environment_file_gets_each_line_once(self):
        self.run_hook()
        hooks = [self.start() for _ in range(3)]
        for hook in hooks:
            hook.communicate(timeout=30)
        self.check_environment_file()

    def test_hooks_that_fire_together_write_each_line_once(self):
        for round_number in range(5):
            self.env_file = self.env["CLAUDE_ENV_FILE"] = os.path.join(self.root, f"env-{round_number}.sh")
            hooks = [self.start() for _ in range(6)]
            for hook in hooks:
                hook.communicate(timeout=30)
            self.check_environment_file()

    def check_environment_file(self):
        with open(self.env_file, encoding="utf-8") as lines:
            written = lines.read().splitlines()
        self.assertEqual(sorted(set(written)), sorted(written))
        self.assertEqual(["JAVA_HOME", "PATH"], sorted(line.split()[1].split("=")[0] for line in written))

    def test_the_first_line_tells_claude_not_to_wait(self):
        for _ in range(2):
            self.assertEqual(ASYNC_LINE, self.run_hook()[1].splitlines()[0])

    def test_nothing_happens_outside_a_cloud_session(self):
        self.assertEqual((0, ""), self.run_hook(CLAUDE_CODE_REMOTE=""))
        self.assertEqual(0, self.built())
        self.assertFalse(os.path.exists(self.env_file))


if __name__ == "__main__":
    unittest.main()
