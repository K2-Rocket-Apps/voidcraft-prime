"""Checks scripts/render-five-class-weapons.py: the supercapital and strategic weapon and defence models.

    python3 -m unittest scripts/test_five_class_weapons.py -v

`test_five_class_models.py` holds every family with its own model to the shared rules (closed shape, one pixel size,
how far a part may stand out, the quad budget). This holds these thirteen to what makes them worth having.
"""

import contextlib
import io
import sys
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import five_class_models as kit  # noqa: E402

FAMILIES = ("beam_mount", "phaser_array", "pointdefense_mount", "launcher_mount", "nullstar_launcher", "spinal_mount",
            "launcher_magazine", "decoy_launcher", "jammer_array", "tractor_emitter", "shield_emitter",
            "hull_field_emitter", "cloaking_device")


def reach(quads):
    """How far a model stands out of its front, in pixels."""
    return max(-p[2] for quad in quads for p in quad.points)


class WeaponModelsTest(unittest.TestCase):

    @classmethod
    def setUpClass(cls):
        cls.script = kit.load_script("render-five-class-weapons.py")
        cls.generator = kit.load_script("render-five-class-textures.py")
        cls.builds = cls.script.builds()

    def pairs(self):
        for family in FAMILIES:
            yield family, self.builds[family, kit.SUPERCAPITAL], self.builds[family, kit.STRATEGIC]

    def test_all_thirteen_families_have_a_model_of_their_own(self):
        self.assertEqual(set(FAMILIES), {family for family, _ in self.builds})
        self.assertLessEqual(set(FAMILIES), set(self.generator.OWN_MODELS),
                             "or the flat generator would overwrite them")

    def test_the_committed_files_are_what_the_script_writes(self):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = kit.run(self.script.outputs(), ["--check"])
        self.assertEqual(0, code, out.getvalue())

    def test_no_part_is_a_painted_cube_any_more(self):
        for family in FAMILIES:
            for grade in kit.GRADES:
                model = kit.load_model(kit.block_name(family, grade))
                self.assertGreater(len(model["elements"]), 10, f"{family} {grade}")
                self.assertGreaterEqual(reach(kit.model_quads(model)), 1, f"{family} {grade} stands out of its hull")

    def test_strategic_has_more_of_the_working_part_and_reaches_further(self):
        for family, supercapital, strategic in self.pairs():
            part, few, many = self.script.WORKING[family]
            self.assertEqual(few, supercapital.count(part), f"{family}: {part} in supercapital")
            self.assertEqual(many, strategic.count(part), f"{family}: {part} in strategic")
            self.assertGreater(many, few, f"{family}: a bigger class has more {part}, not the same part repainted")
            self.assertGreaterEqual(reach(strategic.quads_for_preview()), reach(supercapital.quads_for_preview()), family)
            if kit.turns(family):
                self.assertGreater(reach(strategic.quads_for_preview()), reach(supercapital.quads_for_preview()), family)

    def test_the_outline_alone_tells_the_two_classes_and_the_plain_cube_apart(self):
        cube = [1.0 if 8 <= x < 40 and 8 <= y < 40 else None for y in range(48) for x in range(48)]
        for family, *pair in self.pairs():
            looks = [cube]
            for build in pair:
                image = kit.render(build.quads_for_preview(), kit.View(90, 0, 2 / 3), 48, samples=1)
                looks.append([1.0 if p[3] else None for row in image for p in row])
            for one, two in ((0, 1), (0, 2), (1, 2)):
                self.assertGreater(kit.difference(looks[one], looks[two]), 0.02, f"{family}: {one} against {two}")

    def test_a_part_buried_in_a_hull_draws_nothing(self):
        for (family, grade), build in self.builds.items():
            left = kit.placed(build.quads_for_preview(), hidden=kit.DIRECTIONS)
            self.assertEqual(0, len(left), f"{family} {grade}")

    def test_a_part_set_in_a_hull_draws_its_front_only(self):
        for (family, grade), build in self.builds.items():
            left = kit.placed(build.quads_for_preview(), hidden=("up", "down", "east", "west", "south"))
            limit = build.budget - 10 if kit.turns(family) else 40
            self.assertLessEqual(len(left), limit, f"{family} {grade}")

    def test_only_lamps_ignore_the_light_from_above(self):
        for (family, grade), build in self.builds.items():
            elements = build.json()["elements"]
            bright = [e for e in elements if e.get("shade") is False]
            self.assertEqual(len(build.lamps), len(bright), f"{family} {grade}")
            self.assertTrue(bright, f"{family} {grade} has no lit part at all")

    def test_the_same_model_is_the_same_bytes(self):
        again = self.script.builds()
        for key in ((FAMILIES[0], kit.SUPERCAPITAL), (FAMILIES[-1], kit.STRATEGIC)):
            self.assertEqual(self.builds[key].files(), again[key].files())


class ShadingTest(unittest.TestCase):
    """The baked light: these models are drawn without Minecraft's smooth light, so their textures carry it."""

    def setUp(self):
        self.script = kit.load_script("render-five-class-weapons.py")

    def plate_with(self, *proud, lamp=False):
        part = self.script.Part("test_part", kit.STRATEGIC, budget=40, family="beam_mount")
        part.box((0, 0, 0), (16, 16, 16), self.script.flat((100, 100, 100)))
        for start, end in proud:
            (part.lamp if lamp else part.box)(start, end, (255, 0, 0) if lamp else self.script.flat((100, 100, 100)))
        return part.painted(0, "north")

    def test_a_plate_is_darker_where_another_part_meets_it(self):
        rows = self.plate_with(((4, 4, -3), (12, 12, 0)))
        self.assertLess(rows[8][3][0], 90, "one pixel beside the part")
        self.assertEqual((100, 100, 100), rows[1][15][:3], "and as it was far from it")

    def test_a_lamp_lights_the_plate_round_it_in_its_own_colour(self):
        rows = self.plate_with(((7, 7, -2), (9, 9, 0)), lamp=True)
        red, green, _, _ = rows[8][5]
        self.assertGreater(red, green + 20)
        far = rows[1][15]
        self.assertEqual(far[0], far[1])

    def test_a_turned_part_casts_its_shadow_where_it_stands(self):
        part = self.script.Part("test_part", kit.STRATEGIC, budget=40, family="beam_mount")
        grey = self.script.flat((100, 100, 100))
        part.box((0, 0, 0), (16, 16, 16), grey)
        part.box((2, 7, -2), (14, 9, 0), grey, turn=("z", 45, (8, 8, 0)), cull="north")
        rows = part.painted(0, "north")
        self.assertEqual((100, 100, 100), rows[8][2][:3], "nothing stands at its unturned end")
        self.assertLess(min(rows[y][x][0] for y in range(3, 6) for x in range(3, 6)), 90)
        self.assertEqual((100, 100, 100), rows[13][3][:3], "and it leans one way only")


if __name__ == "__main__":
    unittest.main()
