#!/usr/bin/env python3
"""Shared tools for the supercapital and strategic models: element lists, painted textures, checks and previews.

`docs/design/five-class-model-look.md` says what the two classes should look like; this module is what the scripts that
draw them share, so that every family has the same materials, the same class marks and the same rules. It needs only
the standard library, reads no clock and no random source, and writes the same bytes every time.

What is here:

- `Paint`, `PALETTES`, `class_band` and the surface helpers: pixel painting in the two classes' materials;
- `Model`: boxes in block pixels (16 to a block, north is the front). It drops the faces other boxes hide, gives every
  face pixels of its own at one pixel size, sets the cullfaces and writes the model JSON and its texture;
- `problems`: what is wrong with a finished model: a hole a neighbour's hidden face would show through, a missing or
  doubled face, a stretched texture, a wrong cullface, a budget passed;
- `seen_missing`: which faces left out of any shape, a block model's or a turret's, somebody outside it could see;
- `render`, `scene` and `sheet`: a small software renderer for block models, blockstates and the flak turret, used for
  the design sheets. It draws Minecraft's directional shading, not its light or ambient occlusion;
- `run`: the command line a family's script needs (write, `--check`, `--preview DIR`).

    python3 scripts/five_class_models.py sheet DIR [family ...]     # every class of a family, from two angles
    python3 scripts/five_class_models.py overview DIR [family ...]  # every family in every class on one sheet
    python3 scripts/five_class_models.py demo DIR                   # the shared casings and an example
"""

import functools
import importlib.util
import itertools
import json
import math
import re
import struct
import sys
import zlib
from collections import namedtuple
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "modules" / "voidcraft-client" / "src" / "main" / "resources" / "assets" / "voidcraft"
TEXTURES = ASSETS / "textures" / "block"
MODELS = ASSETS / "models" / "block"
ITEMS = ASSETS / "models" / "item"
STATES = ASSETS / "blockstates"

SUPERCAPITAL = "supercapital"
STRATEGIC = "strategic"
GRADES = (SUPERCAPITAL, STRATEGIC)
CLASSES = ("light", "", "capital", SUPERCAPITAL, STRATEGIC)

DIRECTIONS = ("down", "up", "north", "south", "west", "east")
AXIS = {"west": 0, "east": 0, "down": 1, "up": 1, "north": 2, "south": 2}
POSITIVE = {"east", "up", "south"}
NORMALS = {"down": (0, -1, 0), "up": (0, 1, 0), "north": (0, 0, -1), "south": (0, 0, 1), "west": (-1, 0, 0),
           "east": (1, 0, 0)}
SHADE = {"down": 0.5, "up": 1.0, "north": 0.8, "south": 0.8, "west": 0.6, "east": 0.6}


def load_script(name):
    """Loads a script whose file name has dashes (they cannot be imported by name)."""
    spec = importlib.util.spec_from_file_location(name.replace("-", "_").replace(".py", ""), ROOT / "scripts" / name)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


_base = load_script("render-component-class-textures.py")
read_png = _base.read_png
grain = _base.grain
luminance = _base.luminance


