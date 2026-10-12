import unittest
from fractions import Fraction

from mesh_geometry import GRID, MAX_FACES, MAX_PAIRS, MeshError, validate_mesh
from unittest.mock import patch


def ring(low, high, z):
    return [(low, low, z), (high, low, z), (high, high, z), (low, high, z)]


def wall(a, b, reverse=False):
    faces = [(a+i, a+(i+1)%4, b+(i+1)%4, b+i) for i in range(4)]
    return [tuple(reversed(f)) for f in faces] if reverse else faces


def box(low=0, high=16):
    return ring(low, high, low)+ring(low, high, high), [
        (3, 2, 1, 0), (4, 5, 6, 7), *wall(0, 4)]


def bell():
    vertices = ring(3, 13, 3)+ring(1, 15, 15)+ring(2, 14, 15)+ring(6, 10, 6)
    faces = [(3, 2, 1, 0), *wall(0, 4), *wall(4, 8),
             *wall(8, 12), (12, 13, 14, 15)]
    return vertices, faces


def frame():
    vertices = ring(1, 15, 3)+ring(1, 15, 5)+ring(5, 11, 3)+ring(5, 11, 5)
    return vertices, [*wall(0, 4), *wall(8, 12, True),
                      *wall(4, 12), *wall(0, 8, True)]


def triangulate(faces):
    return [tri for a,b,c,d in faces for tri in ((a,b,c), (a,c,d))]


def budget_box():
    divisions = ((0,4,8,12,16), (0,4,8,12,16), (0,3,6,9,12,16))
    vertices, faces = [], []
    for axis in range(3):
        other = [i for i in range(3) if i != axis]
        for side in (0, 16):
            for low, high in zip(divisions[other[0]], divisions[other[0]][1:]):
                for bottom, top in zip(divisions[other[1]], divisions[other[1]][1:]):
                    poly = []
                    for u, v in ((low,bottom), (high,bottom), (high,top), (low,top)):
                        p = [0,0,0]
                        p[axis], p[other[0]], p[other[1]] = side, u, v
                        poly.append(tuple(p))
                    # x/z ordered remaining axes point positive; y points negative.
                    if (side == 16) == (axis == 1):
                        poly.reverse()
                    start = len(vertices)
                    vertices.extend(poly)
                    faces.append(tuple(range(start, start+4)))
    return vertices, faces


