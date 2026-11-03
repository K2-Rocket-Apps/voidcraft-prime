"""Builds ADR-0149's handheld phasers as real hard-surface meshes in Blender, bakes their textures and exports them.

Run with Blender's Python module (``pip install bpy==5.2.3`` into a Python 3.13 virtual environment):

    <venv>/bin/python scripts/blender/build_phasers.py [--preview <dir>]

It writes, under modules/voidcraft-client/src/main/resources/assets/voidcraft/:

  models/mesh/phaser_pistol.vmesh, phaser_rifle.vmesh   the meshes (format below), a full and a reduced level of detail
  textures/phaser/phaser_pistol.png, phaser_rifle.png   their baked textures (outside textures/item, which the
                                                        block atlas would stitch)

and, with ``--preview``, studio renders of each weapon into that directory.

Every part is modelled in pixel units (1 = 1/16 block) in Minecraft's item space: x to the right, y up, the barrel
along -z, centred on x = 8. Panels are extruded side profiles, round parts are 32-sided, slots and grooves are boolean
cuts, and every hard edge carries a three-segment bevel with hardened normals. The texture is baked from each
material's colour times ambient occlusion with a light edge-wear term, so creases and recesses keep their shading in
a game that has no ambient occlusion of its own for item meshes. Emissive materials are baked flat and their
triangles are flagged, so the game draws them at full brightness.

``.vmesh`` (little-endian): ``b"VMSH"``, u16 version (1), u16 level count; per level: f32 min xyz, f32 max xyz
(block units), u32 vertex count, u32 lit-triangle count, u32 emissive-triangle count; vertices as u16 x, y, z
(quantised to the box), i8 nx, ny, nz, u16 u, v (0..65535); then u16 or u32 indices (u32 when there are more than
65535 vertices), lit triangles first.
"""

import argparse
import math
import pathlib
import struct
import sys

import bpy  # noqa: I001 (bpy must be imported before bmesh)
import bmesh
from mathutils import Matrix, Vector

ROOT = pathlib.Path(__file__).resolve().parents[2]
ASSETS = ROOT / "modules/voidcraft-client/src/main/resources/assets/voidcraft"

# name: (base colour (linear-ish sRGB), emissive, edge wear)
MATERIALS = {
    "ceramic": ((0.93, 0.94, 0.95), False, 0.0),
    "ceramic_dark": ((0.66, 0.70, 0.74), False, 0.10),
    "gunmetal": ((0.20, 0.22, 0.25), False, 0.35),
    "polymer": ((0.07, 0.08, 0.09), False, 0.18),
    "carbon": ((0.11, 0.12, 0.14), False, 0.12),
    "chrome": ((0.62, 0.66, 0.70), False, 0.45),
    "gold": ((0.85, 0.58, 0.16), False, 0.40),
    "steel_blue": ((0.12, 0.27, 0.46), False, 0.25),
    "rubber": ((0.04, 0.045, 0.05), False, 0.05),
    "glass": ((0.03, 0.08, 0.10), False, 0.0),
    "glow_cyan": ((0.35, 0.92, 1.00), True, 0.0),
    "glow_core": ((0.80, 1.00, 1.00), True, 0.0),
    "glow_gold": ((1.00, 0.80, 0.35), True, 0.0),
    "glow_white": ((1.00, 0.98, 0.92), True, 0.0),
    "glow_red": ((1.00, 0.22, 0.15), True, 0.0),
    "glow_green": ((0.35, 1.00, 0.45), True, 0.0),
    "glow_amber": ((1.00, 0.62, 0.10), True, 0.0),
}

PARTS = []
CUTTERS = []


# --- Construction helpers -----------------------------------------------------------------------------------------

def reset():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    PARTS.clear()
    CUTTERS.clear()
    _CENTRE.clear()
    for name, (colour, emissive, _) in MATERIALS.items():
        if name not in bpy.data.materials:
            m = bpy.data.materials.new(name)
            m.diffuse_color = (*colour, 1.0)


def _link(bm, name, material, cutter=False):
    me = bpy.data.meshes.new(name)
    bm.normal_update()
    bm.to_mesh(me)
    bm.free()
    me.shade_smooth()  # smooth before the bevel, so its hardened normals keep flat faces flat
    ob = bpy.data.objects.new(name, me)
    bpy.context.scene.collection.objects.link(ob)
    if cutter:
        ob.hide_render = True
        ob.display_type = "WIRE"
        CUTTERS.append(ob)
    else:
        me.materials.append(bpy.data.materials[material])
        PARTS.append(ob)
    return ob


def chaikin(points, iterations, corners=()):
    """Rounds a closed polygon by corner cutting; the points whose indices are in corners stay sharp."""
    pts = [(p, i in corners) for i, p in enumerate(points)]
    for _ in range(iterations):
        out = []
        count = len(pts)
        for i in range(count):
            (a, sharp_a), (b, sharp_b) = pts[i], pts[(i + 1) % count]
            if sharp_a:
                out.append((a, True))
            q = (a[0] * 0.75 + b[0] * 0.25, a[1] * 0.75 + b[1] * 0.25)
            r = (a[0] * 0.25 + b[0] * 0.75, a[1] * 0.25 + b[1] * 0.75)
            if not sharp_a:
                out.append((q, False))
            if not sharp_b:
                out.append((r, False))
        pts = out
    return [p for p, _ in pts]


def profile(points_zy, x0, x1, material, name="profile", cutter=False, smooth=0, corners=(), taper=None):
    """A side profile (z, y) extruded across x from x0 to x1; optionally rounded (Chaikin) and tapered in plan.

    taper(z) is the width scale at z about the profile's centre line; 1 leaves the width alone.
    """
    if smooth:
        points_zy = chaikin(points_zy, smooth, corners)
    bm = bmesh.new()
    verts = [bm.verts.new((x0, y, z)) for (z, y) in points_zy]
    face = bm.faces.new(verts)
    geom = bmesh.ops.extrude_face_region(bm, geom=[face])["geom"]
    moved = [g for g in geom if isinstance(g, bmesh.types.BMVert)]
    bmesh.ops.translate(bm, verts=moved, vec=(x1 - x0, 0.0, 0.0))
    if taper is not None:
        mid = (x0 + x1) / 2.0
        for v in bm.verts:
            v.co.x = mid + (v.co.x - mid) * taper(v.co.z)
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    return _link(bm, name, material, cutter)