def png_bytes(rows):
    """RGBA rows as an 8-bit RGBA PNG with no filtering, the same bytes every time."""
    raw = b"".join(b"\x00" + bytes(channel for pixel in row for channel in pixel) for row in rows)

    def chunk(kind, payload):
        body = kind + payload
        return struct.pack(">I", len(payload)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", len(rows[0]), len(rows), 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))


# ------------------------------------------------------------------------------------------------- files

# The families whose block hides no neighbour's face (`noOcclusion` in its registration), so any shape is safe. Every
# other family's block hides the six faces round it: its model must be closed, or the hull shows a hole.
OPEN_FAMILIES = {"flak_cannon", "power_conduit", "transporter_inhibitor", "holo_projector"}

# Pixels to a model pixel. The transporter's machines are already painted at two (32 to a block); all others at one.
TEXELS = {"transporter_core": 2, "pattern_buffer": 2, "transporter_inhibitor": 2, "holo_projector": 2}


# The most quads one block of a family may bake to, over all of its states. A part in a ship's hull usually shows one
# face, so most of these are culled; the budget is for the block on its own.
BUDGETS = {
    "beam_mount": 110, "spinal_mount": 120, "phaser_array": 110, "nullstar_launcher": 120, "launcher_mount": 110,
    "launcher_magazine": 110, "pointdefense_mount": 110, "flak_cannon": 90, "thruster": 100, "main_engine": 110,
    "lift_engine": 100, "reactor_core": 120, "power_storage": 110, "power_conduit": 60, "shield_emitter": 110,
    "search_array": 100, "survey_array": 100, "fire_control_array": 100, "life_support_unit": 110,
    "structural_scanner": 110,
    "jammer_array": 110, "decoy_launcher": 110,
    "gravity_generator": 110, "warp_coil": 110, "tractor_emitter": 110, "hull_field_emitter": 110,
    "cloaking_device": 110, "transporter_core": 100, "pattern_buffer": 100, "transporter_inhibitor": 90,
    "holo_projector": 110,
}
# The flak turret is drawn by its renderer every frame, not baked, so it has a budget of its own: today's capital
# turret is 60 quads, and this is for one within 32 m (`FlakTurretLod`), not for the plainer one beyond.
FLAK_TURRET_BUDGET = 260


def occludes(family):
    return family not in OPEN_FAMILIES


def block_name(family, grade):
    return f"{family}_{grade}" if grade else family


def exists(family, grade):
    return (STATES / f"{block_name(family, grade)}.json").is_file()


def _json(path):
    return json.loads(path.read_text(encoding="utf-8"))


def state_models(family, grade):
    """The names of the models a block's blockstate shows, in order."""
    text = (STATES / f"{block_name(family, grade)}.json").read_text(encoding="utf-8")
    return sorted(set(re.findall(r'"voidcraft:block/([a-z0-9_]+)"', text)))


def turns(family):
    """Whether a block has a facing or an axis. One without either stands the same way round for ever, so nobody knows
    which wall a player will see: its model must be the same from all four sides."""
    return any(key in line for line in (STATES / f"{family}.json").read_text(encoding="utf-8").splitlines()
               for key in ("facing=", "axis="))


def _cube(**faces):
    return {"elements": [{"from": [0, 0, 0], "to": [16, 16, 16],
                          "faces": {d: {"texture": f"#{faces[d]}", "cullface": d} for d in DIRECTIONS}}]}


# The vanilla parents Voidcraft's blocks use. `orientable` has no bottom of its own: it shows its top.
VANILLA = {
    "block/block": {},
    "block/cube": _cube(**{d: d for d in DIRECTIONS}),
    "block/cube_all": _cube(**{d: "all" for d in DIRECTIONS}),
    "block/cube_column": _cube(down="end", up="end", north="side", south="side", west="side", east="side"),
    "block/orientable": _cube(down="top", up="top", north="front", south="side", west="side", east="side"),
}


def load_model(name):
    """A committed block model with its parents folded in: {"textures", "elements" or "voidcraft_mesh_v1"}."""
    chain, reference = [], f"voidcraft:block/{name}"
    while reference:
        reference = reference.replace("minecraft:", "")
        if reference.startswith("voidcraft:block/"):
            model = _json(MODELS / f"{reference.split('/', 1)[1]}.json")
        elif reference in VANILLA:
            model = VANILLA[reference]
        else:
            raise ValueError(f"{name}: unknown parent model {reference}")
        chain.append(model)
        reference = model.get("parent")
    resolved = {"textures": {}}
    for model in reversed(chain):
        resolved["textures"].update(model.get("textures", {}))
        for key in ("elements", "voidcraft_mesh_v1", "ambientocclusion"):
            if key in model:
                resolved[key] = model[key]
    return resolved


_textures = {}


def texture_rows(reference):
    """A committed texture's pixels by its reference (`voidcraft:block/x`), first animation frame only."""
    if reference not in _textures:
        rows = read_png(TEXTURES / f"{reference.split('/', 1)[1]}.png")
        _textures[reference] = rows[:len(rows[0])]
    return _textures[reference]


def _resolve(textures, reference):
    for _ in range(8):
        if not reference.startswith("#"):
            return reference
        reference = textures[reference[1:]]
    raise ValueError(f"texture variable loop at {reference}")


# --------------------------------------------------------------------------------------------- face geometry

# A face to paint: its size is in texture pixels, `texels` of them to a block pixel.
Face = namedtuple("Face", "direction width height grade texels", defaults=(1,))


def face_size(start, end, direction):
    """A box face's width and height in block pixels, as seen from outside with up at the top."""
    dx, dy, dz = (end[i] - start[i] for i in range(3))
    return {"north": (dx, dy), "south": (dx, dy), "west": (dz, dy), "east": (dz, dy), "up": (dx, dz),
            "down": (dx, dz)}[direction]


def _corners(start, end, direction):
    """The face's corners in Minecraft's order: the texture's top left, bottom left, bottom right, top right."""
    (x0, y0, z0), (x1, y1, z1) = start, end
    return {
        "down": ((x0, y0, z1), (x0, y0, z0), (x1, y0, z0), (x1, y0, z1)),
        "up": ((x0, y1, z0), (x0, y1, z1), (x1, y1, z1), (x1, y1, z0)),
        "north": ((x1, y1, z0), (x1, y0, z0), (x0, y0, z0), (x0, y1, z0)),
        "south": ((x0, y1, z1), (x0, y0, z1), (x1, y0, z1), (x1, y1, z1)),
        "west": ((x0, y1, z0), (x0, y0, z0), (x0, y0, z1), (x0, y1, z1)),
        "east": ((x1, y1, z1), (x1, y0, z1), (x1, y0, z0), (x1, y1, z0)),
    }[direction]


def _default_uv(start, end, direction):
    (x0, y0, z0), (x1, y1, z1) = start, end
    return {
        "down": (x0, 16 - z1, x1, 16 - z0), "up": (x0, z0, x1, z1), "north": (16 - x1, 16 - y1, 16 - x0, 16 - y0),
        "south": (x0, 16 - y1, x1, 16 - y0), "west": (z0, 16 - y1, z1, 16 - y0),
        "east": (16 - z1, 16 - y1, 16 - z0, 16 - y0),
    }[direction]


def _turned(point, axis, angle, origin):
    """Turns a point about an axis through an origin, by degrees, the way Minecraft's element rotation does."""
    if not angle:
        return point
    # The CRT and libm disagree by one ulp on sin(radians(45)). Keep the baked element basis
    # identical on both platforms so a shadow probe on a face cannot change the packed atlas.
    if abs(angle) == 45:
        c, s = 0.7071067811865476, math.copysign(0.7071067811865475, angle)
    else:
        c, s = math.cos(math.radians(angle)), math.sin(math.radians(angle))
    x, y, z = (point[i] - origin[i] for i in range(3))
    x, y, z = {"x": (x, y * c - z * s, y * s + z * c), "y": (x * c + z * s, y, z * c - x * s),
               "z": (x * c - y * s, x * s + y * c, z)}[axis]
    return x + origin[0], y + origin[1], z + origin[2]


# ------------------------------------------------------------------------------------------- the solid grid

def _straight(element):
    return not element.get("rotation", {}).get("angle") and all(
        a < b for a, b in zip(element["from"], element["to"]))


class _Grid:
    """The unturned boxes of a model on the grid their own edges make: which cells are solid, and what each solid
    cell's outward faces are. Turned boxes are decoration to it: they close a hole in the block only where they fill it
    completely, and a face that lies inside one (the end of a stave in an eight-sided ring) is hidden."""

    def __init__(self, elements):
        self.elements = elements
        straight = [e for e in elements if _straight(e)]
        self.turned = [(e["from"], e["to"], e["rotation"]) for e in elements if not _straight(e) and "rotation" in e]
        self.lines = [sorted({0, 16} | {e[key][axis] for e in straight for key in ("from", "to")})
                      for axis in range(3)]
        self.at = [{value: i for i, value in enumerate(lines)} for lines in self.lines]
        self.solid, self.faces = set(), {}
        for index, element in enumerate(elements):
            if not _straight(element):
                continue
            spans = self.spans(element)
            self.solid.update(itertools.product(*spans))
            for direction in element["faces"]:
                for cell in self.cells(element, direction):
                    self.faces.setdefault((cell, direction), []).append(index)
        self.openings = self._openings()

    def spans(self, element):
        return [range(self.at[a][element["from"][a]], self.at[a][element["to"][a]]) for a in range(3)]

    def cells(self, element, direction):
        """The solid cells just inside one face of a box."""
        spans, axis = self.spans(element), AXIS[direction]
        spans[axis] = spans[axis][-1:] if direction in POSITIVE else spans[axis][:1]
        return itertools.product(*spans)

    @staticmethod
    def beyond(cell, direction):
        normal = NORMALS[direction]
        return cell[0] + normal[0], cell[1] + normal[1], cell[2] + normal[2]

    def outside(self, cell):
        """The block faces a cell lies beyond: none inside the block, one over a face, two or three at an edge."""
        found = []
        for direction in DIRECTIONS:
            axis = AXIS[direction]
            edge = self.at[axis][16 if direction in POSITIVE else 0]
            if cell[axis] >= edge if direction in POSITIVE else cell[axis] < edge:
                found.append(direction)
        return tuple(found)

    def _openings(self):
        """For every empty cell inside the block, the block faces its pocket of air opens on."""
        inside = [range(self.at[a][0], self.at[a][16]) for a in range(3)]
        empty = {cell for cell in itertools.product(*inside) if cell not in self.solid}
        filled = {cell for cell in empty if self._filled(cell)} if self.turned else set()
        empty -= filled
        openings, left = {}, set(empty)
        while left:
            pocket, queue, open_on = [], [left.pop()], set()
            while queue:
                cell = queue.pop()
                pocket.append(cell)
                for direction in DIRECTIONS:
                    near = self.beyond(cell, direction)
                    if near in left:
                        left.discard(near)
                        queue.append(near)
                    elif near not in empty and near not in filled and near not in self.solid:
                        open_on.add(direction)
            for cell in pocket:
                openings[cell] = frozenset(open_on)
        return openings

    def _filled(self, cell):
        """Whether turned boxes fill the whole of an empty cell, so that nobody sees across it."""
        spans = [(self.lines[a][cell[a]], self.lines[a][cell[a] + 1]) for a in range(3)]
        return all(self._turned_box_holds([low + (high - low) * share for (low, high), share in zip(spans, shares)])
                   for shares in itertools.product((0.01, 0.3, 0.5, 0.7, 0.99), repeat=3))

    def _turned_box_holds(self, point):
        for start, end, turn in self.turned:
            back = _turned(point, turn["axis"], -turn["angle"], turn["origin"])
            if all(a - 0.001 <= v <= b + 0.001 for a, v, b in zip(start, back, end)):
                return True
        return False

    def seen_from(self, cell, direction):
        """The block faces one face of a solid cell can be seen through, or None when another box covers it."""
        near = self.beyond(cell, direction)
        if near in self.solid or self.turned and self._in_a_turned_box(cell, direction):
            return None
        beyond = self.outside(near)
        return frozenset(beyond) if beyond else self.openings[near]

    def _in_a_turned_box(self, cell, direction):
        """Whether every one of nine points just outside a cell's face lies inside a turned box."""
        axis, normal = AXIS[direction], NORMALS[direction]
        spans = [(self.lines[a][cell[a]], self.lines[a][cell[a] + 1]) for a in range(3)]
        for shares in itertools.product((0.15, 0.5, 0.85), repeat=2):
            shares = list(shares)
            shares.insert(axis, 1.0 if direction in POSITIVE else 0.0)
            point = [low + (high - low) * share + 0.01 * n for (low, high), share, n in zip(spans, shares, normal)]
            if not self._turned_box_holds(point):
                return False
        return True

    def visible(self, element, direction):
        """The block faces each uncovered cell of a box's face is seen through (empty when the face is hidden)."""
        return [seen for seen in (self.seen_from(cell, direction) for cell in self.cells(element, direction))
                if seen is not None]

    def where(self, cell):
        return tuple(self.lines[a][cell[a]] if 0 <= cell[a] < len(self.lines[a]) else None for a in range(3))


# How far a part may stand out of the block's own cell, in pixels. The collision shape stays the whole cell, and a
# player's eye comes within 4.8 pixels of it, so a part a crew walks past may stand out 4 at the front and no more: at
# 6 the eye would be inside it. A part that works on the outside of the hull may reach 6. The walls, and every face of
# a block that never turns (`turns`), may stand out 2.
PROUD_INSIDE = 4
PROUD_OUTSIDE = 6
PROUD_SIDE = 2
OUTSIDE_FAMILIES = {
    "beam_mount", "spinal_mount", "phaser_array", "nullstar_launcher", "launcher_mount", "pointdefense_mount",
    "flak_cannon", "thruster", "main_engine", "lift_engine", "shield_emitter", "search_array", "survey_array",
    "fire_control_array", "jammer_array",
    "structural_scanner", "decoy_launcher", "tractor_emitter", "hull_field_emitter",
}
RULES = ("holes", "gaps", "culling", "proud", "pixels", "budget")


def problems(model, budget=None, atlas=None, occludes=True, texels=1, family=None, rules=RULES):
    """What is wrong with a block model: a list of sentences, empty for a sound one.

    @param model a model with its parents folded in (`load_model`, `Model.json`)
    @param budget the most quads it may have
    @param atlas its texture's size in pixels, or None to read each committed texture
    @param occludes whether the block hides its neighbours' faces (`occludes`)
    @param texels texture pixels to a block pixel
    @param family the family it belongs to, which decides `occludes`, `texels` and how far it may stand out
    @param rules which of `RULES` to check
    """
    if "elements" not in model:
        return []
    if family:
        occludes, texels = family not in OPEN_FAMILIES, TEXELS.get(family, 1)
    elements, found = model["elements"], []
    grid = _Grid(elements)
    if "holes" in rules:
        found += _holes(grid, occludes)
    if "gaps" in rules:
        found += _gaps(model)
    if "culling" in rules:
        found += _culling(grid)
    if "proud" in rules:
        reach = PROUD_OUTSIDE if family is None or family in OUTSIDE_FAMILIES else PROUD_INSIDE
        if family and not turns(family):
            reach = PROUD_SIDE
            found += _uneven(elements)
        found += _proud(elements, occludes, reach, model.get("ambientocclusion", True))
    if "pixels" in rules:
        found += _pixels(model, atlas, texels)
    quads = sum(len(e["faces"]) for e in elements)
    if "budget" in rules and budget is not None and quads > budget:
        found.append(f"{quads} quads, over the budget of {budget}")
    return list(dict.fromkeys(found))


def _holes(grid, occludes):
    found = []
    for cell in sorted(grid.solid):
        for direction in DIRECTIONS:
            if grid.seen_from(cell, direction) is None:
                continue
            drawn = grid.faces.get((cell, direction), ())
            if not drawn:
                found.append(f"no face {direction} of the box at {grid.where(cell)}: it is open to the inside")
            elif len(drawn) > 1:
                found.append(f"two faces {direction} on one plane at {grid.where(cell)}: they flicker")
    if occludes:
        for cell, open_on in sorted(grid.openings.items()):
            if len(open_on) > 1:
                found.append(f"see through from {' to '.join(sorted(open_on))} at {grid.where(cell)}: the "
                             "neighbour's face there is hidden, so the hull shows a hole")
    return found


def _dot(a, b):
    return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]


