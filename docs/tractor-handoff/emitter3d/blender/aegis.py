# D: AEGIS. A stepped octagonal plinth, six black chrome blades and a crystal seed. Built Z up, 1 unit = 1 block.
import sys; sys.path.insert(0, '/home/user/blender')
from bk import *
import math
def build():
    M = dict(gra=mat('graphite', srgb('#2a2e35'), 0, 0.42, coat=0.3), steel=mat('satin steel', srgb('#9aa2ac'), 1, 0.3), blk=mat('gloss black', srgb('#0b0d10'), 0, 0.12, coat=1),
             bch=mat('black chrome', srgb('#1b1d22'), 1, 0.14), wch=mat('white chrome', srgb('#e8ecf2'), 1, 0.07), dark=mat('dark steel', srgb('#3a3f47'), 1, 0.4),
             cy=mat('hard light', (0.02, 0.05, 0.08), 0, 0.3, emit=(0.22, 0.62, 1.0), strength=4), warm=mat('seed light', (0.05, 0.05, 0.05), 0, 0.3, emit=(0.7, 0.88, 1.0), strength=10))
    body = []
    body.append(box('housing', (1, 1, 1), (0, 0, -0.5), m=M['gra'], bevel=0.01))
    r8 = math.radians(22.5)
    body.append(cyl('tier1', 0.5, 0.06, (0, 0, 0.03), (0, 0, r8), 8, M['gra'], 0.012))
    body.append(cyl('tier2', 0.385, 0.06, (0, 0, 0.09), (0, 0, r8), 8, M['steel'], 0.01))
    body.append(cyl('tier3', 0.255, 0.045, (0, 0, 0.1425), (0, 0, r8), 8, M['blk'], 0.008))
    body.append(ring('seam1', 0.47, 0.455, 0.006, (0, 0, 0.0615), (0, 0, r8), 8, M['cy'], 0))
    body.append(ring('seam2', 0.37, 0.355, 0.006, (0, 0, 0.1215), (0, 0, r8), 8, M['cy'], 0))
    body.append(ring('socket', 0.12, 0.085, 0.02, (0, 0, 0.17), (0, 0, 0), 48, M['steel'], 0.004))
    body.append(ring('socketglow', 0.08, 0.07, 0.006, (0, 0, 0.167), (0, 0, 0), 48, M['cy'], 0))
    for i in range(8):
        a = i/8*2*math.pi
        for j in (-1, 0, 1):
            t = Vector((math.cos(a), math.sin(a), 0)); tg = Vector((-math.sin(a), math.cos(a), 0)); p = t*0.462 + tg*j*0.05
            body.append(box('vent%d%d' % (i, j), (0.012, 0.035, 0.03), (p.x, p.y, 0.03), (0, 0, a), M['blk'], 0.003))
        p = Vector((math.cos(a+r8), math.sin(a+r8), 0))*0.32
        body.append(cyl('bolt%d' % i, 0.018, 0.012, (p.x, p.y, 0.126), (0, 0, 0), 6, M['dark'], 0.003))
        p = Vector((math.cos(a), math.sin(a), 0))*0.2
        body.append(box('rib%d' % i, (0.05, 0.012, 0.01), (p.x, p.y, 0.168), (0, 0, a), M['steel'], 0.003))
    body = join(body, 'D_body')
    # a blade: length along +Z, width along X, thickness along Y; its origin at its base
    prof = [(-0.05, 0), (0.05, 0), (0.056, 0.06), (0.044, 0.2), (0.031, 0.3), (0.012, 0.44), (-0.012, 0.44), (-0.022, 0.33), (-0.04, 0.24), (-0.052, 0.12)]
    blades = []
    for i in range(6):
        parts = [prism('bl', prof, 0.03, m=M['bch'], bevel=0.006)]
        sp = [(x*0.45, z*0.97) for x, z in prof]; parts.append(prism('spine', sp, 0.044, m=M['blk'], bevel=0.005))
        e = box('edge', (0.008, 0.034, 0.3), (0.046, 0, 0.2), (0, math.radians(-4.5), 0), M['cy'], 0); parts.append(e)
        parts.append(box('tip', (0.02, 0.036, 0.03), (0, 0, 0.425), m=M['cy'], bevel=0))
        parts.append(cyl('collar', 0.035, 0.05, (0, 0, 0.0), (0, 0, 0), 24, M['steel'], 0.006))
        parts.append(box('notch1', (0.02, 0.046, 0.012), (-0.03, 0, 0.16), m=M['dark'], bevel=0.002))
        parts.append(box('notch2', (0.016, 0.046, 0.012), (-0.022, 0, 0.27), m=M['dark'], bevel=0.002))
        blades.append(join(parts, 'D_blade_%d' % i))
    # the seed: an exploded octahedron of white chrome facets round a core of light
    sp = [octa('core', 0.05, m=M['warm'], bevel=0.002)]
    P = [(1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1.35), (0, 0, -1.35)]
    for a, b in ((0, 2), (2, 1), (1, 3), (3, 0)):
        for c in (4, 5):
            v = [Vector(P[a])*0.072, Vector(P[b])*0.072, Vector(P[c])*0.072]; ce = (v[0]+v[1]+v[2])/3; n = (v[1]-v[0]).cross(v[2]-v[0]).normalized()
            if n.dot(ce) < 0: n = -n
            bm = bmesh.new(); vv = [bm.verts.new(ce+(x-ce)*0.72+n*0.014) for x in v]; f = bm.faces.new(vv)
            r = bmesh.ops.extrude_face_region(bm, geom=[f]); bmesh.ops.translate(bm, vec=-n*0.014, verts=[e for e in r['geom'] if isinstance(e, bmesh.types.BMVert)]); bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
            sp.append(finish(mesh_from_bm('facet', bm), M['wch'], 0.003, 2, 20))
    sp.append(cyl('capT', 0.014, 0.04, (0, 0, 0.11), m=M['wch'], bevel=0.003)); sp.append(cyl('capB', 0.014, 0.04, (0, 0, -0.11), m=M['wch'], bevel=0.003))
    seed = join(sp, 'D_seed')
    return body, blades, seed, M
