#!/usr/bin/env python3
"""Draws the supercapital and strategic weapon and defence parts: models, textures, blockstates and item models.

Deterministic and dependency-free (standard library only), like the other render-*.py scripts:

    python3 scripts/render-five-class-weapons.py                 # writes every file it owns, byte for byte the same
    python3 scripts/render-five-class-weapons.py --check         # changes nothing; fails when a file differs
    python3 scripts/render-five-class-weapons.py --preview DIR   # pictures of every model, and nothing else

The look is docs/design/five-class-model-look.md; the boxes, class marks and checks come from five_class_models.py.
What this script adds to them is light. Minecraft cannot light a part that stands out of its block smoothly, so a
`Part` paints it in: a surface gets darker where another box meets it, and a lamp colours what is round it. A pixel's
colour is worked out from where it is on the model (a `Spot`), so a ring or a stripe runs true over several boxes.
"""

import itertools
import math
import sys
from collections import namedtuple
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import five_class_models as kit  # noqa: E402

SUPER, STRAT = kit.SUPERCAPITAL, kit.STRATEGIC
SC, ST = kit.PALETTES[SUPER], kit.PALETTES[STRAT]

# One pixel to paint: where its middle is on the model, which side of its box it is on, and its place on that face.
Spot = namedtuple("Spot", "x y z side u v w h")

# Where a surface looks for something close enough to shade it: steps along its two edges and out from it, in pixels.
SHADOW = [(a * r, b * r, out) for r, out in ((1.0, 0.7), (2.4, 1.6)) for a in (-1, 0, 1) for b in (-1, 0, 1) if a or b]
SHADOW_DEPTH = 0.78
GLOW_REACH = 5.0
SETBACK = 0.0625
WALLS = ("north", "east", "south", "west")


class Part(kit.Model):
    """A model whose boxes may be painted by a function of a `Spot`, with its contact shadows and lamp light baked in."""

    def __init__(self, name, grade, **options):
        super().__init__(name, grade, **options)
        self.lamps = []
        self.shared = set()
        self.wall = None

    def take(self, casing, without=()):
        """Takes over a shared casing's boxes, whose paints know their face but not their place on the model."""
        for box in casing.boxes:
            if box["name"] not in without:
                self.boxes.append(box)
                self.shared.update(box["paint"].values() if isinstance(box["paint"], dict) else [box["paint"]])
        return self

    def box(self, start, end, paint, name="", skip=(), cull=None, turn=None):
        """Adds a box. A face that would lie in the plane of an earlier box's face is set a hair behind it, so that
        parts may run through each other without flickering; a face that rests on an earlier box is hidden, and stays."""
        ends = [list(start), list(end)]
        straight = [box for box in self.boxes if not box["turn"]]
        for direction in kit.DIRECTIONS if not turn else ():
            axis, far = kit.AXIS[direction], direction in kit.POSITIVE
            others = [a for a in range(3) if a != axis]
            near_side, far_side = ("start", "end") if far else ("end", "start")
            if any(box[near_side][axis] == ends[far][axis] and all(
                    box["start"][a] <= ends[0][a] and ends[1][a] <= box["end"][a] for a in others) for box in straight):
                continue
            while any(box[far_side][axis] == ends[far][axis] and self._meet(box, ends, axis, straight) for box in straight):
                ends[far][axis] += -SETBACK if far else SETBACK
        return super().box(tuple(ends[0]), tuple(ends[1]), paint, name, skip, cull, turn)

    @staticmethod
    def _meet(box, ends, axis, others):
        """Whether two boxes that share a plane overlap anywhere that no third box hides."""
        low = [max(a, b) for a, b in zip(box["start"], ends[0])]
        high = [min(a, b) for a, b in zip(box["end"], ends[1])]
        plane = [axis != a for a in range(3)]
        return all(a < b for a, b in zip(low, high)) and not any(
            all(c <= a and b <= d if flat else c < ends[0][axis] and ends[1][axis] < d
                for a, b, c, d, flat in zip(low, high, other["start"], other["end"], plane))
            for other in others if other is not box)

    def lamp(self, start, end, colour, core=None, name="lamp", paint=None, reach=GLOW_REACH, **options):
        """Adds a box that gives light: it is drawn at full brightness from every side and colours what is within
        `reach` of it."""
        self.box(start, end, paint or lit(colour, core or colour), name, **options)
        self.lamps.append((self.boxes[-1], colour, reach))
        return self

    def around(self, start, end, paint, name="", angle=0, middle=(8, 8), glow=None, skip=(), reach=GLOW_REACH):
        """Adds the same box to all four walls. It is written for the north wall, and so is its paint, which is told
        where on that wall it is. `angle` turns the box in the plane of the wall round `middle`; such a box hides
        nothing, so the faces nobody sees are left out with `skip`."""
        for wall in range(4):
            turn = None
            if angle:
                origin = self._round((*middle, 0), wall)
                turn = ("x" if wall % 2 else "z", angle if wall in (0, 3) else -angle, origin)
            one, two = self._round(start, wall), self._round(end, wall)
            (self.lamp if glow else self.box)(
                tuple(map(min, one, two)), tuple(map(max, one, two)), *((glow,) if glow else ()),
                paint=self._from_north(paint, wall), name=name, turn=turn, cull=WALLS[wall] if turn else None,
                **({"reach": reach} if glow else {}), skip=[WALLS[(WALLS.index(side) + wall) % 4] if side in WALLS else side for side in skip])
        return self

    def prism(self, reach, depth, y0, y1, paint, name, glow=None, skip=("up", "down")):
        """Adds an upright square bar to each wall, turned so that one of its edges points out: two long facets that meet
        in a ridge `reach` in front of its middle, which stands `depth` behind the wall. `paint` is told, in place of
        `s.x`, how far a pixel is from the ridge along its facet, below nothing on the facet that faces west."""
        half = reach / math.sqrt(2)
        for wall in range(4):
            (x, _, z), turn = self._round((8, 0, depth), wall), ("y", 45, self._round((8, 0, depth), wall))
            front = [side for side in WALLS
                     if sum(a * b for a, b in zip(kit._turned(kit.NORMALS[side], "y", 45, (0, 0, 0)),
                                                  kit.NORMALS[WALLS[wall]])) > 0]
            (self.lamp if glow else self.box)(
                (x - half, y0, z - half), (x + half, y1, z + half), *((glow,) if glow else ()),
                paint=self._from_ridge(paint, wall, turn), name=name, turn=turn, cull=WALLS[wall],
                skip=(*skip, *(side for side in WALLS if side not in front)))
        return self

    @classmethod
    def _from_ridge(cls, paint, wall, turn):
        def painted(s):
            x, _, _ = cls._round(kit._turned((s.x, s.y, s.z), *turn), (4 - wall) % 4)
            return paint(s._replace(x=(x - 8) * math.sqrt(2)))
        return painted

    def ledges(self, side, start, end, paint, name):
        """The `side` face of a strip along all four walls, and nothing else of it. A shelf that runs round the block is
        one face to the box it belongs to, and one face that four neighbours can see is never culled: four strips are."""
        for wall in range(4):
            one, two = self._round(start, wall), self._round(end, wall)
            super().box(tuple(map(min, one, two)), tuple(map(max, one, two)), paint, name,
                        skip=[other for other in kit.DIRECTIONS if other != side], cull=WALLS[wall])
        return self

    @staticmethod
    def _round(point, wall):
        x, y, z = point
        for _ in range(wall):
            x, z = 16 - z, x
        return x, y, z

    @classmethod
    def _from_north(cls, paint, wall):
        def painted(s):
            x, y, z = cls._round((s.x, s.y, s.z), (4 - wall) % 4)
            side = WALLS[(WALLS.index(s.side) - wall) % 4] if s.side in WALLS else s.side
            return paint(s._replace(x=x, y=y, z=z, side=side))
        return painted

    def count(self, part):
        """How many of a working part it has: parts are named `barrel 1`, `barrel 2`, however many boxes each takes."""
        names = {box["name"].rpartition(" ") for box in self.boxes}
        return len([number for name, _, number in names if name == part and number.isdigit()])

    def painted(self, index, direction):
        return self._painted(self.boxes[index], direction)

    def _painted(self, box, direction):
        paint = box["paint"]
        if isinstance(paint, dict):
            paint = paint.get(direction) or paint.get("side" if kit.AXIS[direction] != 1 else None) or paint["all"]
        top_left, bottom_left, _, top_right = kit._corners(box["start"], box["end"], direction)
        real = kit.face_size(box["start"], box["end"], direction)
        w, h = (math.ceil(v) for v in real)
        given = paint(kit.Face(direction, w, h, self.grade, 1)).rows if paint in self.shared else None
        turn = box["turn"]

        def world(point, origin=None):
            return kit._turned(point, turn[0], turn[1], origin or turn[2]) if turn else point

        across = [(b - a) / real[0] for a, b in zip(top_left, top_right)]
        down = [(b - a) / real[1] for a, b in zip(top_left, bottom_left)]
        normal, across_, down_ = (world(v, (0, 0, 0)) for v in (kit.NORMALS[direction], across, down))
        shaded = not any(box is lamp for lamp, _, _ in self.lamps)
        near = [other for other in self.boxes if other is not box and self._close(box, other)] if shaded else []
        # The class band says which class this is, so no lamp may tint it.
        lamps = self.lamps if shaded and box["name"] != "belt" else []
        rows = []
        for v, u in itertools.product(range(h), range(w)):
            fu, fv = min(u + 0.5, real[0] - 0.01), min(v + 0.5, real[1] - 0.01)
            local = tuple(c + fu * a + fv * d for c, a, d in zip(top_left, across, down))
            spot = Spot(*local, direction, u, v, w, h)
            colour = paint(spot) if given is None else self.wall and self.wall(spot) or given[v][u]
            if shaded:
                colour = self._lighted(colour, world(local), normal, across_, down_, near, lamps)
            if u == 0:
                rows.append([])
            rows[-1].append(kit.shift(colour, 0))
        return tuple(tuple(row) for row in rows)

    @staticmethod
    def _close(box, other):
        reach = 4 if not (box["turn"] or other["turn"]) else 24
        return all(a < d + reach and c < b + reach for a, b, c, d in
                   zip(box["start"], box["end"], other["start"], other["end"]))

    @staticmethod
    def _inside(box, point):
        if box["turn"]:
            point = kit._turned(point, box["turn"][0], -box["turn"][1], box["turn"][2])
        return all(a < p < b for a, p, b in zip(box["start"], point, box["end"]))

    def _lighted(self, colour, point, normal, across, down, near, lamps):
        hidden = 0
        for a, b, out in SHADOW:
            probe = tuple(p + a * i + b * j + out * n for p, i, j, n in zip(point, across, down, normal))
            hidden += any(self._inside(box, probe) for box in near)
        light = 1 - SHADOW_DEPTH * round(hidden / len(SHADOW) * 8) / 8
        colour = [c * light for c in colour[:3]]
        for lamp, glow, reach in lamps:
            local = kit._turned(point, lamp["turn"][0], -lamp["turn"][1], lamp["turn"][2]) if lamp["turn"] else point
            gap = math.dist(local, [min(max(p, a), b) for p, a, b in zip(local, lamp["start"], lamp["end"])])
            middle = [(a + b) / 2 for a, b in zip(lamp["start"], lamp["end"])]
            if lamp["turn"]:
                middle = kit._turned(middle, *lamp["turn"])
            away = [m - p for m, p in zip(middle, point)]
            facing = sum(a * n for a, n in zip(away, normal)) / (math.hypot(*away) or 1)
            if gap < reach and facing > 0:
                strength = round((1 - gap / reach) ** 2 * min(1, 0.4 + facing) * 8) / 8
                colour = [c + g * 0.5 * strength for c, g in zip(colour, glow)]
        return tuple(colour)

    def _build(self):
        if not self._built:
            elements, _ = super()._build()
            bright = [[[kit._number(v) for v in box[end]] for end in ("start", "end")] for box, _, _ in self.lamps]
            for element in elements:
                if [element["from"], element["to"]] in bright:
                    element["shade"] = False
        return self._built


