#!/usr/bin/env python3
"""Builds the ship computer's and the Automation Console's block models from their box design
(scripts/computer_design.py).

`computer_design` is the one source of truth for `voidcraft:computer_core`, `voidcraft:computer_station` and
`voidcraft:automation_console` (ADR-0147). This turns
its boxes into the Blockbench sources `scripts/asset_pipeline.py` exports, as `scripts/render-command-chairs.py` does
for the chairs:

- each box becomes one unrotated cube in model pixels, authored facing north (the blockstate turns it to its facing);
- every face another cube covers is left out (the pipeline's own occlusion proof decides which), every face on the
  cell's boundary carries its cullface, and the culled count must stay within the design's budget;
- every face that is left gets a texel region of its own in one 128 x 128 texture, two texels to a model pixel, its
  UVs following Minecraft's own face orientation so a painted label reads the right way round from outside the
  block. Regions need no gutter: vanilla's FaceBakery already pulls each face's UVs 0.1% inward. The exceptions are
  large faces that are undersides or mostly covered (the slabs' bottoms, the dark chassis seen through the vents):
  they share one plain swatch of their material, mapped by position as the chairs' tiles are;
- the faces are painted here: brushed gunmetal and titanium, the consoles' light panel metal with its panel lines,
  black anodised blade faceplates, smoked display glass, louvres, grilles, fans, sockets, status lamps and the
  emissive strips. Each face's edges are bevelled, and ambient occlusion is baked from the boxes themselves, so a
  recess reads as a recess in a world where block lighting cannot see inside one block. Nothing emissive is shaded;
- the station's emissive paint takes the alert level's colour as the consoles' and chairs' does (cyan at levels 0
  and 1, amber at 2, red at 3); the core has no alert state and stays cyan.

It writes art/blockbench/computer_core/, art/blockbench/computer_station/ and art/blockbench/automation_console/
(asset.json included); run
`python3 scripts/asset_pipeline.py export` afterwards to rebuild the game's models.

Usage: python3 scripts/render-computer-blocks.py           (from the repository root; needs Pillow)
       python3 scripts/render-computer-blocks.py --check   (changes nothing; fails when art/blockbench's computer
                                                             blocks are not what the design draws)
"""
import json
import math
import os
import random
import sys
import uuid
import zlib


HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import asset_pipeline  # noqa: E402
import computer_design as design  # noqa: E402

ART = os.path.join(HERE, "..", "art", "blockbench")
RESOLUTION = 128
TEXELS_PER_PIXEL = 2
SWATCH_AREA = 24        # square pixels: a hidden face smaller than this keeps a region of its own
SWATCH_VISIBLE = 0.3    # a face less visible than this (or an underside) shares its material's swatch
DIRECTIONS = ("north", "east", "south", "west", "up", "down")
HORIZONTAL = DIRECTIONS[:4]
FACINGS = {"north": {}, "east": {"y": 90}, "south": {"y": 180}, "west": {"y": 270}}

# The alert levels' emissive colour, as the bridge consoles and the command chairs carry it.
ALERT_COLOURS = {0: (56, 225, 255), 1: (56, 225, 255), 2: (255, 179, 71), 3: (255, 77, 94)}
LAMPS = {design.GREEN: (96, 235, 130), design.AMBER: (255, 179, 71), design.RED: (255, 77, 94),
         design.WHITE: (236, 246, 250)}
BASE = {
    design.FRAME: (54, 60, 69),
    design.TRIM: (150, 158, 168),
    design.PANEL: (124, 133, 143),
    design.RECESS: (21, 24, 29),
    design.BLADE: (33, 36, 42),
    design.RUBBER: (29, 30, 33),
    design.SCREEN: (11, 17, 23),
    design.KEYCAP: (25, 28, 33),
}
EMISSIVE = {design.GLOW}

NORMALS = {"north": (0, 0, -1), "south": (0, 0, 1), "west": (-1, 0, 0), "east": (1, 0, 0),
           "up": (0, 1, 0), "down": (0, -1, 0)}