TD = Vector((0.18, -0.3, 1)).normalized()
def pose(blades, seed, form=1.0, lift=1.0, seedk=1.0, spin=0.3):
    C0 = Vector((0, 0, 0.2)); AX = Vector((0, 0, 1)).lerp(TD, form).normalized()
    x1 = AX.cross(Vector((0, 1, 0)) if abs(AX.z) > .95 else Vector((0, 0, 1))).normalized(); y1 = AX.cross(x1)
    for i, b in enumerate(blades):
        a = i/6*2*math.pi+spin*form; ra = x1*math.cos(a)+y1*math.sin(a); rr = Vector((math.cos(i/6*2*math.pi), math.sin(i/6*2*math.pi), 0))
        b0 = rr*0.1+Vector((0, 0, 0.07)); b1 = C0+AX*0.06+ra*0.2; d1 = (AX+ra*0.42).normalized()
        base = b0.lerp(b1, lift)+Vector((0, 0, math.sin(lift*math.pi)*0.12)); d = rr.lerp(d1, form).normalized()
        tg = (AX if form > .5 else Vector((0, 0, 1))).cross(d).normalized(); y = d.cross(tg)
        R = Matrix((tg, y, d)).transposed().to_4x4(); b.matrix_world = Matrix.Translation(base) @ R
    seed.matrix_world = Matrix.Translation(C0+AX*(0.02+0.3*seedk)) @ Matrix.Rotation(0.6, 4, 'Z')
    return C0, AX, x1, y1
if __name__ == '__main__':
    out = sys.argv[sys.argv.index('--')+1] if '--' in sys.argv else '/home/user/blender/out'
    reset(); body, blades, seed, M = build()
    # the 3D model for the page: the body where it sits, each moving part at the origin with its pivot there
    for o in blades+[seed]: o.matrix_world = Matrix.Identity(4)
    export(out+'/aegis.glb', [body]+blades+[seed])
    # the renders: formed and firing, then closed at rest
    C0, AX, x1, y1 = pose(blades, seed)
    Cn = C0+AX*0.44
    web = []
    for i in range(12):
        a = i/12*2*math.pi; d = x1*math.cos(a)+y1*math.sin(a); s = cyl('spoke', 0.0012, 0.36, Cn+d*0.18, m=M['cy'], bevel=0, verts=6); s.rotation_euler = d.to_track_quat('Z', 'Y').to_euler(); web.append(s)
    for r in (0.12, 0.24, 0.35):
        o = ring('wr', r+0.0012, r-0.0012, 0.002, Cn, m=M['cy'], bevel=0, verts=64); o.rotation_euler = AX.to_track_quat('Z', 'Y').to_euler()
    stage((1.7, -2.05, 0.95), (0, 0, 0.33), 45, beam=(Cn, Cn+TD*6))
    render(out+'/aegis_hero.jpg', 1600, 900, int(sys.argv[-1]) if sys.argv[-1].isdigit() else 64)
