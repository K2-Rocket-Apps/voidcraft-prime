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
JDK = "/usr/lib/jvm/java-17-openjdk-amd64"
LIBGL = "/usr/lib/x86_64-linux-gnu/libGL.so.1"
# A build lasts as long as the file named by HOLD is there.
GRADLEW = """#!/bin/sh
echo "$*" >> "$BUILDS"
while [ -e "$HOLD" ]; do sleep 0.02; done
echo done >> "$BUILDS.ended"
exit "${BUILD_RESULT:-0}"
"""


class SessionStartHookTest(unittest.TestCase):

    def setUp(self):
        # Not a class decorator: Python 3.12.1 fails a run in which every class is skipped.
        if not (sys.platform.startswith("linux") and shutil.which("flock") and shutil.which("git")):
            self.skipTest("the hook only runs on Linux cloud machines, which have flock and git")
        self.root = tempfile.mkdtemp(prefix="session-start-hook-")
        self.addCleanup(shutil.rmtree, self.root, ignore_errors=True)
        self.project = os.path.join(self.root, "project")
        self.builds = os.path.join(self.root, "builds")
        self.env_file = os.path.join(self.root, "env.sh")
        self.hold = os.path.join(self.root, "hold")
        self.packages = os.path.join(self.root, "packages")
        self.jdk = os.path.join(self.root, "jdk")
        self.libgl = os.path.join(self.root, "libGL.so.1")
        tools = os.path.join(self.root, "tools")
        for directory in (self.project, tools, os.path.join(self.root, "home")):
            os.makedirs(directory)
        for tool in ("java", "python3", "xvfb-run", "ffmpeg"):
            self.write(os.path.join(tools, tool), "#!/bin/sh\nexit 0\n")
        self.write(os.path.join(tools, "apt-get"), '#!/bin/sh\necho "$*" >> "$PACKAGES"\nexit "${APT_RESULT:-0}"\n')
        self.write(os.path.join(self.project, "gradlew"), GRADLEW)
        self.install_jdk()
        self.write(self.libgl, "")
        # The hook itself, looking for the two machine files it checks inside this test's own directory.
        with open(HOOK, encoding="utf-8") as source:
            text = source.read()
        self.assertEqual((1, 1), (text.count(JDK), text.count(LIBGL)))
        self.hook = os.path.join(self.root, "session-start.sh")
        self.write(self.hook, text.replace(JDK, self.jdk).replace(LIBGL, self.libgl))
        self.env = {
            "PATH": tools + os.pathsep + os.environ["PATH"],
            "HOME": os.path.join(self.root, "home"),
            "CLAUDE_CODE_REMOTE": "true",
            "CLAUDE_PROJECT_DIR": self.project,
            "CLAUDE_ENV_FILE": self.env_file,
            "BUILDS": self.builds,
            "HOLD": self.hold,
            "PACKAGES": self.packages,
            "GIT_CONFIG_GLOBAL": os.devnull,
        }
        self.git("init", "-q")
        self.commit("one")

    @staticmethod
    def write(path, text):
        with open(path, "w", encoding="utf-8") as out:
            out.write(text)
        os.chmod(path, 0o755)

    def install_jdk(self):
        os.makedirs(os.path.join(self.jdk, "bin"))
        self.write(os.path.join(self.jdk, "bin", "java"), "#!/bin/sh\nexit 0\n")

    def hold_builds(self):
        self.write(self.hold, "")
        self.addCleanup(self.let_builds_end)

    def let_builds_end(self):
        if os.path.exists(self.hold):
            os.remove(self.hold)

    def git(self, *args):
        subprocess.run(["git", "-c", "user.name=test", "-c", "user.email=test@example.invalid", *args],
                       cwd=self.project, env=self.env, check=True, stdout=subprocess.DEVNULL)

    def commit(self, message):
        self.git("commit", "-q", "--allow-empty", "-m", message)

    def start(self, **env):
        return subprocess.Popen(["bash", self.hook], env={**self.env, **env}, stdin=subprocess.DEVNULL,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)

    def run_hook(self, **env):
        hook = self.start(**env)
        output, _ = hook.communicate(timeout=30)
        return hook.returncode, output

    @staticmethod
    def lines(path):
        if not os.path.exists(path):
            return []
        with open(path, encoding="utf-8") as lines:
            return lines.read().splitlines()

    def built(self):
        return len(self.lines(self.builds))

    def wait_for(self, count, path):
        deadline = time.monotonic() + 20
        while len(self.lines(path)) < count and time.monotonic() < deadline:
            time.sleep(0.02)
        self.assertEqual(count, len(self.lines(path)))

    def test_the_whole_repository_is_built(self):
        self.assertEqual(0, self.run_hook()[0])
        self.assertEqual(["build --no-daemon --console=plain --stacktrace"], self.lines(self.builds))

    def test_three_at_once_start_one_build(self):
        self.hold_builds()
        hooks = [self.start() for _ in range(3)]
        self.wait_for(1, self.builds)
        deadline = time.monotonic() + 20
        while sum(hook.poll() is None for hook in hooks) > 1 and time.monotonic() < deadline:
            time.sleep(0.02)
        self.let_builds_end()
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

    def test_going_back_to_a_commit_that_passed_does_not_build_it_again(self):
        self.commit("two")
        for _ in range(3):
            self.assertEqual(0, self.run_hook()[0])
            self.git("checkout", "-q", "HEAD~1")
            self.assertEqual(0, self.run_hook()[0])
            self.git("checkout", "-q", "-")
        self.assertEqual(2, self.built())

    def test_a_failing_commit_gets_two_tries_however_often_another_is_built_between(self):
        self.commit("broken")
        for _ in range(4):
            self.run_hook(BUILD_RESULT="1")
            self.git("checkout", "-q", "HEAD~1")
            self.assertEqual(0, self.run_hook()[0])
            self.git("checkout", "-q", "-")
        self.assertEqual(3, self.built())

    def stop_a_hook_that_is_building(self, stop):
        self.hold_builds()
        hook = self.start()
        self.addCleanup(hook.stdout.close)
        self.wait_for(1, self.builds)
        hook.send_signal(stop)
        hook.wait(timeout=10)

    def test_a_build_that_outlives_its_hook_still_counts(self):
        self.stop_a_hook_that_is_building(signal.SIGKILL)
        self.assertEqual(0, self.run_hook()[0])
        self.assertEqual(1, self.built())

    def test_a_build_that_passes_after_its_hook_was_stopped_is_remembered(self):
        self.stop_a_hook_that_is_building(signal.SIGKILL)
        self.let_builds_end()
        self.wait_for(1, self.builds + ".ended")
        # The hook is gone, so the only sign that the build is finished with is that its lock is free.
        deadline = time.monotonic() + 20
        output = "Another"
        while "Another" in output and time.monotonic() < deadline:
            code, output = self.run_hook()
            self.assertEqual(0, code)
        self.assertEqual(1, self.built())
        self.assertIn("already built", output)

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

    def test_a_folder_git_refuses_is_still_built(self):
        shutil.rmtree(os.path.join(self.project, ".git"))
        self.env["GIT_CEILING_DIRECTORIES"] = self.root
        self.assertEqual(0, self.run_hook()[0])
        self.assertEqual(1, self.built())

    def test_the_environment_file_gets_each_line_once(self):
        self.run_hook()
        hooks = [self.start() for _ in range(3)]
        for hook in hooks:
            hook.communicate(timeout=30)
        self.check_environment_file(self.env_file)

    def test_hooks_that_fire_together_write_each_line_once(self):
        # A slow look at the file: without the lock, every hook would find the line missing and add it.
        self.write(os.path.join(self.root, "tools", "grep"),
                   f'#!/bin/sh\n{shutil.which("grep")} "$@"\nfound=$?\nsleep 0.2\nexit $found\n')
        hooks = [self.start() for _ in range(6)]
        for hook in hooks:
            hook.communicate(timeout=30)
        self.check_environment_file(self.env_file)

    def test_every_hook_writes_its_own_environment_file(self):
        self.hold_builds()
        env_files = [os.path.join(self.root, f"env-{number}.sh") for number in range(6)]
        hooks = [self.start(CLAUDE_ENV_FILE=env_file) for env_file in env_files]
        self.wait_for(1, self.builds)
        self.let_builds_end()
        for hook in hooks:
            hook.communicate(timeout=30)
        for env_file in env_files:
            self.check_environment_file(env_file)

    def java_home_after(self, env_file):
        script = ('unset JAVA_HOME; . "$1"; echo "${JAVA_HOME:-none}"; '
                  'case ":$PATH:" in *":$2/bin:"*) echo on path;; esac')
        return subprocess.run(["bash", "-c", script, "read", env_file, self.jdk], env=self.env, check=True,
                              stdout=subprocess.PIPE, text=True).stdout.splitlines()

    def check_environment_file(self, env_file):
        written = self.lines(env_file)
        self.assertTrue(written)
        self.assertEqual(sorted(set(written)), sorted(written))
        self.assertEqual([self.jdk, "on path"], self.java_home_after(env_file))

    def test_a_missing_jdk_is_installed(self):
        shutil.rmtree(self.jdk)
        self.assertEqual(0, self.run_hook()[0])
        self.assertEqual(["update -qq", "install -y -qq openjdk-17-jdk-headless"], self.lines(self.packages))
        self.assertEqual(1, self.built())

    def test_java_home_is_only_set_once_the_jdk_is_there(self):
        shutil.rmtree(self.jdk)
        self.assertNotEqual(0, self.run_hook(APT_RESULT="1")[0])
        self.assertEqual(["none"], self.java_home_after(self.env_file))
        self.install_jdk()
        self.assertEqual([self.jdk, "on path"], self.java_home_after(self.env_file))

    def test_a_missing_environment_file_does_not_stop_the_build(self):
        del self.env["CLAUDE_ENV_FILE"]
        self.assertEqual(0, self.run_hook()[0])
        self.assertEqual(1, self.built())

    def test_missing_smoke_test_tools_are_installed(self):
        os.remove(self.libgl)
        self.assertEqual(0, self.run_hook()[0])
        self.assertEqual(["update -qq", "install -y -qq libgl1 libgl1-mesa-dri libglx-mesa0"],
                         self.lines(self.packages))

    def test_the_first_line_tells_claude_not_to_wait(self):
        for _ in range(2):
            self.assertEqual(ASYNC_LINE, self.run_hook()[1].splitlines()[0])

    def test_nothing_happens_outside_a_cloud_session(self):
        self.assertEqual((0, ""), self.run_hook(CLAUDE_CODE_REMOTE=""))
        self.assertEqual(0, self.built())
        self.assertFalse(os.path.exists(self.env_file))


if __name__ == "__main__":
    unittest.main()