def _cross(a, b):
    return a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]


def _less(a, b):
    return a[0] - b[0], a[1] - b[1], a[2] - b[2]


def _ways(count=96):
    """Directions spread evenly over a ball (a golden-angle spiral), none of them along an edge of anything."""
    turn, out = math.pi * (3 - math.sqrt(5)), []
    for i in range(count):
        y = 1 - 2 * (i + 0.5) / count
        r = math.sqrt(1 - y * y)
        out.append((r * math.cos(turn * i + 0.3), y, r * math.sin(turn * i + 0.3)))
    return out


WAYS = _ways()
# Parts that run through each other stand a few hundredths of a pixel apart, so that they do not flicker. A gap or a
# step no wider than this is one of those, not a hole.
HAIR = 0.015


class _Plate:
    """A flat convex face, for whether a line of sight ends on it. Its corners are counterclockwise from outside."""

    def __init__(self, points):
        corners = []
        for point in points:
            if point not in corners:
                corners.append(point)
        normal = (0.0, 0.0, 0.0)
        for a, b in zip(corners, corners[1:] + corners[:1]):
            c = _cross(a, b)
            normal = normal[0] + c[0], normal[1] + c[1], normal[2] + c[2]
        length = math.sqrt(_dot(normal, normal))
        self.corners, self.normal = corners, tuple(v / length for v in normal)
        self.level = _dot(self.normal, corners[0])
        self.edges = []
        for a, b in zip(corners, corners[1:] + corners[:1]):
            inward = _cross(self.normal, _less(b, a))
            size = math.sqrt(_dot(inward, inward))
            inward = tuple(v / size for v in inward)
            self.edges.append((inward, _dot(inward, a)))

    def stops(self, eye, way):
        """Whether looking out from a point one way meets the back of this face, whose front is then what is seen."""
        facing = _dot(self.normal, way)
        if facing < 1e-6:
            return False
        depth = self.level - _dot(self.normal, eye)
        if depth < -HAIR:
            return False
        far = max(0.0, depth / facing)
        at = eye[0] + way[0] * far, eye[1] + way[1] * far, eye[2] + way[2] * far
        return all(_dot(inward, at) > edge - HAIR for inward, edge in self.edges)

    def samples(self, step=0.6, inset=0.03):
        """Points a hair in front of the face: along its edges, where one part first passes another, and over it."""
        middle = tuple(sum(p[i] for p in self.corners) / len(self.corners) for i in range(3))
        out = []
        for a, b in zip(self.corners, self.corners[1:] + self.corners[:1]):
            count = max(1, math.ceil(math.dist(a, b) / step))
            for i in range(count):
                t = (i + 0.5) / count
                rim = tuple(p + (q - p) * t for p, q in zip(a, b))
                reach = math.dist(rim, middle)
                for depth in {min(inset, reach / 2), reach * 0.4, reach * 0.75}:
                    out.append(tuple(r + (m - r) * depth / reach + HAIR / 2 * n for r, m, n in
                                     zip(rim, middle, self.normal)))
        return out


def seen_missing(drawn, left_out):
    """Which faces left out of a shape somebody outside it can see, so that they look through it: their names.

    A face may only be left out where another part covers it. From points on each one this looks out in every direction;
    a line of sight that leaves the shape without meeting the inside of a drawn face is one a player can look in along.

    @param drawn the faces that are drawn, each as its corners counterclockwise from outside
    @param left_out (name, corners) of the faces that are not
    """
    plates, found = [_Plate(points) for points in drawn], []
    for name, points in left_out:
        face = _Plate(points)
        ways = [way for way in WAYS if _dot(way, face.normal) > 0.05]
        last = None
        for eye in face.samples():
            for way in ways:
                if last and last.stops(eye, way):
                    continue
                last = next((plate for plate in plates if plate.stops(eye, way)), None)
                if last is None:
                    found.append(f"{name}, seen at {tuple(round(v, 1) for v in eye)} from towards "
                                 f"{tuple(round(v, 1) for v in way)}")
                    break
            else:
                continue
            break
    return found


def _gaps(model):
    """Faces left out of a turned box, or left to a turned box to cover, that can be seen. The grid cannot tell: it
    knows only unturned boxes."""
    if all(_straight(element) for element in model["elements"]):
        return []
    return list(_gaps_of(tuple(
        (tuple(e["from"]), tuple(e["to"]), tuple(d for d in DIRECTIONS if d in e["faces"]),
         (e["rotation"]["axis"], e["rotation"]["angle"], tuple(e["rotation"]["origin"])) if "rotation" in e else None)
        for e in model["elements"])))


@functools.lru_cache(maxsize=256)
def _gaps_of(boxes):
    """`_gaps` of a shape alone: the states of one block mostly differ in their pictures, not their shape."""
    drawn, left_out = [], []
    for index, (start, end, faces, turn) in enumerate(boxes):
        for direction in DIRECTIONS:
            points = tuple(_turned(p, *(turn or ("x", 0, (8, 8, 8)))) for p in _corners(start, end, direction))
            if direction in faces:
                drawn.append(points)
            else:
                left_out.append((f"box {index} {direction}", points))
    return tuple(f"a face left out can be seen: {where}" for where in seen_missing(drawn, left_out))


def _culling(grid):
    found = []
    for index, element in enumerate(grid.elements):
        if not _straight(element):
            continue
        for direction, face in element["faces"].items():
            seen = grid.visible(element, direction)
            if not seen:
                found.append(f"box {index} {direction}: another box hides this face, so it is a wasted quad")
                continue
            cullface = face.get("cullface")
            if any(not opening for opening in seen):
                found.append(f"box {index} {direction}: a face in a closed pocket is never seen")
            only = seen[0] if all(opening == seen[0] and len(opening) == 1 for opening in seen) else None
            right = next(iter(only)) if only else None
            if cullface is not None and cullface != right:
                found.append(f"box {index} {direction}: culled by its {cullface} neighbour, but seen from elsewhere")
            elif cullface is None and right:
                found.append(f"box {index} {direction}: never culled, though only its {right} neighbour can hide it")
    return found


def _proud(elements, occludes, front, smooth):
    found = []
    for index, element in enumerate(elements):
        points = list(itertools.product(*zip(element["from"], element["to"])))
        turn = element.get("rotation")
        if turn:
            points = [_turned(p, turn["axis"], turn["angle"], turn["origin"]) for p in points]
        low = [min(p[a] for p in points) for a in range(3)]
        high = [max(p[a] for p in points) for a in range(3)]
        out = {}
        for direction in DIRECTIONS:
            axis = AXIS[direction]
            reach = high[axis] - 16 if direction in POSITIVE else -low[axis]
            if reach > 0.001:
                out[direction] = reach
        for axis in range(3):
            edges = [name for name, at, edge in (("low", low[axis], 0), ("high", high[axis], 16)) if at == edge]
            if len(out) == 1 and occludes and edges and AXIS[next(iter(out))] != axis:
                found.append(f"box {index} stands out along the block's very edge: keep a proud part 1 pixel in, or "
                             "its side lies on the face of the block next to it and flickers")
        for direction, reach in out.items():
            limit = front if direction == "north" else PROUD_SIDE
            if reach > limit + 0.001:
                found.append(f"box {index} stands {reach:g} pixels out of the {direction} face; the limit is {limit}")
        if len(out) > 1 and occludes:
            found.append(f"box {index} passes the block's corner ({' and '.join(sorted(out))}): a plate must stay "
                         "over its own face")
        if out and smooth:
            found.append("a part stands out of the block, so the model needs \"ambientocclusion\": false: with smooth "
                         "light Minecraft lights its edges from inside the hull beside it, which is black")
    return found


def _uneven(elements):
    """Boxes that are not repeated a quarter turn on, of a block that never turns."""
    boxes = {(*e["from"], *e["to"]) for e in elements if not e.get("rotation")}
    missing = [box for box in sorted(boxes) if (16 - box[5], box[1], box[0], 16 - box[2], box[4], box[3]) not in boxes]
    return [f"the block never turns, so all four walls must match: the box {box[:3]} to {box[3:]} is on one side only"
            for box in missing]


