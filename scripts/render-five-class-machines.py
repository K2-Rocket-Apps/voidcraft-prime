#!/usr/bin/env python3
"""Draws the supercapital and strategic models of the machine families: engines, reactors, power, sensors, life support,
gravity, the warp coil and the transporter's machinery (ADR-0174).

Deterministic and dependency-free (standard library only), like the other render-*.py scripts:

    python3 scripts/render-five-class-machines.py                 # rewrite every file this script owns
    python3 scripts/render-five-class-machines.py --check         # change nothing; fail when a committed file differs
    python3 scripts/render-five-class-machines.py --preview DIR   # draw a sheet for each family there

What the two classes should look like is `docs/design/five-class-model-look.md`; the box models, the checks and the
previews are `scripts/five_class_models.py`. What this script adds is `Machine`, a model whose texture carries the
shadow its own parts throw on each other and the light its lit parts cast, and whose block states are one shape in
several looks. Minecraft can do neither for a part that stands out of its block: it lights the whole face alike.
"""

import itertools
import math
import sys
from collections import namedtuple
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import five_class_models as kit  # noqa: E402

SC, ST = kit.SUPERCAPITAL, kit.STRATEGIC
PALETTES = kit.PALETTES
shift, tint = kit.shift, kit._base.tint

# What a lit part means, from the look sheet, each with the paler colour of its hottest pixels.
AMBER, AMBER_HOT = kit.POWER, kit.rgb("#FFE3A0")
COOLANT, COOLANT_HOT = kit.COOLANT, kit.rgb("#A9E2FF")
# A fire-control array's light: Tactical's red, which the guns' own lamps use.
FIRE_CONTROL, FIRE_CONTROL_HOT = kit.rgb("#FF4A3D"), kit.rgb("#FFB4A8")
# The structural scanner's sweep: a hotter amber than the power cells', the colour of an instrument run near its limit.
SCANNER, SCANNER_HOT = kit.rgb("#FF9A2E"), kit.rgb("#FFE0B0")


# ------------------------------------------------------------------------------------------ shadow and cast light

def _directions():
    """The 74 ways light can reach a texel, the same set from every side of a cube, so a part repeated a quarter turn
    on gets the same shadow to the last bit and shares its pixels."""
    found = set()
    for shape in ((1, 0, 0), (1, 1, 0), (1, 1, 1), (2, 1, 0), (2, 1, 1)):
        for order in set(itertools.permutations(shape)):
            for signs in itertools.product((1, -1), repeat=3):
                found.add(tuple(a * s for a, s in zip(order, signs)))
    return sorted(found)


REACH = 7.0
RAYS = _directions()


def _ray_steps(texels):
    """For each way, its weightless steps on the lattice: the offset and how much a surface met there still counts."""
    unit = 1 / (2 * texels)
    steps = {}
    for ray in RAYS:
        length = math.sqrt(sum(a * a for a in ray))
        stride, found, k = texels, [], 1
        while k * stride * unit * length < REACH:
            distance = k * stride * unit * length
            found.append((ray[0] * k * stride, ray[1] * k * stride, ray[2] * k * stride,
                          round(1000 * (1 - distance / REACH))))
            k += 1
        steps[ray] = found
    return steps


Spot = namedtuple("Spot", "direction width height grade texels start end")


class Art(kit.Paint):
    """A picture that knows which of its pixels are lamps: they take no shadow."""

    def __init__(self, width, height, colour):
        super().__init__(width, height, colour)
        self.lamps = set()

    def lamp(self, x0, y0, x1, y1, colour):
        self.rect(x0, y0, x1, y1, colour)
        self.lamps.update((x, y) for y in range(max(0, y0), min(self.height, y1))
                          for x in range(max(0, x0), min(self.width, x1)))
        return self

    def copied(self, picture):
        """This picture with another's pixels, none of them a lamp."""
        self.rows = [list(row) for row in picture.rows]
        return self

    def cut(self, x0, y0, width, height):
        part = Art(width, height, (0, 0, 0))
        for y in range(part.height):
            for x in range(part.width):
                source = min(self.width - 1, max(0, x + x0)), min(self.height - 1, max(0, y + y0))
                part.rows[y][x] = self.rows[source[1]][source[0]]
                if source in self.lamps:
                    part.lamps.add((x, y))
        return part


class _Skin(tuple):
    """One face's picture in the look being drawn, equal to another only when every look of both is equal: so every
    look packs its faces the same way, and all of them can share one model."""

    def __new__(cls, rows, looks):
        skin = super().__new__(cls, rows)
        skin.looks = looks
        return skin

    def __eq__(self, other):
        return self.looks == other.looks

    def __ne__(self, other):
        return self.looks != other.looks

    def __hash__(self):
        return hash(self.looks)


class Machine(kit.Model):
    """A `kit.Model` in one or more looks, one for each model its blockstate names.

    `looks` are the endings of those names ("" for the block's own). Paints and cast light read `self.look`, the ending
    being drawn. `shine` marks a lit part, whose colour then falls on whatever stands near it.
    """

    SHADOW = 0.72
    CAST = 1.25

    def __init__(self, family, grade, looks=("",), **options):
        block = kit.block_name(family, grade)
        super().__init__(block + looks[0], grade, family=family, **options)
        self.block, self.looks, self.shown = block, looks, looks[0]
        self._drawing = {"look": looks[0]}
        self.lights, self._shade = [], {}

    @property
    def look(self):
        """The look being painted, for this machine and for every copy of it `in_look` made: they share their paints."""
        return self._drawing["look"]

    def box(self, start, end, paint, name="", **options):
        super().box(start, end, paint, name, **options)
        self.boxes[-1]["index"] = len(self.boxes) - 1
        self._shade = {}
        return self

    def shine(self, start, end, colour, around=False):
        """Says that what lies between two corners is lit. `colour` is a colour, None, or a function of the look."""
        (x0, y0, z0), (x1, y1, z1) = start, end
        for _ in range(4 if around else 1):
            self.lights.append(((x0, y0, z0), (x1, y1, z1), colour if callable(colour) else lambda look, c=colour: c))
            x0, z0, x1, z1 = 16 - z1, x0, 16 - z0, x1
        self._shade = {}
        return self

    def in_look(self, look):
        """The same machine showing another look."""
        other = Machine.__new__(Machine)
        other.__dict__.update(self.__dict__)
        other.name = other.texture_name = self.block + look
        other.shown, other._built = look, None
        return other

    def models(self):
        return [self.in_look(look) for look in self.looks]

    def files(self):
        files = super().files()
        if self.shown != self.looks[0]:
            reference = f"voidcraft:block/{self.texture_name}"
            files[kit.MODELS / f"{self.name}.json"] = kit.encoded({
                "parent": f"voidcraft:block/{self.block}{self.looks[0]}",
                "textures": {"particle": reference, "skin": reference}})
        return files

    # -- painting one face

    def _painted(self, box, direction):
        width, height = kit.face_size(box["start"], box["end"], direction)
        spot = Spot(direction, math.ceil(width * self.texels), math.ceil(height * self.texels), self.grade,
                    self.texels, box["start"], box["end"])
        paint = box["paint"]
        if isinstance(paint, dict):
            side = "side" if kit.AXIS[direction] != 1 else None
            paint = paint.get(direction) or paint.get(side) or paint["all"]
        shade = self._shaded(box, direction, spot)
        looks = []
        for look in self.looks:
            self._drawing["look"] = look
            picture = paint(spot)
            if (picture.width, picture.height) != (spot.width, spot.height):
                raise ValueError(f"{self.name}: {box['name']} {direction} is {spot.width}x{spot.height} pixels, but "
                                 f"its paint is {picture.width}x{picture.height}")
            looks.append(self._finished(picture, shade, [light[2](look) for light in self.lights]))
        return _Skin(looks[self.looks.index(self.shown)], tuple(looks))

    def _finished(self, picture, shade, colours):
        lamps, rows = getattr(picture, "lamps", ()), []
        for y, row in enumerate(picture.rows):
            line = []
            for x, pixel in enumerate(row):
                if (x, y) in lamps:
                    line.append(pixel)
                    continue
                dark, cast = shade[y][x]
                colour = [c * (1 - self.SHADOW * dark) for c in pixel[:3]]
                for light, weight in cast:
                    if colours[light]:
                        colour = [c + self.CAST * weight * g for c, g in zip(colour, colours[light])]
                line.append(tuple(max(0, min(255, int(c + 0.5))) for c in colour) + (255,))
            rows.append(tuple(line))
        return tuple(rows)

    def _shaded(self, box, direction, spot):
        """How much of the sky each pixel of a face cannot see, and how much of each lit part it can."""
        key = box["index"], direction
        if not self._shade:
            self._prepare()
        if key not in self._shade:
            top_left, bottom_left, _, top_right = kit._corners(box["start"], box["end"], direction)
            normal = kit.NORMALS[direction]
            turn = box["turn"]
            scale, size = 2 * self.texels, kit.face_size(box["start"], box["end"], direction)
            across = [(b - a) / size[0] for a, b in zip(top_left, top_right)]
            down = [(b - a) / size[1] for a, b in zip(top_left, bottom_left)]
            if turn:
                normal = kit._turned(normal, turn[0], turn[1], (0, 0, 0))
            rays = []
            for ray in RAYS:
                facing = sum(a * b for a, b in zip(ray, normal))
                if facing > 0.01:
                    rays.append((round(100 * facing / math.sqrt(sum(a * a for a in ray))), self._steps[ray]))
            total = 1000 * sum(weight for weight, _ in rays)
            rows = []
            for y in range(spot.height):
                line = []
                for x in range(spot.width):
                    along, below = (x + 0.5) / self.texels, (y + 0.5) / self.texels
                    point = tuple(p + a * along + d * below for p, a, d in zip(top_left, across, down))
                    if turn:
                        point = kit._turned(point, *turn)
                    line.append(self._seen([round(v * scale) for v in point], rays, total))
                rows.append(line)
            self._shade[key] = rows
        return self._shade[key]

    def _seen(self, point, rays, total):
        px, py, pz = point
        solid, bright, dark, cast = self._solid, self._bright, 0, {}
        for weight, steps in rays:
            for dx, dy, dz, left in steps:
                at = (px + dx, py + dy, pz + dz)
                if at in solid:
                    light = bright.get(at)
                    if light is None:
                        dark += weight * left
                    else:
                        cast[light] = cast.get(light, 0) + weight * left
                    break
        return dark / total, tuple((light, value / total) for light, value in sorted(cast.items()))

    def _prepare(self):
        """The points inside the model's boxes, on a lattice twice as fine as its pixels, and those that are lit."""
        scale = 2 * self.texels
        self._steps = _ray_steps(self.texels)
        self._solid = set()
        for box in self.boxes:
            start, end, turn = box["start"], box["end"], box["turn"]
            if not turn:
                spans = [range(math.floor(a * scale) + 1, math.ceil(b * scale)) for a, b in zip(start, end)]
                self._solid.update(itertools.product(*spans))
                continue
            corners = [kit._turned(p, *turn) for p in itertools.product(*zip(start, end))]
            spans = [range(math.floor(min(p[a] for p in corners) * scale), math.ceil(max(p[a] for p in corners) * scale)
                           + 1) for a in range(3)]
            back = turn[0], -turn[1], turn[2]
            for point in itertools.product(*spans):
                inside = kit._turned(tuple(v / scale for v in point), *back)
                if all(a + 1e-6 < v < b - 1e-6 for v, a, b in zip(inside, start, end)):
                    self._solid.add(point)
        self._bright = {}
        for index, (start, end, _) in enumerate(self.lights):
            spans = [range(math.ceil(a * scale), math.floor(b * scale) + 1) for a, b in zip(start, end)]
            for point in itertools.product(*spans):
                self._bright[point] = index
        self._shade = {None: None}


# ------------------------------------------------------------------------------------------------------- paints
#
# A paint is a function of a `Spot` that returns an `Art` of its size. Sizes in here are block pixels times `texels`.

def slab(colour, bevel=16, salt=0, bolted=False):
    """A cast plate: lit along its top, darker along its foot, with the hull's own grain."""
    def paint(spot):
        art = Art(spot.width, spot.height, colour).grained(1.4, salt)
        w, h = art.width, art.height
        if w > 1 and h > 1:
            for x in range(w):
                art.rows[0][x] = shift(art.rows[0][x], bevel)
                art.rows[h - 1][x] = shift(art.rows[h - 1][x], -bevel)
        if w > 3 and h > 1:
            for y in range(1, h - 1):
                art.rows[y][0] = shift(art.rows[y][0], bevel * 0.45)
                art.rows[y][w - 1] = shift(art.rows[y][w - 1], -bevel * 0.6)
        if bolted and w > 5 and h > 5:
            kit.bolts(art, colour)
        return art
    return paint


def rod(colour, upright=True, bands=(), band=None):
    """A round bar or pipe: brightest a third of the way across, dark at both edges, with joints across it.

    @param bands where the joints are, in pixels along it, each a pixel wide in the colour `band`
    """
    def paint(spot):
        art = Art(spot.width, spot.height, colour)
        across = spot.width if upright else spot.height
        for y in range(spot.height):
            for x in range(spot.width):
                at = ((x if upright else y) + 0.5) / across
                light = 34 * (1 - abs(at - 0.36) / 0.64 * 1.9)
                along = (y if upright else x) // spot.texels
                art.rows[y][x] = shift(band if along in bands and band else colour, light)
        return art
    return paint


def _left(spot):
    """How far a face starts from the left edge of its wall, in block pixels, as seen from outside."""
    (x0, _, z0), (x1, _, z1) = spot.start, spot.end
    return {"north": 16 - x1, "south": x0, "west": z0, "east": 16 - z1, "up": x0, "down": x0}[spot.direction]


def whole(draw):
    """A paint for a wall made of several boxes: `draw(art, spot)` paints all 16 by 16 pixels of the wall, and each box
    gets the part of it that it covers, so lines run on from box to box."""
    def paint(spot):
        t = spot.texels
        art = Art(16 * t, 16 * t, PALETTES[spot.grade].steel)
        draw(art, spot)
        top = {"up": spot.start[2], "down": 16 - spot.end[2]}.get(spot.direction, 16 - spot.end[1])
        return art.cut(round(_left(spot) * t), round(top * t), spot.width, spot.height)
    return paint