# ------------------------------------------------------------------------------------------------------- paints

def blend(colour, under, weight):
    """A coat of one colour over another, as the class bands of the flat textures are laid on."""
    return kit._base.tint(colour, kit.solid(under), weight)


def flat(colour):
    return lambda s: colour


def metal(colour, salt=0, bevel=14, amount=1.5):
    """A plate: the hull's own grain, a lit top and left edge, a shaded bottom and right one. Thin faces keep the edges
    that still leave them a middle."""
    def paint(s):
        delta = amount * kit.grain(s.u, s.v, salt)
        if s.h > 2:
            delta += bevel if s.v == 0 else -bevel * 1.3 if s.v == s.h - 1 else 0
        if s.w > 2:
            delta += bevel * 0.6 if s.u == 0 else -bevel if s.u == s.w - 1 else 0
        return kit.shift(colour, delta)
    return paint


def over(base, *layers):
    """One paint over another: each layer returns a colour, or None where it leaves what is below."""
    def paint(s):
        for layer in reversed(layers):
            colour = layer(s)
            if colour is not None:
                return colour
        return base(s)
    return paint


def lit(colour, core):
    """A lamp's own face: the core colour inside a rim of the colour, or only the core where there is no room."""
    def paint(s):
        rim = s.w > 2 and s.u in (0, s.w - 1) or s.h > 2 and s.v in (0, s.h - 1)
        return colour if rim else core
    return paint


def shaft(colour, middle, radius, seams=(), dark=None):
    """A round bar along z, drawn on flat faces: light runs along its upper middle and its edges fall away. `seams` are
    the z of dark joints round it."""
    def paint(s):
        if s.side in ("north", "south"):
            return metal(colour, 3)(s)
        off = (s.x - middle[0] if s.side in ("up", "down") else s.y - middle[1] - radius * 0.3) / radius
        delta = 20 - 46 * off * off + kit.grain(s.u, s.v, 5)
        if any(abs(s.z - seam) < 0.6 for seam in seams):
            return kit.shift(dark or colour, -26 if dark is None else delta / 2)
        return kit.shift(colour, delta)
    return paint


def rings(middle, *stops):
    """Rings round a middle point on a front: (radius, colour) from the inside out."""
    def layer(s):
        away = math.hypot(s.x - middle[0], s.y - middle[1])
        return next((kit.shift(colour, kit.grain(s.u, s.v, 9)) for radius, colour in stops if away <= radius), None)
    return layer


def on(sides, layer):
    """A layer on some sides of a box only."""
    return lambda s: layer(s) if s.side in sides else None


def across(axis, start, end, colour):
    """A stripe between two places along x, y or z."""
    return lambda s: colour if start <= getattr(s, axis) < end else None


def studs(colour, inset=1):
    """A bolt in each corner of a face big enough to show them: a lit pixel over its own shadow."""
    def layer(s):
        if s.w < 6 or s.h < 5 or s.u not in (inset, s.w - 1 - inset):
            return None
        for v in (inset, s.h - 2 - inset):
            if s.v == v:
                return kit.shift(colour, 36)
            if s.v == v + 1:
                return kit.shift(colour, -32)
        return None
    return layer


def warning(colour, dark, period=4):
    """A diagonal warning strip. Only beside what moves or fires."""
    return lambda s: colour if (s.u + s.v) % period < period / 2 else dark


# -------------------------------------------------------------------------------------------------------- shapes

def cased(family, grade, service, bay=None, depth=3, without=()):
    """The class's shared casing (`five_class_models.casing`) as a `Part`, less any of its boxes named in `without`.
    `service` paints the panel in its east and west walls that shows what the part is fed by."""
    part = Part(kit.block_name(family, grade), grade, family=family)
    part.wall = side_wall(service, kit.PALETTES[grade], "rail east" in without)
    return part.take(kit.casing(part.name, grade, bay=bay, depth=depth, family=family), without)


SIDE_RAILS = ("rail east", "rail west")


def side_wall(service, colours, rails):
    """A layer for a casing's east and west walls: the service panel between y 7 and 13 and z 5 and 11, and, where the
    strategic rails are not boxes, the same rails drawn flat."""
    def layer(s):
        if s.side not in ("east", "west") or s.x not in (0, 16):
            return None
        if rails and 1 < s.y < 15 and (1 < s.z < 4 or 12 < s.z < 15):
            across = math.floor(s.z) % 11
            if across == 2 and 2 < s.y < 14:
                return blend(colours.mark, colours.steel, 0.85)
            return kit.shift(colours.plate, (8 if across == 1 else -14) + (12 if s.y > 14 else 0))
        if 6 < s.y < 14 and 4 < s.z < 12:
            a, b = math.floor(s.z) - 5, 12 - math.floor(s.y)
            if not (0 <= a < 6 and 0 <= b < 6):
                return kit.shift(colours.steel, -24 if b < 0 or a < 0 else 18)
            return service(a, b, colours)
        return None
    return layer


