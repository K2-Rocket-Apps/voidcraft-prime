"""Blender --background --factory-startup --python scripts/blender/phaser_refit.py
Four articulated assemblies per existing phaser. Model units are sixteenths of a block, muzzle along -Z.
The shared coating atlas uses angle-weighted color ramps and a brushed grain along the extrusion.
"""
import math
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import bpy
import build_phasers as b

# Dark anodized receivers, champagne-metal edges, porcelain upper plates, indigo coated optics.
COLORS = dict(armor="344657", basalt="141c29", steel="8295a6", brass="d8974b", porcelain="dbded9",
              slot="070d14", lens="125373", mark="f8b24c", light="ffffff", glass="c7f4ff",
              mirror="bfd6e7", edge="5a7081")
for name, color in COLORS.items():
    b.MATERIALS[name] = (tuple(int(color[i:i+2], 16)/255 for i in (0, 2, 4)), name in ("light", "glass"), 0)


def coating():
    image = bpy.data.images.new("Phaser finishes", width=128, height=len(COLORS)*64, alpha=False)
    pixels = []
    for name in COLORS:
        rgb, glow, _ = b.MATERIALS[name]
        for y in range(64):
            grain = .023*math.sin(y*2.76) + .018*math.sin(y*1.58)
            for x in range(128):
                value = 1 if glow else .52 + .89*x/127 + grain + .012*math.sin(x*51+y*13)
                pixels.extend([min(1, c*value) for c in rgb]+[1])
    image.pixels.foreach_set(pixels)
    image.filepath_raw = str(b.ASSETS/"textures/phaser/field_kit.png")
    image.file_format = 'PNG'
    image.save()


def export(weapon, group):
    b.apply_all()
    for ob in b.PARTS:
        mesh = ob.data
        uv = mesh.uv_layers.new()
        row = list(COLORS).index(mesh.materials[0].name)
        for face in mesh.polygons:
            n = face.normal
            # Edge glints, directional finish and ambient shadow under the receiver.
            shine = .42 + .19*n.y + .08*n.z + .34*abs(n.x*n.y*2) + .18*abs(n.x*n.z*2)
            for i in face.loop_indices:
                v = mesh.vertices[mesh.loops[i].vertex_index].co
                uv.data[i].uv = (min(.98, shine+.05*math.sin(v.z*2.5)), (row+.5+.38*math.sin(v.y*2))/len(COLORS))
    ob = b.join(group)
    levels = [b.level(ob, 1), b.level(ob, .34)]
    b.write_vmesh(b.ASSETS/"models/mesh"/(weapon+"_"+group+".vmesh"), levels)
    print(weapon, group, [len(l[1])+len(l[2]) for l in levels])
    b.PARTS.clear()


def box(a, end, mat, bevel=.035):
    ob = b.cuboid(a, end, mat)
    return b.bevel(ob, bevel, 1) if bevel else ob


def panel(points, x, width, mat, bevel=.04):
    return b.bevel(b.profile(points, x, x+width, mat), bevel, 1)


def ring(y, z, inner, outer, length, mat, n=24, span=360, start=0):
    # Hollow turned collar. Partial arcs leave clear apertures between the moving jaws.
    bm = b.bmesh.new()
    rings = []
    for i in range(n + (span != 360)):
        a = math.radians(start + span*i/n)
        rings.append([bm.verts.new((8+r*math.cos(a), y+r*math.sin(a), depth))
                      for r, depth in [(outer,z), (outer,z+length), (inner,z+length), (inner,z)]])
    for i in range(n):
        a, c = rings[i], rings[(i+1)%len(rings)]
        for j in range(4):
            bm.faces.new([a[j-1], a[j], c[j], c[j-1]])
    if span != 360:
        bm.faces.new(rings[0])
        bm.faces.new(rings[-1])
    b.bmesh.ops.recalc_face_normals(bm, faces=bm.faces[:])
    ob = b._link(bm, "collar", mat)
    ob.data.shade_flat()
    return ob


def stencil(text, x, y, z, size):
    # Raised ceramic lettering facing the near side. Text is converted only in this export.
    font = bpy.data.curves.new('engraving', 'FONT')
    font.body, font.size, font.resolution_u = text, size, 2
    ob = bpy.data.objects.new('plate_id', font)
    bpy.context.collection.objects.link(ob)
    ob.rotation_euler.y = -math.pi/2
    ob.location = (x,y,z)
    bpy.context.view_layer.objects.active = ob
    ob.select_set(True)
    bpy.ops.object.convert(target='MESH')
    ob = bpy.context.object
    ob.data.transform(ob.matrix_world)
    ob.matrix_world = b.Matrix.Identity(4)
    ob.data.materials.append(bpy.data.materials['porcelain'])
    b.PARTS.append(ob)


