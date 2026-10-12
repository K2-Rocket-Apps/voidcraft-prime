#!/usr/bin/env python3
"""Generate the seven Issue #427 bridge monitor meshes and atlases."""

import argparse
import json
from pathlib import Path
import struct
import uuid
import zlib


ROOT = Path(__file__).resolve().parents[2]
HORIZONTAL = ("north", "east", "south", "west")
FACINGS = {
    "north": {}, "east": {"y": 90}, "south": {"y": 180}, "west": {"y": 270},
    "up": {"x": 270}, "down": {"x": 90},
}
TILES = {"metal": (0, 0), "rim": (1, 0), "dark": (2, 0), "accent": (3, 0), "light": (0, 1)}
STATIONS = {
    "helm_console": "helm", "engineering_console": "engineering",
    "tactical_console": "tactical", "science_console": "science",
    "captain_console": "captain", "damage_control_console": "damage_control",
    "viewscreen_console": "viewscreen",
}
COLORS = {
    "metal": (191, 199, 203), "rim": (107, 119, 128), "dark": (24, 32, 39),
    "accent": (75, 175, 202), "light": (180, 229, 238),
}


def _profile(name):
    """Return a closed, low-poly vertical loft with role-specific tier silhouettes."""
    def p(y, x0, x1, z0, z1, bevel=1, material="metal"):
        return (y, x0, x1, z0, z1, bevel, material)

    if name in STATIONS:
        role = STATIONS[name]
        if role == "engineering":
            # A recognizable desk monitor: broad thin glass housing, narrow stand and flat foot.
            # The live read-only panel is drawn just ahead of z=6 by the client renderer.
            return [p(0, 3, 13, 4, 12, 0.5), p(1, 3, 13, 4, 12, 0.5),
                    p(1, 7, 9, 6.5, 7.5, 0.125), p(5, 7, 9, 6.5, 7.5, 0.125),
                    p(5, 1, 15, 6, 8, 0.125), p(16, 1, 15, 6, 8, 0.125)]
        # Every station has a real upright monitor. Its foot/control deck distinguishes its role;
        # all glass planes share one renderer contract rather than arbitrary pedestal silhouettes.
        stands = {
            "helm": [p(0, 2, 14, 3, 14, 0.5), p(1, 2, 14, 3, 14, 0.5),
                     p(1, 2.5, 13.5, 3.5, 13.5, 0.5), p(2.5, 2.5, 13.5, 3.5, 13.5, 0.5),
                     p(2.5, 6.5, 9.5, 6.25, 7.75, 0.125), p(5, 6.5, 9.5, 6.25, 7.75, 0.125)],
            "tactical": [p(0, 2, 14, 3, 13, 0.375), p(1, 2, 14, 3, 13, 0.375),
                         p(1, 3, 13, 4, 12, 0.375), p(3, 3, 13, 4, 12, 0.375),
                         p(3, 7, 9, 6.5, 7.5, 0.125), p(5, 7, 9, 6.5, 7.5, 0.125)],
            "science": [p(0, 3, 13, 4, 12, 1), p(1.25, 3, 13, 4, 12, 1),
                        p(1.25, 6, 10, 6.5, 7.5, 0.125), p(5, 6, 10, 6.5, 7.5, 0.125)],
            "captain": [p(0, 2, 14, 4, 13, 0.75), p(1.5, 2, 14, 4, 13, 0.75),
                        p(1.5, 6, 10, 6.25, 7.75, 0.125), p(5, 6, 10, 6.25, 7.75, 0.125)],
            "damage_control": [p(0, 2.5, 13.5, 3, 13, 1), p(1.25, 2.5, 13.5, 3, 13, 1),
                               p(1.25, 5, 11, 6, 8, 0.25), p(3.5, 5, 11, 6, 8, 0.25),
                               p(3.5, 7, 9, 6.375, 7.625, 0.125), p(5, 7, 9, 6.375, 7.625, 0.125)],
            "viewscreen": [p(0, 4, 12, 4, 12, 0.5), p(1, 4, 12, 4, 12, 0.5),
                           p(1, 7, 9, 6.5, 7.5, 0.125), p(5, 7, 9, 6.5, 7.5, 0.125)],
        }
        return stands[role] + [p(5, 1, 15, 6, 8, 0.125), p(16, 1, 15, 6, 8, 0.125)]
    raise ValueError(f"unknown bridge kit model: {name}")


