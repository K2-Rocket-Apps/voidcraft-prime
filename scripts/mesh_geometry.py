"""Exact, bounded proof of one embedded outward mesh shell; UVs remain separate."""

from dataclasses import dataclass
from fractions import Fraction
import math
from collections import defaultdict
from collections.abc import Sequence

GRID = 1024
MAX_FACES = 112
MAX_TRIANGLES = 2*MAX_FACES
MAX_PAIRS = MAX_TRIANGLES*(MAX_TRIANGLES-1)//2


class MeshError(ValueError):
    """The source does not describe a supported embedded manifold solid."""


@dataclass(frozen=True)
class ValidatedMesh:
    vertices: tuple[tuple[int, int, int], ...]
    cullfaces: tuple[str | None, ...]


def _sub(a, b):
    return tuple(x-y for x, y in zip(a, b))


def _cross(a, b):
    return (a[1]*b[2]-a[2]*b[1], a[2]*b[0]-a[0]*b[2], a[0]*b[1]-a[1]*b[0])


def _dot(a, b):
    return sum(x*y for x, y in zip(a, b))


def _normal(tri):
    return _cross(_sub(tri[1], tri[0]), _sub(tri[2], tri[0]))


def _inside(point, tri, normal):
    return all(_dot(_cross(_sub(tri[(i+1)%3], tri[i]), _sub(point, tri[i])), normal) >= 0
               for i in range(3))


def _on_segment(point, a, b):
    return _cross(_sub(point, a), _sub(b, a)) == (0, 0, 0) and all(
        min(x, y) <= z <= max(x, y) for x, y, z in zip(a, b, point))


def _lerp(a, b, t):
    return tuple(x+t*(y-x) for x, y in zip(a, b))


def _cross2(a, b):
    return a[0]*b[1]-a[1]*b[0]


def _intersection(a, b):
    """Vertices of the exact convex triangle intersection (including zero-area contacts)."""
    na, nb = _normal(a), _normal(b)
    points = set()
    if _cross(na, nb) == (0, 0, 0):
        if _dot(na, _sub(b[0], a[0])) != 0:
            return points
        # Project onto any nonsingular coordinate plane. All arithmetic remains rational.
        drop = max(range(3), key=lambda i: abs(na[i]))
        def project(p):
            return tuple(p[i] for i in range(3) if i != drop)
        for p in a+b:
            if _inside(p, a, na) and _inside(p, b, nb):
                points.add(p)
        for i in range(3):
            p, q = a[i], a[(i+1)%3]
            r = _sub(project(q), project(p))
            for j in range(3):
                u, v = b[j], b[(j+1)%3]
                s = _sub(project(v), project(u))
                denominator = _cross2(r, s)
                if denominator == 0:
                    # Collinear overlap endpoints are already included by containment above.
                    continue
                delta = _sub(project(u), project(p))
                t = Fraction(_cross2(delta, s), denominator)
                w = Fraction(_cross2(delta, r), denominator)
                if 0 <= t <= 1 and 0 <= w <= 1:
                    points.add(_lerp(p, q, t))
        return points
    # An intersection in different planes is a segment or point. Its endpoints arise
    # where an edge crosses the other plane; inspect both triangles, including zero signs.
    for tri, other, normal in ((a, b, nb), (b, a, na)):
        for i in range(3):
            p, q = tri[i], tri[(i+1)%3]
            dp = _dot(normal, _sub(p, other[0]))
            dq = _dot(normal, _sub(q, other[0]))
            if dp == 0 and _inside(p, other, normal):
                points.add(p)
            if dp*dq < 0:
                hit = _lerp(p, q, Fraction(dp, dp-dq))
                if _inside(hit, other, normal):
                    points.add(hit)
    return points


def _connected(graph, start):
    seen, pending = set(), [start]
    while pending:
        node = pending.pop()
        if node not in seen:
            seen.add(node)
            pending.extend(graph[node]-seen)
    return seen


def _sequence(value):
    return isinstance(value, Sequence) and not isinstance(value, (str, bytes, bytearray))


