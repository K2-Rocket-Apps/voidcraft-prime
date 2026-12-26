#!/usr/bin/env python3
"""Draws the supercapital and strategic flak cannons: turret, base, texture and item, from one description.

Deterministic and dependency-free (standard library only), like the other render-*.py scripts:

    python3 scripts/render-five-class-flak.py                 # writes every file it owns, byte for byte the same
    python3 scripts/render-five-class-flak.py --check         # changes nothing; fails when a file differs
    python3 scripts/render-five-class-flak.py --preview DIR   # pictures beside the three smaller classes

The look is docs/design/five-class-model-look.md: the supercapital is a low sloped house with a drum each side and four
barrels, two over two, in recoil sleeves; the strategic is a caged tall house with five, three over two, in one jacket,
a feed tower and a tracking dish.

A block model can only turn a box by 22.5 or 45 degrees, which cannot make a sloped gunhouse, and the turret moves every
frame, so the turret is not a block model. It is a mesh of flat four-cornered faces in `assets/voidcraft/turret/`, which
`FlakTurretMesh` reads and `FlakCannonRenderer` poses and draws, in the world and in the hand alike. Its parts:

- `house` traverses. Its floor is the top of the traverse ring; everything in it stays within 8 pixels of the axis, so
  it never touches the block beside it, whichever way it turns;
- `cradle` also elevates about the trunnion;
- `barrel` is one barrel, drawn at each of `barrels`, which also recoils;
- `dish` elevates with the guns about a pivot of its own.

Every length is in pixels, 16 to a block. The turret's frame has its origin at the block's centre, y along the block's
facing and +z out of the muzzles at no elevation. A face is one pixel a texel wherever it is, and its corners between
parts are shaded in its texture, because Minecraft does not shade a moving part's corners.
"""

import itertools
import json
import math
import sys
from collections import namedtuple
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import five_class_models as kit  # noqa: E402

SUPER, STRAT = kit.SUPERCAPITAL, kit.STRATEGIC
MESHES = kit.ASSETS / "turret"

# Which levels of detail a face is drawn at (FlakTurretLod), added together.
NEAR, MID, FAR = 1, 2, 4
CLOSE, ALL = NEAR | MID, NEAR | MID | FAR


def add(a, b, scale=1.0):
    return a[0] + b[0] * scale, a[1] + b[1] * scale, a[2] + b[2] * scale


def dot(a, b):
    return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]


def cross(a, b):
    return a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]


def unit(a):
    length = math.sqrt(dot(a, a))
    return a[0] / length, a[1] / length, a[2] / length


def normal_of(points):
    total = (0.0, 0.0, 0.0)
    for a, b in zip(points, points[1:] + points[:1]):
        total = add(total, cross(a, b))
    return unit(total)


# ------------------------------------------------------------------------------------------------- outlines

def octagon(half_x, half_z, cut):
    """An outline seen from above, as (x, z): a rectangle with its corners cut off at 45 degrees."""
    x, z, c = half_x, half_z, cut
    return [(x - c, z), (x, z - c), (x, c - z), (x - c, -z), (c - x, -z), (-x, c - z), (-x, z - c), (c - x, z)]


def rounded(radius):
    """A regular octagon whose flats are `radius` from its middle."""
    return octagon(radius, radius, radius * (2 - math.sqrt(2)))


def rect(a0, b0, a1, b1):
    return [(a0, b0), (a1, b0), (a1, b1), (a0, b1)]


def at_y(outline, y):
    """An (x, z) outline at a height."""
    return [(x, y, z) for x, z in outline]


def at_z(outline, z, centre=(0.0, 0.0)):
    """An (x, y) outline across the bore."""
    return [(x + centre[0], y + centre[1], z) for x, y in outline]


def at_x(outline, x, centre=(0.0, 0.0)):
    """A (z, y) outline seen from the side; `centre` is (y, z)."""
    return [(x, y + centre[0], z + centre[1]) for z, y in outline]


# ---------------------------------------------------------------------------------------------------- faces

class Side(kit.Face):
    """A face to paint, which also knows where each of its pixels is: `where(x, y)` is a pixel's middle."""

    def where(self, x, y):
        return add(add(self.origin, self.right, x + 0.5), self.below, y + 0.5)


class Facet:
    """One flat four-cornered face, its corners counterclockwise from outside, with its texture coordinates."""

    def __init__(self, part, points, flat, lods, name):
        self.part, self.points, self.flat, self.lods, self.name = part, tuple(points), tuple(flat), lods, name
        self.normal = normal_of(list(self.points))
        self.picture, self.uvs = None, None

    def bend(self):
        return max(abs(dot(self.normal, add(p, self.points[0], -1.0))) for p in self.points)

    def convex(self):
        n = len(self.points)
        for i in range(n):
            a, b, c = self.points[i], self.points[(i + 1) % n], self.points[(i + 2) % n]
            if dot(self.normal, cross(add(b, a, -1.0), add(c, b, -1.0))) < -1e-6:
                return False
        return True


class Solid:
    """A convex block of a part, for what is inside what: its shadows and its clearances."""

    def __init__(self, name, faces, lods):
        self.name, self.lods = name, lods
        self.planes = []
        for face in faces:
            normal = normal_of(list(face))
            self.planes.append((*normal, dot(normal, face[0])))
        points = [p for face in faces for p in face]
        self.low = tuple(min(p[i] for p in points) for i in range(3))
        self.high = tuple(max(p[i] for p in points) for i in range(3))
        self.edges = {tuple(sorted((a, b))) for face in faces for a, b in zip(face, face[1:] + face[:1]) if a != b}

    def holds(self, point, margin=0.0):
        x, y, z = point
        for a, b, c, d in self.planes:
            if a * x + b * y + c * z > d - margin:
                return False
        return True

    def near(self, low, high, reach):
        return all(self.low[i] - reach < high[i] and self.high[i] + reach > low[i] for i in range(3))


# A lit area the renderer draws over the mesh. `step` is the share of a full charge from which a capacitor cell lights;
# `strengths` are its corners' shares of the light, so the heat can fade along a barrel.
Light = namedtuple("Light", "part kind points step strengths lods")

# Where a pixel looks for something close enough to shade it: how far along the surface, how far out, how much it
# counts.
SHADOW = [(math.cos(a * math.pi / 4) * r, math.sin(a * math.pi / 4) * r, out, weight)
          for r, out, weight in ((0.8, 0.5, 1.0), (1.8, 1.2, 0.8), (3.2, 2.4, 0.6)) for a in range(8)]
SHADOW_TOTAL = sum(weight for *_, weight in SHADOW)
SHADOW_DEPTH = 0.62