# What feeds a part, as a six by six panel: `a` runs from its front to its back, `b` down from its top.

def coolant_feed(a, b, colours):
    return kit.shift(kit.COOLANT, 26 if b % 3 == 0 else 0) if b % 3 < 2 and a < 5 else colours.recess


def power_feed(a, b, colours):
    if b in (2, 3):
        return HOT if b == 2 and a % 3 != 2 else kit.shift(kit.POWER, -18 if a % 3 == 2 else 0)
    return kit.shift(colours.dark, 14 if a % 2 else 0)


def capacitor_bank(a, b, colours):
    if a % 2:
        return colours.recess
    return kit.shift(kit.POWER, 20 if b == 1 else 0) if 0 < b < 5 else kit.shift(colours.plate, 0)


def loading_hatch(a, b, colours):
    if b in (0, 5):
        return kit.POWER if (a + b) % 4 < 2 else colours.recess
    return kit.shift(colours.plate, 30) if a in (2, 3) and b == 3 else kit.shift(colours.plate, -20 if a == 5 else 0)


def shell_feed(a, b, colours):
    return colours.recess if b in (0, 5) else kit.shift((196, 150, 74), 24 if b == 1 else -30 if a % 2 else 0)


def coil_windings(a, b, colours):
    return kit.shift((176, 104, 62), 22 if b == 0 else 0) if a % 2 == 0 else colours.recess


def pressure_ribs(a, b, colours):
    return kit.shift(colours.mark_dark, 20) if a % 3 == 1 else kit.shift(colours.dark, 16 if a % 3 == 0 else 0)


def drum(build, middle, radius, z0, z1, paint, name="", cut=1):
    """A round bar along z in whole pixels: a cross of three boxes, its corners `cut` pixels in."""
    (x, y), r, c = middle, radius, radius - cut
    build.box((x - c, y - r, z0), (x + c, y + r, z1), paint, name)
    build.box((x - r, y - c, z0), (x - c, y + c, z1), paint, name)
    build.box((x + c, y - c, z0), (x + r, y + c, z1), paint, name)
    return build


def collar(build, middle, radius, z0, z1, wall, paint, name="", cut=1, step=0.25):
    """A round muzzle ring in whole pixels: a lid and a sill, and two cheeks set `step` behind them so that the corners
    stay cut. `radius` may be a pair, across and up."""
    (x, y), (rx, ry) = middle, radius if isinstance(radius, tuple) else (radius, radius)
    build.box((x - rx + cut, y + ry - wall, z0), (x + rx - cut, y + ry, z1), paint, name)
    build.box((x - rx + cut, y - ry, z0), (x + rx - cut, y - ry + wall, z1), paint, name)
    build.box((x - rx, y - ry + cut, z0 + step), (x - rx + wall, y + ry - cut, z1), paint, name)
    build.box((x + rx - wall, y - ry + cut, z0 + step), (x + rx, y + ry - cut, z1), paint, name)
    return build


def eight(x, y):
    """How far a point is from a middle, measured to the side of an octagon."""
    x, y = abs(x), abs(y)
    return max(x, y, (x + y) * 0.7071)


def ring_face(middle, inner, outer, colour, bolts=False):
    """The front of a ring: its outer edge catches the light, its inner lip is dark, and bolts hold it on."""
    def paint(s):
        if s.side != "north":
            return metal(colour, 5)(s)
        dx, dy = s.x - middle[0], s.y - middle[1]
        away = eight(dx, dy)
        delta = 1.5 * kit.grain(s.u, s.v, 6)
        if away > outer - 1:
            delta += 26 if dy > 0 else 10
        elif away < inner + 1:
            delta -= 34
        elif bolts and abs(abs(dx) - abs(dy)) < 0.1:
            delta += 40
        return kit.shift(colour, delta)
    return paint


# ------------------------------------------------------------------------------------------------------- the parts

def beam_mount(grade):
    """A focused beam: a heavy barrel, cooling round it, and a lit lens set back in its muzzle."""
    at = (8, 9)
    if grade == SUPER:
        build = cased("beam_mount", grade, coolant_feed, bay=(3, 5, 13, 13))
        build.box((5, 6, -2.5), (11, 12, 3), shaft(SC.dark, at, 3), "barrel")
        for i, z in enumerate((0.5, -1.5)):
            build.box((4, 5, z), (12, 13, z + 1), cooled(SC.plate), f"cooling collar {i + 1}")
        collar(build, at, 3.5, -4, -2.5, 1.5, ring_face(at, 2, 3.5, SC.plate), "muzzle ring 1")
        build.lamp((6, 7, -3), (10, 11, -2.5), SC.mark, SC.core, "lens", paint=lens(SC))
        return build
    build = cased("beam_mount", grade, coolant_feed, bay=(4, 5, 12, 13), without=SIDE_RAILS)
    build.box((4, 5, -3), (12, 13, 3), shaft(ST.dark, at, 4), "barrel")
    for i, angle in enumerate((45, -45)):
        build.box((1, 8, -2.9 + i / 20), (15, 10, -1), metal(ST.plate, 4), f"cooling fin {i + 1}",
                  turn=("z", angle, (*at, 0)), cull="north", skip=("south",))
    collar(build, at, 5, -5, -3, 2, ring_face(at, 3, 5, ST.steel, bolts=True), "muzzle ring 1", cut=2, step=0.5)
    collar(build, at, 4, -6, -5, 1.5, ring_face(at, 2.5, 4, ST.trim), "muzzle ring 2", cut=1)
    build.lamp((5, 6, -5), (11, 12, -3), ST.mark, ST.core, "lens", paint=lens(ST))
    return build


def cooled(colour):
    """A cooling collar: a plate whose edge carries lit coolant all the way round."""
    base = metal(colour, 4)

    def paint(s):
        if s.side in ("north", "south"):
            return base(s)
        along = s.u if s.side in ("up", "down") else s.v
        return kit.shift(kit.COOLANT, 10) if 1 <= along < max(s.w, s.h) - 1 else kit.shift(colour, 0)
    return paint


def lens(colours):
    """A round lens on a square face: the class's core colour, its own colour round it and dark corners."""
    def paint(s):
        across, down = abs(s.u + 0.5 - s.w / 2), abs(s.v + 0.5 - s.h / 2)
        away = max(across, down, (across + down) * 0.75)
        edge = max(s.w, s.h) / 2
        return colours.core if away < edge - 1 else colours.mark if across + down < edge * 1.4 else colours.mark_dark
    return paint


def emitters(colour, core, gap):
    """A phaser strip's face: two-pixel emitters side by side, each with a hot middle, and a dark joint between them."""
    def paint(s):
        if s.w < 6:
            return colour
        if s.u % 3 == 2:
            return gap
        return core if s.side == "north" else colour
    return paint


HOT, LIVE = (255, 226, 130), (255, 150, 140)


def phaser_array(grade):
    """A phaser strip: rows of emitters along the hull, held at both ends."""
    if grade == SUPER:
        build = cased("phaser_array", grade, power_feed, bay=(1, 6, 15, 13))
        build.box((2, 13, -4), (14, 14, -2), metal(SC.plate, 4), "hood")
        for x in (1, 13):
            build.box((x, 6, -2), (x + 2, 13, 3), over(metal(SC.steel, 5), studs(SC.steel)), "trunnion")
        for i, (y, z) in enumerate(((10, -2), (7, -3))):
            build.box((3, y - 0.5, z + 1), (13, y + 2.5, 3), metal(SC.dark, 6), "carrier")
            build.lamp((3, y, z), (13, y + 2, z + 1), kit.POWER, name=f"emitter strip {i + 1}", reach=2,
                       paint=emitters(kit.POWER, HOT, SC.recess))
        return build
    build = cased("phaser_array", grade, power_feed, bay=(4, 5, 12, 14))
    for i, (y, z) in enumerate(((11, -4), (8, -5), (5, -6))):
        build.box((1.5, y, z + 1), (14.5, y + 3, 3), metal(ST.steel, 6), "carrier")
        build.lamp((2.5, y + 0.5, z), (13.5, y + 2.5, z + 1), kit.POWER, name=f"emitter strip {i + 1}", reach=2,
                   paint=emitters(kit.POWER, HOT, ST.recess))
    return build