def _profile_loop(layer):
    y, x0, x1, z0, z1, bevel, _ = layer
    maximum = min((x1 - x0) / 2, (z1 - z0) / 2)
    bevel = min(bevel, maximum / 2 if bevel >= maximum else bevel)
    return [(2 * (x0 + bevel), 2 * y, 2 * z0), (2 * (x1 - bevel), 2 * y, 2 * z0),
            (2 * x1, 2 * y, 2 * (z0 + bevel)), (2 * x1, 2 * y, 2 * (z1 - bevel)),
            (2 * (x1 - bevel), 2 * y, 2 * z1), (2 * (x0 + bevel), 2 * y, 2 * z1),
            (2 * x0, 2 * y, 2 * (z1 - bevel)), (2 * x0, 2 * y, 2 * (z0 + bevel))]


def _mesh(name, variant="default"):
    layers = _profile(name)
    vertices, faces, materials = [], [], []

    def add(point):
        value = tuple(component / 2 for component in point)
        if value not in vertices:
            vertices.append(value)
        return vertices.index(value)

    loops = [[add(point) for point in _profile_loop(layer)] for layer in layers]
    for index, (lower, upper) in enumerate(zip(loops, loops[1:])):
        low_layer, high_layer = layers[index], layers[index + 1]
        y0, x0, x1, z0, z1, _, material = low_layer
        y1, nx0, nx1, nz0, nz1, _, upper_material = high_layer
        if y0 != y1:
            for side in range(8):
                following = (side + 1) % 8
                face = [lower[side], upper[side], upper[following], lower[following]]
                point = vertices[lower[side]]
                next_point = vertices[lower[following]]
                front_side = (abs(point[2] - next_point[2]) < 0.0001
                              and point[2] == min(z0, z1, nz0, nz1) / 2)
                if front_side:
                    face_material = "dark"
                    if name in STATIONS and point[1] >= 4 and point[1] <= 13:
                        face_material = "accent" if variant != "alert_0" else "dark"
                else:
                    face_material = "rim" if side % 2 == 0 else "metal"
                faces.append(face)
                materials.append(face_material)
        elif layers[index][:6] != layers[index + 1][:6]:
            # Joined nested profiles form the visible horizontal shoulder/shelf.
            previous_area = (x1 - x0) * (z1 - z0)
            next_area = (nx1 - nx0) * (nz1 - nz0)
            outer, inner = (lower, upper) if previous_area > next_area else (upper, lower)
            top_facing = previous_area > next_area
            for side in range(8):
                following = (side + 1) % 8
                face = ([outer[side], inner[side], inner[following], outer[following]]
                        if top_facing else
                        [inner[side], outer[side], outer[following], inner[following]])
                faces.append(face)
                materials.append("rim" if upper_material == "metal" else upper_material)

    def cap(loop, upward, material):
        center_point = tuple(sum(vertices[index][axis] for index in loop) / len(loop)
                             for axis in range(3))
        center = add(tuple(round(component * 2) for component in center_point))
        for side in range(len(loop)):
            following = (side + 1) % len(loop)
            faces.append([center, loop[side], loop[following]] if upward
                         else [center, loop[following], loop[side]])
            materials.append(material)

    cap(loops[0], True, "rim")
    cap(loops[-1], False, "metal")
    return vertices, faces, materials


def _png(name, resolution, variant):
    size, tile = resolution, resolution // 4
    tint = (229, 177, 76) if variant in ("alert_2", "alert_3") else (80, 182, 207)
    if variant == "alert_3":
        tint = (227, 77, 66)
    material_order = ("metal", "rim", "dark", "accent", "light") + ("metal",) * 11
    pixels = []
    for y in range(size):
        row = bytearray([0])
        for x in range(size):
            tile_index = (y // tile) * 4 + x // tile
            material = material_order[tile_index]
            base = tint if material in ("accent", "light") else COLORS[material]
            local_x, local_y = x % tile, y % tile
            shade = ((x * 13 + y * 7) % 7) - 3
            if material == "metal" and local_y in (3 * tile // 16, 12 * tile // 16):
                shade -= 12
            if material == "dark" and local_x in (2, tile - 3):
                shade += 14
            if material in ("accent", "light"):
                shade += 8 if (local_x + 2 * local_y) % 9 < 3 else -4
            row.extend((*[max(0, min(255, channel + shade)) for channel in base], 255))
        pixels.append(row)

    def chunk(kind, payload):
        return (struct.pack(">I", len(payload)) + kind + payload
                + struct.pack(">I", zlib.crc32(kind + payload)))

    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(b"".join(pixels), 9)) + chunk(b"IEND", b""))


