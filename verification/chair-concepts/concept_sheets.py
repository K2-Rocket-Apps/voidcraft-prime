#!/usr/bin/env python3
"""Concept sheets for the two command chairs (master plan section 6.2), for the owner's review before any final model.

Draws the *proposed* final design of `voidcraft:conn_seat` and `voidcraft:command_chair` from a box model of the
plan's §6.2 description: front, side, rear, three-quarter and the seated sightline (with where the hologram rig's
glasses stand, from `RigPanel`). It then draws each chair into the real space it must fit, from the cells the
in-game harness logged round each chair (cells.txt: the Halcyon's cockpit, the Endeavour's bridge), as a plan and a
section with a standing 1.8 m figure, and lays the in-game photographs of the interim chairs beside it.

Nothing here is a game asset: the box models are a sketch for review, not the model the mod will ship.

Usage: concept_sheets.py <out-dir>   (reads <out-dir>/cells.txt and <out-dir>/*.png; writes concept-*.png, fit-*.png)
"""
import math
import os
import sys

from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

GUNMETAL = (52, 58, 66)
TITANIUM = (150, 158, 168)
CUSHION = (64, 67, 72)
DARK = (26, 28, 32)
STRAP = (36, 38, 44)
CYAN = (56, 225, 255)
AMBER = (255, 179, 71)
BACKGROUND = (14, 17, 22)
GRID = (40, 48, 58)
INK = (220, 228, 236)
MUTED = (140, 150, 162)

EYE = (0.0, 1.29, -0.06)  # HoloRigLayout.EYE_HEIGHT above the seat's cell, a little behind its centre

# RigPanel: yaw, pitch (degrees), distance, width, height (metres); negative yaw is the occupant's left.
RIG = {
    "OWN SHIP": (-33, -4, 0.9, 0.50, 0.36),
    "TARGET": (33, -4, 0.9, 0.50, 0.36),
    "STATUS": (0, 24, 1.0, 1.00, 0.11),
    "LEFT MFD": (-24, -27, 0.7, 0.26, 0.18),
    "RIGHT MFD": (24, -27, 0.7, 0.26, 0.18),
    "GLOBE": (0, -32, 0.75, 0.30, 0.30),
}


def font(size):
    try:
        return ImageFont.load_default(size=size)
    except TypeError:
        return ImageFont.load_default()


# ---------------------------------------------------------------------------------------------- the box models
# Chair-local metres: x to the occupant's right, y up from the deck, z where the occupant looks. The chair's cell is
# x and z in [-0.5, 0.5]; the two halves are y in [0, 1] and [1, 2].

def box(x0, y0, z0, x1, y1, z1, colour, emissive=False):
    return (min(x0, x1), min(y0, y1), min(z0, z1), max(x0, x1), max(y0, y1), max(z0, z1), colour, emissive)


def mirrored(x0, y0, z0, x1, y1, z1, colour, emissive=False):
    return [box(x0, y0, z0, x1, y1, z1, colour, emissive), box(-x0, y0, z0, -x1, y1, z1, colour, emissive)]