class Turret:
    """A turret as a list of convex solids by part, each lofted between two outlines."""

    def __init__(self, grade, trunnion, barrels, muzzle, barrel_start, sleeve_end, brake_length, dish=None, atlas=128):
        self.grade, self.colours = grade, kit.PALETTES[grade]
        self.trunnion, self.barrels, self.muzzle, self.dish = trunnion, tuple(barrels), muzzle, dish
        self.barrel_start, self.sleeve_end, self.brake_length = barrel_start, sleeve_end, brake_length
        self.atlas = atlas
        self.solids = {part: [] for part in ("house", "cradle", "barrel", "dish")}
        self.shapes, self.lights, self.left_out, self._built = [], [], [], None

    # ----------------------------------------------------------------------------------------------- building

    def loft(self, part, low, high, paint, lods=ALL, skip=(), mirror=False, name="", ghost=False, hollow=()):
        """Adds the solid between two outlines with the same number of corners.

        `paint` is a function given a `Side` that returns a `kit.Paint`, or a dict of them by "low", "high", direction
        (for a face that looks almost straight that way), "side" or "all". `skip` names faces that nothing can see,
        and `hollow` those that are open, with faces of their own drawn inside: a dish, a well.
        `mirror` adds the same solid on the other side of the turret, sharing its pixels. A `ghost` casts no shadow
        and counts for no clearance.
        """
        low, high = [tuple(map(float, p)) for p in low], [tuple(map(float, p)) for p in high]
        middle = [sum(p[i] for p in high) - sum(p[i] for p in low) for i in range(3)]
        flat = low if len({p for p in low}) > 2 else high
        if dot(normal_of(flat), middle) < 0:
            low, high = low[::-1], high[::-1]
        n = len(low)
        faces = [((low[i], low[(i + 1) % n], high[(i + 1) % n], high[i]), i) for i in range(n)]
        faces += [(tuple(low[::-1]), "low"), (tuple(high), "high")]
        faces = [(face, key) for face, key in faces if len(set(face)) > 2]
        if not ghost:
            self.solids[part].append(Solid(name, [list(dict.fromkeys(face)) for face, _ in faces], lods))
            if mirror:
                self.solids[part].append(Solid(name, [[(-x, y, z) for x, y, z in dict.fromkeys(face)][::-1]
                                                      for face, _ in faces], lods))
        for face, key in faces:
            normal = normal_of(list(face))
            direction = self._direction(normal)
            square = direction if dot(normal, kit.NORMALS[direction]) > 0.9 else None
            if key in hollow or ("side" in hollow and isinstance(key, int)):
                continue
            if key in skip or square in skip or ("side" in skip and isinstance(key, int)):
                self.left_out.append((part, face, lods, f"{name} {direction}"))
                if mirror:
                    self.left_out.append((part, tuple((-x, y, z) for x, y, z in reversed(face)), lods,
                                          f"{name} {direction} mirrored"))
                continue
            chosen = paint
            if isinstance(paint, dict):
                keys = (key, square) + (("side",) if isinstance(key, int) else ()) + ("all",)
                chosen = next(paint[k] for k in keys if k in paint)
            self.shapes.append((part, face, direction, chosen, lods, mirror, f"{name} {key}"))
        self._built = None
        return self

    def box(self, part, start, end, paint, **options):
        (x0, y0, z0), (x1, y1, z1) = start, end
        return self.loft(part, at_y(rect(x0, z0, x1, z1), y0), at_y(rect(x0, z0, x1, z1), y1), paint, **options)

    def face(self, part, points, paint, lods=ALL, mirror=False, name=""):
        """Adds one flat face by itself, its corners counterclockwise from outside, such as the hollow of a dish."""
        points = [tuple(map(float, p)) for p in points]
        self.shapes.append((part, tuple(points), self._direction(normal_of(points)), paint, lods, mirror, name))
        self._built = None
        return self

    def light(self, part, kind, points, step=0.0, strengths=(1.0, 1.0, 1.0, 1.0), lods=CLOSE, mirror=False, lift=0.04):
        """A lit area just off a surface, its corners counterclockwise from outside.

        @param lift how far off; 0 when the corners are off it already, as a ring's are so that its sides still meet
        """
        points = [tuple(map(float, p)) for p in points]
        normal = normal_of(points)
        points = [add(p, normal, lift) for p in points]
        self.lights.append(Light(part, kind, tuple(points), step, tuple(strengths), lods))
        if mirror:
            self.lights.append(Light(part, kind, tuple((-x, y, z) for x, y, z in reversed(points)), step,
                                     tuple(reversed(strengths)), lods))
        return self

    @staticmethod
    def _direction(normal):
        return max(kit.DIRECTIONS, key=lambda d: dot(normal, kit.NORMALS[d]) + (0.01 if d in ("up", "down") else 0))

    # ----------------------------------------------------------------------------------------------- painting

    def _frame(self, face, direction):
        """A face's own right and down on the page, as seen from outside, and its extent along them."""
        normal = normal_of(list(face))
        guide = {"up": (0.0, 0.0, 1.0), "down": (0.0, 0.0, -1.0)}.get(direction, (0.0, -1.0, 0.0))
        below = unit(add(guide, normal, -dot(guide, normal)))
        right = cross(normal, below)
        right = tuple(-r for r in right) if dot(cross(right, below), normal) > 0 else right
        us, vs = [dot(p, right) for p in face], [dot(p, below) for p in face]
        width, height = (max(1, math.ceil(max(a) - min(a) - 1e-6)) for a in (us, vs))
        u0 = (min(us) + max(us) - width) / 2
        v0 = (min(vs) + max(vs) - height) / 2
        origin = add(add(add((0.0, 0.0, 0.0), right, u0), below, v0), normal, dot(normal, face[0]))
        return right, below, origin, width, height

    def _painted(self, part, face, direction, paint):
        right, below, origin, width, height = self._frame(face, direction)
        side = Side(direction, width, height, self.grade, 1)
        side.right, side.below, side.origin, side.normal = right, below, origin, normal_of(list(face))
        picture = paint(side)
        if (picture.width, picture.height) != (width, height):
            raise ValueError(f"{self.grade}: a {direction} {width}x{height} face was painted "
                             f"{picture.width}x{picture.height}")
        normal = normal_of(list(face))
        reach = max(r for *_, r, _ in SHADOW) + 3.2
        low = tuple(min(p[i] for p in face) for i in range(3))
        high = tuple(max(p[i] for p in face) for i in range(3))
        around = [s for s in self._shaders(part) if s.near(low, high, reach)]
        rows = []
        for y in range(height):
            row = []
            for x in range(width):
                pixel, spot = picture.rows[y][x], side.where(x, y)
                dark = 0.0
                for a, b, out, weight in SHADOW:
                    at = add(add(add(spot, right, a), below, b), normal, out)
                    if (part == "house" and at[1] < 0) or any(s.holds(at, 0.02) for s in around):
                        dark += weight
                level = 1.0 - SHADOW_DEPTH * (dark / SHADOW_TOTAL) ** 0.9 if pixel[3] == 255 else 1.0
                row.append(tuple(int(round(c * level)) for c in pixel[:3]) + (255,))
            rows.append(tuple(row))
        uvs = [(dot(add(p, origin, -1.0), right), dot(add(p, origin, -1.0), below)) for p in face]
        return tuple(rows), uvs

    def _shaders(self, part):
        """What casts a corner shadow on a part: the part itself, and on the house the drum the guns turn on."""
        solids = [s for s in self.solids[part] if s.lods & NEAR]
        if part == "house":
            solids += [self._moved(solid, self.trunnion) for solid in self.solids["cradle"] if solid.name == "rotor"]
        return solids

    @staticmethod
    def _moved(solid, by):
        copy = Solid.__new__(Solid)
        copy.name, copy.lods, copy.edges = solid.name, solid.lods, solid.edges
        copy.planes = [(a, b, c, d + a * by[0] + b * by[1] + c * by[2]) for a, b, c, d in solid.planes]
        copy.low, copy.high = add(solid.low, by), add(solid.high, by)
        return copy

    def _build(self):
        if self._built:
            return self._built
        facets, pictures = [], {}
        for part, face, direction, paint, lods, mirror, name in self.shapes:
            picture, uvs = self._painted(part, face, direction, paint)
            pictures.setdefault(picture, len(pictures))
            corners = list(zip(face, uvs))
            for quad in self._quads(corners):
                facet = Facet(part, [p for p, _ in quad], [uv for _, uv in quad], lods, name)
                facet.picture = picture
                facets.append(facet)
                if mirror:
                    other = [((-p[0], p[1], p[2]), uv) for p, uv in reversed(quad)]
                    facet = Facet(part, [p for p, _ in other], [uv for _, uv in other], lods, name + " mirrored")
                    facet.picture = picture
                    facets.append(facet)
        places = self._pack(pictures)
        for facet in facets:
            x, y = places[facet.picture]
            facet.uvs = tuple(((u + x) / self.atlas, (v + y) / self.atlas) for u, v in facet.flat)
        self._built = facets, places
        return self._built

    @staticmethod
    def _quads(corners):
        """A flat outline as four-cornered faces; a triangle's last corner is given twice."""
        out = []
        for i in range(1, len(corners) - 1, 2):
            quad = [corners[0], corners[i], corners[i + 1], corners[min(i + 2, len(corners) - 1)]]
            out.append(quad)
        return out

    def _pack(self, pictures):
        order = sorted(pictures, key=lambda p: (-len(p), -len(p[0]), pictures[p]))
        places, x, y, shelf = {}, 0, 0, 0
        for picture in order:
            width, height = len(picture[0]), len(picture)
            if x + width > self.atlas:
                x, y, shelf = 0, y + shelf, 0
            if y + height > self.atlas:
                area = sum(len(p) * len(p[0]) for p in pictures)
                raise ValueError(f"{self.grade}: its faces need {area} pixels and do not fit {self.atlas} square")
            places[picture] = (x, y)
            x, shelf = x + width, max(shelf, height)
        return places

    # ---------------------------------------------------------------------------------------------- the result

    def facets(self, lod=ALL):
        return [facet for facet in self._build()[0] if facet.lods & lod]

    def count(self, lod):
        """How many faces the renderer submits at a level of detail, every barrel counted."""
        return sum(len(self.barrels) if facet.part == "barrel" else 1 for facet in self.facets(lod))

    def texture(self):
        rows = [[kit.solid(self.colours.steel)] * self.atlas for _ in range(self.atlas)]
        for picture, (x, y) in self._build()[1].items():
            for dy, line in enumerate(picture):
                rows[y + dy][x:x + len(line)] = line
        return rows

    def json(self):
        """The mesh as `FlakTurretMesh` reads it. A face is its levels of detail, then x, y, z, u, v for each corner."""
        def number(value, places):
            value = round(value, places) + 0.0
            return int(value) if value == int(value) else value

        def face(facet):
            out = [facet.lods]
            for (x, y, z), (u, v) in zip(facet.points, facet.uvs):
                out += [number(x, 4), number(y, 4), number(z, 4), number(u, 6), number(v, 6)]
            return out

        parts = {}
        for facet in self.facets():
            parts.setdefault(facet.part, []).append(face(facet))
        lights = [{"part": light.part, "kind": light.kind, "step": light.step, "levels": light.lods,
                   "corners": [number(v, 4) for p, s in zip(light.points, light.strengths) for v in (*p, s)]}
                  for light in self.lights]
        mesh = {"version": 1, "texture": f"voidcraft:block/{texture_name(self.grade)}",
                "trunnion": [number(v, 4) for v in self.trunnion]}
        if self.dish:
            mesh["dish"] = [number(v, 4) for v in self.dish]
        mesh.update(muzzle=number(self.muzzle, 4), ports=number(self.brake_length / 2, 4),
                    barrels=[[number(v, 4) for v in b] for b in self.barrels])
        head = json.dumps(mesh, indent=2)[:-2]
        body = ",\n".join(f'    "{part}": [\n' + ",\n".join(f"      {json.dumps(f)}" for f in faces) + "\n    ]"
                          for part, faces in parts.items())
        lit = ",\n".join(f"    {json.dumps(light)}" for light in lights)
        return f'{head},\n  "parts": {{\n{body}\n  }},\n  "lights": [\n{lit}\n  ]\n}}\n'.encode("utf-8")

    # ------------------------------------------------------------------------------------------------- posing

    def raised(self, point, elevation, pivot=None):
        """A cradle point with the guns at an elevation, in the turret's frame."""
        pivot = pivot or self.trunnion
        c, s = math.cos(math.radians(elevation)), math.sin(math.radians(elevation))
        x, y, z = point
        return x + pivot[0], y * c + z * s + pivot[1], z * c - y * s + pivot[2]

    def places(self, part, elevation, recoil=0.0):
        """The ways a part is drawn: a function from its own points to the turret's frame for each."""
        if part == "house":
            return [lambda p: p]
        if part == "cradle":
            return [lambda p: self.raised(p, elevation)]
        if part == "dish":
            return [lambda p: self.raised(p, elevation, self.dish)] if self.dish else []
        return [lambda p, b=b: self.raised((p[0] + b[0], p[1] + b[1], p[2] - recoil), elevation)
                for b in self.barrels]

    def posed(self, lod, elevation, recoil=0.0):
        """Every face at a level of detail in the turret's frame, as (points, facet)."""
        out = []
        for facet in self.facets(lod):
            for place in self.places(facet.part, elevation, recoil):
                out.append(([place(p) for p in facet.points], facet))
        return out

    def swept(self, part, lowest):
        """Every corner of a part over the whole of its elevation."""
        angles = [lowest] if part == "house" else range(int(lowest), 91, 5)
        return [place(p) for angle in angles for place in self.places(part, angle)
                for facet in self.facets() if facet.part == part for p in facet.points]

    def edge_points(self, part, elevation, recoil=0.0, step=0.5, lod=ALL):
        out = []
        for solid in self.solids[part]:
            if not solid.lods & lod:
                continue
            for a, b in sorted(solid.edges):
                count = max(1, math.ceil(math.dist(a, b) / step))
                for i in range(count + 1):
                    t = i / count
                    point = tuple(a[k] + (b[k] - a[k]) * t for k in range(3))
                    out += [place(point) for place in self.places(part, elevation, recoil)]
        return out

    def collisions(self, elevation, recoil):
        """Where the guns are inside the house at an elevation, as (house solid, point)."""
        found = []
        for part in ("cradle", "barrel"):
            for back in (0.0, recoil) if part == "barrel" else (0.0,):
                for lod in (NEAR, MID, FAR):
                    house = [s for s in self.solids["house"] if s.lods & lod]
                    for point in self.edge_points(part, elevation, back, lod=lod):
                        found += [(s.name, tuple(round(v, 2) for v in point)) for s in house if s.holds(point, 0.02)]
        return found[:5]

    def see_through(self, lod, elevation, recoil, size=72):
        """The views from which the inside of the turret shows: the nearest face there is seen from behind."""
        faces = [points for points, _ in self.posed(lod, elevation, recoil)]
        faces.append([(-7, 0, 7), (7, 0, 7), (7, 0, -7), (-7, 0, -7)])
        found = []
        for yaw in range(0, 360, 45):
            for pitch in (8, 35, 70):
                holes = _holes(faces, math.radians(yaw + 11), math.radians(pitch), size)
                if holes > 3:
                    found.append(f"from {yaw + 11} degrees round and {pitch} up: {holes} pixels")
        return found


    def seen_missing(self, lod, elevation, recoil):
        """Which faces the lofts left out somebody can see in a pose: where a part overhangs what is under it."""
        drawn = [points for points, _ in self.posed(lod, elevation, recoil)] + [RING_UNDER]
        left_out = [(name, [place(p) for p in face]) for part, face, lods, name in self.left_out if lods & lod
                    for place in self.places(part, elevation, recoil)]
        return kit.seen_missing(drawn, left_out)