def validate_mesh(vertices, faces, quad_budget) -> ValidatedMesh:
    """Validate ordered convex faces, preserving source indices across welded UV seams.

    Input coordinates are Python integers/floats in model units; returned coordinates
    are exact grid integers. Faces are triples/quads of source indices. Source vertices
    are capped at 448, faces at 112 and fan triangles at 224 (24,976 pair checks).
    """
    if isinstance(quad_budget, bool) or not isinstance(quad_budget, int) or quad_budget < 1:
        raise MeshError('quad budget must be a positive integer')
    if not _sequence(faces) or not 1 <= len(faces) <= min(quad_budget, MAX_FACES):
        raise MeshError('face count exceeds budget or hard limit, or is empty')
    if not _sequence(vertices) or not 3 <= len(vertices) <= MAX_FACES*4:
        raise MeshError('vertex count is empty or exceeds hard limit')
    quantized = []
    for vertex in vertices:
        if not _sequence(vertex) or len(vertex) != 3:
            raise MeshError('vertex must have three coordinates')
        point = []
        for x in vertex:
            if (isinstance(x, bool) or not isinstance(x, (int, float))
                    or not 0 <= x <= 16 or (isinstance(x, float) and not math.isfinite(x))):
                raise MeshError('coordinate must be finite numeric data within 0..16')
            scaled = Fraction(x)*GRID
            if scaled.denominator != 1:
                raise MeshError('coordinate is off the exact 1/1024 grid')
            point.append(int(scaled))
        quantized.append(tuple(point))
    # Geometry welds by position, while returned vertices retain UV seam/source indices.
    polygons, normals, used, unique = [], [], set(), set()
    for face in faces:
        if not _sequence(face) or len(face) not in (3, 4):
            raise MeshError('faces must be ordered triangles or quads')
        if any(isinstance(i, bool) or not isinstance(i, int) or not 0 <= i < len(quantized)
               for i in face):
            raise MeshError('invalid face vertex index')
        used.update(face)
        poly = tuple(quantized[i] for i in face)
        key = frozenset(poly)
        if len(key) != len(poly) or key in unique:
            raise MeshError('duplicate or zero-length face')
        unique.add(key)
        normal = _normal(poly)
        if normal == (0, 0, 0) or any(_dot(normal, _sub(p, poly[0])) != 0 for p in poly):
            raise MeshError('face is zero-area or nonplanar')
        if any(_dot(_cross(_sub(poly[(i+1)%len(poly)], poly[i]),
                          _sub(poly[(i+2)%len(poly)], poly[(i+1)%len(poly)])), normal) <= 0
               for i in range(len(poly))):
            raise MeshError('face is nonconvex, crossed or has a collinear corner')
        polygons.append(poly)
        normals.append(normal)
    if used != set(range(len(quantized))):
        raise MeshError('unused source vertex')
    edges, links, graph = defaultdict(list), defaultdict(lambda: defaultdict(set)), defaultdict(set)
    for fi, poly in enumerate(polygons):
        for i, p in enumerate(poly):
            q = poly[(i+1)%len(poly)]
            edges[tuple(sorted((p, q)))].append((fi, p, q))
            previous = poly[i-1]
            links[p][previous].add(q)
            links[p][q].add(previous)
    for incidences in edges.values():
        if len(incidences) != 2 or incidences[0][1:] != tuple(reversed(incidences[1][1:])):
            raise MeshError('edge must have exactly two opposite incidences')
        first, second = incidences[0][0], incidences[1][0]
        graph[first].add(second)
        graph[second].add(first)
    for link in links.values():
        if any(len(neighbors) != 2 for neighbors in link.values()) or len(
                _connected(link, next(iter(link)))) != len(link):
            raise MeshError('vertex link must be a single cycle; bow-tie vertex')
    if len(_connected(graph, 0)) != len(polygons):
        raise MeshError('disconnected or nested shells')
    triangles = [(fi, (poly[0], poly[i], poly[i+1])) for fi, poly in enumerate(polygons)
                 for i in range(1, len(poly)-1)]
    if sum(_dot(tri[0], _cross(tri[1], tri[2])) for _, tri in triangles) <= 0:
        raise MeshError('shell must have positive outward signed volume')
    face_edges = [{frozenset((p, poly[(i+1)%len(poly)])) for i, p in enumerate(poly)}
                  for poly in polygons]
    for i, (fa, a) in enumerate(triangles):
        for fb, b in triangles[i+1:]:
            if any(max(p[k] for p in a) < min(p[k] for p in b)
                   or max(p[k] for p in b) < min(p[k] for p in a) for k in range(3)):
                continue
            points = _intersection(a, b)
            if not points:
                continue
            common = set(a) & set(b)
            if len(points) == 1 and next(iter(points)) in common:
                continue
            allowed = (face_edges[fa] & face_edges[fb]) if fa != fb else {
                frozenset(common)} if len(common) == 2 else set()
            if any(len(edge) == 2 and all(_on_segment(p, *tuple(edge)) for p in points)
                   for edge in allowed):
                continue
            raise MeshError('forbidden triangle intersection, overlap or T-junction')
    cullfaces = []
    directions = (('west', 'east'), ('down', 'up'), ('north', 'south'))
    for poly, normal in zip(polygons, normals):
        cull = None
        for axis, (low, high) in enumerate(directions):
            if all(p[axis] == 0 for p in poly) and normal[axis] < 0:
                cull = low
            if all(p[axis] == 16*GRID for p in poly) and normal[axis] > 0:
                cull = high
        cullfaces.append(cull)
    return ValidatedMesh(tuple(quantized), tuple(cullfaces))
