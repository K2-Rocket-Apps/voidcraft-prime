#!/usr/bin/env python3
"""Original sculpted prototype recipes; explicit destination, never automatic source replacement."""

import argparse
import importlib.util
import json
from pathlib import Path
import struct
import uuid
import zlib


ROOT = Path(__file__).resolve().parents[2]
TILES = {"metal": (0, 0), "rim": (1, 0), "dark": (2, 0), "accent": (3, 0), "light": (0, 1)}
FAMILY_SPEC = importlib.util.spec_from_file_location("sculpted_families", Path(__file__).with_name("sculpted_families.py"))
FAMILIES = importlib.util.module_from_spec(FAMILY_SPEC)
# Dataclass annotations need the normal import-module registration.
import sys
sys.modules[FAMILY_SPEC.name] = FAMILIES
FAMILY_SPEC.loader.exec_module(FAMILIES)


def geometry(name):
    if name not in ("main_engine", "phaser_array", "monitor_prototype"):
        vertices, faces, materials = FAMILIES.geometry(name)
        base = name.removesuffix("_capital").removesuffix("_light")
        if base in ("reactor_core", "power_generator", "power_storage", "shield_emitter"):
            # Proper rotation: the containment cylinder stands on its rear mounting cap.
            vertices = [[x, 16 - z, y] for x, y, z in vertices]
            materials = ["light" if material == "accent" else material for material in materials]
        if base == "power_conduit":
            # The existing authoritative load band must be visible on the connector collars.
            materials = ["light" if material == "rim" else material for material in materials]
        return vertices, faces, materials
    vertices, faces, materials = [], [], []

    def ring(z, xy):
        indices = list(range(len(vertices), len(vertices) + len(xy)))
        vertices.extend([[8 + x, 8 + y, z] for x, y in xy])
        return indices

    def join(a, b, material):
        for i in range(len(a)):
            j = (i + 1) % len(a)
            faces.append([a[i], b[i], b[j], a[j]])
            materials.append(material)

    def cap(loop, z, positive, material):
        center = len(vertices)
        vertices.append([8, 8, z])
        for i in range(len(loop)):
            j = (i + 1) % len(loop)
            faces.append([center, loop[i], loop[j]] if positive else [center, loop[j], loop[i]])
            materials.append(material)

    if name == "main_engine":
        unit = [(1, 0), (.75, .75), (0, 1), (-.75, .75),
                (-1, 0), (-.75, -.75), (0, -1), (.75, -.75)]
        profile = [(16, 5, "metal"), (13, 5, "metal"), (12, 6.25, "rim"),
                   (11, 6.25, "rim"), (10, 4, "metal"), (6, 4.5, "metal"),
                   (1, 7.25, "metal"), (0, 7, "rim"),
                   (0, 6.25, "dark"), (6, 3.5, "dark"), (10, 3, "light")]
        loops = [ring(z, [(x * radius, y * radius) for x, y in unit]) for z, radius, _ in profile]
        for i in range(len(loops) - 1):
            join(loops[i], loops[i + 1], profile[i][2])
        cap(loops[0], 16, True, "metal")
        cap(loops[-1], 10, False, "light")
    else:
        if name == "phaser_array":
            profile = [(16, 7, 6, 1, "rim"), (14, 7, 6, 1, "metal"),
                       (12, 3, 2, .75, "dark"), (9, 3, 2, .75, "metal"),
                       (5, 7, 3, .75, "metal"), (1, 7, 2.5, .75, "rim"),
                       (0, 6, 1.5, .5, "light")]
            front_material = "light"
        elif name == "monitor_prototype":
            profile = [(10, 1, 1, .25, "dark"), (7, 1, 1, .25, "dark"),
                       (6, 7.25, 4.25, .25, "metal"), (5.25, 7.25, 4.25, .25, "rim"),
                       (5, 7, 4, .25, "dark")]
            front_material = "dark"
        else:
            raise ValueError(f"No approved sculpted prototype: {name}")
        loops = []
        for z, rx, ry, bevel, _ in profile:
            xy = [(rx, ry - bevel), (rx - bevel, ry), (-rx + bevel, ry), (-rx, ry - bevel),
                  (-rx, -ry + bevel), (-rx + bevel, -ry), (rx - bevel, -ry), (rx, -ry + bevel)]
            loops.append(ring(z, xy))
        for i in range(len(loops) - 1):
            join(loops[i], loops[i + 1], profile[i][4])
        cap(loops[0], profile[0][0], True, "metal")
        cap(loops[-1], profile[-1][0], False, front_material)
    return vertices, faces, materials