# The traverse ring the turntable stands on, as somebody looking up from under it would meet it.
RING_UNDER = tuple(p for p in sorted(at_y(rounded(7.6), 0.0), key=lambda p: math.atan2(p[2], p[0])))


def _holes(faces, yaw, pitch, size):
    """How many pixels of a flat picture of some faces show the back of one, with nothing in front."""
    forward = (-math.sin(yaw) * math.cos(pitch), -math.sin(pitch), -math.cos(yaw) * math.cos(pitch))
    right = (math.cos(yaw), 0.0, -math.sin(yaw))
    up = cross(right, forward)
    points = [[(dot(p, right), dot(p, up), dot(p, forward)) for p in face] for face in faces]
    low = [min(p[i] for face in points for p in face) for i in (0, 1)]
    high = [max(p[i] for face in points for p in face) for i in (0, 1)]
    scale = size / max(high[0] - low[0], high[1] - low[1])
    depth, back = {}, {}
    for face in points:
        face = [((x - low[0]) * scale, (y - low[1]) * scale, z) for x, y, z in face]
        for a, b, c in ((face[0], face[1], face[2]), (face[0], face[2], face[3]))[:len(face) - 2]:
            area = (b[0] - a[0]) * (c[1] - a[1]) - (c[0] - a[0]) * (b[1] - a[1])
            if abs(area) < 1e-9:
                continue
            for py in range(max(0, math.ceil(min(a[1], b[1], c[1]) - 0.5)), math.ceil(max(a[1], b[1], c[1]) - 0.5)):
                for px in range(max(0, math.ceil(min(a[0], b[0], c[0]) - 0.5)),
                                math.ceil(max(a[0], b[0], c[0]) - 0.5)):
                    x, y = px + 0.5, py + 0.5
                    s = ((x - a[0]) * (c[1] - a[1]) - (c[0] - a[0]) * (y - a[1])) / area
                    t = ((b[0] - a[0]) * (y - a[1]) - (x - a[0]) * (b[1] - a[1])) / area
                    if s < -1e-6 or t < -1e-6 or s + t > 1 + 1e-6:
                        continue
                    z = a[2] + s * (b[2] - a[2]) + t * (c[2] - a[2])
                    at = (px, py)
                    if z < depth.get(at, math.inf) - 1e-4:
                        depth[at], back[at] = z, area < 0
    return sum(1 for hidden in back.values() if hidden)


