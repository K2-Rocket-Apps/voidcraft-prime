"""Checks scripts/render-five-class-machines.py: the supercapital and strategic models of the machine families.

`test_five_class_models.py` holds every model of the two classes to the shared rules (holes, pixels, budget, reach).
This file checks what is particular to the machines: that each is a shape of its own, that its states still show, and
that what the game draws on top of it (flames, transporter lights) still lands on it.

    python3 -m unittest scripts/test_five_class_machines.py -v
"""

import contextlib
import io
import itertools
import re
import sys
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import five_class_models as kit  # noqa: E402

FAMILIES = (
    "reactor_core", "power_storage", "power_conduit", "main_engine", "thruster", "lift_engine", "warp_coil",
    "life_support_unit", "gravity_generator", "search_array", "survey_array", "fire_control_array",
    "structural_scanner",
    "transporter_core", "transporter_inhibitor", "pattern_buffer", "holo_projector",
)
FLAME = (kit.ROOT / "modules" / "voidcraft-adapter-fabric-client" / "src" / "main" / "java" / "dev" / "voidcraft"
         / "adapter" / "fabric" / "client" / "propulsion" / "ThrusterFlameMaterial.java")
SMALLER = ("light", "", "capital")


def boxes(name):
    """A committed model's boxes, with how each is turned: its shape without its paint."""
    return {(*e["from"], *e["to"], str(e.get("rotation", {}).get("angle", 0)))
            for e in kit.load_model(name).get("elements", ())}


def outline(family, grade, view):
    """Which pixels of a picture a block covers: its shape without its colours."""
    image = kit.render(kit.block_quads(family, grade), view, 64, samples=1)
    return [1.0 if p[3] else None for row in image for p in row]


def lit(name, wanted, view=kit.VIEWS[0]):
    """The share of a model's picture that is one colour family."""
    image = kit.render(kit.model_quads(kit.load_model(name)), view, 64, samples=1)
    seen = [p for row in image for p in row if p[3]]
    return sum(1 for p in seen if wanted(*p[:3])) / len(seen)


def glow(name, wanted, view=kit.VIEWS[0]):
    """How much light of one colour family a model shows: its lit pixels, each counted by how bright it is."""
    image = kit.render(kit.model_quads(kit.load_model(name)), view, 64, samples=1)
    seen = [p for row in image for p in row if p[3]]
    return sum(kit.luminance(p) for p in seen if wanted(*p[:3])) / len(seen)


def blue(r, g, b):
    """Coolant and warp blue, with the pale blue of its hottest pixels, and not strategic's own teal."""
    return b > 105 and b > 1.22 * r and b > r + 30 and b > 1.08 * g


def amber(r, g, b):
    """Reactor and exhaust amber, with the pale amber of its hottest pixels."""
    return r > 110 and r > g > b and r > 1.45 * b


def red(r, g, b):
    return r > 90 and r > 1.8 * g and r > 1.5 * b


def cyan(r, g, b):
    return g > 100 and b > 100 and g > 1.5 * r


