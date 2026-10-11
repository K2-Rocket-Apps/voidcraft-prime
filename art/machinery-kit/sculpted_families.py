"""Original, bounded sculpted meshes for Issue #426 machinery families.

Each recipe is one watertight shell. Directional devices use a through-bore centered
on the kit's (8, 8) functional axis; panel/casing devices use capped closed profiles.
"""
from __future__ import annotations

from dataclasses import dataclass
import math
from typing import Sequence

MATERIALS = frozenset({"metal", "rim", "dark", "accent", "light"})
GRID = 1024

# Counter-clockwise cross sections, all points lie on the 1/1024 source grid.
_OCTAGON = ((1, 0), (.70703125, .70703125), (0, 1), (-.70703125, .70703125),
            (-1, 0), (-.70703125, -.70703125), (0, -1), (.70703125, -.70703125))
_RECT = ((1, -.75), (1, .75), (.6875, 1), (-.6875, 1), (-1, .75),
         (-1, -.75), (-.6875, -1), (.6875, -1))
_PHASER_STRIP = ((1, -.25), (1, .25), (.75, .3125), (-.75, .3125),
                 (-1, .25), (-1, -.25), (-.75, -.3125), (.75, -.3125))
_CASSETTE = ((1, 0), (1, .5), (.75, .75), (.25, .625), (-.25, .625),
             (-.75, .75), (-1, .5), (-1, -.5), (-.75, -.75),
             (-.25, -.625), (.25, -.625), (.75, -.75), (1, -.5))


@dataclass(frozen=True)
class Recipe:
    profile: tuple[tuple[float, float, float, str], ...]
    section: tuple[tuple[float, float], ...] = _OCTAGON
    hollow: bool = True
    cap_materials: tuple[str, str] = ("rim", "rim")
    inner_material: str = "dark"
    accent_sides: tuple[int, ...] = ()