def round_nose(colours, middle, side=None):
    """The front of a round deep in its tube: a pale nose with the red fuse of a live warhead, falling away into shadow
    at its corners."""
    def paint(s):
        if s.side != "north":
            return kit.shift(side or colours.steel, 0)
        dx, dy = s.x - middle[0], s.y - middle[1]
        light = 18 if dy > 0 else -22
        if abs(dx) < 1 and abs(dy) < 1:
            return kit.shift(kit.DANGER, light + (10 if dx < 0 else 0))
        return kit.shift(colours.trim, light - (62 if abs(dx) + abs(dy) > 2.6 else 0))
    return paint


def tube_door(colours):
    """A tube's blast door, shut: a plate with a warning strip across it, and the bar that locks it."""
    base, strip = metal(colours.plate, 6, bevel=24), warning(kit.POWER, colours.recess)

    def paint(s):
        if s.side == "north" and s.v in (2, 3) and 0 < s.u < s.w - 1:
            return strip(s)
        return base(s)
    return paint


def launcher_mount(grade):
    """Torpedo tubes, loaded: the round's nose shows in each that stands open."""
    if grade == SUPER:
        build = cased("launcher_mount", grade, loading_hatch, bay=(1, 6, 15, 13))
        build.box((1.5, 6, -3), (14.5, 7, 3), metal(SC.plate, 5), "frame")
        for x0, x1 in ((1, 2), (7, 9), (14, 15)):
            build.box((x0, 7, -2.5), (x1, 13, 3), metal(SC.steel, 5), "frame")
        build.box((2, 7, -1), (7, 13, 3), flat(SC.recess), "tube 1")
        build.box((2.5, 8, -4), (6.5, 12, -1), round_nose(SC, (4.5, 10), SC.trim), "round")
        build.box((1, 7, -5.5), (2, 13, -2.5), warning(kit.POWER, SC.recess), "open door")
        build.box((9, 7, -3.5), (14, 13, 3), tube_door(SC), "tube 2")
        build.lamp((7.5, 8, -3), (8.5, 12, -2.5), SC.mark, SC.core, "ready light")
        return build
    build = cased("launcher_mount", grade, loading_hatch, bay=(2, 3, 14, 14), without=(*SIDE_RAILS, "rail"))
    build.boxes = [box for box in build.boxes if box["name"] != "belt" or box["start"][0] == 16 or box["end"][0] == 0]
    block = bored(ST)
    build.lamp((1, 1, -6), (15, 3, 0), ST.mark, paint=ready_band(ST), name="ready light", reach=3)
    build.box((1, 14, -5), (15, 15, 0), block, "block")
    for x in (1, 14):
        build.box((x, 3, -5), (x + 1, 14, 0), block, "block")
    build.box((7, 3, -5), (9, 14, 3), block, "block")
    build.box((2, 8, -5), (14, 9, 3), block, "block")
    for i, (y, x) in enumerate(itertools.product((3, 9), (2, 9))):
        round_off(build, (x, y), (x + 5, y + 5), 1.1, -4.93, 0, block, "block")
        build.box((x + 1, y + 1, -1.5), (x + 4, y + 4, 3), warhead(ST), f"tube {i + 1}")
    return build


def bored(colours):
    """The block four tubes are bored through: bright on its front, and dark down inside each bore."""
    front = metal(colours.plate, 5, bevel=22)

    def paint(s):
        if s.side == "north":
            return front(s)
        if s.x in (1, 15) or s.y == 15:
            return front(s)
        return kit.shift(colours.dark, max(-20.0, 16 - 9 * (s.z + 5)))
    return paint


def ready_band(colours):
    """The class band as a light under the tubes: they are loaded."""
    def paint(s):
        away = abs(s.x - 8)
        if s.side != "north" or away > 6:
            return kit.shift(colours.dark, 10)
        return colours.mark_dark if away < 2 else colours.core if s.v == 0 else colours.mark
    return paint


def round_off(build, low, high, cut, z0, z1, paint, name):
    """Cuts the four corners of a square bore with a plate across each, so that it is round."""
    for x, side in ((low[0], 1), (high[0], -1)):
        for y, up in ((low[1], 1), (high[1], -1)):
            ends = (y, y + cut) if up > 0 else (y - cut, y)
            build.box((x - cut, ends[0], z0), (x + cut, ends[1], z1), paint, name, turn=("z", -45 * side * up, (x, y, 0)),
                      cull="north", skip=("east", "west", "south", "down" if up > 0 else "up"))
    return build


def warhead(colours):
    """The nose of a round set back in its tube: pale steel, lit from above, with a red fuse at its tip and nowhere
    else."""
    def paint(s):
        if s.side != "north":
            return kit.shift(colours.trim, (6 if s.side == "up" else -40) - 14 * max(0, s.z))
        if s.u == s.v == 1:
            return kit.shift(kit.DANGER, 24)
        return kit.shift(colours.trim, (30, 0, -36)[s.v] - (26 if s.u != 1 and s.v != 1 else 0))
    return paint


def pointdefense_mount(grade):
    """A rotary gun: thin dark barrels in a ring round the red eye that aims them, held together by an eight-sided
    clamp behind their muzzles. Strategic has twice as many in a wider ring."""
    at, colours = (8, 9), kit.PALETTES[grade]
    if grade == SUPER:
        build = cased("pointdefense_mount", grade, shell_feed, bay=(3, 5, 13, 13))
        ring, half, clamp, z0, turns = 2.5, 1, 4, -5.5, (0,)
    else:
        build = cased("pointdefense_mount", grade, shell_feed, bay=(3, 4, 13, 14), without=SIDE_RAILS)
        ring, half, clamp, z0, turns = 3.5, 0.875, 5, -6, (0, 45)
    build.box((8 - clamp, 9 - clamp, 0), (8 + clamp, 9 + clamp, 3), bearing(at, clamp, colours), "bearing")
    for k, angle in enumerate(turns):
        for i, (dx, dy) in enumerate(((0, 1), (1, 0), (0, -1), (-1, 0))):
            x, y = at[0] + dx * ring, at[1] + dy * ring
            turn = {"turn": ("z", angle, (*at, 0)), "cull": "north", "skip": ("south",)} if angle else {}
            build.box((x - half, y - half, z0), (x + half, y + half, 0), gun_barrel(colours, z0),
                      f"barrel {k * 4 + i + 1}", **turn)
    disc(build, at, clamp - 0.25, z0 + 1, z0 + 2, ring_face(at, 1.5, clamp - 0.25, colours.plate), "clamp")
    build.lamp((7, 8, z0 + 0.5), (9, 10, z0 + 1), kit.DANGER, LIVE, "eye", reach=3)
    return build


def disc(build, middle, radius, z0, z1, paint, name):
    """A true eight-sided plate that stands clear of the block, so that its back is drawn too. Its four slabs lie a hair
    apart: too little to see past, and enough for no two faces to share a plane."""
    (x, y), half = middle, radius * math.tan(math.radians(22.5))
    build.box((x - half, y - radius, z0), (x + half, y + radius, z1), paint, name)
    build.box((x - radius, y - half, z0 + 0.004), (x + radius, y + half, z1 - 0.004), paint, name)
    for i, angle in enumerate((45, -45)):
        inset = 0.008 + i * 0.004
        build.box((x - radius, y - half, z0 + inset), (x + radius, y + half, z1 - inset), paint, name,
                  turn=("z", angle, (x, y, 0)), cull="north", skip=("up", "down"))
    return build


def bearing(middle, radius, colours):
    """What a rotary gun turns in: a round plate with a bright race, dark where it meets the square bay."""
    def paint(s):
        away = math.hypot(s.x - middle[0], s.y - middle[1])
        if s.side != "north" or away > radius:
            return colours.recess
        return kit.shift(colours.trim, 10 if s.y > middle[1] else -30) if away > radius - 1 else kit.shift(colours.dark, 6)
    return paint