def ramp(z, z0, z1, s0, s1):
    """A linear width scale: s0 at and before z0, s1 at and after z1."""
    if z <= min(z0, z1):
        return s0 if z0 < z1 else s1
    if z >= max(z0, z1):
        return s1 if z0 < z1 else s0
    t = (z - z0) / (z1 - z0)
    return s0 + (s1 - s0) * t


def cuboid(frm, to, material, name="box", cutter=False):
    bm = bmesh.new()
    bmesh.ops.create_cube(bm, size=1.0)
    size = Vector(to) - Vector(frm)
    centre = (Vector(to) + Vector(frm)) / 2.0
    bmesh.ops.transform(bm, matrix=Matrix.Translation(centre) @ Matrix.Diagonal((*size, 1.0)), verts=bm.verts)
    return _link(bm, name, material, cutter)


def cylinder(centre, radius, z0, z1, material, segments=24, radius2=None, name="cyl", axis="z", cutter=False):
    """A cylinder (or cone, with radius2) whose axis runs along z (or x or y) from z0 to z1."""
    bm = bmesh.new()
    depth = z1 - z0
    bmesh.ops.create_cone(bm, cap_ends=True, segments=segments, radius1=radius,
                          radius2=radius if radius2 is None else radius2, depth=depth)
    rot = Matrix.Identity(4)
    if axis == "x":
        rot = Matrix.Rotation(math.radians(90), 4, "Y")
    elif axis == "y":
        rot = Matrix.Rotation(math.radians(-90), 4, "X")
    mid = (z0 + z1) / 2.0
    if axis == "z":
        loc = Vector((centre[0], centre[1], mid))
    elif axis == "x":
        loc = Vector((mid, centre[0], centre[1]))
    else:
        loc = Vector((centre[0], mid, centre[1]))
    bmesh.ops.transform(bm, matrix=Matrix.Translation(loc) @ rot, verts=bm.verts)
    return _link(bm, name, material, cutter)


def bevel(ob, width, segments=2, angle=30.0):
    mod = ob.modifiers.new("bevel", "BEVEL")
    mod.width = width
    mod.segments = segments
    mod.limit_method = "ANGLE"
    mod.angle_limit = math.radians(angle)
    mod.harden_normals = True
    mod.use_clamp_overlap = True
    mod.miter_outer = "MITER_ARC"
    return ob


def cut(ob, *cutters):
    for c in cutters:
        mod = ob.modifiers.new("cut", "BOOLEAN")
        mod.operation = "DIFFERENCE"
        mod.solver = "EXACT"
        mod.object = c
    # Booleans must run before the bevel, so the cut edges are bevelled too.
    bevels = [m for m in ob.modifiers if m.type == "BEVEL"]
    for m in bevels:
        name = m.name
        width, segments, angle = m.width, m.segments, m.angle_limit
        ob.modifiers.remove(m)
        bevel(ob, width, segments, math.degrees(angle))
        ob.modifiers[-1].name = name
    return ob


def mirror_x(ob):
    mod = ob.modifiers.new("mirror", "MIRROR")
    mod.use_axis = (True, False, False)
    mod.mirror_object = _centre_empty()
    return ob


_CENTRE = []


def _centre_empty():
    if not _CENTRE:
        e = bpy.data.objects.new("centre", None)
        e.location = (8.0, 0.0, 0.0)
        bpy.context.scene.collection.objects.link(e)
        _CENTRE.append(e)
    return _CENTRE[0]


def array(ob, count, offset):
    mod = ob.modifiers.new("array", "ARRAY")
    mod.count = count
    mod.use_relative_offset = False
    mod.use_constant_offset = True
    mod.constant_offset_displace = offset
    return ob


def rotate(ob, axis, degrees, pivot):
    m = (Matrix.Translation(pivot) @ Matrix.Rotation(math.radians(degrees), 4, axis)
         @ Matrix.Translation(-Vector(pivot)))
    ob.data.transform(m)
    return ob


def slot_cutters(x0, x1, y0, y1, z0, length, count, pitch, both_sides=True):
    c = cuboid((x0, y0, z0), (x1, y1, z0 + length), None, "slot", cutter=True)
    array(c, count, (0.0, 0.0, pitch))
    if both_sides:
        mirror_x(c)
    bevel(c, 0.06, 2)
    return c


def screw(x, y, z, axis="x", r=0.16):
    s = cylinder((y, z) if axis == "x" else (x, y), r, x - 0.05 if axis == "x" else z - 0.05,
                 x + 0.05 if axis == "x" else z + 0.05, "chrome", segments=10, axis=axis, name="screw")
    return bevel(s, 0.04, 1)


# --- The pistol ---------------------------------------------------------------------------------------------------

