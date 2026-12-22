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
DANGER, DANGER_HOT = kit.DANGER, kit.rgb("#FFB0A6")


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


def vents(art, spot, panel, colour):
    t = spot.texels
    x0, y0, x1, y1 = panel
    slots(art, x0 + 2 * t, y0 + t, x1 - 2 * t, y1 - t, colour, step=2 * t)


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
    @param walls the paint of the four sides that touch other blocks, `back` of the south face
    """
    x0, y0, x1, y1 = bay
    skin = {"north": floor, "south": back, "all": walls}
    build.box((0, 0, depth), (16, 16, 16), {**skin, "side": walls}, name)
    build.box((0, 0, 0), (16, y0, depth), {"north": front, "up": inner, "all": walls, "side": walls}, "sill")
    build.box((0, y1, 0), (16, 16, depth), {"north": front, "down": inner, "all": walls, "side": walls}, "lintel")
    build.box((0, y0, 0), (x0, y1, depth), {"north": front, "east": inner, "all": walls, "side": walls}, "cheek west")
    build.box((x1, y0, 0), (16, y1, depth), {"north": front, "west": inner, "all": walls, "side": walls}, "cheek east")


def octagon(build, outer, thick, start, end, paint, skip=(), centre=(8, 8), name="ring", step=0.05):
    """An eight-sided ring round the block's front axis: four upright staves and four between them, turned 45 degrees.

    `outer` is the distance from the axis to a flat. The turned staves stop `step` short of the others at both ends, so
    that where two staves cross they do not lie on one plane. `skip` leaves "inner", "front" or "back" faces out.
    """
    x, y = centre
    half = round(outer * math.tan(math.radians(22.5)) * 2) / 2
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
        long = 0 if toward in ("up", "down") else 1
        reach = outer * math.tan(math.radians(22.5)) + 0.1
        turned_low[long], turned_high[long] = (x, y)[long] - reach, (x, y)[long] + reach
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

def hot_floor(radius, colour=AMBER, pale=AMBER_HOT):
    """The far end of a throat: burning at the middle, dark steel at the rim."""
    def paint(spot):
        colours = PALETTES[spot.grade]
        art = Art(spot.width, spot.height, colours.recess)
        t = spot.texels
        # The middle of the block, wherever this face starts.
        cx, cy = (spot.end[0] - 8) * t, (spot.end[1] - 8) * t
        for y in range(art.height):
            for x in range(art.width):
                r = math.hypot(x + 0.5 - cx, y + 0.5 - cy) / t
                if r < radius * 0.62:
                    art.lamp(x, y, x + 1, y + 1, pale)
                elif r < radius:
                    art.lamp(x, y, x + 1, y + 1, colour)
                elif r < radius + 1:
                    art.rows[y][x] = tint(colour, solid(colours.dark), 0.35)
        return art
    return paint


def heat_ribs(colour, glow, heat=0.42, step=2):
    """A bell's outside: ribs round it, with the heat showing in the grooves nearest the hull."""
    def paint(spot):
        art = Art(spot.width, spot.height, colour).grained(1.4, 8)
        down = spot.direction in ("up", "down")
        length = art.height if down else art.width
        for y in range(art.height):
            for x in range(art.width):
                along = y if down else x
                front = along if spot.direction in ("west", "up") else length - 1 - along
                if front == 0:
                    art.rows[y][x] = shift(colour, 34)
                elif front % step == 0:
                    art.rows[y][x] = shift(colour, 16)
                else:
                    near = front / max(1, length - 1)
                    art.rows[y][x] = tint(glow, shift(colour, -46), 0.08 + heat * near)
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


def plug(grade):
    """The injector in the middle of a throat."""
    c = PALETTES[grade]
    return {"north": lamp(AMBER, AMBER_HOT), "all": slab(c.steel, 20), "side": slab(c.steel, 20)}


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