def _pixels(model, atlas, texels):
    found = []
    for index, element in enumerate(model["elements"]):
        for direction, face in element["faces"].items():
            if atlas is None:
                size = len(texture_rows(_resolve(model["textures"], face["texture"]))[0])
            else:
                size = atlas
            uv = face.get("uv") or _default_uv(element["from"], element["to"], direction)
            across, down = abs(uv[2] - uv[0]) * size / 16, abs(uv[3] - uv[1]) * size / 16
            if face.get("rotation", 0) in (90, 270):
                across, down = down, across
            width, height = face_size(element["from"], element["to"], direction)
            if abs(across - width * texels) > 0.01 or abs(down - height * texels) > 0.01:
                found.append(f"box {index} {direction}: wrong pixel size, {across:g}x{down:g} texture pixels on "
                             f"{width:g}x{height:g}")
    return found


# ------------------------------------------------------------------------------------------------ painting

Palette = namedtuple("Palette", "plate steel dark recess trim mark mark_dark core")


def rgb(text):
    return tuple(int(text[i:i + 2], 16) for i in (1, 3, 5))


# The two classes' materials. Every value is one their committed textures hold or are painted from
# (scripts/render-five-class-textures.py): plate and steel are the class's hull plate and gunmetal, mark is its band.
PALETTES = {
    SUPERCAPITAL: Palette(plate=rgb("#9698A6"), steel=rgb("#4E5060"), dark=rgb("#2B3038"), recess=rgb("#171A1F"),
                          trim=rgb("#BEC4CA"), mark=rgb("#C6B0F0"), mark_dark=rgb("#583E8C"), core=rgb("#E2CCFF")),
    STRATEGIC: Palette(plate=rgb("#68747A"), steel=rgb("#2E363C"), dark=rgb("#1E2125"), recess=rgb("#0F1215"),
                       trim=rgb("#A8B0BA"), mark=rgb("#96E8F0"), mark_dark=rgb("#184654"), core=rgb("#ECFFFF")),
}
# What a lit part means, whichever class it is on (docs/visual-language.md, "Colour semantics").
POWER = rgb("#E8A317")
COOLANT = rgb("#2E9ED6")
DANGER = rgb("#D64545")


def solid(colour):
    return tuple(colour[:3]) + (255,)


def shift(colour, delta):
    return tuple(max(0, min(255, int(round(c + delta)))) for c in colour[:3]) + (255,)


class Paint:
    """A small picture in RGBA pixels. Rectangles are given by their edges, so (0, 0, 2, 1) is two pixels wide."""

    def __init__(self, width, height, colour):
        self.width, self.height = math.ceil(width), math.ceil(height)
        self.rows = [[solid(colour)] * self.width for _ in range(self.height)]

    def put(self, x, y, colour):
        if 0 <= x < self.width and 0 <= y < self.height:
            self.rows[y][x] = solid(colour)

    def rect(self, x0, y0, x1, y1, colour):
        for y in range(max(0, y0), min(self.height, y1)):
            for x in range(max(0, x0), min(self.width, x1)):
                self.rows[y][x] = solid(colour)
        return self

    def frame(self, x0, y0, x1, y1, colour):
        for x0_, y0_, x1_, y1_ in ((x0, y0, x1, y0 + 1), (x0, y1 - 1, x1, y1), (x0, y0, x0 + 1, y1),
                                   (x1 - 1, y0, x1, y1)):
            self.rect(x0_, y0_, x1_, y1_, colour)
        return self

    def grained(self, amount=1.5, salt=0):
        """The hull plates' own fixed grain, so a new part does not look flat beside them."""
        for y in range(self.height):
            for x in range(self.width):
                self.rows[y][x] = shift(self.rows[y][x], amount * grain(x, y, salt))
        return self


def plate(width, height, colour, salt=0, bevel=14):
    """An armour plate: a lit top and left edge, a shaded bottom and right one, and the hull's grain between."""
    paint = Paint(width, height, colour).grained(salt=salt)
    w, h = paint.width, paint.height
    if w > 2 and h > 2:
        paint.rect(0, 0, w, 1, shift(colour, bevel)).rect(0, 0, 1, h, shift(colour, bevel * 0.6))
        paint.rect(0, h - 1, w, h, shift(colour, -bevel * 1.4)).rect(w - 1, 0, w, h, shift(colour, -bevel))
    return paint


def bolts(paint, colour, inset=1):
    """A bolt in each corner: a lit pixel with its shadow below it."""
    for x in (inset, paint.width - 1 - inset):
        for y in (inset, paint.height - 2 - inset):
            paint.put(x, y, shift(colour, 34))
            paint.put(x, y + 1, shift(colour, -30))
    return paint


def slats(paint, x0, y0, x1, y1, colour, dark, step=2):
    """Cooling fins or a louvre: lit slats a pixel high with a dark gap under each."""
    for y in range(y0, y1):
        paint.rect(x0, y, x1, y + 1, colour if (y - y0) % step == 0 else dark)
    return paint


def hazard(paint, x0, y0, x1, y1, colour, dark):
    """A warning strip: two-pixel diagonal bars. Only beside something that moves, fires or is hot."""
    for y in range(max(0, y0), min(paint.height, y1)):
        for x in range(max(0, x0), min(paint.width, x1)):
            paint.put(x, y, colour if (x + y) % 4 < 2 else dark)
    return paint


BAND_HEIGHT = {SUPERCAPITAL: 5, STRATEGIC: 4}


def class_band(paint, grade, top=None, x0=1, x1=None, scale=1):
    """Paints the class band across a plate, as every flat texture of the class carries it (ADR-0174).

    Supercapital: two 2-pixel violet bands with a pixel between them. Strategic: one 4-pixel cyan band with a bright
    seam through it and a dark diamond at its centre. `top` defaults to the flat textures' own place, row 9 of 16.
    `scale` is the texture pixels to a block pixel (`Face.texels`), so a finer texture has the same size of band.
    """
    colours, x1 = PALETTES[grade], paint.width - 1 if x1 is None else x1
    top = round(paint.height * 9 / 16) if top is None else top
    centre = (x0 + x1) / 2
    for y in range(max(0, top), min(paint.height, top + BAND_HEIGHT[grade] * scale)):
        row = (y - top) // scale
        for x in range(max(0, x0), min(paint.width, x1)):
            colour, weight = colours.mark, 0.88
            if grade == SUPERCAPITAL:
                if row == 2:
                    continue
            elif abs(x + 0.5 - centre) + abs(y + 0.5 - top - 2 * scale) <= 2 * scale:
                colour, weight = colours.mark_dark, 0.95
            elif row in (1, 2):
                colour, weight = colours.core, 0.95
            paint.rows[y][x] = _base.tint(colour, paint.rows[y][x], weight)
    return paint


# --------------------------------------------------------------------------------------------------- models

def _number(value):
    value = round(value, 5)
    return int(value) if value == int(value) else value