class OwnModelsTest(unittest.TestCase):

    @classmethod
    def setUpClass(cls):
        cls.machines = kit.load_script("render-five-class-machines.py")
        cls.flat = kit.load_script("render-five-class-textures.py")

    def test_every_machine_has_a_model_of_its_own(self):
        self.assertEqual(sorted(FAMILIES), sorted(self.machines.FAMILIES))
        self.assertLessEqual(set(FAMILIES), set(self.flat.OWN_MODELS))

    def test_the_committed_files_are_what_the_script_writes(self):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = kit.run(self.machines.outputs(), ["--check"])
        self.assertEqual(0, code, out.getvalue())

    def test_the_two_classes_are_not_another_class_painted_over(self):
        same = []
        for family in FAMILIES:
            shapes = {grade: boxes(kit.state_models(family, grade)[0]) for grade in kit.CLASSES
                      if kit.exists(family, grade)}
            for grade in kit.GRADES:
                for other, shape in shapes.items():
                    if other != grade and len(shapes[grade] & shape) > len(shapes[grade]) / 2:
                        same.append(f"{family}: {grade} is {other or 'standard'} with other paint")
        self.assertEqual([], same)

    def test_the_outline_alone_tells_the_classes_apart(self):
        """With the colours covered, each class is still its own shape and neither is smaller than the one below."""
        close = []
        for family in FAMILIES:
            shapes = {}
            for grade in kit.CLASSES:
                if kit.exists(family, grade):
                    shapes[grade or "standard"] = [p for view in (*kit.VIEWS, kit.PROFILE)
                                                   for p in outline(family, grade, view)]
            for one, two in itertools.combinations(shapes, 2):
                if two in kit.GRADES:
                    share = kit.difference(shapes[one], shapes[two])
                    if share < 0.02:
                        close.append(f"{family}: {one} and {two} differ on {share:.1%} of their outlines")
            size = {name: sum(1 for p in shape if p) for name, shape in shapes.items()}
            order = [size[name] for name in ("standard", kit.SUPERCAPITAL, kit.STRATEGIC)]
            if order != sorted(order):
                close.append(f"{family}: a bigger class covers less than a smaller one: {size}")
        self.assertEqual([], close)

    def test_every_state_of_a_block_is_one_shape(self):
        for family, grade in itertools.product(FAMILIES, kit.GRADES):
            shapes = {name: boxes(name) for name in kit.state_models(family, grade)}
            self.assertEqual(1, len({frozenset(shape) for shape in shapes.values()}), f"{family} {grade}")

    def test_every_state_has_a_look_of_its_own(self):
        for family, grade in itertools.product(FAMILIES, kit.GRADES):
            names = kit.state_models(family, grade)
            looks = {name: kit.png_bytes(kit.texture_rows(kit.load_model(name)["textures"]["skin"])) for name in names}
            self.assertEqual(len(names), len(set(looks.values())), f"{family} {grade}: two states look the same")

    def test_no_side_wall_is_a_flat_box_with_stripes(self):
        """The class's belts and rails stand out of both side walls; a painted band is flat from every angle."""
        flat = []
        for family, grade in itertools.product(FAMILIES, kit.GRADES):
            elements = kit.load_model(kit.state_models(family, grade)[0])["elements"]
            if kit.occludes(family) and not (min(e["from"][0] for e in elements) < 0
                                             and max(e["to"][0] for e in elements) > 16):
                flat.append(f"{family}_{grade}")
        self.assertEqual([], flat)

    def test_a_machine_that_never_turns_looks_the_same_from_all_four_sides(self):
        """Its blockstate has no facing, so a wall drawn differently would show one side of a ship something else."""
        uneven = []
        for family, grade in itertools.product(FAMILIES, kit.GRADES):
            if kit.turns(family):
                continue
            for name in kit.state_models(family, grade):
                quads = [quad._replace(shade=1.0) for quad in kit.model_quads(kit.load_model(name))]
                walls = [kit.render(quads, kit.View(yaw, 0, 0.7), 64, samples=1) for yaw in (0, 90, 180, 270)]
                for wall in walls[1:]:
                    pairs = [(a, b) for one, other in zip(walls[0], wall) for a, b in zip(one, other)]
                    apart = sum(1 for a, b in pairs if max(abs(p - q) for p, q in zip(a, b)) > 12)
                    if apart > len(pairs) / 100:
                        uneven.append(f"{name}: {apart} of {len(pairs)} pixels differ between two sides")
        self.assertEqual([], uneven)


