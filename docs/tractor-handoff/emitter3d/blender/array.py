# F: ARRAY. A turret on a ring, a dish on a trunnion, and one hex cell drawn many times over the dish.
import sys; sys.path.insert(0, '/home/user/blender')
from bk import *
import math
def build():
    M = dict(white=mat('white paint', srgb('#cdd2d9'), 0, 0.35, coat=0.5), gra=mat('graphite', srgb('#2b3037'), 0, 0.45, coat=0.2), steel=mat('satin steel', srgb('#9aa2ac'), 1, 0.3),
             dark=mat('dark steel', srgb('#2c3138'), 1, 0.35), chrome=mat('chrome', srgb('#d8dde3'), 1, 0.05), yel=mat('safety paint', srgb('#e0a400'), 0, 0.4),
             cell=mat('cell light', (0.02, 0.05, 0.08), 0, 0.25, emit=(0.32, 0.7, 1.0), strength=4), amb=mat('status light', (0.05, 0.03, 0.01), 0, 0.4, emit=(1.0, 0.6, 0.2), strength=4))
    b = [box('housing', (1, 1, 1), (0, 0, -0.5), m=M['gra'], bevel=0.01), box('plate', (0.9, 0.9, 0.05), (0, 0, 0.025), m=M['gra'], bevel=0.012), ring('track', 0.33, 0.27, 0.03, (0, 0, 0.06), m=M['steel'], bevel=0.005)]
    for i in range(24):
        a = i/24*2*math.pi; b.append(box('tooth%d' % i, (0.025, 0.012, 0.012), (math.cos(a)*0.335, math.sin(a)*0.335, 0.06), (0, 0, a), M['dark'], 0.002))
    for g in (-1, 1):
        b.append(box('rail%d' % g, (0.14, 0.05, 0.02), (g*0.4, 0, 0.06), m=M['dark'], bevel=0.004))
        for k in range(4): b.append(box('vent%d%d' % (g, k), (0.008, 0.12, 0.012), (g*0.44, 0, 0.012+0.0), (0, 0, 0), M['dark'], 0.002) if k == 0 else box('v%d%d' % (g, k), (0.12, 0.008, 0.01), (0, g*0.44, 0.012+k*0.009), m=M['dark'], bevel=0.002))
    body = join(b, 'F_body')
    # the turret: origin at the centre of its base; the trunnion sits 0.12 above it
    tu = [cyl('mast', 0.07, 0.16, (0, 0, 0.2), m=M['steel'], bevel=0.006), box('drum', (0.34, 0.26, 0.12), (0, 0, 0.06), m=M['white'], bevel=0.02), box('panel', (0.26, 0.18, 0.012), (0, 0, 0.122), m=M['gra'], bevel=0.004),
          box('side1', (0.012, 0.18, 0.07), (0.171, 0, 0.06), m=M['gra'], bevel=0.003), box('side2', (0.012, 0.18, 0.07), (-0.171, 0, 0.06), m=M['gra'], bevel=0.003)]
    for g in (-1, 1):
        tu += [box('yoke%d' % g, (0.04, 0.1, 0.3), (g*0.2, 0, 0.17), m=M['white'], bevel=0.012), cyl('pin%d' % g, 0.032, 0.06, (g*0.2, 0, 0.28), (0, math.radians(90), 0), 24, M['chrome'], 0.004),
               box('lamp%d' % g, (0.012, 0.03, 0.03), (g*0.222, 0.03, 0.06), m=M['amb'], bevel=0)]
    turret = join(tu, 'F_turret')
    # the dish: origin on the trunnion axis, its face looking along +Z; a hex back frame, a rim and a back truss
    hexr = 0.24; dk = [cyl('back', hexr, 0.02, (0, 0, -0.03), (0, 0, math.radians(30)), 6, M['dark'], 0.006), cyl('backplate', hexr*0.92, 0.012, (0, 0, -0.045), (0, 0, math.radians(30)), 6, M['white'], 0.004)]
    for i in range(6):
        a = i/6*2*math.pi; p = Vector((math.cos(a), math.sin(a), 0))*hexr*0.866
        dk.append(box('rim%d' % i, (0.022, hexr*1.02, 0.04), (p.x, p.y, -0.012), (0, 0, a), M['white'], 0.007))
        dk.append(box('rimlight%d' % i, (0.004, hexr*0.7, 0.006), (p.x*1.03, p.y*1.03, 0.006), (0, 0, a), M['cell'], 0))
    dk += [box('truss1', (0.06, 0.05, 0.34), (0, 0, -0.07), (math.radians(90), 0, 0), M['steel'], 0.006), box('truss2', (0.34, 0.05, 0.05), (0, 0, -0.07), m=M['steel'], bevel=0.006),
           cyl('hub', 0.05, 0.05, (0, 0, -0.07), m=M['dark'], bevel=0.006), box('axle', (0.36, 0.04, 0.04), (0, 0, 0), m=M['dark'], bevel=0.008)]
    dish = join(dk, 'F_dish')
    cell = join([cyl('cell', 0.046, 0.03, (0, 0, 0), (0, 0, math.radians(30)), 6, M['dark'], 0.004), cyl('cap', 0.036, 0.006, (0, 0, 0.016), (0, 0, math.radians(30)), 6, M['cell'], 0),
                 ring('lip', 0.045, 0.038, 0.008, (0, 0, 0.016), (0, 0, math.radians(30)), 6, M['steel'], 0.002)], 'F_cell')
    lock = join([box('lock', (0.08, 0.06, 0.04), (0, 0, 0.02), m=M['yel'], bevel=0.008), box('stripe', (0.08, 0.062, 0.008), (0, 0, 0.03), m=M['dark'], bevel=0.002)], 'F_lock')
    return body, turret, dish, cell, lock, M
