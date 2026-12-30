# E: GRAVITON. A heavy foundation, four clamp arms (upper arm, forearm, projector) and a black mirror mass with an accretion ring.
import sys; sys.path.insert(0, '/home/user/blender')
from bk import *
import math
L1, L2 = 0.21, 0.2
def tube_curve(name, pts, r, m):
    cu = bpy.data.curves.new(name, 'CURVE'); cu.dimensions = '3D'; cu.bevel_depth = r; cu.bevel_resolution = 3
    sp = cu.splines.new('BEZIER'); sp.bezier_points.add(len(pts)-1)
    for bp, p in zip(sp.bezier_points, pts): bp.co = p; bp.handle_left_type = bp.handle_right_type = 'AUTO'
    o = link(bpy.data.objects.new(name+'_c', cu)); dg = bpy.context.evaluated_depsgraph_get(); me = bpy.data.meshes.new_from_object(o.evaluated_get(dg))
    bpy.data.objects.remove(o); mo = link(bpy.data.objects.new(name, me)); mo.data.materials.append(m)
    for p in mo.data.polygons: p.use_smooth = True
    return mo
def build():
    M = dict(navy=mat('navy paint', srgb('#253041'), 0, 0.42, coat=0.4), steel=mat('satin steel', srgb('#9aa2ac'), 1, 0.3), chrome=mat('chrome', srgb('#d8dde3'), 1, 0.05),
             dark=mat('dark steel', srgb('#30353d'), 1, 0.38), rub=mat('hose rubber', srgb('#111317'), 0, 0.6), mass=mat('black mirror', srgb('#030304'), 1, 0.02),
             amb=mat('warning light', (0.05, 0.03, 0.01), 0, 0.4, emit=(1.0, 0.55, 0.12), strength=4), fld=mat('field light', (0.02, 0.04, 0.08), 0, 0.3, emit=(0.3, 0.62, 1.0), strength=5),
             hot=mat('disk light', (0.05, 0.05, 0.05), 0, 0.3, emit=(1.0, 0.85, 0.6), strength=8))
    b = [box('housing', (1, 1, 1), (0, 0, -0.5), m=M['navy'], bevel=0.01), box('plate', (0.96, 0.96, 0.07), (0, 0, 0.035), m=M['navy'], bevel=0.014),
         box('inner', (0.6, 0.6, 0.014), (0, 0, 0.077), (0, 0, math.radians(45)), M['dark'], 0.004),
         ring('cradle', 0.2, 0.13, 0.045, (0, 0, 0.1), m=M['steel'], bevel=0.006), ring('cradleglow', 0.128, 0.118, 0.01, (0, 0, 0.12), m=M['fld'], bevel=0)]
    for i in range(12):
        a = i/12*2*math.pi; p = Vector((math.cos(a), math.sin(a), 0))*0.165
        b.append(box('cb%d' % i, (0.05, 0.03, 0.03), (p.x, p.y, 0.13), (0, 0, a), M['dark'], 0.004))
    for i, (x, y) in enumerate(((1, 1), (1, -1), (-1, 1), (-1, -1))):
        P = Vector((x*0.39, y*0.39, 0))
        b.append(box('ped%d' % i, (0.17, 0.17, 0.16), (P.x, P.y, 0.12), m=M['navy'], bevel=0.012)); b.append(box('pedcap%d' % i, (0.13, 0.13, 0.016), (P.x, P.y, 0.205), m=M['steel'], bevel=0.004))
        for j in (-1, 1):
            b.append(box('chev%d%d' % (i, j), (0.004, 0.022, 0.1), (P.x+x*0.0855, P.y+j*0.035, 0.12), (math.radians(25*j*y), 0, 0), M['amb'], 0))
            b.append(box('chevy%d%d' % (i, j), (0.022, 0.004, 0.1), (P.x+j*0.035, P.y+y*0.0855, 0.12), (0, math.radians(25*j*x), 0), M['amb'], 0))
        for k in range(3): b.append(box('grill%d%d' % (i, k), (0.1, 0.008, 0.012), (P.x, P.y-y*0.0855, 0.08+k*0.025), m=M['dark'], bevel=0.002))
        h = tube_curve('hose%d' % i, [(P.x*0.82, P.y*0.82, 0.08), (P.x*0.6, P.y*0.6, 0.1), (P.x*0.42, P.y*0.42, 0.095)], 0.012, M['rub']); b.append(h)
    body = join(b, 'E_body')
    def knuckle(name, z, w=0.075):
        return cyl(name, 0.034, w, (0, 0, z), (0, math.radians(90), 0), 24, M['dark'], 0.006)
    up = join([box('core', (0.058, 0.064, L1), (0, 0, L1/2), m=M['navy'], bevel=0.01), box('plateL', (0.07, 0.012, L1*0.7), (0, 0.036, L1/2), m=M['steel'], bevel=0.004),
               box('plateR', (0.07, 0.012, L1*0.7), (0, -0.036, L1/2), m=M['steel'], bevel=0.004), knuckle('k0', 0), knuckle('k1', L1, 0.07),
               cyl('rod', 0.008, L1*0.55, (0.04, 0, L1*0.62), m=M['chrome'], bevel=0.002), cyl('sleeve', 0.014, L1*0.4, (0.04, 0, L1*0.28), m=M['dark'], bevel=0.003)], 'E_upper')
    fo = join([box('core', (0.05, 0.056, L2), (0, 0, L2/2), m=M['navy'], bevel=0.01), ring('coil', 0.045, 0.034, 0.03, (0, 0, 0.05), m=M['fld'], bevel=0.003),
               ring('coilB', 0.047, 0.03, 0.008, (0, 0, 0.03), m=M['steel'], bevel=0.002), ring('coilC', 0.047, 0.03, 0.008, (0, 0, 0.07), m=M['steel'], bevel=0.002),
               box('spine', (0.016, 0.062, L2*0.6), (-0.028, 0, L2*0.6), m=M['dark'], bevel=0.004)], 'E_fore')
    tp = join([box('head', (0.075, 0.075, 0.06), (0, 0, 0.03), m=M['dark'], bevel=0.01), cyl('lens', 0.026, 0.012, (0, 0, 0.064), m=M['fld'], bevel=0.003),
               ring('lensring', 0.034, 0.025, 0.014, (0, 0, 0.064), m=M['chrome'], bevel=0.003)] +
              [box('fin%d' % k, (0.008, 0.05, 0.05), (math.cos(k*math.pi/2)*0.042, math.sin(k*math.pi/2)*0.042, 0.03), (0, 0, k*math.pi/2), M['steel'], 0.003) for k in range(4)], 'E_tip')
    bpy.ops.mesh.primitive_uv_sphere_add(segments=48, ring_count=24, radius=0.058); core = bpy.context.object; core.name = 'E_core'; finish(core, M['mass'])
    dk = [box('seg%d' % i, (0.012, 0.045, 0.008), (math.cos(i/22*2*math.pi)*0.17, math.sin(i/22*2*math.pi)*0.17, 0), (0, 0, i/22*2*math.pi), M['hot'], 0) for i in range(22) if i % 3 != 2]
    disk = join(dk, 'E_disk')
    return body, up, fo, tp, core, disk, M
