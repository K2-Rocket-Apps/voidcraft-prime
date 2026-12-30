"""Checks scripts/five_class_models.py, and holds the supercapital and strategic models to the rules it states.

    python3 -m unittest scripts/test_five_class_models.py -v
"""

import colorsys
import contextlib
import copy
import io
import itertools
import json
import math
import re
import sys
import tempfile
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

    def test_diagonal_rotations_match_the_baked_model_coordinates_exactly(self):
        # A single ulp can move a shadow probe across a face, changing the UV packing and atlas.
        for sign in (-1, 1):
            self.assertEqual((0.7071067811865476, sign * 0.7071067811865475, 0),
                             kit._turned((1, 0, 0), "z", sign * 45, (0, 0, 0)))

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

    def test_short_faces_fill_the_space_beside_tall_ones(self):
        """Rows alone waste what is under each row's shorter faces, and turned down models that fit with room to spare."""
        def picture(width, height, tone):
            return tuple(((tone, 0, 0, 255),) * width for _ in range(height))
        pictures = {picture(8, 16, 0): [(0, "north")]}
        pictures.update({picture(8, 4, tone): [(tone, "north")] for tone in range(1, 5)})
        places = kit.Model("test_part", kit.STRATEGIC, budget=40, atlas=16)._pack(pictures)
        taken = [(x + dx, y + dy) for face, (x, y) in places.items() for dy in range(len(face))
                 for dx in range(len(face[0]))]
        self.assertEqual(sorted(itertools.product(range(16), repeat=2)), sorted(taken), "each pixel is used once")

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
        half = 6 * math.tan(math.radians(22.5))

        def stave(turn=None):
            model = kit.Model("test_part", kit.STRATEGIC, budget=40)
            model.box((0, 0, 0), (16, 16, 16), flat)
            model.box((8 - half, 13, -3), (8 + half, 14, 0), flat, "stave", skip=("west",))
            if turn:
                for side in (-1, 1):
                    model.box((8 - half, 13, -2.99), (8 + half, 14, 0), flat, "turned", cull="north",
                              skip=("east" if side * turn > 0 else "west",), turn=("z", side * turn, (8, 8, 8)))
            return model
        self.found(stave(), "no face west")
        covered = stave(45)
        self.assertEqual([], covered.problems())
        self.assertNotIn("east", covered.json()["elements"][1]["faces"], "that end was not skipped by hand")

    def test_a_face_left_out_of_a_turned_part_must_be_covered(self):
        """A cap on a post, both turned: the cap's underside shows sky wherever it is wider than the post."""
        def cap(wider, skip, over=0.0):
            model = kit.Model("test_part", kit.STRATEGIC, budget=40)
            model.box((0, 0, 0), (16, 16, 16), flat)
            turn = ("z", 45, (8, 8, 8))
            model.box((6, 6, -3), (10, 10, 0), flat, "post", skip=("south", "north"), cull="north", turn=turn)
            model.box((6 - wider, 6 - wider, -4), (10 + wider, 10 + wider, -3 - over), flat, "cap", skip=skip,
                      cull="north", turn=turn)
            return model
        self.found(cap(0.3, ("south",)), "can be seen")
        self.found(cap(0.0625, ("south",)), "can be seen")
        self.found(cap(0, ("south",), over=0.2), "can be seen")
        for closed in (cap(0.3, ()), cap(0, ("south",))):
            self.assertEqual([], [p for p in closed.problems() if "can be seen" in p])

    def test_a_face_left_out_deep_in_a_closed_part_is_no_gap(self):
        model = kit.Model("test_part", kit.STRATEGIC, budget=60)
        for start, end in (((0, 0, 8), (16, 16, 16)), ((0, 0, 0), (16, 2, 8)), ((0, 14, 0), (16, 16, 8)),
                           ((0, 2, 0), (2, 14, 8)), ((14, 2, 0), (16, 14, 8))):
            model.box(start, end, flat)
        model.box((5, 5, 3), (11, 11, 7.5), flat, "standing on the back of the bay", skip=("south",), cull="north",
                  turn=("z", 45, (8, 8, 8)))
        self.assertEqual([], [p for p in model.problems() if "can be seen" in p],
                         "nobody can look at the back of something from in front of it")

    def test_a_turned_box_closes_a_recess_only_where_it_fills_it(self):
        """A crystal that stands turned in the middle of a block is what its bays end on, if it leaves no way past."""
        def lantern(reach):
            model = kit.Model("test_part", kit.STRATEGIC, budget=80)
            model.box((0, 0, 0), (16, 4, 16), flat)
            model.box((0, 12, 0), (16, 16, 16), flat)
            for x, z in itertools.product((0, 13), repeat=2):
                model.box((x, 4, z), (x + 3, 12, z + 3), flat)
            half = reach / math.sqrt(2)
            for x, z, cull in ((8, 3, "north"), (8, 13, "south"), (3, 8, "west"), (13, 8, "east")):
                model.box((x - half, 4, z - half), (x + half, 12, z + half), flat, turn=("y", 45, (x, 0, z)), cull=cull,
                          skip=("up", "down"))
            return kit.problems(model.json(), occludes=True, rules=("holes",))

        self.assertEqual([], [problem for problem in lantern(5) if "see through" in problem])
        self.assertTrue([problem for problem in lantern(4.5) if "see through" in problem])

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
        self.assertEqual({}, holes)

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


