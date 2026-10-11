from __future__ import annotations

import json
import math
import sys
import unittest
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ART = ROOT / "art" / "machinery-kit"
sys.path.insert(0, str(ART))
import sculpted_families
from scripts.mesh_geometry import MeshError, validate_mesh


KIT = json.loads((ART / "kit.json").read_text(encoding="utf-8"))
ASSETS = {entry["id"]: entry for entry in KIT["assets"]}
EXTRA_NAMES = ("main_engine", "phaser_array", "monitor_prototype")
ALL_NAMES = tuple(dict.fromkeys((*ASSETS, *EXTRA_NAMES)))
SCALE = 1024


def point(vertex: list[float]) -> tuple[int, int, int]:
    return tuple(round(value * SCALE) for value in vertex)


def subtract(a, b):
    return tuple(a[index] - b[index] for index in range(3))


def cross(a, b):
    return (a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])


def dot(a, b):
    return sum(a[index] * b[index] for index in range(3))


def triangles(vertices, faces):
    points = [point(vertex) for vertex in vertices]
    for face_index, face in enumerate(faces):
        for offset in range(1, len(face) - 1):
            indices = (face[0], face[offset], face[offset + 1])
            yield face_index, indices, tuple(points[index] for index in indices)


def separated(a, b, axis):
    if axis == (0, 0, 0):
        return True
    left = [dot(vertex, axis) for vertex in a]
    right = [dot(vertex, axis) for vertex in b]
    return max(left) < min(right) or max(right) < min(left)


def triangles_intersect(a, b):
    edges_a = [subtract(a[(i + 1) % 3], a[i]) for i in range(3)]
    edges_b = [subtract(b[(i + 1) % 3], b[i]) for i in range(3)]
    normal_a = cross(edges_a[0], edges_a[1])
    normal_b = cross(edges_b[0], edges_b[1])
    axes = [normal_a, normal_b]
    axes.extend(cross(edge_a, edge_b) for edge_a in edges_a for edge_b in edges_b)
    axes.extend(cross(normal_a, edge) for edge in edges_a)
    axes.extend(cross(normal_b, edge) for edge in edges_b)
    return not any(separated(a, b, axis) for axis in axes)


def centerline_hits_mesh(vertices, faces) -> bool:
    """Whether any projected face triangle covers the declared x=y=8 through-axis."""
    center = (8 * SCALE, 8 * SCALE)
    for _, _, triangle in triangles(vertices, faces):
        (ax, ay, _), (bx, by, _), (cx, cy, _) = triangle
        area = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
        if area == 0:
            continue
        wa = (bx - center[0]) * (cy - center[1]) - (by - center[1]) * (cx - center[0])
        wb = (cx - center[0]) * (ay - center[1]) - (cy - center[1]) * (ax - center[0])
        wc = (ax - center[0]) * (by - center[1]) - (ay - center[1]) * (bx - center[0])
        if (wa >= 0 and wb >= 0 and wc >= 0) or (wa <= 0 and wb <= 0 and wc <= 0):
            return True
    return False


