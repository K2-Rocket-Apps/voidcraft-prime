"""The gantry bridges and the jointed arms that hang from them. Every moving piece's origin is its pivot."""
import math

from mathutils import Matrix, Quaternion, Vector

import kit
from mesher import FILM, Build

BRIDGE_Z, SPAN = 27.0, 34.0
BIG = {'upper': 11.5, 'fore': 10.5, 'drop': 3.6, 'tool': 1.7}


def palette():
    return {'armour': kit.metal('yard_armour', (0.075, 0.088, 0.105), 0.42, 0.8, 0.14),
            'plating': kit.metal('yard_plating', (0.25, 0.285, 0.33), 0.38, 0.8, 0.14),
            'amber': kit.metal('yard_amber', (0.78, 0.36, 0.02), 0.42, 0.25, 0.25),
            'steel': kit.metal('yard_steel', (0.66, 0.68, 0.72), 0.28, 0.9, 0.1),
            'rubber': kit.metal('yard_rubber', (0.012, 0.012, 0.014), 0.6, 0.0),
            'blue': kit.glow('yard_blue', (0.01, 0.20, 1.0), 2.6), 'lamp': kit.glow('yard_lamp', (1.0, 0.82, 0.6), 6)}


def reach(shoulder, target, upper, fore):
    """Turret yaw, shoulder pitch and elbow bend that put the wrist on `target`, elbow high. Pitch is downward."""
    d = Vector(target) - Vector(shoulder)
    flat = math.hypot(d.x, d.y)
    far = min(max(d.length, abs(upper - fore) + 0.01), upper + fore - 0.01)
    inner = math.acos((upper ** 2 + far ** 2 - fore ** 2) / (2 * upper * far))
    bend = math.pi - math.acos((upper ** 2 + fore ** 2 - far ** 2) / (2 * upper * fore))
    return math.atan2(d.y, d.x), math.atan2(-d.z, flat) - inner, bend


def joint(build, half, radius):
    """A joint drum across the arm: two amber caps, a steel ring, bolts, and a thin lit ring."""
    build.rod((0, -half, 0), (0, half, 0), radius, 'armour', bevel=0.08)
    for s in (-1, 1):
        build.rod((0, s * half, 0), (0, s * (half + 0.22), 0), radius * 0.86, 'amber', bevel=0.07)
        build.rod((0, s * (half + 0.18), 0), (0, s * (half + 0.27), 0), radius * 0.60, 'blue', bevel=0.02)
        build.rod((0, s * (half + 0.2), 0), (0, s * (half + 0.36), 0), radius * 0.50, 'steel', bevel=0.05)
        build.bolts((0, s * (half + 0.22), 0), (0, s, 0), radius * 0.73, 12, 0.055, 'steel')


def limb(paint, detail, length, r0, r1, half):
    """Two tapered side plates with lightening holes, a spine, a ram and hoses, along +X from the pivot."""
    b = Build(paint, detail)
    joint(b, half, r0)
    outline = ((0, -r0 * 0.8), (length * 0.22, -r0 * 0.95), (length, -r1 * 0.7), (length, r1 * 0.7),
               (length * 0.3, r0 * 1.15), (0, r0 * 0.8))
    holes = [(length * f, 0.05, r0 * s) for f, s in ((0.30, 0.50), (0.47, 0.42), (0.62, 0.34), (0.75, 0.27))]
    for s in (-1, 1):
        low, high = sorted((s * half * 0.62, s * half * 0.88))
        b.slab(outline, low, high, 'plating', 0.045, holes)
    b.box((length * 0.5, 0, 0), (length * 0.86, half * 1.1, r1 * 0.7), 'armour', 0.06)
    b.box((length * 0.36, 0, r0 * 1.02), (length * 0.34, half * 1.5, 0.22), 'amber', 0.06)
    b.rod((length * 0.10, 0, -r0 * 1.12), (length * 0.48, 0, -r0 * 0.95), 0.25, 'armour')
    b.rod((length * 0.46, 0, -r0 * 0.96), (length * 0.86, 0, -r1 * 0.75), 0.13, 'steel')
    for y in (-0.24, 0, 0.24):
        b.rod((length * 0.12, y, r0 * 0.9), (length * 0.97, y, r1 * 0.72), 0.07, 'rubber', bevel=0)
    return b