def gun_barrel(colours, muzzle):
    """A thin barrel: gunmetal with a line of light down it, a pale muzzle and a black bore."""
    def paint(s):
        if s.side == "north":
            return colours.recess
        if s.z < muzzle + 1:
            return kit.shift(colours.trim, 6 if s.side == "up" else -20)
        middle = min(s.u, s.w - 1 - s.u) if s.side in ("up", "down") else min(s.v, s.h - 1 - s.v)
        return kit.shift(colours.dark, (34 if s.side in ("up", "west") else 12) + 6 * middle)
    return paint


def nullstar_launcher(grade):
    """A ship killer: an eight-sided door, or an open iris on something that swallows light."""
    at = (8, 9)
    if grade == SUPER:
        build = cased("nullstar_launcher", grade, pressure_ribs, bay=(3, 5, 13, 13), without=("brow",))
        octagon(build, at, 5.5, -3, 3, ring_door(at, 5.5, SC), "door")
        for i, (dx, dy) in enumerate(((0, 1), (0, -1), (1, 0), (-1, 0))):
            x, y = at[0] + 4.75 * dx, at[1] + 4.75 * dy
            wide, high = (2.5, 3) if dy else (3, 2.5)
            build.box((x - wide / 2, y - high / 2, -4), (x + wide / 2, y + high / 2, -1), metal(SC.dark, 6, bevel=26),
                      f"clamp {i + 1}")
        build.lamp((7, 8, -4), (9, 10, -3), SC.mark, SC.core, "seal")
        return build
    build = cased("nullstar_launcher", grade, pressure_ribs, bay=(3, 4, 13, 14), without=(*SIDE_RAILS, "rail"))
    octagon_ring(build, at, 6, 1, -5, 0, ring_face(at, 5, 6, ST.plate), "iris")
    for i, (dx, dy) in enumerate(((0, 1), (0, -1), (1, 0), (-1, 0))):
        x, y = at[0] + 5.25 * dx, at[1] + 5.25 * dy
        wide, high = (3, 1.5) if dy else (1.5, 3)
        build.box((x - wide / 2, y - high / 2, -6), (x + wide / 2, y + high / 2, -1), metal(ST.dark, 6, bevel=26),
                  f"clamp {i + 1}")
    for i, (side, angle) in enumerate(itertools.product((1, -1), (45, -45))):
        low = at[1] + (4.5 if side > 0 else -6)
        build.box((7, low, -5.75), (9, low + 1.5, 0), metal(ST.dark, 6, bevel=26), f"clamp {i + 5}",
                  turn=("z", angle, (*at, 0)), cull="north", skip=("south",))
    build.lamp((3, 4, -0.5), (13, 14, 3), ST.mark, name="throat", paint=dead_star(at, ST))
    build.box((5.5, 6.5, -2.5), (10.5, 11.5, -0.5), flat(BLACK), "star")
    build.box((5.5, 6.5, -2.4), (10.5, 11.5, -0.5), flat(BLACK), "star", turn=("z", 45, (*at, 0)), cull="north",
              skip=("south",))
    return build


BLACK = (5, 6, 9)  # The star itself: no light comes back from it.


def dead_star(middle, colours):
    """What waits in the throat: the dark round a black star, with all the light there is bent into one thin ring."""
    def paint(s):
        away = math.hypot(s.x - middle[0], s.y - middle[1])
        if s.side != "north":
            return colours.recess
        return (4, 5, 8) if away < 3.1 else colours.core if away < 4.1 else kit.shift(colours.mark_dark, 14) if away < 5 \
            else colours.recess
    return paint


def octagon(build, middle, radius, z0, z1, paint, name):
    """A true octagonal plate: two unturned slabs and two turned ones, each a hair behind the last."""
    (x, y), half = middle, radius * 0.4142
    build.box((x - half, y - radius, z0), (x + half, y + radius, z1), paint, name)
    build.box((x - radius, y - half, z0 + 0.02), (x + radius, y + half, z1), paint, name)
    for i, angle in enumerate((45, -45)):
        build.box((x - radius, y - half, z0 + 0.04 + i * 0.02), (x + radius, y + half, 0), paint, name,
                  turn=("z", angle, (x, y, 0)), cull="north", skip=("up", "down", "south"))
    return build


def octagon_ring(build, middle, radius, wall, z0, z1, paint, name):
    """A true octagonal ring: a side at each of the four quarters, and four more turned between them."""
    (x, y), half = middle, radius * 0.4142
    for y0, y1 in ((y + radius - wall, y + radius), (y - radius, y - radius + wall)):
        build.box((x - half, y0, z0), (x + half, y1, z1), paint, name)
        for angle in (45, -45):
            build.box((x - half, y0, z0 + 0.02), (x + half, y1, z1), paint, name, turn=("z", angle, (x, y, 0)),
                      cull="north", skip=("east", "west", "south"))
    for x0, x1 in ((x + radius - wall, x + radius), (x - radius, x - radius + wall)):
        build.box((x0, y - half, z0), (x1, y + half, z1), paint, name)
    return build


def ring_door(middle, radius, colours):
    """A blast door seen from the front: a bright rim, a dark seal, and leaves that meet along eight joints."""
    def paint(s):
        if s.side != "north":
            return metal(colours.plate, 6)(s)
        dx, dy = s.x - middle[0], s.y - middle[1]
        away, delta = eight(dx, dy), 1.5 * kit.grain(s.u, s.v, 6)
        if away > radius - 1:
            return kit.shift(colours.plate, delta + (18 if dy > 0 else -6))
        if away > radius - 1.9:
            return colours.recess
        turn = (math.degrees(math.atan2(dy, dx)) + 22.5) % 45
        return kit.shift(colours.steel, delta + (24 if turn < 22.5 else -4) + (14 if dy > 0 else -8))
    return paint


def rail_paint(colours, middle, corner=False):
    """An accelerator rail: bolted steel, cooling ribs along its outside, and a bright conductor on each edge that faces
    the slot round `middle`. A `corner` rail faces it on two sides."""
    base = metal(colours.plate, 5, bevel=20)

    def paint(s):
        side, height = abs(s.x - middle[0]), abs(s.y - middle[1]) if corner else 99
        if s.side == "north":
            near = min(side, height) - 1.5
            if near < 1:
                return kit.shift(kit.POWER, 0)
            return colours.recess if near < 2 else base(s)
        if s.side in ("east", "west"):
            facing = (s.x < middle[0]) == (s.side == "east")
        else:
            facing = corner and (s.y < middle[1]) == (s.side == "up")
        if facing:
            return kit.shift(colours.dark, 6)
        return kit.shift(colours.plate, 8) if math.floor(s.z) % 2 else kit.shift(colours.dark, 0)
    return paint


def spinal_mount(grade):
    """The gun a ship is built round: rails, and the slot between them already lit."""
    if grade == SUPER:
        build = cased("spinal_mount", grade, capacitor_bank, bay=(3, 5, 13, 13))
        for i, x in enumerate((3, 9.5)):
            build.box((x, 4, -4), (x + 3.5, 14, 3), rail_paint(SC, (8, 9)), f"rail {i + 1}")
        build.lamp((6.5, 5, -1), (9.5, 13, 0), kit.POWER, HOT, "slot")
        for y in (5, 11.5):
            build.box((2, y, -3), (14, y + 1.5, -1), metal(SC.steel, 7), "yoke")
        return build
    build = cased("spinal_mount", grade, capacitor_bank, bay=(3, 4, 13, 14), without=SIDE_RAILS)
    for i, (x, y) in enumerate(itertools.product((2.5, 9.5), (3.5, 10.5))):
        build.box((x, y, -6), (x + 4, y + 4, 3), rail_paint(ST, (8, 9), corner=True), f"rail {i + 1}")
    for y in (4, 11):
        build.box((6.5, y, -3), (9.5, y + 3, 3), capacitor, "capacitor")
    for x in (3, 10):
        build.box((x, 7.5, -3), (x + 3, 10.5, 3), capacitor, "capacitor")
    build.lamp((6.5, 7.5, -1), (9.5, 10.5, 0), kit.POWER, HOT, "bore")
    return build


def capacitor(s):
    """A capacitor: dark ceramic with a charge bar down its middle."""
    if s.side == "north":
        return kit.shift(kit.POWER, 0) if s.u == s.w // 2 else kit.shift(ST.dark, 12 if s.v == 0 else 0)
    return kit.shift(ST.steel, 0) if math.floor(s.z) % 2 else ST.recess