def build_pistol():
    reset()
    # Slide: a ceramic shell with a tapered nose and a swept rear, cut with a spine channel, side vents and seams.
    nose = (lambda z: ramp(z, 3.1, 5.6, 0.8, 1.0) * ramp(z, 11.0, 12.3, 1.0, 0.9))
    slide = profile([(3.0, 8.55), (3.0, 9.45), (3.7, 10.2), (5.2, 10.55), (10.3, 10.62), (11.75, 10.25),
                     (12.3, 9.4), (12.3, 8.55)], 6.85, 9.15, "ceramic", "slide", smooth=2, corners=(0, 7),
                    taper=nose)
    spine = cuboid((7.6, 10.12, 4.5), (8.4, 10.8, 10.4), None, "spine_cut", cutter=True)
    vents = slot_cutters(6.6, 7.32, 8.85, 9.45, 4.7, 0.42, 6, 0.78)
    seam_a = cuboid((6.6, 8.5, 6.95), (9.4, 10.6, 7.01), None, "seam", cutter=True)
    seam_b = cuboid((6.6, 8.5, 9.65), (9.4, 10.6, 9.71), None, "seam", cutter=True)
    led_bay = cuboid((9.0, 9.35, 10.0), (9.4, 9.95, 11.35), None, "led_bay", cutter=True)
    cut(bevel(slide, 0.16), spine, vents, seam_a, seam_b, led_bay)
    cuboid((7.66, 10.12, 4.55), (8.34, 10.42, 10.35), "gunmetal", "spine")
    cuboid((7.2, 8.8, 4.6), (8.8, 9.5, 9.5), "glow_cyan", "vent_core")
    for i, colour in enumerate(("glow_cyan", "glow_green", "glow_amber", "glow_red")):
        z = 10.12 + i * 0.3
        bevel(cuboid((9.0, 9.48, z), (9.17, 9.78, z + 0.2), colour, "led"), 0.03, 1)
    cuboid((8.95, 9.38, 10.02), (9.05, 9.92, 11.33), "polymer", "led_back")

    # Frame: gunmetal, with a lit conduit groove along each side and an accessory rail underneath.
    frame = profile([(2.6, 7.05), (2.6, 8.62), (12.35, 8.62), (12.5, 7.6), (11.9, 7.05)], 7.0, 9.0,
                    "gunmetal", "frame", smooth=2, corners=(1, 2), taper=lambda z: ramp(z, 2.6, 4.5, 0.86, 1.0))
    groove = cuboid((6.8, 7.62, 3.0), (7.12, 7.86, 11.7), None, "groove", cutter=True)
    mirror_x(groove)
    cut(bevel(frame, 0.12), groove)
    strip = cuboid((7.08, 7.66, 3.05), (7.14, 7.82, 11.65), "glow_cyan", "conduit")
    mirror_x(strip)
    for i in range(5):
        z = 3.1 + i * 0.62
        bevel(cuboid((7.3, 6.7, z), (8.7, 7.08, z + 0.34), "chrome", "rail_tooth"), 0.05, 2)
    bevel(cuboid((7.45, 6.85, 3.0), (8.55, 7.1, 6.3), "polymer", "rail"), 0.05, 2)
    for z in (4.2, 8.0, 11.2):
        mirror_x(screw(6.98, 7.95, z))

    # Emitter: collar, barrel, three cooling rings with lit gaps, a gold cone, a crystal and a white-hot lens.
    axis = (8.0, 8.5)
    bevel(cylinder(axis, 1.18, 2.6, 3.45, "polymer", name="collar"), 0.12)
    cylinder(axis, 0.72, 0.3, 2.7, "gunmetal", name="barrel")
    for i, z in enumerate((2.05, 1.5, 0.95)):
        bevel(cylinder(axis, 1.02, z, z + 0.24, "chrome", name="ring"), 0.06, 2)
        if i < 2:
            cylinder(axis, 0.86, z - 0.31, z, "glow_cyan", name="ring_glow")
    bevel(cylinder(axis, 0.84, 0.05, 0.4, "gold", radius2=0.62, name="cone"), 0.05, 2)
    cylinder(axis, 0.42, -0.25, 0.08, "glow_gold", segments=8, radius2=0.18, name="crystal")
    cylinder(axis, 0.2, -0.35, -0.22, "glow_white", segments=16, name="lens")
    for side in (-1, 1):
        prong = cuboid((8.0 + side * 0.98 - 0.12, 8.38, 0.15), (8.0 + side * 0.98 + 0.12, 8.62, 2.65), "chrome",
                       "prong")
        bevel(prong, 0.05, 2)
    bevel(cuboid((7.35, 7.05, 0.9), (8.65, 7.5, 3.4), "polymer", "under_shroud"), 0.1)
    # Side guards hugging the emitter, each with a long window onto the rings.
    guard_window = cuboid((6.3, 8.2, 0.75), (9.7, 8.8, 2.55), None, "guard_window", cutter=True)
    bevel(guard_window, 0.2, 3)
    for x0, x1 in ((6.72, 6.98), (9.02, 9.28)):
        plate = profile([(3.4, 9.55), (1.6, 9.5), (0.3, 9.05), (0.3, 7.95), (1.6, 7.55), (3.4, 7.5)], x0, x1,
                        "ceramic_dark", "emitter_guard", smooth=2, corners=(0, 5))
        cut(bevel(plate, 0.08, 3), guard_window)
    cylinder((8.0, 7.28), 0.12, 0.75, 0.92, "glow_red", segments=12, name="aim_led")

    # Rear: heat-sink fins, the rear cap and a gold power coupling.
    for i in range(5):
        z = 12.0 + i * 0.27
        bevel(cuboid((7.1, 7.25, z), (8.9, 10.05, z + 0.13), "chrome" if i % 2 else "gunmetal", "fin"), 0.04, 2)
    bevel(cuboid((7.05, 7.2, 13.3), (8.95, 10.15, 13.6), "ceramic", "rear_cap"), 0.1)
    bevel(cylinder((8.0, 8.7), 0.42, 13.6, 13.85, "gold", name="coupling"), 0.05, 2)
    cylinder((8.0, 8.7), 0.18, 13.85, 13.9, "glow_cyan", segments=16, name="coupling_glow")

    # Holographic sight: base, a framed window, a tinted glass pane and a lit reticle.
    bevel(cuboid((7.35, 10.3, 8.6), (8.65, 10.7, 10.7), "polymer", "sight_base"), 0.08)
    frame_cut = cuboid((7.56, 10.86, 9.0), (8.44, 12.0, 10.0), None, "sight_window", cutter=True)
    cut(bevel(cuboid((7.36, 10.7, 9.3), (8.64, 12.2, 9.7), "gunmetal", "sight_frame"), 0.08), frame_cut)
    cuboid((7.56, 10.86, 9.48), (8.44, 12.0, 9.52), "glass", "sight_glass")
    cylinder((8.0, 11.42), 0.07, 9.43, 9.47, "glow_red", segments=12, name="reticle")
    bevel(cuboid((7.82, 10.3, 4.1), (8.18, 10.85, 4.5), "gunmetal", "front_sight"), 0.05, 2)
    cuboid((7.95, 10.7, 4.08), (8.05, 10.8, 4.1), "glow_cyan", "front_sight_dot")

    # Trigger guard and a curved trigger.
    guard_hole = profile([(7.2, 7.3), (7.45, 5.6), (9.55, 5.55), (9.85, 7.3)], 7.0, 9.0, None, "guard_hole",
                         cutter=True, smooth=3, corners=(0, 3))
    guard = profile([(6.6, 7.1), (6.75, 6.2), (7.15, 5.05), (9.9, 4.95), (10.5, 5.5), (10.3, 7.1)], 7.62, 8.38,
                    "polymer", "guard", smooth=3, corners=(0, 5))
    cut(bevel(guard, 0.12), guard_hole)
    trigger = profile([(8.25, 7.08), (8.0, 6.35), (8.05, 5.75), (8.4, 5.8), (8.55, 6.5), (8.7, 7.08)], 7.84, 8.16,
                      "chrome", "trigger")
    bevel(trigger, 0.06, 2)

    # Grip: a raked, rounded polymer body with finger scallops, carbon panels, a lit charge meter and a base plate.
    grip_pts = [(9.5, 7.08), (12.3, 7.08), (12.75, 5.8), (12.95, 4.2), (13.4, 2.2), (13.3, 1.25), (10.6, 1.0),
                (10.3, 2.2), (10.0, 3.6), (9.7, 5.2)]
    grip = profile(grip_pts, 7.12, 8.88, "polymer", "grip", smooth=3, corners=(0, 1))
    scallops = []
    for y in (2.6, 3.85, 5.1):
        scallops.append(cylinder((y, 9.9), 0.5, 6.9, 9.1, None, segments=24, axis="x", name="scallop",
                                 cutter=True))
    cut(bevel(grip, 0.32, 4), *scallops)
    panel_pts = [(10.1, 6.6), (12.05, 6.6), (12.45, 5.4), (12.6, 4.1), (12.95, 2.2), (10.95, 1.9), (10.55, 3.6),
                 (10.25, 5.1)]
    meter_cuts = []
    for i in range(5):
        c = cuboid((6.8, 2.55 + i * 0.75, 11.15), (7.15, 3.0 + i * 0.75, 11.75), None, "meter", cutter=True)
        mirror_x(c)
        meter_cuts.append(c)
    panel = profile(panel_pts, 6.98, 7.16, "carbon", "grip_panel", smooth=3)
    mirror_x(panel)
    cut(bevel(panel, 0.06, 2), *meter_cuts)
    for i in range(7):
        y = 2.45 + i * 0.55
        rib = cuboid((6.9, y, 10.85), (6.99, y + 0.18, 11.08), "polymer", "grip_rib")
        mirror_x(bevel(rib, 0.03, 1))
    for i in range(5):
        y = 2.55 + i * 0.75
        c = cuboid((7.08, y + 0.04, 11.2), (7.14, y + 0.41, 11.7), "glow_cyan", "meter_bar")
        mirror_x(c)
    bevel(profile([(10.4, 1.62), (13.3, 1.95), (13.4, 1.4), (10.5, 1.0)], 7.05, 8.95, "gunmetal", "base_plate"),
          0.1)
    bevel(cuboid((7.5, 0.9, 11.2), (8.5, 1.15, 12.4), "gold", "cell_tab"), 0.05, 2)
    return finish("phaser_pistol")