def texture_name(grade):
    return f"flak_cannon_turret_{grade}"


# ------------------------------------------------------------------------------------------------- painting

INK = kit.rgb("#15171A")


def armour(colour, salt=0, seam=None, bolts=False):
    """An armour plate: a lit top edge, a shaded bottom one, a slight fall of light between, and little grain.

    @param seam the row a weld seam runs along
    @param bolts whether a bolt holds each corner, on a plate large enough to need them
    """
    def paint(side):
        w, h = side.width, side.height
        picture = kit.Paint(w, h, colour)
        for y in range(h):
            for x in range(w):
                fall = 5 - 12 * y / max(1, h - 1)
                picture.rows[y][x] = kit.shift(colour, fall + 2.2 * kit.grain(x, y, salt))
        if h > 2:
            for x in range(w):
                picture.rows[0][x] = kit.shift(colour, 24)
                picture.rows[h - 1][x] = kit.shift(colour, -24)
        if w > 3:
            for y in range(1, h - 1):
                picture.rows[y][0] = kit.shift(colour, 9)
                picture.rows[y][w - 1] = kit.shift(colour, -15)
        if seam is not None and 1 < seam < h - 2:
            for x in range(1, w - 1):
                picture.rows[seam][x] = kit.shift(colour, -30)
                picture.rows[seam + 1][x] = kit.shift(colour, 14)
        if bolts and w >= 5 and h >= 4:
            kit.bolts(picture, colour)
        return picture
    return paint


def flat(colour, salt=0):
    """A dark surface nobody looks at: grain, no edges."""
    return lambda side: kit.Paint(side.width, side.height, colour).grained(salt=salt)


def art(lines, colours):
    """A face drawn pixel by pixel: a letter a pixel, by its colour. The face must be the drawing's size."""
    def paint(side):
        if (side.width, side.height) != (len(lines[0]), len(lines)):
            raise ValueError(f"a drawing of {len(lines[0])}x{len(lines)} on a face of {side.width}x{side.height}")
        picture = kit.Paint(side.width, side.height, INK)
        for y, line in enumerate(lines):
            for x, letter in enumerate(line):
                picture.rows[y][x] = kit.shift(colours[letter], 1.6 * kit.grain(x, y, 5))
        return picture
    return paint


def banded(colour, mark, rows, salt=0, bright=None):
    """A plate with the class's mark across it in the rows given, from edge to edge so it runs round the house."""
    def paint(side):
        picture = armour(colour, salt)(side)
        for low, high, tone in rows:
            for y in range(max(0, low), min(side.height, high)):
                for x in range(side.width):
                    picture.rows[y][x] = kit._base.tint(mark if tone else bright, picture.rows[y][x], 0.9)
        return picture
    return paint


def grille(colour, dark, margin=1, across=False):
    """A cooling grille: lit slats with dark gaps, in a frame. `across` runs the slats up the face."""
    def paint(side):
        w, h = side.width, side.height
        picture = armour(colour, 7)(side)
        for y in range(margin, h - margin):
            for x in range(margin, w - margin):
                step = x - margin if across else y - margin
                picture.rows[y][x] = kit.shift(dark, 34 if step % 2 == 0 else 0)
        return picture
    return paint


def warned(colour, rows, salt=0, slope=1):
    """A plate with a warning strip in the rows given, for an edge a crew must keep clear of."""
    def paint(side):
        picture = armour(colour, salt)(side)
        for y in range(rows[0], min(side.height, rows[1])):
            for x in range(side.width):
                picture.rows[y][x] = kit.shift(kit.POWER if (x + slope * y) % 4 < 2 else INK, 2 * kit.grain(x, y, 9))
        return picture
    return paint


def along(colour, stripes=(), salt=0, fade=None):
    """A barrel's or sleeve's side: steel, with stripes round it at distances from the trunnion.

    @param stripes (from, to, colour) bands along the bore
    @param fade (from, to, colour): the steel turns to this colour between two distances, where the shot scorches it
    """
    def paint(side):
        picture = kit.Paint(side.width, side.height, colour)
        for y in range(side.height):
            for x in range(side.width):
                z, tone = side.where(x, y)[2], colour
                if fade:
                    share = max(0.0, min(1.0, (z - fade[0]) / (fade[1] - fade[0])))
                    tone = tuple(a + (b - a) * share for a, b in zip(colour, fade[2]))
                for low, high, stripe in stripes:
                    if low <= z < high:
                        tone = stripe
                picture.rows[y][x] = kit.shift(tone, 2.2 * kit.grain(x, y, salt))
        return picture
    return paint


def ported(colour, trim, start, end):
    """A muzzle brake's side: a ring at each end, and two ports in the flanks that throw the gas out sideways."""
    def paint(side):
        picture = along(colour, [(start, start + 1, trim), (end - 1, end + 0.1, trim)], 16)(side)
        if abs(side.normal[0]) > 0.5:
            for y in range(side.height):
                for x in range(side.width):
                    if start + 1 <= side.where(x, y)[2] < end - 1 and int(side.where(x, y)[2] - start) % 2 == 1:
                        picture.put(x, y, kit.shift(INK, 10))
        return picture
    return paint


def slotted(paint, colour):
    """A paint with a dark slot down the middle of each chamfer, where the capacitor cells sit."""
    def slot(side):
        picture = paint(side)
        if min(abs(side.normal[0]), abs(side.normal[2])) > 0.4:
            middle = side.width // 2
            picture.rect(middle - 1, 0, middle + 1, 4, colour)
        return picture
    return slot


# --------------------------------------------------------------------------------------------- shared parts

CELL_STEPS = (0.0, 0.33, 0.66)
HEAT_STEPS = {0.4: "#C8281E", 0.72: "#FF8028", 1.0: "#FFE68C"}
"""How hot a barrel is along its last pixels, and how the previews paint that: dull red, orange, then yellow at the
muzzle. The rest of it stays steel."""


def between(a, b, share):
    return tuple(p + (q - p) * share for p, q in zip(a, b))


def lamp(low, high, start, end, half):
    """A lit slot up the middle of a sloped plate: from the share `start` to `end` of the way up it.

    @param low the plate's bottom edge, left corner first as seen from outside; `high` is its top edge the same way
    """
    along = unit(add(low[1], low[0], -1.0))
    foot, head = between(*low, 0.5), between(*high, 0.5)
    a, b = between(foot, head, start), between(foot, head, end)
    return [add(a, along, -half), add(a, along, half), add(b, along, half), add(b, along, -half)]


