#!/usr/bin/env python3
"""Original Issue #426 authoring recipes. Editable .bbmodels are the exported source of record.

Run explicitly to replace the kit sources after changing a recipe; this is not a runtime dependency
or part of export. Mesh only exposed cuboid surfaces, retaining editable named face elements.
"""

import argparse
import itertools
import json
from pathlib import Path
import struct
import uuid
import zlib


ROOT = Path(__file__).resolve().parents[2]
DEST = ROOT / "art" / "blockbench"
SIDES = {"north": (2, -1), "south": (2, 1), "west": (0, -1),
         "east": (0, 1), "down": (1, -1), "up": (1, 1)}
FACINGS = {"north": {}, "east": {"y": 90}, "south": {"y": 180},
           "west": {"y": 270}, "up": {"x": 270}, "down": {"x": 90}}
GRADED = ("beam_mount", "phaser_array", "launcher_mount", "launcher_magazine", "pointdefense_mount",
          "thruster", "main_engine", "lift_engine", "power_storage", "reactor_core", "shield_emitter",
          "search_array", "survey_array", "jammer_array", "decoy_launcher")
PLAIN = ("spinal_mount", "spinal_mount_capital", "power_generator", "power_consumer",
         "power_breaker", "power_conduit")
IDS = tuple(sorted((*PLAIN, *(n + s for n, s in itertools.product(GRADED, ("", "_light", "_capital"))))))
DIRECTIONAL = ("beam_mount", "spinal_mount", "phaser_array", "launcher_mount", "pointdefense_mount",
               "thruster", "main_engine", "lift_engine", "search_array", "survey_array")
COLORS = {"power": (236, 175, 59), "reactor": (97, 222, 238), "shield": (119, 164, 245),
          "sensor": (101, 210, 180), "weapon": (229, 121, 78), "engine": (102, 196, 231),
          "ewar": (181, 149, 228), "socket": (168, 181, 193)}
QUAD_BUDGETS = {"power": 80, "reactor": 96, "shield": 64, "sensor": 80,
                "weapon": 80, "engine": 112, "ewar": 80, "socket": 32}


def family(name):
    if name.startswith("reactor"):
        return "reactor"
    if name.startswith("power"):
        return "power"
    if name.startswith("shield"):
        return "shield"
    if name.startswith(("search", "survey")):
        return "sensor"
    if name.startswith(("jammer", "decoy")):
        return "ewar"
    if name.startswith(("thruster", "main_engine", "lift_engine")):
        return "engine"
    if name == "mount_socket":
        return "socket"
    return "weapon"


def base_name(name):
    for suffix in ("_capital", "_light"):
        if name.endswith(suffix):
            return name[:-len(suffix)]
    return name


