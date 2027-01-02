"""The whole show as poses: build the yard and ship once, then `pose(t)` sets every moving thing for film second t.

    blender -b --factory-startup -P show.py -- <ship stem> <plan.json> <out folder> [--every 3.0 | --from F --to F]
"""
import argparse
import json
import math
import sys
import time
from pathlib import Path

import bpy
import numpy as np
from mathutils import Quaternion, Vector

sys.path.insert(0, str(Path(__file__).parent))
import kit  # noqa: E402
import machines  # noqa: E402
import timeline as tl  # noqa: E402
import yard  # noqa: E402
from mesher import GAME, Build  # noqa: E402

S, E, at, smooth = tl.START, tl.END, tl.at, tl.smooth
LIFT, SMALL, RATE = yard.LIFT, 0.45, tl.FILM_FPS
ZONES, WIDE, PARK = (14, 0, -14), (24, 0, -24), (38, 30, 22)
BAY = yard.BAYS[6]


def bay_axes(p):
    return np.array([p[0], -p[2], p[1] + LIFT], float)


def blur(values, seconds):
    """Smooth a track over time, as a heavy gantry would follow it."""
    half = int(3 * seconds * RATE)
    k = np.exp(-0.5 * (np.arange(-half, half + 1) / (seconds * RATE)) ** 2)
    padded = np.concatenate([np.repeat(values[:1], half, 0), values, np.repeat(values[-1:], half, 0)])
    return np.convolve(padded, k / k.sum(), 'valid')


def follow(knots, times):
    """A tip's path through (time, point, arc height into it), eased between knots."""
    out, when = np.zeros((len(times), 3)), np.array([k[0] for k in knots])
    for i, t in enumerate(times):
        j = int(np.clip(np.searchsorted(when, t, 'right') - 1, 0, len(knots) - 2))
        u = at(t, when[j], max(1e-6, when[j + 1] - when[j]))
        a, b = np.asarray(knots[j][1]), np.asarray(knots[j + 1][1])
        out[i] = a + (b - a) * smooth(u) + np.array([0, 0, knots[j + 1][2] * math.sin(math.pi * smooth(u))])
    return out