# --- The rifle ----------------------------------------------------------------------------------------------------

def build_rifle():
    reset()
    # Upper receiver: ceramic, swept front and rear, with vents, seams and an LED bay.
    upper = profile([(3.7, 8.35), (3.7, 9.6), (4.6, 10.45), (6.0, 10.65), (12.6, 10.65), (13.9, 10.15),
                     (14.4, 9.2), (14.4, 8.35)], 6.7, 9.3, "ceramic", "upper", smooth=2, corners=(0, 7),
                    taper=lambda z: ramp(z, 3.7, 6.0, 0.82, 1.0))
    vents = slot_cutters(6.45, 7.18, 8.75, 9.5, 5.0, 0.42, 6, 0.75)
    seams = [cuboid((6.4, 8.3, z), (9.6, 10.7, z + 0.06), None, "seam", cutter=True) for z in (7.85, 10.35)]
    led_bay = cuboid((9.12, 9.3, 10.6), (9.5, 9.95, 12.4), None, "led_bay", cutter=True)
    rail_cut = cuboid((7.55, 10.3, 5.0), (8.45, 10.8, 12.6), None, "rail_cut", cutter=True)
    cut(bevel(upper, 0.16), vents, led_bay, rail_cut, *seams)
    cuboid((7.0, 8.7, 4.9), (9.0, 9.55, 9.6), "glow_cyan", "vent_core")
    for i, colour in enumerate(("glow_cyan", "glow_green", "glow_amber", "glow_red")):
        z = 10.75 + i * 0.4
        bevel(cuboid((9.12, 9.45, z), (9.3, 9.8, z + 0.25), colour, "led"), 0.03, 1)
    cuboid((9.08, 9.32, 10.62), (9.16, 9.93, 12.38), "polymer", "led_back")
    # Top rail.
    bevel(cuboid((7.6, 10.3, 5.0), (8.4, 10.6, 12.6), "gunmetal", "rail"), 0.05, 2)
    for i in range(12):
        z = 5.15 + i * 0.62
        bevel(cuboid((7.45, 10.6, z), (8.55, 10.85, z + 0.32), "gunmetal", "rail_tooth"), 0.04, 2)

    # Lower receiver with lit conduits.
    lower = profile([(3.4, 6.85), (3.4, 8.47), (14.6, 8.47), (14.75, 7.4), (14.1, 6.85)], 6.85, 9.15,
                    "gunmetal", "lower", smooth=2, corners=(1, 2), taper=lambda z: ramp(z, 3.4, 5.0, 0.85, 1.0))
    groove = cuboid((6.65, 7.5, 3.4), (6.98, 7.75, 14.3), None, "groove", cutter=True)
    mirror_x(groove)
    cut(bevel(lower, 0.12), groove)
    strip = cuboid((6.94, 7.54, 3.45), (7.0, 7.71, 14.25), "glow_cyan", "conduit")
    mirror_x(strip)
    for z in (4.4, 9.9, 13.6):
        mirror_x(screw(6.83, 7.95, z))

    # Barrel: cooling fins, a vented shroud over a lit core.
    axis = (8.0, 8.85)
    for i in range(6):
        z = 2.0 + i * 0.32
        bevel(cylinder(axis, 1.42, z, z + 0.14, "chrome", name="fin"), 0.04, 2)
    cylinder(axis, 0.82, -6.5, 4.0, "glow_cyan", name="core")
    shroud = cylinder(axis, 1.08, -6.5, 2.0, "gunmetal", name="shroud")
    top_slots = cuboid((7.55, 9.4, -5.9), (8.45, 10.2, -5.1), None, "shroud_slot", cutter=True)
    array(top_slots, 5, (0.0, 0.0, 1.45))
    side_slots = cuboid((6.7, 8.5, -5.2), (7.3, 9.2, -4.6), None, "shroud_slot", cutter=True)
    array(side_slots, 5, (0.0, 0.0, 1.45))
    mirror_x(side_slots)
    bevel(top_slots, 0.08, 2)
    bevel(side_slots, 0.08, 2)
    cut(bevel(shroud, 0.1), top_slots, side_slots)
    for z in (-6.2, 1.4):
        bevel(cylinder(axis, 1.18, z, z + 0.4, "gold", name="band"), 0.06, 2)

    # Muzzle: a slotted brake, four prongs, the crystal and the lens.
    brake = cylinder(axis, 1.15, -8.4, -6.5, "polymer", name="brake")
    brake_slots = cuboid((6.6, 8.55, -8.0), (9.4, 9.15, -7.6), None, "brake_slot", cutter=True)
    array(brake_slots, 2, (0.0, 0.0, 0.7))
    cut(bevel(brake, 0.1), brake_slots)
    cylinder(axis, 0.9, -8.1, -6.6, "glow_cyan", name="brake_glow")
    for ang in (0, 90, 180, 270):
        dx = math.cos(math.radians(ang)) * 0.95
        dy = math.sin(math.radians(ang)) * 0.95
        p = cuboid((8.0 + dx - 0.15, 8.85 + dy - 0.15, -9.9), (8.0 + dx + 0.15, 8.85 + dy + 0.15, -8.3), "chrome",
                   "prong")
        bevel(p, 0.05, 2)
        bevel(cuboid((8.0 + dx - 0.19, 8.85 + dy - 0.19, -10.15), (8.0 + dx + 0.19, 8.85 + dy + 0.19, -9.9),
                     "gold", "prong_tip"), 0.05, 2)
    cylinder(axis, 0.5, -9.4, -8.4, "glow_gold", segments=8, radius2=0.2, name="crystal")
    cylinder(axis, 0.22, -9.55, -9.35, "glow_white", segments=16, name="lens")

    # Under-barrel capacitor bank and a vertical foregrip.
    cap_axis = (8.0, 7.0)
    bevel(cylinder(cap_axis, 0.62, -4.6, 1.8, "gunmetal", name="capacitor"), 0.08)
    for i in range(3):
        z = -4.0 + i * 1.9
        bevel(cylinder(cap_axis, 0.72, z, z + 0.45, "gold", name="cap_band"), 0.05, 2)
    cylinder(cap_axis, 0.4, -4.75, -4.6, "glow_cyan", name="cap_glow")
    fore = profile([(-2.4, 6.5), (-0.6, 6.5), (-0.75, 3.7), (-2.25, 3.55)], 7.35, 8.65, "polymer", "foregrip",
                   smooth=2, corners=(0, 1))
    fore_scallops = [cylinder((y, -2.55), 0.32, 7.1, 8.9, None, segments=20, axis="x", name="scallop", cutter=True)
                     for y in (4.3, 5.2)]
    cut(bevel(fore, 0.25, 4), *fore_scallops)
    bevel(cuboid((7.25, 3.25, -2.55), (8.75, 3.6, -0.5), "gunmetal", "fore_cap"), 0.08)
    bevel(cuboid((7.45, 6.4, 1.6), (8.55, 7.0, 3.8), "polymer", "fore_mount"), 0.08)

    # Scope: rings, tube, objective bell, eyepiece, lenses, turrets and a rangefinder.
    s_axis = (8.0, 12.1)
    for z in (6.1, 10.1):
        bevel(cuboid((7.35, 10.75, z), (8.65, 11.55, z + 0.7), "gunmetal", "mount"), 0.08)
        bevel(cylinder(s_axis, 0.86, z - 0.05, z + 0.75, "chrome", name="ring"), 0.06, 2)
    bevel(cylinder(s_axis, 0.7, 5.0, 11.2, "polymer", name="scope_tube"), 0.06, 2)
    bevel(cylinder(s_axis, 1.0, 3.7, 5.1, "gunmetal", radius2=0.72, name="objective"), 0.08)
    cylinder(s_axis, 0.86, 3.62, 3.72, "glass", name="objective_glass")
    cylinder(s_axis, 0.3, 3.6, 3.64, "glow_cyan", segments=16, name="objective_glint")
    bevel(cylinder(s_axis, 0.86, 11.2, 12.3, "rubber", radius2=0.92, name="eyepiece"), 0.08)
    cylinder(s_axis, 0.6, 12.3, 12.34, "glass", name="eye_glass")
    bevel(cylinder((8.0, 7.6), 0.34, 12.75, 13.35, "chrome", axis="y", name="turret"), 0.05, 2)
    bevel(cylinder((12.1, 7.6), 0.34, 8.7, 9.3, "chrome", axis="x", name="turret_side"), 0.05, 2)
    bevel(cuboid((6.6, 11.65, 5.6), (7.35, 12.45, 7.4), "gunmetal", "rangefinder"), 0.08)
    cylinder((6.97, 12.05), 0.22, 5.48, 5.62, "glow_red", segments=12, name="rangefinder_lens")

    # Power pack bay with a lit six-segment meter each side.
    pack = cuboid((7.0, 4.25, 6.2), (9.0, 6.9, 9.7), "polymer", "pack")
    meter_cuts = []
    for i in range(6):
        c = cuboid((6.8, 4.75, 6.5 + i * 0.5), (7.15, 6.35, 6.84 + i * 0.5), None, "meter", cutter=True)
        mirror_x(c)
        meter_cuts.append(c)
    cut(bevel(pack, 0.12), *meter_cuts)
    cuboid((7.1, 4.8, 6.45), (8.9, 6.3, 9.5), "glow_cyan", "pack_core")
    bevel(cuboid((7.1, 3.95, 6.3), (8.9, 4.3, 9.6), "gold", "pack_base"), 0.06, 2)

    # Trigger guard, trigger and the pistol grip.
    guard_hole = profile([(10.05, 7.1), (10.25, 5.5), (12.15, 5.45), (12.5, 7.1)], 7.0, 9.0, None,
                         "guard_hole", cutter=True, smooth=3, corners=(0, 3))
    guard = profile([(9.75, 6.9), (9.9, 5.0), (12.6, 4.85), (13.15, 5.45), (12.95, 6.9)], 7.62, 8.38,
                    "polymer", "guard", smooth=3, corners=(0, 4))
    cut(bevel(guard, 0.12), guard_hole)
    bevel(profile([(11.1, 6.88), (10.85, 6.2), (10.9, 5.65), (11.25, 5.7), (11.4, 6.4), (11.55, 6.88)], 7.84, 8.16,
                  "chrome", "trigger"), 0.06, 2)
    grip = profile([(12.3, 6.9), (14.5, 6.9), (14.95, 5.6), (15.15, 4.2), (15.55, 2.5), (15.45, 1.7),
                    (12.95, 1.5), (12.75, 2.6), (12.5, 3.9), (12.25, 5.4)], 7.12, 8.88, "polymer", "grip",
                   smooth=3, corners=(0, 1))
    scallops = [cylinder((y, 12.6), 0.45, 6.9, 9.1, None, segments=24, axis="x", name="scallop", cutter=True)
                for y in (3.0, 4.15, 5.3)]
    cut(bevel(grip, 0.3, 4), *scallops)
    panel = profile([(12.85, 6.4), (14.25, 6.4), (14.55, 5.3), (14.7, 4.1), (15.05, 2.55), (13.35, 2.25),
                     (13.15, 3.8), (12.85, 5.2)], 6.98, 7.16, "carbon", "grip_panel", smooth=3)
    mirror_x(panel)
    bevel(panel, 0.06, 2)
    for i in range(6):
        y = 2.9 + i * 0.55
        rib = cuboid((6.9, y, 13.45), (6.99, y + 0.18, 14.0), "polymer", "grip_rib")
        mirror_x(bevel(rib, 0.03, 1))

    # Skeleton stock with a lit conduit through it, a carbon cheek rest and a rubber butt pad.
    hole = profile([(15.4, 9.15), (20.9, 8.95), (20.9, 5.7), (16.0, 6.65)], 7.0, 9.0, None, "stock_hole",
                   cutter=True, smooth=3)
    stock = profile([(14.2, 10.35), (21.7, 10.05), (23.0, 10.45), (23.0, 4.0), (21.7, 4.0), (15.2, 5.85),
                     (14.2, 6.5)], 7.15, 8.85, "ceramic", "stock", smooth=3, corners=(0, 2, 3, 6))
    cut(bevel(stock, 0.2), hole)
    conduit = cylinder((8.0, 7.6), 0.18, 15.6, 21.0, "glow_core", segments=16, name="stock_conduit")
    rotate(conduit, "X", 9.5, (8.0, 7.6, 18.3))
    for z in (15.9, 20.6):
        bevel(cylinder((8.0, 7.6), 0.32, z - 0.2, z + 0.2, "gold", segments=16, name="conduit_clamp"), 0.04, 2)
    bevel(profile([(15.8, 10.3), (21.0, 10.05), (21.2, 10.75), (16.0, 11.0)], 7.3, 8.7, "carbon", "cheek"), 0.12)
    bevel(cuboid((7.05, 3.8, 23.0), (8.95, 10.65, 23.55), "rubber", "butt_pad"), 0.15)
    for z in (17.0, 19.5):
        mirror_x(screw(7.13, 9.6, z))
    plate = cuboid((7.1, 6.0, 21.75), (7.16, 8.6, 22.7), "steel_blue", "stock_plate")
    mirror_x(plate)
    return finish("phaser_rifle")