def guns(gun, sleeve, barrel, brake, thick, wide, paints):
    """The barrels of a turret: a round one with a slotted muzzle brake up close, plain square ones further off.

    @param sleeve where the barrel leaves its sleeve; the renderer draws the part of it inside too, for the recoil
    @param barrel the distance the barrel starts at, and `brake` where its brake does
    @param thick half the barrel's width, and `wide` half the brake's
    @param paints the barrel's, the brake's and the bore's paint, and the whole barrel's from far off
    """
    tube, body, mouth, distant = paints
    end = gun.muzzle
    gun.loft("barrel", at_z(rounded(thick), barrel), at_z(rounded(thick), end - 0.1), tube, NEAR, ("low", "high"),
             name="barrel")
    gun.loft("barrel", at_z(rounded(wide), brake), at_z(rounded(wide), end), {"side": body, "low": body, "high": mouth},
             NEAR, name="brake")
    half = thick * 0.95
    gun.loft("barrel", at_z(rect(-half, -half, half, half), barrel), at_z(rect(-half, -half, half, half), end - 0.1),
             tube, MID, ("low", "high"), name="far barrel")
    half = wide * 0.95
    gun.loft("barrel", at_z(rect(-half, -half, half, half), brake), at_z(rect(-half, -half, half, half), end),
             {"side": body, "low": body, "high": mouth}, MID, name="far brake")
    half = max(thick * 1.1, 1.51)
    gun.loft("barrel", at_z(rect(-half, -half, half, half), barrel), at_z(rect(-half, -half, half, half), end),
             {"side": distant, "high": mouth}, FAR, ("low",), name="distant barrel")
    ring, collar = rounded(thick + 0.09), rounded(wide + 0.09)
    middle = (brake + end) / 2
    lengths = (ring, brake - min(2.5, (brake - sleeve) / 2), brake), (collar, brake, middle), (collar, middle, end)
    for ((outline, z0, z1), strength), i in itertools.product(zip(lengths, HEAT_STEPS), range(8)):
        (x0, y0), (x1, y1) = outline[i - 1], outline[i]
        gun.light("barrel", "heat", [(x0, y0, z0), (x0, y0, z1), (x1, y1, z1), (x1, y1, z0)], strengths=(strength,) * 4,
                  lift=0)


# ------------------------------------------------------------------------------------------ the supercapital

def supercapital():
    """Low and wide: two armoured cheeks with an ammunition drum on each, and four heavy barrels between them."""
    c = kit.PALETTES[SUPER]
    gun = Turret(SUPER, trunnion=(0, 7, 0), barrels=[(-2.25, 2.25), (2.25, -2.25), (2.25, 2.25), (-2.25, -2.25)],
                 muzzle=23.0, barrel_start=11.3, sleeve_end=13.0, brake_length=4.5)
    steel, plate, dark, pit = c.steel, c.plate, c.dark, flat(c.recess, 3)
    letters = {".": dark, "#": steel, "o": c.recess, "+": c.trim, "p": plate, "a": kit.POWER, "k": INK, "v": c.mark}

    # The turntable, and the jaw that flares out over it with the class's two bands either side of its edge.
    gun.loft("house", at_y(rounded(7.3), 0), at_y(rounded(7.3), 1.2), {"side": armour(dark, 1), "high": pit}, ALL,
             ("low",), name="turntable")
    jaw = banded(plate, c.mark, [(0, 2, 1)], 2)
    crown = slotted(banded(plate, c.mark, [(4, 6, 1)], 4), c.recess)
    low = [(4.5, 5.0), (6.3, 3.2), (6.3, -3.2), (4.5, -5.0)]
    wide = [(4.5, 5.9), (7.4, 3.0), (7.4, -3.0), (4.5, -5.9)]
    top = [(4.5, 4.3), (6.0, 2.8), (6.0, -2.8), (4.5, -4.3)]
    gun.loft("house", at_y(low, 1.2), at_y(wide, 4.6), {"side": jaw, "west": pit}, skip=("low", "high"), mirror=True,
             name="jaw cheek")
    gun.loft("house", at_y(wide, 4.6), at_y(top, 9.5), {"side": crown, "high": armour(plate, 5), "west": pit},
             skip=("low",), mirror=True, name="cheek")
    gun.loft("house", at_y([(-4.5, 5.0), (-2.7, 6.8), (2.7, 6.8), (4.5, 5.0), (4.5, 4.9), (-4.5, 4.9)], 1.2),
             at_y([(-4.5, 5.9), (-3.0, 7.4), (3.0, 7.4), (4.5, 5.9), (4.5, 5.2), (-4.5, 5.2)], 4.6),
             {"side": jaw, "north": pit, "high": warned(plate, (0, 3))}, skip=("low", "east", "west"), name="glacis")
    for step, start in zip(CELL_STEPS, (0.335, 0.525, 0.717)):
        front = lamp([(4.5, 4.6, 5.9), (7.4, 4.6, 3.0)], [(4.5, 9.5, 4.3), (6.0, 9.5, 2.8)], start, start + 0.14, 0.6)
        back = [(x, y, -z) for x, y, z in reversed(front)]
        gun.light("house", "charge", front, step, mirror=True).light("house", "charge", back, step, mirror=True)

    # The bustle behind the guns: magazine, cooling and the rangefinder.
    back_low = [(4.5, -5.0), (2.7, -6.8), (-2.7, -6.8), (-4.5, -5.0), (-4.5, -4.4), (4.5, -4.4)]
    back_wide = [(4.5, -5.9), (3.0, -7.4), (-3.0, -7.4), (-4.5, -5.9), (-4.5, -4.4), (4.5, -4.4)]
    back_top = [(4.5, -5.0), (3.3, -6.2), (-3.3, -6.2), (-4.5, -5.0), (-4.5, -4.4), (4.5, -4.4)]
    gun.loft("house", at_y(back_low, 1.2), at_y(back_wide, 4.6), {"side": jaw, "south": pit},
             skip=("low", "high", "east", "west"), name="bustle jaw")
    gun.loft("house", at_y(back_wide, 4.6), at_y(back_top, 9.0),
             {"side": banded(plate, c.mark, [(3, 5, 1)], 4), "north": grille(steel, c.recess), "south": pit,
              "high": armour(plate, 5)}, skip=("low",), name="bustle")
    gun.box("house", (-5.0, 9.0, -6.2), (5.0, 11.4, -4.4), armour(steel, 8), name="far rangefinder", lods=MID)
    gun.box("house", (-3.2, 9.0, -6.2), (3.2, 11.0, -4.7), armour(steel, 8), name="rangefinder", lods=NEAR,
            skip=("down", "east", "west"))
    gun.box("house", (3.2, 9.0, -6.2), (5.0, 11.8, -4.2),
            {"all": armour(plate, 9), "south": art(["pp", "oo", "pp"], letters)}, name="rangefinder end", lods=NEAR,
            mirror=True)
    gun.light("house", "track", [(3.2, 9.8, -4.2), (5.0, 9.8, -4.2), (5.0, 10.8, -4.2), (3.2, 10.8, -4.2)], mirror=True)

    # An ammunition drum high on each cheek, where the crew can change it from the deck.
    drum = [".++++.", "+####+", "+#oo#+", "+#oo#+", "+####+", ".++++."]
    gun.loft("house", at_x(rounded(3.0), 4.6, (7.7, 0)), at_x(rounded(3.0), 7.3, (7.7, 0)),
             {"side": armour(steel, 10), "high": art(drum, letters)}, NEAR, ("low",), True, "drum")
    gun.face("house", [(4.6, 9.5, -2.44), (4.6, 9.5, 2.44), (4.6, 10.7, 1.24), (4.6, 10.7, -1.24)], armour(steel, 10),
             NEAR, True, "drum inside")
    gun.box("house", (4.6, 4.8, -2.8), (7.2, 9.5, 2.8), armour(steel, 10), lods=MID, skip=("west", "down"), mirror=True,
            name="far drum")

    # The guns: a drum on the trunnion, the receiver with the recoil gear on its back, four sleeves in a clamp.
    gun.loft("cradle", at_x(rounded(4.0), -4.45), at_x(rounded(4.0), 4.45), {"side": armour(steel, 11), "all": pit},
             NEAR, name="rotor")
    gun.loft("cradle", at_x([(2.0, 3.9), (4.3, 0), (2.0, -3.9), (-2.0, -3.9), (-4.3, 0), (-2.0, 3.9)], -4.45),
             at_x([(2.0, 3.9), (4.3, 0), (2.0, -3.9), (-2.0, -3.9), (-4.3, 0), (-2.0, 3.9)], 4.45),
             {"side": armour(steel, 11), "all": pit}, MID, name="far rotor")
    def body(half, top, bottom):
        chin = half - (bottom - 1) * 0.6
        return [(-half, top), (-half, -1), (-chin, -bottom), (chin, -bottom), (half, -1), (half, top)]
    gun.loft("cradle", at_z(body(4.45, 3.9, 3.4), 1.6), at_z(body(4.2, 4.2, 3.6), 7.0),
             {"side": armour(plate, 12, bolts=True), "up": grille(plate, c.recess, 1), "high": flat(dark, 13)}, CLOSE,
             ("low",), name="receiver")
    gun.box("cradle", (-1.0, 3.4, 5.4), (1.0, 5.0, 11.4),
            {"all": along(c.trim, [(6, 7, steel), (9, 10, steel)], 6), "south": armour(c.trim)}, lods=NEAR,
            name="recoil gear")
    gun.box("cradle", (-4.2, -4.2, 8.6), (4.2, 4.2, 10.0), armour(plate, 7, bolts=True), lods=CLOSE, name="clamp")
    for x, y in sorted(gun.barrels):
        side = along(kit.shift(steel, 12)[:3], [(7, 8, dark), (11, 12, dark), (12, 13.1, c.trim)], 14)
        behind = ("low",) if y > 0 else ()
        gun.loft("cradle", at_z(rounded(1.9), 7.0, (x, y)), at_z(rounded(1.9), 13.0, (x, y)),
                 {"side": side, "high": flat(c.recess, 2), "low": flat(dark)}, NEAR, behind, name="sleeve")
        square = rect(-1.8, -1.8, 1.8, 1.8)
        gun.loft("cradle", at_z(square, 7.0, (x, y)), at_z(square, 13.0, (x, y)),
                 {"side": side, "high": flat(c.recess, 2), "low": flat(dark)}, MID, behind, name="far sleeve")
    gun.box("cradle", (-4.1, -3.76, -1.2), (4.1, 4.1, 13.0), armour(steel, 14), lods=FAR, name="distant guns")
    tube = along(kit.shift(dark, 22)[:3], [(15, 16, steel)], 15, fade=(16, 19, kit.rgb("#3A2C2E")))
    brake = ported(steel, c.trim, 18.5, 23.0)
    muzzle = art([".++.", "+kk+", "+kk+", ".++."], {"+": kit.shift(c.trim, -34), ".": steel, "k": INK})
    guns(gun, 13.0, 11.3, 18.5, 1.35, 1.95,
         (tube, brake, muzzle, along(kit.shift(dark, 22)[:3], [(18.5, 24, kit.shift(steel, 30)[:3])], 15)))
    return gun