class MeshGeometryTests(unittest.TestCase):
    def reject(self, vertices, faces, budget=112):
        with self.assertRaises(MeshError):
            validate_mesh(vertices, faces, budget)

    def test_box_quantization_and_exact_outward_boundary_culling(self):
        v, f = box()
        result = validate_mesh(v, f, 6)
        self.assertEqual(result.vertices[6], (16*GRID, 16*GRID, 16*GRID))
        self.assertEqual(result.cullfaces, ('north', 'south', 'down', 'east', 'up', 'west'))
        self.assertEqual(validate_mesh(*box(1, 15), 6).cullfaces, (None,)*6)

    def test_real_recessed_tapered_bell_and_through_hole_frame(self):
        for fixture in (bell, frame):
            v, f = fixture()
            self.assertEqual(validate_mesh(v, f, 112).cullfaces, (None,)*len(f))

    def test_uv_seams_weld_coordinates_without_changing_source_indices(self):
        v, f = box()
        seams = [v[i] for face in f for i in face]
        indices = [tuple(range(i, i+4)) for i in range(0, 24, 4)]
        self.assertEqual(len(validate_mesh(seams, indices, 6).vertices), 24)

    def test_triangle_faces_and_exact_grid_fraction(self):
        v, f = box(1/GRID, 15)
        tris = [tri for a,b,c,d in f for tri in ((a,b,c), (a,c,d))]
        self.assertEqual(len(validate_mesh(v, tris, 12).cullfaces), 12)

    def test_missing_edge_same_direction_edge_and_inward_shell(self):
        v, f = box()
        self.reject(v, f[:-1])
        self.reject(v, [tuple(reversed(f[0])), *f[1:]])
        self.reject(v, [tuple(reversed(face)) for face in f])

    def test_duplicate_face_unused_vertex_and_bad_indices(self):
        v, f = box()
        self.reject(v, f+[f[0]])
        self.reject(v+[(1,2,3)], f)
        self.reject(v, [(99,1,2), *f[1:]])
        self.reject(v, [(True,1,2), *f[1:]])

    def test_nonfinite_off_grid_out_of_bounds_and_invalid_budget(self):
        v, f = box()
        for x in (float('nan'), float('inf'), 0.0001, -1, 17, True, '0'):
            self.reject([(x,0,0), *v[1:]], f)
        for budget in (0, -1, 5, True, 1.5):
            self.reject(v, f, budget)

    def test_nonplanar_concave_crossed_and_zero_faces(self):
        v, f = box()
        self.reject([*v[:6], (15,16,15), v[7]], f)
        self.reject(v, [(3,1,2,0), *f[1:]])
        self.reject(v, [(0,0,1), *f[1:]])
        self.reject([*v[:2], (1,1,0), *v[3:]], f)

    def test_disconnected_and_nested_shells(self):
        v, f = box(1, 5)
        w, g = box(8, 12)
        self.reject(v+w, f+[tuple(i+8 for i in face) for face in g])
        w, g = box(2, 4)
        self.reject(v+w, f+[tuple(i+8 for i in face) for face in g])

    def test_bowtie_vertex_two_boxes_touching_at_one_point(self):
        v, f = box(1, 5)
        w, g = box(5, 9)
        self.reject(v+w, f+[tuple(i+8 for i in face) for face in g])

    def test_hard_face_limit_before_geometry_work(self):
        with patch('mesh_geometry._intersection', side_effect=AssertionError('unbounded pair work')):
            self.reject([(0,0,0)], [(0,0,0)]*(MAX_FACES+1), 100000)

    def test_closed_topology_folded_shell_intersection_and_t_junction(self):
        v, f = box(1, 15)
        for z in (0, 1, 1-1/GRID):
            folded = [*v[:6], (8,8,z), v[7]]
            with self.assertRaisesRegex(MeshError, 'intersection'):
                validate_mesh(folded, triangulate(f), 12)

    def test_closed_frame_folded_coplanar_lip_overlap(self):
        v, f = frame()
        # Keep the same closed edge/link topology while moving the inner ring outside.
        folded = v[:8]+ring(0, 6, 3)+ring(0, 6, 5)
        with self.assertRaisesRegex(MeshError, 'intersection'):
            validate_mesh(folded, triangulate(f[8:]+f[:8]), 32)

    def test_exact_rational_triangle_intersection_and_coplanar_overlap(self):
        from mesh_geometry import _intersection
        horizontal = ((0,0,0), (4,0,0), (0,4,0))
        crossing = ((1,1,-1), (1,1,2), (3,1,2))
        self.assertEqual(_intersection(horizontal, crossing),
                         {(1,1,0), (Fraction(5,3),1,0)})
        overlap = _intersection(horizontal, ((1,1,0), (5,1,0), (1,5,0)))
        self.assertEqual(overlap, {(1,1,0), (3,1,0), (1,3,0)})

    def test_maximum_budget_uv_seamed_closed_shell_bounded_pair_work(self):
        import mesh_geometry
        v, f = budget_box()
        self.assertEqual((len(v), len(f)), (448, 112))
        with patch('mesh_geometry._intersection', wraps=mesh_geometry._intersection) as intersect:
            result = validate_mesh(v, f, 112)
        self.assertEqual(len(result.cullfaces), 112)
        self.assertLessEqual(intersect.call_count, MAX_PAIRS)
        self.assertEqual(MAX_PAIRS, 24976)


if __name__ == '__main__':
    unittest.main()