# --- Baking and export --------------------------------------------------------------------------------------------

def apply_all():
    for ob in PARTS:
        bpy.context.view_layer.objects.active = ob
        for m in list(ob.modifiers):
            with bpy.context.temp_override(object=ob, active_object=ob):
                bpy.ops.object.modifier_apply(modifier=m.name)
        # A boolean cut adds the cutter's (empty) slot; the faces it made are the host's material.
        slots = list(ob.data.materials)
        empty = [i for i, m in enumerate(slots) if m is None]
        if empty:
            keep = next(i for i, m in enumerate(slots) if m is not None)
            for poly in ob.data.polygons:
                if poly.material_index in empty:
                    poly.material_index = keep
            for i in sorted(empty, reverse=True):
                ob.data.materials.pop(index=i)
    for c in CUTTERS:
        bpy.data.objects.remove(c, do_unlink=True)
    CUTTERS.clear()


def join(name):
    bpy.ops.object.select_all(action="DESELECT")
    for ob in PARTS:
        ob.select_set(True)
    bpy.context.view_layer.objects.active = PARTS[0]
    bpy.ops.object.join()
    ob = bpy.context.view_layer.objects.active
    ob.name = name
    ob.data.name = name
    return ob


def unwrap(ob):
    bpy.context.view_layer.objects.active = ob
    ob.select_set(True)
    bpy.ops.object.mode_set(mode="EDIT")
    bpy.ops.mesh.select_all(action="SELECT")
    bpy.ops.uv.smart_project(angle_limit=math.radians(60), island_margin=0.004, area_weight=0.0,
                             scale_to_bounds=True)
    bpy.ops.uv.pack_islands(margin=0.004, rotate=True)
    bpy.ops.object.mode_set(mode="OBJECT")