# Profile rows are (z, outer radius, bore radius, outer-band material).  All cross
# sections stay similar through the loft, making every source face planar and convex.
RECIPES = {
    # Long, widening bells have a visible throat and a wide exhaust lip.
    "main_engine": Recipe(((16, 3.0, 2.0, "metal"), (13, 3.5, 2.1, "metal"),
        (10, 4.5, 2.4, "rim"), (6, 5.9, 3.0, "metal"),
        (2, 7.0, 3.8, "metal"), (0, 7.35, 4.25, "rim")), cap_materials=("metal", "light"),
        inner_material="dark"),
    "lift_engine": Recipe(((16, 4.1, 2.25, "metal"), (13, 4.55, 2.35, "rim"),
        (10, 5.2, 2.65, "metal"), (6, 6.25, 3.2, "metal"),
        (2, 7.0, 3.8, "rim"), (0, 7.3, 4.0, "metal")), cap_materials=("rim", "light")),
    "thruster": Recipe(((16, 2.8, 1.7, "metal"), (13, 3.35, 1.9, "rim"),
        (9, 4.25, 2.25, "metal"), (4, 6.1, 3.0, "metal"),
        (0, 6.8, 3.5, "rim")), cap_materials=("metal", "light")),
    "thruster_gimbal": Recipe(((16, 3.2, 1.7, "metal"), (13, 3.8, 2.0, "rim"),
        (11, 4.7, 2.5, "accent"), (9, 4.1, 2.25, "dark"),
        (7, 4.8, 2.5, "accent"), (4, 6.0, 3.0, "metal"),
        (0, 6.7, 3.5, "rim")), cap_materials=("rim", "light")),
    # Recessed optics and barrels: every bore is centered and open at both ends.
    "beam_mount": Recipe(((16, 6.75, 1.55, "metal"), (14, 6.75, 1.8, "rim"),
        (10, 2.75, 1.85, "metal"), (3, 3.0, 1.9, "dark"),
        (0, 4.1, 2.1, "rim")), cap_materials=("metal", "light")),
    "spinal_mount": Recipe(((16, 5.0, 1.35, "metal"), (12, 4.5, 1.55, "rim"),
        (8, 2.5, 1.5, "metal"), (4, 2.5, 1.5, "dark"),
        (0, 3.25, 1.8, "rim")), cap_materials=("metal", "light")),
    "pointdefense_mount": Recipe(((16, 5.5, 1.2, "metal"), (12, 5.5, 1.55, "rim"),
        (5, 2.75, 1.5, "dark"), (0, 3.25, 1.75, "rim")),
        cap_materials=("metal", "light")),
    "phaser_array": Recipe(((16, 4.3, 1.75, "metal"), (13, 5.4, 2.0, "rim"),
        (7, 4.9, 2.05, "metal"), (0, 5.7, 2.2, "accent")), section=_PHASER_STRIP,
        cap_materials=("rim", "light"), accent_sides=(2, 3, 4)),
    "launcher_mount": Recipe(((16, 6.45, 1.55, "metal"), (8, 7.15, 1.8, "accent"),
        (0, 7.45, 2.05, "rim")), section=_CASSETTE, cap_materials=("metal", "light"),
        accent_sides=(1, 2, 3, 7)),
    "launcher_magazine": Recipe(((16, 5.0, 0, "metal"), (12, 5.0, 0, "rim"),
        (8, 6.0, 0, "accent"), (4, 6.0, 0, "metal"),
        (0, 5.0, 0, "rim")), section=_RECT, hollow=False, cap_materials=("metal", "dark")),
    "decoy_launcher": Recipe(((16, 3.25, 1.7, "metal"), (12, 4.6, 2.0, "rim"),
        (5, 5.0, 2.1, "accent"), (0, 4.0, 1.8, "metal")),
        cap_materials=("rim", "light")),
    # Beveled antenna panels, sensor dishes, and containment housings.
    "jammer_array": Recipe(((16, 2.0, 0, "metal"), (14, 2.0, 0, "rim"),
        (12, 2.0, 0, "metal"), (8, 6.9, 0, "metal"),
        (7, 6.9, 0, "accent"), (6, 6.5, 0, "rim"), (5, 6.5, 0, "metal")),
        section=_RECT, hollow=False, cap_materials=("dark", "light")),
    "search_array": Recipe(((16, 2.0, 1.0, "metal"), (13, 2.5, 1.1, "rim"),
        (10, 3.25, 1.75, "metal"), (6, 5.0, 3.5, "metal"),
        (0, 7.25, 5.75, "rim")), cap_materials=("metal", "light")),
    "survey_array": Recipe(((16, 2.25, 1.1, "metal"), (13, 2.25, 1.2, "rim"),
        (10, 3.0, 1.5, "metal"), (5, 6.75, 5.25, "metal"),
        (0, 7.25, 6.25, "rim")), section=_RECT, cap_materials=("metal", "light")),
    "shield_emitter": Recipe(((16, 6.0, 0, "metal"), (14, 6.0, 0, "rim"),
        (11, 2.5, 0, "dark"), (9, 5.5, 0, "accent"),
        (7, 5.5, 0, "accent"), (4, 2.5, 0, "rim"),
        (0, 4.0, 0, "metal")), hollow=False, cap_materials=("dark", "light")),
    # Electrical components use closed chassis, except the through-bored conduit.
    "power_breaker": Recipe(((16, 4.8, 0, "metal"), (14, 6.4, 0, "rim"),
        (11, 6.7, 0, "metal"), (8, 5.65, 0, "accent"),
        (6, 6.7, 0, "metal"), (2, 6.25, 0, "rim"),
        (0, 4.8, 0, "dark")), section=_RECT, hollow=False,
        cap_materials=("rim", "light"), accent_sides=(2, 3, 4)),
    "power_conduit": Recipe(((16, 4.2, 2.7, "metal"), (14, 5.0, 3.15, "rim"),
        (10, 4.1, 2.8, "metal"), (4, 4.1, 2.8, "dark"),
        (0, 4.2, 2.7, "metal")), cap_materials=("rim", "rim")),
    "power_consumer": Recipe(((16, 2.5, 0, "metal"), (13, 3.0, 0, "rim"),
        (10, 3.0, 0, "metal"), (7, 3.2, 0, "dark"),
        (6, 6.8, 0, "accent"), (5, 6.6, 0, "rim")), section=_RECT,
        hollow=False, cap_materials=("dark", "light"), accent_sides=(2, 3, 4)),
    "power_generator": Recipe(((16, 6.25, 0, "metal"), (14, 6.25, 0, "rim"),
        (11, 4.0, 0, "accent"), (8, 5.75, 0, "metal"),
        (5, 5.75, 0, "accent"), (2, 4.25, 0, "rim"),
        (0, 4.25, 0, "metal")), hollow=False, cap_materials=("dark", "light")),
    "power_storage": Recipe(((16, 5.75, 0, "metal"), (14, 6.5, 0, "rim"),
        (11, 6.5, 0, "metal"), (8, 6.5, 0, "accent"),
        (5, 6.5, 0, "metal"), (2, 6.5, 0, "rim"),
        (0, 5.75, 0, "metal")), section=_RECT, hollow=False, cap_materials=("dark", "light")),
    "reactor_core": Recipe(((16, 4.0, 0, "metal"), (14, 6.25, 0, "rim"),
        (13, 6.25, 0, "rim"), (12, 4.0, 0, "dark"), (10, 5.25, 0, "metal"),
        (8, 5.25, 0, "accent"), (6, 5.25, 0, "metal"), (4, 4.0, 0, "dark"),
        (3, 6.25, 0, "rim"), (2, 6.25, 0, "rim"),
        (0, 4.0, 0, "metal")), hollow=False, cap_materials=("dark", "light")),
    "mount_socket": Recipe(((16, 5.2, 2.0, "metal"), (12, 6.6, 2.1, "rim")),
        cap_materials=("metal", "rim")),
    "monitor_prototype": Recipe(((16, 2.2, 0, "metal"), (12, 2.6, 0, "rim"),
        (9, 2.6, 0, "dark"), (7, 2.8, 0, "metal"),
        (6, 6.8, 0, "dark"), (5, 6.6, 0, "rim")), section=_RECT, hollow=False,
        cap_materials=("metal", "light"), accent_sides=(2, 3, 4)),
}