def geometry(name, opened=False):
    """Named, solid axis-aligned engineering parts; all units are Minecraft model units."""
    parts = []

    def box(label, lo, hi, material="metal"):
        parts.append((label, tuple(lo), tuple(hi), material))

    def ring(label, low, high, depth, thickness=2, material="rim"):
        box(label + " port", (low, low, 0), (low + thickness, high, depth), material)
        box(label + " starboard", (high - thickness, low, 0), (high, high, depth), material)
        box(label + " crown", (low + thickness, high - thickness, 0),
            (high - thickness, high, depth), material)
        box(label + " sill", (low + thickness, low, 0), (high - thickness, low + thickness, depth), material)

    kind = base_name(name)
    box("sealed mounting backplate", (0, 0, 13), (16, 16, 16), "metal")
    if kind in ("thruster", "main_engine", "lift_engine", "thruster_gimbal"):
        low, high = (3, 13) if kind == "thruster" else (1, 15)
        ring("nozzle shroud", low, high, 10, 2)
        box("recessed exhaust throat", (low + 2, low + 2, 10), (high - 2, high - 2, 13), "dark")
        for x in (0, 14):
            box("lateral cooling cheek", (x, 3, 5), (x + 2, 13, 13), "metal")
        if kind == "main_engine":
            for y in (3, 12):
                box("heat exchanger rib", (0, y, 8), (16, y + 1, 12), "rim")
        elif kind == "lift_engine":
            box("lift plenum upper", (4, 14, 4), (12, 16, 13), "accent")
            box("lift plenum lower", (4, 0, 4), (12, 2, 13), "accent")
            for x in (4, 11):
                box("lift throat guide", (x, 4, 8), (x + 1, 12, 10), "rim")
        elif kind == "thruster_gimbal":
            box("unactuated trunnion left", (0, 6, 4), (3, 10, 9), "accent")
            box("unactuated trunnion right", (13, 6, 4), (16, 10, 9), "accent")
        else:
            box("reaction jet feed", (6, 0, 8), (10, 3, 13), "accent")
    elif kind in ("beam_mount", "spinal_mount", "pointdefense_mount", "launcher_mount"):
        if kind == "launcher_mount":
            ring("launch tube mouth", 2, 14, 12, 2)
            box("launch tube closed breech", (4, 4, 11), (12, 12, 13), "dark")
            for y in (0, 14):
                box("tube latch rail", (5, y, 4), (11, y + 2, 13), "accent")
        elif kind == "pointdefense_mount":
            ring("interceptor barrel collar", 4, 12, 10, 2)
            box("recessed interceptor bore", (6, 6, 9), (10, 10, 10), "dark")
            box("traverse gear cover", (2, 1, 9), (14, 4, 13), "accent")
            box("tracking head", (6, 12, 7), (10, 15, 13), "light")
        elif kind == "spinal_mount":
            ring("spinal accelerator mouth", 1, 15, 13, 3)
            box("accelerator dark aperture", (4, 4, 12), (12, 12, 13), "dark")
            for x in (0, 14):
                box("accelerator service bus", (x, 3, 5), (x + 2, 13, 13), "accent")
        else:
            ring("beam aperture collar", 4, 12, 9, 1)
            box("collimator lens", (5, 5, 8), (11, 11, 9), "light")
            box("armored turret shoulder", (1, 2, 9), (15, 14, 13), "metal")
            box("traverse sill", (2, 0, 11), (14, 2, 13), "accent")
            box("upper cooling manifold", (3, 14, 9), (13, 16, 13), "rim")
    elif kind == "phaser_array":
        box("array bed", (1, 2, 7), (15, 14, 13), "metal")
        for x in (2.5, 6.5, 10.5):
            box("phase collimator", (x, 5, 1), (x + 3, 11, 7), "rim")
            box("phase lens", (x + 0.5, 6, 0), (x + 2.5, 10, 1), "light")
        box("array synchronizer", (3, 12, 4), (13, 14, 7), "accent")
    elif kind == "reactor_core":
        for x in (1, 13):
            box("reactor containment column", (x, 0, 3), (x + 2, 16, 13), "rim")
        box("reactor confined core", (5, 2, 4), (11, 14, 10), "light")
        for y in (1, 6, 11):
            box("containment induction band", (3, y, 2), (13, y + 2, 11), "metal")
        box("coolant manifold", (0, 0, 11), (16, 2, 13), "accent")
    elif kind == "power_storage":
        for y in (2, 6, 10):
            box("replaceable capacitor bank", (2, y, 3), (14, y + 3, 13), "metal")
            box("capacitor charge strip", (4, y + 1, 2), (12, y + 2, 3), "light")
        for x in (0, 14):
            box("battery isolation rail", (x, 1, 8), (x + 2, 15, 13), "accent")
    elif kind == "power_generator":
        box("auxiliary alternator", (3, 3, 3), (13, 13, 13), "metal")
        ring("alternator grille", 5, 11, 4, 1)
        for y in (1, 14):
            box("auxiliary service runner", (1, y, 7), (15, y + 1, 13), "accent")
        box("generator regulator", (0, 5, 8), (2, 11, 13), "light")
    elif kind == "power_consumer":
        box("load terminal enclosure", (2, 2, 4), (14, 14, 13), "metal")
        for x in (3, 7, 11):
            box("physical bus terminal", (x, 4, 1), (x + 2, 9, 4), "accent")
        box("meter housing", (4, 11, 2), (12, 13, 4), "dark")
        box("load meter band", (5, 11.5, 1.5), (11, 12.5, 2), "light")
    elif kind == "power_breaker":
        box("breaker insulated case", (2, 2, 4), (14, 14, 13), "metal")
        box("breaker slot", (4, 4, 2), (12, 12, 4), "dark")
        y = 9 if opened else 4
        box("committed breaker handle", (5, y, 0), (11, y + 3, 3), "accent")
        for x in (0, 14):
            box("breaker bus terminal", (x, 5, 8), (x + 2, 11, 13), "rim")
    elif kind == "power_conduit":
        parts.clear()
        box("sealed power sleeve", (5, 0, 5), (11, 16, 11), "metal")
        for y in (0, 7, 14):
            box("conduit compression collar", (4, y, 4), (12, y + 2, 12), "rim")
        box("conduit load witness", (6, 2, 4), (10, 14, 5), "light")
    elif kind == "shield_emitter":
        box("field generator foot", (2, 2, 10), (14, 14, 13), "metal")
        ring("shield focusing frame", 3, 13, 9, 2)
        box("field crystal", (6, 6, 5), (10, 10, 10), "light")
        for y in (0, 14):
            box("field service manifold", (5, y, 7), (11, y + 2, 13), "accent")
    elif kind in ("search_array", "survey_array"):
        box("sensor neck", (6, 6, 6), (10, 10, 13), "metal")
        if kind == "search_array":
            ring("search aperture rim", 1, 15, 4, 2)
            box("search radome", (3, 3, 4), (13, 13, 6), "dark")
            box("search feed horn", (7, 7, 1), (9, 9, 4), "light")
        else:
            for x in (1, 6, 11):
                box("survey interferometer head", (x, 2, 2), (x + 4, 14, 6), "rim")
                box("survey instrument face", (x + 1, 4, 1), (x + 3, 12, 2), "light")
            box("survey lateral baseline", (1, 7, 6), (15, 9, 9), "accent")
    elif kind == "jammer_array":
        for x in (2, 7, 12):
            box("interference radiator", (x, 1, 4), (x + 2, 15, 13), "rim")
            box("interference insulator", (x, 6, 2), (x + 2, 10, 4), "accent")
        box("jammer oscillator", (4, 6, 8), (12, 10, 13), "light")
    elif kind == "decoy_launcher":
        for x in (2, 9):
            box("decoy canister socket", (x, 3, 3), (x + 5, 13, 13), "metal")
            box("decoy exit latch", (x + 1, 5, 1), (x + 4, 11, 3), "accent")
        box("decoy firing interconnect", (4, 0, 8), (12, 2, 13), "rim")
    elif kind == "launcher_magazine":
        box("ordnance rack perimeter", (1, 1, 9), (15, 15, 13), "metal")
        for x in (2, 7, 12):
            box("physical ordnance cradle", (x, 2, 3), (x + 2, 14, 9), "rim")
        for y in (3, 10):
            box("ordnance safing clasp", (2, y, 1), (14, y + 2, 3), "accent")
        box("magazine status", (6, 14, 7), (10, 16, 9), "light")
    elif kind == "mount_socket":
        ring("passive mount collar", 0, 16, 13, 3)
        box("socket center register", (6, 6, 12), (10, 10, 13), "dark")
        for x in (1, 13):
            for y in (1, 13):
                box("socket fastener", (x, y, 0), (x + 2, y + 2, 2), "accent")
    else:
        raise ValueError("no authored geometry for " + name)
    if name.endswith("_capital"):
        box("capital reinforcement crest", (3, 14, 10), (13, 16, 13), "rim")
    elif name.endswith("_light"):
        box("light module lifting cleat", (6, 14, 10), (10, 15, 13), "accent")
    return parts