TD = Vector((0.18, -0.3, 1)).normalized()
def ik(H, T, out):
    d = T-H; dl = min(d.length, L1+L2-1e-4); u = d.normalized(); a = (L1*L1+dl*dl-L2*L2)/(2*dl); h = math.sqrt(max(L1*L1-a*a, 0)); n = (out-u*out.dot(u)).normalized(); return H+u*a+n*h
def orient(o, p, d, side=Vector((0, 0, 1))):
    z = d.normalized(); x = side.cross(z); x = x.normalized() if x.length > 1e-4 else Vector((1, 0, 0)); y = z.cross(x); o.matrix_world = Matrix.Translation(p) @ Matrix((x, y, z)).transposed().to_4x4()
def pose(parts, arm=1.0, core=1.0):
    up, fo, tp = parts; Cg = Vector((0, 0, 0.34+0.1*core)); arms = []
    for i, (x, y) in enumerate(((1, 1), (1, -1), (-1, 1), (-1, -1))):
        H = Vector((x*0.39, y*0.39, 0.22)); out = Vector((x, y, 0)).normalized(); T0 = Vector((x*0.07, y*0.07, 0.34)); T1 = Cg+Vector((x, y, 0.45)).normalized()*0.4
        T = T0.lerp(T1, arm); E = ik(H, T, out+Vector((0, 0, 1)))
        a = up.copy(); a.data = up.data; link(a); orient(a, H, E-H); f = fo.copy(); f.data = fo.data; link(f); orient(f, E, T-E); t = tp.copy(); t.data = tp.data; link(t); orient(t, T, Cg-T); arms += [a, f, t]
    return Cg, arms