def shared_chair():
    parts = []
    # Lower half: an octagonal plinth (two crossed slabs) with the projector floor ring.
    parts.append(box(-0.42, 0.00, -0.30, 0.42, 0.06, 0.30, GUNMETAL))
    parts.append(box(-0.30, 0.00, -0.42, 0.30, 0.06, 0.42, GUNMETAL))
    parts.append(box(-0.40, 0.060, -0.02, -0.36, 0.068, 0.02, CYAN, True))
    parts.append(box(0.36, 0.060, -0.02, 0.40, 0.068, 0.02, CYAN, True))
    parts.append(box(-0.02, 0.060, 0.36, 0.02, 0.068, 0.40, CYAN, True))
    parts.append(box(-0.02, 0.060, -0.40, 0.02, 0.068, -0.36, CYAN, True))
    for angle in range(0, 360, 30):
        a = math.radians(angle)
        cx, cz = 0.37 * math.cos(a), 0.37 * math.sin(a)
        parts.append(box(cx - 0.025, 0.060, cz - 0.025, cx + 0.025, 0.066, cz + 0.025, CYAN, True))
    # The swivel column and its hydraulic collar.
    parts.append(box(-0.09, 0.06, -0.09, 0.09, 0.31, 0.09, GUNMETAL))
    parts.append(box(-0.12, 0.17, -0.12, 0.12, 0.22, 0.12, TITANIUM))
    # The seat pan: shell, quilted cushion, side bolsters, and a waterfall front edge.
    parts.append(box(-0.30, 0.31, -0.28, 0.30, 0.38, 0.27, GUNMETAL))
    parts.append(box(-0.25, 0.38, -0.25, 0.25, 0.45, 0.24, CUSHION))
    parts.extend(mirrored(-0.30, 0.38, -0.26, -0.25, 0.49, 0.24, CUSHION))
    parts.append(box(-0.25, 0.33, 0.24, 0.25, 0.44, 0.30, CUSHION))
    # The footrest bar and its struts.
    parts.append(box(-0.22, 0.10, 0.36, 0.22, 0.13, 0.39, TITANIUM))
    parts.extend(mirrored(-0.20, 0.13, 0.27, -0.17, 0.33, 0.37, TITANIUM))
    # Armrests sweeping forward, on struts, ending in pads angled to the sitter.
    parts.extend(mirrored(-0.45, 0.49, -0.20, -0.33, 0.56, 0.30, GUNMETAL))
    parts.extend(mirrored(-0.42, 0.31, -0.12, -0.36, 0.49, -0.04, GUNMETAL))
    parts.extend(mirrored(-0.47, 0.54, 0.22, -0.31, 0.60, 0.42, TITANIUM))
    parts.extend(mirrored(-0.455, 0.56, -0.18, -0.45, 0.58, 0.20, CYAN, True))
    # Upper half: the tall tapered backrest, three lumbar bands, side wings and the trim band.
    parts.append(box(-0.30, 0.45, -0.31, 0.30, 1.40, -0.20, GUNMETAL))
    for y0, y1 in ((0.50, 0.68), (0.72, 0.90), (0.94, 1.12), (1.16, 1.34)):
        parts.append(box(-0.25, y0, -0.20, 0.25, y1, -0.16, CUSHION))
    parts.extend(mirrored(-0.34, 0.70, -0.31, -0.29, 1.32, -0.12, GUNMETAL))
    parts.append(box(-0.31, 1.38, -0.32, 0.31, 1.41, -0.19, TITANIUM))
    parts.extend(mirrored(-0.345, 0.74, -0.15, -0.34, 1.28, -0.13, CYAN, True))
    # Harness straps over the shoulders.
    parts.extend(mirrored(-0.16, 0.80, -0.16, -0.12, 1.36, -0.155, STRAP))
    # The winged headrest and the two emitter crown lenses at its corners.
    parts.append(box(-0.20, 1.42, -0.29, 0.20, 1.60, -0.18, CUSHION))
    parts.extend(mirrored(-0.25, 1.40, -0.31, -0.20, 1.62, -0.14, GUNMETAL))
    parts.extend(mirrored(-0.31, 1.50, -0.20, -0.25, 1.57, -0.13, CYAN, True))
    # The rear spine with cooling vents and a conduit, for the crew behind.
    parts.append(box(-0.07, 0.50, -0.37, 0.07, 1.36, -0.31, TITANIUM))
    for y in (0.62, 0.74, 0.86, 0.98, 1.10):
        parts.append(box(-0.05, y, -0.375, 0.05, y + 0.04, -0.37, DARK))
    parts.append(box(0.10, 0.40, -0.36, 0.14, 1.30, -0.32, DARK))
    return parts


