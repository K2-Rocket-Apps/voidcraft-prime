"""Game-ready files for every moving piece: .vmesh with three levels, one baked atlas a family, rig.json clips.

The formats are the ones the game already reads: PhaserMesh's VMSH version 1 and the AX-07's 30 fps rig.json. Meshes
are shrunk to fit the reader's four-block box and the rig's node scale restores them; each rig's root is scaled by 8,
because the reader refuses a translation over 8. Everything is turned to Minecraft axes: +X, +Y up, +Z.

    blender -b --factory-startup -P export_game.py -- <ship stem> <plan.json> <out folder>
"""
import hashlib
import json
import struct
import sys
from pathlib import Path

import bmesh
import bpy
import numpy as np
from mathutils import Matrix, Quaternion, Vector

sys.path.insert(0, str(Path(__file__).parent))
import show as film  # noqa: E402
import timeline as tl  # noqa: E402

S, E, UNIT, SIZE = tl.START, tl.END, 8.0, 1024
GLOWS = {'yard_blue', 'yard_strip', 'yard_lamp', 'yard_warm', 'yard_green', 'yard_holo'}
MID = S['plates'] + tl.LENGTH['plates'] / 2
RIGS = {
    'build_arms': (('bridge_', 'arm_', 'small_arm_', 'mast_'), {
        'arms_in': (S['arms_in'], E['arms_in']), 'frame': (S['frame'], E['frame']), 'plates_a': (S['plates'], MID),
        'plates_b': (MID, E['plates']), 'systems': (S['systems'], E['systems']), 'arms_out': (S['cough'], E['finished'])}),
    'conveyor': (('conveyor_0',), {'run': (S['plates'], S['plates'] + 0.25 - 1 / 30)}),
    'carrier': (('carrier',), {'clamp': (S['clamp'], E['clamp'])}),
    'cradle': (('cradle_',), {'lower': (S['clamp'], E['clamp'])}),
    'bay_doors': (('bay_door_',), {'open': (S['doors'], E['doors'])}),
    'chamber_doors': (('chamber_door_',), {'open': (S['finished'] - 0.2, S['finished'] + 3.1)}),
    'side_door': (('side_door',), {'open': (S['gallery'] + 0.4, S['gallery'] + 2.0)}),
}


def turned(v):
    return [v[0], v[2], -v[1]]


def quat(q):
    return [q.x, q.z, -q.y, q.w]


def fingerprint(mesh):
    co = np.empty(len(mesh.vertices) * 3, np.float32)
    mesh.vertices.foreach_get('co', co)
    return hashlib.sha1(np.round(co, 4).tobytes() + str([m.name for m in mesh.materials]).encode()).hexdigest()