class SculptedFamilyGeometryTest(unittest.TestCase):
    def test_every_proposal_passes_the_production_embedded_shell_proof(self):
        for name in ALL_NAMES:
            with self.subTest(name=name):
                vertices, faces, _ = sculpted_families.geometry(name)
                budget = ASSETS[name]["quad_budget"] if name in ASSETS else 80
                validate_mesh(vertices, faces, budget)

    def test_one_reversed_face_cannot_hide_behind_positive_total_volume(self):
        vertices, faces, _ = sculpted_families.geometry("beam_mount")
        broken = [list(face) for face in faces]
        broken[0].reverse()
        with self.assertRaisesRegex(MeshError, "opposite incidences"):
            validate_mesh(vertices, broken, 80)

    def test_every_approved_name_is_bounded_exact_grid_geometry(self):
        for name in ALL_NAMES:
            with self.subTest(name=name):
                vertices, faces, materials = sculpted_families.geometry(name)
                budget = ASSETS[name]["quad_budget"] if name in ASSETS else 112
                self.assertEqual(len(faces), len(materials))
                self.assertGreater(len(faces), 0)
                self.assertLessEqual(len(faces), budget)
                self.assertLessEqual(len(vertices), 448)
                for vertex in vertices:
                    self.assertEqual(len(vertex), 3)
                    for coordinate in vertex:
                        self.assertTrue(math.isfinite(coordinate))
                        self.assertGreaterEqual(coordinate, 0)
                        self.assertLessEqual(coordinate, 16)
                        self.assertAlmostEqual(coordinate * SCALE, round(coordinate * SCALE), places=8)
                self.assertTrue(set(materials) <= {"metal", "rim", "dark", "accent", "light"})
                self.assertTrue(all(len(face) in (3, 4) for face in faces))
                self.assertTrue(all(len(set(face)) == len(face) for face in faces))
                self.assertTrue(all(0 <= index < len(vertices) for face in faces for index in face))

    def test_every_approved_mesh_is_closed_connected_and_outward(self):
        for name in ALL_NAMES:
            with self.subTest(name=name):
                vertices, faces, _ = sculpted_families.geometry(name)
                points = [point(vertex) for vertex in vertices]
                self.assertEqual(len(set(points)), len(points), "duplicate coordinates obscure the topology")
                edge_counts = defaultdict(int)
                adjacency = defaultdict(set)
                signed_volume6 = 0
                used = set()
                for face in faces:
                    used.update(face)
                    for index, left in enumerate(face):
                        right = face[(index + 1) % len(face)]
                        edge_counts[tuple(sorted((left, right)))] += 1
                        adjacency[left].add(right)
                        adjacency[right].add(left)
                    for offset in range(1, len(face) - 1):
                        a, b, c = (points[face[index]] for index in (0, offset, offset + 1))
                        normal = cross(subtract(b, a), subtract(c, a))
                        self.assertNotEqual(normal, (0, 0, 0), "degenerate face triangle")
                        signed_volume6 += dot(a, cross(b, c))
                self.assertEqual(set(range(len(vertices))), used)
                self.assertTrue(all(count == 2 for count in edge_counts.values()))
                reached = set()
                pending = [0]
                while pending:
                    current = pending.pop()
                    if current not in reached:
                        reached.add(current)
                        pending.extend(adjacency[current] - reached)
                self.assertEqual(len(vertices), len(reached), "disconnected shell")
                self.assertGreater(signed_volume6, 0, "inconsistent or inward surface winding")

    def test_every_face_is_planar_and_convex(self):
        for name in ALL_NAMES:
            with self.subTest(name=name):
                vertices, faces, _ = sculpted_families.geometry(name)
                points = [point(vertex) for vertex in vertices]
                for face in faces:
                    polygon = [points[index] for index in face]
                    normal = cross(subtract(polygon[1], polygon[0]),
                                   subtract(polygon[2], polygon[0]))
                    origin_dot = dot(normal, polygon[0])
                    self.assertTrue(all(dot(normal, vertex) == origin_dot for vertex in polygon),
                                    "face vertices are not exactly coplanar")
                    for index in range(len(polygon)):
                        current = polygon[index]
                        following = polygon[(index + 1) % len(polygon)]
                        after = polygon[(index + 2) % len(polygon)]
                        turn = cross(subtract(following, current), subtract(after, following))
                        self.assertGreater(dot(turn, normal), 0, "face is degenerate or concave")

    def test_each_mesh_is_geometrically_embedded(self):
        for name in ALL_NAMES:
            with self.subTest(name=name):
                vertices, faces, _ = sculpted_families.geometry(name)
                mesh_triangles = list(triangles(vertices, faces))
                bounds = [
                    (min(point[i] for point in triangle), max(point[i] for point in triangle))
                    for _, _, triangle in mesh_triangles for i in range(3)
                ]
                for left_index, (_, left_ids, left) in enumerate(mesh_triangles):
                    for right_index in range(left_index + 1, len(mesh_triangles)):
                        _, right_ids, right = mesh_triangles[right_index]
                        if set(left_ids) & set(right_ids):
                            continue
                        if any(bounds[left_index * 3 + axis][1] < bounds[right_index * 3 + axis][0]
                               or bounds[right_index * 3 + axis][1] < bounds[left_index * 3 + axis][0]
                               for axis in range(3)):
                            continue
                        self.assertFalse(triangles_intersect(left, right),
                                         f"non-adjacent surface triangles {left_index}/{right_index} intersect")

    def test_declared_facing_axes_exit_through_the_center_aperture(self):
        for name, asset in ASSETS.items():
            if asset["facing"] == "unoriented":
                continue
            with self.subTest(name=name):
                vertices, faces, _ = sculpted_families.geometry(name)
                self.assertFalse(centerline_hits_mesh(vertices, faces), "declared axis is capped or obstructed")

    def test_family_and_class_variants_have_distinct_silhouettes(self):
        representatives = (
            "main_engine", "lift_engine", "thruster", "beam_mount", "spinal_mount",
            "phaser_array", "launcher_mount", "launcher_magazine", "pointdefense_mount",
            "decoy_launcher", "jammer_array", "power_conduit", "power_breaker",
            "power_generator", "power_storage", "power_consumer", "reactor_core",
            "shield_emitter", "search_array", "survey_array", "mount_socket", "thruster_gimbal",
        )
        fingerprints = []
        for name in representatives:
            vertices, faces, _ = sculpted_families.geometry(name)
            fingerprints.append((tuple(tuple(point(v)) for v in vertices), tuple(map(tuple, faces))))
        self.assertEqual(len(fingerprints), len(set(fingerprints)))
        self.assertNotEqual(sculpted_families.geometry("main_engine"),
                            sculpted_families.geometry("main_engine_light"))
        self.assertNotEqual(sculpted_families.geometry("main_engine"),
                            sculpted_families.geometry("main_engine_capital"))
        self.assertNotEqual(sculpted_families.geometry("phaser_array"),
                            sculpted_families.geometry("phaser_array_light"))

    def test_phaser_is_a_thin_wide_centered_emitter_strip(self):
        vertices, _, _ = sculpted_families.geometry("phaser_array")
        front = [vertex for vertex in vertices if vertex[2] == 0]
        self.assertGreater(max(v[0] for v in front) - min(v[0] for v in front), 10)
        self.assertLess(max(v[1] for v in front) - min(v[1] for v in front), 4)
        self.assertEqual(8, (min(v[0] for v in front) + max(v[0] for v in front)) / 2)
        self.assertEqual(8, (min(v[1] for v in front) + max(v[1] for v in front)) / 2)

    def test_panel_shapes_keep_the_wide_screen_face_thin(self):
        for name in ("power_consumer", "monitor_prototype"):
            with self.subTest(name=name):
                vertices, _, _ = sculpted_families.geometry(name)
                screen_edge = [vertex for vertex in vertices if abs(vertex[0] - 8) > 4]
                self.assertLessEqual(max(v[2] for v in screen_edge) - min(v[2] for v in screen_edge), 1.0)

    def test_unknown_family_names_fail_closed(self):
        with self.assertRaises(ValueError):
            sculpted_families.geometry("unspecified_engine")


if __name__ == "__main__":
    unittest.main()