TANGENTS = {"north": ((1, 0, 0), (0, 1, 0)), "south": ((1, 0, 0), (0, 1, 0)),
            "west": ((0, 0, 1), (0, 1, 0)), "east": ((0, 0, 1), (0, 1, 0)),
            "up": ((1, 0, 0), (0, 0, 1)), "down": ((1, 0, 0), (0, 0, 1))}


# ------------------------------------------------------------------------------------------------ face geometry

def face_size(part, direction):
    """The face's width (s) and height (t) in model pixels."""
    if direction in ("north", "south"):
        return part.x1 - part.x0, part.y1 - part.y0
    if direction in ("east", "west"):
        return part.z1 - part.z0, part.y1 - part.y0
    return part.x1 - part.x0, part.z1 - part.z0


def face_point(part, direction, s, t):
    """The point of the face at (s, t), with s from the outside viewer's left and t from the top.

    This is Minecraft's own face orientation (FaceInfo with BlockFaceUV): a face's uv (u0, v0) corner is its first
    vertex, so mapping s to u and t to v draws the face's region unmirrored as seen from outside.
    """
    if direction == "north":
        return part.x1 - s, part.y1 - t, part.z0
    if direction == "south":
        return part.x0 + s, part.y1 - t, part.z1
    if direction == "west":
        return part.x0, part.y1 - t, part.z0 + s
    if direction == "east":
        return part.x1, part.y1 - t, part.z1 - s
    if direction == "up":
        return part.x0 + s, part.y1, part.z0 + t
    return part.x0 + s, part.y0, part.z1 - t


def plane_of(part, direction):
    axis = {"west": 0, "east": 0, "down": 1, "up": 1, "north": 2, "south": 2}[direction]
    positive = direction in ("east", "up", "south")
    return axis, (part[axis + 3] if positive else part[axis])


def check_grid(name, parts):
    for index, part in enumerate(parts):
        for value in part[:6]:
            if value < 0 or value > 16:
                raise ValueError(f"{name} box {index} leaves the block's cell: {part[:6]}")
            if (value * TEXELS_PER_PIXEL) != int(value * TEXELS_PER_PIXEL):
                raise ValueError(f"{name} box {index} is off the half-pixel grid: {part[:6]}")
        if any(part[axis] >= part[axis + 3] for axis in range(3)):
            raise ValueError(f"{name} box {index} has no volume: {part[:6]}")
        for direction, items in part.decals.items():
            if direction not in DIRECTIONS:
                raise ValueError(f"{name} box {index} has a decal on no face: {direction}")
            width, height = face_size(part, direction)
            for item in items:
                if not (0 <= item.s0 < item.s1 <= width and 0 <= item.t0 < item.t1 <= height):
                    raise ValueError(f"{name} box {index} {direction} decal {item.kind} leaves its face")


# --------------------------------------------------------------------------------------------------- the cubes

def elements_for(parts, name):
    """One cube per box, with every face another cube covers left out by the pipeline's own proof."""
    elements = []
    for index, part in enumerate(parts):
        origin, end = [part.x0, part.y0, part.z0], [part.x1, part.y1, part.z1]
        faces = {}
        for direction in DIRECTIONS:
            face = {"uv": [0, 0, 1, 1], "texture": 0}
            if asset_pipeline._boundary(origin, end, direction):
                face["cullface"] = direction
            faces[direction] = face
        elements.append({"name": f"part {index}", "type": "cube",
                         "uuid": str(uuid.uuid5(uuid.NAMESPACE_URL, f"voidcraft:{name}:{index}")),
                         "from": origin, "to": end, "faces": faces, "part": index})
    while True:
        cache = {}
        hidden = [(i, direction) for i, element in enumerate(elements) for direction in list(element["faces"])
                  if asset_pipeline._hidden(elements, i, element["from"], element["to"], direction, cache)]
        if not hidden:
            break
        for i, direction in hidden:
            elements[i]["faces"].pop(direction, None)
        elements = [element for element in elements if element["faces"]]
    return elements