def bakeable(material):
    """A copy that only gives off its own colour darkened by nearby geometry, for the bake."""
    made = bpy.data.materials.new('bake_' + material.name)
    tree, shader = made.node_tree, material.node_tree.nodes['Principled BSDF']
    tree.nodes.clear()
    out, give = tree.nodes.new('ShaderNodeOutputMaterial'), tree.nodes.new('ShaderNodeEmission')
    tree.links.new(give.outputs[0], out.inputs[0])
    if material.name in GLOWS:
        c = np.array(shader.inputs['Emission Color'].default_value[:3])
        give.inputs[0].default_value = (*(0.15 + 0.85 * c / c.max()), 1)
        return made
    tint = tree.nodes.new('ShaderNodeMix')
    tint.data_type, tint.blend_type, tint.inputs['Factor'].default_value = 'RGBA', 'MULTIPLY', 1.0
    if material.name == 'yard_stripes':
        where, wave, step = (tree.nodes.new(n) for n in ('ShaderNodeAttribute', 'ShaderNodeTexWave', 'ShaderNodeValToRGB'))
        where.attribute_name, wave.bands_direction, wave.inputs['Scale'].default_value = 'orig', 'DIAGONAL', 0.32
        step.color_ramp.interpolation = 'CONSTANT'
        step.color_ramp.elements[0].color, step.color_ramp.elements[1].color = (.012, .012, .014, 1), (.8, .48, .02, 1)
        step.color_ramp.elements[1].position = 0.5
        tree.links.new(where.outputs['Vector'], wave.inputs['Vector'])
        tree.links.new(wave.outputs[1], step.inputs[0])
        tree.links.new(step.outputs[0], tint.inputs['A'])
    else:
        mix = next(n for n in material.node_tree.nodes if n.bl_idname == 'ShaderNodeMix')
        colour = (np.array(mix.inputs['A'].default_value[:3]) + np.array(mix.inputs['B'].default_value[:3])) / 2
        # The game has no mirror-like metal: a metal's colour is raised so it does not read as black, short of white.
        colour = colour * 1.5
        worn = tree.nodes.new('ShaderNodeMix')
        worn.data_type, worn.blend_type, worn.inputs['Factor'].default_value = 'RGBA', 'MULTIPLY', 1.0
        worn.inputs['A'].default_value = (*(colour * min(1, 0.42 / colour.max()) if np.ptp(colour) < 0.15 else np.clip(colour, 0, 0.8)), 1)
        where, shades = tree.nodes.new('ShaderNodeAttribute'), []
        where.attribute_name = 'orig'
        for size, low, high in ((0.7, 0.72, 1.15), (5.0, 0.80, 1.12), (22.0, 0.86, 1.08)):
            noise, span = tree.nodes.new('ShaderNodeTexNoise'), tree.nodes.new('ShaderNodeMapRange')
            noise.inputs['Scale'].default_value, noise.inputs['Detail'].default_value = size, 4
            for key, value in (('From Min', 0.35), ('From Max', 0.65), ('To Min', low), ('To Max', high)):
                span.inputs[key].default_value = value
            tree.links.new(where.outputs['Vector'], noise.inputs['Vector'])
            tree.links.new(noise.outputs[0], span.inputs['Value'])
            shades.append(span.outputs['Result'])
        for extra in shades[1:]:
            times = tree.nodes.new('ShaderNodeMath')
            times.operation = 'MULTIPLY'
            tree.links.new(shades[0], times.inputs[0])
            tree.links.new(extra, times.inputs[1])
            shades[0] = times.outputs[0]
        tree.links.new(shades[0], worn.inputs['B'])
        tree.links.new(worn.outputs['Result'], tint.inputs['A'])
    ao, curve = tree.nodes.new('ShaderNodeAmbientOcclusion'), tree.nodes.new('ShaderNodeMath')
    ao.samples, ao.only_local, ao.inputs['Distance'].default_value = 16, True, 0.35
    curve.operation, curve.inputs[1].default_value = 'POWER', 0.7
    tree.links.new(ao.outputs['AO'], curve.inputs[0])
    tree.links.new(curve.outputs[0], tint.inputs['B'])
    tree.links.new(tint.outputs['Result'], give.inputs[0])
    return made


def atlas(family, meshes, folder):
    """Unwrap and bake a family's meshes together. Returns {fingerprint: (object ready to export, shrink)}."""
    pieces, seen = {}, {}
    for i, (key, mesh) in enumerate(meshes.items()):
        copy = mesh.copy()
        co = np.array([v.co for v in copy.vertices])
        copy.attributes.new('orig', 'FLOAT_VECTOR', 'POINT').data.foreach_set('vector', co.astype(np.float32).ravel())
        shrink = max(1.0, float(np.ptp(co, axis=0).max()) / 3.99)
        copy.transform(Matrix.Scale(1 / shrink, 4))
        for slot, material in enumerate(copy.materials):
            if material.name not in seen:
                seen[material.name] = bakeable(material)
            copy.materials[slot] = seen[material.name]
        thing = bpy.data.objects.new(f'{family}_{i}', copy)
        bpy.context.scene.collection.objects.link(thing)
        thing.location = (1000 + 30 * i, 0, 0)
        pieces[key] = thing, shrink
    things = [t for t, _ in pieces.values()]
    bpy.ops.object.select_all(action='DESELECT')
    for t in things:
        t.select_set(True)
    bpy.context.view_layer.objects.active = things[0]
    bpy.ops.object.mode_set(mode='EDIT')
    bpy.ops.mesh.select_all(action='SELECT')
    bpy.ops.uv.smart_project(angle_limit=1.15, island_margin=0.003)
    bpy.ops.uv.select_all(action='SELECT')
    bpy.ops.uv.pack_islands(margin=0.003)
    bpy.ops.object.mode_set(mode='OBJECT')
    image = bpy.data.images.new(family, SIZE, SIZE)
    for material in seen.values():
        node = material.node_tree.nodes.new('ShaderNodeTexImage')
        node.image = image
        material.node_tree.nodes.active = node
    bpy.ops.object.bake(type='EMIT', margin=6, use_clear=True)
    image.filepath_raw, image.file_format = str(folder / f'{family}.png'), 'PNG'
    image.save()
    return pieces