def _bbmodel(name, vertices, faces, materials, texture, resolution, suffix):
    points = {f"v{index}": list(point) for index, point in enumerate(vertices)}
    surfaces = {}
    material_index = {key: index for index, key in enumerate(TILES)}
    for index, (face, material) in enumerate(zip(faces, materials)):
        uv0, uv1 = TILES[material]
        uv_corners = ((uv0 * 16, uv1 * 16), (uv0 * 16, (uv1 + 1) * 16),
                      ((uv0 + 1) * 16, (uv1 + 1) * 16), ((uv0 + 1) * 16, uv1 * 16))
        uv = {f"v{vertex}": [coordinate * resolution / 64 for coordinate in pair]
              for vertex, pair in zip(face, uv_corners)}
        surfaces[f"f{index}"] = {"vertices": [f"v{vertex}" for vertex in face],
                                  "texture": 0, "uv": uv}
    element_id = str(uuid.uuid5(uuid.NAMESPACE_URL, f"voidcraft/427/{name}/{suffix}"))
    texture_id = str(uuid.uuid5(uuid.NAMESPACE_URL, f"voidcraft/427/{texture}"))
    return {"meta": {"format_version": "5.0", "model_format": "free", "box_uv": False},
            "name": f"{name}_{suffix}" if suffix != "default" else name,
            "parent": "block/block", "resolution": {"width": resolution, "height": resolution},
            "elements": [{"name": f"{name} continuous shell", "type": "mesh", "uuid": element_id,
                          "origin": [0, 0, 0], "rotation": [0, 0, 0], "vertices": points,
                          "faces": surfaces}], "outliner": [element_id],
            "textures": [{"name": texture, "id": "0", "relative_path": texture,
                          "uuid": texture_id}]}


def author(name, destination):
    dest = Path(destination) / name
    dest.mkdir(parents=True, exist_ok=True)
    if name not in STATIONS:
        raise ValueError(f"unknown bridge console: {name}")
    resolution = 64
    budget = 96
    variants = {f"alert_{level}": {"model": f"{name}_alert_{level}.bbmodel",
                                   "textures": [f"{name}_alert_{level}.png"]}
                for level in range(1, 4)}
    manifest = {"namespace": "voidcraft", "name": name, "model": f"{name}.bbmodel",
                "textures": [f"{name}.png"], "resolution": resolution,
                "quad_budget": budget, "format": "voidcraft_mesh_v1", "variants": variants}
    manifest["facings"] = {direction: FACINGS[direction] for direction in HORIZONTAL}
    manifest["blockstates"] = {
        f"alert_level={level},facing={direction}":
        "default" if level == 0 else f"alert_{level}"
        for level in range(4) for direction in HORIZONTAL
    }
    (dest / "asset.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8", newline="\n")
    for suffix in ("default", *variants):
        variant = suffix if suffix != "default" else "default"
        variant_name = f"{name}_{suffix}" if suffix != "default" else name
        vertices, faces, materials = _mesh(name, variant)
        texture = f"{variant_name}.png"
        source_name = f"{variant_name}.bbmodel"
        model = _bbmodel(name, vertices, faces, materials, texture, resolution, suffix)
        (dest / source_name).write_text(json.dumps(model, indent=2) + "\n",
                                         encoding="utf-8", newline="\n")
        (dest / texture).write_bytes(_png(name, resolution, variant))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--destination", type=Path, required=True,
                        help="explicit source directory; never overwrites tracked art implicitly")
    parser.add_argument("--all", action="store_true", help="author all seven bridge monitors")
    parser.add_argument("names", nargs="*", choices=tuple(STATIONS))
    args = parser.parse_args()
    names = tuple(STATIONS) if args.all else args.names
    if not names:
        parser.error("choose a bridge monitor or --all")
    for name in names:
        author(name, args.destination)


if __name__ == "__main__":
    main()