def check_coplanar(name, parts, elements):
    """Two emitted faces on one plane, facing one way, that overlap where it can be seen would fight for the same
    pixels; refuse them. An overlap a third box covers entirely is never drawn and is allowed."""
    seen = []
    for element in elements:
        part = parts[element["part"]]
        for direction in element["faces"]:
            axis, plane = plane_of(part, direction)
            u, v = [a for a in range(3) if a != axis]
            rect = (part[u], part[u + 3], part[v], part[v + 3])
            for other_direction, other_plane, other_rect, other_index in seen:
                if other_direction != direction or other_plane != plane:
                    continue
                low_u, high_u = max(rect[0], other_rect[0]), min(rect[1], other_rect[1])
                low_v, high_v = max(rect[2], other_rect[2]), min(rect[3], other_rect[3])
                if low_u >= high_u or low_v >= high_v:
                    continue
                normal = NORMALS[direction]
                covers = [p[:6] for i, p in enumerate(parts) if i not in (element["part"], other_index)]
                step = 1 / (2 * TEXELS_PER_PIXEL)
                for a in range(round((high_u - low_u) * TEXELS_PER_PIXEL)):
                    for b in range(round((high_v - low_v) * TEXELS_PER_PIXEL)):
                        point = [0.0, 0.0, 0.0]
                        point[axis] = plane + normal[axis] * 0.01
                        point[u] = low_u + step + a / TEXELS_PER_PIXEL
                        point[v] = low_v + step + b / TEXELS_PER_PIXEL
                        if not any(c[0] < point[0] < c[3] and c[1] < point[1] < c[4] and c[2] < point[2] < c[5]
                                   for c in covers):
                            raise ValueError(f"{name}: boxes {other_index} and {element['part']} overlap on their "
                                             f"{direction} faces at {plane}")
            seen.append((direction, plane, rect, element["part"]))


def visible_fraction(parts, index, direction):
    """How much of a face no other box covers, sampled at its texel centres."""
    part = parts[index]
    width, height = face_size(part, direction)
    nx, ny, nz = NORMALS[direction]
    others = [p[:6] for i, p in enumerate(parts) if i != index]
    total = shown = 0
    for lj in range(round(height * TEXELS_PER_PIXEL)):
        for li in range(round(width * TEXELS_PER_PIXEL)):
            x, y, z = face_point(part, direction, (li + 0.5) / TEXELS_PER_PIXEL, (lj + 0.5) / TEXELS_PER_PIXEL)
            x, y, z = x + nx * 0.01, y + ny * 0.01, z + nz * 0.01
            total += 1
            if not any(b[0] < x < b[3] and b[1] < y < b[4] and b[2] < z < b[5] for b in others):
                shown += 1
    return shown / total


def projection(part, direction):
    """The face's rectangle on its 16 x 16 pixel plane, oriented as face_point orients it (for a shared swatch)."""
    if direction == "north":
        return 16 - part.x1, 16 - part.y1, 16 - part.x0, 16 - part.y0
    if direction == "south":
        return part.x0, 16 - part.y1, part.x1, 16 - part.y0
    if direction == "west":
        return part.z0, 16 - part.y1, part.z1, 16 - part.y0
    if direction == "east":
        return 16 - part.z1, 16 - part.y1, 16 - part.z0, 16 - part.y0
    if direction == "up":
        return part.x0, part.z0, part.x1, part.z1
    return part.x0, 16 - part.z1, part.x1, 16 - part.z0


def swatched(parts, index, direction):
    part = parts[index]
    width, height = face_size(part, direction)
    if part.decals.get(direction) or width * height < SWATCH_AREA:
        return False
    return direction == "down" or visible_fraction(parts, index, direction) < SWATCH_VISIBLE


