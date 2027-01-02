"""Shared Blender tools for the shipyard: renderer setup, materials, and the ship built from real blocks.

Blender axes from ship or Minecraft axes: (x, y, z) -> (x, -z, y). One Blender unit is one block, one metre.
"""
import json
from pathlib import Path

import bpy
import numpy as np

GLOW = {'light_strip': ((1.0, 0.72, 0.42), 3.2), 'viewport_front': ((0.62, 0.86, 1.0), 2.2),
        'shroomlight': ((1.0, 0.62, 0.30), 6.0), 'red_stained_glass': ((1.0, 0.06, 0.03), 6.0),
        'warp_coil': ((0.20, 0.55, 1.0), 2.5)}


def to_blender(p):
    p = np.asarray(p)
    return np.stack([p[..., 0], -p[..., 2], p[..., 1]], -1)


def renderer(width=1920, height=1080, samples=48, fps=30):
    """Cycles on the GPU through OptiX. Raises when no GPU is found, so a render never falls back to the CPU unseen."""
    prefs = bpy.context.preferences.addons['cycles'].preferences
    prefs.compute_device_type = 'OPTIX'
    prefs.get_devices()
    for device in prefs.devices:
        device.use = device.type == 'OPTIX'
    if not any(d.use for d in prefs.devices):
        raise RuntimeError('no OptiX GPU')
    scene = bpy.context.scene
    scene.render.engine = 'CYCLES'
    c = scene.cycles
    c.device = 'GPU'
    c.samples, c.use_adaptive_sampling, c.adaptive_threshold = samples, True, 0.03
    c.use_denoising, c.denoiser, c.denoising_use_gpu = True, 'OPTIX', True
    c.denoising_input_passes = 'RGB_ALBEDO_NORMAL'
    c.max_bounces, c.diffuse_bounces, c.glossy_bounces, c.transmission_bounces = 5, 2, 3, 3
    c.transparent_max_bounces, c.volume_bounces = 12, 0
    c.sample_clamp_indirect, c.caustics_reflective, c.caustics_refractive = 6.0, False, False
    c.use_light_tree = True
    r = scene.render
    r.use_persistent_data, r.resolution_x, r.resolution_y, r.resolution_percentage = True, width, height, 100
    r.fps = fps
    scene.view_settings.view_transform, scene.view_settings.look = 'AgX', 'AgX - Medium High Contrast'
    return scene


def preview(width=1920, height=1080, samples=16, fps=24):
    """Eevee, for judging movement, timing and layout in minutes. Same scene and materials as the Cycles film."""
    scene = bpy.context.scene
    engines = [e.identifier for e in scene.render.bl_rna.properties['engine'].enum_items]
    scene.render.engine = 'BLENDER_EEVEE' if 'BLENDER_EEVEE' in engines else 'BLENDER_EEVEE_NEXT'
    scene.eevee.taa_render_samples = samples
    scene.eevee.use_raytracing = True
    scene.eevee.shadow_pool_size, scene.eevee.shadow_resolution_scale = '1024', 0.5
    r = scene.render
    r.use_persistent_data, r.resolution_x, r.resolution_y, r.resolution_percentage = True, width, height, 100
    r.fps = fps
    scene.view_settings.view_transform, scene.view_settings.look = 'AgX', 'AgX - Medium High Contrast'
    return scene


def _principled(name):
    material = bpy.data.materials.new(name)
    material.use_nodes = True
    return material, material.node_tree, material.node_tree.nodes['Principled BSDF']