def bake_material_nodes(image):
    """Each material becomes an emission of its baked colour, so one EMIT bake writes the final texture."""
    for name, (colour, emissive, wear) in MATERIALS.items():
        m = bpy.data.materials[name]
        m.use_nodes = True
        nt = m.node_tree
        nt.nodes.clear()
        out = nt.nodes.new("ShaderNodeOutputMaterial")
        emit = nt.nodes.new("ShaderNodeEmission")
        nt.links.new(emit.outputs[0], out.inputs["Surface"])
        rgb = nt.nodes.new("ShaderNodeRGB")
        rgb.outputs[0].default_value = (*colour, 1.0)
        if emissive:
            nt.links.new(rgb.outputs[0], emit.inputs["Color"])
        else:
            ao = nt.nodes.new("ShaderNodeAmbientOcclusion")
            ao.samples = 24
            ao.inputs["Distance"].default_value = 0.9
            ao_curve = nt.nodes.new("ShaderNodeMath")
            ao_curve.operation = "POWER"
            ao_curve.inputs[1].default_value = 0.55
            nt.links.new(ao.outputs["AO"], ao_curve.inputs[0])
            mix_ao = nt.nodes.new("ShaderNodeMix")
            mix_ao.data_type = "RGBA"
            mix_ao.blend_type = "MULTIPLY"
            mix_ao.inputs["Factor"].default_value = 1.0
            nt.links.new(rgb.outputs[0], mix_ao.inputs[6])
            nt.links.new(ao_curve.outputs[0], mix_ao.inputs[7])
            # Edge wear: where a rounded-edge normal (the Bevel node) leaves the true normal, the edge is lightened
            # toward worn metal. It reads edges from geometry, so it does not depend on how the mesh is triangulated.
            geo = nt.nodes.new("ShaderNodeNewGeometry")
            edge_normal = nt.nodes.new("ShaderNodeBevel")
            edge_normal.samples = 8
            edge_normal.inputs["Radius"].default_value = 0.09
            edge_dot = nt.nodes.new("ShaderNodeVectorMath")
            edge_dot.operation = "DOT_PRODUCT"
            nt.links.new(edge_normal.outputs[0], edge_dot.inputs[0])
            nt.links.new(geo.outputs["Normal"], edge_dot.inputs[1])
            edge = nt.nodes.new("ShaderNodeMapRange")
            edge.inputs["From Min"].default_value = 0.985
            edge.inputs["From Max"].default_value = 0.8
            edge.inputs["To Min"].default_value = 0.0
            edge.inputs["To Max"].default_value = 1.0
            nt.links.new(edge_dot.outputs["Value"], edge.inputs["Value"])
            wear_amount = nt.nodes.new("ShaderNodeMath")
            wear_amount.operation = "MULTIPLY"
            wear_amount.inputs[1].default_value = wear
            nt.links.new(edge.outputs["Result"], wear_amount.inputs[0])
            mix_wear = nt.nodes.new("ShaderNodeMix")
            mix_wear.data_type = "RGBA"
            mix_wear.blend_type = "SCREEN"
            nt.links.new(wear_amount.outputs[0], mix_wear.inputs["Factor"])
            nt.links.new(mix_ao.outputs[2], mix_wear.inputs[6])
            mix_wear.inputs[7].default_value = (0.9, 0.92, 0.95, 1.0)
            nt.links.new(mix_wear.outputs[2], emit.inputs["Color"])
        tex = nt.nodes.new("ShaderNodeTexImage")
        tex.image = image
        nt.nodes.active = tex