class Model:
    """One block model built from boxes in block pixels, authored facing north, with one painted texture.

    `box` takes the box's two corners and how to paint it: a function given a `Face` (direction, width and height in
    texture pixels, grade) that returns a `Paint` of that size, or a dict of such functions by direction, where "side"
    stands for the four walls and "all" for any face not named. Everything else is worked out here: faces another box
    hides are left out, each remaining face gets pixels of its own (equal pictures are shared), and each face that only
    one neighbour can hide carries that neighbour's cullface, so a part buried in a hull costs nothing.

    With `moving` it is a part some renderer poses and draws, such as a turret: it has no neighbours, so it gets no
    cullfaces and may be longer than a block.
    """

    def __init__(self, name, grade, budget=None, family=None, atlas=None, occludes=True, texture=None, moving=False):
        self.name, self.grade, self.family = name, grade, family
        self.budget = BUDGETS[family] if budget is None else budget
        self.occludes = family not in OPEN_FAMILIES if family else occludes and not moving
        self.moving = moving
        self.texels = TEXELS.get(family, 1)
        self.atlas = atlas or 64 * self.texels
        self.texture_name = texture or name
        self.boxes = []
        self._built = None

    def box(self, start, end, paint, name="", skip=(), cull=None, turn=None):
        """Adds a box. `turn` is (axis, angle, origin) with one of Minecraft's angles; `cull` is only for a turned box,
        whose faces cannot be worked out: the neighbour that hides all of it. `skip` leaves faces out on purpose."""
        if any(a >= b for a, b in zip(start, end)):
            raise ValueError(f"{self.name}: box {name or len(self.boxes)} has no volume: {start} to {end}")
        if any(not -16 <= v <= 32 for v in (*start, *end)):
            raise ValueError(f"{self.name}: box {name or len(self.boxes)} is outside what Minecraft allows")
        if turn and (turn[0] not in ("x", "y", "z") or turn[1] not in (-45, -22.5, 22.5, 45)):
            raise ValueError(f"{self.name}: Minecraft turns a box about one axis by 22.5 or 45 degrees, not {turn}")
        self.boxes.append({"start": tuple(start), "end": tuple(end), "paint": paint, "name": name, "skip": set(skip),
                           "cull": cull, "turn": turn})
        self._built = None
        return self

    def _painted(self, box, direction):
        paint = box["paint"]
        if isinstance(paint, dict):
            side = "side" if AXIS[direction] != 1 else None
            paint = paint.get(direction) or paint.get(side) or paint["all"]
        width, height = face_size(box["start"], box["end"], direction)
        face = Face(direction, math.ceil(width * self.texels), math.ceil(height * self.texels), self.grade,
                    self.texels)
        picture = paint(face)
        if (picture.width, picture.height) != (face.width, face.height):
            raise ValueError(f"{self.name}: {box['name'] or 'a box'} {direction} is {face.width}x{face.height} "
                             f"pixels, but its paint is {picture.width}x{picture.height}")
        return tuple(tuple(row) for row in picture.rows)

    def _build(self):
        if self._built:
            return self._built
        elements = [{"from": [_number(v) for v in box["start"]], "to": [_number(v) for v in box["end"]],
                     "faces": {d: {} for d in DIRECTIONS if d not in box["skip"]}} for box in self.boxes]
        for element, box in zip(elements, self.boxes):
            if box["turn"]:
                axis, angle, origin = box["turn"]
                element["rotation"] = {"origin": [_number(v) for v in origin], "axis": axis, "angle": angle}
        grid = _Grid(elements)
        pictures = {}
        for index, (element, box) in enumerate(zip(elements, self.boxes)):
            for direction in list(element["faces"]):
                cull = box["cull"]
                if not box["turn"]:
                    seen = grid.visible(element, direction)
                    if not seen:
                        del element["faces"][direction]
                        continue
                    only = seen[0] if all(opening == seen[0] and len(opening) == 1 for opening in seen) else None
                    cull = next(iter(only)) if only and not self.moving else None
                pictures.setdefault(self._painted(box, direction), []).append((index, direction))
                if cull:
                    element["faces"][direction]["cullface"] = cull
        places = self._pack(pictures)
        for picture, (x, y) in places.items():
            for index, direction in pictures[picture]:
                box, face = self.boxes[index], elements[index]["faces"][direction]
                width, height = face_size(box["start"], box["end"], direction)
                scale = 16 / self.atlas
                face["uv"] = [_number(v * scale) for v in (x, y, x + width * self.texels, y + height * self.texels)]
                face["texture"] = "#skin"
        self._built = ([e for e in elements if e["faces"]], places)
        return self._built

    def _pack(self, pictures):
        """A place in the texture for each different picture: tallest first, along shelves, or closer together when
        they do not fit that way."""
        order = sorted(pictures, key=lambda p: (-len(p), -len(p[0]), pictures[p][0]))
        places = self._shelved(order) or self._fitted(order)
        if places is None:
            area = sum(len(p) * len(p[0]) for p in pictures)
            raise ValueError(f"{self.name}: its faces need {area} pixels and do not fit a {self.atlas} pixel "
                             "square texture; share more faces' paint or pass a larger atlas")
        return places

    def _shelved(self, order):
        places, x, y, shelf = {}, 0, 0, 0
        for picture in order:
            width, height = len(picture[0]), len(picture)
            if x + width > self.atlas:
                x, y, shelf = 0, y + shelf, 0
            if width > self.atlas or y + height > self.atlas:
                return None
            places[picture] = (x, y)
            x, shelf = x + width, max(shelf, height)
        return places

    def _fitted(self, order):
        """Each picture in the corner of the free rectangle it fills best, whose rest stays free as two others."""
        places, free = {}, [(0, 0, self.atlas, self.atlas)]
        for picture in order:
            width, height = len(picture[0]), len(picture)
            fits = [(min(w - width, h - height), y, x, w, h) for x, y, w, h in free if w >= width and h >= height]
            if not fits:
                return None
            _, y, x, w, h = min(fits)
            free.remove((x, y, w, h))
            places[picture] = (x, y)
            if w - width > h - height:
                rest = (x + width, y, w - width, h), (x, y + height, width, h - height)
            else:
                rest = (x + width, y, w - width, height), (x, y + height, w, h - height)
            free += [part for part in rest if part[2] and part[3]]
        return places

    def json(self):
        """The model as Minecraft reads it."""
        reference = f"voidcraft:block/{self.texture_name}"
        return {"parent": "block/block", "ambientocclusion": False,
                "textures": {"particle": reference, "skin": reference}, "elements": self._build()[0]}

    def texture(self):
        """The model's texture as pixel rows. Unused space takes the plate's colour, so mipmaps do not darken edges."""
        rows = [[solid(PALETTES[self.grade].steel)] * self.atlas for _ in range(self.atlas)]
        for picture, (x, y) in self._build()[1].items():
            for dy, line in enumerate(picture):
                rows[y + dy][x:x + len(line)] = line
        return rows

    def quads(self):
        return sum(len(e["faces"]) for e in self._build()[0])

    def problems(self):
        return problems(self.json(), budget=self.budget, atlas=self.atlas, occludes=self.occludes, texels=self.texels,
                        family=self.family, rules=("holes", "pixels", "budget") if self.moving else RULES)

    def files(self):
        """The model and its texture by path. Fails, naming every problem, rather than write an unsound model."""
        wrong = self.problems()
        if wrong:
            raise ValueError(f"{self.name}:\n  " + "\n  ".join(wrong))
        return {MODELS / f"{self.name}.json": encoded(self.json()),
                TEXTURES / f"{self.texture_name}.png": png_bytes(self.texture())}

    def quads_for_preview(self):
        return model_quads(self.json(), {f"voidcraft:block/{self.texture_name}": self.texture()})


def encoded(model):
    return (json.dumps(model, indent=2) + "\n").encode("utf-8")


def family_files(family, grade, models, item=None):
    """Every file one family needs in one class, by path.

    @param models the family's `Model`s: one for every name the block's blockstate shows (see `state_models`)
    @param item a moving `Model` for the inventory, only for a family whose inventory picture is a model of its own (the
        flak cannon, which shows its turret there); its texture needs a name the block's model does not use
    The blockstate and the inventory picture are the standard block's with the class's model names, so a class can never
    have other states or show another one of them.
    """
    block = block_name(family, grade)
    drawn, wanted = {model.name for model in models}, set(state_models(family, grade))
    if wanted - drawn:
        raise ValueError(f"{block}: its blockstate also shows {', '.join(sorted(wanted - drawn))}")
    files = {}
    for model in models:
        files.update(model.files())
    if block not in drawn:
        files[MODELS / f"{block}.json"] = encoded({"parent": f"voidcraft:block/{sorted(wanted)[0]}"})
    flat = load_script("render-five-class-textures.py")
    files[STATES / f"{block}.json"] = flat.variant_blockstate(family, grade).encode("utf-8")
    standard = _json(ITEMS / f"{family}.json")
    if ("elements" in standard) != (item is not None):
        needed = "a model of its own: pass one as `item`" if item is None else "one of its block models: pass no `item`"
        raise ValueError(f"{block}: its inventory picture is {needed}")
    if item:
        files.update({path: data for path, data in item.files().items() if path.parent == TEXTURES})
        files[ITEMS / f"{block}.json"] = encoded({**item.json(), "display": standard["display"]})
    else:
        files[ITEMS / f"{block}.json"] = encoded({"parent": "voidcraft:block/" + flat.variant_name(
            family, standard["parent"].split("/", 1)[1], grade)})
    return files


def run(files, arguments, previews=None):
    """The command line of a family's script: writes `files`, or with --check fails when one differs from the
    committed one, or with --preview DIR writes `previews` (name to a picture) there and nothing else."""
    if arguments == ["--check"]:
        wrong = [path for path, data in sorted(files.items()) if not path.is_file() or path.read_bytes() != data]
        for path in wrong:
            print(f"stale: {path}")
        print(f"{len(files)} files: {'STALE' if wrong else 'current'}")
        return 1 if wrong else 0
    if len(arguments) == 2 and arguments[0] == "--preview":
        folder = Path(arguments[1])
        folder.mkdir(parents=True, exist_ok=True)
        for name, picture in (previews or {}).items():
            (folder / f"{name}.png").write_bytes(png_bytes(picture))
            print(f"wrote {folder / name}.png")
        return 0
    if arguments:
        print("usage: [--check | --preview DIR]")
        return 2
    for path, data in files.items():
        path.write_bytes(data)
    print(f"wrote {len(files)} files")
    return 0


# --------------------------------------------------------------------------------------------- the shared casing

def armour(colour, salt=0, bolted=False, band=None):
    """A paint for a box's faces: a plate in one colour, with bolts in its corners or the class band across it.

    @param band the pixel row the band starts at, or None for no band; a face with no room for it stays plain
    """
    def paint(face):
        picture = plate(face.width, face.height, colour, salt + DIRECTIONS.index(face.direction))
        if bolted and face.width > 5 and face.height > 5:
            bolts(picture, colour)
        if band is not None and face.width > 5 and face.height >= band + BAND_HEIGHT[face.grade] * face.texels:
            class_band(picture, face.grade, top=band, scale=face.texels)
        return picture
    return paint


def panel(colour, inner, salt=0, inset=2):
    """A paint for a large wall: a thick rim with a bolt in each corner, and a plate let into it one step down."""
    def paint(face):
        picture = plate(face.width, face.height, colour, salt)
        x1, y1 = picture.width - inset, picture.height - inset
        if x1 - inset > 4 and y1 - inset > 4:
            let_in = plate(x1 - inset, y1 - inset, inner, salt + 1, bevel=-12)
            for y, row in enumerate(let_in.rows):
                picture.rows[inset + y][inset:x1] = row
            seam = (inset + y1) // 2 - 1
            picture.rect(inset + 1, seam, x1 - 1, seam + 1, shift(inner, -16))
            picture.rect(inset + 1, seam + 1, x1 - 1, seam + 2, shift(inner, 9))
            for x, y in itertools.product((0, picture.width - 1), (0, picture.height - 1)):
                picture.put(x, y, shift(colour, 30))
        return picture
    return paint