_QUAD_BUDGETS = {
    "main_engine": 112, "lift_engine": 112, "thruster": 112, "thruster_gimbal": 112,
    "reactor_core": 96, "shield_emitter": 64, "mount_socket": 32,
    "monitor_prototype": 80,
}

_VARIANT_SUFFIXES = {
    "main_engine": ("_light", "_capital"),
    "lift_engine": ("_light", "_capital"),
    "thruster": ("_light", "_capital"),
    "power_storage": ("_light", "_capital"),
    "reactor_core": ("_light", "_capital"),
    "search_array": ("_light", "_capital"),
    "survey_array": ("_light", "_capital"),
    "shield_emitter": ("_light", "_capital"),
    "phaser_array": ("_light", "_capital"),
    "beam_mount": ("_light", "_capital"),
    "pointdefense_mount": ("_light", "_capital"),
    "launcher_mount": ("_light", "_capital"),
    "launcher_magazine": ("_light", "_capital"),
    "decoy_launcher": ("_light", "_capital"),
    "jammer_array": ("_light", "_capital"),
    "spinal_mount": ("_capital",),
}

SUPPORTED_NAMES = frozenset(
    (*RECIPES, *(base + suffix for base, suffixes in _VARIANT_SUFFIXES.items()
                 for suffix in suffixes))
)


def _quantize(value: float) -> float:
    if not math.isfinite(value):
        raise ValueError("mesh coordinate is not finite")
    return round(value * GRID) / GRID


def _grid_radius(radius: float) -> float:
    """Keep radial scales in quarter-units so every grid-section ray stays collinear."""
    return round(radius * 4.0) / 4.0


def _loop(section: Sequence[tuple[float, float]], radius: float, z: float) -> list[list[float]]:
    radius = _grid_radius(radius)
    return [[_quantize(8.0 + x * radius), _quantize(8.0 + y * radius), float(z)]
            for x, y in section]