class Show:
    def __init__(self, stem, plan):
        self.p = machines.palette()
        self.yard = yard.build(self.p)
        self.ship = kit.Ship(stem)
        self.pieces = json.loads(Path(plan).read_text(encoding='utf8'))['pieces']
        scene = bpy.context.scene.collection.objects
        self.root = bpy.data.objects.new('ship', None)
        scene.link(self.root)
        self.root.location = (0, 0, LIFT)
        for i, q in enumerate(self.pieces):
            q['thing'] = self.girder(i, q) if 'beam' in q else self.ship.part(f'piece_{i:03}', q['blocks'], q['grip'])
            q['thing'].parent, q['thing'].rotation_mode = self.root, 'QUATERNION'
            q['home'], q['goal'] = Vector(kit.to_blender(q['grip']).tolist()), bay_axes(q['grip'])
            q['low'] = -min(v[2] for v in q['thing'].bound_box)
            q['turn'] = (1 if i % 2 else -1) * math.radians((90, 180, 270)[i % 3])
        self.hatch()
        self.times = np.arange(round(tl.TOTAL * RATE) + 1) / RATE
        self.bridges = [machines.bridge(f'bridge_{i}', self.p, GAME) for i in range(3)]
        self.big = [machines.Arm(f'arm_{i}', self.p, self.bridges[i // 2], detail=GAME) for i in range(6)]
        self.small = [machines.Arm(f'small_arm_{i}', self.p, None, detail=GAME) for i in range(4)]
        for arm in self.small:
            arm.trolley.scale = (SMALL,) * 3
        self.masts = [[self.tube(f'mast_{i}_{j}', 0.55 - 0.12 * j) for j in range(3)] for i in range(4)]
        self.cradle = [Build(self.p, GAME).box((0, 0, -1.5), (0.9, 1.6, 3), 'amber', 0.08).finish(
            f'cradle_{i}', location=(x, y, 3)) for i, (x, y) in enumerate(((-6.6, -6), (6.6, -6), (-6.6, 6), (6.6, 6)))]
        self.plan_arms()
        self.hologram()
        self.effects()
        self.camera = bpy.data.objects.new('camera', bpy.data.cameras.new('camera'))
        scene.link(self.camera)
        bpy.context.scene.camera, self.camera.data.clip_end = self.camera, 1200
        self.timer = yard.words('', 0.045, kit.glow('timer', (0.75, 0.92, 1.0), 2.0), 'timer', (0, -0.36, -1.2), (0, 0, 0), self.camera)
        self.work = [(o, o.data.energy) for o in bpy.data.objects if o.name.startswith('work_')]
        self.sun, self.moon = yard.lamp('sun', 'SUN', (0, 0, 90), 0, (1, 0.80, 0.58), look=(25, 60, 50), angle=0.01), bpy.data.objects['moon']

    def hatch(self):
        """The drone bay's shut roof doors. Their blocks have no model: the game draws them in code, so they are built here."""
        leaves = [i for i, b in enumerate(self.ship.blocks) if b['id'].endswith('drone_bay_leaf')]
        if not leaves:
            return
        cells = kit.to_blender(np.array([self.ship.blocks[i]['cell'] for i in leaves], float))
        low, high = cells.min(0) - 0.5, cells.max(0) + 0.5
        q = next(q for q in self.pieces if leaves[0] in q['blocks'])
        middle, wide, top = (low + high) / 2 - np.array(q['home']), high - low, 0.16
        build = Build(self.p, GAME)
        for s in (-1, 1):
            centre = (middle[0] + s * wide[0] / 4, middle[1], middle[2] + 0.5 - top / 2)
            build.box(centre, (wide[0] / 2 - 0.03, wide[1] - 0.04, top), 'plating', 0.03)
            build.box((middle[0] + s * 0.09, middle[1], centre[2] + 0.02), (0.1, wide[1] - 0.1, top), 'amber', 0.01)
            for y in (-0.3, 0.3):
                build.box((centre[0], middle[1] + y * wide[1], centre[2] + 0.03), (wide[0] / 2 - 0.3, 0.12, top), 'dark', 0.02)
        build.finish('drone_bay_hatch', q['thing'])

    def around(self):
        """Centre and radii of a shield bubble that clears every corner of this ship by 5%."""
        points = kit.to_blender(self.ship.data['quads'].reshape(-1, 3))
        low, high = points.min(0), points.max(0)
        middle, radii = (low + high) / 2, (high - low) / 2 * np.array([1.4, 1.2, 1.8])
        radii *= 1.05 * np.linalg.norm((points - middle) / radii, axis=1).max()
        print('shield radii', np.round(radii, 1).tolist())
        return middle.tolist(), radii.tolist()

    def girder(self, i, q):
        a, b = (Vector(kit.to_blender(np.subtract(e, q['grip'])).tolist()) for e in q['beam'])
        size = [max(0.5, abs(d) + 0.5) for d in b - a]
        long = max(range(3), key=lambda k: size[k])
        build, middle = Build(self.p, GAME), (a + b) / 2
        web, flange = list(size), list(size)
        side = (long + 1) % 3
        web[side], flange[3 - long - side] = 0.14, 0.14
        build.box(middle, web, 'steel', 0)
        for s in (-1, 1):
            shift = Vector((0, 0, 0))
            shift[3 - long - side] = s * 0.2
            build.box(middle + shift, flange, 'steel', 0.02)
        return build.finish(f'beam_{i:03}')

    def tube(self, name, half):
        return Build(self.p, GAME).box((0, 0, 2.9), (2 * half, 2 * half, 5.8), 'steel' if half < 0.35 else 'armour', 0.05).finish(name)

    def source(self, q):
        side, bank = (1 if q['arm'] % 2 == 0 else -1), q['arm'] // 2
        if q['stage'] == 'systems':
            return np.array([side * 9, (11, -11)[bank], 15.5])
        return np.array([side * 22.5, ZONES[bank], 1.26 + q['low']])

    def knots(self, arm, big):
        side, bank = (1 if arm % 2 == 0 else -1), arm // 2
        mine = sorted((q for q in self.pieces if q['arm'] == arm and (q['stage'] != 'systems') == big), key=lambda q: q['pick'])
        if big:
            rest, wide = np.array([side * 17, ZONES[bank], 13.0]), np.array([side * 19, WIDE[bank], 15.0])
            k = [(S['arms_in'], np.array([side * 15, PARK[bank], 16.5]), 0), (E['arms_in'] - 0.6, rest, 0)]
        else:
            high = np.array([side * 9, (11, -11)[bank], 24.0])
            k = [(S['systems'] - 2.5, high, 0)]
        for q in mine:
            if big and q['stage'] == 'finish':
                k.append((max(k[-1][0] + 0.9, S['systems'] + 1.5), wide, 2))
                k.append((q['pick'] - 1.6, wide, 0))
            elif q['pick'] - k[-1][0] > 2.6:
                k += [(k[-1][0] + 1.0, rest if big else high, 1), (q['pick'] - 1.2, rest if big else high, 0)]
            span, goal = q['fit'] - q['pick'], q['goal']
            k += [(q['pick'], self.source(q), 1.5), (q['pick'] + 0.8 * span, goal + np.array([0, 0, 1.6]), 5 if big else 2),
                  (q['fit'], goal, 0), (q['fit'] + 0.4 * (q['free'] - q['fit']), goal, 0)]
        end = E['systems'] + 1.5 if big else E['systems'] - 2.6
        k.append((max(end, k[-1][0] + 1), np.array([side * 19, WIDE[bank], 17.0]) if big else high, 2))
        if big:
            k.append((E['finished'], np.array([side * 15, PARK[bank], 17.0]), 0))
        return k

    def plan_arms(self):
        n = len(self.times)
        self.tips = np.array([follow(self.knots(a, True), self.times) for a in range(6)])
        self.minor = np.array([follow(self.knots(a, False), self.times) for a in range(4)])
        rows = np.array([blur(self.tips[2 * b:2 * b + 2, :, 1].mean(0), 0.55) for b in range(3)])
        rows[1] = np.clip(rows[1], rows[2] + 7.5, rows[0] - 7.5)
        self.rows = rows
        side = np.array([1, -1, 1, -1, 1, -1])
        self.across = np.array([side[a] * blur(np.clip(side[a] * self.tips[a, :, 0] * 0.85, 4, 24), 0.45) for a in range(6)])
        self.mast = np.zeros((4, n, 3))
        for a in range(4):
            s, lo = (1, -1)[a % 2], (4, -20)[a // 2]
            self.mast[a, :, 0] = blur(s * np.clip(s * self.minor[a, :, 0] + 2, 2, 15), 0.35)
            self.mast[a, :, 1] = blur(np.clip(self.minor[a, :, 1], lo, lo + 16), 0.35)
            self.mast[a, :, 2] = blur(self.minor[a, :, 2] + 8.6, 0.3)
        self.keep_in_reach()
        self.worst = 0.0
        self.rooms = {'chamber': ('chamber', 'gallery', 'conveyor', 'work_', 'rim_', 'arm_', 'small_arm', 'mast', 'bridge_', 'cradle', 'gallery_light'),
                      'hall': ('hall', 'bay_0', 'bay_light', 'lane_'),
                      'outside': ('facade', 'cliff', 'far_ground', 'sign_', 'side_', 'roof_wash', 'bay_door')}
        self.contents = None

    def short(self, tip, x, y, top, k, lean):
        """For every frame: how far past its reach the arm's wrist is, and the level direction toward it."""
        size = machines.BIG
        along = np.stack([(tip[:, 0] - x) * lean, (tip[:, 1] - y) * lean, -np.ones(len(x))], 1)
        along /= np.linalg.norm(along, axis=1, keepdims=True)
        wrist = tip - along * k * (size['tool'] + 0.62)
        level = wrist[:, :2] - np.stack([x, y], 1)
        drop = wrist[:, 2] - (top - k * (size['drop'] + 0.9))
        far = np.linalg.norm(level, axis=1)
        room = np.sqrt(np.maximum(0, (0.99 * k * (size['upper'] + size['fore'])) ** 2 - drop ** 2))
        return np.maximum(0, far - room), level / np.maximum(far, 1e-6)[:, None]

    def keep_in_reach(self):
        """Move gantries and masts wherever an arm would come up short, then prove that none does in any frame."""
        def gaps():
            big = [self.short(self.tips[a], self.across[a], self.rows[a // 2], machines.BRIDGE_Z, 1, 0.05) for a in range(6)]
            return big + [self.short(self.minor[a], *self.mast[a].T, SMALL, 0.08) for a in range(4)]
        before = [g.max() for g, _ in gaps()]
        for step in range(60):
            found = gaps()
            for a, (gap, way) in enumerate(found[:6]):
                self.across[a] += 1.02 * gap * way[:, 0]
                self.rows[a // 2] += 1.02 * gap * way[:, 1]
            for a, (gap, way) in enumerate(found[6:]):
                self.mast[a, :, :2] += 1.02 * gap[:, None] * way
            if step < 25:
                self.rows = np.array([blur(r, 0.12) for r in self.rows])
                self.across = np.array([blur(r, 0.12) for r in self.across])
        after = [g.max() for g, _ in gaps()]
        print('arm shortfall in metres over every frame, before', np.round(before, 2).tolist(), 'after', np.round(after, 3).tolist())
        space = min((self.rows[0] - self.rows[1]).min(), (self.rows[1] - self.rows[2]).min())
        fast = np.abs(np.diff(self.rows, axis=1)).max() * RATE, np.abs(np.diff(self.across, axis=1)).max() * RATE
        print(f'closest two bridges {space:.1f} m, fastest bridge {fast[0]:.1f} m/s, fastest trolley {fast[1]:.1f} m/s')
        assert max(after) < 0.01, 'an arm cannot reach its piece'
        assert space > 5.2, 'two bridges touch'
        assert np.abs(self.across).max() < machines.SPAN - 4, 'a trolley runs off its bridge'

    def hologram(self):
        """Every sharp edge of the finished ship as a thin line that knows when its own piece is fitted."""
        d, keep = self.ship.data, self.ship.data['hidden'] < 0
        fit = np.zeros(len(self.ship.blocks))
        for q in self.pieces:
            fit[q['blocks']] = q['fit']
        quads, block = d['quads'][keep], d['block'][keep]
        flat = np.cross(quads[:, 1] - quads[:, 0], quads[:, 2] - quads[:, 0])
        full = np.ptp(quads, axis=1).sum(1) > 1.99  # whole block faces only, so fittings do not clutter it
        seen = {}
        for points, normal, b in zip(np.rint(quads[full] * 2).astype(int), flat[full], block[full]):
            for i in range(4):
                a, c = tuple(points[i]), tuple(points[(i + 1) % 4])
                if a != c:
                    seen.setdefault((min(a, c), max(a, c)), []).append((tuple(np.rint(normal).astype(int)), b))
        edges = [(k, v[0][1]) for k, v in seen.items() if len({n for n, _ in v}) > 1 or len(v) == 1]
        ends = kit.to_blender(np.array([k for k, _ in edges], float) / 2)
        way = ends[:, 1] - ends[:, 0]
        way /= np.linalg.norm(way, axis=1, keepdims=True)
        up = np.where(np.abs(way[:, 2:]) > 0.9, [[1.0, 0, 0]], [[0, 0, 1.0]])
        u = np.cross(way, up)
        v, r = np.cross(way, u), 0.017
        ring = [u * math.cos(a) * r + v * math.sin(a) * r for a in (0, math.tau / 3, 2 * math.tau / 3)]
        faces = np.concatenate([np.stack([ends[:, 0] + ring[i], ends[:, 0] + ring[(i + 1) % 3], ends[:, 1] + ring[(i + 1) % 3],
                                          ends[:, 1] + ring[i]], 1) for i in range(3)])
        mesh = bpy.data.meshes.new('hologram')
        mesh.from_pydata(faces.reshape(-1, 3), [], np.arange(len(faces) * 4).reshape(-1, 4))
        mesh.attributes.new('fit', 'FLOAT', 'FACE').data.foreach_set('value', np.tile(fit[[b for _, b in edges]], 3).astype(np.float32))
        material, alpha = kit.blended('hologram', (0.02, 0.32, 1.0), 2.4, 1)
        tree = material.node_tree

        def node(kind, **inputs):
            made = tree.nodes.new(kind)
            for key, value in inputs.items():
                setattr(made, key, value)
            return made
        now, rise, power = (node('ShaderNodeValue', name=n) for n in ('now', 'rise', 'power'))
        when, place, split = node('ShaderNodeAttribute', attribute_name='fit'), node('ShaderNodeTexCoord'), node('ShaderNodeSeparateXYZ')
        left, up_to, both, last = (node('ShaderNodeMath', operation=o, use_clamp=c) for o, c in (
            ('SUBTRACT', True), ('SUBTRACT', True), ('MULTIPLY', False), ('MULTIPLY', True)))
        for a, b in ((when.outputs['Factor' if 'Factor' in when.outputs else 'Fac'], left.inputs[0]), (now.outputs[0], left.inputs[1]),
                     (place.outputs['Object'], split.inputs[0]), (rise.outputs[0], up_to.inputs[0]), (split.outputs['Z'], up_to.inputs[1]),
                     (left.outputs[0], both.inputs[0]), (up_to.outputs[0], both.inputs[1]), (both.outputs[0], last.inputs[0]),
                     (power.outputs[0], last.inputs[1]), (last.outputs[0], alpha)):
            tree.links.new(a, b)
        self.holo = bpy.data.objects.new('hologram', mesh)
        mesh.materials.append(material)
        bpy.context.scene.collection.objects.link(self.holo)
        self.holo.parent = self.root
        self.holo_dials = now.outputs[0], rise.outputs[0], power.outputs[0]
        self.holo_light = yard.lamp('holo_light', 'POINT', (0, 0, 12), 0, (0.05, 0.35, 1.0), 6)

    def effects(self):
        rng = np.random.default_rng(829)
        self.welds = [(q['fit'], 0.5 if q['stage'] == 'systems' else 0.8, q['goal'], q) for q in self.pieces]
        count = np.array([26 if w[3]['stage'] == 'systems' else 90 for w in self.welds])
        which = np.repeat(np.arange(len(count)), count)
        n = len(which)
        self.born = np.array([w[0] for w in self.welds])[which] + rng.uniform(0, 1, n) * np.array([w[1] for w in self.welds])[which]
        self.from_ = np.array([w[2] for w in self.welds])[which] + rng.normal(0, 0.12, (n, 3))
        way, pace = rng.normal(0, 1, (n, 3)), rng.uniform(2, 9, n)
        way[:, 2] = np.abs(way[:, 2]) * 0.7
        self.speed, self.life = way / np.linalg.norm(way, axis=1, keepdims=True) * pace[:, None], rng.uniform(0.35, 1.2, n)
        self.sparks = bpy.data.objects.new('sparks', bpy.data.meshes.new('sparks'))
        self.sparks.data.materials.append(kit.glow('spark', (1.0, 0.62, 0.25), 9))
        bpy.context.scene.collection.objects.link(self.sparks)
        self.flash = [yard.lamp(f'weld_{i}', 'POINT', (0, 0, 0), 0, (0.75, 0.87, 1.0), 0.2) for i in range(10)]
        arc = kit.glow('weld_arc', (0.8, 0.9, 1.0), 30)
        self.arcs = [Build({'arc': arc}, GAME).rod((0, 0, -0.16), (0, 0, 0.16), 0.16, 'arc', bevel=0).finish(f'weld_arc_{i}') for i in range(10)]
        flame, self.flame_alpha = kit.blended('flame', (0.03, 0.22, 1.0), 7, 0.75)
        core = kit.glow('flame_core', (0.45, 0.75, 1.0), 9)
        ways = {'NORTH': (0, 0, -1), 'SOUTH': (0, 0, 1), 'UP': (0, 1, 0), 'DOWN': (0, -1, 0), 'EAST': (1, 0, 0), 'WEST': (-1, 0, 0)}
        self.flames = {'main': [], 'lift': []}
        for b in self.ship.blocks:
            name = b['id'].split(':')[1]
            group = {('main_engine', 'NORTH'): 'main', ('lift_engine', 'DOWN'): 'lift'}.get((name, b['facing']))
            if group:
                out, size = Vector(kit.to_blender(ways[b['facing']]).tolist()), (0.42, 5.0) if group == 'main' else (0.28, 1.8)
                f = Build({'f': flame, 'c': core}, GAME).rod((0, 0, 0), (0, 0, size[1]), size[0], 'f', 0.05, bevel=0)
                f = f.rod((0, 0, 0), (0, 0, size[1] * 0.45), size[0] * 0.5, 'c', 0.02, bevel=0).finish(f'flame_{group}_{len(self.flames[group])}', self.root)
                f.location = Vector(kit.to_blender(b['cell']).tolist()) + out * 0.52
                f.rotation_quaternion = out.to_track_quat('Z', 'Y')
                self.flames[group].append(f)
        assert self.flames['main'] and self.flames['lift'], {k: len(v) for k, v in self.flames.items()}
        self.engine_light = yard.lamp('engine_light', 'POINT', (0, 25, 3), 0, (0.15, 0.40, 1.0), 1.5, specular_factor=0.2)
        self.engine_light.parent = self.root
        bubble, self.shield_alpha = kit.blended('shield', (0.05, 0.45, 1.0), 2.2, 0)
        tree = bubble.node_tree
        edge, cells, mix, self.shield = (tree.nodes.new(k) for k in ('ShaderNodeLayerWeight', 'ShaderNodeTexVoronoi', 'ShaderNodeMath', 'ShaderNodeMath'))
        cells.feature, cells.inputs['Scale'].default_value = 'DISTANCE_TO_EDGE', 9
        line = tree.nodes.new('ShaderNodeMath')
        line.operation, line.inputs[1].default_value, mix.operation, self.shield.operation = 'LESS_THAN', 0.03, 'MULTIPLY_ADD', 'MULTIPLY'
        mix.inputs[2].default_value = 0.0
        tree.links.new(cells.outputs['Distance'], line.inputs[0])
        tree.links.new(line.outputs[0], mix.inputs[0])
        mix.inputs[1].default_value = 0.16
        edge.inputs[0].default_value = 0.35
        rim = tree.nodes.new('ShaderNodeMath')
        rim.operation, rim.inputs[1].default_value = 'POWER', 3.0
        tree.links.new(edge.outputs['Facing'], rim.inputs[0])
        tree.links.new(rim.outputs[0], mix.inputs[2])
        tree.links.new(mix.outputs[0], self.shield.inputs[0])
        tree.links.new(self.shield.outputs[0], self.shield_alpha)
        bpy.ops.mesh.primitive_uv_sphere_add(segments=64, ring_count=32, radius=1)
        self.bubble = bpy.context.object
        self.bubble.data.materials.append(bubble)
        self.bubble.parent, self.bubble.location, self.bubble.scale = self.root, *self.around()
        bpy.ops.object.shade_smooth()

    # ---------------------------------------------------------------- one frame

    def pose(self, t):
        i = min(len(self.times) - 1, max(0, round(t * RATE)))
        arms, yard_, hop = S['arms_in'] - 0.01 <= t, self.yard, np.sin
        for b, bridge in enumerate(self.bridges):
            bridge.location = (0, self.rows[b, i], machines.BRIDGE_Z)
        for a, arm in enumerate(self.big):
            tip, y, x = self.tips[a, i], self.rows[a // 2, i], self.across[a, i]
            lean = Vector(((tip[0] - x) * 0.05, (tip[1] - y) * 0.05, -1))
            self.worst = max(self.worst, arm.aim(tip, lean, x, y, t * 2.0 * arms))
        for a, arm in enumerate(self.small):
            x, y, z = self.mast[a, i]
            tip = self.minor[a, i]
            arm.trolley.location.z = z
            self.worst = max(self.worst, arm.aim(tip, ((tip[0] - x) * 0.08, (tip[1] - y) * 0.08, -1), x, y, t * 3, z))
            arm.trolley.location = (x, y, z)
            for j, tube in enumerate(self.masts[a]):
                tube.location = (x, y, z + (33.5 - z) * j / 3)
        self.pieces_at(t, i)
        self.ship_at(t)
        self.machinery(t)
        self.weld(t)
        now, rise, power = self.holo_dials
        up = at(t, S['hologram'] + 0.6, 4.2)
        flicker = 1.0 if up >= 1 else (0.35 + 0.65 * (hop(t * 61) * hop(t * 37 + 1) > -0.15))
        fade = 1 - smooth(at(t, S['finished'] + 0.5, 2.5))
        now.default_value, rise.default_value = t, -1.5 + 12.5 * smooth(up)
        power.default_value = flicker * (up > 0) * fade * (0.9 + 0.1 * hop(t * 9)) * (1 - 0.62 * smooth(at(t, S['frame'] - 1, 2)))
        self.holo.hide_render = power.default_value < 0.01
        built = at(t, S['frame'], E['systems'] - S['frame'])
        self.holo_light.data.energy = 9000 * power.default_value * smooth(up) * (1 - 0.8 * built)
        dim = 1 - 0.80 * smooth(at(t, S['dim'] + 0.5, 2.8)) + 0.45 * smooth(at(t, S['arms_in'], 3)) + 0.35 * smooth(at(t, S['finished'] + 1.5, 3))
        for light, energy in self.work:
            light.data.energy = energy * dim
        self.p['lamp'].node_tree.nodes['Principled BSDF'].inputs['Emission Strength'].default_value = 6 * dim
        day = float(t >= S['doors'])
        yard_['day'].outputs[0].default_value, self.sun.data.energy, self.moon.data.energy = day, 5.0 * day, 1.3 * (1 - day)
        self.furnish(t)
        self.shoot(t)

    def furnish(self, t):
        """Leave out rooms the camera cannot see: their lights and shadows cost more than everything in view."""
        if self.contents is None:
            self.contents = {room: [o for o in bpy.data.objects if o.name.startswith(names)] for room, names in self.rooms.items()}
        seen = set()
        if t < S['gallery'] + 3 or t >= S['doors']:
            seen |= {'outside'}
        if S['gallery'] + 3 <= t < S['doors'] or S['fly_out'] <= t:
            seen |= {'chamber'}
        if t >= S['finished'] - 0.3:
            seen |= {'hall'}
        for room, things in self.contents.items():
            for thing in things:
                thing.hide_render = room not in seen

    def pieces_at(self, t, i):
        for n, q in enumerate(self.pieces):
            thing, system = q['thing'], q['stage'] == 'systems'
            reach = (q['pick'] - t) * 4.0
            thing.hide_render = (system and t < q['pick']) or reach > 15 + 8
            if thing.hide_render:
                continue
            spin = Quaternion((0, 0, 1), q['turn'])
            if t < q['pick']:
                here = self.source(q)
                here[0] += math.copysign(reach, here[0])
            elif t < q['fit']:
                here = (self.minor if system else self.tips)[q['arm'], i]
                spin = Quaternion((0, 0, 1), q['turn'] * (1 - smooth(at(t, q['pick'] + 0.15, 0.72 * (q['fit'] - q['pick'])))))
            else:
                here, spin = q['goal'], Quaternion()
            thing.location = Vector(here.tolist()) - Vector((0, 0, LIFT)) if t < q['fit'] else q['home']
            thing.rotation_quaternion = spin
            size = smooth(at(t, q['pick'], 0.25)) if system else 1.0
            thing.scale = (max(0.01, size),) * 3
            on = S['systems'] + 2.0 + 10.5 * ((n * 0.618) % 1)
            lit = 0.0 if t < on else (1.0 if t > on + 0.5 else float(math.sin(t * 55 + n) > 0))
            thing.color = (lit, lit, lit, 1)
            if 'beam' in q and t > E['systems']:
                thing.hide_render = True

    def ship_at(self, t):
        """The ship and the carrier: in under her, clamp, roll, and then the flight out. Film cuts skip the dull middle."""
        bed, x, y, z = self.yard['carrier'], 0.0, 0.0, LIFT
        slide = smooth(at(t, S['finished'] + 0.5, 5.3))
        bed.location = (0, -62 + 62 * slide, 0)
        u = at(t, S['clamp'], tl.LENGTH['clamp'])
        for k in range(4):
            side = (-1, -1, 1, 1)[k]
            bpy.data.objects[f'carrier_clamp_{k}'].rotation_quaternion = Quaternion((0, 1, 0), side * 1.35 * (1 - tl.heavy(at(u, 0.30, 0.42), 0.06)))
            bpy.data.objects[f'carrier_post_{k}'].location.z = 1.85 + 0.95 * smooth(at(u, 0.02, 0.33))
            self.cradle[k].location.z = 3.0 - 3.2 * smooth(at(u, 0.74, 0.25))
        z += 0.07 * smooth(at(u, 0.30, 0.1))
        if t >= S['roll']:
            f = t - S['roll']
            w = f if f < 5.5 else f + 13.5
            y, x = BAY[1] * smooth(w / 16), BAY[0] * smooth((w - 15.5) / 7.5)
            bed.location = (x, y, 0)
        if t >= S['fly_out']:
            f = t - S['fly_out']
            w = f if f < 4 else f + 5
            hover = smooth(at(w, 0.8, 3.4)) * 4.5
            x = BAY[0] * (1 - smooth((w - 3.2) / 4.5))
            run = max(0.0, w - 4)
            y = BAY[1] - 1.6 * run ** 2.05
            z = LIFT + hover + 0.35 * max(0.0, w - 13.0) ** 1.9
            roll = 0.10 * math.sin(math.pi * at(w, 3.2, 4.5))
            self.root.rotation_euler = (math.radians(-5) * smooth(at(w, 12.5, 4)), roll, 0)
        self.root.location = (x, y, z)
        cough = 0.0
        if S['cough'] <= t < E['cough']:
            f = t - S['cough']
            cough = 0.28 * (0.8 < f < 1.0) + 0.45 * (1.35 < f < 1.5) + (smooth(at(f, 2.0, 0.12)) * (1 - smooth(at(f, 2.5, 1.1)))) * (0.85 + 0.15 * math.sin(f * 70))
        thrust = smooth(at(t, S['fly_out'] + 4, 0.8)) if t >= S['fly_out'] else 0.0
        for group, power in (('main', max(cough, thrust)), ('lift', 0.9 * smooth(at(t, S['fly_out'], 0.9)))):
            for k, f in enumerate(self.flames[group]):
                f.hide_render = power < 0.02
                wave = power * (0.92 + 0.08 * math.sin(t * 83 + k * 2))
                f.scale = (0.6 + 0.4 * min(1, power), 0.6 + 0.4 * min(1, power), max(0.02, wave))
        self.engine_light.data.energy = 14000 * max(cough, thrust)
        on = smooth(at(t, S['shield'] - 1.5, 1.2))
        self.shield.inputs[1].default_value = on * (0.55 + 0.2 * math.sin(t * 3.2))
        self.bubble.hide_render = on <= 0
        self.timer.hide_render = t < S['shield']
        self.timer.data.body = f'LAUNCH PROTECTION   1:{59 - int(t - S["shield"]):02}'

    def machinery(self, t):
        gap = 20.2 * tl.heavy(at(t, S['finished'] - 0.2, 3.2), 0.01)
        for leaf, s in zip(self.yard['inner'], (-1, 1)):
            leaf.location.x = s * gap
        u = at(t, S['doors'] + 0.6, tl.LENGTH['doors'] - 0.9)
        slide = 23.6 * (0.03 * smooth(u / 0.08) + 0.97 * smooth((u - 0.14) / 0.86)) if u > 0 else 0
        for leaf, s in zip(self.yard['doors'], (-1, 1)):
            leaf.location.x = s * (slide + 0.02 * math.sin(t * 47) * (0 < u < 1))
        bpy.data.objects['side_door'].location.x = -39.8 - 5.3 * smooth(at(t, S['gallery'] + 0.5, 1.3))
        running = min(max(t, S['frame'] - 2), E['systems'])
        for belt in self.yard['belts']:
            belt.location.x = -((running * 4.0) % 1.0)
        sign = self.yard['ready']
        ready = t >= S['ready'] + 0.4
        sign.data.body = 'READY' if ready else 'RESERVED'
        sign.data.materials[0] = self.p['green' if ready else 'warm']
        sign.hide_render = ready and t < S['ready'] + 2.6 and int((t - S['ready']) * 4) % 2 == 1
        self.yard['sign'].location.z = 32.6 + 0.06 * math.sin(t * 1.3)

    def weld(self, t):
        for k in range(10):
            live = next((w for w in self.welds if w[0] <= t < w[0] + w[1] and (w[3]['arm'] + 6 * (w[3]['stage'] == 'systems')) == k), None)
            power = 0.0 if live is None else 0.45 + 0.55 * abs(math.sin(t * 97 + k)) * abs(math.sin(t * 41))
            self.arcs[k].hide_render = live is None
            self.flash[k].data.energy = power * (300 if k > 5 else 1500)
            if live:
                spot = Vector(live[2].tolist())
                self.arcs[k].location, self.flash[k].location = spot, spot + Vector((0, 0, 0.5))
                self.arcs[k].scale = (0.5 + power,) * 3
        age = t - self.born
        on = (age > 0) & (age < self.life)
        mesh = self.sparks.data
        mesh.clear_geometry()
        if on.any():
            a = age[on][:, None]
            here = self.from_[on] + self.speed[on] * a + np.array([0, 0, -4.9]) * a * a
            pace = self.speed[on] + np.array([0, 0, -9.8]) * a
            eye = np.array(self.view(t)[0])
            wide = np.cross(pace, here - eye)
            wide = wide / np.maximum(1e-6, np.linalg.norm(wide, axis=1, keepdims=True)) * 0.03 * (1 - a / self.life[on][:, None] * 0.7)
            tail, good = here - pace * 0.045, here[:, 2] > 0.3
            quads = np.stack([here - wide, here + wide, tail + wide * 0.3, tail - wide * 0.3], 1)[good]
            mesh.from_pydata(quads.reshape(-1, 3), [], np.arange(len(quads) * 4).reshape(-1, 4))

    # ---------------------------------------------------------------- the camera

    def view(self, t):
        for key, begin, length, a, b, look_a, look_b, lens in SHOTS:
            start = S[key] + begin
            if start <= t < start + length:
                u = at(t, start, length)
                u = 0.35 * u + 0.65 * smooth(u)
                mix = [tuple(p + (q - p) * u for p, q in zip(m, n)) for m, n in ((a, b), (look_a, look_b))]
                if a == b == SHIP:
                    near = Vector((-33, -26, 5)).lerp(Vector((-25, -33, 9)), u)
                    mix[0] = tuple(self.root.location + near)
                if look_a == SHIP:
                    mix[1] = tuple(self.root.location + Vector((0, -3, 4)))
                return mix[0], mix[1], lens
        raise ValueError(f'no shot covers {t}')

    def shoot(self, t):
        place, look, lens = self.view(t)
        self.camera.location, self.camera.data.lens = place, lens
        self.camera.rotation_euler = (Vector(look) - Vector(place)).to_track_quat('-Z', 'Y').to_euler()


SHIP = (0.0, 0.0, -999.0)
# step, seconds into it, length, camera from, to, looking at from, to, lens
SHOTS = (
    ('outside', 0, 8, (-44, -322, 13), (-28, -290, 9), (4, -212, 27), (2, -212, 24), 24),
    ('outside', 8, 6, (-26, -262, 3.4), (-35, -232, 2.2), (-34, -212, 7), (-37, -212, 2.6), 30),
    ('gallery', 0, 3, (-36.5, -226, 2), (-37, -219, 1.9), (-37, -212, 2.3), (-37, -212, 2.3), 30),
    ('gallery', 3, 5, (-33.4, -25, 18.6), (-30.6, -13.8, 18.5), (2, 0, 9), (4, 2, 6), 19),
    ('dim', 0, 4, (-30.6, -13.8, 18.5), (-29.5, -9, 18.5), (4, 2, 6), (2, 0, 6), 19),
    ('hologram', 0, 7, (25, -35, 3.5), (6, -42, 8), (0, 0, 7), (0, -2, 8), 21),
    ('arms_in', 0, 7, (27, -33, 5), (22, -36, 10), (-2, 10, 19), (-2, 2, 13), 19),
    ('frame', 0, 6, (22, -24, 6), (17, -27, 9), (2, -6, 6), (0, -8, 6), 26),
    ('frame', 6, 6, (-25, 20, 15), (-20, 27, 17), (0, 2, 5), (0, 0, 5), 21),
    ('frame', 12, 6, (18, 27, 4), (23, 20, 5), (0, 6, 7), (0, 4, 8), 22),
    ('plates', 0, 6, (28, -9, 5.5), (25, -11, 6.5), (20, 0, 3), (12, 0, 6), 24),
    ('plates', 6, 6, (-24, -33, 9), (-15, -38, 11), (-2, -6, 7), (0, -6, 8), 22),
    ('plates', 12, 6, (-29.4, 4, 18.3), (-29.4, 12, 18.3), (0, 2, 6), (0, 0, 6), 19),
    ('plates', 18, 6, (26, 24, 20), (20, 30, 18), (0, 2, 7), (0, 0, 7), 21),
    ('plates', 24, 6, (-21, 30, 5), (-26, 22, 6), (-4, 6, 9), (-2, 4, 9), 22),
    ('plates', 30, 6, (30, -34, 7), (16, -41, 9), (0, -4, 9), (0, -4, 9), 20),
    ('systems', 0, 7, (13, -24, 21), (9, -19, 20), (1, -5, 9), (0, -3, 9), 24),
    ('systems', 7, 7, (-22, -30, 13), (-14, -36, 11), (0, -6, 9), (0, -6, 9), 22),
    ('cough', 0, 6, (14, 38, 5), (11, 37, 6), (0, 20, 6), (0, 21, 6), 24),
    ('finished', 0, 6, (-28, -36, 5), (-17, -41, 8), (0, -3, 8), (0, -4, 7), 20),
    ('clamp', 0, 4, (15, -20, 1.6), (13, -17, 1.8), (4, -7, 2.4), (4, -7, 2.4), 24),
    ('roll', 0, 5.5, (-13, -78, 3.5), (-12, -84, 4), (0, -20, 8), (0, -22, 7), 22),
    ('roll', 5.5, 4.5, (4, -112, 7), (8, -112, 8), (22, -76, 7), (30, -76, 7), 21),
    ('ready', 0, 4, (26, -124, 7), (30, -119, 9), (34, -98, 13), (34, -98, 13.5), 26),
    ('doors', 0, 8, (13, -96, 6), (9, -122, 7), (0, -210, 13), (0, -210, 13), 22),
    ('fly_out', 0, 4, (10, -112, 4), (8, -114, 6), (33, -78, 7), (33, -78, 10), 20),
    ('fly_out', 4, 6, (-30, -292, 6), (-34, -300, 9), SHIP, SHIP, 28),
    ('shield', 0, 6, SHIP, SHIP, SHIP, SHIP, 24),
)


def main():
    parser = argparse.ArgumentParser()
    for name in ('stem', 'plan', 'out'):
        parser.add_argument(name)
    parser.add_argument('--every', type=float)
    parser.add_argument('--from', dest='first', type=int, default=0)
    parser.add_argument('--to', dest='last', type=int, default=round(tl.TOTAL * RATE) - 1)
    parser.add_argument('--at', type=float, nargs='*')
    parser.add_argument('--size', type=int, default=1080)
    parser.add_argument('--traced', type=int, help='render with Cycles at this many samples instead of Eevee')
    args = parser.parse_args(sys.argv[sys.argv.index('--') + 1:])
    bpy.ops.wm.read_factory_settings(use_empty=True)
    wide = args.size * 16 // 9
    scene = kit.renderer(wide, args.size, args.traced, RATE) if args.traced else kit.preview(wide, args.size, 8, RATE)
    kit.bloom()
    begun = time.time()
    show = Show(args.stem, args.plan)
    print(f'built in {time.time() - begun:.1f}s, {len(bpy.data.objects)} objects, flames', {k: len(v) for k, v in show.flames.items()})
    frames = range(args.first, args.last + 1, max(1, round(args.every * RATE)) if args.every else 1)
    if args.at:
        frames = [round(t * RATE) for t in args.at]
    scene.render.image_settings.file_format, scene.render.image_settings.quality = 'JPEG', 95
    begun = time.time()
    posing = 0.0
    for n in frames:
        tick = time.time()
        show.pose(n / RATE)
        posing += time.time() - tick
        scene.render.filepath = str(Path(args.out) / f'{n:05}.jpg')
        bpy.ops.render.render(write_still=True)
    print(f'{len(frames)} frames, {(time.time() - begun) / len(frames):.2f}s each ({posing / len(frames):.2f}s of it posing), worst arm miss {show.worst:.3f} m')


if __name__ == '__main__':
    main()