# --------------------------------------------------------------------------------------------- the strategic

def strategic():
    """Tall and caged: a frame of lit rails either side of one armoured jacket with five barrels in it."""
    c = kit.PALETTES[STRAT]
    gun = Turret(STRAT, trunnion=(0, 8, 0.7), dish=(0, 19.8, -4.8), muzzle=27.0, barrel_start=15.9, sleeve_end=16.0,
                 brake_length=4.5,
                 barrels=[(-3.7, 1.9), (3.7, 1.9), (-1.85, -1.9), (1.85, -1.9), (0.0, 1.9)])
    steel, plate, dark, pit = kit.shift(c.steel, 12)[:3], c.plate, c.dark, flat(c.recess, 3)
    pale = kit.shift(plate, 26)[:3]
    letters = {".": dark, "#": steel, "o": c.recess, "+": c.trim, "=": plate, "m": c.mark, "a": kit.POWER, "k": INK}

    ring = octagon(7.35, 7.35, 4.35)
    gun.loft("house", at_y(ring, 0), at_y(ring, 1.2), {"side": armour(dark, 1)}, skip=("low", "high"), name="turntable")
    # The hull ring with the lit belt: the class's cyan with a bright seam, and its diamond in front and behind.
    lit = banded(dark, c.mark, [(0, 2, 1), (2, 3, 0), (3, 4, 1)], 2, bright=c.core)

    def belted(side):
        picture = lit(side)
        if abs(side.normal[2]) > 0.9:
            middle = side.width // 2
            for y, half in ((0, 1), (1, 2), (2, 2), (3, 1)):
                picture.rect(middle - half, y, middle + half, y + 1, c.mark_dark)
        return picture
    gun.loft("house", at_y(ring, 1.2), at_y(ring, 6.0), {"side": belted}, skip=("low",), hollow=("high",), name="belt",
             ghost=True)
    gun.loft("house", at_y(ring, 1.2), at_y(ring, 6.0), pit, FAR, ("low", "side"), name="far deck", ghost=True)
    # The well the guns hang in: the belt is solid round it.
    x, front, back = 5.5, 4.85, -4.3
    for plan, top, both in (([(x, front), (7.35, 3.0), (7.35, -3.0), (x, -front)], armour(steel, 3), True),
                            ([(-x, front), (-3.0, 7.35), (3.0, 7.35), (x, front)], warned(steel, (0, 3)), False),
                            ([(x, -front), (3.0, -7.35), (-3.0, -7.35), (-x, -front), (-x, back), (x, back)],
                             armour(steel, 3), False)):
        gun.loft("house", at_y(plan, 1.2), at_y(plan, 6.0), top, CLOSE, ("low", "side"), mirror=both, name="deck")
    gun.face("house", [(-x, 1.2, front), (x, 1.2, front), (x, 1.2, back), (-x, 1.2, back)], pit, CLOSE, name="well")
    gun.face("house", [(-x, 6, front), (x, 6, front), (x, 1.2, front), (-x, 1.2, front)], pit, CLOSE, name="well front")
    gun.face("house", [(x, 6, back), (-x, 6, back), (-x, 1.2, back), (x, 1.2, back)], pit, CLOSE, name="well back")
    gun.face("house", [(x, 1.2, front), (x, 6, front), (x, 6, back), (x, 1.2, back)], pit, CLOSE, True, "well side")

    # The cage: a yoke either side between two rails that carry the charge up, tied by a rail along the top.
    inner = 5.6
    post, width = 3.35, 1.45
    gun.face("house", [(inner, 6, post), (inner, 14, post), (inner, 14, -post), (inner, 6, -post)], flat(dark, 3),
             NEAR, True, "cage inside")
    gun.face("house", [(inner, 6, 3.85), (inner, 15.4, 3.85), (inner, 15.4, -3.85), (inner, 6, -3.85)], flat(dark, 3),
             MID | FAR, True, "far cage inside")
    yoke = armour(plate, 4, seam=2, bolts=True)
    gun.box("house", (inner, 6.0, -1.9), (6.4, 14.0, 1.9), yoke, lods=NEAR, mirror=True, name="yoke",
            skip=("up", "down", "north", "south", "west"))
    hub = ["####", "#++#", "#++#", "####"]
    gun.box("house", (6.4, 6.0, -1.7), (7.35, 9.6, 1.7), {"all": armour(steel, 10), "east": art(hub, letters)},
            lods=NEAR, skip=("west", "down"), mirror=True, name="trunnion cap")

    def rail(line):
        def paint(side):
            picture = armour(pale, 6)(side)
            if side.direction == "east":
                picture.rect(line, 1, line + 1, side.height - 1, c.mark_dark)
            return picture
        return paint
    for z in (post - width, -post):
        gun.box("house", (inner, 6.0, z), (7.0, 14.0, z + width), rail(0 if z > 0 else 1), lods=NEAR,
                skip=("up", "down", "west"), mirror=True, name="rail")
        near = z + width - 0.1 if z > 0 else z + 0.1
        a, b = (near, near - 0.8) if z > 0 else (near + 0.8, near)
        for step, y in zip(CELL_STEPS, (7.0, 9.4, 11.8)):
            gun.light("house", "charge", [(7.0, y, a), (7.0, y, b), (7.0, y + 1.8, b), (7.0, y + 1.8, a)], step,
                      mirror=True)
    gun.box("house", (inner, 14.0, -3.85), (7.0, 15.4, 3.85), armour(pale, 7), lods=NEAR, mirror=True, name="top rail")
    gun.box("house", (inner, 6.0, -3.85), (7.0, 15.4, 3.85), armour(pale, 7), lods=MID | FAR, mirror=True,
            name="far cage", skip=("west",))

    # The feed tower behind the guns, with the hoist in its back, and the dish that tracks the target.
    tower = [(3.4, -3.9), (3.4, -6.35), (2.4, -7.35), (-2.4, -7.35), (-3.4, -6.35), (-3.4, -3.9)]
    crown = [(3.7, -3.7), (3.7, -6.5), (2.7, -7.5), (-2.7, -7.5), (-3.7, -6.5), (-3.7, -3.7)]
    walls = {"side": armour(plate, 12, seam=3), "north": grille(plate, c.recess), "high": armour(steel, 13)}
    gun.loft("house", at_y(tower, 6.0), at_y(crown, 15.6), walls, NEAR, ("low", "high"), name="feed tower")
    gun.loft("house", at_y(crown, 15.6), at_y(crown, 17.0), {"side": armour(pale, 14), "all": armour(steel, 13)}, NEAR,
             ("low",), name="tower crown")
    gun.loft("house", at_y(tower, 6.0), at_y(tower, 17.0), walls, MID | FAR, ("low",), name="far tower")
    gun.box("house", (-0.9, 17.0, -5.7), (0.9, 19.8, -3.9), armour(steel, 15), skip=("down",), lods=CLOSE, name="mast")
    rim, neck = rounded(3.0), rounded(0.5)
    gun.loft("dish", at_z(neck, 0.4), at_z(rim, 1.8), armour(plate, 16), NEAR, ("low",), name="dish back",
             hollow=("high",))
    for i in range(8):
        a, b, inside, outside = rim[i - 1], rim[i], neck[i - 1], neck[i]
        gun.face("dish", [(*b, 1.8), (*a, 1.8), (*inside, 0.7), (*outside, 0.7)], armour(c.trim, 17), NEAR,
                 name="dish")
    gun.box("dish", (-0.5, -0.5, 0.35), (0.5, 0.5, 3.0), {"all": armour(steel, 1), "south": flat(c.mark)}, lods=NEAR,
            name="horn")
    gun.loft("dish", at_z(rim, 1.3), at_z(rim, 1.31), {"high": armour(c.trim, 17), "low": armour(plate, 16)}, MID,
             name="far dish", hollow=("side",))
    gun.light("dish", "track", [(-0.5, -0.5, 3.0), (0.5, -0.5, 3.0), (0.5, 0.5, 3.0), (-0.5, 0.5, 3.0)])

    # The guns: a drum on the trunnion and one jacket with a cooling sleeve between two armour bands.
    gun.loft("cradle", at_x(rounded(4.2), -5.4), at_x(rounded(4.2), 5.4), {"side": armour(steel, 11), "all": pit},
             CLOSE, name="rotor")

    def jacket(grow):
        a, b, d = 5.3 + grow, 3.8 + grow, 3.4 + grow
        return [(-a, 2.6 + grow / 2), (-a + 1.2, b), (a - 1.2, b), (a, 2.6 + grow / 2), (a, -0.2), (d, -b), (-d, -b),
                (-a, -0.2)]
    ribs = along(steel, [(7, 8, c.recess), (9, 10, c.recess)], 21)
    gun.loft("cradle", at_z(jacket(0), 2.0), at_z(jacket(0), 6.0), {"side": armour(plate, 20), "high": flat(dark)},
             NEAR, ("low",), name="collar")
    gun.loft("cradle", at_z(jacket(-0.7), 6.0), at_z(jacket(-0.7), 11.0), {"side": ribs}, NEAR, ("low", "high"),
             name="jacket")
    gun.loft("cradle", at_z(jacket(0), 11.0), at_z(jacket(0), 16.0),
             {"side": along(pale, [(14, 15, c.mark)], 22), "high": flat(c.recess, 23), "low": flat(dark, 23)}, NEAR,
             name="shroud")
    whole = along(plate, [(6, 11, steel), (7, 8, c.recess), (9, 10, c.recess), (14, 15, c.mark)], 21)
    gun.loft("cradle", at_z(jacket(0), 2.0), at_z(jacket(0), 16.0), {"side": whole, "high": flat(dark, 23)}, MID,
             ("low",), name="far jacket")
    gun.box("cradle", (-5.2, -3.7, -1.8), (5.2, 3.7, 16.0), armour(plate, 20), lods=FAR, name="distant jacket")
    tube = along(steel, [(17, 18, plate)], 15, fade=(19, 22, kit.rgb("#2B2A30")))
    brake = ported(plate, c.trim, 22.5, 27.0)
    muzzle = art([".++.", "+kk+", "+kk+", ".++."], {"+": kit.shift(c.trim, -20), ".": plate, "k": INK})
    guns(gun, 16.0, 15.9, 22.5, 1.25, 1.7, (tube, brake, muzzle, along(steel, [(22.5, 28, pale)], 15)))
    return gun