class ClassStepTest(unittest.TestCase):
    """Each class must look like more of the machine than the one below it, not the same machine in other colours."""

    FRONT = kit.View(0, 0, 0.56)
    AMBER = staticmethod(lambda hue, saturation, value: 0.07 < hue < 0.17 and saturation > 0.3 and value > 0.6)
    BLUE = staticmethod(lambda hue, saturation, value: 0.54 < hue < 0.66 and saturation > 0.3 and value > 0.5)
    # The cloak's own violet and its white-hot middle, but not the supercapital class band, which is paler and duller.
    VIOLET = staticmethod(lambda hue, saturation, value: 0.68 < hue < 0.82 and (
        saturation > 0.35 and value > 0.35 or saturation > 0.12 and value > 0.9))

    def share(self, family, grade, wanted):
        """How much of a block's front shows a colour, seen square on, and how tall the coloured part is in pixels."""
        rows = kit.render(kit.block_quads(family, grade), self.FRONT, 160, samples=1)
        found = [y for y, row in enumerate(rows) for pixel in row
                 if pixel[3] > 127 and wanted(*colorsys.rgb_to_hsv(*(c / 255 for c in pixel[:3])))]
        solid = sum(pixel[3] > 127 for row in rows for pixel in row)
        return len(found) / solid, (max(found) - min(found) + 1) * 16 / (160 * self.FRONT.zoom) if found else 0

    def test_a_field_s_crystal_and_a_cloak_s_core_grow_with_the_class(self):
        for family, wanted in (("hull_field_emitter", self.BLUE), ("cloaking_device", self.VIOLET)):
            capital, _ = self.share(family, "capital", wanted)
            supercapital, tall = self.share(family, kit.SUPERCAPITAL, wanted)
            strategic, taller = self.share(family, kit.STRATEGIC, wanted)
            self.assertGreaterEqual(supercapital, capital, family)
            self.assertGreater(strategic, supercapital, family)
            self.assertGreaterEqual(taller, tall, family)

    def test_fire_and_power_grow_from_supercapital_to_strategic(self):
        for family in ("reactor_core", "main_engine", "thruster", "lift_engine"):
            capital, _ = self.share(family, "capital", self.AMBER)
            supercapital, _ = self.share(family, kit.SUPERCAPITAL, self.AMBER)
            strategic, _ = self.share(family, kit.STRATEGIC, self.AMBER)
            self.assertGreater(strategic, supercapital, family)
            self.assertGreaterEqual(strategic, capital, family)

    def test_the_outline_alone_tells_strategic_from_supercapital(self):
        """The checkers measured families at 3.7% to 5.2%, which nobody could tell apart by shape."""
        alike = {}
        for family in kit.BUDGETS:
            looks = []
            for grade in kit.GRADES:
                image = kit.render(kit.block_quads(family, grade), kit.PROFILE, 110, samples=1)
                looks.append([1.0 if pixel[3] else None for row in image for pixel in row])
            apart = kit.difference(*looks)
            if apart <= 0.06:
                alike[family] = round(apart, 3)
        self.assertEqual({}, alike)


class SheetTest(unittest.TestCase):
    """The pictures `scripts/five_class_models.py sheet` and `overview` write for a person to look at."""

    def test_the_sheet_command_draws_every_family_there_is(self):
        with tempfile.TemporaryDirectory() as folder, contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, kit.main(["sheet", folder], size=16))
            self.assertEqual({f"{family}.png" for family in kit.BUDGETS}, {p.name for p in Path(folder).iterdir()})

    def test_the_overview_command_draws_every_family_there_is(self):
        with tempfile.TemporaryDirectory() as folder, contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, kit.main(["overview", folder], size=16))
            self.assertEqual(["overview.png"], [p.name for p in Path(folder).iterdir()])

    def test_a_flak_cannon_is_drawn_with_the_turret_its_class_has(self):
        flak = kit.load_script("render-five-class-flak.py")
        for grade in kit.CLASSES:
            alone = kit.model_quads(kit.load_model(kit.state_models("flak_cannon", grade)[0]))
            turret = len(kit.block_quads("flak_cannon", grade)) - len(alone)
            self.assertGreater(turret, 20, grade or "standard")
            if grade in kit.GRADES:
                self.assertEqual(flak.TURRETS[grade].count(flak.NEAR), turret, grade)


class BuildTest(unittest.TestCase):

    def test_the_build_runs_every_five_class_script_s_check_and_every_test(self):
        """A check the build does not run lets the committed models and their scripts drift apart."""
        build = (HERE.parent / "build.gradle").read_text(encoding="utf-8")
        tasks = dict(re.findall(r'tasks\.register\("(\w+)", Exec\) \{(.*?)\n\}', build, re.S))
        gate = set(re.findall(r'tasks\.named\("(\w+)"\)', tasks["checkAssetPipeline"]))
        run = "".join(tasks[name] for name in gate)
        wanted = [f'"scripts/{path.name}", "--check"' for path in HERE.glob("render-five-class-*.py")]
        wanted += [f'"-p", "{path.name}"' for path in HERE.glob("test_five_class_*.py")]
        self.assertEqual([], sorted(command for command in wanted if command not in run))


if __name__ == "__main__":
    unittest.main()
