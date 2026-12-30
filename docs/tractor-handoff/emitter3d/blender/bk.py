# bk.py: shared helpers for building the emitter models in Blender (Z up, 1 unit = 1 Minecraft block)
import bpy, bmesh, math, addon_utils
from mathutils import Vector, Matrix, Euler, Quaternion
addon_utils.enable('cycles', default_set=True)
def reset():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    addon_utils.enable('cycles', default_set=True)
MATS = {}
def mat(name, col, metal=0.0, rough=0.5, emit=None, strength=0.0, coat=0.0):
    if name in MATS: return MATS[name]
    m = bpy.data.materials.new(name); m.use_nodes = True
    b = m.node_tree.nodes.get('Principled BSDF')
    b.inputs['Base Color'].default_value = (*col, 1)
    b.inputs['Metallic'].default_value = metal
    b.inputs['Roughness'].default_value = rough
    if coat: b.inputs['Coat Weight'].default_value = coat
    if emit:
        b.inputs['Emission Color'].default_value = (*emit, 1)
        b.inputs['Emission Strength'].default_value = strength
    MATS[name] = m; return m
def srgb(h):
    h = h.lstrip('#'); c = [int(h[i:i+2], 16)/255 for i in (0, 2, 4)]
    return tuple(((x+0.055)/1.055)**2.4 if x > 0.04045 else x/12.92 for x in c)
def link(o):
    bpy.context.scene.collection.objects.link(o); return o
def finish(o, m=None, bevel=0.0, seg=3, angle=40, smooth=True):
    if m is not None:
        o.data.materials.clear(); o.data.materials.append(m)
    if bevel > 0:
        b = o.modifiers.new('bev', 'BEVEL'); b.width = bevel; b.segments = seg; b.limit_method = 'ANGLE'; b.angle_limit = math.radians(angle); b.harden_normals = True; b.miter_outer = 'MITER_ARC'
    if smooth:
        for p in o.data.polygons: p.use_smooth = True
        try: o.data.set_sharp_from_angle(angle=math.radians(angle))
        except Exception: pass
    return o
def mesh_from_bm(name, bm):
    me = bpy.data.meshes.new(name); bm.to_mesh(me); bm.free(); return link(bpy.data.objects.new(name, me))
def box(name, size, loc=(0, 0, 0), rot=(0, 0, 0), m=None, bevel=0.01, seg=3):
    bm = bmesh.new(); bmesh.ops.create_cube(bm, size=1.0)
    bmesh.ops.scale(bm, vec=Vector(size), verts=bm.verts)
    o = mesh_from_bm(name, bm); o.location = loc; o.rotation_euler = rot
    return finish(o, m, min(bevel, min(size)*0.45), seg)
def cyl(name, r, depth, loc=(0, 0, 0), rot=(0, 0, 0), verts=32, m=None, bevel=0.008, seg=3, r2=None):
    bm = bmesh.new(); bmesh.ops.create_cone(bm, cap_ends=True, segments=verts, radius1=r, radius2=r if r2 is None else r2, depth=depth)
    o = mesh_from_bm(name, bm); o.location = loc; o.rotation_euler = rot
    return finish(o, m, min(bevel, depth*0.45, r*0.45), seg)
def ring(name, ro, ri, h, loc=(0, 0, 0), rot=(0, 0, 0), verts=48, m=None, bevel=0.004, seg=2):
    bm = bmesh.new(); vo = []; vi = []
    for z in (-h/2, h/2):
        vo.append([bm.verts.new((math.cos(a)*ro, math.sin(a)*ro, z)) for a in [i/verts*2*math.pi for i in range(verts)]])
        vi.append([bm.verts.new((math.cos(a)*ri, math.sin(a)*ri, z)) for a in [i/verts*2*math.pi for i in range(verts)]])
    for i in range(verts):
        j = (i+1) % verts
        bm.faces.new((vo[1][i], vo[1][j], vi[1][j], vi[1][i])); bm.faces.new((vo[0][j], vo[0][i], vi[0][i], vi[0][j]))
        bm.faces.new((vo[0][i], vo[0][j], vo[1][j], vo[1][i])); bm.faces.new((vi[0][j], vi[0][i], vi[1][i], vi[1][j]))
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    o = mesh_from_bm(name, bm); o.location = loc; o.rotation_euler = rot
    return finish(o, m, min(bevel, h*0.4, (ro-ri)*0.4), seg)
