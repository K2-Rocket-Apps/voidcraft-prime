"""Checks scripts/five_class_models.py, and holds the supercapital and strategic models to the rules it states.

    python3 -m unittest scripts/test_five_class_models.py -v
"""

import copy
import itertools
import json
import sys
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import five_class_models as kit  # noqa: E402

GREY = (90, 90, 96, 255)


def flat(face):
    """A paint of one colour, a pixel a texel."""
    return kit.Paint(face.width, face.height, GREY)


def cube(**options):
    model = kit.Model("test_part", kit.STRATEGIC, budget=6, **options)
    model.box((0, 0, 0), (16, 16, 16), flat)
    return model


def tub(depth_to=3):
    """A full cube with a recess in its front that keeps a two-pixel rim: closed on every other side."""
    model = kit.Model("test_part", kit.STRATEGIC, budget=40)
    model.box((0, 0, depth_to), (16, 16, 16), flat)
    model.box((0, 0, 0), (16, 2, depth_to), flat)
    model.box((0, 14, 0), (16, 16, depth_to), flat)
    model.box((0, 2, 0), (2, 14, depth_to), flat)
    model.box((14, 2, 0), (16, 14, depth_to), flat)
    return model


class ModelTest(unittest.TestCase):

    def test_a_cube_is_six_faces_each_culled_by_its_own_neighbour(self):
        elements = cube().json()["elements"]
        self.assertEqual(1, len(elements))
        self.assertEqual(set(kit.DIRECTIONS), set(elements[0]["faces"]))
        for direction, face in elements[0]["faces"].items():
            self.assertEqual(direction, face["cullface"])
        self.assertEqual([], cube().problems())

    def test_faces_another_box_hides_are_left_out(self):
        model = kit.Model("test_part", kit.STRATEGIC, budget=40)
        model.box((0, 0, 0), (16, 8, 16), flat)
        model.box((0, 8, 0), (16, 16, 16), flat)
        self.assertEqual(10, model.quads(), "the two faces between the halves are never seen")
        self.assertEqual([], model.problems())

    def test_every_face_has_pixels_of_its_own_at_one_size(self):
        model = kit.Model("test_part", kit.SUPERCAPITAL, budget=40, atlas=64)
        model.box((0, 0, 0), (16, 16, 16), flat)
        model.box((3, 4, -2), (12.5, 9, 0), flat, cull="north")
        for element in model.json()["elements"]:
            for direction, face in element["faces"].items():
                width, height = kit.face_size(element["from"], element["to"], direction)
                u0, v0, u1, v1 = [value * 64 / 16 for value in face["uv"]]
                self.assertAlmostEqual(width, u1 - u0)
                self.assertAlmostEqual(height, v1 - v0)

    def test_the_paint_lands_the_right_way_round(self):
        def arrow(face):
            paint = kit.Paint(face.width, face.height, GREY)
            paint.put(0, 0, (255, 0, 0, 255))
            return paint
        model = kit.Model("test_part", kit.STRATEGIC, budget=6, atlas=64)
        model.box((0, 0, 0), (16, 16, 16), arrow)
        image = kit.render(model.quads_for_preview(), kit.View(yaw=0, pitch=0, zoom=1.0), 32, samples=1)
        # Looking straight at the front, its top left pixel is the paint's (0, 0).
        self.assertGreater(image[0][0][0], 150, image[0][0])
        self.assertLess(image[0][31][0], 100, image[0][31])
        self.assertLess(image[31][0][0], 100, image[31][0])

    def test_a_texture_too_small_for_its_faces_is_refused(self):
        model = kit.Model("test_part", kit.STRATEGIC, budget=40, atlas=16)
        model.box((0, 0, 0), (16, 16, 16), lambda face: kit.Paint(face.width, face.height,
                                                                  (kit.DIRECTIONS.index(face.direction), 0, 0, 255)))
        with self.assertRaises(ValueError):
            model.json()

    def test_the_same_model_is_the_same_bytes(self):
        first, second = tub(), tub()
        self.assertEqual(first.json(), second.json())
        self.assertEqual(kit.png_bytes(first.texture()), kit.png_bytes(second.texture()))