def metal(name, colour, rough=0.45, metallic=0.85, wear=0.35, scale=0.6):
    """Painted or bare metal: colour and roughness broken up by two noises so no surface is flat."""
    material, tree, shader = _principled(name)
    place = tree.nodes.new('ShaderNodeTexCoord')
    ramp = {}
    for label, size, detail in (('broad', scale, 6), ('fine', scale * 14, 3)):
        noise = tree.nodes.new('ShaderNodeTexNoise')
        noise.inputs['Scale'].default_value, noise.inputs['Detail'].default_value = size, detail
        tree.links.new(place.outputs['Object'], noise.inputs['Vector'])
        span = tree.nodes.new('ShaderNodeMapRange')
        span.inputs['From Min'].default_value, span.inputs['From Max'].default_value = 0.35, 0.65
        tree.links.new(noise.outputs[0], span.inputs['Value'])
        ramp[label] = span
    mix = tree.nodes.new('ShaderNodeMix')
    mix.data_type = 'RGBA'
    mix.inputs['A'].default_value = (*[v * (1 - 0.5 * wear) for v in colour], 1)
    mix.inputs['B'].default_value = (*[min(1, v * (1 + 0.5 * wear)) for v in colour], 1)
    tree.links.new(ramp['broad'].outputs['Result'], mix.inputs['Factor'])
    tree.links.new(mix.outputs['Result'], shader.inputs['Base Color'])
    gloss = ramp['fine']
    gloss.inputs['To Min'].default_value = max(0.05, rough - 0.14 * wear * 2)
    gloss.inputs['To Max'].default_value = min(1.0, rough + 0.14 * wear * 2)
    tree.links.new(gloss.outputs['Result'], shader.inputs['Roughness'])
    shader.inputs['Metallic'].default_value = metallic
    return material


def bloom(strength=0.5):
    """Soft glow round bright things, added after the render."""
    tree = bpy.data.node_groups.new('bloom', 'CompositorNodeTree')
    bpy.context.scene.compositing_node_group = tree
    tree.interface.new_socket('Image', in_out='OUTPUT', socket_type='NodeSocketColor')
    layers, glare, out = (tree.nodes.new(n) for n in ('CompositorNodeRLayers', 'CompositorNodeGlare', 'NodeGroupOutput'))
    for key, value in (('Type', 'Bloom'), ('Threshold', 0.9), ('Strength', strength), ('Size', 0.55)):
        glare.inputs[key].default_value = value
    tree.links.new(layers.outputs['Image'], glare.inputs['Image'])
    tree.links.new(glare.outputs['Image'], out.inputs[0])


def blended(name, colour, strength, alpha):
    """A see-through glowing surface. Returns the material and its alpha socket."""
    material, _, shader = _principled(name)
    shader.inputs['Base Color'].default_value = (0, 0, 0, 1)
    shader.inputs['Emission Color'].default_value = (*colour, 1)
    shader.inputs['Emission Strength'].default_value, shader.inputs['Alpha'].default_value = strength, alpha
    material.surface_render_method = 'BLENDED'
    return material, shader.inputs['Alpha']


def glow(name, colour, strength):
    material, _, shader = _principled(name)
    shader.inputs['Base Color'].default_value = (0, 0, 0, 1)
    shader.inputs['Emission Color'].default_value = (*colour, 1)
    shader.inputs['Emission Strength'].default_value = strength
    return material