def cage_rail(grade):
    """A strategic corner rail: steel with the class's lit line let into its broad face."""
    c = PALETTES[grade]

    def paint(spot):
        t = spot.texels
        art = slab(c.plate, 20, 6)(spot)
        w, h = art.width, art.height
        if spot.direction not in ("up", "down") and w >= 2 * t and h >= 8 * t:
            middle = w // 2 if w // t > 2 else (w // 2 if _left(spot) >= 8 else w // 2 - t)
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
    walls, face, bore = class_wall(vents), slab(steel, 18, 1), channels(shift(c.dark, 12)[:3])
    back = coupling(lambda art, spot: art.lamp(7, 7, 9, 9, AMBER))
    hot = heat_ribs(shift(plate, -34)[:3], AMBER, 0.4)
    if grade == SC:
        recess(build, (4, 4, 12, 12), 4, face, bore, hot_floor(3.2), walls, back)
        build.shine((4, 4, 4), (12, 12, 5), AMBER)
        build.box((7, 7, 1), (9, 9, 4), plug(grade), "injector")
        octagon(build, 5, 1, -2, 0, {"front": bore, "outer": hot, "inner": bore}, skip=("front",), name="collar")
        octagon(build, 6, 2, -4, -2, {"front": lip(grade), "outer": heat_ribs(plate, AMBER, 0.2), "inner": bore,
                                      "back": slab(steel, 8)}, name="bell")
        build.box((1, 13, -2), (15, 15, 0), brow_plate(grade), "brow")
        build.box((1, 1, -2), (15, 3, 0), kit.capped(plate, steel, c.mark), "belt")
        for x in (1, 12):
            build.box((x, 4, -2), (x + 3, 6, 0), slab(tint(c.mark, solid(steel), 0.8)[:3], 14), "belt end")
        return build
    recess(build, (3, 3, 13, 13), 5, face, bore, hot_floor(4), walls, back)
    build.shine((3, 3, 5), (13, 13, 6), AMBER)
    build.box((7, 7, -1), (9, 9, 5), plug(grade), "injector")
    octagon(build, 6, 2, -3, 0, {"front": lit_ring(grade), "outer": hot, "inner": bore}, name="collar")
    octagon(build, 7, 2, -6, -3, {"front": lip(grade), "outer": heat_ribs(plate, AMBER, 0.2), "inner": bore,
                                  "back": slab(steel, 8)}, name="bell")
    for x in (1, 13.5):
        build.box((x, 1, -2.5), (x + 1.5, 15, 0), cage_rail(grade), "rail")
    for y in (1, 13.5):
        build.box((2.5, y, -1.5), (13.5, y + 1.5, 0), rod(COOLANT, False, (0, 10), c.dark), "coolant pipe")
    return build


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
    them. Supercapital: short thick petals. Strategic: longer ones that open wider, a second collar, and a cross vane
    that holds the flame."""
    build, c = Machine("thruster", grade), PALETTES[grade]
    plate, steel = c.plate, c.steel
    bore = channels(shift(c.dark, 12)[:3])
    back = coupling(lambda art, spot: art.lamp(7, 7, 9, 9, AMBER))
    heat = hot_floor(2.6 if grade == SC else 3.2)

    def front(art, spot):
        art.grained(1.4, 1)
        art.frame(0, 0, 16, 16, shift(steel, -20)).rect(1, 1, 15, 2, shift(steel, 18))
        for x, y in itertools.product((1, 14), (1, 13)):
            bolt(art, x, y, shift(steel, 10)[:3])
        hot = heat(Spot("north", 16, 16, grade, 1, (0, 0, 0), (16, 16, 16)))
        inner = 5 if grade == SC else 4
        for y in range(inner, 16 - inner):
            for x in range(inner, 16 - inner):
                art.rows[y][x] = hot.rows[y][x]
        art.lamps |= {(x, y) for x, y in hot.lamps if inner <= x < 16 - inner and inner <= y < 16 - inner}

    build.box((0, 0, 0), (16, 16, 16), {"north": whole(front), "south": back, "all": class_wall(vents),
                                        "side": class_wall(vents)}, "body")
    build.shine((5, 5, 0), (11, 11, 1), AMBER)

    def ram(spot):
        """A gimbal ram: a steel sleeve at the hull and the bright rod it drives."""
        art = slab(shift(steel, 10)[:3], 22, 2)(spot)
        if spot.direction == "north":
            return art.lamp(1, 1, 2, 2, c.trim)
        return art
    petal = {"front": lip(grade), "inner": bore, "edge": slab(shift(plate, -20)[:3], 14),
             "outer": heat_ribs(plate, AMBER, 0.25)}
    collar = {"front": slab(shift(plate, -30)[:3], 26), "outer": slab(shift(plate, -30)[:3], 20), "inner": bore}
    reach = 2.5 if grade == SC else 4
    for x, y in itertools.product((1, 12), repeat=2):
        build.box((x, y, -reach), (x + 3, y + 3, 0), ram, "ram")
    if grade == SC:
        frame(build, 5, 1.5, -1.5, 0, collar, name="collar")
        petals(build, 3.6, 2, 4.6, -0.25, 3.1, petal)
        return build
    frame(build, 6, 2, -1.5, 0, collar, name="collar")
    frame(build, 5, 1, -3, -1.5, {**collar, "outer": heat_ribs(shift(plate, -40)[:3], AMBER, 0.5)}, name="inner collar")
    petals(build, 4.1, 1, 5.4, -2, 3.9, petal)
    vane = {"north": slab(shift(plate, 4)[:3], 26), "all": bore, "side": bore}
    for angle, front_at in ((45, -3.4), (-45, -3.3)):
        build.box((2.4, 7.4, front_at), (13.6, 8.6, front_at + 1.4), vane, "vane", skip=("south", "east", "west"),
                  cull="north", turn=("z", angle, (8, 8, 8)))
    return build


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
    """Supercapital: three thick turned vanes between two heavy cheeks. Strategic: a second layer behind them, of upright
    blades that run hot, in a cage. The fire lies just inside the face, so it shows between the vanes from every side
    and lights them from behind."""
    build, c = Machine("lift_engine", grade), PALETTES[grade]
    plate, steel, bore = c.plate, c.steel, slab(c.dark, 8)
    walls, face = class_wall(vents), slab(steel, 18, 1, bolted=True)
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

    fireside = slab(tint(AMBER, solid(shift(plate, -30)), 0.45)[:3], 10)
    vane = {"north": slab(plate, 26), "up": slab(shift(plate, 8)[:3], 10), "south": fireside, "down": fireside,
            "all": slab(shift(plate, -30)[:3], 10), "side": slab(plate, 26)}

    def hot(spot):
        """A blade that stands in the fire: hottest at the middle of its length."""
        art = Art(spot.width, spot.height, AMBER)
        for y in range(art.height):
            edge = min(y, art.height - 1 - y)
            art.lamp(0, y, art.width, y + 1, AMBER_HOT if edge >= 4 else AMBER if edge >= 1 else kit.rgb("#B87A10"))
        return art

    recess(build, (3, 3, 13, 13), 1, face, bore, glow, walls, back)
    build.shine((3, 3, 1), (13, 13, 2), AMBER)
    if grade == SC:
        for x in (1, 12):
            build.box((x, 1, -4), (x + 3, 15, 0), cheek(grade), "cheek")
        build.box((4, 13, -2), (12, 15, 0), slab(plate, 18), "brow")
        build.box((4, 1, -2), (12, 3, 0), slab(tint(c.mark, solid(steel), 0.86)[:3], 14), "belt")
        for y in (4.4, 7.5, 10.6):
            build.box((4, y, -2.75), (12, y + 1, -1.25), vane, "vane", skip=("east", "west"), cull="north",
                      turn=("x", -22.5, (8, y + 0.5, -2)))
        return build
    for x in (1, 13):
        build.box((x, 1, -5), (x + 2, 15, 0), cage_rail(grade), "rail")
    for y in (1, 13):
        build.box((3, y, -4), (13, y + 2, 0), slab(steel, 20), "crossbar")
    for x in (4.5, 7.5, 10.5):
        build.box((x, 3, -1.75), (x + 1, 13, -0.25), hot, "hot blade", skip=("up", "down", "south"), cull="north",
                  turn=("y", 22.5, (x + 0.5, 8, -1)))
    for y in (4, 7.5, 11):
        build.box((3, y, -3.5), (13, y + 1, -2), vane, "outer vane", skip=("east", "west"), cull="north",
                  turn=("x", -22.5, (8, y + 0.5, -2.75)))
    return build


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
    Strategic: a full-height column of fire on every wall, clamped twice, inside a cage of rails, and a deeper plug."""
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

    def dark_bay(art, spot):
        for x in (5, 10):
            for y in range(2, 14):
                art.rows[y][x] = shift(c.recess, 4)
    build.box((0, 0, 0), (16, 16, 16), {"side": backing(dark_bay), "all": deck(lid)}, "body")

    def column(spot):
        art = Art(spot.width, spot.height, AMBER)
        if spot.direction in ("up", "down"):
            return art.lamp(0, 0, art.width, art.height, AMBER)
        art.lamp(0, 0, art.width, art.height, AMBER)
        if art.width >= 4:
            art.lamp(1, 0, art.width - 1, art.height, AMBER_HOT)
            for y in range(art.height):
                if (y + int(spot.end[1])) % 3 == 0:
                    art.lamp(0, y, art.width, y + 1, kit.rgb("#D08A10"))
        return art
    build.shine((6, 6, -1), (10, 15, 0), AMBER, around=True)
    kit.around(build, (6, 6, -1), (10, 15, 0), column, "column")
    for x in (1, 12):
        kit.around(build, (x, 6, -1), (x + 3, 15, 0), cage_rail(grade), "rail")
    kit.around(build, (1, 1, -2), (15, 6, 0), tie_belt(grade), "belt")
    kit.around(build, (4, 9, -2), (12, 11, 0), slab(plate, 24), "clamp")
    build.box((2, 16, 2), (14, 17, 14), whole(_lid_ring(grade)), "lid")
    build.box((5, 17, 5), (11, 18, 11), {"up": lamp(AMBER, AMBER_HOT, c.dark), "all": slab(plate, 24),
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
    """Supercapital: an 8-pixel trunk with a clamped collar on each arm. Strategic: the same trunk, so the two join,
    in heavy flanges, with a hub where the arms meet. The current shows in the trunk's slots, wider with each load."""
    build, c = Machine("power_conduit", grade, ("", "_load1", "_load2", "_load3")), PALETTES[grade]
    plate, steel = c.plate, c.steel
    loads = {"": 0, "_load1": 1, "_load2": 2, "_load3": 3}
    dim, edge = tint(AMBER, solid(c.recess), 0.5)[:3], shift(AMBER, -50)[:3]

    def current(art, x0, y0, x1, y1, across):
        """A slot along an arm: its lit width is its load."""
        load = loads[build.look]
        wide = (y1 - y0) if across else (x1 - x0)
        middle = (wide - 1) / 2
        for y in range(y0, y1):
            for x in range(x0, x1):
                away = abs((y - y0 if across else x - x0) - middle)
                if away <= load + 0.1 or load == 0 and away < 1:
                    if load == 0:
                        art.rows[y][x] = solid(dim)
                    else:
                        hot = away < 1 and load >= 2 or load == 3 and away < 2
                        art.lamp(x, y, x + 1, y + 1, AMBER_HOT if hot else AMBER if away < load else edge)
                else:
                    art.rows[y][x] = shift(c.recess, 4)

    def trunk(spot):
        art = slab(shift(steel, 8)[:3], 16, 4)(spot)
        w, h = art.width, art.height
        if w == h:
            art.frame(0, 0, w, h, shift(plate, 12)).frame(1, 1, w - 1, h - 1, shift(steel, -20))
            current(art, 2, 2, w - 2, h - 2, True)
            return art
        if w > h:
            current(art, 0, 1, w, h - 1, True)
        else:
            current(art, 1, 0, w - 1, h, False)
        return art

    collar = slab(plate, 22, 2)

    def flange(spot):
        art = collar(spot)
        w, h = art.width, art.height
        if w > 8 and h > 8:
            for a, b in itertools.product((1, w - 2), (1, h - 3)):
                bolt(art, a, b, plate)
        elif max(w, h) > 8:
            mark = tint(c.mark, solid(steel), 0.9)
            mid = max(w, h) // 2
            for i in ((mid - 3, mid - 2, mid + 1, mid + 2) if grade == SC else range(mid - 2, mid + 2)):
                for j in range(min(w, h)):
                    x, y = (i, j) if w > h else (j, i)
                    art.rows[y][x] = mark if grade == SC or i not in (mid - 1, mid) else solid(c.core)
        return art

    for start, end in (((0, 4, 4), (16, 12, 12)), ((4, 0, 4), (12, 16, 12)), ((4, 4, 0), (12, 12, 16))):
        build.box(start, end, trunk, "trunk")
    size, (near, far) = (3, (0.5, 2)) if grade == SC else (2, (0.25, 1.75))
    for axis, low in itertools.product(range(3), (near, 16 - far)):
        start, end = [size] * 3, [16 - size] * 3
        start[axis], end[axis] = low, low + far - near
        build.box(start, end, flange, "collar")
    if grade == ST:
        build.box((3, 3, 3), (13, 13, 13), slab(shift(steel, 10)[:3], 26, 3), "hub")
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
        kit.around(build, (3, y, -1), (13, y + 2.5, 0), tank(air, (2, 7), plate), "tank")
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
    """Supercapital: one bar antenna in a trough on a yoke. Strategic: two crossed bars, a feed horn in their middle,
    and four corner posts."""
    build, c = Machine("search_array", grade), PALETTES[grade]
    plate, steel = c.plate, c.steel
    walls = class_wall(hatch)

    def front(art, spot):
        art.grained(1.4, 1).frame(0, 0, 16, 16, shift(steel, -20)).rect(1, 1, 15, 2, shift(steel, 18))
        inlay(art, 2, 2, 14, 14, shift(c.dark, 6)[:3])
        for y in range(3, 13, 3):
            art.rect(3, y, 13, y + 1, shift(c.dark, 26))

    back = coupling(lambda art, spot: art.lamp(7, 7, 9, 9, c.mark))
    build.box((0, 0, 0), (16, 16, 16), {"north": whole(front), "south": back, "all": walls, "side": walls}, "body")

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
        return build

    def post(spot):
        art = slab(steel, 26, 2)(spot)
        if spot.direction == "north":
            art.lamp(1, 1, 2, 2, c.mark)
        return art

    def horn(spot):
        art = slab(plate, 36)(spot)
        return art.lamp(1, 1, 3, 3, c.core)
    for x, y in itertools.product((1, 12), repeat=2):
        build.box((x, y, -3), (x + 3, y + 3, 0), post, "corner post")
    build.box((6, 6, -6), (10, 10, -4), {"north": horn, "all": dish, "side": dish}, "feed horn")
    build.box((1, 6, -4), (15, 10, 0), {"north": _bar(grade), "all": dish, "side": dish}, "bar across")
    build.box((6, 1, -4), (10, 15, 0), {"north": _bar(grade), "all": dish, "side": dish}, "bar upright")
    return build


def _bar(grade):
    c = PALETTES[grade]

    def paint(spot):
        art = slab(c.plate, 24, 2)(spot)
        flat = art.width >= art.height
        long = max(art.width, art.height)
        for i in range(1, long - 1):
            for j in (1, 2):
                x, y = (i, j) if flat else (j, i)
                if min(i, long - 1 - i) == 3:
                    art.rows[y][x] = shift(c.recess, 8)
                else:
                    art.lamp(x, y, x + 1, y + 1, c.core if j == 1 else c.mark)
        return art
    return paint


def lens(grade, radius):
    """A sensor's glass: a dark ring, the class's light, and a glint high on one side."""
    c = PALETTES[grade]

    def paint(spot):
        art = Art(spot.width, spot.height, shift(c.recess, 4)[:3])
        cx, cy = art.width / 2, art.height / 2
        for y in range(art.height):
            for x in range(art.width):
                r = math.hypot(x + 0.5 - cx, y + 0.5 - cy)
                if r < radius * 0.45:
                    art.lamp(x, y, x + 1, y + 1, c.core)
                elif r < radius:
                    art.lamp(x, y, x + 1, y + 1, tint(c.mark, solid(c.mark_dark), 0.35 + 0.5 * (1 - r / radius))[:3])
        art.lamp(int(cx - radius * 0.5), int(cy - radius * 0.6), int(cx - radius * 0.5) + 1,
                 int(cy - radius * 0.6) + 1, (255, 255, 255))
        return art
    return paint


def survey_array(grade):
    """Supercapital: one great lens in an eight-sided hood, with two finders under it. Strategic: three hooded lenses
    round a finder."""
    build, c = Machine("survey_array", grade), PALETTES[grade]
    plate, steel, bore = c.plate, c.steel, channels(shift(c.dark, 12)[:3])
    walls = class_wall(hatch)
    back = coupling(lambda art, spot: art.lamp(7, 7, 9, 9, c.mark))

    def glint(spot):
        """A finder's window."""
        art = slab(c.dark, 12)(spot)
        art.lamp(1, 1, art.width - 1, art.height - 1, c.mark)
        return art.lamp(1, 1, 2, 2, c.core)
    finder = {"north": glint, "all": slab(plate, 22), "side": slab(plate, 22)}
    if grade == SC:
        recess(build, (4, 5, 12, 13), 3, slab(steel, 18, 1), bore, lens(grade, 3.6), walls, back)
        build.shine((5, 6, 3), (11, 12, 4), c.mark)
        hood = {"front": lip(grade), "outer": slab(plate, 20), "inner": bore}
        octagon(build, 5, 1, -4, 0, hood, centre=(8, 9), name="hood")
        for x in (1.5, 10.5):
            build.box((x, 1, -3), (x + 4, 4, 0), finder, "finder")
        return build

    def front(art, spot):
        art.grained(1.4, 1).frame(0, 0, 16, 16, shift(steel, -20)).rect(1, 1, 15, 2, shift(steel, 18))
        for cx, cy in ((5, 5), (11, 5), (8, 12)):
            art.lamp(cx - 2, cy - 2, cx + 2, cy + 2, tint(c.mark, solid(c.mark_dark), 0.6)[:3])
            art.lamp(cx - 1, cy - 1, cx + 1, cy + 1, c.mark).lamp(cx - 1, cy - 1, cx, cy, c.core)
    build.box((0, 0, 0), (16, 16, 16), {"north": whole(front), "south": back, "all": walls, "side": walls}, "body")
    hood = {"front": slab(plate, 34), "outer": slab(plate, 20), "inner": bore}
    for x in (1, 12):
        build.box((x, 1, -3), (x + 3, 7, 0), finder, "finder")
    for centre, reach in (((5, 11), 5), ((11, 11), 5), ((8, 4), 6)):
        frame(build, 3, 1, -reach, 0, hood, centre=centre, name="hood")
        build.shine((centre[0] - 2, centre[1] - 2, 0), (centre[0] + 2, centre[1] + 2, 1), c.mark)
    return build


# --------------------------------------------------------------------------------------- the transporter's machines

CONDITIONS = ("", "_active", "_damaged")
# The glass of each condition, as `render-transporter-blocks.py` paints it on the smaller machines.
CONDITION_GLOW = {"": None, "_active": ((56, 225, 255), (190, 246, 255)), "_damaged": ((255, 77, 94), (255, 170, 160))}
DARK_GLASS = 24, 32, 40


def glass(build, inset=1, ribs=0, upright=True):
    """A transporter's glass: dark offline, cyan at work, red and broken when damaged. `ribs` darkens every nth row."""
    def paint(spot):
        art = Art(spot.width, spot.height, DARK_GLASS)
        glow = CONDITION_GLOW[build.look]
        w, h = art.width, art.height
        for y in range(h):
            for x in range(w):
                along = y if upright else x
                across = (x if upright else y) / max(1, (w if upright else h) - 1)
                if not glow:
                    art.rows[y][x] = shift(DARK_GLASS, 34 if 0.15 < across < 0.35 else 6)
                    continue
                if ribs and along % ribs == 0:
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


def transporter_core(grade):
    """Supercapital: the matter column between two stacks of coils that stand out of the cabinet. Strategic: four
    stacks, two before and one on each side, under a heavy head. Nothing stands before the column itself, where
    `TransporterEquipmentRenderer` draws its moving light."""
    build, c = Machine("transporter_core", grade, CONDITIONS), PALETTES[grade]
    plate, steel, bore = c.plate, c.steel, slab(shift(c.dark, 8)[:3], 12)
    walls, face = class_wall(vents), slab(steel, 20, 1)
    back = coupling(lambda art, spot: art.lamp(14, 14, 18, 18, condition_light(build.look) or DARK_GLASS))
    recess(build, (4, 2, 12, 14), 8, face, bore, slab(shift(c.dark, -4)[:3], 6), walls, back)
    build.box((6, 2, 3), (10, 14, 7), glass(build, ribs=4), "column")
    build.shine((6, 2, 3), (10, 14, 7), condition_light)
    coil, core = coil_turn(build, grade), slab(c.dark, 14)
    reach, rows = (3, (2, 5, 8, 11)) if grade == SC else (4, (2, 5.5, 9))
    for x in (0.5, 12.5):
        build.box((x + 0.5, 1, 0.5 - reach), (x + 2.5, 15 if grade == SC else 14, 0), core, "stack core")
        for y in rows:
            build.box((x, y, -reach), (x + 3, y + 2, 0), coil, "coil")
    if grade == ST:
        build.box((1, 14, -4), (15, 15.5, 0), slab(plate, 26, 3), "head")
        for y in (1.5, 5.5, 9.5):
            kit.sided(build, (16, y, 4), (18, y + 2.5, 12), coil, "side coil")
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


def canister(build, grade, straps=2):
    """An upright pattern tank: steel ends and straps round a long glass that shows the machine's condition."""
    c = PALETTES[grade]

    def paint(spot):
        w, h, t = spot.width, spot.height, spot.texels
        if spot.direction in ("up", "down"):
            return slab(c.plate, 22)(spot)
        upright = h >= w
        art = rod(shift(c.steel, 20)[:3], upright)(spot)
        pane = glass(build, upright=upright)(spot)
        long, wide = max(w, h), min(w, h)
        step = (long - 2 * t) / (straps + 1)
        for i, j in itertools.product(range(long), range(wide)):
            x, y = (j, i) if upright else (i, j)
            cap = i < 2 * t or i >= long - 2 * t
            strap = any(abs(i + 0.5 - t - step * n) < t / 2 + 0.1 for n in range(1, straps + 1))
            if cap or strap:
                art.rows[y][x] = shift(c.plate, 24 - 40 * j // wide)
            elif 1 <= j < wide - 1:
                art.rows[y][x] = pane.rows[y][x]
                if (x, y) in pane.lamps:
                    art.lamps.add((x, y))
        return art
    return paint


def pattern_buffer(grade):
    """Supercapital: a closed cabinet with one tall window between two pattern tanks. Strategic: a third tank across
    its head, and a lit ring round the window. The motes `TransporterEquipmentRenderer` floats in the middle of the
    block show through the window, so nothing stands between them and the glass."""
    build, c = Machine("pattern_buffer", grade, CONDITIONS), PALETTES[grade]
    plate, steel = c.plate, c.steel
    walls, face, bore = class_wall(vents), slab(steel, 20, 1), slab(shift(c.dark, 8)[:3], 12)
    back = coupling(lambda art, spot: art.lamp(14, 14, 18, 18, condition_light(build.look) or DARK_GLASS))

    def far_wall(spot):
        """Behind the motes: two strips of the machine's light on a dark board."""
        art = slab(shift(c.dark, -4)[:3], 10)(spot)
        glow = condition_light(build.look)
        for x in (2, art.width - 4):
            for y in range(2, art.height - 2):
                if glow and (build.look != "_damaged" or kit.grain(1, y // 3, 5) < 0.3):
                    art.lamp(x, y, x + 2, y + 1, glow)
                else:
                    art.rect(x, y, x + 2, y + 1, DARK_GLASS)
        for y in range(4, art.height - 2, 6):
            art.rect(5, y, art.width - 5, y + 1, shift(c.dark, 20))
        return art

    recess(build, (4, 2, 12, 14) if grade == SC else (3, 1.5, 13, 14), 12, face, bore, far_wall, walls, back)
    build.box((6, 3, 10.5), (10, 13, 12), glass(build, ribs=6), "guide column")
    build.shine((6, 3, 10.5), (10, 13, 12), condition_light)
    for y in (2, 13):
        build.box((5, y, 4), (11, y + 1, 12), {"up": lens_plate(build, grade), "down": lens_plate(build, grade),
                                               "all": slab(plate, 20), "side": slab(plate, 20)}, "focus plate")
    if grade == SC:
        for x in (0.5, 12.5):
            build.box((x, 1, -3), (x + 3, 15, 0), canister(build, grade), "tank")
        build.box((3.5, 14, -1.5), (12.5, 15.5, 0), slab(plate, 24, 3), "brow")
        build.box((3.5, 0.5, -1.5), (12.5, 2, 0), jaw_strip(grade), "sill plate")
        return build
    for x in (0.5, 12.5):
        build.box((x, 1, -4), (x + 3, 12.5, 0), canister(build, grade), "tank")
    build.box((0.5, 12.5, -4), (15.5, 15.5, 0), canister(build, grade, 3), "head tank")
    ring = glass(build)
    build.box((3.5, 1, -1), (12.5, 2, 0), {"north": ring, "all": slab(plate, 20), "side": slab(plate, 20)}, "ring")
    for x in (3.5, 11.5):
        build.box((x, 2, -1), (x + 1, 12.5, 0), {"north": ring, "all": slab(plate, 20), "side": slab(plate, 20)},
                  "ring")
    return build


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
    "survey_array": survey_array, "transporter_core": transporter_core, "pattern_buffer": pattern_buffer,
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