def texture(condition, engine, resolution=64, band=0, opened=False, family=""):
    """A small original pale-alloy/graphite atlas, with state-derived lens treatment."""
    size, tile = resolution, resolution // 4
    tint = (75, 183, 225) if engine else (243, 170, 81)
    tint = {"reactor_core": (149, 135, 232), "power_generator": (81, 186, 225),
            "power_storage": (104, 199, 138), "shield_emitter": (86, 202, 222),
            "search_array": (119, 204, 157), "survey_array": (119, 204, 157),
            "jammer_array": (178, 128, 218)}.get(family, tint)
    if band:
        tint = ((230, 186, 68), (240, 124, 45), (236, 61, 45))[band - 1]
    if opened:
        tint = (212, 73, 63)
    accent = tint if condition == "active" else tuple(channel // 2 for channel in tint)
    palette = {"metal": (169, 178, 184), "rim": (103, 116, 128), "dark": (20, 28, 35),
               "accent": accent, "light": tint if condition == "active" else (43, 51, 60)}
    layout = ["metal", "rim", "dark", "accent", "light"] + ["metal"] * 11
    rows = []
    for y in range(size):
        row = bytearray([0])
        for x in range(size):
            key = layout[(y // tile) * 4 + x // tile]
            tx, ty = (x % tile) * 16 // tile, (y % tile) * 16 // tile
            color = palette[key]
            offset = ((x * 13 + y * 7) % 5) - 2
            if key == "metal" and ty in (3, 12):
                offset -= 8
            if key == "rim" and tx in (1, 14):
                offset += 24
            if key == "metal" and tx in (2, 13) and ty in (2, 13):
                color, offset = (53, 64, 73), 0
            if key == "metal" and 4 <= tx <= 11 and 4 <= ty <= 11:
                if family == "power_generator" and ty % 2 == 0:
                    color, offset = (38, 47, 54), 0
                elif family == "reactor_core" and tx in (4, 5, 10, 11):
                    color, offset = (42, 50, 58), 0
                elif family == "power_storage" and tx in (4, 5) and ty % 3 != 0:
                    color, offset = palette["light"], 0
            if key == "dark" and family == "launcher_magazine" and ty in (1, 14):
                color, offset = ((183, 151, 64) if (tx + ty) % 6 < 3 else (33, 39, 44)), 0
            if key == "light":
                # A functional inset occupies the center; its surrounding face is a metal bezel.
                if not (3 <= tx <= 12 and 5 <= ty <= 10):
                    color = palette["rim"]
                    offset -= 8
                else:
                    offset += 25 if condition == "active" else -12
                if opened and 7 <= tx <= 8:
                    color, offset = (21, 26, 30), 0
            if condition == "damaged" and abs(tx - ty) <= 1:
                color, offset = (33, 31, 29), 0
            row.extend((*[max(0, min(255, channel + offset)) for channel in color], 255))
        rows.append(row)

    def chunk(kind, payload):
        return struct.pack(">I", len(payload)) + kind + payload + struct.pack(">I", zlib.crc32(kind + payload))

    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(b"".join(rows), 9)) + chunk(b"IEND", b""))


def model(name, vertices, faces, materials, texture_name, resolution=64):
    surfaces = {}
    for index, (face, material) in enumerate(zip(faces, materials)):
        tx, ty = TILES[material]
        coordinates = [vertices[i] for i in face]
        # Caps use continuous planar UVs across their triangulation; loft bands use a rectangular tile.
        if len(face) == 3:
            spans = [max(point[axis] for point in coordinates) - min(point[axis] for point in coordinates)
                     for axis in range(3)]
            axes = [axis for axis in range(3) if axis != min(range(3), key=lambda axis: spans[axis])]
            uv = [[tx * 16 + point[axes[0]], ty * 16 + 16 - point[axes[1]]] for point in coordinates]
        else:
            uv = [[tx * 16, ty * 16], [tx * 16, (ty + 1) * 16],
                  [(tx + 1) * 16, (ty + 1) * 16], [(tx + 1) * 16, ty * 16]]
        surfaces[f"f{index}"] = {"vertices": [f"v{i}" for i in face], "texture": 0,
                                "uv": {f"v{i}": [value * resolution / 64 for value in pair]
                                       for i, pair in zip(face, uv)}}
    uid = str(uuid.uuid5(uuid.NAMESPACE_URL, "voidcraft/426/sculpted/" + name))
    element = {"name": "continuous sculpted shell", "type": "mesh", "uuid": uid,
               "origin": [0, 0, 0], "rotation": [0, 0, 0],
               "vertices": {f"v{i}": point for i, point in enumerate(vertices)}, "faces": surfaces}
    return {"meta": {"format_version": "5.0", "model_format": "free", "box_uv": False},
            "name": name, "parent": "block/block", "resolution": {"width": resolution, "height": resolution},
            "elements": [element], "outliner": [uid],
            "textures": [{"name": texture_name, "id": "0", "relative_path": texture_name,
                          "uuid": str(uuid.uuid5(uuid.NAMESPACE_URL, "voidcraft/426/sculpted/" + texture_name))}]}


def author(name, destination):
    vertices, faces, materials = geometry(name)
    directory = Path(destination) / name
    directory.mkdir(parents=True, exist_ok=True)
    if name == "monitor_prototype":
        manifest = {"namespace": "voidcraft", "name": name, "model": name + ".bbmodel",
                    "textures": [name + "_kit.png"], "resolution": 64, "quad_budget": 80,
                    "source_only": True, "variants": {}}
    else:
        manifest = json.loads((ROOT / "art/blockbench" / name / "asset.json").read_text(encoding="utf-8"))
    manifest["format"] = "voidcraft_mesh_v1"
    variants = {"default": {"model": manifest["model"], "textures": manifest["textures"]},
                **manifest.get("variants", {})}
    resolution = manifest["resolution"]
    for variant, settings in variants.items():
        condition = "damaged" if variant.startswith("damaged") else "offline" if variant.startswith("offline") else "active"
        band = int(variant[-1]) if variant[-5:-1] == "band" else 0
        opened = variant.endswith("open")
        full_name = Path(settings["model"]).stem
        if len(settings["textures"]) != 1:
            raise ValueError("sculpted authoring requires one existing atlas per appearance")
        texture_name = settings["textures"][0]
        (directory / texture_name).write_bytes(texture(condition, "engine" in name or "thruster" in name,
                                                       resolution, band, opened,
                                                       name.removesuffix("_capital").removesuffix("_light")))
        (directory / settings["model"]).write_text(
            json.dumps(model(full_name, vertices, faces, materials, texture_name, resolution), indent=2) + "\n",
            encoding="utf-8", newline="\n")
    (directory / "asset.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8", newline="\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--destination", type=Path, required=True)
    parser.add_argument("--all", action="store_true", help="author every existing machinery kit source")
    args = parser.parse_args()
    names = [asset["id"] for asset in json.loads((ROOT / "art/machinery-kit/kit.json").read_text())["assets"]] \
        if args.all else ("main_engine", "phaser_array", "monitor_prototype")
    for name in names:
        author(name, args.destination)


if __name__ == "__main__":
    main()