def surfaces(parts):
    """Split each face around adjacent volume, then merge its exposed rectangles into face slabs."""
    result = []
    for index, (label, lo, hi, material) in enumerate(parts):
        for direction, (axis, sign) in SIDES.items():
            plane = lo[axis] if sign < 0 else hi[axis]
            u, v = (a for a in range(3) if a != axis)
            blockers = []
            for other, (_, bottom, top, _) in enumerate(parts):
                if other == index:
                    continue
                blocks = ((bottom[axis] < plane <= top[axis]) if sign < 0
                          else (bottom[axis] <= plane < top[axis]))
                tied = ((bottom[axis] == plane if sign < 0 else top[axis] == plane)
                        and other < index)
                if not (blocks or tied):
                    continue
                rectangle = (max(lo[u], bottom[u]), min(hi[u], top[u]),
                             max(lo[v], bottom[v]), min(hi[v], top[v]))
                if rectangle[0] < rectangle[1] and rectangle[2] < rectangle[3]:
                    blockers.append(rectangle)
            us = sorted({lo[u], hi[u], *(x for b in blockers for x in b[:2])})
            vs = sorted({lo[v], hi[v], *(x for b in blockers for x in b[2:])})
            exposed = {(a, b) for a in range(len(us) - 1) for b in range(len(vs) - 1)
                       if not any(r[0] <= us[a] and r[1] >= us[a + 1] and
                                  r[2] <= vs[b] and r[3] >= vs[b + 1] for r in blockers)}
            while exposed:
                a, b = min(exposed)
                end_b = b + 1
                while (a, end_b) in exposed:
                    end_b += 1
                end_a = a + 1
                while all((end_a, y) in exposed for y in range(b, end_b)):
                    end_a += 1
                exposed.difference_update(itertools.product(range(a, end_a), range(b, end_b)))
                origin, end = list(lo), list(hi)
                origin[u], end[u] = us[a], us[end_a]
                origin[v], end[v] = vs[b], vs[end_b]
                origin[axis], end[axis] = ((plane, min(hi[axis], plane + 1 / 1024)) if sign < 0
                                          else (max(lo[axis], plane - 1 / 1024), plane))
                result.append((label + " " + direction, origin, end, direction, material))
    return result