def prism(name, pts, depth, loc=(0, 0, 0), rot=(0, 0, 0), m=None, bevel=0.006, seg=3):
    # a flat profile in X,Z extruded along Y by depth
    bm = bmesh.new(); a = [bm.verts.new((x, -depth/2, z)) for x, z in pts]; f = bm.faces.new(a)
    r = bmesh.ops.extrude_face_region(bm, geom=[f]); vs = [e for e in r['geom'] if isinstance(e, bmesh.types.BMVert)]
    bmesh.ops.translate(bm, vec=(0, depth, 0), verts=vs); bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    o = mesh_from_bm(name, bm); o.location = loc; o.rotation_euler = rot
    return finish(o, m, bevel, seg)
def octa(name, r, loc=(0, 0, 0), m=None, bevel=0.004):
    bm = bmesh.new(); P = [(r, 0, 0), (-r, 0, 0), (0, r, 0), (0, -r, 0), (0, 0, r*1.35), (0, 0, -r*1.35)]; v = [bm.verts.new(p) for p in P]
    for a, b in ((0, 2), (2, 1), (1, 3), (3, 0)):
        bm.faces.new((v[a], v[b], v[4])); bm.faces.new((v[b], v[a], v[5]))
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces); o = mesh_from_bm(name, bm); o.location = loc
    return finish(o, m, bevel, 2, angle=20)
def apply_all(o):
    bpy.context.view_layer.objects.active = o
    for md in list(o.modifiers):
        with bpy.context.temp_override(object=o, active_object=o):
            bpy.ops.object.modifier_apply(modifier=md.name)
def join(objs, name):
    for o in objs: apply_all(o)
    bpy.ops.object.select_all(action='DESELECT')
    for o in objs: o.select_set(True)
    bpy.context.view_layer.objects.active = objs[0]
    with bpy.context.temp_override(active_object=objs[0], selected_editable_objects=objs, selected_objects=objs):
        bpy.ops.object.join()
    o = objs[0]; o.name = name; o.data.name = name; set_origin(o, (0, 0, 0)); return o
def set_origin(o, p):
    # move the object's origin to world point p, keeping the geometry where it is
    apply_all(o); mw = o.matrix_world.copy(); o.data.transform(mw); o.matrix_world = Matrix.Identity(4)
    o.data.transform(Matrix.Translation(-Vector(p))); o.location = p; return o
def radial(o, n, name, start=0.0, axis='Z'):
    out = [o]
    for i in range(1, n):
        c = o.copy(); c.data = o.data.copy(); link(c)
        c.matrix_world = Matrix.Rotation(i/n*2*math.pi+start, 4, axis) @ o.matrix_world; out.append(c)
    return join(out, name)
def export(path, objs):
    bpy.ops.object.select_all(action='DESELECT')
    for o in objs: o.select_set(True)
    bpy.ops.export_scene.gltf(filepath=path, export_format='GLB', use_selection=True, export_apply=True, export_yup=True, export_materials='EXPORT', export_animations=False, export_cameras=False, export_lights=False)
