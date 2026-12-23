"""What people-aboard-smoke.py makes of a game's log. Run with python3 -m unittest scripts/test_people_aboard_smoke.py"""
import pathlib
import runpy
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