class Ship:
    """A hull from ship_blocks.py. `part` makes one object from any set of its blocks."""

    def __init__(self, stem):
        self.data = {k: v for k, v in np.load(str(stem) + '.npz').items()}
        info = json.loads(Path(str(stem) + '.json').read_text(encoding='utf8'))
        self.blocks, self.textures = info['blocks'], info['textures']
        self.materials = [self._material(t) for t in self.textures]

    def _material(self, texture):
        short = texture['id'].split('/')[-1]
        material, tree, shader = _principled('ship_' + short)
        image = tree.nodes.new('ShaderNodeTexImage')
        image.image = bpy.data.images.load(texture['path'], check_existing=True)
        image.interpolation = 'Closest'
        tree.links.new(image.outputs['Color'], shader.inputs['Base Color'])
        grey = tree.nodes.new('ShaderNodeRGBToBW')
        tree.links.new(image.outputs['Color'], grey.inputs[0])
        rough = tree.nodes.new('ShaderNodeMapRange')
        for key, value in (('From Min', 0.02), ('From Max', 0.35), ('To Min', 0.62), ('To Max', 0.34)):
            rough.inputs[key].default_value = value
        tree.links.new(grey.outputs[0], rough.inputs['Value'])
        tree.links.new(rough.outputs['Result'], shader.inputs['Roughness'])
        bump = tree.nodes.new('ShaderNodeBump')
        bump.inputs['Strength'].default_value, bump.inputs['Distance'].default_value = 0.35, 0.03
        tree.links.new(grey.outputs[0], bump.inputs['Height'])
        tree.links.new(bump.outputs['Normal'], shader.inputs['Normal'])
        glass = 'glass' in short
        shader.inputs['Metallic'].default_value = 0.0 if glass else 0.55
        if glass:
            shader.inputs['Transmission Weight'].default_value = 0.85
            shader.inputs['Roughness'].default_value = 0.05
        elif texture['alpha'] < 0.999:
            tree.links.new(image.outputs['Alpha'], shader.inputs['Alpha'])
        lit = next((v for k, v in GLOW.items() if k in short), None)
        if lit:
            shader.inputs['Emission Color'].default_value = (*lit[0], 1)
            power = tree.nodes.new('ShaderNodeMath')
            power.operation, power.label = 'MULTIPLY', 'lights'
            tree.links.new(grey.outputs[0], power.inputs[0])
            power.inputs[1].default_value = lit[1] * 4
            # Each piece's own colour switches its lights, so panels can blink on one at a time.
            own, switch = tree.nodes.new('ShaderNodeObjectInfo'), tree.nodes.new('ShaderNodeMath')
            switch.operation = 'MULTIPLY'
            tree.links.new(power.outputs[0], switch.inputs[0])
            tree.links.new(own.outputs['Color'], switch.inputs[1])
            tree.links.new(switch.outputs[0], shader.inputs['Emission Strength'])
        return material

    def part(self, name, blocks, origin=(0, 0, 0)):
        """One object of these blocks, its origin at `origin` (ship axes), without faces they cover on each other."""
        d, mine = self.data, np.zeros(len(self.blocks) + 1, bool)
        mine[np.asarray(list(blocks), int)] = True
        keep = mine[d['block']] & ~(mine[d['hidden']] & (d['hidden'] >= 0))
        quads, uv, texture = d['quads'][keep], d['uv'][keep], d['texture'][keep]
        sides = np.where(np.abs(quads[:, 3] - quads[:, 2]).sum(1) < 1e-6, 3, 4)
        use = np.arange(4)[None, :] < sides[:, None]
        points = to_blender(quads[use] - np.asarray(origin, np.float32))
        mesh = bpy.data.meshes.new(name)
        mesh.vertices.add(len(points))
        mesh.vertices.foreach_set('co', points.astype(np.float32).ravel())
        mesh.loops.add(len(points))
        mesh.loops.foreach_set('vertex_index', np.arange(len(points), dtype=np.int32))
        mesh.polygons.add(len(sides))
        mesh.polygons.foreach_set('loop_start', np.concatenate([[0], np.cumsum(sides)[:-1]]).astype(np.int32))
        used, slot = np.unique(texture, return_inverse=True)
        for index in used:
            mesh.materials.append(self.materials[index])
        mesh.polygons.foreach_set('material_index', slot.astype(np.int32).ravel())
        mesh.uv_layers.new(name='uv').data.foreach_set('uv', uv[use].astype(np.float32).ravel())
        mesh.update(calc_edges=True)
        if mesh.validate():
            print('repaired mesh', name)
        thing = bpy.data.objects.new(name, mesh)
        thing.location = to_blender(origin).tolist()
        bpy.context.collection.objects.link(thing)
        return thing