def png(size, tone, condition, band=0):
    """Hand-authored brushed metal, recess, fastener, warning and service-light atlas tiles."""
    tile = size // 4
    palettes = {"metal": (55, 68, 82), "rim": (113, 131, 150), "dark": (12, 19, 27),
                "accent": tone, "light": tone, "warning": (232, 166, 50)}
    layout = ("metal", "rim", "dark", "accent", "light", "warning", "metal", "dark",
              "rim", "metal", "accent", "dark", "metal", "rim", "dark", "warning")
    rows = []
    for y in range(size):
        row = bytearray([0])
        for x in range(size):
            key = layout[(y // tile) * 4 + x // tile]
            tx, ty = x % tile, y % tile
            color = palettes[key]
            grain = ((x * 17 + y * 29 + x * y * 3) % 7) - 3
            edge = tx in (0, tile - 1) or ty in (0, tile - 1)
            fastener = key in ("metal", "rim") and tx in (2, tile - 3) and ty in (2, tile - 3)
            offset = -19 if edge else (28 if fastener else grain)
            if key == "light":
                if condition == "offline":
                    color = (24, 35, 45)
                elif condition == "damaged":
                    color = (218, 97, 57)
                elif band >= 2:
                    color = (245, 103, 51) if band == 3 else (242, 185, 68)
                offset += 13 if tx % 5 in (1, 2) else -10
            if key == "warning" and (tx + ty) % 8 < 4:
                color = (25, 31, 38)
            if key == "accent" and (ty in (tile // 2 - 1, tile // 2)):
                offset -= 55
            if condition == "damaged" and key in ("metal", "rim", "accent"):
                if abs(tx - ty) <= 1 or abs(tx - (tile - ty)) <= 1:
                    color, offset = (16, 18, 21), 0
                elif (x * 11 + y * 19) % 29 < 3:
                    color, offset = (136, 81, 50), 0
            row.extend((*[max(0, min(255, c + offset)) for c in color], 255))
        rows.append(row)

    def chunk(kind, payload):
        return struct.pack(">I", len(payload)) + kind + payload + struct.pack(">I", zlib.crc32(kind + payload))

    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(b"".join(rows), 9)) + chunk(b"IEND", b""))


def encoded(value):
    return (json.dumps(value, indent=2) + "\n").encode("utf-8")


def model(name, mesh, texture, resolution):
    tiles = {"metal": (0, 0), "rim": (1, 0), "dark": (2, 0), "accent": (3, 0),
             "light": (0, 1), "warning": (1, 1)}
    tile = resolution // 4
    elements = []
    for index, (label, origin, end, direction, material) in enumerate(mesh):
        x, y = tiles[material]
        face = {"uv": [x * tile, y * tile, (x + 1) * tile, (y + 1) * tile], "texture": 0}
        axis, sign = SIDES[direction]
        if (origin[axis] == 0 if sign < 0 else end[axis] == 16):
            face["cullface"] = direction
        elements.append({"name": label, "type": "cube", "uuid": str(uuid.uuid5(uuid.NAMESPACE_URL,
                         "voidcraft/426/" + name + "/" + str(index))), "from": origin, "to": end,
                         "faces": {direction: face}})
    return {"meta": {"format_version": "5.0", "model_format": "java_block", "box_uv": False},
            "name": name, "parent": "block/block", "resolution": {"width": resolution, "height": resolution},
            "elements": elements, "textures": [{"name": texture, "id": "0", "relative_path": texture,
             "uuid": str(uuid.uuid5(uuid.NAMESPACE_URL, "voidcraft/426/" + texture))}],
            "outliner": [e["uuid"] for e in elements]}


def author(name, source_only=False):
    directory = DEST / name
    directory.mkdir(parents=True, exist_ok=True)
    resolution = 64 if family(name) in ("engine", "reactor", "weapon") else 32
    manifest = {"namespace": "voidcraft", "name": name, "model": name + ".bbmodel",
                "textures": [name + "_kit.png"], "resolution": resolution,
                "quad_budget": QUAD_BUDGETS[family(name)],
                "variants": {}, "item_variant": "offline", "blockstates": {}}
    directional = name.startswith(DIRECTIONAL)
    if directional:
        manifest["facings"] = FACINGS
    conditions = ("active", "offline", "damaged")
    scalar = "heat" if name.startswith("reactor_core") else "load" if name == "power_conduit" else None
    bands = range(4) if scalar else range(2) if name == "power_breaker" else range(1)
    variants = {}
    for condition, band in itertools.product(conditions, bands):
        suffix = (condition if condition != "active" else "")
        if band:
            suffix = ((suffix + "_") if suffix else "") + ("open" if name == "power_breaker" else "band" + str(band))
        stem = name + ("_" + suffix if suffix else "")
        texture = stem + "_kit.png"
        mesh = surfaces(geometry(name, bool(band) if name == "power_breaker" else False))
        if len(mesh) > manifest["quad_budget"]:
            raise ValueError(name + " over quad budget: " + str(len(mesh)))
        (directory / (stem + ".bbmodel")).write_bytes(encoded(model(stem, mesh, texture, resolution)))
        (directory / texture).write_bytes(png(resolution, COLORS[family(name)], condition, band))
        variants[condition, band] = suffix or "default"
        if suffix:
            manifest["variants"][suffix] = {"model": stem + ".bbmodel", "textures": [texture]}
    for condition, band in itertools.product(conditions, bands):
        for facing in FACINGS if directional else (None,):
            properties = ["condition=" + condition]
            if facing:
                properties.append("facing=" + facing)
            if scalar:
                properties.append(scalar + "=" + str(band))
            if name == "power_breaker":
                properties.append("open=" + ("true" if band else "false"))
            manifest["blockstates"][",".join(properties)] = variants[condition, band]
    if source_only:
        manifest["source_only"] = True
    (directory / "asset.json").write_bytes(encoded(manifest))
    return {"id": name, "family": family(name), "resolution": resolution,
            "quad_budget": QUAD_BUDGETS[family(name)],
            "quads": len(mesh), "model_variants": len(variants), "source_only": source_only,
            "facing": "exhaust" if family(name) == "engine" else "boresight" if directional else "unoriented",
            "centerline_model_units": [8, 8, 8], "selection_collision": "existing full-cell block shape",
            "appearance": "committed operational condition; no firing or gimbal animation"}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--replace-sources", action="store_true", required=True,
                        help="explicitly overwrite the editable kit sources from these original recipes")
    parser.parse_args()
    rows = [author(name) for name in IDS]
    rows.extend(author(name, True) for name in ("mount_socket", "thruster_gimbal"))
    (Path(__file__).parent / "kit.json").write_bytes(encoded({"issue": 426, "assets": rows,
         "dense_mean_frame_budget_ms": 16.67, "dense_p95_frame_budget_ms": 25.0,
         "texture_note": "RGBA base level; per-export metrics and real block atlas add mip overhead",
         "design": "original industrial sealed chassis, recessed service machinery and axial apertures"}))
    print("Authored", len(rows), "editable assets; max quads", max(row["quads"] for row in rows))


if __name__ == "__main__":
    main()