TURRETS = {SUPER: supercapital(), STRAT: strategic()}


# ------------------------------------------------------------------------------------------------- the bases

def base(grade):
    """The fixed part, a block model facing north, inside the smaller classes' outline: 6 pixels and a 2 pixel ring.

    A foot plate on the hull, an armoured wall with the class's mark, a stepped claw at each corner that holds it
    down, a power socket in each side and the toothed ring the turret traverses on.
    """
    c = kit.PALETTES[grade]
    build = kit.Model(f"flak_cannon_{grade}", grade, family="flak_cannon")
    rows = ([(0, 2, 1), (3, 5, 1)] if grade == SUPER else [(0, 2, 1), (2, 3, 0), (3, 4, 1)])

    def depth_of(face, x, y):
        """How far below the wall's top a pixel is, whichever way its face lies."""
        return {"up": y, "down": face.height - 1 - y, "west": x, "east": face.width - 1 - x}[face.direction]

    def wall(face):
        picture = kit.Paint(face.width, face.height, c.plate)
        for y in range(face.height):
            for x in range(face.width):
                depth = depth_of(face, x, y)
                tone = kit.shift(c.plate, 2 * kit.grain(x, y, 3) - (22 if depth == 4 else 0))
                for low, high, dull in rows:
                    if low <= depth < high:
                        tone = kit._base.tint(c.mark if dull else c.core, tone, 0.88)
                picture.rows[y][x] = kit.shift(tone, -34) if depth == 0 else tone
        return picture

    def socket(face):
        """The power feed's socket: a frame, a dark slot and the amber of a live feed under it."""
        picture = armour(c.steel, 6)(face)
        if face.direction == "north":
            return picture
        for y in range(face.height):
            for x in range(face.width):
                depth, across = depth_of(face, x, y), x if face.direction in ("up", "down") else y
                if min(face.width, face.height) > 1 and depth in (1, 3) and 0 < across < 3:
                    picture.rows[y][x] = kit.solid(c.recess if depth == 1 else kit.POWER)
        return picture

    def deck(face):
        """The top of the wall: a dark well under the ring, tread round it."""
        picture = kit.Paint(face.width, face.height, c.steel)
        for y in range(face.height):
            for x in range(face.width):
                u, v = abs(x + 0.5 - face.width / 2), abs(y + 0.5 - face.height / 2)
                out = max(u, v, (u + v) / 1.4142) >= 7.3
                picture.rows[y][x] = kit.shift(c.steel if out else c.recess, (10 if (x + y) % 2 else -6) if out else 0)
        return picture
    build.box((0, 0, 15), (16, 16, 16), {"all": armour(c.dark, 1)}, "foot plate")
    build.box((1, 1, 10), (15, 15, 15), {"side": wall, "up": wall, "down": wall, "north": deck}, "wall")
    side = 7.6 * math.tan(math.pi / 8)
    toothed = grille(c.steel, c.recess, 0, across=True)
    for turn in (None, ("z", 45, (8, 8, 8))):
        for index, (dx, dy) in enumerate(((7.6, side), (side, 7.6))):
            lift = 0.02 * index + (0.01 if turn else 0)
            build.box((8 - dx, 8 - dy, 8 + lift), (8 + dx, 8 + dy, 10), {"north": flat(c.dark), "all": toothed}, "ring",
                      turn=turn)
    claw = kit.shift(c.plate, -26 if grade == SUPER else -8)[:3]

    def clamp(face):
        """A hold-down claw: worn edge at the top, a seam under it, and the bolt that holds it on its end."""
        picture = armour(claw, 5)(face)
        for y in range(face.height):
            for x in range(face.width):
                if face.direction == "north":
                    picture.rows[y][x] = kit.shift(claw, 30 if (x, y) == (0, 0) else -34 if (x, y) == (1, 1) else 4)
                else:
                    picture.rows[y][x] = kit.shift(claw, {0: 26, 1: -30}.get(depth_of(face, x, y),
                                                                          2 * kit.grain(x, y, 5) - 6))
        return picture

    top = 9 if grade == SUPER else 8
    for x in (0, 13):
        for y in (0, 13):
            build.box((x, y, 13), (x + 3, y + 3, 15), armour(c.steel, 7), "claw foot")
            u, v = x + 0.5, y + 0.5
            build.box((u, v, top), (u + 2, v + 2, 13), clamp, "claw")
    for start, end in (((6, 0, 10), (10, 1, 15)), ((6, 15, 10), (10, 16, 15)), ((0, 6, 10), (1, 10, 15)),
                       ((15, 6, 10), (16, 10, 15))):
        build.box(start, end, socket, "socket")
    return build