class ProblemsTest(unittest.TestCase):

    def found(self, model, word):
        problems = model if isinstance(model, list) else model.problems()
        self.assertTrue([p for p in problems if word in p], f"expected '{word}' in {problems}")

    def test_a_recess_with_a_rim_is_closed(self):
        self.assertEqual([], tub().problems())

    def test_a_recess_open_on_two_sides_shows_the_neighbour_missing(self):
        model = kit.Model("test_part", kit.STRATEGIC, budget=40)
        model.box((0, 0, 3), (16, 16, 16), flat)
        model.box((0, 0, 0), (16, 13, 3), flat)
        self.found(model, "see through")
        open_block = kit.Model("test_part", kit.STRATEGIC, budget=40, occludes=False)
        open_block.box((0, 0, 3), (16, 16, 16), flat)
        open_block.box((0, 0, 0), (16, 13, 3), flat)
        self.assertEqual([], open_block.problems(), "a block that hides nothing may be any shape")

    def test_a_missing_face_and_a_doubled_face_are_found(self):
        json_model = tub().json()
        broken = copy.deepcopy(json_model)
        del broken["elements"][0]["faces"]["north"]
        self.found(kit.problems(broken, budget=40, atlas=64), "no face")
        doubled = kit.Model("test_part", kit.STRATEGIC, budget=40)
        doubled.box((0, 0, 0), (16, 16, 16), flat)
        doubled.box((4, 4, 0), (12, 12, 8), flat)
        self.found(doubled, "two faces")

    def test_a_stretched_texture_is_found(self):
        json_model = cube().json()
        json_model["elements"][0]["faces"]["north"]["uv"] = [0, 0, 16, 16]
        self.found(kit.problems(json_model, budget=6, atlas=64), "pixel size")

    def test_a_wall_culled_by_the_wrong_neighbour_is_found(self):
        json_model = tub().json()
        walls = [e["faces"]["east"] for e in json_model["elements"] if e["to"][0] == 2]
        self.assertEqual(1, len(walls))
        walls[0]["cullface"] = "east"
        self.found(kit.problems(json_model, budget=40, atlas=64), "culled")

    def test_a_plate_that_stands_proud_stays_over_its_own_face(self):
        good = cube()
        good.budget = 20
        good.box((2, 4, -2), (14, 10, 0), flat, cull="north")
        self.assertEqual([], good.problems())
        wide = cube()
        wide.budget = 20
        wide.box((-1, 4, -2), (14, 10, 0), flat, cull="north")
        self.found(wide, "corner")

    def test_how_far_a_part_may_stand_out_depends_on_who_walks_past_it(self):
        def reaching(pixels, family):
            model = kit.Model("test_part", kit.STRATEGIC, budget=20, family=family)
            model.box((0, 0, 0), (16, 16, 16), flat)
            return [p for p in model.box((2, 4, -pixels), (14, 10, 0), flat).problems() if "stands" in p]
        for family, limit in (("beam_mount", kit.PROUD_OUTSIDE), ("transporter_core", kit.PROUD_INSIDE),
                              ("power_storage", kit.PROUD_SIDE)):
            self.assertEqual([], reaching(limit, family))
            self.found(reaching(limit + 1, family), "stands")

    def test_a_proud_part_must_be_lit_by_the_side_it_stands_on(self):
        json_model = kit.casing("test_part", kit.STRATEGIC, budget=200).json()
        self.assertIs(False, json_model["ambientocclusion"])
        del json_model["ambientocclusion"]
        self.found(kit.problems(json_model, budget=200, atlas=64), "ambientocclusion")

    def test_a_face_a_turned_box_covers_is_neither_drawn_nor_missed(self):
        """An eight-sided ring: the ends of its straight staves lie inside the staves turned 45 degrees."""
        def stave(turn=None):
            model = kit.Model("test_part", kit.STRATEGIC, budget=40)
            model.box((0, 0, 0), (16, 16, 16), flat)
            model.box((5.5, 13, -3), (10.5, 14, 0), flat, "stave", skip=("west",))
            if turn:
                for side in (-1, 1):
                    model.box((5.5, 13, -2.9), (10.5, 14, 0), flat, "turned", skip=("east", "west"), cull="north",
                              turn=("z", side * turn, (8, 8, 8)))
            return model
        self.found(stave(), "no face west")
        covered = stave(45)
        self.assertEqual([], covered.problems())
        self.assertNotIn("east", covered.json()["elements"][1]["faces"], "that end was not skipped by hand")

    def test_the_budget_is_held(self):
        model = tub()
        model.budget = 7
        self.found(model, "budget")

    def test_only_the_angles_minecraft_draws(self):
        model = cube()
        model.budget = 12
        with self.assertRaises(ValueError):
            model.box((4, 4, -2), (12, 12, 0), flat, cull="north", turn=("y", 30, (8, 8, 0)))
        model.box((4, 4, -2), (12, 12, 0), flat, cull="north", turn=("y", 22.5, (8, 8, 0)))
        self.assertEqual(22.5, model.json()["elements"][1]["rotation"]["angle"])