def conn_seat():
    parts = shared_chair()
    # Flight stick on the right pad, throttle grip on the left.
    parts.append(box(0.37, 0.60, 0.30, 0.41, 0.76, 0.34, DARK))
    parts.append(box(0.355, 0.75, 0.28, 0.425, 0.82, 0.36, DARK))
    parts.append(box(0.385, 0.815, 0.31, 0.40, 0.825, 0.33, AMBER, True))
    parts.append(box(-0.43, 0.60, 0.26, -0.35, 0.66, 0.40, DARK))
    parts.append(box(-0.42, 0.66, 0.30, -0.36, 0.73, 0.38, DARK))
    return parts


def command_chair():
    parts = shared_chair()
    # Two keypads and a small status screen on each arm.
    for side in (-1, 1):
        parts.append(box(side * 0.44, 0.600, 0.26, side * 0.34, 0.606, 0.34, AMBER, True))
        parts.append(box(side * 0.44, 0.600, 0.35, side * 0.34, 0.606, 0.40, AMBER, True))
        parts.append(box(side * 0.45, 0.60, 0.20, side * 0.33, 0.68, 0.23, CYAN, True))
    return parts


def mannequin():
    """A seated 1.8 m crew member, drawn as a ghost: thighs, shins, torso, upper arms and head."""
    return [
        box(-0.20, 0.45, -0.18, 0.20, 0.60, 0.26, None),
        box(-0.19, 0.12, 0.24, 0.19, 0.45, 0.36, None),
        box(-0.21, 0.55, -0.20, 0.21, 1.15, -0.02, None),
        box(-0.32, 0.70, -0.16, -0.22, 1.10, 0.02, None),
        box(0.22, 0.70, -0.16, 0.32, 1.10, 0.02, None),
        box(-0.11, 1.17, -0.15, 0.11, 1.42, 0.07, None),
    ]


# ---------------------------------------------------------------------------------------------- projection

def sub(a, b):
    return (a[0] - b[0], a[1] - b[1], a[2] - b[2])


def dot(a, b):
    return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]


def cross(a, b):
    return (a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])


def norm(a):
    length = math.sqrt(dot(a, a))
    return (a[0] / length, a[1] / length, a[2] / length)


class Camera:
    def __init__(self, eye, target, size, scale=None, fov=None):
        self.eye = eye
        self.forward = norm(sub(target, eye))
        up = (0.0, 1.0, 0.0) if abs(self.forward[1]) < 0.99 else (0.0, 0.0, 1.0)
        # The chair-local frame is x right, y up, z ahead: a left-handed set, as Minecraft's own (facing south,
        # your right is west). So right is up x forward here, and up is forward x right.
        self.right = norm(cross(up, self.forward))
        self.up = cross(self.forward, self.right)
        self.size = size
        self.scale = scale
        self.focal = None if fov is None else size[0] / 2 / math.tan(math.radians(fov) / 2)

    def depth(self, p):
        return dot(sub(p, self.eye), self.forward)

    def project(self, p):
        d = sub(p, self.eye)
        x, y, z = dot(d, self.right), dot(d, self.up), dot(d, self.forward)
        cx, cy = self.size[0] / 2, self.size[1] / 2
        if self.focal is None:
            return (cx + x * self.scale, cy - y * self.scale, z)
        z = max(z, 0.02)
        return (cx + x / z * self.focal, cy - y / z * self.focal, z)

    def faces_us(self, normal, centre):
        if self.focal is None:
            return dot(normal, self.forward) < 0
        return dot(normal, sub(self.eye, centre)) > 0


