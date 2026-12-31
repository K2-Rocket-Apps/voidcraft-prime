"""Checks scripts/render-five-class-textures.py: what it writes, what it leaves alone, and its --check.

    python3 -m unittest scripts/test_five_class_textures.py -v
"""

import contextlib
import importlib.util
import io
import re
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent


def load():
    spec = importlib.util.spec_from_file_location("five_class_textures", HERE / "render-five-class-textures.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def names(files):
    """The file names (without folders) a set of outputs writes."""
    return {path.name for path in files}


class OwnModelsTest(unittest.TestCase):
    """A family that has its own model is named in one list, and this script then writes nothing for it."""

    def setUp(self):
        self.script = load()

    def test_the_list_only_names_graded_families_once_each(self):
        own = self.script.OWN_MODELS
        self.assertEqual(sorted(set(own)), sorted(own), "a family is listed twice")
        self.assertLessEqual(set(own), set(self.script.FAMILIES))

    def test_a_listed_family_gets_no_file_and_every_other_family_keeps_all_of_its_own(self):
        everything = self.script.outputs(own_models=())
        for family in ("launcher_magazine", "warp_coil", "transporter_core", "flak_cannon"):
            kept = self.script.outputs(own_models=(family,))
            pattern = re.compile(rf"{family}(_[a-z0-9]+)*_(supercapital|strategic)(_[a-z0-9]+)*\.(json|png)$")
            self.assertTrue([n for n in names(everything) if pattern.match(n)], f"{family} is not generated at all")
            self.assertEqual([], [n for n in names(kept) if pattern.match(n)], f"{family} is still overwritten")
            missing = {n for n in names(everything) - names(kept) if not pattern.match(n)}
            self.assertEqual(set(), missing, f"skipping {family} dropped another family's files")
            for path, data in kept.items():
                self.assertEqual(everything[path], data, path.name)

    def test_a_texture_two_families_share_is_written_until_both_have_their_own_model(self):
        shared = {"main_engine_side_supercapital.png", "main_engine_side_strategic.png"}
        self.assertLessEqual(shared, names(self.script.outputs(own_models=())),
                             "the main and lift engines share the main engine's side texture")
        self.assertLessEqual(shared, names(self.script.outputs(own_models=("main_engine",))))
        self.assertEqual(set(), shared & names(self.script.outputs(own_models=("main_engine", "lift_engine"))))

    def test_an_unknown_family_is_refused(self):
        with self.assertRaises(ValueError):
            self.script.outputs(own_models=("flak_canon",))


class CheckTest(unittest.TestCase):
    """--check changes nothing and fails when a committed file is not what the script writes."""

    def setUp(self):
        self.script = load()

    def run_main(self, *arguments):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = self.script.main(list(arguments))
        return code, out.getvalue()

    def test_the_committed_assets_are_what_the_script_writes(self):
        code, output = self.run_main("--check")
        self.assertEqual(0, code, output)

    def test_a_changed_and_a_missing_file_are_both_reported(self):
        files = self.script.outputs()
        with tempfile.TemporaryDirectory() as folder:
            moved = {Path(folder) / path.name: data for path, data in files.items()}
            for path, data in moved.items():
                path.write_bytes(data)
            self.assertEqual([], self.script.stale(moved))
            changed, gone = sorted(moved)[:2]
            changed.write_bytes(b"{}")
            gone.unlink()
            self.assertEqual([changed, gone], self.script.stale(moved))

    def test_a_listed_family_must_still_have_its_files(self):
        self.assertEqual([], self.script.missing_own_models(("launcher_magazine",)))
        self.script.FAMILIES = self.script.FAMILIES + ("not_a_block",)
        self.assertEqual(6, len(self.script.missing_own_models(("not_a_block",))),
                         "a blockstate, a block model and an item model in each class")


if __name__ == "__main__":
    unittest.main()
