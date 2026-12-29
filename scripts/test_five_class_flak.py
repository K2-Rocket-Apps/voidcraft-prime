"""Checks scripts/render-five-class-flak.py: the supercapital and strategic flak turrets, their bases and items.

    python3 -m unittest scripts/test_five_class_flak.py -v
"""

import json
import math
import re
import sys
import unittest
from collections import Counter
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import five_class_models as kit  # noqa: E402

flak = kit.load_script("render-five-class-flak.py")
MOTION = kit.ROOT / "modules/voidcraft-client/src/main/java/dev/voidcraft/client/weapon/FlakTurretMotion.java"

NEAR, MID, FAR = flak.NEAR, flak.MID, flak.FAR
# A block next to the cannon starts here, and a cannon next to it turns about a point twice as far away, in pixels.
CELL = 8.0
# Where the block the cannon stands on ends, above the traverse ring, in pixels.
DECK = 8.0


def spec(grade):
    """One class's numbers in FlakTurretMotion: what the simulation and the server's shots go by."""
    found = re.search(rf"new Spec\(ComponentGrade\.{grade.upper()}, ([^)]*)\)", MOTION.read_text(encoding="utf-8"))
    numbers = [float(value) for value in found.group(1).split(",")]
    return {"barrels": int(numbers[0]), "low": numbers[3], "recoil": numbers[4]}


class FlakTurretTest(unittest.TestCase):

    def each(self):
        for grade in kit.GRADES:
            with self.subTest(grade):
                yield grade, flak.TURRETS[grade], spec(grade)

    def test_a_barrel_for_every_barrel_the_server_fires(self):
        for _, turret, motion in self.each():
            self.assertEqual(motion["barrels"], len(turret.barrels))
            self.assertEqual(len(turret.barrels), len(set(turret.barrels)), "each has a place of its own")

    def test_every_face_is_flat_and_faces_out(self):
        for _, turret, _ in self.each():
            for facet in turret.facets():
                self.assertLess(facet.bend(), 1e-6, f"{facet.name} is not flat")
                self.assertTrue(facet.convex(), f"{facet.name} is not a convex face")

    def test_a_pixel_is_the_same_size_on_every_face(self):
        for _, turret, _ in self.each():
            for facet in turret.facets():
                corners, uvs = facet.points, [(u * turret.atlas, v * turret.atlas) for u, v in facet.uvs]
                for i in range(4):
                    long = math.dist(corners[i], corners[(i + 1) % 4])
                    self.assertAlmostEqual(long, math.dist(uvs[i], uvs[(i + 1) % 4]), 3, facet.name)

    def test_each_level_of_detail_keeps_its_budget(self):
        for _, turret, _ in self.each():
            self.assertLessEqual(turret.count(NEAR), kit.FLAK_TURRET_BUDGET)
            self.assertGreater(turret.count(NEAR), 150, "today's capital turret is 60: this one has real parts")
            self.assertLessEqual(turret.count(MID), 150)
            self.assertLessEqual(turret.count(FAR), 80)

    def test_no_pose_shows_the_inside(self):
        for _, turret, motion in self.each():
            for lod in (NEAR, MID, FAR):
                for elevation in (motion["low"], 65, 90):
                    for recoil in (0.0, motion["recoil"]):
                        self.assertEqual([], turret.see_through(lod, elevation, recoil),
                                         f"level {lod}, {elevation} degrees, recoil {recoil}")

    def test_no_face_was_left_out_where_a_part_overhangs_what_is_under_it(self):
        """The picture above is 72 pixels, so a crack under a cap a third of a pixel wide never showed in it."""
        for _, turret, motion in self.each():
            for lod in (NEAR, MID, FAR):
                for elevation, recoil in ((motion["low"], 0.0), (90, motion["recoil"])):
                    self.assertEqual([], turret.seen_missing(lod, elevation, recoil),
                                     f"level {lod}, {elevation} degrees, recoil {recoil}")

    def test_it_never_turns_into_the_blocks_beside_it(self):
        """Everything that only traverses stays inside its own cell's round, so nothing next to it is ever touched."""
        for _, turret, motion in self.each():
            for part in ("house", "dish"):
                for point in turret.swept(part, motion["low"]):
                    self.assertLessEqual(math.hypot(point[0], point[2]), CELL + 1e-6, f"{part} at {point}")

    def test_the_lowest_guns_clear_a_hull_block_beside_it(self):
        for _, turret, motion in self.each():
            for point in turret.edge_points("cradle", motion["low"]) + turret.edge_points("barrel", motion["low"]):
                if math.hypot(point[0], point[2]) > CELL:
                    self.assertGreater(point[1], DECK, f"a gun is inside the next block at {point}")

    def test_the_guns_never_cut_the_house(self):
        for _, turret, motion in self.each():
            for elevation in range(int(motion["low"]), 91, 5):
                self.assertEqual([], turret.collisions(elevation, motion["recoil"]), f"at {elevation} degrees")

    def test_a_barrel_never_leaves_its_sleeve(self):
        for _, turret, motion in self.each():
            self.assertLess(turret.barrel_start, turret.sleeve_end, "in battery")
            self.assertGreater(turret.muzzle - turret.brake_length - motion["recoil"], turret.sleeve_end - 0.01,
                               "at full recoil the muzzle brake stops short of the sleeve")

    def test_the_lights_are_the_ones_the_renderer_drives(self):
        for _, turret, motion in self.each():
            kinds = {light.kind for light in turret.lights}
            self.assertEqual({"charge", "track", "heat"}, kinds)
            self.assertEqual("barrel", {light.part for light in turret.lights if light.kind == "heat"}.pop())
            steps = sorted({light.step for light in turret.lights if light.kind == "charge"})
            self.assertGreaterEqual(len(steps), 3, "the capacitor cells fill one after another")
            self.assertEqual(0.0, steps[0])

    def test_a_hot_barrel_fades_in_steps_from_its_muzzle_to_plain_steel(self):
        for grade, turret, _ in self.each():
            bands = {}
            for light in turret.lights:
                if light.kind == "heat":
                    along = [round(p[2], 2) for p in light.points]
                    bands.setdefault((min(along), max(along)), set()).update(light.strengths)
            order = sorted(bands)
            self.assertGreaterEqual(len(order), 3, grade)
            for below, above in zip(order, order[1:]):
                self.assertAlmostEqual(below[1], above[0], 1, f"{grade}: no gap between two steps")
                self.assertLess(max(bands[below]), min(bands[above]), f"{grade}: hotter toward the muzzle")
            self.assertTrue(all(len(strengths) == 1 for strengths in bands.values()), "each step is one flat colour")
            self.assertAlmostEqual(turret.muzzle, order[-1][1], 1)
            self.assertGreater(order[0][0], turret.sleeve_end + 1, f"{grade}: the barrel is steel at its sleeve")

    def test_the_glow_of_a_hot_barrel_closes_round_it(self):
        for grade, turret, _ in self.each():
            corners = Counter(tuple(round(c, 4) for c in point) for light in turret.lights
                              if light.kind == "heat" for point in light.points)
            alone = [point for point, sides in corners.items() if sides % 2]
            self.assertEqual([], alone, f"{grade}: every corner is shared by the two sides that meet there")

    def test_the_two_do_not_look_alike_without_colour(self):
        pictures = {grade: flak.grey(flak.preview_quads(grade)) for grade in kit.CLASSES}
        for grade in kit.GRADES:
            for other in kit.CLASSES:
                if other != grade:
                    self.assertGreater(kit.difference(pictures[grade], pictures[other]), kit.CONTRAST_SHARE,
                                       f"{grade} beside {other or 'standard'}")

    def test_each_class_stands_bigger_than_the_one_below_it(self):
        reach = {"capital": (6.0, 13.0)}
        for grade in kit.GRADES:
            turret = flak.TURRETS[grade]
            reach[grade] = (max(p[1] for p in turret.swept("house", 90)), turret.muzzle)
        self.assertGreater(reach[kit.SUPERCAPITAL], reach["capital"])
        for i in range(2):
            self.assertGreater(reach[kit.SUPERCAPITAL][i], reach["capital"][i] * 1.3)
            self.assertGreater(reach[kit.STRATEGIC][i], reach[kit.SUPERCAPITAL][i])