def tractor_emitter(grade):
    """A claw of light: prongs round a lens, reaching over it to pull."""
    at = (8, 9)
    if grade == SUPER:
        build = cased("tractor_emitter", grade, coil_windings, bay=(3, 5, 13, 13))
        build.box((4, 5, -1), (12, 13, 3), ring_face(at, 2, 4, SC.steel), "ring")
        build.lamp((6, 7, -2), (10, 11, -1), SC.mark, SC.core, "lens", paint=lens(SC))
        for i, (side, angle) in enumerate(((1, 0), (-1, 45), (-1, -45))):
            prong(build, at, side, angle, 3.5, 6, -3, SC, f"prong {i + 1}", 1.5)
        return build
    build = cased("tractor_emitter", grade, coil_windings, bay=(4, 5, 12, 13), without=(*SIDE_RAILS, "rail"))
    drum(build, at, 5, -2, 3, ring_face(at, 3, 5, ST.steel), "ring")
    build.box((5, 6, -4), (11, 12, -2), ring_face(at, 2, 3, ST.plate), "ring")
    build.lamp((6, 7, -5), (10, 11, -4), ST.mark, ST.core, "lens", paint=lens(ST))
    for i, (side, angle) in enumerate(itertools.product((1, -1), (45, -45))):
        prong(build, at, side, angle, 4, 7, -5, ST, f"prong {i + 1}", 1.25)
    return build


def prong(build, middle, side, angle, inner, outer, z, colours, name, half):
    """One finger of a claw: an arm out from the ring, and a bright tip bent in over the lens. Only the arm's back, which
    is on the block, is left out: the tip hangs clear of everything, so all six of its faces can be seen."""
    x, y = middle
    turn = {"turn": ("z", angle, (x, y, 0)), "cull": "north"} if angle else {}

    def span(a, b):
        return (y + a, y + b) if side > 0 else (y - b, y - a)

    low, high = span(inner, outer)
    build.box((x - half, low, z), (x + half, high, 0), metal(colours.plate, 6, bevel=22), name,
              **{**turn, **({"skip": ("south",)} if angle else {})})
    low, high = span(inner - 1, inner + 1)
    return build.box((x - 0.75, low, z - 1), (x + 0.75, high, z), metal(colours.trim, 7), name, **turn)


# ------------------------------------------------------------------------------- blocks that never turn

def pod(family, grade, roof=None, body=None, brow=True, bay=None, back=None, wall=None):
    """The class's casing for a block that never turns, in fewer boxes than the shared one so that every wall can carry a
    working part: one belt a wall with the class band on it, supercapital's brow, and strategic's rails drawn flat.

    @param roof a layer for the top face
    @param wall a layer for the four walls, told where on the north one it is
    @param body the plate's colour, when it is not the class's steel
    @param bay a bay in each wall as (depth, y0, y1), or None for a flat wall; the bays leave a post at each corner
    @param back what the bays go in to, as (name, paint), when the part itself does not fill them
    """
    colours = kit.PALETTES[grade]
    part = Part(kit.block_name(family, grade), grade, family=family)
    skin = pod_wall(colours, body or colours.steel, grade == STRAT)
    if roof:
        skin = over(skin, on(("up",), roof))
    if wall:
        skin = over(skin, on(WALLS, lambda s: wall(s._replace(x=s.x if s.side in ("north", "south") else s.z))))
    if bay:
        post, low, high = bay
        part.box((0, 0, 0), (16, low, 16), skin, "floor", skip=("up",))
        part.box((0, high, 0), (16, 16, 16), skin, "roof", skip=("down",))
        part.ledges("up", (post, 0, 0), (16 - post, low, post), skin, "floor")
        part.ledges("down", (post, high, 0), (16 - post, 16, post), skin, "roof")
        for x, z in itertools.product((0, 16 - post), repeat=2):
            part.box((x, low, z), (x + post, high, z + post), skin, "post")
        if back:
            part.box((post, low, post), (16 - post, high, 16 - post), back[1], back[0])
    else:
        part.box((0, 0, 0), (16, 16, 16), skin, "body")
    if grade == SUPER:
        part.around((1, 1, -1), (15, 6, 0), belt_face(colours, grade), "belt")
        if brow:
            part.around((1, 13, -1), (15, 15, 0), metal(colours.plate, 4), "brow")
    else:
        part.around((1, 2, -2), (15, 6, 0), belt_face(colours, grade), "belt")
    return part


def pod_wall(colours, body, rails):
    """A pod's own faces: a bolted plate with a panel let into it, and the strategic rails up its corners."""
    inner = kit.shift(body, 16)[:3]

    def paint(s):
        wall = s.side in WALLS
        a = {"north": s.x, "south": s.x, "east": s.z, "west": s.z, "up": s.x, "down": s.x}[s.side]
        b = s.y if wall else s.z
        edge = min(a, b, 16 - a, 16 - b)
        if rails and wall and 1 < s.y < 15 and 1 < min(a, 16 - a) < 4:
            across = math.floor(min(a, 16 - a))
            if across == 2 and 2 < s.y < 14:
                return blend(colours.mark, colours.steel, 0.85)
            return kit.shift(colours.plate, (8 if across == 1 else -14) + (12 if s.y > 14 else 0))
        grain = 1.5 * kit.grain(math.floor(a), math.floor(b), 3)
        if edge < 1:
            return kit.shift(body, 14 + grain)
        if edge < 2:
            return kit.shift(body, (34 if min(a, 16 - a) < 2 and min(b, 16 - b) < 2 else 0) + grain)
        if edge < 3:
            return kit.shift(body, -20 + grain)
        return kit.shift(inner, grain - (14 if math.floor(b) == 8 and not wall else 0))
    return paint


def belt_face(colours, grade):
    """The class band on a belt: two violet bands over a dark groove, or one cyan band with its seam and diamond."""
    def paint(s):
        across = 1 if s.side in ("up", "down") else 5 if grade == SUPER else 4
        row = 0 if s.side in ("up", "down") else math.floor((6 if s.y > 0 else 0) - s.y)
        away = abs(s.x - 8)
        if s.side in ("east", "west"):
            return kit.shift(colours.dark, 0)
        if grade == SUPER:
            if row == 2 and across > 1:
                return colours.recess
            if away > 5:
                return kit.shift(colours.steel, 14 if row in (0, 3) else -4)
            return blend(colours.mark, kit.shift(colours.steel, 14 if row in (0, 3) else -14), 0.88)
        if away > 6:
            return kit.shift(colours.dark, 10 if row == 0 else 0)
        if across > 1 and away + abs(row + 0.5 - 2) <= 2.1:
            return blend(colours.mark_dark, colours.dark, 0.95)
        if row in (1, 2) and across > 1:
            return blend(colours.core, colours.dark, 0.95)
        return blend(colours.mark, colours.dark, 0.88)
    return paint


def target(colours, *stops):
    """Flat rings let into a roof round its middle: (radius, colour) from the inside out, measured as an octagon."""
    def layer(s):
        away = eight(s.x - 8, s.z - 8)
        for radius, colour in stops:
            if away <= radius:
                return kit.shift(colour, (12 if away > radius - 1 and s.z < 8 else 0) + kit.grain(s.u, s.v, 8))
        return None
    return layer


def shield_emitter(grade):
    """A dish on every side, because a shield goes all the way round: a charged ring turned on a heavier dark one, and on
    the strategic class a third that stands on the roof."""
    colours, at, r = kit.PALETTES[grade], (8, 9.5 if grade == SUPER else 10.5), 2.75 if grade == SUPER else 3
    roof = target(colours, (1, colours.core), (2, colours.mark), (3, colours.recess), (5, colours.plate),
                  (6, colours.dark))
    build = pod("shield_emitter", grade, roof if grade == SUPER else target(colours, (6, colours.recess)),
                brow=grade == SUPER)
    build.around((8 - r - 0.75, at[1] - r - 0.75, -0.75), (8 + r + 0.75, at[1] + r + 0.75, 0),
                 metal(kit.shift(colours.steel, 26), 5, bevel=30), "ring 1")
    build.around((8 - r, at[1] - r, -1.75), (8 + r, at[1] + r, 0), dish(colours, at, r), "ring 2", angle=45, middle=at,
                 skip=("south",))
    build.around((7, at[1] - 1, -2), (9, at[1] + 1, -1), flat(colours.core), "lens", glow=colours.mark, skip=("south",))
    if grade == STRAT:
        build.box((4, 16, 4), (12, 17, 12), dish(colours, (8, 8), 4), "ring 3", turn=("y", 45, (8, 16, 8)), cull="up",
                  skip=("down",))
        build.lamp((6.5, 17, 6.5), (9.5, 18, 9.5), colours.mark, colours.core, "lens", cull="up")
    return build