FACES = [
    ((1, 0, 0), lambda b: [(b[3], b[1], b[2]), (b[3], b[4], b[2]), (b[3], b[4], b[5]), (b[3], b[1], b[5])]),
    ((-1, 0, 0), lambda b: [(b[0], b[1], b[2]), (b[0], b[1], b[5]), (b[0], b[4], b[5]), (b[0], b[4], b[2])]),
    ((0, 1, 0), lambda b: [(b[0], b[4], b[2]), (b[0], b[4], b[5]), (b[3], b[4], b[5]), (b[3], b[4], b[2])]),
    ((0, -1, 0), lambda b: [(b[0], b[1], b[2]), (b[3], b[1], b[2]), (b[3], b[1], b[5]), (b[0], b[1], b[5])]),
    ((0, 0, 1), lambda b: [(b[0], b[1], b[5]), (b[3], b[1], b[5]), (b[3], b[4], b[5]), (b[0], b[4], b[5])]),
    ((0, 0, -1), lambda b: [(b[0], b[1], b[2]), (b[0], b[4], b[2]), (b[3], b[4], b[2]), (b[3], b[1], b[2])]),
]
LIGHT = norm((0.45, 0.8, 0.55))


def render(parts, camera, ghost=(), background=BACKGROUND, extra=None):
    """Draws boxes with painter's ordering and flat shading; emissive parts glow; ghosts are outlines."""
    w, h = camera.size
    image = Image.new("RGB", (w, h), background)
    glow = Image.new("RGB", (w, h), (0, 0, 0))
    draw = ImageDraw.Draw(image)
    glow_draw = ImageDraw.Draw(glow)
    if extra:
        extra(draw, camera)
    polygons = []
    for part in parts:
        for normal, corners in FACES:
            points = corners(part)
            centre = tuple(sum(p[i] for p in points) / 4 for i in range(3))
            if not camera.faces_us(normal, centre):
                continue
            if camera.focal is not None and min(camera.depth(p) for p in points) < 0.05:
                # Behind or at the eye: a seated view's own headrest and back. Not clipped, so left out.
                continue
            projected = [camera.project(p) for p in points]
            depth = camera.project(centre)[2]
            polygons.append((depth, projected, normal, part))
    polygons.sort(key=lambda item: -item[0])
    for _, projected, normal, part in polygons:
        colour, emissive = part[6], part[7]
        if emissive:
            fill = colour
        else:
            shade = 0.42 + 0.58 * max(0.0, dot(normal, LIGHT))
            fill = tuple(int(c * shade) for c in colour)
        outline = tuple(max(0, int(c * 0.55)) for c in fill)
        flat = [(p[0], p[1]) for p in projected]
        draw.polygon(flat, fill=fill, outline=outline)
        if emissive:
            glow_draw.polygon(flat, fill=colour)
    for part in ghost:
        for normal, corners in FACES:
            points = corners(part)
            if camera.focal is not None and min(camera.depth(p) for p in points) < 0.05:
                continue
            flat = [camera.project(p)[:2] for p in points]
            draw.line(flat + [flat[0]], fill=(120, 170, 200), width=1)
    glow = glow.filter(ImageFilter.GaussianBlur(6)).point(lambda v: v // 2)
    image = ImageChops.add(image, glow)
    return image


def ortho_grid(draw, camera, horizontal_axis):
    """Metre and block lines behind an orthographic view, and the deck."""
    for metres in range(-2, 3):
        a = camera.project(tuple(metres + 0.5 if i == horizontal_axis else 0.0 for i in range(3)))
        draw.line([(a[0], 0), (a[0], camera.size[1])], fill=GRID)
    for metres in range(0, 3):
        a = camera.project((0.0, float(metres), 0.0))
        draw.line([(0, a[1]), (camera.size[0], a[1])], fill=GRID if metres else (90, 100, 112), width=1 if metres else 2)


def standing_figure(draw, camera, x_offset, axis):
    """A 1.8 m standing crew member beside the chair, for scale."""
    def at(u, y):
        p = [0.0, y, 0.0]
        p[axis] = x_offset + u
        return camera.project(tuple(p))[:2]
    body = [at(-0.18, 0.0), at(-0.18, 0.85), at(-0.25, 0.85), at(-0.25, 1.45), at(-0.12, 1.5), at(-0.12, 1.55),
            at(0.12, 1.55), at(0.12, 1.5), at(0.25, 1.45), at(0.25, 0.85), at(0.18, 0.85), at(0.18, 0.0)]
    draw.polygon(body, outline=(120, 170, 200))
    a, b = at(-0.11, 1.57), at(0.11, 1.8)
    draw.ellipse([min(a[0], b[0]), min(a[1], b[1]), max(a[0], b[0]), max(a[1], b[1])], outline=(120, 170, 200))
    top = at(0.0, 1.8)
    draw.text((top[0] - 18, top[1] - 16), "1.8 m", fill=MUTED, font=font(12))


def rig_glasses(draw, camera):
    """Where the hologram rig's glasses stand from the seated eye (RigPanel), as faint outlines."""
    for name, (yaw, pitch, distance, width, height) in RIG.items():
        y, p = math.radians(yaw), math.radians(pitch)
        centre = (EYE[0] + math.sin(y) * math.cos(p) * distance, EYE[1] + math.sin(p) * distance,
                  EYE[2] + math.cos(y) * math.cos(p) * distance)
        right = (math.cos(y), 0.0, -math.sin(y))
        up = (-math.sin(p) * math.sin(y), math.cos(p), -math.sin(p) * math.cos(y))
        corners = []
        for su, sv in ((-1, -1), (1, -1), (1, 1), (-1, 1)):
            corners.append(tuple(centre[i] + right[i] * su * width / 2 + up[i] * sv * height / 2 for i in range(3)))
        flat = [camera.project(c)[:2] for c in corners]
        draw.polygon(flat, outline=CYAN)
        draw.text((flat[3][0] + 4, flat[3][1] + 2), name, fill=CYAN, font=font(13))


# ---------------------------------------------------------------------------------------------- the sheets

def label(image, text, sub_text=None):
    draw = ImageDraw.Draw(image)
    draw.text((12, 10), text, fill=INK, font=font(18))
    if sub_text:
        draw.text((12, 34), sub_text, fill=MUTED, font=font(13))
    return image


def concept_sheet(name, title, parts, out):
    size = (520, 520)
    scale = 200
    front = render(parts, Camera((0, 0.9, 5), (0, 0.9, 0), size, scale=scale), ghost=mannequin(),
                   extra=lambda d, c: (ortho_grid(d, c, 0), standing_figure(d, c, -0.95, 0)))
    side = render(parts, Camera((5, 0.9, 0), (0, 0.9, 0), size, scale=scale), ghost=mannequin(),
                  extra=lambda d, c: (ortho_grid(d, c, 2), standing_figure(d, c, 0.95, 2)))
    rear = render(parts, Camera((0, 0.9, -5), (0, 0.9, 0), size, scale=scale),
                  extra=lambda d, c: ortho_grid(d, c, 0))
    three = render(parts, Camera((1.7, 1.55, 1.9), (0, 0.75, 0), size, fov=50))
    sight = render(parts, Camera(EYE, (0, 1.29 - math.tan(math.radians(25)), 1.0), (1040, 520), fov=100),
                   extra=rig_glasses)
    label(front, "FRONT", "ghost: a seated 1.8 m crew member; grid: 1 m blocks")
    label(side, "SIDE (from the occupant's right)", "the occupant looks to the right of this view")
    label(rear, "REAR", "what the bridge crew see: spine, vents, conduit")
    label(three, "THREE-QUARTER")
    label(sight, "SEATED SIGHTLINE (eye 1.29 m)", "cyan outlines: where the rig's glasses stand (RigPanel); the status strip is above this view")
    sheet = Image.new("RGB", (1580, 1150), BACKGROUND)
    draw = ImageDraw.Draw(sheet)
    draw.text((20, 14), title, fill=INK, font=font(26))
    draw.text((20, 48), "CONCEPT FOR REVIEW: the proposed final design (master plan section 6.2), drawn from a box sketch. "
                        "Not the shipped model; the interim model is in the photographs.", fill=AMBER, font=font(15))
    sheet.paste(front, (20, 80))
    sheet.paste(side, (550, 80))
    sheet.paste(rear, (1060, 80))
    sheet.paste(three, (20, 610))
    sheet.paste(sight, (520, 610))
    path = os.path.join(out, "concept-" + name + ".png")
    sheet.save(path)
    print("wrote", path)


def read_cells(out):
    cells = {}
    path = os.path.join(out, "cells.txt")
    if not os.path.exists(path):
        return cells
    for line in open(path):
        parts = line.split()
        if len(parts) != 7 or parts[1] != "CELL":
            continue
        ship, dx, dy, dz, block = parts[2], int(parts[3]), int(parts[4]), int(parts[5]), parts[6]
        cells.setdefault(ship, {})[(dx, dy, dz)] = block
    return cells


def cell_colour(block):
    if block in ("minecraft:air", "minecraft:cave_air", "minecraft:void_air"):
        return None
    if "seat" in block or "chair" in block:
        return None
    if "glass" in block:
        return (90, 150, 190)
    if "console" in block or "viewscreen" in block:
        return (40, 150, 150)
    return (92, 98, 108)


def fit_sheet(ship, cells, parts, photos, out):
    if not cells:
        print("no cells for", ship)
        return
    unit = 46
    plan = Image.new("RGB", (11 * unit + 80, 15 * unit + 80), BACKGROUND)
    draw = ImageDraw.Draw(plan)
    ox, oz = 40 + 5 * unit, 40 + 7 * unit

    def plan_xy(x, z):
        # Looking down, the occupant's view (z) points up the sheet and their right (x) to the right.
        return (ox + x * unit, oz - z * unit)

    for (dx, dy, dz), block in cells.items():
        if dy not in (0, 1):
            continue
        colour = cell_colour(block)
        if colour is None:
            continue
        x0, y0 = plan_xy(dx - 0.5, dz + 0.5)
        draw.rectangle([x0, y0, x0 + unit, y0 + unit], fill=colour, outline=BACKGROUND)
    for dx in range(-5, 6):
        for dz in range(-7, 8):
            x0, y0 = plan_xy(dx - 0.5, dz + 0.5)
            draw.rectangle([x0, y0, x0 + unit, y0 + unit], outline=GRID)
    # The concept's footprint, from above.
    for part in parts:
        a, b = plan_xy(part[0], part[5]), plan_xy(part[3], part[2])
        draw.rectangle([a[0], a[1], b[0], b[1]], outline=CYAN if part[7] else (210, 214, 220))
    # The rig's glasses, from above: where the projections stand in the room.
    for name, (yaw, pitch, distance, width, height) in RIG.items():
        y = math.radians(yaw)
        reach = distance * math.cos(math.radians(pitch))
        cx, cz = EYE[0] + math.sin(y) * reach, EYE[2] + math.cos(y) * reach
        rx, rz = math.cos(y) * width / 2, -math.sin(y) * width / 2
        draw.line([plan_xy(cx - rx, cz - rz), plan_xy(cx + rx, cz + rz)], fill=CYAN, width=3)
    draw.text((10, 8), ship.upper() + ": PLAN, deck +0 and +1 (1 cell = 1 m)", fill=INK, font=font(15))
    draw.text((10, plan.size[1] - 24), "grey: hull and fittings  teal: consoles  blue: glass  cyan: rig glasses",
              fill=MUTED, font=font(12))

    section = Image.new("RGB", (15 * unit + 80, 6 * unit + 80), BACKGROUND)
    sdraw = ImageDraw.Draw(section)
    sx0, sy0 = 40 + 7 * unit, 40 + 5 * unit

    def section_xy(z, y):
        # Seen from the occupant's right: their view (z) points right, up is up.
        return (sx0 + z * unit, sy0 - y * unit)

    for (dx, dy, dz), block in cells.items():
        if dx != 0:
            continue
        colour = cell_colour(block)
        if colour is None:
            continue
        x0, y0 = section_xy(dz - 0.5, dy + 1)
        sdraw.rectangle([x0, y0, x0 + unit, y0 + unit], fill=colour, outline=BACKGROUND)
    for dz in range(-7, 8):
        for dy in range(-1, 5):
            x0, y0 = section_xy(dz - 0.5, dy + 1)
            sdraw.rectangle([x0, y0, x0 + unit, y0 + unit], outline=GRID)
    for part in parts:
        a, b = section_xy(part[2], part[4]), section_xy(part[5], part[1])
        sdraw.rectangle([a[0], a[1], b[0], b[1]], outline=CYAN if part[7] else (210, 214, 220))
    eye = section_xy(EYE[2], EYE[1])
    sdraw.ellipse([eye[0] - 4, eye[1] - 4, eye[0] + 4, eye[1] + 4], fill=AMBER)
    sdraw.text((eye[0] + 6, eye[1] - 18), "seated eye 1.29 m", fill=AMBER, font=font(12))
    # A crew member standing a metre and a half in front of the chair, for scale.
    feet = section_xy(1.5, 0.0)
    headtop = section_xy(1.5, 1.8)
    sdraw.line([feet, headtop], fill=(120, 170, 200), width=3)
    sdraw.text((headtop[0] + 6, headtop[1]), "1.8 m crew", fill=(120, 170, 200), font=font(12))
    sdraw.text((10, 8), ship.upper() + ": SECTION through the chair (occupant looks right)", fill=INK, font=font(15))

    thumbs = [p for p in photos if os.path.exists(p)]
    sheet_w = max(plan.size[0] + section.size[0] + 60, 1600)
    sheet = Image.new("RGB", (sheet_w, 90 + max(plan.size[1], section.size[1]) + 40 + 2 * 290), BACKGROUND)
    sd = ImageDraw.Draw(sheet)
    sd.text((20, 14), "Fit: the proposed chair in the " + ship.capitalize() + "'s real space", fill=INK,
            font=font(26))
    sd.text((20, 48), "Cells logged by the in-game harness round the chair; the outline is the section 6.2 concept; the "
                      "photographs are the interim chair in place.", fill=AMBER, font=font(15))
    sheet.paste(plan, (20, 80))
    sheet.paste(section, (plan.size[0] + 40, 80))
    y = 80 + max(plan.size[1], section.size[1]) + 30
    x = 20
    for path in thumbs[:10]:
        photo = Image.open(path).convert("RGB")
        photo.thumbnail((308, 280))
        if x + photo.size[0] > sheet_w:
            x = 20
            y += 290
        sheet.paste(photo, (x, y))
        ImageDraw.Draw(sheet).text((x + 6, y + 4), os.path.basename(path)[:-4], fill=INK, font=font(12))
        x += photo.size[0] + 10
    path = os.path.join(out, "fit-" + ship + ".png")
    sheet.save(path)
    print("wrote", path)


def main():
    out = sys.argv[1] if len(sys.argv) > 1 else "."
    os.makedirs(out, exist_ok=True)
    concept_sheet("conn-seat", "voidcraft:conn_seat: the Conn seat (single-seat craft)", conn_seat(), out)
    concept_sheet("command-chair", "voidcraft:command_chair: the Captain's command chair", command_chair(), out)
    cells = read_cells(out)
    views = ("front", "side", "rear", "three-quarter", "wide", "sightline-rig", "sightline-view")
    fit_sheet("halcyon", cells.get("halcyon", {}), conn_seat(),
              [os.path.join(out, "halcyon-" + v + ".png") for v in views], out)
    fit_sheet("endeavour", cells.get("endeavour", {}), command_chair(),
              [os.path.join(out, "endeavour-" + v + ".png") for v in views], out)


if __name__ == "__main__":
    main()