def housing(rifle):
    x, tail = (6.7, 14.25) if rifle else (6.85, 12.15)
    for left in (True, False):
        def plate(points, d, w, mat, bevel=.04):
            return panel(points, x-d-w if left else 16-x+d, w, mat, bevel)
        # Recessed serial boss with a stepped perimeter and tactile diagonals.
        plate([(9.24,8.44),(9.24,9.65),(10,10.35),(tail-.64,10.35),(tail,9.62),
               (tail,8.82),(tail-.4,8.44)], -.16,.39,"basalt",.075)
        plate([(9.48,8.56),(9.48,9.57),(10.13,10.21),(tail-.74,10.21),
               (tail-.16,9.56),(tail-.16,9.0),(tail-.52,8.56)], .21,.12,"armor")
        plate([(9.6,8.72),(9.6,9.3),(tail-.8,9.3),(tail-1.24,8.72)], .33,.035,"slot",.01)
        for j in range(3):
            z = tail-.43-j*.29
            plate([(z,9.25),(z-.15,9.25),(z-.58,9.94),(z-.43,9.94)], .327,.055,
                  "mark" if j==0 else "steel", .011)
        for z,y in [(9.86,9.59),(tail-.57,9.07),(4.44,9.69)]:
            at = x-.34 if left else 16-x+.34
            for r,d,mat in [(.116,.052,"steel"),(.065,.061,"slot")]:
                b.cylinder((y,z),r,at-d,at+d,mat,8,axis="x")
        plate([(4,8.48),(4.36,8.28),(9.3,8.28),(9.3,9.63),(4.32,9.63),(4,9.22)],-.23,.30,"slot")
        plate([(4.06,9.66),(4.67,10.38),(8.75,10.38),(9.43,9.66)],-.22,.49,"armor")
        plate([(4.52,9.81),(4.74,10.14),(7.36,10.14),(7.62,9.81)],.27,.04,"brass",.01)
        plate([(4.45,8.21),(4.84,8.43),(9.12,8.43),(9.3,8.21)],-.1,.37,"steel",.02)
        # Captive linear guide on the top edge.
        X = x+.24 if left else 16-x-.24
        box((X-.13,10.32,5.3),(X+.13,10.77,11.07),"basalt")
        box((X-.07,10.755,6.12),(X+.07,10.79,10.96),"light",0)
    stencil("R / 07" if rifle else "P / 3",x-.38,8.84,9.76,.49 if rifle else .35)
    if rifle:
        # Laminated cheek rest, sliding butt latch and illuminated power bus.
        for x in (6.94,8.82):
            panel([(14.49,9.12),(14.49,9.86),(15.39,10.32),(20.91,10.1),
                   (21.36,9.68),(21.11,9.15)],x,.24,"armor",.068)
            panel([(14.79,9.33),(15.35,9.93),(19.77,9.84),(20.22,9.28)],x-.03,.30,"basalt",.048)
            box((x-.04,9.46,15.27),(x+.28,9.58,18.93),"light",.024)
            for j in range(5):
                z = 16+j*.57
                panel([(z,9.28),(z-.25,9.93),(z-.12,9.93),(z+.13,9.28)],
                      x-.068,.38,"brass" if j==0 else "steel",.018)
            for j in range(4):
                z = 16.35+.86*j
                box((x+.01,10.12,z),(x+.26,10.55,z+.49),"basalt",.064)
            box((x-.03,9.04,20.52),(x+.33,10.56,20.89),"brass",.06)
        # Deep stepped ocular and iris with an etched illuminated aiming chevron.
        for z,inner,outer,depth,mat in [(11.04,.84,1.04,1.35,"armor"),(11.76,1.03,1.1,.27,"brass"),
                                        (12.26,.73,1.11,.24,"basalt"),(12.47,.72,1.045,.055,"steel"),
                                        (12.49,.65,.94,.07,"slot"),(12.56,.62,.65,.025,"glass")]:
            ring(12.1,z,inner,outer,depth,mat,32)
        for i in range(16):
            ring(12.1,12.55,.82,.92,.04,"mirror" if i%4==0 else "edge",2,7,i*22.5)
        for i in range(8):
            ring(12.1,12.59,.71,.82,.025,"light",3,12,45*i)
        b.cylinder((8,12.1),.61,12.34,12.4,"lens",32)
        for i in (1,-1):
            b.rotate(box((7.98,12.07,12.42),(8.02,12.29,12.45),"light",0),"Z",i*135,(8,12.07,12.42))
        for j in range(3):
            ring(12.1,12.43,.43,.47,.028,"glass",5,34,25+120*j)
        for j in range(10):
            ring(12.1,8.14,.69,.81,1.21,"edge",3,15,36*j)
        for z in (4.12,5.04,7.02,9.65,10.44):
            ring(12.1,z,.69,1.025 if z<5 else .91,.115,"brass" if z==7.02 else "edge")
        for i in range(4):
            # Long slotted heat guard around the shroud.
            angle = i*90+45
            for z,d in [(-6.4,2.08),(-4.22,2.42),(-1.72,3.69)]:
                ob = box((7.56,9.91,z),(8.44,10.24,z+d),"armor",.11)
                b.rotate(ob,"Z",angle,(8,8.85,0))
        ring(8.85,-6.57,1.04,1.44,.31,"steel")
        ring(8.85,-6.73,1.05,1.39,.16,"brass")
        for z in (6.98,8.17,9.36):
            box((7.27,12.27,z),(7.48,12.42,z+.63),"brass",.025)
    else:
        # Cut-corner dorsal sight hood, rear luminous sightposts and open rear socket.
        for j in range(3):
            z = 10.88+j*.37
            box((7.31,10.02,z),(8.69,10.61-.085*j,z+.23),"armor",.06)
        for X in (7.2,8.68):
            box((X,10.53,8.92),(X+.12,12.22,9.94),"armor")
            box((X,10.79,9.95),(X+.12,11.22,9.98),"glass",0)
        box((7.19,12.16,8.93),(8.81,12.34,9.98),"steel",.07)
        for x0 in (7.54,8.22):
            box((x0,11.41,9.54),(x0+.24,11.49,9.56),"light",0)
        box((6.98,7.29,13.54),(9.02,10.23,13.69),"basalt",.07)
        for i in range(5):
            x0 = 7.22+.33*i
            box((x0,9.76,13.68),(x0+.22,9.92,13.72),"light",0)
        for side in (-1,1):
            X = 8+side*.87
            box((X-.055,7.69,13.68),(X+.055,9.62,13.73),"brass",.02)
        ring(8.7,13.66,.42,.79,.13,"steel",16)
        ring(8.7,13.79,.4,.73,.07,"slot",24)
        ring(8.7,13.86,.29,.42,.04,"light",24)