BASES = {grade: base(grade) for grade in kit.GRADES}


# -------------------------------------------------------------------------------------------------- the files

def outputs():
    """Every file this script owns, by path."""
    flat_script = kit.load_script("render-five-class-textures.py")
    files = {}
    for grade in kit.GRADES:
        name, turret = f"flak_cannon_{grade}", TURRETS[grade]
        files.update(BASES[grade].files())
        files[MESHES / f"{name}.json"] = turret.json()
        files[kit.TEXTURES / f"{texture_name(grade)}.png"] = kit.png_bytes(turret.texture())
        files[kit.STATES / f"{name}.json"] = flat_script.variant_blockstate("flak_cannon", grade).encode("utf-8")
        files[kit.ITEMS / f"{name}.json"] = kit.encoded(
            {"parent": "builtin/entity", "gui_light": "side",
             "textures": {"particle": f"voidcraft:block/{name}"}, "display": DISPLAY[grade]})
    return files


def held(rotation, translation, scale):
    return {"rotation": list(rotation), "translation": list(translation), "scale": [scale] * 3}


DISPLAY = {grade: {
    "gui": held((30, 225, 0), (0, -2, 0), size),
    "ground": held((0, 0, 0), (0, 3, 0), size * 0.5),
    "fixed": held((0, 0, 0), (0, -2, 0), size),
    "thirdperson_righthand": held((75, 45, 0), (0, 2.5, 0), size * 0.7),
    "firstperson_righthand": held((0, 45, 0), (0, 0, 0), size * 0.7)}
    for grade, size in ((SUPER, 0.42), (STRAT, 0.36))}


# ----------------------------------------------------------------------------------------------- the pictures

def turned(point, yaw):
    c, s = math.cos(math.radians(yaw)), math.sin(math.radians(yaw))
    x, y, z = point
    return x * c + z * s, y, z * c - x * s


def turret_quads(grade, yaw=160, elevation=None, recoil=0.0, lod=NEAR, heat=0.0, charge=0.0):
    """A turret on a cannon that faces up, as `kit.render` draws it, with its lights painted over it as flat colour."""
    turret, elevation = TURRETS[grade], LOWEST[grade] + 10 if elevation is None else elevation
    rows = turret.texture()
    quads = []
    for points, facet in turret.posed(lod, elevation, recoil):
        points = tuple(tuple(v + 8 for v in turned(p, yaw)) for p in points)
        quads.append(kit.Quad(points, facet.uvs, rows, None, None))
    for light in turret.lights if lod != FAR else ():
        strength = {"heat": heat, "track": 0.0, "charge": 1.0 if charge > light.step else 0.0}[light.kind]
        if strength * max(light.strengths) > 0.3:
            glow = [[kit.solid(kit.rgb("#4FD8FF" if light.kind == "charge" else HEAT_STEPS[light.strengths[0]]))]]
            for place in turret.places(light.part, elevation, recoil):
                points = tuple(tuple(v + 8 for v in turned(place(p), yaw)) for p in light.points)
                quads.append(kit.Quad(points, ((0, 0),) * 4, glow, 1.0, None))
    return quads


LOWEST = {SUPER: 40, STRAT: 45}


def preview_quads(grade, **pose):
    """A whole cannon facing up, in its block, in any class: what the preview sheets show."""
    if grade not in TURRETS:
        return kit.block_quads("flak_cannon", grade, turret=True)
    return kit.placed(BASES[grade].quads_for_preview(), x=270) + turret_quads(grade, **pose)


def grey(quads, size=96):
    """A picture's light levels, None outside the cannon, for telling two classes apart without their colours."""
    rows = kit.render(quads, kit.View(35, 28, 0.36, (8, 14, 8)), size)
    return [None if p[3] < 128 else (0.299 * p[0] + 0.587 * p[1] + 0.114 * p[2]) / 255 for row in rows for p in row]


def previews():
    """The sheets `--preview` writes: every class side by side, and the two new ones in every pose."""
    view, low = kit.View(35, 22, 0.36, (8, 16, 8)), kit.View(-55, 8, 0.36, (8, 16, 8))
    names = [grade or "standard" for grade in kit.CLASSES]
    classes = list(zip(kit.CLASSES, names))
    family = [("front, right and top", [(kit.render(preview_quads(g), view, 260), n) for g, n in classes]),
              ("front and left, low", [(kit.render(preview_quads(g), low, 260), n) for g, n in classes]),
              ("its outline", [([[kit.INK + (255,) if p[3] > 127 else (0, 0, 0, 0) for p in row] for row in
                                kit.render(preview_quads(g), low, 260)], n) for g, n in zip(kit.CLASSES, names)])]
    poses = []
    for grade in kit.GRADES:
        poses.append((grade, [(kit.render(preview_quads(grade, **pose), view, 260), caption) for caption, pose in (
            ("at rest", {}), ("aimed up", {"elevation": 85}), ("recoil, hot", {"recoil": 4.0, "heat": 1.0}),
            ("charged", {"charge": 1.0}), ("32 to 96 m", {"lod": MID}), ("past 96 m", {"lod": FAR}))]))
    return {"flak_cannon_family": kit.grid_sheet(family, title="flak cannon", size=260),
            "flak_cannon_poses": kit.grid_sheet(poses, title="supercapital and strategic", size=260)}


def main(arguments):
    if arguments and arguments[0] != "--check" and arguments[0] != "--preview":
        return kit.run({}, arguments)
    if not arguments:
        MESHES.mkdir(parents=True, exist_ok=True)
    return kit.run(outputs(), arguments, previews() if "--preview" in arguments else None)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