def bake(ob, size):
    image = bpy.data.images.new(ob.name + "_bake", width=size, height=size, alpha=False)
    image.colorspace_settings.name = "sRGB"
    bake_material_nodes(image)
    scene = bpy.context.scene
    scene.render.engine = "CYCLES"
    scene.cycles.device = "CPU"
    scene.cycles.samples = 32
    scene.render.bake.margin = 6
    scene.render.bake.use_clear = True
    scene.view_settings.view_transform = "Standard"
    bpy.ops.object.select_all(action="DESELECT")
    ob.select_set(True)
    bpy.context.view_layer.objects.active = ob
    bpy.ops.object.bake(type="EMIT")
    return image


def save_png(image, path):
    path.parent.mkdir(parents=True, exist_ok=True)
    image.filepath_raw = str(path)
    image.file_format = "PNG"
    image.save()


def level(ob, ratio):
    """The evaluated mesh at a decimation ratio: per-corner normals and UVs, lit and emissive triangles."""
    work = ob.copy()
    work.data = ob.data.copy()
    bpy.context.scene.collection.objects.link(work)
    if ratio < 1.0:
        mod = work.modifiers.new("lod", "DECIMATE")
        mod.ratio = ratio
        mod.use_collapse_triangulate = True
        with bpy.context.temp_override(object=work, active_object=work):
            bpy.ops.object.modifier_apply(modifier=mod.name)
    me = work.data
    me.calc_loop_triangles()
    uv = me.uv_layers.active.data
    normals = me.corner_normals
    emissive = {i for i, m in enumerate(me.materials) if MATERIALS[m.name.split(".")[0]][1]}
    verts = {}
    vlist = []
    lit, glow = [], []
    for tri in me.loop_triangles:
        idx = []
        for loop in tri.loops:
            co = me.vertices[me.loops[loop].vertex_index].co
            n = normals[loop].vector
            u, v = uv[loop].uv
            key = (round(co.x, 4), round(co.y, 4), round(co.z, 4), round(n.x, 2), round(n.y, 2), round(n.z, 2),
                   round(u, 5), round(v, 5))
            if key not in verts:
                verts[key] = len(vlist)
                vlist.append((co.x / 16.0, co.y / 16.0, co.z / 16.0, n.x, n.y, n.z, u, 1.0 - v))
            idx.append(verts[key])
        (glow if tri.material_index in emissive else lit).append(idx)
    bpy.data.objects.remove(work, do_unlink=True)
    return vlist, lit, glow