def lamp(colour, hot, rim=None, inset=1):
    """A lit pane: its colour, with a paler middle."""
    def paint(spot):
        art = Art(spot.width, spot.height, rim or colour)
        if rim:
            art.lamp(inset, inset, art.width - inset, art.height - inset, colour)
            return art.lamp(2 * inset, 2 * inset, art.width - 2 * inset, art.height - 2 * inset, hot)
        art.lamp(0, 0, art.width, art.height, colour)
        return art.lamp(inset, inset, art.width - inset, art.height - inset, hot)
    return paint


def inlay(art, x0, y0, x1, y1, colour, bevel=12, salt=9):
    """A plate let into a wall one step down: its top edge is in shadow and its foot catches the light."""
    for y in range(y0, y1):
        for x in range(x0, x1):
            art.rows[y][x] = shift(colour, 1.4 * kit.grain(x, y, salt))
    art.rect(x0, y0, x1, y0 + 1, shift(colour, -bevel * 1.6)).rect(x0, y0, x0 + 1, y1, shift(colour, -bevel))
    art.rect(x0, y1 - 1, x1, y1, shift(colour, bevel)).rect(x1 - 1, y0 + 1, x1, y1, shift(colour, bevel * 0.6))
    return art


def bolt(art, x, y, colour):
    art.put(x, y, shift(colour, 44))
    if y + 1 < art.height:
        art.put(x, y + 1, shift(colour, -34))


def slots(art, x0, y0, x1, y1, colour, step=2, upright=False):
    """Cooling slots cut through a plate: a black gap with a lit lip after it."""
    for y in range(y0, y1):
        for x in range(x0, x1):
            at = (x - x0 if upright else y - y0) % step
            art.rows[y][x] = shift(colour, -58 if at == 0 else 14)
    return art


def class_wall(feature=None):
    """The side wall both classes' machines share where nothing stands on it: the class's frame and its band, low, as
    every flat texture of the class carries them. `feature(art, spot, box, colour)` fills the panel above the band."""
    def draw(art, spot):
        colours, t = PALETTES[spot.grade], spot.texels
        n = 16 * t
        steel = colours.steel
        art.grained(1.4, 3)
        art.frame(0, 0, n, n, shift(steel, -20))
        art.rect(1, 1, n - 1, 2, shift(steel, 16)).rect(1, n - 2, n - 1, n - 1, shift(steel, -14))
        if spot.grade == SC:
            inner = shift(steel, 26)[:3]
            panel = 2 * t, 2 * t, 14 * t, 8 * t
        else:
            inner = shift(steel, 18)[:3]
            panel = 4 * t, 2 * t, 12 * t, 8 * t
            for x in (1 * t, 14 * t):
                art.rect(x, t, x + t, 15 * t, tint(colours.mark, solid(steel), 0.62))
                for y in (1, 14):
                    art.rect(x, y * t, x + t, (y + 1) * t, shift(steel, -20))
        inlay(art, *panel, inner)
        if feature:
            feature(art, spot, panel, inner)
        clear = t if spot.grade == SC else 2 * t
        kit.class_band(art, spot.grade, x0=clear, x1=n - clear, scale=t)
        for x, y in itertools.product((1, n - 2), (1, n - 3)):
            if spot.grade == SC:
                bolt(art, x, y, shift(steel, 10)[:3])
    return whole(draw)


solid = kit.solid


def side_wall(feature=None):
    """A side wall that `armoured` puts raised belts or rails on: only the panel between them is worked."""
    def draw(art, spot):
        colours, t = PALETTES[spot.grade], spot.texels
        n, steel = 16 * t, colours.steel
        art.grained(1.4, 3).frame(0, 0, n, n, shift(steel, -20))
        art.rect(1, 1, n - 1, 2, shift(steel, 16)).rect(1, n - 2, n - 1, n - 1, shift(steel, -14))
        panel = (2 * t, 3 * t, 14 * t, 10 * t) if spot.grade == SC else (4 * t, 2 * t, 12 * t, 10 * t)
        inner = shift(steel, 26 if spot.grade == SC else 18)[:3]
        inlay(art, *panel, inner)
        if feature:
            feature(art, spot, panel, inner)
    return whole(draw)


def armoured(build, grade, roof=True, brow=True):
    """The class's armour standing out of the walls a block turns with it. Supercapital: a belt with its two bands low
    on each side, and a brow over it. Strategic: two rails up each side tied by a belt. Both: a raised plate on the
    roof, twice as high for strategic. 20 or 26 quads for the sides and 5 for the roof."""
    c = PALETTES[grade]
    if grade == SC:
        kit.sided(build, (16, 1, 1), (17, 6, 15), jaw_plate(grade), "belt")
        if brow:
            kit.sided(build, (16, 13, 1), (17, 15, 15), brow_plate(grade), "brow")
    else:
        for z in (1, 12):
            kit.sided(build, (16, 1, z), (18, 15, z + 3), cage_rail(grade), "rail")
        kit.sided(build, (16, 2, 4), (17, 6, 12), tie_belt(grade), "belt")
    if roof:
        edge = slab(c.plate, 24, 5)
        low, high = ((2, 16, 2), (14, 17, 14)) if grade == SC else ((4, 16, 1), (12, 18, 15))
        build.box(low, high, {"up": roof_plate(roof), "all": edge, "side": edge}, "roof plate")
    return build


def roof_plate(feature):
    """The raised plate on a machine's roof: bolted at its corners, with `feature` let into it."""
    def paint(spot):
        colours, t = PALETTES[spot.grade], spot.texels
        art = slab(shift(colours.steel, 20)[:3], 26, 5)(spot)
        w, h = art.width, art.height
        inner = shift(colours.steel, 4)[:3]
        panel = 2 * t, 2 * t, w - 2 * t, h - 2 * t
        inlay(art, *panel, inner)
        if feature is not True:
            feature(art, spot, panel, inner)
        for x, y in itertools.product((t - 1 if t > 1 else 0, w - t), (t - 1 if t > 1 else 0, h - 2 * t)):
            bolt(art, x, y, shift(colours.plate, 6)[:3])
        return art
    return paint


def vents(art, spot, panel, colour):
    t = spot.texels
    x0, y0, x1, y1 = panel
    slots(art, x0 + 2 * t, y0 + t, x1 - 2 * t, y1 - t, colour, step=2 * t)


def grille(art, spot, panel, colour):
    """A roof grille: cooling slots across the whole plate."""
    x0, y0, x1, y1 = panel
    slots(art, x0 + 1, y0 + 1, x1 - 1, y1 - 1, colour, step=2 * spot.texels)


def hatch(art, spot, panel, colour):
    """An access hatch: a seam round it, a hinge on one side and a latch on the other."""
    x0, y0, x1, y1 = panel
    art.frame(x0 + 1, y0 + 1, x1 - 1, y1 - 1, shift(colour, -26))
    for y in (y0 + 2, y1 - 3):
        art.put(x0 + 1, y, shift(colour, 40))
    middle = (y0 + y1) // 2
    art.rect(x1 - 4, middle - 1, x1 - 2, middle + 1, shift(colour, -46)).put(x1 - 4, middle - 1, shift(colour, 46))


def coupling(draw_core):
    """The back plate of an engine: a bolted power coupling."""
    def draw(art, spot):
        colours, t = PALETTES[spot.grade], spot.texels
        n, steel = 16 * t, colours.steel
        art.grained(1.4, 4)
        art.frame(0, 0, n, n, shift(steel, -20))
        inlay(art, 2 * t, 2 * t, 14 * t, 14 * t, shift(steel, 14)[:3])
        for y in range(n):
            for x in range(n):
                r = math.hypot(x + 0.5 - n / 2, y + 0.5 - n / 2) / t
                if r < 5:
                    art.rows[y][x] = shift(steel, 34 if 4 <= r else -34 if r >= 3 else -10 if r >= 2 else -50)
        draw_core(art, spot)
        for x, y in itertools.product((3 * t, 12 * t), repeat=2):
            bolt(art, x, y, shift(steel, 14)[:3])
    return whole(draw)


# ------------------------------------------------------------------------------------------------------- shapes

def recess(build, bay, depth, front, inner, floor, walls, back, name="body"):
    """A closed cube with one opening in its front.

    @param bay the opening, (x0, y0, x1, y1), a pixel or more in from each edge
    @param front the paint of the front face round it, `inner` of the opening's four sides, `floor` of its far end
    @param walls the paint of the four sides that touch other blocks, or a dict of them, `back` of the south face
    """
    x0, y0, x1, y1 = bay
    sides = walls if isinstance(walls, dict) else {"all": walls, "side": walls}
    build.box((0, 0, depth), (16, 16, 16), {**sides, "north": floor, "south": back}, name)
    build.box((x0, 0, 0), (x1, y0, depth), {**sides, "north": front, "up": inner}, "sill")
    build.box((x0, y1, 0), (x1, 16, depth), {**sides, "north": front, "down": inner}, "lintel")
    build.box((0, 0, 0), (x0, 16, depth), {**sides, "north": front, "east": inner}, "cheek west")
    build.box((x1, 0, 0), (16, 16, depth), {**sides, "north": front, "west": inner}, "cheek east")


def octagon(build, outer, thick, start, end, paint, skip=(), centre=(8, 8), name="ring", step=0.012):
    """An eight-sided ring round the block's front axis: four upright staves and four between them, turned 45 degrees.

    `outer` is the distance from the axis to a flat. The turned staves stop `step` short of the others at both ends, so
    that where two staves cross they do not lie on one plane. `skip` leaves "inner", "front" or "back" faces out.
    """
    x, y = centre
    half = outer * math.tan(math.radians(22.5))
    faces = {"front": "north", "back": "south", "inner": "down", "outer": "up"}
    out = {faces[s] for s in skip} | {"east", "west"}
    paints = {"north": paint["front"], "south": paint.get("back", paint["outer"]), "up": paint["outer"],
              "down": paint.get("inner", paint["outer"]), "all": paint["outer"]}
    side = {"up": {"up": "up", "down": "down"}, "down": {"up": "down", "down": "up"},
            "east": {"up": "east", "down": "west"}, "west": {"up": "west", "down": "east"}}
    boxes = {"up": ((x - half, y + outer - thick, start), (x + half, y + outer, end)),
             "down": ((x - half, y - outer, start), (x + half, y - outer + thick, end)),
             "east": ((x + outer - thick, y - half, start), (x + outer, y + half, end)),
             "west": ((x - outer, y - half, start), (x - outer + thick, y + half, end))}
    ends = {"up": {"east", "west"}, "down": {"east", "west"}, "east": {"up", "down"}, "west": {"up", "down"}}
    for toward, (low, high) in boxes.items():
        named = {side[toward].get(d, d): p for d, p in paints.items() if d != "all"}
        named["all"] = paint["outer"]
        left_out = {side[toward].get(d, d) for d in out - {"east", "west"}} | ends[toward]
        build.box(low, high, named, f"{name} {toward}", skip=left_out)
        turned_low, turned_high = [low[0], low[1], start + step], [high[0], high[1], end]
        build.box(turned_low, turned_high, named, f"{name} {toward} turned", skip=left_out, cull="north",
                  turn=("z", 45, (x, y, 8)))


def frame(build, outer, thick, start, end, paint, skip=(), centre=(8, 8), name="frame"):
    """A square ring round the block's front axis, made of a top, a foot and two sides between them."""
    x, y = centre
    a, b = outer, outer - thick
    paints = {"north": paint["front"], "south": paint.get("back", paint["outer"])}
    inner = paint.get("inner", paint["outer"])
    build.box((x - a, y + b, start), (x + a, y + a, end), {**paints, "down": inner, "all": paint["outer"]},
              f"{name} top", skip=skip)
    build.box((x - a, y - a, start), (x + a, y - b, end), {**paints, "up": inner, "all": paint["outer"]},
              f"{name} foot", skip=skip)
    build.box((x - a, y - b, start), (x - b, y + b, end), {**paints, "east": inner, "all": paint["outer"]},
              f"{name} west", skip=skip)
    build.box((x + b, y - b, start), (x + a, y + b, end), {**paints, "west": inner, "all": paint["outer"]},
              f"{name} east", skip=skip)


# ------------------------------------------------------------------------------------------------------ engines

def hot_floor(radius, colour=AMBER, pale=AMBER_HOT, core=0):
    """The far end of a throat: burning hottest in a ring round the injector, dark steel at the rim.

    @param core how far from the axis the injector's foot reaches: the fire is hottest just outside it
    """
    def paint(spot):
        colours = PALETTES[spot.grade]
        art = Art(spot.width, spot.height, colours.recess)
        t = spot.texels
        # The middle of the block, wherever this face starts.
        cx, cy = (spot.end[0] - 8) * t, (spot.end[1] - 8) * t
        for y in range(art.height):
            for x in range(art.width):
                r = math.hypot(x + 0.5 - cx, y + 0.5 - cy) / t
                if r < core + (radius - core) * 0.62:
                    art.lamp(x, y, x + 1, y + 1, pale)
                elif r < radius:
                    art.lamp(x, y, x + 1, y + 1, colour)
                elif r < radius + 1:
                    art.rows[y][x] = tint(colour, solid(colours.dark), 0.35)
        return art
    return paint


# Steel that has been hot: straw where it was coolest, then violet, then blue-black nearest the fire.
SCORCH = kit.rgb("#8A6F4E"), kit.rgb("#5E4A63"), kit.rgb("#2E3442")


def heat_ribs(colour, scorch=0.6, step=2):
    """A bell's outside: ribs round it, and the steel stained by heat toward the hull. It never glows: the fire is
    inside."""
    def paint(spot):
        art = Art(spot.width, spot.height, colour).grained(1.4, 8)
        down = spot.direction in ("up", "down")
        length = art.height if down else art.width
        for y in range(art.height):
            for x in range(art.width):
                along = y if down else x
                front = along if spot.direction in ("west", "up") else length - 1 - along
                near = front / max(1, length - 1)
                stain = SCORCH[min(2, int(near * 3))]
                base = tint(stain, solid(shift(colour, -18 * near)), scorch * near)[:3]
                art.rows[y][x] = shift(base, 34 if front == 0 else 14 if front % step == 0 else -26)
        return art
    return paint