class MovingPartTest(unittest.TestCase):
    """A part a renderer draws in its own place, such as the flak turret, rather than a block's baked model."""

    def test_it_may_be_longer_than_a_block_but_keeps_the_other_rules(self):
        barrel = kit.Model("test_barrel", kit.STRATEGIC, budget=6, moving=True)
        barrel.box((7, 7, -9), (9, 9, 8), flat)
        self.assertEqual([], barrel.problems())
        self.assertTrue(all("cullface" not in face for face in barrel.json()["elements"][0]["faces"].values()))
        self.assertEqual(6, barrel.quads())
        barrel.box((7, 7, -8), (9, 9, -4), flat)
        self.assertTrue([p for p in barrel.problems() if "two faces" in p], "boxes may still not share a face")

    def test_a_turret_is_posed_as_its_renderer_poses_it(self):
        barrel = kit.Model("test_barrel", kit.STRATEGIC, budget=6, moving=True)
        barrel.box((7, 7, -8), (9, 9, 8), flat)
        raised = [p for q in kit.posed(barrel.quads_for_preview(), elevation=45) for p in q.points]
        tip = min(raised, key=lambda p: p[2])
        self.assertGreater(tip[1], 17, "the muzzle, which points north, goes up")
        turned = [p for q in kit.posed(barrel.quads_for_preview(), yaw=90) for p in q.points]
        self.assertLess(min(p[0] for p in turned), -7, "and a quarter turn points it west")


class MarksTest(unittest.TestCase):

    def test_every_material_is_a_colour_the_class_already_has(self):
        """From its committed textures, or a constant its bands and hull plates are painted from."""
        generator = kit.load_script("render-five-class-textures.py")
        painted = {value for name, value in vars(generator).items()
                   if name.isupper() and isinstance(value, tuple) and len(value) == 3 and isinstance(value[0], int)}
        for grade in kit.GRADES:
            seen = set(painted)
            for path in sorted(kit.TEXTURES.glob(f"*{grade}*.png")):
                seen |= {pixel[:3] for row in kit.read_png(path) for pixel in row if pixel[3] == 255}
            strange = {name: "#%02X%02X%02X" % colour for name, colour in kit.PALETTES[grade]._asdict().items()
                       if colour not in seen}
            self.assertEqual({}, strange, grade)

    def test_the_band_is_the_one_the_flat_textures_carry(self):
        generator = kit.load_script("render-five-class-textures.py")
        plain = [[GREY] * 16 for _ in range(16)]
        for grade in kit.GRADES:
            theirs = generator.marked(plain, grade)
            ours = kit.Paint(16, 16, GREY)
            kit.class_band(ours, grade)
            for y in range(9, 14):
                self.assertEqual([p[:3] for p in theirs[y][2:14]], [p[:3] for p in ours.rows[y][2:14]],
                                 f"{grade} row {y}")

    def test_the_band_follows_a_plate_of_another_size(self):
        for grade, runs in ((kit.SUPERCAPITAL, [2, 2]), (kit.STRATEGIC, [4])):
            for width, height in ((12, 6), (8, 5), (24, 32)):
                paint = kit.Paint(width, height, GREY)
                kit.class_band(paint, grade, top=0)
                lit = [paint.rows[y][1] != GREY for y in range(height)]
                measured = [len(list(group)) for on, group in itertools.groupby(lit) if on]
                self.assertEqual(runs, measured, f"{grade} on {width}x{height}")