class FlakFilesTest(unittest.TestCase):

    def test_the_committed_files_are_the_script_s(self):
        for path, data in flak.outputs().items():
            self.assertTrue(path.is_file(), path)
            self.assertEqual(data, path.read_bytes(), path)

    def test_the_bases_are_sound_models_with_the_standard_block_s_states(self):
        for grade in kit.GRADES:
            self.assertEqual([], flak.BASES[grade].problems())
            standard = json.loads((kit.STATES / "flak_cannon.json").read_text(encoding="utf-8"))
            mine = json.loads(flak.outputs()[kit.STATES / f"flak_cannon_{grade}.json"])
            self.assertEqual(set(standard["variants"]), set(mine["variants"]))

    def test_the_item_shows_the_gun(self):
        """The inventory and hand draw the same turret the world does, so the item keeps only where it is held."""
        standard = json.loads((kit.ITEMS / "flak_cannon.json").read_text(encoding="utf-8"))
        for grade in kit.GRADES:
            item = json.loads(flak.outputs()[kit.ITEMS / f"flak_cannon_{grade}.json"])
            self.assertEqual("builtin/entity", item["parent"])
            self.assertEqual(set(standard["display"]) | {"gui", "fixed"}, set(item["display"]))

    def test_the_mesh_says_everything_the_renderer_needs(self):
        for grade in kit.GRADES:
            mesh = json.loads(flak.outputs()[flak.MESHES / f"flak_cannon_{grade}.json"])
            self.assertEqual(1, mesh["version"])
            self.assertEqual(f"voidcraft:block/flak_cannon_turret_{grade}", mesh["texture"])
            self.assertEqual(spec(grade)["barrels"], len(mesh["barrels"]))
            for faces in mesh["parts"].values():
                for face in faces:
                    self.assertEqual(21, len(face), "the levels it is drawn at, then x, y, z, u, v for each corner")


if __name__ == "__main__":
    unittest.main()
