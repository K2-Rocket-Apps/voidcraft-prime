#!/usr/bin/env python3
"""The live diagnostics judge rejects absent stages and inconsistent episode ledgers."""
import importlib.util
import pathlib
import unittest

spec = importlib.util.spec_from_file_location("collision_driver", pathlib.Path(__file__).with_name(
    "collision-range-drive.py"))
driver = importlib.util.module_from_spec(spec)
spec.loader.exec_module(driver)


class CollisionDiagnosticsJudgeTest(unittest.TestCase):
    def test_checks_identity_stages_and_exact_ledger(self):
        text = "\n".join(["collision ship#7: open=1 cap=16", "witness #645: confidence=MEASURED",
                          "episode #647: ce-1-2 state=VALIDATED", "kinematics #646: closing=2",
                          "physics J #646: available=2000", "work J #647: generated=2000 pending=0 reserved=0 "
                          "consumed=0 released=2000 reasons={GATE_OFF=2000} error=0",
                          "conversion #660: slices=0", "patches #647: 1", "closure #647: state=VALIDATED"])
        ledger = {"generated": 2000, "pending": 0, "reserved": 0, "consumed": 0, "released": {"gate_off": 2000}}
        self.assertEqual([], driver.inspection_errors(text, "ce-1-2", ledger))
        self.assertTrue(driver.inspection_errors(text.replace("ce-1-2", "ce-1-3"), "ce-1-2", ledger))
        self.assertTrue(driver.inspection_errors(text.replace("error=0", "error=1"), "ce-1-2", ledger))
        self.assertTrue(driver.inspection_errors(text.replace("kinematics #646", "missing"), "ce-1-2", ledger))
        self.assertTrue(driver.inspection_errors(text.replace("released=2000", "released=1"), "ce-1-2", ledger))


if __name__ == "__main__":
    unittest.main()