def level(thing, ratio):
    bm = bmesh.new()
    mesh = thing.data
    if ratio < 1:
        mod = thing.modifiers.new('less', 'DECIMATE')
        mod.ratio, mod.use_collapse_triangulate = ratio, True
        mesh = bpy.data.meshes.new_from_object(thing.evaluated_get(bpy.context.evaluated_depsgraph_get()))
        thing.modifiers.clear()
    bm.from_mesh(mesh)
    bmesh.ops.triangulate(bm, faces=bm.faces[:])
    out = bpy.data.meshes.new('level')
    bm.to_mesh(out)
    bm.free()
    for material in thing.data.materials:
        out.materials.append(material)
    out.set_sharp_from_angle(angle=0.66)
    uv, normals = out.uv_layers.active.data, out.corner_normals
    index, rows, groups = {}, [], ([], [])
    for face in out.polygons:
        corner = []
        for loop in face.loop_indices:
            p, n, w = out.vertices[out.loops[loop].vertex_index].co, normals[loop].vector, uv[loop].uv
            row = (*(round(c, 5) for c in turned(p)), *(round(c, 2) for c in turned(n)), round(w[0], 5), round(1 - w[1], 5))
            if row not in index:
                index[row] = len(rows)
                rows.append(row)
            corner.append(index[row])
        groups[out.materials[face.material_index].name[5:] in GLOWS].append(corner)
    return rows, groups[0], groups[1]


def write_vmesh(path, levels):
    data = bytearray(b'VMSH') + struct.pack('<HH', 1, len(levels))
    box = np.array(levels[0][0])[:, :3]
    for rows, lit, lamps in levels:
        a = np.array(rows)
        # Reducing a mesh can push a corner slightly outside the full one; the reader refuses a box over four blocks.
        a[:, :3] = np.clip(a[:, :3], box.min(0), box.max(0))
        low, high = a[:, :3].min(0), a[:, :3].max(0)
        data += struct.pack('<6f3I', *low, *high, len(a), len(lit), len(lamps))
        v = np.zeros(len(a), dtype=[('p', '<u2', 3), ('n', 'i1', 3), ('t', '<u2', 2)])
        v['p'] = np.rint((a[:, :3] - low) / np.maximum(high - low, 1e-9) * 65535)
        v['n'], v['t'] = np.clip(np.rint(a[:, 3:6] * 127), -127, 127), np.clip(np.rint(a[:, 6:] * 65535), 0, 65535)
        data += v.tobytes() + np.array(lit + lamps, '<u2' if len(a) <= 65535 else '<u4').tobytes()
    path.write_bytes(data)