def capped(colour, cap, mark=None, weight=0.8):
    """A paint for a long bar: the class's mark over steel between two dark clamps, its top row lit."""
    def paint(face):
        picture = plate(face.width, face.height, colour, 6)
        if face.width >= 8:
            for y, row in enumerate(picture.rows):
                for x in range(picture.width):
                    if x < 2 or x >= picture.width - 2:
                        row[x] = shift(cap, 12 if y == 0 else -4)
                    elif mark:
                        row[x] = _base.tint(mark, shift(colour, 40 if y == 0 else 0), weight)
        return picture
    return paint


def railed(colour, line):
    """A paint for an upright rail: steel with a lit line let into the middle of its broad face."""
    def paint(face):
        picture = plate(face.width, face.height, colour, 6)
        if face.width >= 3 and face.height >= 8:
            middle = picture.width // 2
            picture.rect(middle, 2, middle + 1, picture.height - 2, _base.tint(line, shift(colour, 30), 0.85))
            picture.put(middle, 1, shift(colour, -40))
            picture.put(middle, picture.height - 2, shift(colour, -40))
        return picture
    return paint


def louvre(colour, dark, margin=3):
    """A paint for a cooling grille: a plate with a panel of slats let into it."""
    def paint(face):
        picture = plate(face.width, face.height, colour, 7)
        x1, y1 = picture.width - margin, picture.height - margin
        picture.frame(margin - 1, margin - 1, x1 + 1, y1 + 1, shift(colour, -26))
        return slats(picture, margin, margin, x1, y1, shift(dark, 26), dark)
    return paint


def lit(edge, core, inset=1):
    """A paint for a lamp or a hot throat: one colour with a paler middle. Only for a part that is lit for a reason."""
    def paint(face):
        picture = Paint(face.width, face.height, edge)
        return picture.rect(inset, inset, picture.width - inset, picture.height - inset, core)
    return paint


def sided(build, start, end, paint, name=""):
    """Adds the same box to the east and west walls. It is written for the east wall."""
    (x0, y0, z0), (x1, y1, z1) = start, end
    build.box((x0, y0, z0), (x1, y1, z1), paint, f"{name} east")
    build.box((16 - x1, y0, z0), (16 - x0, y1, z1), paint, f"{name} west")


BAY = {SUPERCAPITAL: (3, 6, 13, 13), STRATEGIC: (4, 6, 12, 13)}
CASING_QUADS = {SUPERCAPITAL: 62, STRATEGIC: 70}


def casing(name, grade, bay=None, depth=3, walls=True, **options):
    """The body both classes share: a closed cube with a bay in its front for the working part.

    Supercapital is a jaw: two proud belts of armour below the bay with the class's double band on them, and a brow
    above. Strategic is a cage: two rails up the front and two up each side, tied by one belt with the lit band.

    @param bay the opening in the front, (x0, y0, x1, y1) in block pixels; it must leave a rim of 1 pixel or more
    @param depth how deep the bay is, in pixels
    @param walls whether the belts and rails run round the east and west walls too (20 and 32 quads)
    @param options for `Model`: the family or a budget, the texture's size
    @return the model; add the working part with `box`
    """
    build, colours = Model(name, grade, **options), PALETTES[grade]
    x0, y0, x1, y1 = bay or BAY[grade]
    frame = armour(colours.steel, 1, bolted=True)
    inner = shift(colours.steel, 22 if grade == SUPERCAPITAL else 14)
    wall = panel(colours.steel, inner, 2)
    body = {"up": wall, "down": wall, "side": wall, "south": louvre(colours.steel, colours.recess),
            "north": lambda face: Paint(face.width, face.height, colours.recess).grained(salt=4)}
    build.box((0, 0, depth), (16, 16, 16), body, "body")
    build.box((0, 0, 0), (16, y0, depth), frame, "sill")
    build.box((0, y1, 0), (16, 16, depth), frame, "lintel")
    build.box((0, y0, 0), (x0, y1, depth), frame, "cheek west")
    build.box((x1, y0, 0), (16, y1, depth), frame, "cheek east")
    if grade == SUPERCAPITAL:
        belt = capped(colours.plate, colours.steel, colours.mark)
        build.box((1, 1, -1), (15, 6, 0), armour(colours.recess, 8), "jaw")
        build.box((1, 13, -2), (15, 15, 0), capped(colours.plate, colours.steel), "brow")
        for low in (1, 4):
            build.box((1, low, -2), (15, low + 2, -1), belt, "belt")
            if walls:
                sided(build, (16, low, 1), (17, low + 2, 15), belt, "belt")
        return build
    rail = railed(colours.plate, colours.mark)
    belt = armour(colours.dark, 8, band=0)
    build.box((1, 1, -2), (4, 15, 0), rail, "rail")
    build.box((12, 1, -2), (15, 15, 0), rail, "rail")
    build.box((1, 2, -3), (15, 6, -2), belt, "belt")
    if walls:
        for z in (1, 12):
            sided(build, (16, 1, z), (17, 15, z + 3), rail, "rail")
        sided(build, (17, 2, 1), (18, 6, 15), belt, "belt")
    return build


POD_QUADS = {SUPERCAPITAL: 66, STRATEGIC: 70}


def around(build, start, end, paint, name=""):
    """Adds the same box to all four walls. It is written for the north wall."""
    (x0, y0, z0), (x1, y1, z1) = start, end
    for turn in range(4):
        build.box((x0, y0, z0), (x1, y1, z1), paint, f"{name} {turn}")
        x0, z0, x1, z1 = 16 - z1, x0, 16 - z0, x1
    return build


def pod(name, grade, **options):
    """The casing for a block that never turns: the same armour on all four walls, and no bay.

    Supercapital stands 1 pixel proud all round, strategic 2, so the bigger class is the bigger block. The working part
    goes on every wall (`around`), between y 7 and 13 for supercapital and y 7 and 14 for strategic, and on the roof.
    """
    build, colours = Model(name, grade, **options), PALETTES[grade]
    inner = shift(colours.steel, 22 if grade == SUPERCAPITAL else 14)
    build.box((0, 0, 0), (16, 16, 16), panel(colours.steel, inner, 2), "body")
    if grade == SUPERCAPITAL:
        belt = capped(colours.plate, colours.steel, colours.mark)
        for low in (1, 4):
            around(build, (1, low, -1), (15, low + 2, 0), belt, "belt")
        return around(build, (1, 13, -1), (15, 15, 0), capped(colours.plate, colours.steel), "brow")
    rail = railed(colours.plate, colours.mark)
    around(build, (1, 1, -1), (4, 15, 0), rail, "rail")
    around(build, (12, 1, -1), (15, 15, 0), rail, "rail")
    return around(build, (1, 2, -2), (15, 6, -1), armour(colours.dark, 8, band=0), "belt")


def example(grade):
    """A casing with a working part in it: the smallest whole model, to copy from. No block uses it."""
    colours = PALETTES[grade]
    build = casing(f"example_{grade}", grade, budget=100)
    steel, bright = armour(colours.dark, 11), armour(colours.trim, 12)
    reach = 3 if grade == SUPERCAPITAL else 5
    build.box((5, 5, -1), (11, 11, 3), armour(colours.plate, 10), "breech")
    build.box((6, 6, 1 - reach), (10, 10, -1), steel, "barrel")
    build.box((5, 5, -reach), (11, 11, 1 - reach), bright, "muzzle")
    build.box((7, 7, -reach - 0.5), (9, 9, -reach), lit(colours.mark, colours.core, 0), "lens")
    return build


# ------------------------------------------------------------------------------------------------- pictures

Quad = namedtuple("Quad", "points uvs rows shade cullface")
View = namedtuple("View", "yaw pitch zoom centre", defaults=((8.0, 8.0, 8.0),))

# The two angles every design sheet is drawn from: the front, right side and top, then the front and left side from low.
VIEWS = (View(35, 28, 0.56), View(-55, 10, 0.56))
PROFILE = View(90, 0, 0.56)


def model_quads(model, textures=None):
    """A resolved model's quads, with their textures looked up among `textures` and then the committed files."""
    textures = textures or {}

    def rows_of(reference):
        reference = _resolve(model["textures"], reference)
        return textures[reference] if reference in textures else texture_rows(reference)

    quads = []
    for face in model.get("voidcraft_mesh_v1", {}).get("faces", ()):
        vertices = model["voidcraft_mesh_v1"]["vertices"]
        quads.append(Quad(tuple(tuple(vertices[i]) for i in face["vertices"]),
                          tuple((u / 16, v / 16) for u, v in face["uv"]), rows_of(face["texture"]), None,
                          face.get("cullface")))
    for element in model.get("elements", ()):
        turn = element.get("rotation") or {"axis": "x", "angle": 0, "origin": (8, 8, 8)}
        for direction, face in element["faces"].items():
            points = tuple(_turned(p, turn["axis"], turn["angle"], turn["origin"])
                           for p in _corners(element["from"], element["to"], direction))
            u0, v0, u1, v1 = face.get("uv") or _default_uv(element["from"], element["to"], direction)
            uvs = ((u0, v0), (u0, v1), (u1, v1), (u1, v0))
            step = face.get("rotation", 0) // 90
            uvs = tuple((u / 16, v / 16) for u, v in uvs[step:] + uvs[:step])
            quads.append(Quad(points, uvs, rows_of(face["texture"]), None if element.get("shade", True) else 1.0,
                              face.get("cullface")))
    return quads


