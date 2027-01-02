"""Hard-surface pieces. FILM gives round, finely bevelled meshes; GAME builds the same part, same pivot, far lighter."""
import math

import bmesh
import bpy
from mathutils import Matrix, Vector

FILM, GAME = {'sides': 48, 'segments': 3}, {'sides': 14, 'segments': 1}


class Build:
    def __init__(self, palette, detail=FILM):
        self.bm, self.palette, self.detail, self.slots = bmesh.new(), palette, detail, []

    def _slot(self, paint):
        if paint not in self.slots:
            self.slots.append(paint)
        return self.slots.index(paint)

    def _add(self, piece, paint, bevel, place):
        if bevel:
            edges = [e for e in piece.edges if len(e.link_faces) == 2 and e.calc_face_angle(0) > 0.6]
            bmesh.ops.bevel(piece, geom=edges, offset=bevel, offset_type='OFFSET', affect='EDGES', profile=0.5,
                            segments=self.detail['segments'], clamp_overlap=True)
        piece.transform(place)
        slot = self._slot(paint)
        for face in piece.faces:
            face.material_index, face.smooth = slot, True
        scratch = bpy.data.meshes.new('piece')
        piece.to_mesh(scratch)
        piece.free()
        self.bm.from_mesh(scratch)
        bpy.data.meshes.remove(scratch)
        return self

    def box(self, centre, size, paint, bevel=0.05, turn=None):
        piece = bmesh.new()
        bmesh.ops.create_cube(piece, size=1, matrix=Matrix.Diagonal((*size, 1)))
        return self._add(piece, paint, bevel, Matrix.Translation(centre) @ (turn or Matrix.Identity(4)))

    def rod(self, a, b, radius, paint, end=None, bevel=0.03, sides=None):
        """A cylinder, or a cone when `end` is given, from point to point."""
        a, b = Vector(a), Vector(b)
        piece = bmesh.new()
        bmesh.ops.create_cone(piece, cap_ends=True, radius1=radius, radius2=radius if end is None else end,
                              segments=sides or self.detail['sides'], depth=(b - a).length)
        place = Matrix.Translation((a + b) / 2) @ (b - a).to_track_quat('Z', 'Y').to_matrix().to_4x4()
        return self._add(piece, paint, bevel, place)

    def slab(self, outline, low, high, paint, bevel=0.05, holes=()):
        """An (x, z) outline given thickness from y=low to y=high. Round `holes` are (x, z, radius)."""
        piece = bmesh.new()
        rings = [[piece.verts.new((x, low, z)) for x, z in outline]]
        for x, z, radius in holes:
            count = max(10, self.detail['sides'] // 2)
            rings.append([piece.verts.new((x + radius * math.cos(i * math.tau / count), low,
                                           z + radius * math.sin(i * math.tau / count))) for i in range(count)])
        edges = [piece.edges.new((r[i], r[(i + 1) % len(r)])) for r in rings for i in range(len(r))]
        bmesh.ops.triangle_fill(piece, use_beauty=True, use_dissolve=False, edges=edges)
        bmesh.ops.dissolve_limit(piece, angle_limit=0.01, verts=piece.verts[:], edges=piece.edges[:])
        grown = bmesh.ops.extrude_face_region(piece, geom=piece.faces[:])['geom']
        bmesh.ops.translate(piece, vec=(0, high - low, 0), verts=[v for v in grown if isinstance(v, bmesh.types.BMVert)])
        bmesh.ops.recalc_face_normals(piece, faces=piece.faces[:])
        return self._add(piece, paint, bevel, Matrix.Identity(4))

    def bolts(self, centre, axis, ring, count, radius, paint):
        """A ring of bolt heads facing along `axis`. The game version leaves them out."""
        if self.detail is GAME:
            return self
        centre, axis = Vector(centre), Vector(axis).normalized()
        side = axis.orthogonal().normalized()
        for i in range(count):
            spot = centre + Matrix.Rotation(i * math.tau / count, 3, axis) @ side * ring
            self.rod(spot, spot + axis * radius * 0.9, radius, paint, bevel=radius * 0.15, sides=6)
        return self

    def finish(self, name, parent=None, location=(0, 0, 0)):
        mesh = bpy.data.meshes.new(name)
        self.bm.to_mesh(mesh)
        self.bm.free()
        for paint in self.slots:
            mesh.materials.append(self.palette[paint])
        mesh.set_sharp_from_angle(angle=math.radians(38))
        thing = bpy.data.objects.new(name, mesh)
        bpy.context.scene.collection.objects.link(thing)
        thing.parent, thing.location, thing.rotation_mode = parent, location, 'QUATERNION'
        return thing