def main():
    stem, plan, out = sys.argv[sys.argv.index('--') + 1:][:3]
    out = Path(out)
    for name in ('meshes', 'textures', 'rigs'):
        (out / name).mkdir(parents=True, exist_ok=True)
    bpy.ops.wm.read_factory_settings(use_empty=True)
    film.RATE = tl.GAME_FPS
    show = film.Show(stem, plan)
    show.view = lambda t: ((0, -40, 10), (0, 0, 5), 24)
    scene = bpy.context.scene
    scene.render.engine, scene.cycles.device, scene.cycles.samples = 'CYCLES', 'CPU', 8
    scene.render.threads_mode, scene.render.threads = 'FIXED', 10
    report = {}
    for rig, (names, clips) in RIGS.items():
        nodes = [o for o in bpy.data.objects if o.type == 'MESH' and o.name.startswith(names) and not o.name.startswith('work_')]
        unique, label = {}, {}
        for o in nodes:
            key = fingerprint(o.data)
            unique.setdefault(key, o.data)
            plain = ''.join(c for c in o.name.replace('small_arm', 'arm') if not c.isdigit()).replace('__', '_').strip('_')
            label.setdefault(key, plain if plain not in label.values() else o.name)
        pieces = atlas(rig, unique, out / 'textures')
        for key, (thing, _) in pieces.items():
            levels = [level(thing, r) for r in (1, 0.45, 0.15)]
            write_vmesh(out / 'meshes' / f'{label[key]}.vmesh', levels)
            report[label[key]] = [len(a) + len(b) for _, a, b in levels]
        shrink = {key: s for key, (_, s) in pieces.items()}
        grown = {}
        show.pose(next(iter(clips.values()))[0])
        tops = [o.location.copy() for o in nodes if o.parent not in nodes]
        # Each rig is centred on itself, on the yard floor; `yard_position` says where the yard puts it.
        home = Vector([round(sum(p[k] for p in tops) / len(tops)) for k in (0, 1)] + [0]) if rig != 'build_arms' else Vector()

        def whole(o):
            """This node's real size over its mesh's: its own scale with its parents', times the shrink."""
            own, p = o.scale.x, o.parent
            while p is not None:
                own, p = own * p.scale.x, p.parent
            return own * shrink[fingerprint(o.data)], own
        for o in nodes:
            grown[o.name] = whole(o)

        def sample(o):
            scale, world = grown[o.name]
            if o.parent in nodes:
                above, real = grown[o.parent.name]
            else:
                above, real = UNIT, 1.0
            place = o.location if o.parent in nodes else o.location - home
            return [c * real / above for c in turned(place)], quat(o.rotation_quaternion), scale / above
        made = {}
        for clip, (begin, end) in clips.items():
            count = round((end - begin) * tl.GAME_FPS) + 1
            rows = {o.name: ([], []) for o in nodes}
            for i in range(count):
                show.pose(begin + i / tl.GAME_FPS)
                for o in nodes:
                    place, spin, _ = sample(o)
                    if rows[o.name][1] and np.dot(spin, rows[o.name][1][-1]) < 0:
                        spin = [-c for c in spin]
                    rows[o.name][0].append(place)
                    rows[o.name][1].append(spin)
            tracks = []
            for name, both in rows.items():
                for path, values in zip(('translation', 'rotation'), both):
                    a = np.array(values)
                    still = np.abs(a - a[0]).max() < 1e-5
                    tracks.append({'node': name, 'path': path, 'values': np.round(a[[0, 0]] if still else a, 6).tolist()})
            made[clip] = {'frames': count, 'seconds': round(end - begin, 3), 'tracks': tracks}
        show.pose(next(iter(clips.values()))[0])
        root = rig + '_rig'
        bind = {root: {'translation': [0, 0, 0], 'rotation': [0, 0, 0, 1], 'scale': [UNIT] * 3}}
        for o in nodes:
            place, spin, scale = sample(o)
            bind[o.name] = {'translation': np.round(place, 6).tolist(), 'rotation': np.round(spin, 6).tolist(), 'scale': [round(scale, 7)] * 3,
                            'parent': o.parent.name if o.parent in nodes else root, 'mesh': f'{label[fingerprint(o.data)]}.vmesh'}
        text = json.dumps({'fps': tl.GAME_FPS, 'origin': [0, 0, 0], 'yard_position': turned(home), 'atlas': f'{rig}.png', 'bind': bind, 'clips': made}, separators=(',', ':'))
        (out / 'rigs' / f'{rig}.json').write_text(text + '\n', encoding='utf8', newline='\n')
        print(f'{rig}: {len(bind)} nodes, {len(unique)} meshes, clips', {k: v['frames'] for k, v in made.items()}, f'{len(text) / 1e6:.1f} MB')
        prove(bind, made, nodes, clips, show, shrink, home)
    for name, counts in report.items():
        print(f'  {name:24} triangles {counts}')


def prove(bind, made, nodes, clips, show, shrink, home):
    """Pose the exported rig as the game would and compare every node with Blender's own matrices."""
    worst = 0.0
    turn = Matrix(((1, 0, 0, 0), (0, 0, 1, 0), (0, -1, 0, 0), (0, 0, 0, 1)))
    for clip, (begin, _) in clips.items():
        tracks = {(t['node'], t['path']): t['values'] for t in made[clip]['tracks']}
        for i in {0, made[clip]['frames'] // 3, made[clip]['frames'] - 1}:
            show.pose(begin + i / tl.GAME_FPS)
            bpy.context.view_layer.update()

            def world(name):
                if name is None:
                    return Matrix.Identity(4)
                b = bind[name]
                place, spin = (tracks.get((name, p), [b[p]]) for p in ('translation', 'rotation'))
                x, y, z, w = spin[min(i, len(spin) - 1)]
                return world(b.get('parent')) @ Matrix.LocRotScale(Vector(place[min(i, len(place) - 1)]), Quaternion((w, x, y, z)), Vector(b['scale']))
            for o in nodes:
                for corner in (Vector((0, 0, 0)), Vector((1, 2, 3))):
                    ours = world(o.name) @ Vector(turned(corner / shrink[fingerprint(o.data)]))
                    worst = max(worst, (ours + Vector(turned(home)) - turn @ (o.matrix_world @ corner)).length)
    assert worst < 0.02, f'the exported rig is {worst:.3f} m out'
    print(f'  rig matches the film within {worst * 1000:.1f} mm')


if __name__ == '__main__':
    main()
