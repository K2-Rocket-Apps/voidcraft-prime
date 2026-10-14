#!/usr/bin/env python3
"""Writes the sculpted hull's client assets: the wedge meshes, the blockstates, the item models and the canopy glass.

The wedges are `voidcraft_mesh_v1` models (StaticMeshData): a true 45 degree slope, which Minecraft's own cuboid
model elements cannot draw. Each face's winding is checked against the outward normal it must have, so a face never
turns its back to the camera. The canopy glass texture is nearly clear, with a faint tint and two soft reflections.

Usage: python3 scripts/render-hull-shapes.py   (rewrites the files in place; run from the repository root)
"""
import json
import os
import struct
import zlib

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
ASSETS = os.path.join(ROOT, "modules", "voidcraft-client", "src", "main", "resources", "assets", "voidcraft")

FACINGS = {"north": 0, "east": 90, "south": 180, "west": 270}


def sub(a, b):
    return [a[i] - b[i] for i in range(3)]


def cross(a, b):
    return [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]


def dot(a, b):
    return sum(a[i] * b[i] for i in range(3))


def newell(points):
    normal = [0.0, 0.0, 0.0]
    for i, p in enumerate(points):
        q = points[(i + 1) % len(points)]
        normal[0] += (p[1] - q[1]) * (p[2] + q[2])
        normal[1] += (p[2] - q[2]) * (p[0] + q[0])
        normal[2] += (p[0] - q[0]) * (p[1] + q[1])
    return normal


def face(vertices, indices, outward, uv, texture, cullface=None):
    """A face whose winding makes its normal point the given outward way."""
    points = [vertices[i] for i in indices]
    if dot(newell(points), outward) < 0:
        indices = list(reversed(indices))
        uv = list(reversed(uv))
    entry = {"texture": texture, "uv": uv, "vertices": indices}
    if cullface:
        entry["cullface"] = cullface
    return entry


def wedge(texture, inverted):
    """A wedge facing north: low edge at z = 0, full height at z = 16. Inverted hangs it from the top."""
    def y(v):
        return 16 - v if inverted else v
    vertices = [
        [0, y(0), 0], [16, y(0), 0], [16, y(0), 16], [0, y(0), 16],  # the full base (or ceiling)
        [0, y(16), 16], [16, y(16), 16],  # the slope's high edge
    ]
    up = -1 if inverted else 1
    full = [[0, 0], [0, 16], [16, 16], [16, 0]]
    faces = [
        face(vertices, [0, 1, 2, 3], [0, -up, 0], full, "#t0", "up" if inverted else "down"),
        face(vertices, [3, 2, 5, 4], [0, 0, 1], full, "#t0", "south"),
        face(vertices, [0, 4, 5, 1], [0, up, -1], full, "#t0"),
        face(vertices, [0, 3, 4], [-1, 0, 0], [[16, 16], [0, 16], [0, 0]], "#t0", "west"),
        face(vertices, [1, 5, 2], [1, 0, 0], [[0, 16], [16, 0], [16, 16]], "#t0", "east"),
    ]
    return {
        "parent": "minecraft:block/block",
        "textures": {"particle": texture, "t0": texture},
        "voidcraft_mesh_v1": {"vertices": vertices, "faces": faces},
    }


def blockstate(model):
    variants = {}
    for facing, rotation in FACINGS.items():
        variant = {"model": "voidcraft:block/" + model}
        if rotation:
            variant["y"] = rotation
        variants["facing=" + facing] = variant
    return {"variants": variants}


def write_json(relative, value):
    path = os.path.join(ASSETS, relative)
    with open(path, "w", encoding="utf-8") as out:
        json.dump(value, out, indent=2)
        out.write("\n")


def png(width, height, pixels):
    raw = b"".join(b"\x00" + bytes(c for px in row for c in px) for row in pixels)

    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    header = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")


def canopy_texture():
    """Nearly clear: a faint blue tint, a soft diagonal reflection, and a slightly brighter rim at the top."""
    rows = []
    for y in range(16):
        row = []
        for x in range(16):
            alpha = 26
            r, g, b = 150, 210, 240
            streak = abs((x + y) - 9)
            if streak <= 1:
                alpha += 34 - streak * 14
                r, g, b = 200, 236, 255
            if abs((x + y) - 14) == 0:
                alpha += 12
            row.append((r, g, b, min(255, alpha)))
        rows.append(row)
    return png(16, 16, rows)


def main():
    plating = "voidcraft:block/hull_plating"
    glass = "voidcraft:block/canopy_glass"
    write_json("models/block/hull_slope.json", wedge(plating, False))
    write_json("models/block/hull_slope_inverted.json", wedge(plating, True))
    write_json("models/block/canopy_slope.json", wedge(glass, False))
    write_json("models/block/canopy_glass.json", {"parent": "block/cube_all", "textures": {"all": glass}})
    for name in ("hull_slope", "hull_slope_inverted", "canopy_slope"):
        write_json("blockstates/" + name + ".json", blockstate(name))
    write_json("blockstates/canopy_glass.json", {"variants": {"": {"model": "voidcraft:block/canopy_glass"}}})
    for name in ("hull_slope", "hull_slope_inverted", "canopy_glass", "canopy_slope"):
        write_json("models/item/" + name + ".json", {"parent": "voidcraft:block/" + name})
    with open(os.path.join(ASSETS, "textures", "block", "canopy_glass.png"), "wb") as out:
        out.write(canopy_texture())
    print("wrote the sculpted hull's assets")


if __name__ == "__main__":
    main()