TD = Vector((0.18, -0.3, 1)).normalized()
HEX = []
for q in range(-3, 4):
    for r in range(-3, 4):
        s_ = -q-r; ring_ = max(abs(q), abs(r), abs(s_)); u = 0.088*(q+r*0.5); v = 0.088*r*0.866
        wing = abs(u) > 0.21 and ring_ <= 3 and abs(v) < 0.2
        if ring_ <= 2 or wing: HEX.append((u, v, 0 if ring_ <= 2 else (1 if u > 0 else -1)))
if __name__ == '__main__':
    out = sys.argv[sys.argv.index('--')+1]; reset(); body, turret, dish, cell, lock, M = build()
    for o in (turret, dish, cell, lock): o.matrix_world = Matrix.Identity(4)
    export(out+'/array.glb', [body, turret, dish, cell, lock])
    # pose for the render: risen, flipped up and aimed at the target
    yaw = math.atan2(TD.x, -TD.y) if False else math.atan2(TD.x, TD.y); 
    Rz = Matrix.Rotation(math.atan2(-TD.x, TD.y)*0+math.atan2(TD.x, -TD.y)*0, 4, 'Z')
    turret.matrix_world = Matrix.Translation((0, 0, 0.06)); tilt = math.acos(TD.z); fwd = Vector((TD.x, TD.y, 0)).normalized(); ax = Vector((0, 0, 1)).cross(fwd).normalized()
    yawang = math.atan2(-fwd.x, fwd.y); turret.matrix_world = Matrix.Translation((0, 0, 0.06)) @ Matrix.Rotation(yawang, 4, 'Z')
    P = Vector((0, 0, 0.34)); nd = TD; du = Matrix.Rotation(yawang, 3, 'Z') @ Vector((1, 0, 0)); dv = nd.cross(du).normalized(); du = dv.cross(nd)
    R = Matrix((du, dv, nd)).transposed().to_4x4(); dish.matrix_world = Matrix.Translation(P) @ R
    for i, (u, v, w) in enumerate(HEX):
        c = cell.copy(); c.data = cell.data; link(c); p = P+du*u+dv*v+nd*(0.03-(u*u+v*v)*0.35); c.matrix_world = Matrix.Translation(p) @ R
    cell.hide_render = True
    for g in (-1, 1):
        l = lock.copy(); l.data = lock.data; link(l); l.matrix_world = Matrix.Translation((g*0.47, 0, 0.05))
    lock.hide_render = True
    F = P+nd*0.36
    rays = mat('ray', (0, 0, 0), 0, 1, emit=(0.32, 0.7, 1.0), strength=2)
    for i, (u, v, w) in enumerate(HEX[::2]):
        p = P+du*u+dv*v+nd*0.03; d = F-p; o = cyl('ray', 0.0012, d.length, (p+F)/2, m=rays, bevel=0, verts=5); o.rotation_euler = d.to_track_quat('Z', 'Y').to_euler(); o.visible_shadow = False
    stage((1.55, -1.95, 0.75), (0, 0, 0.3), 45, beam=(F, F+TD*6))
    render(out+'/array_hero.jpg', 1600, 900, int(sys.argv[-1]) if sys.argv[-1].isdigit() else 64)