def pack(parts, elements):
    """Shelf-pack a region for every face of its own and one swatch per material the hidden faces share.

    Returns {(element order, direction): (u, v, w, h)} for the faces with regions, {material: (u, v)} for the
    swatches (each 16 pixels square), and the texture rows used."""
    regions, swatches = [], {}
    for order, element in enumerate(elements):
        part = parts[element["part"]]
        for direction in DIRECTIONS:
            if direction not in element["faces"]:
                continue
            if swatched(parts, element["part"], direction):
                swatches.setdefault(part.faces.get(direction, part.material), []).append((order, direction))
                continue
            width, height = face_size(part, direction)
            regions.append((round(width * TEXELS_PER_PIXEL), round(height * TEXELS_PER_PIXEL), 0, order, direction))
    side = 16 * TEXELS_PER_PIXEL
    regions += [(side, side, 1, material, "swatch") for material in sorted(swatches)]
    regions.sort(key=lambda r: (-r[1], -r[0], r[2], str(r[3]), r[4]))
    placed, swatch_at, x, y, shelf = {}, {}, 0, 0, 0
    for width, height, kind, key, direction in regions:
        if x + width > RESOLUTION:
            x, y, shelf = 0, y + shelf, 0
        if y + height > RESOLUTION:
            raise ValueError("the faces do not fit one texture; simplify the design")
        if kind:
            swatch_at[key] = (x, y)
        else:
            placed[(key, direction)] = (x, y, width, height)
        x, shelf = x + width, max(shelf, height)
    for order, element in enumerate(elements):
        part = parts[element["part"]]
        for direction, face in element["faces"].items():
            if (order, direction) in placed:
                u, v, width, height = placed[(order, direction)]
                face["uv"] = [u, v, u + width, v + height]
            else:
                u, v = swatch_at[part.faces.get(direction, part.material)]
                s0, t0, s1, t1 = projection(part, direction)
                face["uv"] = [u + s0 * TEXELS_PER_PIXEL, v + t0 * TEXELS_PER_PIXEL,
                              u + s1 * TEXELS_PER_PIXEL, v + t1 * TEXELS_PER_PIXEL]
    return placed, swatch_at, y + shelf


# ------------------------------------------------------------------------------------------------- the painting

def clamp(value):
    return max(0, min(255, int(round(value))))


def shade(rgb, delta):
    return tuple(clamp(c + delta) for c in rgb)


def scale(rgb, factor):
    return tuple(clamp(c * factor) for c in rgb)


def mix(a, b, amount):
    return tuple(clamp(x + (y - x) * amount) for x, y in zip(a, b))


def lamp(colour, glow):
    return glow if colour in (None, design.GLOW) else LAMPS[colour]


def hot(colour, amount=0.45):
    """An emissive colour as it reads lit: toward white at its core."""
    return mix(colour, (255, 255, 255), amount)


def text_row(seed, length):
    """A deterministic run of 'words': True where a glyph texel is lit."""
    rng = random.Random(seed)
    lit, position = [False] * length, 0
    while position < length:
        word = rng.randint(1, 4)
        for i in range(position, min(length, position + word)):
            lit[i] = True
        position += word + 1
    return lit