class StatesTest(unittest.TestCase):
    """What each lit part says."""

    def test_a_warp_coil_fills_with_blue_as_it_charges(self):
        for grade in kit.GRADES:
            block = f"warp_coil_{grade}"
            shares = [lit(f"{block}_charging_{charge}", blue) for charge in range(5)]
            self.assertLess(lit(f"{block}_idle", blue), 0.02, "a dark coil")
            for low, high in zip(shares, shares[1:]):
                self.assertGreater(high, low + 0.01, f"{grade}: {shares}")
            self.assertGreater(lit(f"{block}_ready", blue), shares[3])

    def test_a_warp_coil_at_warp_is_brightest_and_a_fault_is_red(self):
        for grade in kit.GRADES:
            def brightness(name):
                image = kit.render(kit.model_quads(kit.load_model(f"warp_coil_{grade}_{name}")), kit.VIEWS[0], 64,
                                   samples=1)
                return sum(kit.luminance(p) for row in image for p in row if p[3])
            self.assertGreater(brightness("engaged"), brightness("ready"))
            self.assertGreater(brightness("ready"), brightness("idle"))
            self.assertGreater(lit(f"warp_coil_{grade}_fault", red), 0.03)
            self.assertGreater(lit(f"warp_coil_{grade}_venting", amber), 0.03)

    def test_a_warp_coil_shows_its_state_on_its_ends_too(self):
        top = kit.View(0, 89, 0.56)
        for grade in kit.GRADES:
            self.assertGreater(lit(f"warp_coil_{grade}_ready", blue, top), 0.05)
            self.assertLess(lit(f"warp_coil_{grade}_idle", blue, top), 0.02)

    def test_a_conduit_glows_more_with_each_load(self):
        for grade in kit.GRADES:
            names = [f"power_conduit_{grade}"] + [f"power_conduit_{grade}_load{load}" for load in (1, 2, 3)]
            shares = [glow(name, amber) for name in names]
            for low, high in zip(shares, shares[1:]):
                self.assertGreater(high, low + 0.01, f"{grade}: {shares}")

    def test_transporter_machines_are_dark_offline_and_red_damaged(self):
        for family in ("transporter_core", "transporter_inhibitor", "pattern_buffer", "holo_projector"):
            for grade in kit.GRADES:
                block = f"{family}_{grade}"
                share = 0.015
                self.assertGreater(lit(f"{block}_active", cyan), lit(block, cyan) + share, block)
                self.assertGreater(lit(f"{block}_damaged", red), lit(block, red) + share, block)

    def test_a_lift_engine_s_fire_shows_between_its_vanes(self):
        """From above and from below: a lift engine is mostly seen at an angle, from the ground under the ship."""
        for grade in kit.GRADES:
            for view in (kit.VIEWS[0], kit.View(20, -35, 0.56)):
                self.assertGreater(glow(f"lift_engine_{grade}", amber, view), 0.012, (grade, view))

    def test_a_reactor_burns_amber(self):
        for grade in kit.GRADES:
            self.assertGreater(lit(f"reactor_core_{grade}", amber), 0.08)


class JoiningTest(unittest.TestCase):

    def test_a_conduit_reaches_all_six_neighbours_and_covers_the_standard_one(self):
        def mouths(name):
            found = {}
            for element in kit.load_model(name)["elements"]:
                for direction in kit.DIRECTIONS:
                    axis = kit.AXIS[direction]
                    edge = element["to"][axis] == 16 if direction in kit.POSITIVE else element["from"][axis] == 0
                    if edge:
                        found[direction] = tuple((element["from"][a], element["to"][a]) for a in range(3) if a != axis)
            return found
        standard = mouths("power_conduit")
        self.assertEqual(set(kit.DIRECTIONS), set(standard))
        for grade in kit.GRADES:
            ours = mouths(f"power_conduit_{grade}")
            self.assertEqual(set(kit.DIRECTIONS), set(ours), grade)
            self.assertEqual(1, len({spans for spans in ours.values()}), "every arm is the same, so any two join")
            for direction, spans in ours.items():
                for (low, high), (inner_low, inner_high) in zip(spans, standard[direction]):
                    self.assertLessEqual(low, inner_low)
                    self.assertGreaterEqual(high, inner_high)

    def test_the_current_runs_unbroken_from_conduit_to_conduit(self):
        """Two conduits end to end, seen from in front, from above and from the end of a third: the lit core is one line
        across both, over their collars and over the joint, and the steel beside it has no gap at the joint."""
        for grade in kit.GRADES:
            quads = kit.model_quads(kit.load_model(f"power_conduit_{grade}_load3"))
            run = quads + [quad._replace(points=tuple((x + 16, y, z) for x, y, z in quad.points)) for quad in quads]
            for view in (kit.View(0, 0, 0.5, (16.0, 8.0, 8.0)), kit.View(0, 90, 0.5, (16.0, 8.0, 8.0))):
                image = kit.render(run, view, 128, samples=1)
                row = image[64]
                dark = [x for x in range(1, 127) if not amber(*row[x][:3])]
                self.assertEqual([], dark, f"{grade} {view}: the line is broken at these columns")
            elements = kit.load_model(f"power_conduit_{grade}")["elements"]
            collar = max(e["to"][1] for e in elements if e["to"][0] <= 4)
            joint = max(e["to"][1] for e in elements if e["from"][0] == 0)
            self.assertEqual(collar, joint, f"{grade}: a gap shows between the collars of two conduits")

    def test_stacked_warp_coils_keep_one_spacing_along_a_nacelle(self):
        """The gap between two coils' windings is the gap inside one, so a nacelle reads as one long winding."""
        for grade in kit.GRADES:
            rows = sorted({(e["from"][1], e["to"][1]) for e in kit.load_model(f"warp_coil_{grade}_idle")["elements"]
                           if e["from"][2] < 0 and e["to"][0] - e["from"][0] >= 8 and e["to"][1] - e["from"][1] <= 4})
            self.assertGreaterEqual(len(rows), 3, grade)
            gaps = {after[0] - before[1] for before, after in zip(rows, rows[1:] + [(rows[0][0] + 16, 0)])}
            self.assertEqual(1, len(gaps), f"{grade}: {rows}")