def _add_face(faces, materials, face, material):
    faces.append(face)
    materials.append(material)


def _side_material(recipe: Recipe, material: str, side: int) -> str:
    return "accent" if side in recipe.accent_sides else material


def _shell(recipe: Recipe, profile, radius_scale: float):
    vertices, faces, materials = [], [], []
    section_size = len(recipe.section)
    outer_loops, inner_loops = [], []
    for z, outer, inner, _ in profile:
        outer_loops.append(list(range(len(vertices), len(vertices) + section_size)))
        vertices.extend(_loop(recipe.section, outer * radius_scale, z))
        if recipe.hollow:
            inner_loops.append(list(range(len(vertices), len(vertices) + section_size)))
            vertices.extend(_loop(recipe.section, inner * radius_scale, z))

    for level in range(len(profile) - 1):
        material = profile[level][3]
        outer_a, outer_b = outer_loops[level], outer_loops[level + 1]
        for side in range(section_size):
            nxt = (side + 1) % section_size
            _add_face(faces, materials,
                      [outer_a[side], outer_b[side], outer_b[nxt], outer_a[nxt]],
                      _side_material(recipe, material, side))
        if recipe.hollow:
            inner_a, inner_b = inner_loops[level], inner_loops[level + 1]
            for side in range(section_size):
                nxt = (side + 1) % section_size
                _add_face(faces, materials,
                          [inner_a[side], inner_a[nxt], inner_b[nxt], inner_b[side]],
                          recipe.inner_material)

    first_outer, last_outer = outer_loops[0], outer_loops[-1]
    if recipe.hollow:
        first_inner, last_inner = inner_loops[0], inner_loops[-1]
        for side in range(section_size):
            nxt = (side + 1) % section_size
            _add_face(faces, materials,
                      [first_outer[side], first_outer[nxt], first_inner[nxt], first_inner[side]],
                      recipe.cap_materials[0])
            _add_face(faces, materials,
                      [last_outer[side], last_inner[side], last_inner[nxt], last_outer[nxt]],
                      recipe.cap_materials[1])
    else:
        for loop, positive, material in ((first_outer, True, recipe.cap_materials[0]),
                                         (last_outer, False, recipe.cap_materials[1])):
            center_index = len(vertices)
            vertices.append([8.0, 8.0, float(profile[0][0] if positive else profile[-1][0])])
            for side in range(section_size):
                nxt = (side + 1) % section_size
                face = ([center_index, loop[side], loop[nxt]] if positive
                        else [center_index, loop[nxt], loop[side]])
                _add_face(faces, materials, face, material)

    return vertices, faces, materials


def _classify(name: str) -> tuple[str, str]:
    for suffix, kind in (("_capital", "capital"), ("_light", "light")):
        if name.endswith(suffix):
            base = name[:-len(suffix)]
            if suffix not in _VARIANT_SUFFIXES.get(base, ()):
                raise ValueError(f"No approved sculpted family: {name}")
            return base, kind
    if name not in RECIPES:
        raise ValueError(f"No approved sculpted family: {name}")
    return name, "standard"


def geometry(name: str) -> tuple[list[list[float]], list[list[int]], list[str]]:
    """Return vertices, indexed triangle/quad faces, and one palette material per face."""
    if not isinstance(name, str) or name not in SUPPORTED_NAMES:
        raise ValueError(f"No approved sculpted family: {name}")
    base, variant = _classify(name)
    recipe = RECIPES[base]
    scale = {"standard": 1.0, "light": 0.84, "capital": 1.045}[variant]
    mesh = _shell(recipe, recipe.profile, scale)
    if len(mesh[1]) > _QUAD_BUDGETS.get(base, 80):
        raise ValueError(f"sculpted family exceeds its declared mesh budget: {name}")
    if not set(mesh[2]) <= MATERIALS:
        raise ValueError(f"unsupported sculpted material in {name}")
    return mesh