def slide(rifle):
    x = 6.7 if rifle else 6.85
    for left in (True,False):
        X = x-.14 if left else 16-x-.18
        panel([(4.34,10.28),(5.32,10.93),(8.64,10.93),(9.1,10.29)],X,.32,"steel",.06)
        box((X,10.45,5.22),(X+.32,10.91,8.39),"porcelain",.05)
        for j in range(4):
            z = 6.6+j*.37
            box((X-.025,10.48,z),(X+.343,10.96,z+.14),"basalt")
        box((X-.028,10.45,5.28),(X+.35,10.93,5.48),"light",.03)
    if rifle:
        for i in range(4):
            ob = box((7.69,9.96,-8.95),(8.31,10.32,-7.17),"armor",.09)
            b.rotate(ob,"Z",i*90+45,(8,8.85,0))
    else:
        for x in (6.8,8.94):
            box((x,8.52,11.59),(x+.26,10.23,13.32),"steel",.09)
            box((x,9.58,11.85),(x+.26,10.29,12.01),"brass")


def rotor(rifle):
    y,z,r = (8.85,-.92,1.44) if rifle else (8.7,13.88,.495)
    for i in range(6):
        ring(y,z,r,r+.13,.84 if rifle else .072,"brass",4,47,i*60)
        ring(y,z+.025,r+.127,r+.16,.64 if rifle else .062,"light",3,21,i*60+8)
    if rifle:
        for depth in (-1.24,.02):
            ring(y,depth,1.34,1.65,.24,"basalt")



def vents(rifle):
    x = 6.7 if rifle else 6.85
    for X in (x-.33,16-x+.07):
        for i in range(6):
            z = 4.57+.75*i
            panel([(z,9.60),(z+.3,9.60),(z+.71,8.49),(z+.41,8.49)],X,.26,"edge",.042)
            panel([(z+.34,9.55),(z+.53,9.55),(z+.91,8.5),(z+.72,8.5)],X+.035,.19,"light",.02)


for rifle in (False, True):
    b.reset()
    coating()
    for fn in (housing, slide, rotor, vents):
        fn(rifle)
        export("phaser_rifle" if rifle else "phaser_pistol", fn.__name__)