def bridge(name, paint, detail=FILM):
    """A crane bridge across the bay, sliding along Y on the ceiling rails."""
    b = Build(paint, detail)
    for y in (-1.5, 1.5):
        b.box((0, y, 0), (2 * SPAN, 0.7, 2.2), 'plating', 0.06).box((0, y, 1.1), (2 * SPAN, 1.1, 0.25), 'armour', 0.04)
        b.box((0, y, -1.15), (2 * SPAN, 1.1, 0.25), 'steel', 0.04)
        b.box((0, y * 1.27, -0.1), (2 * SPAN - 3, 0.05, 0.14), 'blue', 0)
        for i in range(int(SPAN)):
            b.box((-SPAN + 1 + 2 * i, y * 1.24, 0), (0.14, 0.12, 1.9), 'armour', 0.02)
    for s in (-1, 1):
        b.box((s * (SPAN - 0.6), 0, 0.2), (2.6, 7.0, 2.6), 'amber', 0.12)
        for y in (-2.6, 2.6):
            b.rod((s * (SPAN - 0.1), y, 1.7), (s * (SPAN + 0.5), y, 1.7), 0.6, 'steel')
    return b.finish(name)


class Arm:
    """Trolley, turret, shoulder, elbow, wrist, tool. `aim` poses it in the bay's axes from the tool tip's target."""

    def __init__(self, name, paint, parent, size=BIG, detail=FILM):
        self.size = size
        t = Build(paint, detail).box((0, 0, -1.7), (4.2, 4.6, 0.9), 'armour', 0.1).box((0, 0, -1.25), (3, 5, 0.2), 'amber')
        t.rod((0, 0, -2.0), (0, 0, -2.6), 1.5, 'steel')
        self.trolley = t.finish(name + '_trolley', parent)
        u = Build(paint, detail).rod((0, 0, 0.9), (0, 0, -0.2), 1.35, 'armour', bevel=0.1)
        u.rod((0, 0, 0.35), (0, 0, 0.2), 1.39, 'blue', bevel=0.02).bolts((0, 0, -0.2), (0, 0, -1), 1.1, 16, 0.07, 'steel')
        for y in (-1.25, 1.25):
            u.box((0, y, -0.5), (2.0, 0.34, 2.2), 'plating', 0.08)
        self.turret = u.finish(name + '_turret', self.trolley, (0, 0, -size['drop']))
        self.upper = limb(paint, detail, size['upper'], 0.95, 0.72, 1.0).finish(name + '_upper', self.turret, (0, 0, -0.9))
        self.fore = limb(paint, detail, size['fore'], 0.78, 0.45, 0.72).finish(name + '_fore', self.upper,
                                                                             (size['upper'], 0, 0))
        w = Build(paint, detail).rod((-0.1, 0, 0), (0.55, 0, 0), 0.46, 'armour').rod((0.5, 0, 0), (0.62, 0, 0), 0.5, 'amber')
        w.rod((0, -0.5, 0), (0, 0.5, 0), 0.42, 'steel')
        self.wrist = w.finish(name + '_wrist', self.fore, (size['fore'], 0, 0))
        h = Build(paint, detail).rod((0, 0, 0), (0.3, 0, 0), 0.42, 'plating').rod((0.3, 0, 0), (0.75, 0, 0), 0.26, 'armour', 0.15)
        h.rod((0.75, 0, 0), (size['tool'] - 0.62, 0, 0), 0.085, 'blue', 0.03, bevel=0.01)
        for i in range(3):
            lean = Matrix.Rotation(i * math.tau / 3, 4, 'X')
            h.box(lean @ Vector((0.55, 0, 0.4)), (0.75, 0.16, 0.13), 'amber', 0.03, lean)
        self.tool = h.finish(name + '_tool', self.wrist, (0.62, 0, 0))

    def aim(self, tip, along, along_bridge, bridge_y, spin=0.0, top=BRIDGE_Z):
        """Put the tip on `tip` pointing `along`, from a trolley `along_bridge` metres across. Returns the miss."""
        k = self.trolley.scale.x
        along, upper, fore, tool = Vector(along).normalized(), *(k * self.size[s] for s in ('upper', 'fore', 'tool'))
        wrist = Vector(tip) - along * (tool + 0.62 * k)
        shoulder = Vector((along_bridge, bridge_y, top - k * (self.size['drop'] + 0.9)))
        yaw, pitch, bend = reach(shoulder, wrist, upper, fore)
        self.trolley.location = (along_bridge, 0, 0)
        y = Vector((0, 1, 0))
        turned, lifted = Quaternion((0, 0, 1), yaw), Quaternion(y, pitch)
        bent = Quaternion(y, bend)
        world = turned @ lifted @ bent
        self.turret.rotation_quaternion, self.upper.rotation_quaternion = turned, lifted
        self.fore.rotation_quaternion = bent
        self.wrist.rotation_quaternion = world.inverted() @ along.to_track_quat('X', 'Z')
        self.tool.rotation_quaternion = Quaternion((1, 0, 0), spin)
        found = shoulder + turned @ lifted @ Vector((upper, 0, 0)) + world @ Vector((fore, 0, 0))
        return (found + along * (tool + 0.62 * k) - Vector(tip)).length
