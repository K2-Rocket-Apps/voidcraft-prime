"""Bakes an emitter's GLB into the file the game loads: python bake_emitter.py graviton.glb OUT.emitter

The game has no GLB reader, and the model's numbers are far finer than anyone can see. A corner here is 10 bytes: its
place in 1/16384 of an emitter (three shorts), its normal (three signed bytes) and its material (one byte). Big endian,
as Java reads it:

  "VCE1"  materials: byte count, then for each 4 floats colour rgb and metal, 1 float roughness, 3 floats light rgb,
          1 byte: 1 when its light takes the beam's colour
  parts:  byte count, then for each: byte name length, name, 3 levels of detail; each level: int corners, the corners,
          int indices, the indices as unsigned shorts

Level 0 is the model as it was made, with its foot cut short. Level 1 joins corners closer than 0.006 of an emitter, level 2 closer than 0.02,
for an emitter that is far off.
"""
import json
import math
import struct
import sys

LEVELS = (0.0, 0.006, 0.02)
INNER = -1
# How far its foot goes into the hull, in emitters: 0.84 blocks on the widest, so that it never shows in a room below.
FOOT = -0.12
TAKES_COLOUR = {"field light", "hard light", "cell light", "seed light"}


def read(path):
    data = open(path, "rb").read()
    size = struct.unpack("<I", data[12:16])[0]
    return json.loads(data[20:20 + size]), data[20 + size + 8:]


def numbers(doc, blob, index):
    accessor = doc["accessors"][index]
    view = doc["bufferViews"][accessor["bufferView"]]
    start = view.get("byteOffset", 0) + accessor.get("byteOffset", 0)
    wide = {"SCALAR": 1, "VEC2": 2, "VEC3": 3}[accessor["type"]]
    code = {5121: "B", 5123: "H", 5125: "I", 5126: "f"}[accessor["componentType"]]
    step = view.get("byteStride", struct.calcsize(code) * wide)
    rows = [struct.unpack_from("<%d%s" % (wide, code), blob, start + i * step) for i in range(accessor["count"])]
    return rows if wide > 1 else [row[0] for row in rows]


def joined(corners, triangles, grid):
    """Corners in one cell of the grid that face the same way become one, and triangles that lose an edge go."""
    seen, place, out = {}, [], []
    for (at, normal, material) in corners:
        facing = max(range(3), key=lambda axis: abs(normal[axis]))
        key = (tuple(round(v / grid) for v in at), material, facing, normal[facing] > 0) if grid else len(out)
        if key not in seen:
            seen[key] = len(out)
            out.append((at, normal, material))
        place.append(seen[key])
    kept, had = [], set()
    for triangle in triangles:
        a, b, c = (place[i] for i in triangle)
        spots = {out[i][0] for i in (a, b, c)}
        if len(spots) == 3 and frozenset((a, b, c)) not in had:
            had.add(frozenset((a, b, c)))
            kept.append((a, b, c))
    used = sorted({i for triangle in kept for i in triangle})
    renumber = {old: new for new, old in enumerate(used)}
    return [out[i] for i in used], [tuple(renumber[i] for i in triangle) for triangle in kept]


def inner_ring():
    """The 14 short orange dashes the page draws inside the Graviton's disk, at the disk's size at rest."""
    corners, triangles = [], []
    for n in range(14):
        angle = n / 14 * 2 * math.pi
        out, along = (math.cos(angle), 0, math.sin(angle)), (-math.sin(angle), 0, math.cos(angle))
        axes = [(out, 0.004), ((0, 1, 0), 0.003), (along, 0.015)]
        middle = [v * 0.17 * 0.72 for v in out]
        for k, (normal, half) in enumerate(axes):
            (u, us), (v, vs) = axes[(k + 1) % 3], axes[(k + 2) % 3]
            for side in (1, -1):
                first = len(corners)
                for a, b in ((-1, -1), (1, -1), (1, 1), (-1, 1)):
                    corners.append((tuple(middle[i] + side * half * normal[i] + a * us * u[i] + b * vs * v[i]
                                          for i in range(3)), tuple(side * w for w in normal), INNER))
                turn = (0, 1, 2, 3) if side > 0 else (3, 2, 1, 0)
                triangles += [tuple(first + turn[i] for i in t) for t in ((0, 1, 2), (0, 2, 3))]
    return corners, triangles


def bake(source, target):
    global INNER
    doc, blob = read(source)
    parts = []
    for node in doc["nodes"]:
        if "mesh" in node:
            assert not {"matrix", "translation", "rotation", "scale"} & set(node), node["name"] + " is not at rest"
            corners, triangles = [], []
            for part in doc["meshes"][node["mesh"]]["primitives"]:
                first = len(corners)
                places = numbers(doc, blob, part["attributes"]["POSITION"])
                normals = numbers(doc, blob, part["attributes"]["NORMAL"])
                corners += [((at[0], max(at[1], FOOT), at[2]), normal, part["material"]) for at, normal in zip(places, normals)]
                index = numbers(doc, blob, part["indices"])
                triangles += [tuple(first + i for i in index[n:n + 3]) for n in range(0, len(index), 3)]
            parts.append((node["name"], corners, triangles))
    if any(name == "E_disk" for name, _, _ in parts):
        INNER = len(doc["materials"])
        doc["materials"].append({"name": "inner light", "emissiveFactor": [1, 0.62, 0.3], "pbrMetallicRoughness": {
            "baseColorFactor": [0.05, 0.05, 0.05, 1], "metallicFactor": 0, "roughnessFactor": 0.3},
            "extensions": {"KHR_materials_emissive_strength": {"emissiveStrength": 5}}})
        parts.append(("E_inner", *inner_ring()))
    out = bytearray(b"VCE1")
    out += struct.pack(">B", len(doc["materials"]))
    for material in doc["materials"]:
        pbr = material.get("pbrMetallicRoughness", {})
        strength = material.get("extensions", {}).get("KHR_materials_emissive_strength", {}).get("emissiveStrength", 1)
        light = [v * strength for v in material.get("emissiveFactor", [0, 0, 0])]
        out += struct.pack(">8fB", *pbr.get("baseColorFactor", [1, 1, 1, 1])[:3], pbr.get("metallicFactor", 1),
                           pbr.get("roughnessFactor", 1), *light, material["name"] in TAKES_COLOUR)
    out += struct.pack(">B", len(parts))
    for title, corners, triangles in parts:
        name = title.encode()
        out += struct.pack(">B", len(name)) + name
        counts = []
        for grid in LEVELS:
            some, kept = joined(corners, triangles, grid)
            assert len(some) < 65536
            out += struct.pack(">i", len(some))
            for at, normal, material in some:
                out += struct.pack(">3h3bB", *(round(v * 16384) for v in at),
                                   *(max(-127, min(127, round(v * 127))) for v in normal), material)
            out += struct.pack(">i", len(kept) * 3)
            for triangle in kept:
                out += struct.pack(">3H", *triangle)
            counts.append(len(kept))
        print(title, "triangles", counts)
    open(target, "wb").write(out)
    print(target.split("/")[-1], len(out), "bytes")


if __name__ == "__main__":
    bake(*sys.argv[1:])
