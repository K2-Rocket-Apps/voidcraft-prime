#!/usr/bin/env python3
"""Writes the sculpted hull's client assets: the wedge meshes, the blockstates, the item models and the canopy glass.

The wedges are `voidcraft_mesh_v1` models (StaticMeshData): a true 45 degree slope, which Minecraft's own cuboid
model elements cannot draw. Each face's winding is checked against the outward normal it must have, so a face never
turns its back to the camera. The canopy glass texture is nearly clear, with a faint tint and one soft reflection. hull_shape_index.json names
every file written, because the mesh loader loads only meshes an owned index names.

Usage: python3 scripts/render-hull-shapes.py   (rewrites the files in place; run from the repository root)
"""
import hashlib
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


WRITTEN = {}


def write_bytes(relative, data):
    with open(os.path.join(ASSETS, relative), "wb") as out:
        out.write(data)
    WRITTEN[relative] = hashlib.sha256(data).hexdigest()


def write_json(relative, value):
    write_bytes(relative, (json.dumps(value, indent=2) + "\n").encode("utf-8"))


def png(width, height, pixels):
    raw = b"".join(b"\x00" + bytes(c for px in row for c in px) for row in pixels)

    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    header = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")


def canopy_texture():
    """Nearly clear: a faint blue tint and one soft reflection across the pane, so space reads through it.

    The reflection is a broad, faint band rather than a hard streak: tiled across a canopy, hard streaks repeat
    every block and read as rain.
    """
    rows = []
    for y in range(16):
        row = []
        for x in range(16):
            band = abs((x + y) - 15) / 15.0
            alpha = 14 + int(10 * max(0.0, 1.0 - band * 2.5))
            row.append((170, 218, 242, alpha))
        rows.append(row)
    return png(16, 16, rows)


def main():
    plating = "voidcraft:block/hull_plating"
    glass = "voidcraft:block/canopy_glass"
    wedges = {
        "hull_slope": wedge(plating, False),
        "hull_slope_inverted": wedge(plating, True),
        "canopy_slope": wedge(glass, False),
    }
    for name, model in wedges.items():
        write_json("models/block/" + name + ".json", model)
        # A mesh is not a vanilla block model, so no item model may name it as a parent: the item carries the
        # mesh itself, as the consoles' items do.
        write_json("models/item/" + name + ".json", model)
        write_json("blockstates/" + name + ".json", blockstate(name))
    write_json("models/block/canopy_glass.json", {"parent": "block/cube_all", "textures": {"all": glass}})
    write_json("blockstates/canopy_glass.json", {"variants": {"": {"model": "voidcraft:block/canopy_glass"}}})
    write_json("models/item/canopy_glass.json", {"parent": "voidcraft:block/canopy_glass"})
    write_bytes("textures/block/canopy_glass.png", canopy_texture())
    # The mesh loader (StaticMeshModels) reads only the files an owned index names; this is this script's index.
    write_json("hull_shape_index.json", {"generated": dict(sorted(WRITTEN.items()))})
    print("wrote the sculpted hull's assets and hull_shape_index.json")


if __name__ == "__main__":
    main()