def _direction_of(points):
    normal = [0.0, 0.0, 0.0]
    for (ax, ay, az), (bx, by, bz) in zip(points, points[1:] + points[:1]):
        normal[0] += (ay - by) * (az + bz)
        normal[1] += (az - bz) * (ax + bx)
        normal[2] += (ax - bx) * (ay + by)
    return max(DIRECTIONS, key=lambda d: sum(n * m for n, m in zip(normal, NORMALS[d]))), normal


def placed(quads, offset=(0, 0, 0), x=0, y=0, hidden=()):
    """Quads as a blockstate shows them: turned by its `x` and `y`, moved by `offset` pixels, and without the faces
    whose neighbour (a direction in the world, in `hidden`) hides them."""
    out = []
    for quad in quads:
        def turned(point):
            return _turned(_turned(point, "x", -x, (8, 8, 8)), "y", -y, (8, 8, 8))
        points = tuple(turned(p) for p in quad.points)
        if quad.cullface:
            tip = turned(tuple(8 + 8 * n for n in NORMALS[quad.cullface]))
            if max(DIRECTIONS, key=lambda d: sum((t - 8) * n for t, n in zip(tip, NORMALS[d]))) in hidden:
                continue
        out.append(quad._replace(points=tuple(tuple(p[i] + offset[i] for i in range(3)) for p in points)))
    return out


def posed(quads, yaw=0, elevation=0, pivot=(8, 8, 8)):
    """A moving part's quads, raised about its trunnion and then turned on its block's axis, both in degrees."""
    return [quad._replace(points=tuple(_turned(_turned(p, "x", elevation, pivot), "y", yaw, (8, 8, 8))
                                       for p in quad.points)) for quad in quads]


def render(quads, view, size, samples=2):
    """Draws quads without perspective, as RGBA rows with a clear background. Back faces are not drawn, as in the
    game, so a hole in a model is a hole in the picture. `zoom` 1 makes a block pixel size / 16 wide."""
    yaw, pitch = math.radians(view.yaw), math.radians(view.pitch)
    forward = (-math.sin(yaw) * math.cos(pitch), -math.sin(pitch), math.cos(yaw) * math.cos(pitch))
    right = (-math.cos(yaw), 0.0, -math.sin(yaw))
    up = (right[1] * forward[2] - right[2] * forward[1], right[2] * forward[0] - right[0] * forward[2],
          right[0] * forward[1] - right[1] * forward[0])
    side = size * samples
    scale = side / 16 * view.zoom
    depth = [math.inf] * (side * side)
    colour = [None] * (side * side)
    for quad in quads:
        direction, normal = _direction_of(quad.points)
        if sum(n * f for n, f in zip(normal, forward)) >= 0:
            continue
        shade = SHADE[direction] if quad.shade is None else quad.shade
        flat = []
        for point in quad.points:
            local = [point[i] - view.centre[i] for i in range(3)]
            flat.append((side / 2 + scale * sum(a * b for a, b in zip(local, right)),
                         side / 2 - scale * sum(a * b for a, b in zip(local, up)),
                         sum(a * b for a, b in zip(local, forward))))
        for corners in ((0, 1, 2), (0, 2, 3))[:len(flat) - 2]:
            _fill([flat[i] for i in corners], [quad.uvs[i] for i in corners], quad.rows, shade, side, depth, colour)
    return _shrink(colour, side, samples)


def _fill(points, uvs, rows, shade, side, depth, colour):
    (ax, ay, az), (bx, by, bz), (cx, cy, cz) = points
    area = (bx - ax) * (cy - ay) - (cx - ax) * (by - ay)
    if abs(area) < 1e-9:
        return

    def slope(a, b, c):
        return (((b - a) * (cy - ay) - (c - a) * (by - ay)) / area, ((c - a) * (bx - ax) - (b - a) * (cx - ax)) / area)

    (zx, zy), (ux, uy), (vx, vy) = (slope(az, bz, cz), slope(uvs[0][0], uvs[1][0], uvs[2][0]),
                                    slope(uvs[0][1], uvs[1][1], uvs[2][1]))
    height, width = len(rows), len(rows[0])
    edges = ((ax, ay, bx, by), (bx, by, cx, cy), (cx, cy, ax, ay))
    for y in range(max(0, math.ceil(min(ay, by, cy) - 0.5)), min(side, math.ceil(max(ay, by, cy) - 0.5))):
        middle = y + 0.5
        crossings = [x0 + (middle - y0) * (x1 - x0) / (y1 - y0) for x0, y0, x1, y1 in edges
                     if (y0 <= middle) != (y1 <= middle)]
        if len(crossings) < 2:
            continue
        for x in range(max(0, math.ceil(min(crossings) - 0.5)), min(side, math.ceil(max(crossings) - 0.5))):
            dx, dy = x + 0.5 - ax, middle - ay
            z, at = az + zx * dx + zy * dy, y * side + x
            if z >= depth[at] - 1e-6:
                continue
            u, v = uvs[0][0] + ux * dx + uy * dy, uvs[0][1] + vx * dx + vy * dy
            pixel = rows[min(height - 1, max(0, int(v * height)))][min(width - 1, max(0, int(u * width)))]
            if pixel[3] < 26:
                continue
            depth[at] = z
            colour[at] = (pixel[0] * shade, pixel[1] * shade, pixel[2] * shade)


