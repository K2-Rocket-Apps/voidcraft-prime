"""What people-aboard-smoke.py makes of a game's log. Run with python3 -m unittest scripts/test_people_aboard_smoke.py"""
import os
import pathlib
import runpy
import shutil
import signal
import subprocess
import tempfile
import time
import unittest

HERE = pathlib.Path(__file__).resolve().parent
smoke = runpy.run_path(str(HERE / "people-aboard-smoke.py"))
judge, wanted = smoke["judge"], smoke["wanted"]
SAYS = "[05:23:57] [crew-obstacles/INFO] (voidcraft/people) "
# The run of 2026-12-23: her generator was gone, no case could put the player on her deck, and it counted as a pass.
NOBODY_HELD = "\n".join(SAYS + line for line in (
    "PEOPLE 16 boulder BEGIN",
    "PEOPLE 16 boulder harness FAIL java.lang.IllegalStateException: her gravity did not take the player",
    "PEOPLE 16 ship BEGIN",
    "PEOPLE 16 ship harness FAIL java.lang.IllegalStateException: her gravity did not take the player",
    "PEOPLE 16 boat BEGIN",
    "PEOPLE 16 effects BEGIN",
    "PEOPLE 16 hurt BEGIN",
    "PEOPLE 16 cost BEGIN",
    "PEOPLE 16 largest BEGIN",
    "PEOPLE 16 largest-ship PASS measured",
    "PEOPLE DONE"))

# A server that is stuck: it is asked to stop and does not.
STUCK_GAME = """
import pathlib, signal, time
signal.signal(signal.SIGTERM, lambda *_: pathlib.Path("asked").touch())
pathlib.Path("begun").touch()
while True:
    time.sleep(.05)
"""


def alive(process):
    try:
        return pathlib.Path(f"/proc/{process}/stat").read_text().rsplit(")", 1)[1].split()[0] != "Z"
    except OSError:
        return False


@unittest.skipUnless(pathlib.Path("/proc/self/cwd").exists(), "the script finds its game through /proc")
class PeopleAboardCleanUpTest(unittest.TestCase):

    def test_a_run_stopped_while_it_cleans_up_still_takes_its_game_and_harness_away(self):
        with tempfile.TemporaryDirectory() as folder:
            root = pathlib.Path(folder)
            taken = [smoke[name].relative_to(smoke["ROOT"]) for name in ("HERE", "MOD_JSON", "CLIENT")]
            for path in taken:
                (root / path).parent.mkdir(parents=True, exist_ok=True)
                if smoke["ROOT"].joinpath(path).is_dir():
                    shutil.copytree(smoke["ROOT"] / path, root / path)
                else:
                    shutil.copy(smoke["ROOT"] / path, root / path)
            witness = root / smoke["WITNESS"].relative_to(smoke["ROOT"])
            witness.parent.mkdir(parents=True)
            (root / "scripts").mkdir()
            shutil.copy(HERE / "people-aboard-smoke.py", root / "scripts")
            (root / "game.py").write_text(STUCK_GAME)
            (root / "gradlew").write_text("#!/bin/sh\ncd run && echo $$ > pid && exec python3 ../game.py fabric.dli.env=x\n")
            (root / "gradlew").chmod(0o755)
            run = subprocess.Popen(["python3", str(root / "scripts/people-aboard-smoke.py"), "server", "--timeout", "2",
                                    "--patience", "2"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            try:
                self.assertTrue(self.appears(root / "run/asked"), "the run never asked its game to stop")
                self.assertTrue((root / "run/begun").exists() and witness.exists())
                run.send_signal(signal.SIGTERM)
                run.wait(30)
                self.assertFalse(alive(int((root / "run/pid").read_text())), "the game still runs")
                self.assertFalse(witness.exists(), "the harness is still in the source tree")
                self.assertEqual(smoke["MOD_JSON"].read_bytes(), (root / taken[1]).read_bytes())
            finally:
                run.kill()
                run.wait()
                if (root / "run/pid").exists() and alive(int((root / "run/pid").read_text())):
                    os.kill(int((root / "run/pid").read_text()), signal.SIGKILL)

    def appears(self, path):
        end = time.monotonic() + 30
        while time.monotonic() < end and not path.exists():
            time.sleep(.05)
        return path.exists()


class PeopleAboardJudgeTest(unittest.TestCase):

    def test_a_case_that_could_not_be_played_fails_the_run(self):
        _, problems = judge(NOBODY_HELD, wanted("client", []), False)
        self.assertEqual(2, len(problems), problems)
        self.assertIn("16 boulder harness FAIL", problems[0])
        self.assertIn("16 ship harness FAIL", problems[1])

    def test_every_client_case_must_have_begun(self):
        cut = "\n".join(SAYS + line for line in ("PEOPLE 16 boulder BEGIN", "PEOPLE 16 walks-into-a-boulder PASS 0",
                                                 "PEOPLE DONE"))
        _, problems = judge(cut, wanted("client", []), False)
        self.assertEqual([f"missing: PEOPLE 16 {case} BEGIN" for case in ("ship", "boat", "effects", "hurt",
                                                                      "cost")], problems)
        self.assertIn("PEOPLE 16 largest BEGIN", wanted("client", [], True))

    def test_a_failed_check_and_a_failed_server_case_fail_the_run(self):
        said = "\n".join(SAYS + line for line in ("PEOPLE 12 BEGIN", "PEOPLE 12 still-held-at-0 FAIL not held",
                                                  "PEOPLE 12 harness FAIL java.lang.IllegalStateException", "PEOPLE DONE"))
        _, problems = judge(said, wanted("server", ["12"]), False)
        self.assertEqual(2, len(problems), problems)

    def test_a_run_with_nothing_wrong_passes(self):
        good = "\n".join(SAYS + line for line in (
            "PEOPLE 16 boulder BEGIN", "PEOPLE 16 ship BEGIN", "PEOPLE 16 boat BEGIN", "PEOPLE 16 effects BEGIN",
            "PEOPLE 16 hurt BEGIN", "PEOPLE 16 cost BEGIN", "PEOPLE 16 walks-into-a-boulder PASS 45 held ticks, 0 of them inside it",
            "PEOPLE DONE"))
        self.assertEqual([], judge(good, wanted("client", []), False)[1])
        self.assertEqual(["missing: PEOPLE DONE (timed out)"],
                         judge(good.replace("PEOPLE DONE", ""), wanted("client", []), True)[1])


if __name__ == "__main__":
    unittest.main()