class CasingTest(unittest.TestCase):

    def test_the_shared_casing_is_sound_in_both_classes(self):
        for grade in kit.GRADES:
            model = kit.casing("test_part", grade, budget=kit.CASING_QUADS[grade])
            self.assertEqual([], model.problems(), grade)
            self.assertEqual(kit.CASING_QUADS[grade], model.quads(), grade)

    def test_the_casing_keeps_its_marks_at_the_transporter_s_finer_pixels(self):
        for grade in kit.GRADES:
            model = kit.casing("test_part", grade, family="transporter_core")
            self.assertEqual([], model.problems(), grade)
            self.assertEqual(128, len(model.texture()))
        belt = kit.armour(GREY, band=0)(kit.Face("north", 28, 8, kit.STRATEGIC, 2))
        plain = kit.armour(GREY)(kit.Face("north", 28, 8, kit.STRATEGIC, 2))
        self.assertEqual(8, sum(1 for y in range(8) if belt.rows[y][3] != plain.rows[y][3]), "4 pixels are 8 texels")

    def test_the_casing_for_a_block_that_never_turns_is_the_same_from_all_four_sides(self):
        for grade in kit.GRADES:
            model = kit.pod("test_part", grade, family="power_storage")
            self.assertEqual([], model.problems(), grade)
            self.assertEqual(kit.POD_QUADS[grade], model.quads(), grade)
            model.box((5, 5, -1), (11, 11, 0), flat, "a lamp on the north wall only")
            self.assertTrue([p for p in model.problems() if "never turns" in p], model.problems())

    def test_which_blocks_turn_is_read_from_their_blockstates(self):
        self.assertTrue(kit.turns("beam_mount"))
        self.assertTrue(kit.turns("warp_coil"))
        self.assertFalse(kit.turns("power_storage"))
        self.assertFalse(kit.turns("reactor_core"), "it has a heat state but no facing")

    def test_the_examples_are_sound(self):
        for grade in kit.GRADES:
            self.assertEqual([], kit.example(grade).problems())

    def test_a_buried_casing_draws_nothing(self):
        for grade in kit.GRADES:
            for element in kit.casing("test_part", grade, budget=200).json()["elements"]:
                for face in element["faces"].values():
                    self.assertIn("cullface", face)

    def test_the_two_classes_have_their_own_outline(self):
        looks = []
        for grade in kit.GRADES:
            quads = kit.casing("test_part", grade, budget=200).quads_for_preview()
            image = kit.render(quads, kit.PROFILE, 64, samples=1)
            looks.append([1.0 if p[3] else None for row in image for p in row])
        self.assertGreater(kit.difference(*looks), 0.05, "their outlines from the side tell them apart")


