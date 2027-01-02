"""The shipyard building: chamber, gallery, rail, hall with six bays, doors, signs, carrier and the cliff outside.

Ships leave toward -Y. The chamber is centred on the pad at the origin; the hall runs from its doors to the cliff face.
Walls and floors sit on whole metres so they can be real blocks. Everything that moves is its own object on its pivot.
"""
import math
from pathlib import Path

import bpy
import numpy as np
from mathutils import Matrix, Vector

import kit
from mesher import GAME, Build

CHAMBER = {'half': 36, 'front': -44, 'back': 42, 'high': 34}
HALL = {'half': 52, 'front': -210, 'back': -48, 'high': 34}
DOOR = {'half': 24, 'high': 26, 'y': -212}
INNER = {'half': 20, 'high': 20, 'y': -46}
BAYS = {n: ((34 if n % 2 == 0 else -34), {3: -75, 2: -129, 1: -183}[(n + 1) // 2]) for n in range(1, 7)}
BELTS = [(side, y) for y in (-14, 0, 14) for side in (-1, 1)]
LIFT = 3.5
NAME = 'VOIDCRAFT SHIPYARD'


def paints(p):
    p.update(floor=kit.metal('yard_floor', (0.10, 0.11, 0.125), 0.36, 0.5, 0.06, 0.05),
             wall=kit.metal('yard_wall', (0.10, 0.115, 0.135), 0.55, 0.35, 0.16, 0.2),
             dark=kit.metal('yard_dark', (0.02, 0.023, 0.028), 0.6, 0.3, 0.1),
             yellow=kit.metal('yard_yellow', (0.80, 0.50, 0.02), 0.5, 0.0, 0.2), stripes=stripes(),
             warm=kit.glow('yard_warm', (1.0, 0.50, 0.18), 2.6), holo=kit.glow('yard_holo', (0.01, 0.28, 1.0), 2.6),
             green=kit.glow('yard_green', (0.03, 1.0, 0.22), 2.6), strip=kit.glow('yard_strip', (0.005, 0.16, 1.0), 3.2),
             glass=glass(), rock=rock())
    return p


def stripes():
    material, tree, shader = kit._principled('yard_stripes')
    place, wave, step = (tree.nodes.new(n) for n in ('ShaderNodeTexCoord', 'ShaderNodeTexWave', 'ShaderNodeValToRGB'))
    wave.bands_direction, wave.inputs['Scale'].default_value = 'DIAGONAL', 0.32
    step.color_ramp.interpolation = 'CONSTANT'
    step.color_ramp.elements[0].color, step.color_ramp.elements[1].color = (0.012, 0.012, 0.014, 1), (0.8, 0.48, 0.02, 1)
    step.color_ramp.elements[1].position = 0.5
    tree.links.new(place.outputs['Object'], wave.inputs['Vector'])
    tree.links.new(wave.outputs['Factor' if 'Factor' in wave.outputs else 'Fac'], step.inputs[0])
    tree.links.new(step.outputs[0], shader.inputs['Base Color'])
    shader.inputs['Roughness'].default_value = 0.5
    return material


def glass():
    material, _, shader = kit._principled('yard_glass')
    shader.inputs['Base Color'].default_value = (0.35, 0.6, 0.8, 1)
    shader.inputs['Alpha'].default_value, shader.inputs['Roughness'].default_value = 0.07, 0.04
    material.surface_render_method = 'BLENDED'
    return material


def rock():
    """Each one-metre block of the cliff takes its own tone from its own position."""
    material, tree, shader = kit._principled('yard_rock')
    where = tree.nodes.new('ShaderNodeNewGeometry')
    into, floor = tree.nodes.new('ShaderNodeVectorMath'), tree.nodes.new('ShaderNodeVectorMath')
    into.operation, into.inputs['Scale'].default_value, floor.operation = 'SCALE', -0.5, 'FLOOR'
    add = tree.nodes.new('ShaderNodeVectorMath')
    tree.links.new(where.outputs['Normal'], into.inputs[0])
    tree.links.new(where.outputs['Position'], add.inputs[0])
    tree.links.new(into.outputs[0], add.inputs[1])
    tree.links.new(add.outputs[0], floor.inputs[0])
    noise, tone = tree.nodes.new('ShaderNodeTexWhiteNoise'), tree.nodes.new('ShaderNodeValToRGB')
    tree.links.new(floor.outputs[0], noise.inputs[0])
    tree.links.new(noise.outputs[0], tone.inputs[0])
    tone.color_ramp.elements[0].color, tone.color_ramp.elements[1].color = (.035, .038, .046, 1), (.085, .09, .10, 1)
    tree.links.new(tone.outputs[0], shader.inputs['Base Color'])
    shader.inputs['Roughness'].default_value = 0.9
    return material


def words(text, size, paint, name, place, turn=(math.pi / 2, 0, 0), parent=None):
    font = Path(bpy.utils.system_resource('DATAFILES')) / 'fonts' / 'Inter.woff2'
    curve = bpy.data.curves.new(name, 'FONT')
    curve.font = bpy.data.fonts.load(str(font), check_existing=True)
    curve.body, curve.size, curve.align_x, curve.align_y = text, size, 'CENTER', 'CENTER'
    curve.extrude, curve.space_character, curve.resolution_u = min(0.02, size * 0.03), 1.12, 3
    curve.materials.append(paint)
    thing = bpy.data.objects.new(name, curve)
    bpy.context.scene.collection.objects.link(thing)
    thing.location, thing.rotation_euler, thing.parent = place, turn, parent
    thing.visible_shadow = False
    return thing


def lamp(name, kind, place, energy, colour, size=1.0, look=None, **extra):
    light = bpy.data.lights.new(name, kind)
    light.energy, light.color = energy, colour
    if kind == 'AREA':
        light.shape, light.size, light.size_y = 'RECTANGLE', size, extra.pop('wide', size)
    elif kind != 'SUN':
        light.shadow_soft_size = size
    for key, value in extra.items():
        setattr(light, key, value)
    thing = bpy.data.objects.new(name, light)
    bpy.context.scene.collection.objects.link(thing)
    thing.location = place
    if look is not None:
        thing.rotation_euler = (Vector(look) - thing.location).to_track_quat('-Z', 'Y').to_euler()
    return thing


def outline(b, x, y, wide, long, paint='stripes', line=0.5, z=0.02):
    for s in (-1, 1):
        b.box((x + s * wide / 2, y, z), (line, long, 0.04), paint, 0)
        b.box((x, y + s * long / 2, z), (wide, line, 0.04), paint, 0)


def chamber(p):
    c, b = CHAMBER, Build(p, GAME)
    half, high, middle, long = c['half'], c['high'], (c['front'] + c['back']) / 2, c['back'] - c['front']
    b.box((0, middle - 2, -0.5), (2 * half, long + 4, 1), 'floor', 0)
    for x in range(-30, 31, 6):
        b.box((x, middle, 0.005), (0.07, long, 0.012), 'dark', 0)
    for y in range(c['front'] + 2, c['back'], 6):
        b.box((0, y, 0.005), (2 * half, 0.07, 0.012), 'dark', 0)
    b.box((0, c['back'] + 1, high / 2), (2 * half + 4, 2, high), 'wall', 0)
    b.box((0, middle, high + 0.5), (2 * half + 4, long + 4, 1), 'dark', 0)
    hatches = (-14, 0, 14)
    for s in (-1, 1):
        x = s * (half + 1)
        b.box((x, middle, high / 2 + 3), (2, long, high - 6), 'wall', 0)
        edges = [c['front']] + [e for y in hatches for e in (y - 4, y + 4)] + [c['back']]
        for low, top in zip(edges[::2], edges[1::2]):
            b.box((x, (low + top) / 2, 3), (2, top - low, 6), 'wall', 0)
        for y in hatches:
            b.box((s * (half - 0.1), y, 5.7), (0.5, 8.6, 0.6), 'stripes', 0)
            b.box((s * (half + 3), y, 3), (0.5, 9, 6), 'dark', 0)
        for y in range(c['front'] + 4, c['back'], 8):
            if all(abs(y - h) > 4.5 for h in hatches):
                b.box((s * (half - 0.5), y, high / 2), (1, 1.6, high), 'armour', 0.12)
                b.box((s * (half - 1.03), y, 9), (0.06, 0.22, 12), 'strip', 0)
        b.box((s * 34.2, middle, 29.65), (0.9, long, 0.7), 'steel', 0.05)
        b.box((s * 34.2, middle, 32), (0.3, long, 4), 'armour', 0)
    for y in range(c['front'] + 6, c['back'], 12):
        b.box((0, y, high - 0.8), (2 * half, 1.0, 1.6), 'armour', 0.1)
        for x in (-20, 0, 20):
            b.box((x, y + 6, high - 0.3), (9, 1.6, 0.3), 'lamp', 0)
    for x, wide in ((-(half + INNER['half']) / 2, half - INNER['half']), ((half + INNER['half']) / 2, half - INNER['half'])):
        b.box((x, INNER['y'] + 0.5, high / 2), (wide, 1.4, high), 'wall', 0)
    b.box((0, INNER['y'] + 0.5, (high + INNER['high']) / 2), (2 * INNER['half'], 1.4, high - INNER['high']), 'wall', 0)
    b.box((0, INNER['y'] + 1.4, INNER['high'] + 0.5), (2 * INNER['half'] + 2, 0.5, 1), 'stripes', 0)
    b.rod((0, 0, -0.1), (0, 0, 0.18), 27, 'plating', bevel=0.05, sides=128)
    b.rod((0, 0, 0.18), (0, 0, 0.20), 25.6, 'strip', bevel=0, sides=128).rod((0, 0, 0.19), (0, 0, 0.22), 25.3, 'floor', bevel=0, sides=128)
    for i in range(48):
        turn = Matrix.Rotation(i * math.tau / 48, 4, 'Z')
        b.box(turn @ Vector((23.6, 0, 0.23)), (1.3, 1.5, 0.03), 'yellow' if i % 2 else 'dark', 0, turn)
    outline(b, 0, 0, 25, 43, 'yellow', 0.35, 0.235)
    b.finish('chamber')
    gallery(p)


def gallery(p):
    b, x0, x1, half = Build(p, GAME), -36, -30, 30
    b.box((-33, 0, 15.6), (6, 2 * half, 0.8), 'dark', 0.06).box((-33, 0, 21.4), (6, 2 * half, 0.7), 'plating', 0.06)
    b.box((x1 + 0.1, 0, 15.6), (0.25, 2 * half, 0.25), 'strip', 0).box((-35.3, 0, 20.9), (0.4, 2 * half - 2, 0.12), 'warm', 0)
    for s in (-1, 1):
        b.box((-33, s * half, 18.5), (6, 0.6, 6.4), 'wall', 0)
    for i in range(16):
        b.box((x1, -half + 4 * i, 18.5), (0.28, 0.22, 5.2), 'armour', 0.04)
    b.box((x1 - 0.5, 0, 17.1), (0.12, 2 * half, 0.12), 'steel', 0)
    b.finish('gallery')
    Build(p, GAME).box((0, 0, 0), (0.08, 2 * half, 5.1), 'glass', 0).finish('gallery_glass', location=(x1, 0, 18.5))


def hall(p):
    h, b = HALL, Build(p, GAME)
    half, high, middle, long = h['half'], h['high'], (h['front'] + h['back']) / 2, h['back'] - h['front']
    b.box((0, middle - 2, -0.5), (2 * half, long + 4, 1), 'floor', 0).box((0, middle, high + 0.5), (2 * half + 4, long, 1), 'dark', 0)
    for x in range(-48, 49, 6):
        b.box((x, middle, 0.005), (0.07, long, 0.012), 'dark', 0)
    for s in (-1, 1):
        b.box((s * (half + 1), middle, high / 2), (2, long, high), 'wall', 0)
        b.box((s * 17, middle, 0.02), (0.4, long, 0.04), 'yellow', 0)
        for y in range(h['front'] + 6, h['back'], 9):
            b.box((s * (half - 0.5), y, high / 2), (1, 1.8, high), 'armour', 0.12)
            b.box((s * (half - 1.03), y, 10), (0.06, 0.2, 14), 'strip', 0)
    for y in range(h['front'] + 9, h['back'], 18):
        b.box((0, y, high - 1), (2 * half, 1.2, 2), 'armour', 0.1)
        for x in (-34, 0, 34):
            b.box((x, y + 7, high - 0.3), (11, 1.6, 0.3), 'lamp', 0)
    for n, (x, y) in BAYS.items():
        outline(b, x, y, 32, 52)
        for dy in (-27, 27):
            b.box((x * 1.2, y + dy, 3), (20, 0.8, 6), 'plating', 0.08)
        b.box((x, y - 26, 15), (11, 0.5, 4), 'armour', 0.08)
        for dx in (-5, 5):
            b.box((x + dx, y - 26, 25), (0.2, 0.2, 17), 'steel', 0)
        words(f'BAY {n:02}', 2.0, p['holo'], f'bay_{n:02}_name', (x, y - 26.28, 15.5))
    for s in (-1, 1):
        b.box((s * 45, h['back'] + 0.5, high / 2), (18, 1.6, high), 'wall', 0)
    for x in (-3, 3):
        b.box((x, -29, 0.1), (0.35, 106, 0.22), 'steel', 0)
        b.box((17, BAYS[6][1] + x, 0.1), (40, 0.35, 0.22), 'steel', 0)
    b.finish('hall')


def leaf(p, name, wide, high, side, y, thick=1.6):
    """One half of a split door, its pivot at the closing edge on the floor."""
    b, far = Build(p, GAME), side * wide
    b.box((far / 2, 0, high / 2), (wide, thick, high), 'armour', 0.1)
    for i in range(int(high // 4)):
        b.box((far / 2, 0, 2.6 + 4 * i), (wide - 1.2, thick + 0.5, 2.6), 'plating', 0.12)
    b.box((side * 0.5, 0, high / 2), (1.0, thick + 0.7, high - 0.2), 'stripes', 0)
    b.box((far / 2, 0, 0.5), (wide, thick + 0.6, 1.0), 'stripes', 0)
    for i in range(1, int(wide // 6)):
        b.box((side * 6 * i, 0, high / 2), (0.7, thick + 0.9, high), 'armour', 0.08)
    b.box((side * 1.25, 0, high / 2), (0.14, thick + 0.8, high * 0.7), 'strip', 0)
    return b.finish(name, location=(0, y, 0))


def facade(p):
    b, d = Build(p, GAME), DOOR
    for s in (-1, 1):
        low = 72 if s > 0 else 34.2
        b.box((s * (d['half'] + low) / 2, d['y'] + 0.5, 19), (low - d['half'], 2, 38), 'wall', 0)
        b.box((s * (d['half'] + 1.2), d['y'] - 1.5, 14), (2.4, 4, 28), 'armour', 0.2)
        b.box((s * (d['half'] + 1.2), d['y'] - 3.55, 13), (0.3, 0.1, 22), 'strip', 0)
        for i in range(5):
            if s > 0 or abs(33 + 8 * i - 36) > 3:
                b.box((s * (33 + 8 * i), d['y'] - 0.9, 14), (1.0, 0.8, 16), 'dark', 0)
                b.box((s * (33 + 8 * i), d['y'] - 1.15, 14), (0.35, 0.4, 15), 'warm', 0)
    b.box((-55.9, d['y'] + 0.5, 19), (32.2, 2, 38), 'wall', 0).box((-37, d['y'] + 0.5, 21), (5.6, 2, 34), 'wall', 0)
    b.box((0, d['y'] + 0.5, 32), (2 * d['half'], 2, 12), 'wall', 0)
    b.box((0, d['y'] - 1.5, 27), (2 * d['half'] + 4.8, 4, 2), 'armour', 0.2).box((0, d['y'] - 3.55, 26.4), (46, 0.1, 0.5), 'stripes', 0)
    b.box((0, d['y'] - 2, 38.4), (146, 6, 1.6), 'armour', 0.2).box((0, d['y'] - 5.05, 38.4), (144, 0.15, 0.6), 'strip', 0)
    b.box((0, -240, -0.5), (76, 60, 1), 'floor', 0)
    for s in (-1, 1):
        b.box((s * 24, -240, 0.02), (0.5, 58, 0.04), 'yellow', 0)
        for i in range(8):
            b.box((s * 27, -217 - 7 * i, 0.15), (0.7, 0.7, 0.3), 'strip', 0.05)
    b.box((-37, d['y'] - 1.4, 4.6), (5, 2.6, 0.3), 'armour', 0.05).box((-37, d['y'] - 0.7, 4.35), (3.4, 0.3, 0.1), 'warm', 0)
    b.finish('facade')
    side = Build(p, GAME).box((2.8, 0, 2), (5.6, 0.3, 4), 'plating', 0.05).box((4.6, -0.2, 2.2), (0.15, 0.15, 1.2), 'green', 0)
    side.finish('side_door', location=(-39.8, d['y'] + 0.4, 0))
    # The entry room behind the side door, with the steps up to the gallery at its far end.
    r = Build(p, GAME).box((-37, -206.5, -0.02), (7, 9.4, 0.1), 'floor', 0).box((-37, -206.5, 5), (7.4, 9.4, 0.4), 'dark', 0)
    for s in (-1, 1):
        r.box((-37 + s * 3.6, -206.5, 2.5), (0.3, 9.4, 5), 'wall', 0).box((-37 + s * 3.4, -206.5, 3.9), (0.08, 8.6, 0.12), 'warm', 0)
        r.box((-37 + s * 3.38, -206.5, 1.0), (0.08, 8.6, 0.08), 'strip', 0)
    for i in range(8):
        r.box((-37, -205.4 + 0.5 * i, 0.2 + 0.34 * i), (3.2, 0.5, 0.34), 'plating', 0.03)
    r.box((-37, -201.7, 2.5), (7.4, 0.3, 5), 'wall', 0).finish('side_room')
    words('GALLERY', 0.55, p['holo'], 'side_name', (-37, -201.95, 4.2))
    lamp('side_room_light', 'AREA', (-37, -207, 4.7), 320, (1, 0.74, 0.48), 4, (-37, -207, 0), wide=3)


def holo_sign(p):
    """The yard's name and the queue, standing in the air over the doors. Bay and chamber signs use the same look."""
    root = bpy.data.objects.new('holo_sign', None)
    bpy.context.scene.collection.objects.link(root)
    root.location = (0, DOOR['y'] - 5.2, 32.6)
    words(NAME, 3.3, p['holo'], 'sign_name', (0, 0, 0.7), parent=root)
    words('BUILD QUEUE  03', 1.35, p['warm'], 'sign_queue', (0, 0, -1.9), parent=root)
    b = Build(p, GAME)
    for z in (3.0, -3.1):
        b.box((0, 0, z), (43, 0.08, 0.10), 'holo', 0)
    for s in (-1, 1):
        b.box((s * 21.5, 0, 2.3), (0.1, 0.08, 1.5), 'holo', 0).box((s * 21.5, 0, -2.4), (0.1, 0.08, 1.5), 'holo', 0)
    b.finish('sign_frame', root)
    return root


def conveyor(p, side, y, n):
    """Its origin is the floor under the delivery end; the belt runs toward -X from the hatch in the wall."""
    b = Build(p, GAME)
    b.box((8, 0, 0.7), (16, 6.4, 0.9), 'armour', 0.08).box((8, 0, 1.12), (15.6, 5.2, 0.1), 'rubber', 0)
    for dy in (-3.1, 3.1):
        b.box((8, dy, 1.25), (16, 0.4, 0.5), 'amber', 0.06).box((8, dy * 1.07, 1.25), (15, 0.06, 0.1), 'strip', 0)
    for i in range(9):
        b.rod((0.6 + 1.85 * i, -2.8, 0.95), (0.6 + 1.85 * i, 2.8, 0.95), 0.2, 'steel', bevel=0)
    body = b.finish(f'conveyor_{n}', location=(side * 21, y, 0))
    body.rotation_quaternion = (1, 0, 0, 0) if side > 0 else (0, 0, 0, 1)
    slats = Build(p, GAME)
    for i in range(15):
        slats.box((0.7 + i, 0, 1.2), (0.5, 5.1, 0.07), 'dark', 0)
    return slats.finish(f'conveyor_{n}_belt', body)


def carrier(p):
    """The bed rolls; four clamps swing up on hinges along its edges; four posts push up under the hull."""
    b = Build(p, GAME).box((0, 0, 1.15), (10, 26, 1.1), 'armour', 0.15).box((0, 0, 1.75), (8.4, 24, 0.2), 'plating', 0.05)
    for s in (-1, 1):
        b.box((s * 5.02, 0, 1.25), (0.08, 24, 0.16), 'strip', 0).box((0, s * 13.02, 1.15), (9.6, 0.1, 0.8), 'stripes', 0)
        for y in (-10, -3.5, 3.5, 10):
            b.rod((s * 2.6, y, 0.62), (s * 3.4, y, 0.62), 0.5, 'steel')
    bed = b.finish('carrier')
    for i, (s, y) in enumerate((s, y) for s in (-1, 1) for y in (-8, 8)):
        c = Build(p, GAME).rod((0, -0.9, 0), (0, 0.9, 0), 0.35, 'steel').box((0, 0, 1.0), (0.5, 1.3, 2.0), 'amber', 0.1)
        c.box((-s * 0.55, 0, 1.95), (1.4, 1.5, 0.35), 'rubber', 0.05)
        c.finish(f'carrier_clamp_{i}', bed, (s * 4.6, y, 1.3))
        q = Build(p, GAME).rod((0, 0, -1), (0, 0, 0), 0.45, 'steel').box((0, 0, 0.08), (1.6, 1.6, 0.16), 'rubber', 0.03)
        q.finish(f'carrier_post_{i}', bed, (s * 2.4, y, 1.85))
    return bed


def cliff(p):
    """A cliff of one-metre blocks around the building, hollow where the hall is, with open ground in front."""
    rng, xs, ys = np.random.default_rng(812), np.arange(-170, 170), np.arange(-340, -140)
    x, y = np.meshgrid(xs + 0.5, ys + 0.5, indexing='ij')
    rough = np.zeros_like(x)
    for size, tall in ((70, 1.0), (31, 0.5), (13, 0.25), (6, 0.12)):
        a = rng.uniform(0, math.tau, 6)
        rough += tall * (np.sin(x / size * 2 + a[0] + np.sin(y / size + a[1])) + np.sin(y / size * 2 + a[2] + np.sin(x / size + a[3]))) / 2
    face = -212 - np.clip((np.abs(x) - 70) / 40, 0, 1) * 55 - 7 * rough * (np.abs(x) > 72)
    rise = np.clip((y - face) / (13 + 5 * rough), 0, 1)
    tall = np.rint(rise ** 0.6 * (64 + 20 * rough) + np.clip(rough * 3, 0, 4) * (np.abs(x) > 40) + rng.uniform(-.7, .7, x.shape)).astype(int)
    # Slope away at the sides and the back, so the block of rock never shows a sheer cut edge.
    edge = np.clip(np.minimum((168 - np.abs(x)) / 60, (-142 - y) / 50), 0, 1)
    tall = np.rint(tall * edge ** 0.8 - 2 * (edge <= 0)).astype(int)
    inside = (np.abs(x) < 73) & (y > -212)
    tall[inside] = np.maximum(tall[inside], 40 + np.rint(3 * np.abs(rough[inside])).astype(int))
    tall[(np.abs(x) < 38) & (y < -210) & (y > -272)] = -1
    low = np.where(inside, 38, -2)
    quads = [np.stack([np.stack([x + a, y + c, tall], -1) for a, c in ((-.5, -.5), (.5, -.5), (.5, .5), (-.5, .5))], 2).reshape(-1, 4, 3)]
    for dx, dy, ends in ((1, 0, ((.5, -.5), (.5, .5))), (-1, 0, ((-.5, .5), (-.5, -.5))), (0, 1, ((.5, .5), (-.5, .5))), (0, -1, ((-.5, -.5), (.5, -.5)))):
        near = np.roll(tall, (-dx, -dy), (0, 1))
        foot, show = np.maximum(near, low), np.ones_like(inside)
        if dx:
            show[-1 if dx > 0 else 0, :] = False
        else:
            show[:, -1 if dy > 0 else 0] = False
        show &= tall > foot
        (a, c), (e, f) = ends
        u, v, t, g = x[show], y[show], tall[show], foot[show]
        quads.append(np.stack([np.stack(q, -1) for q in ((u + a, v + c, g), (u + e, v + f, g), (u + e, v + f, t), (u + a, v + c, t))], 1))
    points = np.concatenate(quads).astype(np.float32)
    mesh = bpy.data.meshes.new('cliff')
    mesh.from_pydata(points.reshape(-1, 3), [], np.arange(len(points) * 4).reshape(-1, 4))
    mesh.materials.append(p['rock'])
    thing = bpy.data.objects.new('cliff', mesh)
    bpy.context.scene.collection.objects.link(thing)
    return thing


def sky():
    """Night with the day mixed in by the value node named `day`."""
    world = bpy.data.worlds.new('sky')
    bpy.context.scene.world = world
    tree = world.node_tree
    place, split = tree.nodes.new('ShaderNodeTexCoord'), tree.nodes.new('ShaderNodeSeparateXYZ')
    tree.links.new(place.outputs['Generated'], split.inputs[0])
    mix, day = tree.nodes.new('ShaderNodeMix'), tree.nodes.new('ShaderNodeValue')
    mix.data_type, day.name, day.outputs[0].default_value = 'RGBA', 'day', 0.0
    for slot, stops in (('A', ((0.0, (.030, .055, .115)), (0.35, (.006, .011, .030)))), ('B', ((0.0, (.95, .62, .38)), (0.3, (.16, .34, .68))))):
        ramp = tree.nodes.new('ShaderNodeValToRGB')
        for element, (spot, colour) in zip(ramp.color_ramp.elements, stops):
            element.position, element.color = spot, (*colour, 1)
        tree.links.new(split.outputs['Z'], ramp.inputs[0])
        tree.links.new(ramp.outputs[0], mix.inputs[slot])
    tree.links.new(day.outputs[0], mix.inputs['Factor'])
    tree.links.new(mix.outputs['Result'], tree.nodes['Background'].inputs[0])
    return day


def lights():
    for i, y in enumerate((-30, -6, 18)):
        for x in (-18, 18):
            lamp(f'work_{i}_{x}', 'AREA', (x, y, 33), 14000, (1, 0.90, 0.78), 10, (x * 0.7, y, 0), wide=4)
    # Low lights round the pad's rim, so the underside of a ship is never a black hole.
    for i in range(6):
        a = (i + 0.5) * math.tau / 6
        lamp(f'rim_{i}', 'AREA', (25 * math.cos(a), 25 * math.sin(a), 0.6), 1500, (0.45, 0.68, 1.0), 7, (0, 0, 7), wide=1, specular_factor=0.0)
    lamp('gallery_light', 'AREA', (-33, 0, 20.8), 500, (1, 0.66, 0.36), 3, (-33, 0, 0), wide=50)
    for n, (x, y) in BAYS.items():
        lamp(f'bay_light_{n}', 'AREA', (x, y, 32), 9000, (0.80, 0.90, 1.0), 14, (x, y, 0))
    for y in (-65, -110, -155, -198):
        lamp(f'lane_{y}', 'AREA', (0, y, 32), 7000, (1, 0.88, 0.74), 12, (0, y, 0))
    lamp('roof_wash', 'AREA', (0, -219, 37.5), 16000, (0.10, 0.35, 1.0), 130, (0, -213, 0), wide=1.5)
    lamp('sign_wash', 'AREA', (0, -220, 32), 5000, (0.10, 0.45, 1.0), 40, (0, -230, 0), wide=4)
    lamp('side_lamp', 'POINT', (-37, -215, 4), 160, (1, 0.65, 0.35), 0.3)
    lamp('moon', 'SUN', (0, -260, 90), 2.6, (0.50, 0.68, 1.0), look=(40, -200, 0), angle=0.02)


def build(p):
    paints(p)
    chamber(p)
    hall(p)
    facade(p)
    parts = {'day': sky(), 'sign': holo_sign(p), 'carrier': carrier(p), 'cliff': cliff(p),
             'belts': [conveyor(p, s, y, i) for i, (s, y) in enumerate(BELTS)],
             'doors': [leaf(p, f'bay_door_{"lr"[s > 0]}', DOOR['half'], DOOR['high'], s, DOOR['y'] + 2.8) for s in (-1, 1)],
             'inner': [leaf(p, f'chamber_door_{"lr"[s > 0]}', INNER['half'], INNER['high'], s, INNER['y'] - 0.9, 1.0) for s in (-1, 1)],
             'ready': words('RESERVED', 1.0, p['warm'], 'bay_06_state', (34, BAYS[6][1] - 26.28, 13.8))}
    b = Build(p, GAME).box((0, -900, -2.6), (4000, 2400, 1), 'rock', 0)
    b.finish('far_ground')
    lights()
    return parts