def dish(colours, middle, reach):
    """A dish seen from the front: a pale rim a pixel wide, a charged ring in the class's colour, and a dark bowl. It is
    painted before it is turned."""
    def paint(s):
        if s.side not in ("north", "up"):
            return kit.shift(colours.plate, -18 if s.side == "down" else 6)
        a, b = s.x - middle[0], (s.y if s.side == "north" else s.z) - middle[1]
        away = reach - max(abs(a), abs(b))
        if away < 1:
            return kit.shift(colours.trim, 16 if a + b > 0 else -26)
        return colours.mark if away < 2 else colours.recess
    return paint


def launcher_magazine(grade):
    """Rounds in racks behind bars, and the hoist that lifts them out: a hatch in the roof on the supercapital class, and
    on the strategic one a hoist that stands out of it with three rounds in its cups."""
    colours = kit.PALETTES[grade]

    def hoist(s):
        away = eight(s.x - 8, s.z - 8)
        if away > 5:
            return None
        if away > 4:
            return warning(kit.POWER, colours.recess)(s)
        return colours.recess if away > 3 else kit.shift(colours.plate, 14 if s.z < 8 else -8)

    high = 13 if grade == SUPER else 15.5
    racks = ((6, 9), (9, high)) if grade == SUPER else ((6, 9), (9, 12), (12, high))
    build = pod("launcher_magazine", grade, hoist, bay=(2.5, 6, high), brow=False)
    for i, (low, top) in enumerate(racks):
        build.box((1, low, 1), (15, top, 15), rounds(colours, low), f"rack {i + 1}")
    for x in (5.5, 9.5):
        build.around((x, 6, -0.5 if grade == SUPER else 0), (x + 1, high, 1), metal(colours.plate, 5), "bar")
    build.around((2.5, high - 0.5, 0.25), (13.5, high, 1), flat(LIVE), "live rounds", glow=kit.DANGER)
    if grade == STRAT:
        build.box((3, 16, 3), (13, 17, 13), cups(colours), "hoist", cull="up", skip=("down",))
        build.box((5.5, 17, 5.5), (10.5, 18, 10.5), cups(colours), "round", cull="up", skip=("down",))
    return build


def cups(colours):
    """The hoist's head: a plate with a warning edge, and the noses of the rounds it has brought up."""
    base = metal(colours.plate, 5, bevel=22)

    def paint(s):
        if s.side != "up":
            return warning(kit.POWER, colours.recess)(s) if s.w > 6 else base(s)
        away = max(abs(s.x - 8), abs(s.z - 8))
        if away > 2.5:
            return base(s) if away > 3.5 else colours.recess
        return kit.DANGER if away < 1 else kit.shift(colours.trim, 20 if s.z < 8 else -10)
    return paint


def rounds(colours, low):
    """The noses of rounds in their rack, three to a wall and three pixels each: pale steel round a red fuse, with a dark
    pixel between them."""
    def paint(s):
        if s.side not in WALLS:
            return kit.shift(colours.dark, 10)
        along = math.floor((s.x if s.side in ("north", "south") else s.z) - 2.5)
        across, down = along % 4 - 1, 1 - math.floor(s.y - low)
        if across > 1 or down < -1 or along < 0:
            return colours.recess
        return kit.DANGER if across == down == 0 else kit.shift(colours.trim, 14 - 22 * (across + down + 1))
    return paint


def decoy_launcher(grade):
    """Rows of short tubes, stepped so that each row fires over the one below. The strategic class has a third row, and
    a block of tubes on its roof that fires straight up."""
    colours = kit.PALETTES[grade]
    build = pod("decoy_launcher", grade, tube_roof(colours, grade == STRAT), brow=False)
    if grade == SUPER:
        for i, (y, z) in enumerate(((10, -1), (6, -2))):
            build.around((2, y, z), (14, y + 4, 0), mouths(colours, 4), f"row {i + 1}")
        launch_light(build, 10, -1.5)
    else:
        for i, (y, z) in enumerate(((12, -1), (9, -1.5), (6, -2))):
            build.around((2, y, z), (14, y + 3, 0), mouths(colours, 3), f"row {i + 1}")
        launch_light(build, 9, -2)
        build.box((3, 16, 3), (13, 18, 13), tube_roof(colours, False), "roof tubes", cull="up")
    return build


def launch_light(build, y, z):
    """An amber bar on the step between two rows of tubes: charged and ready to throw."""
    return build.around((3, y, z), (13, y + 1, z + 0.5), lambda s: HOT if s.side == "north" and s.u % 3 else kit.POWER,
                        "lamp", glow=kit.POWER, reach=2.5)


def mouths(colours, pitch):
    """A row of tube mouths two pixels wide in a block of steel, each with a bright lip under it."""
    base = metal(colours.plate, 5, bevel=18)

    def paint(s):
        if s.side != "north":
            return base(s)
        across, top = s.u % pitch - (pitch - 2) // 2, s.h - 3
        if across in (0, 1) and s.v in (top, top + 1):
            return colours.recess if s.v == top else kit.shift(colours.recess, 12)
        return kit.shift(colours.trim, 0) if across in (0, 1) and s.v == top + 2 else base(s)
    return paint


def tube_roof(colours, marked):
    """The tubes that fire straight up, inside a warning strip on the strategic class."""
    side = metal(colours.plate, 5, bevel=20)

    def layer(s):
        a, b = s.x - 8, s.z - 8
        reach = max(abs(a), abs(b))
        if s.side != "up":
            return side(s)
        if marked and 5 < reach < 6:
            return warning(kit.POWER, colours.recess)(s)
        if reach > 5:
            return None
        return colours.recess if (a + 5) % 4 // 1 < 2 and (b + 5) % 4 // 1 < 2 else kit.shift(colours.plate, 6)
    return layer


def jammer_array(grade):
    """Whips of uneven length that fan out from a red emitter over a dark reflector: it is loud in every direction."""
    colours = kit.PALETTES[grade]
    roof = target(colours, (3.5, colours.recess), (4.5, colours.plate)) if grade == SUPER else reflector(colours, 6)
    build = pod("jammer_array", grade, roof, brow=False, wall=reflector(colours, 5.5))
    out = -1.25 if grade == SUPER else -1.75
    fan = ((-45, 7), (0, 8), (22.5, 6.5)) if grade == SUPER else ((-22.5, 8.5), (22.5, 7.5), (45, 9))
    for i, (angle, long) in enumerate(fan):
        build.around((7.5, 6, out + i / 16), (8.5, 6 + long, 0), whip(colours, 6 + long), f"aerial {i + 1}", angle=angle,
                     middle=(8, 6), skip=("south", "down"))
    build.around((6.5, 5.5, -2), (9.5, 8, 0), lit(kit.DANGER, LIVE), "emitter", glow=kit.DANGER)
    if grade == STRAT:
        for i, (angle, back, front) in enumerate(((-22.5, 5, 7), (45, 7, 4.5), (-45, 4, 6.5))):
            build.box((7.5, 16, 8 - back), (8.5, 17.25 - i / 16, 8 + front), whip(colours, 99), f"aerial {i + 4}",
                      turn=("y", angle, (8, 16, 8)), cull="up", skip=("down",))
        build.lamp((6.5, 16, 6.5), (9.5, 18, 9.5), kit.DANGER, LIVE, "emitter", cull="up")
    return build


def reflector(colours, reach):
    """A dark mesh behind an aerial: what it is given goes out from here, not back into the ship."""
    def layer(s):
        a, b = s.x - 8, (s.y - 10.5 if s.side in WALLS else s.z - 8)
        if abs(a) > reach or abs(b) > min(reach, 4.5 if s.side in WALLS else reach):
            return None
        return kit.shift(colours.steel, 10) if math.floor(a) % 3 == 0 or math.floor(b) % 3 == 0 else colours.recess
    return layer