class FamilyFilesTest(unittest.TestCase):

    def test_a_family_gets_every_file_the_flat_generator_wrote_for_it(self):
        generator = kit.load_script("render-five-class-textures.py")
        for family in generator.FAMILIES:
            for grade in kit.GRADES:
                models = [kit.pod(name, grade, budget=100) for name in kit.state_models(family, grade)]
                block = kit.block_name(family, grade)
                icon = kit.Model(block, grade, budget=6, moving=True, texture=f"{block}_item")
                icon.box((0, 0, 0), (16, 16, 16), flat)
                files = kit.family_files(family, grade, models, item=icon if family == "flak_cannon" else None)
                needed = {kit.STATES / f"{block}.json", kit.MODELS / f"{block}.json", kit.ITEMS / f"{block}.json"}
                self.assertLessEqual(needed | {kit.MODELS / f"{model.name}.json" for model in models}, set(files))
                self.assertEqual((kit.STATES / f"{block}.json").read_bytes(), files[kit.STATES / f"{block}.json"],
                                 "the block keeps its states")

    def test_the_inventory_shows_the_same_state_as_before(self):
        generator = kit.load_script("render-five-class-textures.py")
        flat_files = generator.outputs(own_models=())
        for family in set(generator.FAMILIES) - {"flak_cannon"}:
            for grade in kit.GRADES:
                models = [kit.pod(name, grade, budget=100) for name in kit.state_models(family, grade)]
                item = kit.ITEMS / f"{kit.block_name(family, grade)}.json"
                self.assertEqual(json.loads(flat_files[item]),
                                 json.loads(kit.family_files(family, grade, models)[item]), family)

    def test_the_flak_cannon_s_inventory_picture_is_a_model_with_its_turret(self):
        base = kit.Model("flak_cannon_strategic", kit.STRATEGIC, family="flak_cannon")
        base.box((0, 0, 8), (16, 16, 16), flat)
        with self.assertRaisesRegex(ValueError, "inventory"):
            kit.family_files("flak_cannon", kit.STRATEGIC, [base])
        icon = kit.Model("flak_cannon_strategic", kit.STRATEGIC, budget=6, moving=True,
                         texture="flak_cannon_item_strategic")
        icon.box((0, 0, 0), (16, 16, 16), flat)
        files = kit.family_files("flak_cannon", kit.STRATEGIC, [base], item=icon)
        written = json.loads(files[kit.ITEMS / "flak_cannon_strategic.json"])
        self.assertEqual(1, len(written["elements"]))
        self.assertEqual(json.loads((kit.ITEMS / "flak_cannon.json").read_text(encoding="utf-8"))["display"],
                         written["display"], "it sits in the hand and the slot as the standard cannon does")
        self.assertIn(kit.TEXTURES / "flak_cannon_item_strategic.png", files)

    def test_a_state_without_a_model_is_named(self):
        with self.assertRaisesRegex(ValueError, "transporter_core_strategic_active"):
            kit.family_files("transporter_core", kit.STRATEGIC,
                             [kit.pod("transporter_core_strategic", kit.STRATEGIC, budget=100)])

    def test_an_unsound_model_is_not_written(self):
        broken = kit.Model("beam_mount_strategic", kit.STRATEGIC, budget=20)
        broken.box((0, 0, 0), (16, 12, 16), flat)
        with self.assertRaisesRegex(ValueError, "see through"):
            kit.family_files("beam_mount", kit.STRATEGIC, [broken])


class CommittedModelsTest(unittest.TestCase):
    """Every supercapital and strategic model in the repository, whichever script wrote it."""

    @classmethod
    def setUpClass(cls):
        cls.generator = kit.load_script("render-five-class-textures.py")

    def test_no_block_that_hides_its_neighbours_leaves_a_hole(self):
        holes = {}
        for family in self.generator.FAMILIES:
            for grade in kit.GRADES:
                for name in kit.state_models(family, grade):
                    found = kit.problems(kit.load_model(name), occludes=kit.occludes(family), rules=("holes",))
                    if found:
                        holes.setdefault(family, f"{name}: {found[0]}")
        # The pattern buffer has been open between its posts since it was first drawn. Whoever gives it a model of its
        # own closes it and takes it out of this list; nothing may join it.
        self.assertEqual({"pattern_buffer"}, set(holes), holes)

    def test_a_family_with_its_own_model_keeps_every_rule(self):
        broken = []
        for family in self.generator.OWN_MODELS:
            for grade in kit.GRADES:
                for name in kit.state_models(family, grade):
                    found = kit.problems(kit.load_model(name), budget=kit.BUDGETS[family], family=family)
                    broken += [f"{name}: {problem}" for problem in found]
        self.assertEqual([], broken)

    def test_every_family_has_a_budget(self):
        self.assertEqual(set(self.generator.FAMILIES), set(kit.BUDGETS))

    def test_the_two_classes_read_apart_from_every_other_in_greyscale(self):
        """The contrast the five-class plan asks of `ComponentClassBandContrastTest`, which was never written in Java.

        It holds every pair with a supercapital or strategic part in it. Light against standard is older and closer
        (a Nullstar launcher's two are the same picture), and is not this test's to settle.
        """
        close = []
        for family in self.generator.FAMILIES:
            looks = {}
            for grade in kit.CLASSES:
                if kit.exists(family, grade):
                    image = kit.render(kit.block_quads(family, grade), kit.VIEWS[0], 48, samples=1)
                    looks[grade or "standard"] = [kit.luminance(p) if p[3] else None for row in image for p in row]
            for (one, a), (two, b) in itertools.combinations(looks.items(), 2):
                if two not in kit.GRADES:
                    continue
                share = kit.difference(a, b)
                if share < kit.CONTRAST_SHARE:
                    close.append(f"{family}: {one} and {two} differ on {share:.1%} of the block")
        self.assertEqual([], close)


if __name__ == "__main__":
    unittest.main()