def _shrink(colour, side, samples):
    rows, count = [], samples * samples
    for y in range(0, side, samples):
        row = []
        for x in range(0, side, samples):
            block = [colour[(y + dy) * side + x + dx] for dy in range(samples) for dx in range(samples)]
            lit = [p for p in block if p]
            if lit:
                row.append(tuple(min(255, int(sum(p[i] for p in lit) / len(lit))) for i in range(3))
                           + (255 * len(lit) // count,))
            else:
                row.append((0, 0, 0, 0))
        rows.append(row)
    return rows


# --------------------------------------------------------------------------------- the flak turret, as drawn today

FlakShape = namedtuple("FlakShape", "half_width height offsets barrel_width barrel_length suffix")

# The three turrets FlakCannonRenderer builds from boxes. The other two are the meshes render-five-class-flak.py makes.
FLAK_SHAPES = {
    "light": FlakShape(4, 5, (0,), 2, 10, "_light"),
    "": FlakShape(5, 5, (-2.5, 2.5), 2, 11, ""),
    "capital": FlakShape(6, 6, (-3.75, 0, 3.75), 2.5, 13, "_capital"),
}


@functools.lru_cache(maxsize=None)
def _flak_script():
    return load_script("render-five-class-flak.py")


def flak_turret_quads(grade, yaw=160, elevation=30):
    """The turret FlakCannonRenderer draws on a cannon that faces up, in its rest pose: a mesh for the supercapital and
    strategic classes, and for the others boxes that take the whole of their texture on every face, whatever its size,
    as the renderer's `box` does."""
    if grade in GRADES:
        return _flak_script().turret_quads(grade)
    shape = FLAK_SHAPES[grade]
    housing, barrel, muzzle = (texture_rows(f"voidcraft:block/flak_cannon_{name}") for name in (
        f"housing{shape.suffix}", f"barrel{shape.suffix}", "muzzle"))
    quads = []

    def box(x0, y0, z0, x1, y1, z1, rows, shade, lifted):
        for direction in DIRECTIONS:
            points = []
            for point in _corners((x0, y0, z0), (x1, y1, z1), direction):
                if lifted:
                    point = _turned(point, "x", -elevation, (0, 0, 0))
                    point = (point[0], point[1] + shape.height * 0.6, point[2])
                point = _turned(point, "y", yaw, (0, 0, 0))
                points.append(tuple(p + 8 for p in point))
            factor = {"up": 1.0, "down": 0.5, "north": 0.8, "south": 0.8, "east": 0.6, "west": 0.6}[direction]
            quads.append(Quad(tuple(points), ((0, 0), (0, 1), (1, 1), (1, 0)), rows, shade * factor, None))

    w, h, half = shape.half_width, shape.height, shape.barrel_width / 2
    box(-w, 0, -w, w, h, w, housing, 1.0, False)
    box(-w - 0.01, h * 0.35, -1.5, -w + 1, h * 0.85, 1.5, housing, 0.8, False)
    box(w - 1, h * 0.35, -1.5, w + 0.01, h * 0.85, 1.5, housing, 0.8, False)
    box(shape.offsets[0] - half - 1, -half - 1, -2, shape.offsets[-1] + half + 1, half + 1, 1.5, housing, 0.9, True)
    for x in shape.offsets:
        length = shape.barrel_length
        box(x - half, -half, -3, x + half, half, length - 1, barrel, 1.0, True)
        box(x - half - 0.25, -half - 0.25, length - 1, x + half + 0.25, half + 0.25, length, muzzle, 1.0, True)
    return quads


# ---------------------------------------------------------------------------------------------------- sheets

def block_quads(family, grade, hidden=(), turret=True):
    """A block as its class shows it at rest, ready to draw: its first state's model, or a flak cannon facing up.

    @param hidden the sides (in the world) where a full block stands against it
    @param turret whether to add a flak cannon's turret
    """
    names = state_models(family, grade)
    name = next((n for n in names if n.endswith(("_idle", "_ready"))), names[0])
    quads = model_quads(load_model(name))
    if family == "flak_cannon":
        return placed(quads, x=270, hidden=hidden) + (flak_turret_quads(grade) if turret else [])
    return placed(quads, hidden=hidden)


def in_hull(quads, plate_name, on_deck=False, hides=True):
    """A block's quads set in a wall of eight hull blocks it faces out of, or standing on a deck of nine. `hides` is
    whether the block hides the hull's faces against it (`occludes`), as the game then does not draw them."""
    wall = model_quads(load_model(plate_name))
    out = list(quads)
    for a, b in itertools.product((-1, 0, 1), repeat=2):
        if not (a or b or on_deck):
            continue
        offset = (a * 16, -16, b * 16) if on_deck else (a * 16, b * 16, 0)
        hidden = []
        for direction, normal in NORMALS.items():
            near = (a + normal[0], b + normal[2 if on_deck else 1])
            if normal[1 if on_deck else 2] == 0 and max(map(abs, near)) <= 1 and (hides or on_deck or any(near)):
                hidden.append(direction)
        out += placed(wall, offset=offset, hidden=hidden)
    return out


# A supercapital or strategic part must differ from every other class of its family, in light levels alone, on at least
# this share of the block. The closest of the flat textures differ on 10.8% (the transport inhibitor's two).
CONTRAST_SHARE = 0.10


def difference(one, two, step=0.06):
    """The share of a block's pixels (light levels, or None outside it) that differ between two pictures of it."""
    either = [(a, b) for a, b in zip(one, two) if a is not None or b is not None]
    changed = sum(1 for a, b in either if a is None or b is None or abs(a - b) > step)
    return changed / max(1, len(either))


INK = (222, 226, 232)
PAPER = (38, 42, 50)

# A 3 x 5 letter is fifteen dots, read left to right and top to bottom.
FONT = {
    "A": "010101111101101", "B": "110101110101110", "C": "011100100100011", "D": "110101101101110",
    "E": "111100110100111", "F": "111100110100100", "G": "011100101101011", "H": "101101111101101",
    "I": "111010010010111", "J": "001001001101010", "K": "101101110101101", "L": "100100100100111",
    "M": "101111111101101", "N": "110101101101101", "O": "010101101101010", "P": "110101110100100",
    "Q": "010101101111011", "R": "110101110101101", "S": "011100010001110", "T": "111010010010010",
    "U": "101101101101111", "V": "101101101101010", "W": "101101111111101", "X": "101101010101101",
    "Y": "101101010010010", "Z": "111001010100111", "0": "111101101101111", "1": "010110010010111",
    "2": "110001010100111", "3": "110001010001110", "4": "101101111001001", "5": "111100110001110",
    "6": "011100111101111", "7": "111001010010010", "8": "111101111101111", "9": "111101111001110",
    "-": "000000111000000", ".": "000000000000010", ":": "000010000010000", "%": "101001010100101",
    ",": "000000000010100", "(": "001010010010001", ")": "100010010010100", "+": "000010111010000",
}


def write(picture, x, y, text, colour=INK, scale=2):
    """Writes capitals into a picture (rows of pixels), top left at (x, y); an unknown letter is a space."""
    for letter in text.upper().replace("_", " "):
        dots = FONT.get(letter, "0" * 15)
        for i, dot in enumerate(dots):
            if dot == "1":
                for dy, dx in itertools.product(range(scale), repeat=2):
                    row, column = y + (i // 3) * scale + dy, x + (i % 3) * scale + dx
                    if row < len(picture) and column < len(picture[0]):
                        picture[row][column] = solid(colour)
        x += 4 * scale
    return x


def paste(picture, image, x, y):
    for dy, line in enumerate(image):
        for dx, pixel in enumerate(line):
            if pixel[3]:
                under, share = picture[y + dy][x + dx], pixel[3] / 255
                picture[y + dy][x + dx] = tuple(int(a * share + b * (1 - share)) for a, b in
                                                zip(pixel[:3], under[:3])) + (255,)


def grid_sheet(rows, title="", size=220, gap=12, paper=PAPER):
    """Lays pictures out: `rows` of (row label, [(picture or None, caption), ...])."""
    columns = max(len(cells) for _, cells in rows)
    top = 34 if title else 10
    width, height = gap + columns * (size + gap), top + len(rows) * (size + 34)
    picture = [[solid(paper)] * width for _ in range(height)]
    write(picture, gap, 12, title, scale=3)
    for r, (label, cells) in enumerate(rows):
        for c, (image, caption) in enumerate(cells):
            x, y = gap + c * (size + gap), top + r * (size + 34)
            if image:
                paste(picture, image, x, y + 12)
            write(picture, x, y + size + 16, caption, colour=(160, 168, 180))
        write(picture, gap, top + r * (size + 34), label)
    return picture


HULLS = {"light": "hull_plate", "": "hull_plate", "capital": "capital_hull_plate",
         SUPERCAPITAL: "supercapital_hull_plate", STRATEGIC: "strategic_hull_plate"}


def quad_count(name):
    model = load_model(name)
    return sum(len(element["faces"]) for element in model.get("elements", ())) + len(
        model.get("voidcraft_mesh_v1", {}).get("faces", ()))


def family_sheet(family, size=220):
    """Every class of a family: from the two angles, and in the hull it belongs to."""
    flak = family == "flak_cannon"
    rows = [("front, right and top", []), ("front and left, low", []), ("on a deck" if flak else "in the hull", [])]
    views = [view._replace(zoom=0.36, centre=(8, 16, 8)) if flak else view for view in VIEWS]
    for grade in CLASSES:
        name = grade or "standard"
        if not exists(family, grade):
            for _, cells in rows:
                cells.append((None, f"{name}: none"))
            continue
        quads = block_quads(family, grade)
        count = max(quad_count(model) for model in state_models(family, grade))
        rows[0][1].append((render(quads, views[0], size), f"{name} {count} quads"))
        rows[1][1].append((render(quads, views[1], size), name))
        covered = ("down",) if flak else ("up", "down", "east", "west", "south")
        scene = in_hull(block_quads(family, grade, hidden=covered), HULLS[grade], on_deck=flak,
                        hides=occludes(family))
        rows[2][1].append((render(scene, View(30, 24, 0.3), size), HULLS[grade]))
    return grid_sheet(rows, title=family, size=size)


def model_sheet(title, builds, size=300):
    """New models side by side: the two angles, in their hull, and as a plain shape seen from the side."""
    rows = [("front, right and top", []), ("front and left, low", []), ("in the hull", []),
            ("its outline from the side", [])]
    for build in builds:
        quads = build.quads_for_preview()
        image = render(quads, VIEWS[0], size)
        rows[0][1].append((image, f"{build.name}: {build.quads()} quads"))
        rows[1][1].append((render(quads, VIEWS[1], size), build.grade))
        set_in = placed(quads, hidden=("up", "down", "east", "west", "south"))
        rows[2][1].append((render(in_hull(set_in, HULLS[build.grade], hides=build.occludes),
                                  View(30, 24, 0.3), size),
                           f"{len(set_in)} quads drawn"))
        outline = render(quads, PROFILE, size)
        rows[3][1].append(([[INK + (255,) if p[3] > 127 else (0, 0, 0, 0) for p in row] for row in outline], ""))
    return grid_sheet(rows, title=title, size=size)


def example_sheet():
    return model_sheet("shared casings and an example", [
        build(grade) for build in (lambda grade: casing(f"casing {grade}", grade, budget=100),
                                   lambda grade: pod(f"pod {grade}", grade, budget=100), example) for grade in GRADES])


def overview_sheet(families=None, size=104):
    """Every family in every class it has, small, from the first angle."""
    rows = []
    for family in families or BUDGETS:
        rows.append((family, [(render(block_quads(family, grade), VIEWS[0], size), grade or "standard")
                              if exists(family, grade) else (None, "none") for grade in CLASSES]))
    half = (len(rows) + 1) // 2
    pairs = [(rows[i], rows[i + half] if i + half < len(rows) else ("", [(None, "")])) for i in range(half)]
    sheets = [grid_sheet(list(column), size=size, gap=8) for column in zip(*pairs)]
    height = max(len(sheet) for sheet in sheets)
    return [[pixel for sheet in sheets for pixel in (sheet[y] if y < len(sheet) else [solid(PAPER)] * len(sheet[0]))]
            for y in range(height)]


def main(arguments, size=None):
    """The command line in this module's own description. `size` is a picture's width in the sheets, in pixels."""
    if len(arguments) < 2 or arguments[0] not in ("sheet", "overview", "demo"):
        print(__doc__)
        return 2
    command, folder, families = arguments[0], Path(arguments[1]), arguments[2:]
    folder.mkdir(parents=True, exist_ok=True)
    drawn = {"demo": {"example": example_sheet}, "overview": {"overview": lambda: overview_sheet(families, size or 104)},
             "sheet": {family: lambda family=family: family_sheet(family, size or 220) for family in families or BUDGETS}}[command]
    for name, draw in drawn.items():
        (folder / f"{name}.png").write_bytes(png_bytes(draw()))
        print(f"wrote {folder / name}.png")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