def whip(colours, tip):
    """An aerial: a thin pale rod with dark insulators on it and a bright end."""
    def paint(s):
        along = s.y if tip < 99 else math.hypot(s.x - 8, s.z - 8)
        if tip - along < 1:
            return kit.shift(colours.trim, 40)
        return kit.shift(colours.dark, 0) if math.floor(along) % 3 == 0 else kit.shift(colours.trim, -8)
    return paint


FIELD, FIELD_CORE = (78, 144, 230), (184, 222, 255)


def hull_field_emitter(grade):
    """A blue crystal as wide as its bay, its ridge standing out of every wall: the field it lays along the hull is that
    colour. Supercapital holds it in the jaw; strategic's has grown out through the roof of its cage."""
    colours = kit.PALETTES[grade]
    if grade == SUPER:
        build = pod("hull_field_emitter", grade, target(colours, (1.5, FIELD_CORE), (3, FIELD), (4, colours.recess)),
                    bay=(3, 6, 14), back=("heart", flat(FIELD)), brow=False)
        build.around((1, 14, -1.5), (15, 15, 0), metal(colours.plate, 4), "brow")
        build.around((5.5, 5, -2), (10.5, 7, -1), metal(colours.steel, 5, bevel=24), "lower jaw")
        build.prism(5, 3, 6, 14, facets(6, 14), "crystal 1", glow=FIELD, skip=("down",))
        return build
    build = pod("hull_field_emitter", grade, target(colours, (5, colours.recess), (6, colours.plate)), bay=(3, 6, 15),
                back=("heart", flat(FIELD)))
    build.prism(5, 3, 6, 15, facets(6, 15), "crystal 1", glow=FIELD, skip=("down",))
    for x, z, half, top in ((8, 8, 2.5, 17), (8, 8, 1.5, 18), (4.5, 7, 1, 17.5), (10.5, 11, 1, 18), (10, 4.5, 1, 17)):
        build.lamp((x - half, 16, z - half), (x + half, top, z + half), FIELD, paint=shard, name="crystal 2",
                   turn=("y", 45, (x, 16, z)), cull="up", skip=("down",))
    return build


def shard(s):
    """A shoot of the crystal: a pale tip, and one side of it lighter than the next."""
    if s.side == "up":
        return FIELD_CORE
    return kit.shift(FIELD, {"north": 40, "west": 14, "east": -20, "south": -40}[s.side] + (30 if s.v == 0 else 0))


def facets(low, high):
    """Two facets of a cut crystal: the west one takes the light and the east one is in its own shade, each with a paler
    cut along its top, a deeper one along its foot, and a bright line down the ridge they share."""
    def paint(s):
        away, lit_side = abs(s.x), s.x < 0
        if away < 1 and lit_side:
            return FIELD_CORE
        if high - s.y < 1 + away * 0.55:
            return kit.shift(FIELD, 62 if lit_side else 22)
        if s.y - low < away * 0.45:
            return kit.shift(FIELD, -22 if lit_side else -66)
        return kit.shift(FIELD, 28 if lit_side else -30) if away < 4 else kit.shift(FIELD, 8 if lit_side else -46)
    return paint


CLOAK, CLOAK_CORE = (104, 74, 186), (228, 210, 255)


def cloaking_device(grade):
    """A violet core sunk in the block: supercapital grips it from above and below in a pair of clamps, strategic has it
    so big that it needs a frame round it, another turned across that one, and a third on the roof."""
    colours = kit.PALETTES[grade]
    if grade == SUPER:
        at, bay = (8, 9.5), (3, 6, 13)
        roof = target(colours, (1, CLOAK_CORE), (2, CLOAK), (3, (52, 36, 100)), (4, colours.dark))
    else:
        at, bay, roof = (8, 10.5), (3, 6, 15), target(colours, (5, colours.recess), (6, colours.plate))
    build = pod("cloaking_device", grade, roof, body=colours.dark, bay=bay, brow=False,
                back=("back", halo(at, colours.recess)) if grade == SUPER else ("frame 1", framed(halo(at, CLOAK))))
    if grade == SUPER:
        build.around((5.5, 7, 0.5), (10.5, 12, 3), ember(at, 2.5), "core", glow=CLOAK)
        for i, (low, high) in enumerate(((12, 13), (6, 7))):
            build.around((4.5, low, -0.5), (11.5, high, 3), metal(colours.plate, 5, bevel=24), f"frame {i + 1}")
        return build
    build.around((8 - 3.5, at[1] - 3.5, 1), (8 + 3.5, at[1] + 3.5, 3), framed(halo(at, CLOAK)), "frame 2", angle=45,
                 middle=at, skip=("south",))
    build.around((5, at[1] - 3, -1), (11, at[1] + 3, 1), ember(at, 3), "core", glow=CLOAK)
    build.box((4, 16, 4), (12, 17, 12), framed(flat(kit.shift(CLOAK, -30))), "frame 3", turn=("y", 45, (8, 16, 8)),
              cull="up", skip=("down",))
    build.lamp((6, 17, 6), (10, 18, 10), CLOAK, CLOAK_CORE, "core", cull="up")
    return build


def ember(middle, radius):
    """The cloak's core: white in its middle and violet out to its edges, with a dim skin round its sides."""
    def paint(s):
        if s.side != "north":
            return kit.shift(CLOAK, 20 if s.side == "up" else -34)
        away = math.hypot(s.x - middle[0], s.y - middle[1]) / radius
        return CLOAK_CORE if away < 0.72 else kit.shift(CLOAK, 62) if away < 0.95 else kit.shift(CLOAK, 26)
    return paint


def halo(middle, far):
    """The light a core throws on what stands behind it: violet close by, falling away to `far`."""
    def paint(s):
        if s.side != "north":
            return kit.shift(CLOAK, -50)
        away = math.hypot(s.x - middle[0], s.y - middle[1])
        return blend(CLOAK, far, max(0.0, min(1.0, 1.55 - away * 0.2)))
    return paint


def framed(inside):
    """A thin frame of pale steel round the edge of a face, lit from above, and `inside` in it."""
    def paint(s):
        if s.w < 5 or s.h < 5:
            return kit.shift(ST.trim, -30)
        if min(s.u, s.v, s.w - 1 - s.u, s.h - 1 - s.v) == 0:
            return kit.shift(ST.trim, 14 if s.v == 0 else -26 if s.v == s.h - 1 else -8)
        return inside(s)
    return paint


# Each family, what its working part is, and how many of them the supercapital and the strategic part have.
DRAWN = {draw.__name__: draw for draw in (
    beam_mount, phaser_array, launcher_mount, pointdefense_mount, nullstar_launcher, spinal_mount, tractor_emitter,
    shield_emitter, launcher_magazine, decoy_launcher, jammer_array, hull_field_emitter, cloaking_device)}
# What each family works with, and how many of it a supercapital and a strategic part have.
WORKING = {
    "beam_mount": ("muzzle ring", 1, 2), "phaser_array": ("emitter strip", 2, 3), "launcher_mount": ("tube", 2, 4),
    "pointdefense_mount": ("barrel", 4, 8), "nullstar_launcher": ("clamp", 4, 8), "spinal_mount": ("rail", 2, 4),
    "tractor_emitter": ("prong", 3, 4), "shield_emitter": ("ring", 2, 3), "launcher_magazine": ("rack", 2, 3),
    "decoy_launcher": ("row", 2, 3), "jammer_array": ("aerial", 3, 6), "hull_field_emitter": ("crystal", 1, 2),
    "cloaking_device": ("frame", 2, 3)}


def builds():
    """Every model this script draws, by family and class."""
    return {(family, grade): draw(grade) for family, draw in DRAWN.items() for grade in kit.GRADES}


def outputs(models=None):
    """Every file this script owns, by path."""
    files = {}
    for (family, grade), build in (models or builds()).items():
        files.update(kit.family_files(family, grade, [build]))
    return files


def previews():
    models = builds()
    return {family: kit.model_sheet(family, [models[family, grade] for grade in kit.GRADES]) for family in DRAWN}


if __name__ == "__main__":
    pictures = previews() if sys.argv[1:2] == ["--preview"] else None
    sys.exit(kit.run({} if pictures else outputs(), sys.argv[1:], pictures))