def fire_channels(colour, reach=1.0):
    """The inside of a bell: cooling channels running out from the throat, lit by the fire, hottest at the hull end.

    @param reach how far along this ring the light carries: 1 for the ring at the throat, less for one further out
    """
    def paint(spot):
        art = Art(spot.width, spot.height, colour).grained(1.2, 5)
        down = spot.direction in ("up", "down")
        length = art.height if down else art.width
        for y in range(art.height):
            for x in range(art.width):
                along = y if down else x
                front = along if spot.direction in ("west", "up") else length - 1 - along
                heat = reach * (front + 1) / length
                rib = 16 if (x if down else y) % 2 == 0 else -12
                art.rows[y][x] = tint(AMBER, solid(shift(colour, rib)), 0.75 * heat * heat)
        return art
    return paint


def channels(colour, step=2):
    """The inside of a bell or a hood: cooling channels running along it, out from the throat."""
    def paint(spot):
        art = Art(spot.width, spot.height, colour).grained(1.2, 5)
        down = spot.direction in ("up", "down")
        for y in range(art.height):
            for x in range(art.width):
                art.rows[y][x] = shift(art.rows[y][x], 16 if (x if down else y) % step == 0 else -12)
        return art
    return paint


def lip(grade, scorched=True):
    """The front rim of a bell: bright steel, burnt dark along its inner edge, with the class's mark let into the
    middle of each stave: two ticks for supercapital, one lit bar for strategic."""
    colours = PALETTES[grade]

    def paint(spot):
        art = Art(spot.width, spot.height, shift(colours.plate, 34)[:3]).grained(1.2, 2)
        flat = art.width >= art.height
        long, deep = max(art.width, art.height), min(art.width, art.height)
        middle = (long - 1) / 2
        for i in range(long):
            for j in range(deep):
                x, y = (i, j) if flat else (j, i)
                # Which side of this stave is the inner one: the side toward the block's middle.
                centre = (spot.start[1] + spot.end[1]) / 2 if flat else (spot.start[0] + spot.end[0]) / 2
                inner = deep - 1 if centre > 8 else 0
                away = abs(i - middle)
                if deep > 1 and j == inner and scorched:
                    art.rows[y][x] = shift(colours.dark, 10 if (i + j) % 2 else 0)
                elif grade == SC and 0.6 <= away <= 1.6:
                    art.lamp(x, y, x + 1, y + 1, colours.mark)
                elif grade == ST and away <= 1.6:
                    art.lamp(x, y, x + 1, y + 1, colours.core if away < 0.6 else colours.mark)
                elif away >= middle - 0.1:
                    art.rows[y][x] = shift(colours.plate, -8)
        return art
    return paint