def paint_decal(item, li, lj, w, h, base, glow, seed):
    """The colour one decal paints at texel (li, lj) of its own w x h texels, or None to leave the face; the second
    value says whether the texel is emissive (no shading baked into it)."""
    kind = item.kind
    if kind == "led":
        colour = lamp(item.colour, glow)
        if w >= 2 and h >= 2 and (li in (0, w - 1)) and (lj in (0, h - 1)):
            return scale(colour, 0.55), True
        return hot(colour, 0.35), True
    if kind == "stripe":
        return hot(lamp(item.colour, glow), 0.3 if 0 < lj < h - 1 or h == 1 else 0.1), True
    if kind == "slot":
        if h >= 2 and lj == h - 1:
            return shade(base, 18), False
        return (9, 11, 14), False
    if kind == "holes":
        return ((10, 11, 14), False) if lj % 2 == 0 else (shade(base, -8), False)
    if kind == "grille":
        if li in (0, w - 1) or lj in (0, h - 1):
            return shade(base, -14), False
        return ((8, 9, 11), False) if (li % 2 == 1 and lj % 2 == 1) else (shade(base, 6), False)
    if kind == "screws":
        corners = {(0, 0), (w - 1, 0), (0, h - 1), (w - 1, h - 1)}
        return ((190, 196, 202), False) if (li, lj) in corners else None
    if kind == "seam":
        return (shade(base, -26), False) if lj == 0 else (shade(base, 12), False)
    if kind == "caddy":
        if lj == h - 1:
            return ((hot(lamp(item.colour, glow), 0.3), True) if li == 0 else ((14, 15, 18), False))
        if lj == 0:
            return (82, 88, 98), False
        return ((58, 63, 71), False) if li == 0 else ((44, 48, 55), False)
    if kind == "port":
        cx, cy = (w - 1) / 2, (h - 1) / 2
        d = math.hypot(li - cx, lj - cy)
        if d <= 0.75:
            return (6, 7, 9), False
        return ((164, 172, 182), False) if d <= max(w, h) / 2 else None
    if kind == "fan":
        cx, cy = (w - 1) / 2, (h - 1) / 2
        d = math.hypot(li - cx, lj - cy)
        r = min(w, h) / 2
        if d > r:
            return None
        if d > r - 0.9:
            return (30, 33, 38), False
        if d < 1.0:
            return (150, 158, 168), False
        if abs(d - r * 0.62) < 0.4:
            return (118, 126, 136), False
        angle = math.atan2(lj - cy, li - cx)
        return ((66, 72, 80), False) if (angle * 3 / math.pi + d * 0.3) % 1 < 0.4 else ((16, 18, 21), False)
    if kind == "rod":
        colour = lamp(item.colour, glow)
        if lj % 3 == 2:
            return scale(colour, 0.62), True
        return hot(colour, 0.75 if li == w // 2 else 0.3), True
    if kind == "halo":
        colour = lamp(item.colour, glow)
        dx, dy = (li + 0.5) / w * 2 - 1, (lj + 0.5) / h * 2 - 1
        strength = max(0.0, 1 - dx * dx) * max(0.0, 1 - dy * dy * 0.7)
        return mix(base, scale(colour, 0.7), 0.15 + 0.55 * strength), True
    if kind == "vent":
        # Slits across the vent's longer side: a lit slat, then a dark gap.
        across = li if w >= h else lj
        return ((9, 10, 12), False) if across % 2 == 1 else (shade(base, 30), False)
    if kind == "gland":
        cx, cy = (w - 1) / 2, (h - 1) / 2
        d = math.hypot(li - cx, lj - cy)
        if d <= 0.75:
            return ((70, 73, 78), False) if (li, lj) == (int(cx), int(cy)) else ((15, 16, 18), False)
        if d > max(w, h) / 2:
            return shade(base, -26), False
        return None
    if kind == "holo":
        colour = lamp(item.colour, glow)
        cx, cy = (w - 1) / 2, (h - 1) / 2
        d = math.hypot(li - cx, lj - cy)
        if d <= 0.75:
            return hot(colour, 0.6), True
        if d <= max(w, h) / 2:
            return hot(colour, 0.2), True
        return mix((10, 16, 22), colour, 0.45), True
    if kind == "keys":
        colour = lamp(item.colour, glow)
        if h >= 3 and lj == h - 1:
            return None
        period = 3
        if li % period == period - 1:
            return None
        if lj == 0:
            return (96, 103, 113), False
        return ((hot(colour, 0.25), True) if li % period == 0 and (li // period) % 2 == 0 else ((78, 84, 94), False))
    if kind == "terminal":
        return paint_terminal(li, lj, w, h, lamp(item.colour, glow), seed)
    raise ValueError(f"unknown decal kind {kind}")


def paint_terminal(li, lj, w, h, colour, seed):
    """The station's display: a lit frame, a title bar, text, and Lumen's ring on the right."""
    glass = (8 + lj // 3, 13 + lj // 3, 19 + lj // 3)
    dim, bright = mix(glass, colour, 0.42), hot(colour, 0.4)
    if li in (0, w - 1) or lj in (0, h - 1):
        return mix(glass, colour, 0.75), True
    if lj == 1:
        title = text_row(seed + 7, 6)
        if 1 <= li <= 6 and title[li - 1]:
            return bright, True
        if li in (w - 3, w - 5):
            return hot(colour, 0.2), True
        return mix(glass, colour, 0.28), True
    cx, cy, radius = w - 6.5, (h + 1) / 2 - 0.5, min(4.0, (h - 4) / 2)
    d = math.hypot(li - cx, lj - cy)
    if d <= radius + 0.6:
        if abs(d - radius) <= 0.5:
            return bright, True
        if d <= 0.75:
            return hot(colour, 0.7), True
        return glass, True
    if li == w - 12:
        return mix(glass, colour, 0.2), True
    if 2 <= li < w - 13 and lj >= 3 and lj % 2 == 1:
        length = (w - 15) - (7 * lj + seed) % 6
        if li - 2 < length and text_row(seed * 13 + lj, w)[li - 2]:
            return (bright if lj == 3 else mix(glass, colour, 0.8)), True
        if lj == h - 2 and li - 2 == length + 1:
            return bright, True
    if lj % 2 == 0:
        return shade(glass, 2), True
    return glass, True


def paint_material(material, li, lj, w, h, rng, glow, direction, bevel=True):
    """The material's own colour at texel (li, lj) of a w x h texel face; emissive when the material glows."""
    if material == design.GLOW:
        centre = (0 < li < w - 1 or w <= 2) and (0 < lj < h - 1 or h <= 2)
        return hot(glow, 0.32 if centre else 0.12), True
    base = BASE[material]
    if material in (design.FRAME, design.TRIM, design.PANEL):
        # Brushing runs along the face: a streak per row (per column on a tall, narrow face), a little grain.
        along = lj if w >= h or direction in ("up", "down") else li
        streak = (zlib.crc32(bytes([along % 256, len(material)])) % 9) - 4
        colour = shade(base, streak * (1.4 if material == design.TRIM else 0.8) + rng.randint(-2, 2))
    elif material == design.SCREEN:
        colour = shade(base, (h - lj) * 0.6 + rng.randint(-1, 1))
    elif material == design.RUBBER:
        colour = shade(base, (4 if lj % 2 == 0 else -2) + rng.randint(-1, 1))
    else:
        colour = shade(base, rng.randint(-2, 2))
    if bevel and material not in (design.SCREEN, design.RECESS, design.KEYCAP):
        # A bevel: the face's top and left edges catch the light, its bottom and right edges fall away.
        if w >= 3 and li == 0 or h >= 3 and lj == 0:
            colour = shade(colour, 16)
        elif w >= 3 and li == w - 1 or h >= 3 and lj == h - 1:
            colour = shade(colour, -14)
    return colour, False


def occlusion(parts, part_index, direction):
    """A function giving the baked ambient light (0..1) at a point of this face, from the boxes in front of it."""
    part = parts[part_index]
    nx, ny, nz = NORMALS[direction]
    t1, t2 = TANGENTS[direction]
    reach = 2.5
    low = [part[a] - reach for a in range(3)]
    high = [part[a + 3] + reach for a in range(3)]
    axis, plane = plane_of(part, direction)
    sign = (nx, ny, nz)[axis]
    if sign > 0:
        low[axis], high[axis] = plane, plane + reach
    else:
        low[axis], high[axis] = plane - reach, plane
    near = [p[:6] for i, p in enumerate(parts) if i != part_index and all(
        p[a] < high[a] and p[a + 3] > low[a] for a in range(3))]
    rays = [((nx, ny, nz), 2.0)]
    for a, b in ((1, 0), (-1, 0), (0, 1), (0, -1), (1, 1), (1, -1), (-1, 1), (-1, -1)):
        d = tuple(n + a * u + b * v for n, u, v in zip((nx, ny, nz), t1, t2))
        length = math.sqrt(sum(c * c for c in d))
        rays.append((tuple(c / length for c in d), 1.0))
    total = sum(weight for _, weight in rays)
    steps = (0.3, 0.75, 1.3, 2.1)

    def ambient(point):
        if not near:
            return 1.0
        blocked = 0.0
        for (dx, dy, dz), weight in rays:
            for step in steps:
                qx, qy, qz = point[0] + dx * step, point[1] + dy * step, point[2] + dz * step
                if any(b[0] < qx < b[3] and b[1] < qy < b[4] and b[2] < qz < b[5] for b in near):
                    blocked += weight * (1.0 - step / 3.0)
                    break
        return 1.0 - 0.62 * blocked / total
    return ambient


def texture(name, parts, elements, placed, swatches, glow):
    from PIL import Image
    image = Image.new("RGBA", (RESOLUTION, RESOLUTION), BASE[design.RECESS] + (255,))
    pixels = image.load()
    side = 16 * TEXELS_PER_PIXEL
    for material, (u, v) in sorted(swatches.items()):
        rng = random.Random(zlib.crc32(f"{name}:swatch:{material}".encode()))
        for lj in range(side):
            for li in range(side):
                colour, _ = paint_material(material, li, lj, side, side, rng, glow, "north", bevel=False)
                pixels[u + li, v + lj] = colour + (255,)
    for order, element in enumerate(elements):
        index = element["part"]
        part = parts[index]
        for direction in element["faces"]:
            if (order, direction) not in placed:
                continue
            u, v, w, h = placed[(order, direction)]
            material = part.faces.get(direction, part.material)
            seed = zlib.crc32(f"{name}:{index}:{direction}".encode())
            rng = random.Random(seed)
            ambient = occlusion(parts, index, direction)
            decals = part.decals.get(direction, ())
            for lj in range(h):
                for li in range(w):
                    colour, emissive = paint_material(material, li, lj, w, h, rng, glow, direction)
                    for number, item in enumerate(decals):
                        i0, j0 = round(item.s0 * TEXELS_PER_PIXEL), round(item.t0 * TEXELS_PER_PIXEL)
                        i1, j1 = round(item.s1 * TEXELS_PER_PIXEL), round(item.t1 * TEXELS_PER_PIXEL)
                        if i0 <= li < i1 and j0 <= lj < j1:
                            painted = paint_decal(item, li - i0, lj - j0, i1 - i0, j1 - j0, colour, glow,
                                                  seed + number)
                            if painted is not None:
                                colour, emissive = painted
                    if not emissive:
                        s, t = (li + 0.5) / TEXELS_PER_PIXEL, (lj + 0.5) / TEXELS_PER_PIXEL
                        colour = scale(colour, ambient(face_point(part, direction, s, t)))
                    pixels[u + li, v + lj] = colour + (255,)
    return image


# ------------------------------------------------------------------------------------------------------ the files

def bbmodel(name, texture_name, elements):
    clean = [{key: value for key, value in element.items() if key != "part"} for element in elements]
    return {
        "meta": {"format_version": "5.0", "model_format": "java_block", "box_uv": False},
        "name": name,
        "parent": "block/block",
        "resolution": {"width": RESOLUTION, "height": RESOLUTION},
        "elements": clean,
        "outliner": [element["uuid"] for element in clean],
        "textures": [{"name": texture_name, "id": "0", "relative_path": texture_name,
                      "uuid": str(uuid.uuid5(uuid.NAMESPACE_URL, "voidcraft:texture:" + texture_name))}],
    }


def manifest(name, budget, alert):
    data = {"namespace": "voidcraft", "name": name, "model": f"{name}.bbmodel", "textures": [f"{name}.png"],
            "resolution": RESOLUTION, "quad_budget": budget}
    if alert:
        data["variants"] = {f"alert_{level}": {"model": f"{name}_alert_{level}.bbmodel",
                                               "textures": [f"{name}_alert_{level}.png"]} for level in (1, 2, 3)}
    data["facings"] = FACINGS
    if alert:
        data["blockstates"] = {f"alert_level={level},facing={facing}": "default" if level == 0 else f"alert_{level}"
                               for level in range(4) for facing in HORIZONTAL}
    else:
        data["blockstates"] = {f"facing={facing}": "default" for facing in HORIZONTAL}
    return data


def write_asset(root, name, parts, budget, alert, textures=True):
    check_grid(name, parts)
    elements = elements_for(parts, name)
    check_coplanar(name, parts, elements)
    quads = sum(len(element["faces"]) for element in elements)
    if quads > budget:
        raise ValueError(f"{name}: {quads} quads exceed the design's budget of {budget}")
    placed, swatches, used = pack(parts, elements)
    folder = os.path.join(root, name)
    os.makedirs(folder, exist_ok=True)
    levels = (0, 1, 2, 3) if alert else (0,)
    for level in levels:
        suffix = "" if level == 0 else f"_alert_{level}"
        texture_name = f"{name}{suffix}.png"
        if textures:
            texture(name, parts, elements, placed, swatches, ALERT_COLOURS[level]).save(
                os.path.join(folder, texture_name), optimize=True)
        with open(os.path.join(folder, f"{name}{suffix}.bbmodel"), "w", encoding="utf-8", newline="\n") as out:
            json.dump(bbmodel(name + suffix, texture_name, elements), out, indent=2)
            out.write("\n")
    with open(os.path.join(folder, "asset.json"), "w", encoding="utf-8", newline="\n") as out:
        json.dump(manifest(name, budget, alert), out, indent=2)
        out.write("\n")
    return quads, len(elements), used


BLOCKS = (
    ("computer_core", design.computer_core, design.CORE_BUDGET, False),
    ("computer_station", design.computer_station, design.STATION_BUDGET, True),
    ("automation_console", design.automation_console, design.AUTOMATION_BUDGET, True),
)


def render(root, textures=True):
    for name, parts, budget, alert in BLOCKS:
        quads, cubes, used = write_asset(root, name, parts(), budget, alert, textures)
        print(f"{name}: {cubes} cubes, {quads} quads (budget {budget}), texture rows used {used} of {RESOLUTION}")


def check():
    """Renders into a scratch folder and compares it with art/blockbench: the sources byte for byte, the textures
    pixel for pixel (a PNG's bytes depend on the Pillow and zlib that wrote it, its pixels do not). Without Pillow the
    geometry is still compared and the textures are said not to be."""
    import filecmp
    import tempfile
    try:
        from PIL import Image
    except ImportError:
        Image = None
    problems = []
    with tempfile.TemporaryDirectory() as scratch:
        render(scratch, textures=Image is not None)
        for name, _, _, _ in BLOCKS:
            fresh_names = set(os.listdir(os.path.join(scratch, name)))
            kept_folder = os.path.join(ART, name)
            kept_names = set(os.listdir(kept_folder)) if os.path.isdir(kept_folder) else set()
            if Image is None:
                kept_names = {n for n in kept_names if not n.endswith(".png")}
            for extra in sorted(kept_names - fresh_names):
                problems.append(f"{name}/{extra} is in art/blockbench but the design does not draw it")
            for item in sorted(fresh_names):
                fresh = os.path.join(scratch, name, item)
                kept = os.path.join(kept_folder, item)
                if not os.path.exists(kept):
                    problems.append(f"{name}/{item} is not in art/blockbench")
                elif item.endswith(".png"):
                    a, b = Image.open(fresh).convert("RGBA"), Image.open(kept).convert("RGBA")
                    if a.size != b.size or a.tobytes() != b.tobytes():
                        problems.append(f"{name}/{item} differs from the design's texture")
                elif not filecmp.cmp(fresh, kept, shallow=False):
                    problems.append(f"{name}/{item} differs from the design")
    for problem in problems:
        print("FAIL: " + problem)
    if problems:
        print("The computer blocks in art/blockbench are not what scripts/computer_design.py draws: run "
              "python3 scripts/render-computer-blocks.py, then python3 scripts/asset_pipeline.py export.")
        return 1
    if Image is None:
        print("PASS: the computer blocks' geometry in art/blockbench is the design's "
              "(textures not compared: Pillow is not installed)")
    else:
        print("PASS: the computer blocks in art/blockbench are the design's")
    return 0


def main():
    if sys.argv[1:] == ["--check"]:
        sys.exit(check())
    if sys.argv[1:]:
        sys.exit("usage: render-computer-blocks.py [--check]")
    render(ART)


if __name__ == "__main__":
    main()