class DrawnOnTopTest(unittest.TestCase):
    """The renderers that draw on these blocks: the exhaust, and the transporter's moving lights."""

    def test_the_flame_starts_at_the_nozzle_s_mouth(self):
        """`ThrusterFlameMaterial.nozzleOffsetMetres` is how far out of its block the client starts a flame."""
        source = FLAME.read_text(encoding="utf-8")
        for family in ("thruster", "main_engine", "lift_engine"):
            for grade in kit.GRADES:
                constant = f"{family}_{grade}_REACH_PIXELS".upper()
                found = re.search(rf"\b{constant} = (\d+)", source)
                self.assertTrue(found, f"no {constant} in {FLAME.name}")
                quads = kit.model_quads(kit.load_model(f"{family}_{grade}"))
                mouth = -min(point[2] for quad in quads for point in quad.points)
                self.assertAlmostEqual(mouth, int(found.group(1)), delta=0.5, msg=f"{family} {grade}")

    def test_the_throat_is_open_behind_the_flame(self):
        """Nothing covers the middle of a nozzle, or its flame would come out of a plate."""
        for family in ("thruster", "main_engine"):
            for grade in kit.GRADES:
                for e in kit.load_model(f"{family}_{grade}")["elements"]:
                    if e["from"][0] < 9 and e["to"][0] > 7 and e["from"][1] < 9 and e["to"][1] > 7:
                        self.assertGreaterEqual(e["from"][2], -4 if grade == kit.STRATEGIC else 0, (family, grade, e))

    def test_nothing_stands_in_front_of_the_transporter_core_s_column(self):
        """`TransporterEquipmentRenderer.core` draws the column's light on the front face, x 4 to 12 and y 1 to 14."""
        for grade in kit.GRADES:
            for e in kit.load_model(f"transporter_core_{grade}")["elements"]:
                if e["from"][2] < 0:
                    clear = e["to"][0] <= 4 or e["from"][0] >= 12 or e["to"][1] <= 1 or e["from"][1] >= 14
                    self.assertTrue(clear, f"{grade}: {e['from']} to {e['to']}")

    def test_the_pattern_buffer_s_motes_can_be_seen(self):
        """`TransporterEquipmentRenderer.buffer` floats them round the block's middle, 2 pixels out, y 3 to 13."""
        for grade in kit.GRADES:
            for e in kit.load_model(f"pattern_buffer_{grade}")["elements"]:
                inside = all(e["from"][a] < high and e["to"][a] > low
                             for a, (low, high) in enumerate(((5.6, 10.4), (3, 13), (0, 10.4))))
                self.assertFalse(inside, f"{grade}: {e['from']} to {e['to']} hides them")


if __name__ == "__main__":
    unittest.main()