def lit_ring(grade):
    """The ring inside a strategic engine's mouth: the class's light in short bars, set in dark steel."""
    colours = PALETTES[grade]

    def paint(spot):
        art = Art(spot.width, spot.height, shift(colours.dark, 6)[:3])
        flat = art.width >= art.height
        long, deep = max(art.width, art.height), min(art.width, art.height)
        centre = (spot.start[1] + spot.end[1]) / 2 if flat else (spot.start[0] + spot.end[0]) / 2
        inner = deep - 1 if centre > 8 else 0
        for i in range(1, long - 1):
            x, y = (i, inner) if flat else (inner, i)
            art.lamp(x, y, x + 1, y + 1, colours.core if i == long // 2 else colours.mark)
        return art
    return paint


def injector(grade):
    """The cone in the middle of a throat: dark steel with a lit side and a shaded one, so it stands out of the fire
    behind it. Its sides glow only at their foot."""
    c = PALETTES[grade]

    def tip(spot):
        art = Art(spot.width, spot.height, shift(c.dark, 14)[:3])
        n = art.width
        for y, x in itertools.product(range(art.height), range(n)):
            away = max(abs(x + 0.5 - n / 2), abs(y + 0.5 - n / 2))
            lift = 40 if x + y < n - 1 else 10 if x + y == n - 1 else -14
            art.rows[y][x] = shift(c.dark, lift if away > n / 2 - 1 else lift // 2 + 8)
        return art

    def flank(spot):
        art = Art(spot.width, spot.height, shift(c.dark, {"up": 44, "west": 26}.get(spot.direction, 2))[:3])
        down = spot.direction in ("up", "down")
        foot = art.height - 1 if spot.direction == "up" else 0 if spot.direction in ("down", "east") else art.width - 1
        for y, x in itertools.product(range(art.height), range(art.width)):
            if (y if down else x) == foot:
                art.rows[y][x] = tint(AMBER, art.rows[y][x], 0.7)
        return art
    return {"north": tip, "all": flank, "side": flank}


def jaws(build, grade, reach=2, low=(1, 6), high=(13, 15), x=(1, 15)):
    """Supercapital's front: a brow of armour over the working part, and a jaw under it with the class's two bands."""
    c = PALETTES[grade]
    build.box((x[0], high[0], -reach), (x[1], high[1], 0), brow_plate(grade), "brow")
    build.box((x[0], low[0], -reach), (x[1], low[1], 0), jaw_plate(grade), "jaw")


def brow_plate(grade):
    return kit.capped(PALETTES[grade].plate, PALETTES[grade].steel)


def jaw_plate(grade):
    """A supercapital belt: two violet bands with a dark groove between them, in steel clamps."""
    c = PALETTES[grade]

    def paint(spot):
        t = spot.texels
        art = Art(spot.width, spot.height, shift(c.steel, 6)[:3]).grained(1.2, 6)
        w, h = art.width, art.height
        for x in range(w):
            art.rows[0][x] = shift(art.rows[0][x], 22)
            art.rows[h - 1][x] = shift(art.rows[h - 1][x], -20)
        if w < 8 * t or h < 2 * t:
            return art
        cap, bars = 2 * t, 5 * t
        top = max(0, (h - bars) // 2)
        for y in range(top, min(h, top + bars)):
            row = (y - top) // t
            for x in range(cap, w - cap):
                if row == 2:
                    art.rows[y][x] = shift(c.recess, 8)
                else:
                    first = (y - top) % (3 * t) == 0
                    art.rows[y][x] = shift(tint(c.mark, solid(c.steel), 0.86), 14 if first else -10)
        for x in (0, w - t):
            for y in (top + t // 2, top + 3 * t + t // 2):
                if y + 1 < h:
                    bolt(art, x + t // 2, y, shift(c.steel, 12)[:3])
        return art
    return paint


def _outward(spot):
    """The way a proud part stands out of the block, or None for one inside it."""
    for direction, out in (("north", -spot.start[2]), ("south", spot.end[2] - 16), ("west", -spot.start[0]),
                           ("east", spot.end[0] - 16)):
        if out > 0:
            return direction
    return None


def cage_rail(grade):
    """A strategic corner rail: steel with the class's lit line let into the face it turns outward."""
    c = PALETTES[grade]

    def paint(spot):
        t = spot.texels
        art = slab(c.plate, 20, 6)(spot)
        w, h = art.width, art.height
        if spot.direction == _outward(spot) and w >= 2 * t and h >= 8 * t:
            middle = w // 2 if w // t > 2 or _left(spot) >= 8 else w // 2 - t
            art.rect(middle - (t // 2 if w // t > 2 else 0), 2 * t, middle + max(1, t - t // 2), h - 2 * t,
                     shift(c.recess, 4))
            art.lamp(middle, 3 * t, middle + 1, h - 3 * t, c.mark)
        return art
    return paint


def tie_belt(grade):
    """A strategic belt: the class's one broad band, a bright seam and a dark diamond, on a dark plate."""
    c = PALETTES[grade]

    def paint(spot):
        art = slab(c.dark, 14, 8)(spot)
        t = spot.texels
        if spot.direction not in ("up", "down") and art.width >= 8 * t and art.height >= 4 * t:
            kit.class_band(art, grade, top=(art.height - 4 * t) // 2, x0=t, x1=art.width - t, scale=t)
        return art
    return paint


def main_engine(grade):
    """Supercapital: a flared bell, 12 pixels across, whose collar a jaw of armour grips above and below. Strategic: a
    14-pixel bell further out, with a lit ring inside its mouth, coolant pipes round its collar and cage rails."""
    build, c = Machine("main_engine", grade), PALETTES[grade]
    steel, plate = c.steel, c.plate
    walls, face = side_wall(vents), slab(steel, 18, 1)
    skin = {"up": deck(), "down": deck(), "all": walls, "side": walls}
    back = coupling(lambda art, spot: art.lamp(7, 7, 9, 9, AMBER))
    inside = shift(c.dark, 12)[:3]
    if grade == SC:
        recess(build, (4, 4, 12, 12), 4, face, fire_channels(inside), hot_floor(4, core=1.5), skin, back)
        build.shine((4, 4, 4), (12, 12, 5), AMBER)
        build.box((6.5, 6.5, 2), (9.5, 9.5, 4), injector(grade), "injector foot")
        build.box((7, 7, 0.5), (9, 9, 2), injector(grade), "injector")
        octagon(build, 5, 1, -2, 0, {"front": face, "outer": heat_ribs(shift(plate, -26)[:3], 0.9),
                                     "inner": fire_channels(inside, 0.8)}, skip=("front", "back"), name="collar")
        octagon(build, 6, 2, -4, -2, {"front": lip(grade), "outer": heat_ribs(plate, 0.45),
                                      "inner": fire_channels(inside, 0.45), "back": slab(steel, 8)}, name="bell")
        build.box((1, 13, -2), (15, 15, 0), brow_plate(grade), "brow")
        build.box((1, 1, -2), (15, 3, 0), kit.capped(plate, steel, c.mark), "belt")
        return armoured(build, grade, roof=False)

    def front(art, spot):
        art.grained(1.4, 1).frame(0, 0, 16, 16, shift(steel, -20)).rect(1, 1, 15, 2, shift(steel, 18))
        floor = hot_floor(5.4, core=1.5)(Spot("north", 16, 16, grade, 1, (0, 0, 0), (16, 16, 16)))
        for x, y in floor.lamps:
            art.lamp(x, y, x + 1, y + 1, floor.rows[y][x])
    build.box((0, 0, 0), (16, 16, 16), {**skin, "north": whole(front), "south": back}, "body")
    build.shine((3, 3, 0), (13, 13, 1), AMBER)
    build.box((6.5, 6.5, -1.5), (9.5, 9.5, 0), injector(grade), "injector foot")
    build.box((7, 7, -3.5), (9, 9, -1.5), injector(grade), "injector")
    octagon(build, 6, 1.5, -3, 0, {"front": lit_ring(grade), "outer": heat_ribs(shift(plate, -26)[:3], 0.9),
                                   "inner": fire_channels(inside)}, skip=("back",), name="collar")
    octagon(build, 7, 2, -6, -3, {"front": lip(grade), "outer": heat_ribs(plate, 0.45),
                                  "inner": fire_channels(inside, 0.75), "back": slab(steel, 8)}, name="bell")
    for x in (1, 13):
        build.box((x, 1, -2.5), (x + 2, 15, 0), cage_rail(grade), "rail")
    return armoured(build, grade, roof=False)


def petals(build, inner, thick, wide, hinge, length, paint):
    """Four plates hinged round a square throat and opened 22.5 degrees: a steering nozzle.

    @param inner how far from the axis their inside is at the hinge, `wide` half their width
    @param hinge where along the front axis the hinge is, `length` how far they reach out from it
    """
    y0, y1, front = 8 + inner, 8 + inner + thick, hinge - length
    faces = {"up": ({"up": "outer", "down": "inner"}, ("x", 22.5, (8, y0, hinge))),
             "down": ({"down": "outer", "up": "inner"}, ("x", -22.5, (8, 16 - y0, hinge))),
             "east": ({"east": "outer", "west": "inner"}, ("y", -22.5, (y0, 8, hinge))),
             "west": ({"west": "outer", "east": "inner"}, ("y", 22.5, (16 - y0, 8, hinge)))}
    spans = {"up": ((8 - wide, y0), (8 + wide, y1)), "down": ((8 - wide, 16 - y1), (8 + wide, 16 - y0)),
             "east": ((y0, 8 - wide), (y1, 8 + wide)), "west": ((16 - y1, 8 - wide), (16 - y0, 8 + wide))}
    for toward, (names, turn) in faces.items():
        (x0, low), (x1, high) = spans[toward]
        paints = {side: paint[name] for side, name in names.items()}
        build.box((x0, low, front), (x1, high, hinge), {"north": paint["front"], "all": paint["edge"], **paints},
                  f"petal {toward}", skip=("south",), cull="north", turn=turn)


def thruster(grade):
    """A steering nozzle: four petals opened round a square throat, in a collar, with a ram at each corner to swing
    them. Supercapital: short thick petals. Strategic: a wider throat, longer petals, a second collar, and four short
    vanes standing in from the rim that turn the flame and run hot along their inner edges."""
    build, c = Machine("thruster", grade), PALETTES[grade]
    plate, steel = c.plate, c.steel
    inside = shift(c.dark, 12)[:3]
    bore = fire_channels(inside, 0.75)
    back = coupling(lambda art, spot: art.lamp(7, 7, 9, 9, AMBER))
    wide = 4 if grade == SC else 5
    fire = hot_floor(wide + 0.3)

    def front(art, spot):
        art.grained(1.4, 1)
        art.frame(0, 0, 16, 16, shift(steel, -20)).rect(1, 1, 15, 2, shift(steel, 18))
        for x, y in itertools.product((1, 14), (1, 13)):
            bolt(art, x, y, shift(steel, 10)[:3])
        hot = fire(Spot("north", 16, 16, grade, 1, (0, 0, 0), (16, 16, 16)))
        for y, x in itertools.product(range(8 - wide, 8 + wide), repeat=2):
            art.rows[y][x] = hot.rows[y][x]
            if (x, y) in hot.lamps:
                art.lamps.add((x, y))

    walls = side_wall(vents)
    build.box((0, 0, 0), (16, 16, 16), {"north": whole(front), "south": back, "up": deck(), "down": deck(),
                                        "all": walls, "side": walls}, "body")
    build.shine((8 - wide, 8 - wide, 0), (8 + wide, 8 + wide, 1), AMBER)

    def ram(spot):
        """A gimbal ram: a steel sleeve at the hull and the bright rod it drives."""
        art = slab(shift(steel, 10)[:3], 22, 2)(spot)
        if spot.direction == "north":
            return art.rect(1, 1, 2, 2, c.trim)
        return art
    petal = {"front": lip(grade), "inner": bore, "edge": slab(shift(plate, -20)[:3], 14),
             "outer": heat_ribs(plate, 0.6)}
    collar = {"front": slab(shift(plate, -30)[:3], 26), "outer": heat_ribs(shift(plate, -30)[:3], 0.8),
              "inner": fire_channels(inside)}
    if grade == SC:
        for x, y in itertools.product((1, 12), repeat=2):
            build.box((x, y, -2.5), (x + 3, y + 3, 0), ram, "ram")
        frame(build, 5, 1, -1.5, 0, collar, name="collar")
        petals(build, 4, 1.6, 4.6, -0.25, 3.1, petal)
        return armoured(build, grade, roof=grille)
    for x in (1, 13.25):
        build.box((x, 1, -3.5), (x + 1.75, 15, 0), cage_rail(grade), "rail")
    frame(build, 6, 1, -2, 0, collar, name="collar")
    petals(build, 4.9, 1, 5.6, -1.75, 4.1, petal)

    def vane(spot):
        """Its front edge is steel, and the edge turned to the flame glows."""
        art = slab(shift(plate, 6)[:3], 26)(spot)
        toward = {"north": None, "up": "up" if spot.end[1] < 8 else None, "down": "down" if spot.start[1] > 8 else None,
                  "east": "east" if spot.end[0] < 7 else None, "west": "west" if spot.start[0] > 9 else None}
        if toward.get(spot.direction):
            return art.lamp(0, 0, art.width, art.height, AMBER_HOT)
        if spot.direction == "north":
            return art
        for y, x in itertools.product(range(art.height), range(art.width)):
            art.rows[y][x] = tint(AMBER, art.rows[y][x], 0.45)
        return art
    for start, end in (((7.5, 10.75, -3.5), (8.5, 13, 0)), ((7.5, 3, -3.5), (8.5, 5.25, 0)),
                       ((10.75, 7.5, -3.5), (13, 8.5, 0)), ((3, 7.5, -3.5), (5.25, 8.5, 0))):
        build.box(start, end, vane, "vane")
    return armoured(build, grade, roof=grille)


def cheek(grade):
    """A supercapital cheek plate: bolted at its ends, with the class's two bands across it."""
    c = PALETTES[grade]

    def paint(spot):
        art = slab(shift(c.steel, 12)[:3], 24, 2)(spot)
        w, h, t = art.width, art.height, spot.texels
        if spot.direction in ("up", "down") or h < 10 * t:
            return art
        mark = shift(tint(c.mark, solid(c.steel), 0.86), 0)
        for top in (h - 6 * t, h - 3 * t):
            art.rect(0, top, w, top + 2 * t, mark).rect(0, top, w, top + 1, shift(mark, 16))
        art.rect(0, h - 4 * t, w, h - 3 * t, shift(c.recess, 8))
        if w >= 3 * t:
            for y in (2 * t, 6 * t):
                bolt(art, w // 2, y, shift(c.steel, 12)[:3])
        return art
    return paint


def lift_engine(grade):
    """Supercapital: three thick turned vanes between two heavy cheeks. Strategic: a wider bell that stands further out,
    five vanes deep in it, held by a heavy post at each corner. The fire lies just inside the face, so it shows between
    the vanes from every side and lights them from behind."""
    build, c = Machine("lift_engine", grade), PALETTES[grade]
    plate, steel = c.plate, c.steel
    inside = shift(c.dark, 12)[:3]
    walls, face = side_wall(vents), slab(steel, 18, 1, bolted=True)
    skin = {"up": deck(), "down": deck(), "all": walls, "side": walls}
    back = coupling(lambda art, spot: art.lamp(7, 7, 9, 9, AMBER))

    def glow(spot):
        """The fan's lit throat: hot between dark blades."""
        art = Art(spot.width, spot.height, c.recess)
        cx, cy = art.width / 2, art.height / 2
        for y in range(art.height):
            for x in range(art.width):
                r = math.hypot(x + 0.5 - cx, y + 0.5 - cy)
                if r < min(cx, cy) + 0.9:
                    turn = math.atan2(y + 0.5 - cy, x + 0.5 - cx) / (2 * math.pi) * 6 + r * 0.16
                    art.lamp(x, y, x + 1, y + 1, AMBER_HOT if r < 3.4 else AMBER if turn % 1 < 0.7 else
                             kit.rgb("#B87A10"))
        return art

    fireside = slab(tint(AMBER, solid(shift(plate, -30)), 0.6)[:3], 10)
    vane = {"north": slab(plate, 26), "up": slab(shift(plate, 8)[:3], 10), "south": fireside, "down": fireside,
            "all": slab(shift(plate, -30)[:3], 10), "side": slab(plate, 26)}
    if grade == SC:
        recess(build, (3, 3, 13, 13), 1, face, slab(c.dark, 8), glow, skin, back)
        build.shine((3, 3, 1), (13, 13, 2), AMBER)
        for x in (1, 12):
            build.box((x, 1, -4), (x + 3, 15, 0), cheek(grade), "cheek")
        build.box((4, 13, -2), (12, 15, 0), slab(plate, 18), "brow")
        build.box((4, 1, -2), (12, 3, 0), slab(tint(c.mark, solid(steel), 0.86)[:3], 14), "belt")
        for y in (4.4, 7.5, 10.6):
            build.box((4, y, -2.75), (12, y + 1, -1.25), vane, "vane", skip=("east", "west"), cull="north",
                      turn=("x", -22.5, (8, y + 0.5, -2)))
        return armoured(build, grade, roof=grille)

    def front(art, spot):
        art.grained(1.4, 1).frame(0, 0, 16, 16, shift(steel, -20))
        fire = glow(Spot("north", 12, 12, grade, 1, (2, 2, 0), (14, 14, 0)))
        for y, x in itertools.product(range(12), repeat=2):
            art.rows[y + 2][x + 2] = fire.rows[y][x]
        art.lamps |= {(x + 2, y + 2) for x, y in fire.lamps}
    build.box((0, 0, 0), (16, 16, 16), {**skin, "north": whole(front), "south": back}, "body")
    build.shine((2, 2, 0), (14, 14, 1), AMBER)
    bell = {"front": lip(grade), "outer": heat_ribs(plate, 0.6), "inner": fire_channels(inside, 0.9)}
    for start, end, outer, inner in (((4, 14, -4), (12, 15, 0), "up", "down"), ((4, 1, -4), (12, 2, 0), "down", "up"),
                                     ((1, 4, -4), (2, 12, 0), "west", "east"),
                                     ((14, 4, -4), (15, 12, 0), "east", "west")):
        build.box(start, end, {"north": bell["front"], outer: bell["outer"], inner: bell["inner"],
                               "all": bell["outer"]}, "bell")

    def post(spot):
        art = slab(plate, 26, 4)(spot)
        if spot.direction == "north":
            art.rect(1, 1, 2, 2, c.core)
        return art
    for x, y in itertools.product((1, 12), repeat=2):
        build.box((x, y, -5), (x + 3, y + 3, 0), post, "post")
    for y in (2.9, 6, 9.1, 12.2):
        build.box((2, y, -3.2), (14, y + 0.9, -1.8), vane, "vane", skip=("east", "west"), cull="north",
                  turn=("x", -22.5, (8, y + 0.45, -2.5)))
    return armoured(build, grade, roof=grille)


# ---------------------------------------------------------------------------------------------- power and reactors

def deck(draw=None):
    """The roof and floor of a machine that never turns: a bolted plate with a step let into it."""
    def paint_all(art, spot):
        colours, t = PALETTES[spot.grade], spot.texels
        n = 16 * t
        art.grained(1.4, 3).frame(0, 0, n, n, shift(colours.steel, -20))
        inlay(art, 2 * t, 2 * t, 14 * t, 14 * t, shift(colours.steel, 14)[:3])
        for x, y in itertools.product((1, 14), (1, 13)):
            bolt(art, x * t, y * t, shift(colours.steel, 10)[:3])
        if draw:
            draw(art, spot)
    return whole(paint_all)


def backing(draw=None):
    """The wall behind a non-turning machine's proud parts: a dark bay in a steel frame."""
    def paint_all(art, spot):
        colours, t = PALETTES[spot.grade], spot.texels
        n = 16 * t
        art.grained(1.4, 3).frame(0, 0, n, n, shift(colours.steel, -20))
        art.rect(t, t, n - t, 2 * t, shift(colours.steel, 14))
        inlay(art, 2 * t, 2 * t, 14 * t, 14 * t, shift(colours.dark, 4)[:3])
        if draw:
            draw(art, spot)
    return whole(paint_all)


def reactor_core(grade):
    """Supercapital: a bank of fire behind two heavy coolant ribs on every wall, under a bolted lid.
    Strategic: a column of fire the full height of every wall and half its width, between rails whose belts stop at its
    edges, and a deeper plug."""
    build, c = Machine("reactor_core", grade), PALETTES[grade]
    plate, steel = c.plate, c.steel

    def lid(art, spot):
        for y in range(3, 13):
            for x in range(3, 13):
                art.rows[y][x] = shift(steel, -30)

    if grade == SC:
        def fire(spot):
            """Hottest along its middle, and dark where the brow and the jaw hold it."""
            art = Art(spot.width, spot.height, AMBER)
            for y in range(art.height):
                edge = min(y, art.height - 1 - y)
                art.lamp(0, y, art.width, y + 1, AMBER_HOT if edge >= 2 else
                         kit.rgb("#F6BE4C") if edge else kit.rgb("#D08A10"))
            return art
        build.box((0, 0, 0), (16, 16, 16), {"side": backing(), "all": deck(lid)}, "body")
        kit.around(build, (2, 6, -0.5), (14, 13, 0), fire, "fire")
        build.shine((2, 6, -0.5), (14, 13, 0), AMBER, around=True)
        kit.around(build, (1, 13, -1), (15, 15, 0), brow_plate(grade), "brow")
        kit.around(build, (1, 1, -1), (15, 6, 0), jaw_plate(grade), "jaw")

        def rib(spot):
            if spot.direction in ("up", "down"):
                return slab(plate, 20)(spot)
            art = rod(shift(steel, 6)[:3])(spot)
            for y in range(art.height):
                if y in (1, art.height - 2):
                    for x in range(art.width):
                        art.rows[y][x] = shift(plate, 22 if x == 0 else -4)
                elif 2 < y < art.height - 3:
                    art.rows[y][0] = shift(COOLANT, 10)
                    art.rows[y][1] = shift(COOLANT, -44)
            return art
        for x in (4.5, 9.5):
            kit.around(build, (x, 5.5, -2), (x + 2, 13.5, 0), rib, "rib")
        build.box((3, 16, 3), (13, 17, 13), whole(_lid_ring(grade)), "lid")
        build.box((6, 17, 6), (10, 18, 10), {"up": lamp(AMBER, AMBER_HOT, c.dark), "all": slab(plate, 20),
                                             "side": slab(plate, 20)}, "plug")
        return build

    build.box((0, 0, 0), (16, 16, 16), {"side": backing(), "all": deck(lid)}, "body")

    def column(spot):
        """Hottest up the middle, with a darker ring where each turn of the containment coil holds it in."""
        art = Art(spot.width, spot.height, AMBER)
        if spot.direction in ("up", "down"):
            return art.lamp(0, 0, art.width, art.height, AMBER)
        for y, x in itertools.product(range(art.height), range(art.width)):
            edge, ring = min(x, art.width - 1 - x), y % 4 == 1
            colour = kit.rgb("#D08A10") if ring or not edge else AMBER_HOT if edge >= 2 else kit.rgb("#F6BE4C")
            art.lamp(x, y, x + 1, y + 1, colour)
        return art
    build.shine((4, 1, -1), (12, 15, 0), AMBER, around=True)
    kit.around(build, (4, 1, -1), (12, 15, 0), column, "column")
    for x in (1, 12):
        kit.around(build, (x, 1, -1.75), (x + 3, 15, 0), cage_rail(grade), "rail")

    def tie(spot):
        """One end of the belt: the class's lit band, broken where the column passes in front of the wall."""
        art = slab(c.dark, 14, 8)(spot)
        if spot.direction not in ("up", "down") and art.width >= 3 and art.height >= 4:
            for y in range(art.height):
                art.lamp(0, y, art.width, y + 1, c.core if 0 < y < art.height - 1 else c.mark)
            for y in range(art.height):
                art.rect(0, y, 1, y + 1, shift(c.dark, 10)).rect(art.width - 1, y, art.width, y + 1, shift(c.dark, -4))
                art.lamps -= {(0, y), (art.width - 1, y)}
        return art
    for x in (1.25, 11.5):
        kit.around(build, (x, 2, -2), (x + 3.25, 6, 0), tie, "belt")
    build.box((1, 16, 1), (15, 17.25, 15), whole(_lid_ring(grade)), "lid")
    build.box((4, 17.25, 4), (12, 18, 12), {"up": lamp(AMBER, AMBER_HOT, c.dark), "all": slab(plate, 24),
                                         "side": slab(plate, 24)}, "plug")
    return build


def _lid_ring(grade):
    """A pressure lid: a bright rim, a bolt circle and a warning ring round the plug."""
    c = PALETTES[grade]

    def draw(art, spot):
        art.grained(1.3, 7)
        if spot.direction != "up":
            for y in range(16):
                for x in range(16):
                    art.rows[y][x] = shift(c.plate, 10 if y % 2 else -14)
            return
        x0, x1 = int(spot.start[0]), int(spot.end[0])
        for y in range(x0, x1):
            for x in range(x0, x1):
                edge = min(x - x0, y - x0, x1 - 1 - x, x1 - 1 - y)
                colour = shift(c.plate, 26 if edge == 0 and (x == x0 or y == x0) else -8 if edge == 0 else 4)
                if edge == 2:
                    colour = solid(AMBER) if (x + y) % 4 < 2 else shift(c.recess, 4)
                art.rows[y][x] = colour
        for a, b in itertools.product((x0 + 1, x1 - 2), repeat=2):
            art.put(a, b, shift(c.plate, 60))
    return draw


def tank(colour, straps=(), strap=None):
    """A pressure tank lying in its cradle: a round bar with steel straps, darker at its ends."""
    def paint(spot):
        w, h = spot.width, spot.height
        # The same tank lies on all four walls, so its ends are its short faces, not its east and west ones.
        if max(w, h) < 8 * spot.texels:
            return slab(shift(colour, -24)[:3], 16)(spot)
        flat = w > h
        art = rod(colour, upright=not flat)(spot)
        for i, j in itertools.product(range(max(w, h)), range(min(w, h))):
            x, y = (i, j) if flat else (j, i)
            first, last = j == 0, j == min(w, h) - 1
            if first and spot.direction not in ("up", "down"):
                art.rows[y][x] = shift(COOLANT_HOT, -50)
            if i in straps:
                art.rows[y][x] = shift(strap, 24 if first else -20 if last else 4)
        return art
    return paint


def power_storage(grade):
    """Supercapital: two big cells on every wall, each with a charge bar, between brow and jaw. Strategic: three cells
    a wall tied by the belt, joined over the roof by bus bars."""
    build, c = Machine("power_storage", grade), PALETTES[grade]
    plate, steel = c.plate, c.steel

    def cell(spot):
        if spot.direction in ("up", "down"):
            return slab(plate, 22)(spot)
        art = rod(shift(steel, 16)[:3])(spot)
        w, h = art.width, art.height
        for x in range(w):
            art.rows[0][x] = shift(plate, 30 - 8 * x)
            art.rows[h - 1][x] = shift(plate, -20)
        if w >= 4:
            art.rect(1, 2, w - 1, h - 2, shift(c.recess, 2))
            for y in range(2, h - 2):
                if (h - 3 - y) % 2 == 0:
                    level = 1 - (y - 2) / max(1, h - 4)
                    art.lamp(1, y, w - 1, y + 1, AMBER_HOT if level > 0.7 else AMBER)
        return art

    if grade == SC:
        build.box((0, 0, 0), (16, 16, 16), {"side": backing(), "all": deck()}, "body")
        for x in (2, 9):
            kit.around(build, (x, 6, -2), (x + 5, 13.5, 0), cell, "cell")
            build.shine((x + 1, 7, -2.2), (x + 4, 12, -1.8), AMBER, around=True)
        kit.around(build, (1, 13, -1), (15, 15, 0), brow_plate(grade), "brow")
        kit.around(build, (1, 1, -2), (15, 6, 0), jaw_plate(grade), "jaw")
        build.box((3, 16, 3), (13, 17, 13), whole(_terminals(grade)), "terminal plate")
        return build
    build.box((0, 0, 0), (16, 16, 16), {"side": backing(), "all": deck()}, "body")
    for x in (1, 6, 11):
        kit.around(build, (x, 6, -1), (x + 4, 15, 0), cell, "cell")
        build.shine((x + 1, 6, -1.2), (x + 3, 13, -0.8), AMBER, around=True)
    kit.around(build, (1, 1, -2), (15, 6, 0), tie_belt(grade), "belt")
    build.box((5, 16, 5), (11, 17, 11), whole(_terminals(grade)), "terminal plate")

    def bar(spot):
        """A bus bar: a steel channel with the live conductor lying in it."""
        art = slab(plate, 24, 5)(spot)
        if spot.direction == "up":
            for y in range(1, art.height - 1):
                for x in range(1, art.width - 1):
                    art.lamp(x, y, x + 1, y + 1, AMBER if (x if art.width > art.height else y) % 4 else AMBER_HOT)
        return art
    kit.around(build, (2, 16, 2), (11, 18, 5), bar, "bus bar")
    return build


def _terminals(grade):
    """A battery's roof plate: insulated, with a warning edge and four studs."""
    c = PALETTES[grade]

    def draw(art, spot):
        art.grained(1.3, 7)
        if spot.direction != "up":
            for y, x in itertools.product(range(16), repeat=2):
                art.rows[y][x] = shift(c.plate, -10)
            return
        for y in range(3, 13):
            for x in range(3, 13):
                edge = min(x - 3, y - 3, 12 - x, 12 - y)
                colour = shift(c.plate, 18 if edge == 0 else -30)
                if edge == 1:
                    colour = solid(AMBER) if (x + y) % 4 < 2 else shift(c.recess, 4)
                art.rows[y][x] = colour
        for a, b in itertools.product((6, 9), repeat=2):
            art.lamp(a, b, a + 1, b + 1, AMBER_HOT)
    return draw


def power_conduit(grade):
    """An 8-pixel trunk along all three axes whose collars meet the next block's, so a run is one pipe. Supercapital: a
    deep collar on each arm. Strategic: wider flanges, and a hub where the arms meet. The current is one lit line along
    the middle of every face, over the trunk, the collars and the hub alike, so it never breaks from block to block; it
    grows wider, then hotter, with each load. The two rails beside it run on in the same way."""
    build, c = Machine("power_conduit", grade, ("", "_load1", "_load2", "_load3")), PALETTES[grade]
    plate, steel = c.plate, c.steel
    loads = {"": 0, "_load1": 1, "_load2": 2, "_load3": 3}
    dim, edge = tint(AMBER, solid(c.recess), 0.5)[:3], shift(AMBER, -50)[:3]

    def lines(art, across, along):
        """The channel, its current and its rails, along a face or across it or both, measured from its middle."""
        load, w, h = loads[build.look], art.width, art.height

        def draw(wanted):
            for y, x in itertools.product(range(h), range(w)):
                away = min([abs(y + 0.5 - h / 2)] * across + [abs(x + 0.5 - w / 2)] * along)
                if wanted == "rail" and 2 < away < 3:
                    art.rows[y][x] = shift(plate, 34 if (y < h / 2 if across else x < w / 2) else 8)
                elif wanted == "line" and away < 2:
                    if not load:
                        art.rows[y][x] = solid(dim) if away < 1 else shift(c.recess, 4)
                    elif away < 1:
                        art.lamp(x, y, x + 1, y + 1, AMBER if load < 3 else AMBER_HOT)
                    elif load == 1:
                        art.rows[y][x] = shift(c.recess, 4)
                    else:
                        art.lamp(x, y, x + 1, y + 1, edge if load == 2 else AMBER)
        draw("rail")
        draw("line")
        return art

    def trunk(spot):
        art = slab(shift(steel, 16)[:3], 16, 4)(spot)
        return lines(art, art.width > art.height, art.height >= art.width)

    def crossing(spot):
        """The end of an arm, or a face of the hub: the lines cross on it, in a bolted plate."""
        art = lines(slab(plate, 24, 2)(spot), True, True)
        w = art.width
        for a, b in itertools.product((0, w - 1), (0, w - 2)):
            bolt(art, a, b, plate)
        return art

    def collar(spot):
        w, h = spot.width, spot.height
        if w == h:
            return crossing(spot)
        art = slab(shift(plate, 6)[:3], 26, 2)(spot)
        for i, j in itertools.product(range(1, 3), range(min(w, h))):
            for at in (i - 1, max(w, h) - i):
                x, y = (at, j) if w > h else (j, at)
                art.rows[y][x] = tint(c.mark, solid(steel), 0.88 if grade == SC else 0.75)
        return lines(art, h > w, w > h)

    for start, end in (((0, 4, 4), (16, 12, 12)), ((4, 0, 4), (12, 16, 12)), ((4, 4, 0), (12, 12, 16))):
        axis = [e - s for s, e in zip(start, end)].index(16)
        build.box(start, end, trunk, "trunk", skip=(("west", "east"), ("down", "up"), ("north", "south"))[axis])
    size, deep = (3, 2.5) if grade == SC else (2, 1.5)
    for axis, low in itertools.product(range(3), (0, 16 - deep)):
        start, end = [size] * 3, [16 - size] * 3
        start[axis], end[axis] = low, low + deep
        build.box(start, end, collar, "collar")
    if grade == ST:
        build.box((3, 3, 3), (13, 13, 13), crossing, "hub")
    build.shine((3, 3, 3), (13, 13, 13), lambda look: tuple(a * (0, 0.35, 0.6, 1)[loads[look]] for a in AMBER))
    return build


# ------------------------------------------------------------------------------------------------------ warp coil

COIL_BANDS = 4
COIL_LOOKS = ("_idle", "_charging_0", "_charging_1", "_charging_2", "_charging_3", "_charging_4", "_ready",
              "_engaged", "_venting", "_fault")
# The glow of each state, as `render-warp-blocks.py` paints it on the smaller coils: its colour and its bright line.
COIL_GLOW = {
    "charging": ((60, 140, 255), (150, 205, 255)), "ready": ((90, 170, 255), (200, 230, 255)),
    "engaged": ((170, 215, 255), (250, 252, 255)), "venting": ((230, 120, 40), (255, 190, 120)),
    "fault": ((200, 40, 40), (255, 110, 90)),
}


def coil_glow(look, band=None):
    """What a winding shows: a pair of colours, or None when it is dark. `band` counts from the top; None is an end."""
    state, _, charge = look.lstrip("_").partition("_")
    if state == "idle" or state == "fault" and band is not None and band % 2:
        return None
    if state == "charging" and band is not None and band >= round(COIL_BANDS * int(charge) / 4):
        return None
    return COIL_GLOW[state]


def warp_coil(grade):
    """Four windings round the nacelle's axis, at one spacing from coil to coil. Supercapital: heavy ribs of armour,
    each with a lit winding. Strategic: a cage of corner posts outside the windings, and two rings on each end."""
    build, c = Machine("warp_coil", grade, COIL_LOOKS), PALETTES[grade]
    plate, steel = c.plate, c.steel
    unlit = 30, 40, 62

    def end(art, spot):
        art.grained(1.4, 3).frame(0, 0, 16, 16, shift(steel, -20))
        glow = coil_glow(build.look)
        rings = ((5.0, 6.4),) if grade == SC else ((5.6, 6.9), (3.2, 4.3))
        for y, x in itertools.product(range(16), repeat=2):
            r = math.hypot(x - 7.5, y - 7.5)
            if any(low <= r < high for low, high in rings):
                if glow:
                    art.lamp(x, y, x + 1, y + 1, glow[1] if (x + y) % 5 == 0 else glow[0])
                else:
                    art.rows[y][x] = solid(unlit)
            elif r < rings[-1][0]:
                art.rows[y][x] = shift(c.dark, 14 if r < 2 else -4)
            elif 1 <= x < 15 and 1 <= y < 15:
                art.rows[y][x] = shift(steel, 14)
        for x, y in itertools.product((1, 14), (1, 13)):
            bolt(art, x, y, shift(steel, 14)[:3])

    def core(art, spot):
        art.grained(1.4, 3).frame(0, 0, 16, 16, shift(steel, -20))
        art.rect(1, 1, 15, 15, shift(c.recess, 6))
        for y in range(1, 15):
            art.rows[y][1], art.rows[y][14] = shift(steel, 6), shift(steel, -6)

    build.box((0, 0, 0), (16, 16, 16), {"side": whole(core), "all": whole(end)}, "core")

    def winding(band):
        def paint(spot):
            if spot.direction in ("up", "down") or spot.width < 8:
                return slab(plate, 18)(spot)
            art = Art(spot.width, spot.height, plate)
            glow = coil_glow(build.look, band)
            clamp = 2 if grade == SC else 1
            for x in range(art.width):
                inside = clamp <= x < art.width - clamp
                if inside and glow:
                    art.lamp(x, 0, x + 1, 1, glow[1])
                    art.lamp(x, 1, x + 1, 2, glow[0])
                    continue
                for y in range(2):
                    if inside:
                        art.rows[y][x] = shift(unlit, 16 if y == 0 else -6)
                    else:
                        art.rows[y][x] = shift(plate, 30 if y == 0 else -14)
            return art
        return paint

    for band in range(COIL_BANDS):
        y = 13 - 4 * band
        if grade == SC:
            kit.around(build, (1, y, -2), (15, y + 2, 0), winding(band), "winding")
        else:
            kit.around(build, (3, y, -1), (13, y + 2, 0), winding(band), "winding")
        reach = -2 if grade == SC else -1
        build.shine((3, y, reach), (13, y + 2, 0), lambda look, b=band: (coil_glow(look, b) or [None])[0], around=True)
    if grade == ST:
        def post(spot):
            art = slab(plate, 24, 6)(spot)
            if spot.direction not in ("up", "down") and spot.width == 2:
                for y in range(art.height):
                    if y % 4 == 0 or y % 4 == 1:
                        art.rows[y][0], art.rows[y][1] = shift(plate, 34), shift(plate, 6)
                    else:
                        art.rows[y][0], art.rows[y][1] = shift(steel, 26), shift(steel, 0)
                art.lamp(0, 6, 2, 8, c.mark)
            return art
        for x in (1, 13):
            kit.around(build, (x, 1, -2), (x + 2, 15, 0), post, "post")
    return build


# ------------------------------------------------------------------------------------------------ air and gravity

def life_support_unit(grade):
    """Supercapital: two strapped tanks of coolant blue lying on every wall over the jaw. Strategic: three, in a cage
    of rails, and a fan on the roof."""
    build, c = Machine("life_support_unit", grade), PALETTES[grade]
    plate, steel = c.plate, c.steel
    air = shift(COOLANT, 6)[:3]

    build.box((0, 0, 0), (16, 16, 16), {"side": backing(), "all": deck()}, "body")
    if grade == SC:
        kit.around(build, (1, 1, -1), (15, 6, 0), jaw_plate(grade), "jaw")
        for y in (6.5, 10.5):
            kit.around(build, (2, y, -2), (14, y + 3, 0), tank(air, (0, 3, 8, 11), plate), "tank")
        kit.around(build, (1, 14, -1), (15, 15, 0), brow_plate(grade), "brow")
        build.box((3, 16, 3), (13, 17, 13), whole(_fan(grade)), "fan housing")
        return build
    for y in (6.5, 9.5, 12.5):
        kit.around(build, (3, y, -1.5), (13, y + 2, 0), tank(air, (2, 7), plate), "tank")
    for x in (1, 13):
        kit.around(build, (x, 6, -2), (x + 2, 15, 0), cage_rail(grade), "rail")
    kit.around(build, (1, 1, -2), (15, 6, 0), tie_belt(grade), "belt")
    build.box((2, 16, 2), (14, 17, 14), whole(_fan(grade)), "fan housing")
    build.box((6.5, 17, 6.5), (9.5, 18, 9.5), {"up": lamp(COOLANT, COOLANT_HOT, plate), "all": slab(plate, 20),
                                               "side": slab(plate, 20)}, "fan hub")
    return build


def _fan(grade):
    """A roof fan: dark blades behind a steel ring, turning about the unit's axis."""
    c = PALETTES[grade]

    def draw(art, spot):
        art.grained(1.3, 7)
        for y, x in itertools.product(range(16), repeat=2):
            if spot.direction != "up":
                art.rows[y][x] = shift(c.plate, 8 if y % 2 else -18)
                continue
            r, turn = math.hypot(x - 7.5, y - 7.5), math.atan2(y - 7.5, x - 7.5) / (2 * math.pi)
            wide = (spot.end[0] - spot.start[0]) / 2 - 0.4
            colour = shift(c.plate, 12)
            if r < wide - 1:
                blade = (turn * 6 + r * 0.09) % 1
                colour = shift(c.recess, 2) if blade < 0.45 else shift(c.steel, 30 if blade < 0.72 else 6)
            elif r < wide:
                colour = shift(c.plate, 34 if x + y < 15 else -14)
            if r < 1.6:
                colour = solid(COOLANT if r > 1 else COOLANT_HOT)
            art.rows[y][x] = colour
    return draw


def gravity_generator(grade):
    """Supercapital: one heavy collar round the waist, lit along its seam. Strategic: two collars in a cage of rails and
    a gyro cap on the roof. The lit seams are the field, in the class's own light."""
    build, c = Machine("gravity_generator", grade), PALETTES[grade]
    plate, steel = c.plate, c.steel

    def field(art, spot):
        """Rings of the field, closing on the middle of the wall."""
        for y in range(3, 13):
            for x in range(2, 14):
                r = abs(y - 7.5)
                if int(r) % 2 == 1:
                    art.rows[y][x] = shift(c.mark_dark, 4)

    def collar(spot):
        art = slab(plate, 26, 6)(spot)
        w, h = art.width, art.height
        if spot.direction in ("up", "down") or w < 8:
            return art
        middle = h // 2
        thick = 2 if h >= 4 else 1
        top = (h - thick) // 2
        art.rect(1, top - 1 if h >= 5 else top, w - 1, top + thick + (1 if h >= 5 else 0), shift(c.recess, 6))
        for x in range(2, w - 2):
            away = min(x, w - 1 - x)
            if grade == ST:
                art.lamp(x, top, x + 1, top + thick, c.core if away >= w // 2 - 3 else c.mark)
            elif away != 4:
                art.lamp(x, top, x + 1, top + thick, c.mark).lamp(x, top, x + 1, top + 1, c.core)
        return art

    build.box((0, 0, 0), (16, 16, 16), {"side": backing(field), "all": deck()}, "body")
    if grade == SC:
        kit.around(build, (1, 1, -1), (15, 4, 0), kit.capped(plate, steel, c.mark), "foot")
        kit.around(build, (1, 12, -1), (15, 15, 0), brow_plate(grade), "brow")
        kit.around(build, (1, 5.5, -2), (15, 10.5, 0), collar, "collar")
        build.shine((3, 7, -2), (13, 9, -1.5), c.mark, around=True)
        build.box((4, 16, 4), (12, 17, 12), whole(_gyro(grade)), "cap")
        return build
    for y in (3, 10):
        kit.around(build, (1, y, -2), (15, y + 3, 0), collar, "collar")
        build.shine((3, y + 1, -2), (13, y + 2, -1.5), c.mark, around=True)
    for x in (1.5, 11.5):
        kit.around(build, (x, 1, -1), (x + 3, 15, 0), slab(steel, 26, 6), "rail")
    build.box((2, 16, 2), (14, 17, 14), whole(_gyro(grade)), "cap")
    build.box((5, 17, 5), (11, 18, 11), {"up": lamp(c.mark, c.core, plate), "all": slab(plate, 24),
                                         "side": slab(plate, 24)}, "gyro")
    return build


def _gyro(grade):
    """A gyro's cap: rings about the axis, one of them lit."""
    c = PALETTES[grade]

    def draw(art, spot):
        art.grained(1.3, 7)
        for y, x in itertools.product(range(16), repeat=2):
            if spot.direction != "up":
                art.rows[y][x] = shift(c.plate, 6 if y % 2 else -10)
                continue
            r = math.hypot(x - 7.5, y - 7.5)
            edge = min(x - spot.start[0], y - spot.start[2], spot.end[0] - 1 - x, spot.end[2] - 1 - y)
            art.rows[y][x] = shift(c.plate, 24 if edge == 0 else -6)
            if edge > 0 and 2.2 <= r < 3.4:
                art.lamp(x, y, x + 1, y + 1, c.core if x == 7 or y == 7 else c.mark)
            elif edge > 0 and r < 2.2:
                art.rows[y][x] = shift(c.dark, 6)
            elif edge > 0 and 4.4 <= r < 5.4:
                art.rows[y][x] = shift(c.recess, 6)
    return draw


# -------------------------------------------------------------------------------------------------------- sensors

def search_array(grade):
    """Supercapital: one bar antenna in a trough on a yoke. Strategic: an eight-sided receiver panel that fills the
    front, stepped in three plates toward its rim, with its cells lit in rows round a feed horn on its own mast."""
    build, c = Machine("search_array", grade), PALETTES[grade]
    plate, steel = c.plate, c.steel
    walls = side_wall(hatch)

    def front(art, spot):
        art.grained(1.4, 1).frame(0, 0, 16, 16, shift(steel, -20)).rect(1, 1, 15, 2, shift(steel, 18))
        inlay(art, 2, 2, 14, 14, shift(c.dark, 6)[:3])
        for y in range(3, 13, 3):
            art.rect(3, y, 13, y + 1, shift(c.dark, 26))

    back = coupling(lambda art, spot: art.lamp(7, 7, 9, 9, c.mark))
    build.box((0, 0, 0), (16, 16, 16), {"north": whole(front), "south": back, "up": deck(), "down": deck(),
                                        "all": walls, "side": walls}, "body")

    def dipoles(spot):
        """The feed: lit elements on a dark board."""
        art = Art(spot.width, spot.height, shift(c.recess, 8)[:3])
        flat = art.width >= art.height
        long, deep = (art.width, art.height) if flat else (art.height, art.width)
        for i in range(1, long - 1):
            for j in range(deep):
                x, y = (i, j) if flat else (j, i)
                if min(i, long - 1 - i) != 3:
                    art.lamp(x, y, x + 1, y + 1, c.core if deep > 1 and j == 0 else c.mark)
        return art

    dish = slab(plate, 24, 2)
    if grade == SC:
        jaws(build, grade, reach=2, low=(1, 3), high=(13, 15))
        for x in (3, 11):
            build.box((x, 3, -2), (x + 2, 13, 0), slab(steel, 24), "yoke")
        build.box((1, 5, -3), (15, 11, -2), slab(shift(plate, -28)[:3], 18), "trough")
        for y in (4, 11):
            build.box((1, y, -4), (15, y + 1, -2), dish, "lip")
        build.box((2, 7, -4), (14, 9, -3), {"north": dipoles, "all": slab(c.dark, 14), "side": slab(c.dark, 14)},
                  "feed")
        build.shine((3, 7, -4), (13, 9, -3.5), c.mark)
        return armoured(build, grade, roof=hatch)

    def cells(spot):
        """The receiver's face, drawn as one picture over the three plates it is made of: a lit cell every other pixel
        in a dark board, inside a steel rim."""
        art = slab(plate, 30, 2)(spot)
        if spot.direction != "north":
            return art
        left, top = round(16 - spot.end[0]), round(16 - spot.end[1])
        for y, x in itertools.product(range(art.height), range(art.width)):
            across, down = x + left, y + top
            r = max(abs(across - 7.5), abs(down - 7.5), (abs(across - 7.5) + abs(down - 7.5)) * 0.72)
            if r > 6:
                continue
            art.rows[y][x] = shift(c.recess, 10)
            if across % 2 and not down % 3 == 0:
                art.lamp(x, y, x + 1, y + 1, c.core if down % 3 == 1 else c.mark)
        return art

    def horn(spot):
        art = slab(plate, 40)(spot)
        if spot.direction == "north":
            art.rect(1, 1, art.width - 1, art.height - 1, c.recess)
            art.lamp(art.width // 2 - 1, art.height // 2 - 1, art.width // 2 + 1, art.height // 2 + 1, c.core)
        return art
    build.box((1, 4, -3), (15, 12, 0), cells, "panel")
    for low, high in ((12, 15), (1, 4)):
        build.box((4, low, -3), (12, high, 0), cells, "panel")
    for x, y in itertools.product((2, 12), (2, 12)):
        build.box((x, y, -2.5), (x + 2, y + 2, 0), cells, "panel step")
    build.box((7, 7, -4.5), (9, 9, -3), slab(c.dark, 24), "mast")
    build.box((6, 6, -6), (10, 10, -4.5), horn, "feed horn")
    return armoured(build, grade, roof=hatch)


def lens(grade, radius):
    """A sensor's glass, dark and deep like a camera's: a small lit aperture in the middle, a bright coating low on the
    right and a thinner one high on the left, where the curve of the glass catches them, and one white glint."""
    c = PALETTES[grade]

    def paint(spot):
        art = Art(spot.width, spot.height, shift(c.recess, 4)[:3])
        cx, cy = (spot.end[0] - spot.start[0]) / 2, (spot.end[1] - spot.start[1]) / 2
        for y in range(art.height):
            for x in range(art.width):
                dx, dy = x + 0.5 - cx, y + 0.5 - cy
                r = math.hypot(dx, dy) / radius
                if r >= 1:
                    continue
                slope = (dx + dy) / radius
                if r < 0.24:
                    colour = c.core
                elif r < 0.45:
                    colour = tint(c.mark, solid(c.mark_dark), 0.45)
                elif slope > 0.6 and r < 0.88:
                    colour = c.mark if r > 0.6 else tint(c.mark, solid(c.mark_dark), 0.6)
                elif slope < -0.8 and 0.62 < r < 0.85:
                    colour = tint(c.mark, solid(c.mark_dark), 0.55)
                else:
                    colour = tint(c.mark_dark, solid(c.recess), 0.95 - 0.6 * r)
                art.lamp(x, y, x + 1, y + 1, colour[:3])
        glint = int(cx - radius * 0.45), int(cy - radius * 0.5)
        return art.lamp(*glint, glint[0] + 1, glint[1] + 1, (255, 255, 255))
    return paint


def survey_array(grade):
    """Supercapital: one great lens in an eight-sided hood, with two finders under it. Strategic: a greater one at the
    end of a barrel in two steps that fills the front, with a small lens at each of its corners."""
    build, c = Machine("survey_array", grade), PALETTES[grade]
    plate, steel, bore = c.plate, c.steel, channels(shift(c.dark, 12)[:3])
    walls = side_wall(hatch)
    skin = {"up": deck(), "down": deck(), "all": walls, "side": walls}
    back = coupling(lambda art, spot: art.lamp(7, 7, 9, 9, c.mark))

    def glint(spot):
        """A finder's window."""
        art = slab(c.dark, 12)(spot)
        art.lamp(1, 1, art.width - 1, art.height - 1, c.mark)
        return art.lamp(1, 1, 2, 2, c.core)
    finder = {"north": glint, "all": slab(plate, 22), "side": slab(plate, 22)}
    if grade == SC:
        recess(build, (4, 5, 12, 13), 3, slab(steel, 18, 1), bore, lens(grade, 3.8), skin, back)
        build.shine((5, 6, 3), (11, 12, 4), c.mark)
        hood = {"front": lip(grade), "outer": slab(plate, 20), "inner": bore}
        octagon(build, 5, 1, -4, 0, hood, skip=("back",), centre=(8, 9), name="hood")
        for x in (1.5, 10.5):
            build.box((x, 1, -3), (x + 4, 4, 0), finder, "finder")
        return armoured(build, grade)

    def front(art, spot):
        art.grained(1.4, 1).frame(0, 0, 16, 16, shift(steel, -20)).rect(1, 1, 15, 2, shift(steel, 18))
        glass = lens(grade, 5.2)(Spot("north", 12, 12, grade, 1, (2, 2, 0), (14, 14, 0)))
        for y, x in itertools.product(range(12), repeat=2):
            if (x, y) in glass.lamps:
                art.lamp(x + 2, y + 2, x + 3, y + 3, glass.rows[y][x])
    build.box((0, 0, 0), (16, 16, 16), {**skin, "north": whole(front), "south": back}, "body")
    build.shine((3, 3, 0), (13, 13, 1), c.mark)
    octagon(build, 7, 2, -2.5, 0, {"front": slab(plate, 34), "outer": heat_ribs(plate, 0), "inner": bore},
            skip=("back",), name="barrel")
    octagon(build, 6, 1, -6, -2.5, {"front": lip(grade), "outer": heat_ribs(plate, 0), "inner": bore},
            skip=("back",), name="hood")
    for x, y in itertools.product((1, 12.5), repeat=2):
        build.box((x, y, -3.5), (x + 2.5, y + 2.5, 0), finder, "finder")
    return armoured(build, grade, roof=False)


def reticle(grade, radius):
    """A fire-control array's ranging glass: the sensor's lens with a lit crosshair through it and a gap round the
    aperture, so a crew can tell the array that lays the guns from the arrays that search and survey."""
    c, glass = PALETTES[grade], lens(grade, radius)

    def paint(spot):
        art = glass(spot)
        cx, cy = (spot.end[0] - spot.start[0]) / 2, (spot.end[1] - spot.start[1]) / 2
        for y in range(art.height):
            for x in range(art.width):
                dx, dy = x + 0.5 - cx, y + 0.5 - cy
                r = math.hypot(dx, dy)
                if r >= radius - 0.4 or r < 1.2:
                    continue
                if abs(dx) < 0.6 or abs(dy) < 0.6:
                    art.lamp(x, y, x + 1, y + 1, FIRE_CONTROL_HOT if r < radius * 0.55 else FIRE_CONTROL)
        return art
    return paint


def fire_control_array(grade):
    """Supercapital: a director, its ranging glass deep in a square hood with a tracking bar on each side of it.
    Strategic: two directors side by side on one mantlet, each in an eight-sided hood, with the tracking panel between
    them and a bar of cells under both."""
    build, c = Machine("fire_control_array", grade), PALETTES[grade]
    plate, steel, bore = c.plate, c.steel, channels(shift(c.dark, 12)[:3])
    walls = side_wall(hatch)
    skin = {"up": deck(), "down": deck(), "all": walls, "side": walls}
    back = coupling(lambda art, spot: art.lamp(7, 7, 9, 9, FIRE_CONTROL))

    def bar(spot):
        """A tracking bar: lit elements in a dark board, red where they lay the guns."""
        art = Art(spot.width, spot.height, shift(c.recess, 8)[:3])
        if spot.direction != "north":
            return slab(c.dark, 14)(spot)
        for y in range(1, art.height - 1):
            for x in range(art.width):
                if y % 2:
                    art.lamp(x, y, x + 1, y + 1, FIRE_CONTROL if x % 3 else c.mark)
        return art
    tracker = {"north": bar, "all": slab(c.dark, 14), "side": slab(c.dark, 14)}
    if grade == SC:
        recess(build, (4, 4, 12, 12), 3, slab(steel, 18, 1), bore, reticle(grade, 3.6), skin, back)
        build.shine((5, 5, 3), (11, 11, 4), FIRE_CONTROL)
        frame(build, 5, 1, -3, 0, {"front": lip(grade), "outer": slab(plate, 20), "inner": bore}, skip=("south",),
              name="hood")
        for x in (0.5, 13.5):
            build.box((x, 3, -2), (x + 2, 13, 0), tracker, "tracker")
        build.shine((1, 4, -2), (15, 12, -1.5), FIRE_CONTROL)
        return armoured(build, grade)

    def mantlet(art, spot):
        art.grained(1.4, 1).frame(0, 0, 16, 16, shift(steel, -20)).rect(1, 1, 15, 2, shift(steel, 18))
        inlay(art, 1, 3, 15, 13, shift(c.dark, 6)[:3])
        for centre in (4, 12):
            glass = reticle(grade, 2.6)(Spot("north", 6, 6, grade, 1, (0, 0, 0), (6, 6, 0)))
            for y, x in itertools.product(range(6), repeat=2):
                if (x, y) in glass.lamps:
                    art.lamp(x + centre - 3, y + 5, x + centre - 2, y + 6, glass.rows[y][x])
    build.box((0, 0, 0), (16, 16, 16), {**skin, "north": whole(mantlet), "south": back}, "body")
    build.shine((2, 5, 0), (14, 11, 1), FIRE_CONTROL)
    for centre in (4, 12):
        octagon(build, 3.5, 1, -4, 0, {"front": lip(grade), "outer": heat_ribs(plate, 0), "inner": bore},
                skip=("back",), centre=(centre, 8), name=f"hood {centre}")
    build.box((7, 4, -3), (9, 12, 0), tracker, "tracking panel")
    build.box((2, 1.5, -2), (14, 3.5, 0), tracker, "cell bar")
    return armoured(build, grade, roof=hatch)



def raster(grade):
    """A structural scanner's glass: dark and square, ruled across with the dim lines it sweeps a hull in, one of them
    lit hot where the sweep is, so a crew can tell the array that takes a ship apart from the arrays that find one."""
    c = PALETTES[grade]

    def paint(spot):
        art = Art(spot.width, spot.height, shift(c.recess, 4)[:3])
        w, h = art.width, art.height
        sweep = max(1, int(h * 0.4))
        for y in range(1, h - 1):
            for x in range(1, w - 1):
                if y == sweep:
                    art.lamp(x, y, x + 1, y + 1, SCANNER_HOT if 0 < x < w - 2 else SCANNER)
                elif y % 2 == 0:
                    fade = 0.35 + 0.5 * (1 - abs(y - sweep) / h)
                    art.lamp(x, y, x + 1, y + 1, tint(SCANNER, solid(c.recess), fade)[:3])
        return art
    return paint


def structural_scanner(grade):
    """Supercapital: a square raster glass deep in a ribbed hood, with three cooling fins on each side over the belt,
    because it runs hotter than anything else a ship senses with. Strategic: a great raster glass at the end of a
    ribbed barrel in two steps, with fins between the rails on both sides."""
    build, c = Machine("structural_scanner", grade), PALETTES[grade]
    plate, steel, bore = c.plate, c.steel, fire_channels(shift(c.dark, 12)[:3], 0.7)
    walls = side_wall(grille)
    roof = deck(lambda art, spot: grille(art, spot, (3 * spot.texels, 3 * spot.texels, 13 * spot.texels,
                                                     13 * spot.texels), shift(c.steel, -30)[:3]))
    skin = {"up": roof, "down": deck(), "all": walls, "side": walls}
    back = coupling(lambda art, spot: art.lamp(7, 7, 9, 9, SCANNER))
    fin = {"all": heat_ribs(plate, 0.8), "side": heat_ribs(plate, 0.8)}
    if grade == SC:
        recess(build, (3, 3, 13, 13), 3, slab(steel, 18, 1), bore, raster(grade), skin, back)
        build.shine((4, 4, 3), (12, 12, 4), SCANNER)
        frame(build, 6, 1, -3, 0, {"front": lip(grade), "outer": heat_ribs(plate, 0.6), "inner": bore},
              skip=("south",), name="hood")
        for y in (7, 9, 11):
            kit.sided(build, (16, y, 2), (17, y + 1, 14), fin, "fin")
        return armoured(build, grade)

    def front(art, spot):
        art.grained(1.4, 1).frame(0, 0, 16, 16, shift(steel, -20)).rect(1, 1, 15, 2, shift(steel, 18))
        glass = raster(grade)(Spot("north", 12, 12, grade, 1, (2, 2, 0), (14, 14, 0)))
        for y, x in itertools.product(range(12), repeat=2):
            if (x, y) in glass.lamps:
                art.lamp(x + 2, y + 2, x + 3, y + 3, glass.rows[y][x])
    build.box((0, 0, 0), (16, 16, 16), {**skin, "north": whole(front), "south": back}, "body")
    build.shine((3, 3, 0), (13, 13, 1), SCANNER)
    frame(build, 7, 2, -2.5, 0, {"front": slab(plate, 34), "outer": heat_ribs(plate, 0.6), "inner": bore},
          skip=("south",), name="barrel")
    frame(build, 6, 1, -5.5, -2.5, {"front": lip(grade), "outer": heat_ribs(plate, 0.8), "inner": bore},
          skip=("south",), name="hood")
    for y in (7.5, 10, 12.5):
        kit.sided(build, (16, y, 4.5), (17, y + 1, 11.5), fin, "fin")
    return armoured(build, grade, roof=False)

# --------------------------------------------------------------------------------------- the transporter's machines

CONDITIONS = ("", "_active", "_damaged")
# The glass of each condition, as `render-transporter-blocks.py` paints it on the smaller machines.
CONDITION_GLOW = {"": None, "_active": ((56, 225, 255), (190, 246, 255)), "_damaged": ((255, 77, 94), (255, 170, 160))}
DARK_GLASS = 24, 32, 40


# Unlit glass where it is the middle of the machine: grey enough to read as a column in a dark cabinet.
PALE_GLASS = 58, 70, 82


def glass(build, ribs=0, upright=True, dark=DARK_GLASS):
    """A transporter's glass: dark offline, cyan at work, red and broken when damaged. `ribs` darkens every nth row."""
    def paint(spot):
        art = Art(spot.width, spot.height, dark)
        glow = CONDITION_GLOW[build.look]
        w, h = art.width, art.height
        for y in range(h):
            for x in range(w):
                along = y if upright else x
                across = (x if upright else y) / max(1, (w if upright else h) - 1)
                rib = ribs and along % ribs == 0
                if not glow:
                    art.rows[y][x] = shift(dark, (-26 if dark is PALE_GLASS else 0) if rib else
                                           44 if 0.15 < across < 0.35 else 6 if across < 0.7 else -8)
                    continue
                if rib:
                    art.rows[y][x] = tint(glow[0], solid(DARK_GLASS), 0.45)
                    continue
                broken = build.look == "_damaged" and kit.grain(x // 2, y // 2, 21) > 0.35
                if broken:
                    art.rows[y][x] = shift(DARK_GLASS, 4)
                else:
                    art.lamp(x, y, x + 1, y + 1, glow[1] if 0.3 <= across <= 0.7 else glow[0])
        return art
    return paint


def condition_light(look):
    glow = CONDITION_GLOW[look]
    return glow and glow[0]


def ribbed(colour):
    """The inside of a cabinet: a steel rib every other pixel up its walls, which take the light of what stands in it."""
    def paint(spot):
        art = Art(spot.width, spot.height, colour).grained(1.2, 5)
        if spot.direction not in ("up", "down"):
            for y in range(0, art.height, 4):
                for x in range(art.width):
                    art.rows[y][x] = shift(colour, 24)
        return art
    return paint


def transporter_core(grade):
    """Supercapital: the matter column between two stacks of coils that stand out of the cabinet. Strategic: four
    stacks, two before and one on each side, under a heavy head with a coil of its own on the roof. The column stands on
    a lit pedestal under a steel collar, so it reads as one with the power off. Nothing stands before it, where
    `TransporterEquipmentRenderer` draws its moving light."""
    build, c = Machine("transporter_core", grade, CONDITIONS), PALETTES[grade]
    plate, steel = c.plate, c.steel
    walls, face = side_wall(vents) if grade == SC else class_wall(vents), slab(steel, 20, 1)
    skin = {"up": deck(), "down": deck(), "all": walls, "side": walls}
    back = coupling(lambda art, spot: art.lamp(14, 14, 18, 18, condition_light(build.look) or DARK_GLASS))

    recess(build, (4, 2, 12, 14), 8, face, ribbed(shift(steel, 6)[:3]), slab(shift(c.dark, 6)[:3], 10), skin, back)
    build.box((6, 3.5, 3), (10, 12.5, 7), glass(build, ribs=4, dark=PALE_GLASS), "column")
    build.shine((6, 3.5, 3), (10, 12.5, 7), condition_light)

    def pedestal(spot):
        """The column's foot and collar: pale steel with a lit edge."""
        art = slab(shift(plate, 24)[:3], 24, 3)(spot)
        if spot.direction in ("up", "down"):
            return art
        glow, line = condition_light(build.look), art.height - 1 if spot.start[1] > 8 else 0
        for x in range(1, art.width - 1):
            if glow:
                art.lamp(x, line, x + 1, line + 1, glow)
            else:
                art.rows[line][x] = shift(plate, 58)
        return art
    build.box((5, 2, 2), (11, 3.5, 8), pedestal, "pedestal")
    build.box((5, 12.5, 2), (11, 14, 8), pedestal, "collar")
    coil, core = coil_turn(build, grade), slab(c.dark, 14)
    if grade == SC:
        for x in (0.5, 12.5):
            build.box((x + 0.5, 1, -2.5), (x + 2.5, 15, 0), core, "stack core")
            for y in (2, 5, 8, 11):
                build.box((x, y, -3), (x + 3, y + 2, 0), coil, "coil")
        return armoured(build, grade, brow=False)
    for x in (0.5, 12.5):
        build.box((x + 0.5, 2, -3.5), (x + 2.5, 14, 0), core, "stack core")
        for y in (1, 5, 9):
            build.box((x, y, -4), (x + 3, y + 2, 0), coil, "coil")
    build.box((1, 14, -4), (15, 15.5, 0), slab(plate, 26, 3), "head")
    for y in (2.5, 8.5):
        kit.sided(build, (16, y, 2), (18, y + 4, 14), coil, "side coil")
    build.box((3, 16, 3), (13, 18, 13), {"up": roof_plate(grille), "all": coil, "side": coil}, "roof coil")
    return build


def coil_turn(build, grade):
    """One turn of a coil stack: a bright band of plate, lit along its middle."""
    c = PALETTES[grade]

    def paint(spot):
        art = slab(c.plate, 26, 4)(spot)
        if spot.direction in ("up", "down"):
            return art
        middle, glow = art.height // 2, condition_light(build.look)
        line = spot.texels, middle - 1, art.width - spot.texels, middle + 1
        return art.lamp(*line, glow) if glow else art.rect(*line, shift(DARK_GLASS, 8))
    return paint


def pattern_buffer(grade):
    """One great drum standing forward out of its cabinet, banded in steel, with a long pane down each flank and a
    chamber open up its middle. Supercapital: clamped between a brow and a jaw. Strategic: taller, on a belted foot,
    with a third band and its cap showing through the roof. The motes `TransporterEquipmentRenderer` floats in the
    middle of the block show in the chamber, so only the bands stand between them and the crew."""
    build, c = Machine("pattern_buffer", grade, CONDITIONS), PALETTES[grade]
    plate, steel = c.plate, c.steel
    walls, inside = side_wall(vents), ribbed(shift(steel, 34)[:3])
    skin = {"up": deck(), "down": deck(), "all": walls, "side": walls}
    back = coupling(lambda art, spot: art.lamp(14, 14, 18, 18, condition_light(build.look) or DARK_GLASS))

    def far_wall(spot):
        """Behind the motes: a rack of pattern plates in pale steel between two strips of the machine's light."""
        art = Art(spot.width, spot.height, shift(steel, 20)[:3])
        glow, middle = condition_light(build.look), art.width // 2
        for y in range(art.height):
            for x in range(middle - 3, middle + 3):
                art.rows[y][x] = shift(plate, (44, 24, 6, -60)[y % 4])
            for x in (middle - 5, middle + 3):
                if glow and (build.look != "_damaged" or kit.grain(1, y // 3, 5) < 0.3):
                    art.lamp(x, y, x + 2, y + 1, glow)
                else:
                    art.rect(x, y, x + 2, y + 1, shift(PALE_GLASS, 10))
        return art

    low, high = 3, 13 if grade == SC else 14
    slot, front = 2.75, 3.15
    recess(build, (8 - slot, low, 8 + slot, high), 10.5, slab(steel, 20, 1), inside, far_wall, skin, back)
    build.shine((8 - slot, low, 10.3), (8 + slot, high, 10.7), condition_light)
    for x in (8 - slot - 0.5, 8 + slot):
        build.box((x, low, -front), (x + 0.5, high, 0), {"north": slab(plate, 20), "all": inside, "side": inside},
                  "jamb")

    def flank(spot):
        """One side of the drum: a long pane in a steel frame."""
        art = slab(shift(plate, -6)[:3], 22, 4)(spot)
        size = art.width - 4, art.height - 4
        pane = glass(build, dark=PALE_GLASS)(Spot("north", *size, grade, 2, spot.start, spot.end))
        for y, x in itertools.product(range(size[1]), range(size[0])):
            art.rows[y + 2][x + 2] = pane.rows[y][x]
            if (x, y) in pane.lamps:
                art.lamps.add((x + 2, y + 2))
        return art

    def band(spot):
        """A steel hoop round the drum, with the class's light at the front of a strategic one."""
        art = slab(shift(plate, 30)[:3], 30, 2)(spot)
        middle = art.width // 2
        if spot.direction == "north" and grade == ST and spot.start[0] < 8 < spot.end[0]:
            art.lamp(middle - 2, 1, middle + 2, art.height - 1, c.mark)
        return art

    def around_drum(paint, out, y0, y1, name, skip):
        """A box down each flank, turned 45 degrees back from the edge of the chamber to the cabinet."""
        edge, reach = slot + 0.5 + 0.4142 * out, (front + out) * math.sqrt(2)
        for sign, angle in ((-1, 45), (1, -45)):
            pivot = 8 + sign * edge, 8, -front - out
            start, end = sorted((pivot[0], pivot[0] + sign * reach))
            build.box((start, y0, pivot[2]), (end, y1, pivot[2] + 0.6), paint, name, turn=("y", angle, pivot),
                      cull="north", skip=skip)
        return edge
    around_drum(flank, 0, low, high, "drum", ("south", "up", "down", "east", "west"))
    for y in (5, 9.75) if grade == SC else (low, 7.9, high - 1.25):
        hidden = {low: ("down",), high - 1.25: ("up",)}.get(y, ())
        edge = around_drum(band, 0.4, y, y + 1.25, "band", ("south", "east", "west", *hidden))
        build.box((8 - edge, y, -front - 0.4), (8 + edge, y + 1.25, -front), band, "band")
    if grade == SC:
        def brow(spot):
            """The brow, with the machine's condition in a lit line along it."""
            art, glow = brow_plate(grade)(spot), condition_light(build.look)
            art = Art(art.width, art.height, steel).copied(art)
            if spot.direction == "north":
                art.rect(6, 1, art.width - 6, 3, shift(c.recess, 4)).lamp(7, 1, art.width - 7, 2, glow or PALE_GLASS)
            return art
        build.box((1, high, -3.25), (15, 15, 0), brow, "brow")
        build.box((1, 1, -3.25), (15, low, 0), jaw_strip(grade), "sill plate")
        return armoured(build, grade)
    build.box((1, 1, -4), (15, low, 0), foot_plate(grade), "foot")
    build.box((1, high, -4), (15, 15, 0), slab(plate, 26, 3), "head")
    build.box((3, 16, 1), (13, 18, 15), {"up": lens_plate(build, grade), "all": slab(plate, 26, 2),
                                         "side": slab(plate, 26, 2)}, "cap")
    return armoured(build, grade, roof=False)


def foot_plate(grade):
    """A strategic foot: dark steel with the class's band let into its front."""
    c = PALETTES[grade]

    def paint(spot):
        art, t = slab(c.dark, 18, 8)(spot), spot.texels
        if spot.direction == "north":
            art.lamp(2 * t, 1, art.width - 2 * t, art.height - 1, c.mark)
            art.rect(art.width // 2 - t, 1, art.width // 2 + t, art.height - 1, c.mark_dark)
        return art
    return paint


def lens_plate(build, grade):
    """A focus plate over or under the motes: steel round a square of the machine's light."""
    def paint(spot):
        art = slab(PALETTES[grade].plate, 20)(spot)
        glow = condition_light(build.look)
        art.rect(3, 3, art.width - 3, art.height - 3, DARK_GLASS)
        return art.lamp(4, 4, art.width - 4, art.height - 4, glow) if glow else art
    return paint


def jaw_strip(grade):
    """A narrow plate in the class's colour."""
    c = PALETTES[grade]
    return slab(tint(c.mark, solid(c.steel), 0.86)[:3], 18)


def transporter_inhibitor(grade):
    """Supercapital: four field coils in two brackets on a housing that fills its back plate. Strategic: five longer
    ones, further out, in two pairs of brackets."""
    build, c = Machine("transporter_inhibitor", grade, CONDITIONS), PALETTES[grade]
    plate, steel = c.plate, c.steel
    face, out, places = (9, 6, (1.5, 5, 9, 12.5)) if grade == SC else (7, 3.5, (1.5, 4, 7, 10, 12.5))

    def mount(art, spot):
        art.grained(1.4, 3).frame(0, 0, 32, 32, shift(steel, -20)).frame(1, 1, 31, 31, shift(steel, 14))
        for x, y in itertools.product((2, 29), (2, 28)):
            bolt(art, x, y, plate)

    def housing(spot):
        art = slab(shift(steel, 8)[:3], 20, 2)(spot)
        w, h = art.width, art.height
        if spot.direction == "north":
            slots(art, 2, 6, w - 2, h - 6, c.dark, step=3)
        elif spot.direction in ("east", "west"):
            kit.class_band(art, grade, top=h // 2 + 2, x0=1, x1=w - 1, scale=1)
            slots(art, 2, 4, w - 2, h // 2 - 2, steel, step=3)
        return art

    build.box((0, 0, 14), (16, 16, 16), whole(mount), "back plate")
    build.box((1, 1, face), (15, 15, 14), housing, "housing")
    glow = glass(build, ribs=5)
    for x in places:
        build.box((x, 2, out), (x + 2, 14, out + 2), glow, "coil")
        build.shine((x, 2, out), (x + 2, 14, out + 2), condition_light)
        if grade == SC:
            for y in (1.5, 13):
                build.box((x - 0.5, y, out - 0.5), (x + 2.5, y + 1.5, out + 2.5), slab(plate, 28), "coil end")
    if grade == ST:
        for y in (1, 13):
            build.box((1, y, out - 1), (15, y + 2, out + 3), slab(plate, 28, 3), "coil head")
    for y in ((4, 10.5) if grade == SC else (5.25, 9.25)):
        build.box((1, y, out - 1 if grade == ST else out - 0.5), (15, y + 1.5, face), bracket(grade), "bracket")
    return build


def bracket(grade):
    c = PALETTES[grade]

    def paint(spot):
        art = slab(shift(c.plate, -10)[:3], 26, 3)(spot)
        w, h = art.width, art.height
        if spot.direction == "north" and w > 10:
            middle = w // 2
            spans = ((middle - 6, middle - 1), (middle + 1, middle + 6)) if grade == SC else ((middle - 5, middle + 5),)
            for x0, x1 in spans:
                art.rect(x0, 1, x1, h - 1, tint(c.mark, solid(c.steel), 0.9)[:3])
            for x in (1, w - 2):
                art.put(x, h // 2, shift(c.plate, 60))
        return art
    return paint


def holo_projector(grade):
    """Supercapital: a full-width table on four braced legs, its top twice as thick as the capital one's. Strategic: the
    same width on a solid plinth, with a projector tower at each corner."""
    build, c = Machine("holo_projector", grade, CONDITIONS), PALETTES[grade]
    plate, steel = c.plate, c.steel
    glow = glass(build)

    def top(art, spot):
        """The glass: a lattice of emitters under it, lit when the table works."""
        art.grained(1.2, 3).rect(0, 0, 32, 32, DARK_GLASS)
        light = CONDITION_GLOW[build.look]
        for y in range(32):
            for x in range(32):
                ring = max(abs(x - 15.5), abs(y - 15.5))
                if not light:
                    if x % 4 == 0 or y % 4 == 0:
                        art.rows[y][x] = shift(DARK_GLASS, 12)
                    continue
                broken = build.look == "_damaged" and kit.grain(x // 3, y // 3, 8) > 0.2
                if broken:
                    continue
                if x % 4 == 0 or y % 4 == 0:
                    art.rows[y][x] = tint(light[0], solid(DARK_GLASS), 0.42)
                if 10 <= ring < 11 or ring < 1.6:
                    art.lamp(x, y, x + 1, y + 1, light[1] if ring < 2 else light[0])
                elif x % 4 == 0 and y % 4 == 0:
                    art.lamp(x, y, x + 1, y + 1, light[0])

    def rim(spot):
        art = slab(plate, 28, 3)(spot)
        w, h = art.width, art.height
        if spot.direction in ("up", "down"):
            return art
        for y in range(h):
            if grade == SC and h // 2 - 1 <= y < h // 2 + 1:
                art.rect(6, y, w - 6, y + 1, tint(c.mark, solid(steel), 0.9)[:3])
        if grade == ST:
            art.rect(8, h // 2 - 1, w - 8, h // 2 + 1, tint(c.mark, solid(steel), 0.9)[:3])
        return art

    legs = slab(shift(steel, 12)[:3], 24, 2)
    if grade == SC:
        build.box((0.5, 0, 0.5), (15.5, 1.5, 15.5), slab(steel, 20), "foot")
        build.box((5, 1.5, 5), (11, 7, 11), class_column(grade), "pedestal")
        for x, z in itertools.product((1, 12), repeat=2):
            build.box((x, 1.5, z), (x + 3, 7, z + 3), legs, "leg")
        build.box((1.5, 7, 1.5), (14.5, 8, 14.5), glow, "light ring")
        build.box((0, 8, 0), (16, 12, 16), rim, "table")
        build.box((2, 12, 2), (14, 12.5, 14), {"up": whole(top), "all": rim, "side": rim}, "glass")
        for x, z in itertools.product((0, 13), repeat=2):
            build.box((x, 12, z), (x + 3, 14.5, z + 3), legs, "post")
            build.box((x + 0.5, 14.5, z + 0.5), (x + 2.5, 16, z + 2.5), glow, "emitter")
        build.shine((1.5, 7, 1.5), (14.5, 8, 14.5), condition_light)
        for x, z in itertools.product((0.5, 13.5), repeat=2):
            build.shine((x, 14.5, z), (x + 2, 16, z + 2), condition_light)
        return build
    build.box((1, 0.5, 1), (15, 2, 15), slab(steel, 20), "plinth")
    build.box((3, 2, 3), (13, 7, 13), class_column(grade), "pedestal")
    build.box((1, 7, 1), (15, 8, 15), glow, "light ring")
    build.box((0, 8, 0), (16, 12, 16), rim, "table")
    build.box((2.5, 12, 2.5), (13.5, 12.5, 13.5), {"up": whole(top), "all": rim, "side": rim}, "glass")
    build.shine((1, 7, 1), (15, 8, 15), condition_light)
    for x, z in itertools.product((-0.5, 12.5), repeat=2):
        build.box((x, 0, z), (x + 4, 14, z + 4), tower(grade), "tower")
        build.box((x + 0.75, 14, z + 0.75), (x + 3.25, 17, z + 3.25), glow, "emitter")
        build.box((x + 0.25, 17, z + 0.25), (x + 3.75, 18, z + 3.75), slab(plate, 30), "emitter cap")
        build.shine((x + 0.75, 14, z + 0.75), (x + 3.25, 17, z + 3.25), condition_light)
    return build


def class_column(grade):
    """A table's pedestal: vented, with the class's band across it."""
    def paint(spot):
        c = PALETTES[grade]
        art = slab(c.steel, 20, 2)(spot)
        w, h = art.width, art.height
        if spot.direction not in ("up", "down"):
            slots(art, 2, 1, w - 2, 4, c.steel, step=2)
            kit.class_band(art, grade, top=h - 6, x0=1, x1=w - 1, scale=1)
        return art
    return paint


def tower(grade):
    """A projector tower: a plated post with a lit line up it."""
    c = PALETTES[grade]

    def paint(spot):
        art = slab(c.plate, 26, 6)(spot)
        w, h = art.width, art.height
        if spot.direction not in ("up", "down"):
            art.rect(w // 2 - 1, 3, w // 2 + 1, h - 3, shift(c.recess, 4))
            art.lamp(w // 2 - 1, 5, w // 2 + 1, h - 5, c.mark)
        return art
    return paint


FAMILIES = {
    "main_engine": main_engine, "thruster": thruster, "reactor_core": reactor_core, "warp_coil": warp_coil,
    "lift_engine": lift_engine, "power_storage": power_storage, "power_conduit": power_conduit,
    "life_support_unit": life_support_unit, "gravity_generator": gravity_generator, "search_array": search_array,
    "survey_array": survey_array, "fire_control_array": fire_control_array,
    "structural_scanner": structural_scanner, "transporter_core": transporter_core, "pattern_buffer": pattern_buffer,
    "transporter_inhibitor": transporter_inhibitor, "holo_projector": holo_projector,
}


def outputs(families=None):
    """Every file this script owns, by path."""
    files = {}
    for family in families or FAMILIES:
        for grade in kit.GRADES:
            files.update(kit.family_files(family, grade, FAMILIES[family](grade).models()))
            if family == "warp_coil":
                block = kit.block_name(family, grade)
                files[kit.MODELS / f"{block}.json"] = kit.encoded({"parent": f"voidcraft:block/{block}_idle"})
    return files


class Previews(dict):
    """A sheet for each family, drawn only when `--preview` asks for them: both classes in the look their item shows."""

    def __init__(self):
        super().__init__((family, None) for family in FAMILIES)

    def items(self):
        for family in self:
            builds = [FAMILIES[family](grade) for grade in kit.GRADES]
            looks = builds[0].looks
            look = next((shown for shown in ("_active", "_ready", "_load2") if shown in looks), looks[0])
            yield family, kit.model_sheet(family, [build.in_look(look) for build in builds])


if __name__ == "__main__":
    sys.exit(kit.run(outputs(), sys.argv[1:], Previews()))