def write_vmesh(path, levels):
    out = bytearray(b"VMSH")
    out += struct.pack("<HH", 1, len(levels))
    for vlist, lit, glow in levels:
        lo = [min(v[i] for v in vlist) for i in range(3)]
        hi = [max(v[i] for v in vlist) for i in range(3)]
        out += struct.pack("<6f", *lo, *hi)
        out += struct.pack("<III", len(vlist), len(lit), len(glow))
        for x, y, z, nx, ny, nz, u, v in vlist:
            q = [int(round((c - lo[i]) / max(1e-9, hi[i] - lo[i]) * 65535)) for i, c in enumerate((x, y, z))]
            out += struct.pack("<HHHbbbHH", *q, max(-127, min(127, int(round(nx * 127)))),
                               max(-127, min(127, int(round(ny * 127)))), max(-127, min(127, int(round(nz * 127)))),
                               max(0, min(65535, int(round(u * 65535)))), max(0, min(65535, int(round(v * 65535)))))
        fmt = "<H" if len(vlist) <= 65535 else "<I"
        for tri in lit + glow:
            for i in tri:
                out += struct.pack(fmt, i)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(bytes(out))


def finish(name):
    apply_all()
    ob = join(name)
    unwrap(ob)
    image = bake(ob, 1024)
    save_png(image, ASSETS / "textures/phaser" / (name + ".png"))
    levels = [level(ob, 1.0), level(ob, 0.3)]
    write_vmesh(ASSETS / "models/mesh" / (name + ".vmesh"), levels)
    print(name, "triangles", [len(l[1]) + len(l[2]) for l in levels], "vertices", [len(l[0]) for l in levels])
    return ob, image


# --- Previews -----------------------------------------------------------------------------------------------------

def preview(ob, image, directory, name):
    """Studio renders of the baked weapon: the texture as colour, emissive parts glowing."""
    for m in ob.data.materials:
        nt = m.node_tree
        base_name = m.name.split(".")[0]
        emissive = MATERIALS[base_name][1]
        nt.nodes.clear()
        out = nt.nodes.new("ShaderNodeOutputMaterial")
        tex = nt.nodes.new("ShaderNodeTexImage")
        tex.image = image
        bsdf = nt.nodes.new("ShaderNodeBsdfPrincipled")
        nt.links.new(tex.outputs[0], bsdf.inputs["Base Color"])
        metal = base_name in ("gunmetal", "chrome", "gold")
        bsdf.inputs["Metallic"].default_value = 0.6 if metal else 0.0
        bsdf.inputs["Roughness"].default_value = 0.35 if metal else 0.5
        if emissive:
            nt.links.new(tex.outputs[0], bsdf.inputs["Emission Color"])
            bsdf.inputs["Emission Strength"].default_value = 4.0
        nt.links.new(bsdf.outputs[0], out.inputs["Surface"])
    scene = bpy.context.scene
    scene.render.engine = "CYCLES"
    scene.cycles.samples = 48
    scene.render.resolution_x = 1200
    scene.render.resolution_y = 700
    scene.render.film_transparent = False
    world = bpy.data.worlds.new("studio")
    world.use_nodes = True
    bg = world.node_tree.nodes["Background"]
    bg.inputs[0].default_value = (0.02, 0.025, 0.035, 1.0)
    bg.inputs[1].default_value = 1.0
    scene.world = world
    scene.view_settings.view_transform = "AgX"
    for (loc, energy, size) in (((30, 30, -10), 3500, 10), ((-25, 15, 25), 1800, 12), ((0, -20, 10), 600, 20)):
        light = bpy.data.lights.new("light", "AREA")
        light.energy = energy
        light.size = size
        lob = bpy.data.objects.new("light", light)
        lob.location = loc
        scene.collection.objects.link(lob)
        lob.rotation_euler = (Vector((8, 8, 6)) - Vector(loc)).to_track_quat("-Z", "Y").to_euler()
    centre = Vector([sum(c) / 8.0 for c in zip(*[ob.matrix_world @ Vector(b) for b in ob.bound_box])])
    cam_data = bpy.data.cameras.new("cam")
    cam_data.lens = 60
    cam = bpy.data.objects.new("cam", cam_data)
    scene.collection.objects.link(cam)
    scene.camera = cam
    span = max(ob.dimensions)
    for i, (dx, dy, dz) in enumerate(((1.0, 0.35, -0.55), (1.0, 0.05, 0.0), (-1.0, 0.45, 0.6))):
        direction = Vector((dx, dy, dz)).normalized()
        cam.location = centre + direction * span * 1.9
        forward = (centre - cam.location).normalized()
        right = forward.cross(Vector((0.0, 1.0, 0.0))).normalized()
        up = right.cross(forward)
        cam.matrix_world = Matrix((
            (right.x, up.x, -forward.x, cam.location.x),
            (right.y, up.y, -forward.y, cam.location.y),
            (right.z, up.z, -forward.z, cam.location.z),
            (0.0, 0.0, 0.0, 1.0)))
        scene.render.filepath = str(pathlib.Path(directory) / f"{name}_{i}.png")
        bpy.ops.render.render(write_still=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--preview", default=None)
    parser.add_argument("--only", default=None)
    args = parser.parse_args(sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else sys.argv[1:])
    for name, build in (("phaser_pistol", build_pistol), ("phaser_rifle", build_rifle)):
        if args.only and args.only != name:
            continue
        ob, image = build()
        if args.preview:
            preview(ob, image, args.preview, name)


if __name__ == "__main__":
    main()