# ---- the render stage: a patch of hull, space behind, a key, a rim and a fill light, and bloom in the compositor ----
def stage(cam_loc, target, lens=55, deck=5, beam=None, beam_col=(0.45, 0.72, 1.0)):
    sc = bpy.context.scene
    w = bpy.data.worlds.new('space'); sc.world = w; w.use_nodes = True
    bg = w.node_tree.nodes['Background']; bg.inputs[0].default_value = (0.004, 0.005, 0.009, 1); bg.inputs[1].default_value = 1.0
    hull = [mat('hull%d' % i, srgb(c), 0.25, 0.5) for i, c in enumerate(('#565d66', '#4d545d', '#5f6670'))]
    import random; random.seed(3)
    for x in range(-deck, deck+1):
        for y in range(-deck, deck+1):
            if abs(x) <= 1 and abs(y) <= 1: continue
            box('deck_%d_%d' % (x, y), (0.995, 0.995, 1), (x, y, -0.5), m=random.choice(hull), bevel=0.02, seg=2)
    rec = mat('recess', srgb('#3f454d'), 0.3, 0.5)
    for x in range(-1, 2):
        for y in range(-1, 2):
            if x or y: box('rec_%d_%d' % (x, y), (0.995, 0.995, 1), (x, y, -0.56), m=rec, bevel=0.02, seg=2)
    strip = mat('strip', (0.1, 0.2, 0.4), 0, 0.4, emit=(0.35, 0.6, 1.0), strength=3)
    for y in (-3, 3): box('strip%d' % y, (2*deck+1, 0.05, 0.01), (0, y, 0.005), m=strip, bevel=0)
    def L(name, kind, loc, energy, col, size=1.0, rot=None):
        l = bpy.data.lights.new(name, kind); l.energy = energy; l.color = col
        if kind == 'AREA': l.size = size
        o = link(bpy.data.objects.new(name, l)); o.location = loc
        d = Vector(target) - Vector(loc); o.rotation_euler = d.to_track_quat('-Z', 'Y').to_euler(); return o
    L('key', 'AREA', (3.5, -3, 4.5), 420, (1, 0.95, 0.88), 2.5)
    L('rim', 'AREA', (-3, 3.5, 2.5), 520, (0.55, 0.7, 1.0), 2)
    L('fill', 'AREA', (-3.5, -3.5, 1.2), 90, (0.9, 0.85, 1.0), 3)
    L('sun', 'SUN', (0, 0, 10), 1.2, (1, 0.95, 0.88))
    if beam:
        a, b = Vector(beam[0]), Vector(beam[1]); d = b-a
        bm_ = mat('beamglow', (0, 0, 0), 0, 1, emit=beam_col, strength=5)
        o = cyl('beam', 0.022, d.length, loc=(a+b)/2, m=bm_, bevel=0, verts=24, r2=0.07); o.rotation_euler = d.to_track_quat('Z', 'Y').to_euler()
        o.visible_shadow = False
    cam = link(bpy.data.objects.new('cam', bpy.data.cameras.new('cam'))); cam.location = cam_loc; cam.data.lens = lens
    cam.rotation_euler = (Vector(target)-Vector(cam_loc)).to_track_quat('-Z', 'Y').to_euler(); sc.camera = cam
    cam.data.dof.use_dof = True; cam.data.dof.focus_distance = (Vector(target)-Vector(cam_loc)).length; cam.data.dof.aperture_fstop = 5.6
    return cam
def render(path, w=1600, h=900, samples=96):
    sc = bpy.context.scene; sc.render.engine = 'CYCLES'; sc.cycles.device = 'CPU'; sc.cycles.samples = samples; sc.cycles.use_denoising = True
    sc.render.resolution_x = w; sc.render.resolution_y = h; sc.render.resolution_percentage = 100
    sc.view_settings.view_transform = 'AgX'; sc.view_settings.look = 'AgX - Medium High Contrast'
    sc.render.image_settings.file_format = 'JPEG'; sc.render.image_settings.quality = 90
    try:
        sc.use_nodes = True; nt = sc.node_tree
        for n in list(nt.nodes): nt.nodes.remove(n)
        rl = nt.nodes.new('CompositorNodeRLayers'); gl = nt.nodes.new('CompositorNodeGlare'); co = nt.nodes.new('CompositorNodeComposite')
        gl.glare_type = 'FOG_GLOW'; gl.quality = 'HIGH'
        try: gl.threshold = 1.2; gl.size = 7
        except Exception: pass
        nt.links.new(rl.outputs['Image'], gl.inputs['Image']); nt.links.new(gl.outputs['Image'], co.inputs['Image'])
    except Exception as e: print('compositor', e)
    sc.render.filepath = path; bpy.ops.render.render(write_still=True)