if __name__ == '__main__':
    out = sys.argv[sys.argv.index('--')+1]; reset(); body, up, fo, tp, core, disk, M = build()
    for o in (up, fo, tp, core, disk): o.matrix_world = Matrix.Identity(4)
    export(out+'/graviton.glb', [body, up, fo, tp, core, disk])
    Cg, arms = pose((up, fo, tp))
    for o in (up, fo, tp): o.hide_render = True
    core.location = Cg; disk.location = Cg; disk.rotation_euler = (0.35, 0.1, 0)
    fl = mat('bubble', (0, 0, 0), 0, 1, emit=(0.3, 0.6, 1.0), strength=1.2); fl.blend_method = 'BLEND' if hasattr(fl, 'blend_method') else None
    bpy.ops.mesh.primitive_uv_sphere_add(segments=64, ring_count=32, radius=0.3, location=Cg); bub = bpy.context.object; bub.name = 'bubble'
    m2 = bpy.data.materials.new('field'); m2.use_nodes = True; nt = m2.node_tree; nt.nodes.clear(); o_ = nt.nodes.new('ShaderNodeOutputMaterial'); fr = nt.nodes.new('ShaderNodeLayerWeight'); fr.inputs[0].default_value = 0.25
    em = nt.nodes.new('ShaderNodeEmission'); em.inputs[0].default_value = (0.3, 0.62, 1, 1); tr = nt.nodes.new('ShaderNodeBsdfTransparent'); mx = nt.nodes.new('ShaderNodeMixShader')
    ramp = nt.nodes.new('ShaderNodeMath'); ramp.operation = 'POWER'; ramp.inputs[1].default_value = 2.5; nt.links.new(fr.outputs['Facing'], ramp.inputs[0]); sc_ = nt.nodes.new('ShaderNodeMath'); sc_.operation = 'MULTIPLY'; sc_.inputs[1].default_value = 6
    nt.links.new(ramp.outputs[0], sc_.inputs[0]); nt.links.new(sc_.outputs[0], em.inputs['Strength']); nt.links.new(fr.outputs['Facing'], mx.inputs[0]); nt.links.new(tr.outputs[0], mx.inputs[1]); nt.links.new(em.outputs[0], mx.inputs[2]); nt.links.new(mx.outputs[0], o_.inputs[0])
    bub.data.materials.append(m2); [setattr(p, 'use_smooth', True) for p in bub.data.polygons]; bub.visible_shadow = False
    stage((1.75, -2.1, 1.0), (0, 0, 0.32), 45, beam=(Cg+TD*0.3, Cg+TD*6))
    render(out+'/graviton_hero.jpg', 1600, 900, int(sys.argv[-1]) if sys.argv[-1].isdigit() else 64)
