#!/usr/bin/env python3
"""Generate the ADR-0128 chairs: the Conn seat and the Captain's command chair.

Both are two-cell chairs built from unrotated cubes (the pipeline's java_block subset): a seat block, which carries
the station, and a backrest block above it. Each is drawn for a chair whose occupant looks north (-Z) with the back
at +Z; the blockstate turns them. Faces another cube of the same half
covers are left out, every face on a cell boundary declares its cullface, and the result is checked by the asset
pipeline itself, so nothing this script writes can be exported unless the pipeline accepts it.

    python3 art/command-seat/author_seats.py --destination art/blockbench
"""

import argparse
import json
from pathlib import Path
import struct
import sys
import uuid
import zlib

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))
import asset_pipeline  # noqa: E402  (the pipeline's own coverage proof decides which faces are hidden)

RESOLUTION = 128
TILE = 32  # a 4 x 4 grid of 32-pixel material tiles
QUAD_BUDGET = 260
HORIZONTAL = ("north", "east", "south", "west")
FACINGS = {"north": {}, "east": {"y": 90}, "south": {"y": 180}, "west": {"y": 270}}
DIRECTIONS = ("north", "east", "south", "west", "up", "down")

# Material tiles: (column, row) in the 4 x 4 atlas.
TILES = {
    "shell": (0, 0), "trim": (1, 0), "dark": (2, 0), "accent": (3, 0),
    "padding": (0, 1), "strap": (1, 1), "vent": (2, 1), "lens": (3, 1),
    "keypad": (0, 2), "grip": (1, 2), "screen": (2, 2), "brass": (3, 2),
    "quilt": (0, 3), "ring": (1, 3), "rubber": (2, 3), "seam": (3, 3),
}


def b(x0, y0, z0, x1, y1, z1, material, name, faces=None):
    """One cube in the north-facing chair's own cell, 0..16 on every axis."""
    return {"from": [x0, y0, z0], "to": [x1, y1, z1], "material": material, "name": name,
            "faces": faces or {}}


def lower_half(kind):
    """The plinth, column, seat pan, bolsters, armrests and the foot of the backrest."""
    parts = [
        # Octagonal plinth: two crossed slabs and a chamfered cap, ringed by the projector strip.
        b(3, 0, 2, 13, 1.5, 14, "shell", "plinth long"),
        b(2, 0, 3, 14, 1.5, 13, "shell", "plinth wide"),
        b(3.5, 1.5, 3.5, 12.5, 2, 12.5, "trim", "plinth cap"),
        b(2.5, 1.5, 3, 3, 1.75, 13, "ring", "projector ring west"),
        b(13, 1.5, 3, 13.5, 1.75, 13, "ring", "projector ring east"),
        b(3, 1.5, 2.5, 13, 1.75, 3, "ring", "projector ring north"),
        b(3, 1.5, 13, 13, 1.75, 13.5, "ring", "projector ring south"),
        # Swivel column with a hydraulic collar.
        b(6.5, 2, 6.5, 9.5, 5, 9.5, "dark", "column"),
        b(5.75, 4, 5.75, 10.25, 5, 10.25, "trim", "collar"),
        b(6, 2, 6, 10, 2.5, 10, "trim", "column foot"),
        # Seat frame and pan.
        b(1.5, 5, 1.5, 14.5, 6.75, 14.5, "shell", "seat frame"),
        b(2, 6.75, 2, 14, 7.25, 14, "seam", "seat seam"),
        b(2.5, 7.25, 1.5, 13.5, 8.5, 12.5, "quilt", "cushion"),
        b(2.5, 6.25, 0.75, 13.5, 8, 1.5, "padding", "waterfall edge"),
        # Raised side bolsters.
        b(1.5, 7.25, 2, 2.75, 9.75, 12.5, "padding", "bolster west"),
        b(13.25, 7.25, 2, 14.5, 9.75, 12.5, "padding", "bolster east"),
        # Armrest supports and arms.
        b(0.25, 6.75, 7, 1.5, 10, 11, "shell", "arm support west"),
        b(14.5, 6.75, 7, 15.75, 10, 11, "shell", "arm support east"),
        b(0, 10, 2, 1.75, 11, 13.5, "padding", "arm west"),
        b(14.25, 10, 2, 16, 11, 13.5, "padding", "arm east"),
        b(0, 9.5, 1, 1.75, 10.5, 2, "trim", "arm cap west"),
        b(14.25, 9.5, 1, 16, 10.5, 2, "trim", "arm cap east"),
        # Footrest bar.
        b(3, 2, 0, 13, 3, 1, "trim", "footrest"),
        b(7, 2, 1, 9, 2.75, 6.5, "dark", "footrest strut"),
        # The foot of the backrest, which rises into the upper half.
        b(2, 7.25, 13, 14, 16, 15.5, "shell", "back shell low"),
        b(3, 8.5, 12.5, 13, 16, 13, "padding", "back pad low"),
        b(1.5, 9, 12.5, 2.5, 16, 15, "trim", "back wing low west"),
        b(13.5, 9, 12.5, 14.5, 16, 15, "trim", "back wing low east"),
        b(6, 5, 15.5, 10, 16, 16, "vent", "rear spine low"),
        b(4, 3, 14.5, 12, 5, 15.25, "dark", "rear brace"),
    ]
    if kind == "conn_seat":
        parts += [
            # Throttle grip on the left arm (the occupant's left is +X when facing -Z; ADR-0062 port is +X).
            b(14.5, 11, 3, 15.75, 12, 6, "dark", "throttle quadrant"),
            b(14.75, 12, 3.75, 15.5, 14, 4.75, "grip", "throttle handle"),
            b(14.5, 14, 3.5, 15.75, 14.75, 5, "accent", "throttle thumb pad"),
            # Flight stick on the right arm.
            b(0.25, 11, 2.5, 1.5, 11.75, 5, "dark", "stick gimbal"),
            b(0.5, 11.75, 3.25, 1.25, 14.5, 4.25, "grip", "stick shaft"),
            b(0.25, 14.5, 3, 1.5, 15.5, 4.75, "rubber", "stick head"),
            b(0.5, 15.5, 3.5, 1.25, 16, 4.25, "accent", "stick trigger hat"),
            # Arm consoles behind the grips.
            b(0.125, 11, 6, 1.625, 11.5, 12, "keypad", "arm keys west"),
            b(14.375, 11, 7, 15.875, 11.5, 12, "keypad", "arm keys east"),
        ]
    else:
        parts += [
            # The Captain's arm consoles: two keypads and a status screen on each arm.
            b(0.125, 11, 1.5, 1.625, 11.5, 6, "keypad", "arm keys west"),
            b(14.375, 11, 1.5, 15.875, 11.5, 6, "keypad", "arm keys east"),
            b(0.25, 11, 6.5, 1.5, 13, 7, "screen", "arm screen west"),
            b(14.5, 11, 6.5, 15.75, 13, 7, "screen", "arm screen east"),
            b(0.125, 11, 8, 1.625, 11.25, 12.5, "brass", "arm inlay west"),
            b(14.375, 11, 8, 15.875, 11.25, 12.5, "brass", "arm inlay east"),
        ]
    return parts


def upper_half(kind):
    """The backrest, lumbar bands, harness, headrest, emitter crown and rear spine."""
    parts = [
        b(2, 0, 13, 14, 10, 15.5, "shell", "back shell"),
        b(3, 0, 12.5, 13, 9, 13, "padding", "back pad"),
        b(3.5, 1.5, 12.25, 12.5, 2.25, 12.5, "quilt", "lumbar band low"),
        b(3.5, 3.75, 12.25, 12.5, 4.5, 12.5, "quilt", "lumbar band mid"),
        b(3.5, 6, 12.25, 12.5, 6.75, 12.5, "quilt", "lumbar band high"),
        b(1.5, 0, 12.5, 2.5, 8, 15, "trim", "back wing west"),
        b(13.5, 0, 12.5, 14.5, 8, 15, "trim", "back wing east"),
        b(1.75, 8, 12.75, 2.75, 10, 15, "shell", "shoulder west"),
        b(13.25, 8, 12.75, 14.25, 10, 15, "shell", "shoulder east"),
        # Harness straps over the pad, with buckles.
        b(4.5, 1, 12, 5.5, 9, 12.5, "strap", "harness west"),
        b(10.5, 1, 12, 11.5, 9, 12.5, "strap", "harness east"),
        b(4.25, 3, 11.75, 5.75, 4, 12, "trim", "buckle west"),
        b(10.25, 3, 11.75, 11.75, 4, 12, "trim", "buckle east"),
        # Tapered top and headrest with wings.
        b(3, 10, 13, 13, 11.5, 15.25, "shell", "back crown"),
        b(4, 11.5, 13, 12, 15, 15, "shell", "headrest shell"),
        b(4.5, 11.75, 12.25, 11.5, 14.75, 13, "padding", "headrest pad"),
        b(3, 12, 12.5, 4, 15, 14.5, "padding", "headrest wing west"),
        b(12, 12, 12.5, 13, 15, 14.5, "padding", "headrest wing east"),
        # The emitter crown: two lenses that light first when the holograms boot.
        b(3.25, 15, 13, 4.5, 16, 14.25, "lens", "emitter lens west"),
        b(11.5, 15, 13, 12.75, 16, 14.25, "lens", "emitter lens east"),
        b(7, 15, 13.5, 9, 15.5, 15, "accent", "crown light"),
        # Rear spine, vents and conduit, seen by the crew behind the chair.
        b(6, 0, 15.5, 10, 10, 16, "vent", "rear spine"),
        b(7.25, 10, 15.25, 8.75, 12.5, 16, "dark", "conduit"),
        b(5, 2, 15.5, 6, 8, 15.75, "accent", "status strip west"),
        b(10, 2, 15.5, 11, 8, 15.75, "accent", "status strip east"),
    ]
    if kind == "command_chair":
        parts += [
            b(6.5, 13, 15, 9.5, 14.5, 15.5, "brass", "command crest"),
            b(2.75, 9.5, 12.5, 3.25, 10, 15, "brass", "trim line west"),
            b(12.75, 9.5, 12.5, 13.25, 10, 15, "brass", "trim line east"),
        ]
    return parts


def _boundary_direction(origin, end, direction):
    return asset_pipeline._boundary(origin, end, direction)


def _uv(material, origin, end, direction):
    """A sub-rectangle of the material's tile, at a constant two texels per model unit."""
    column, row = TILES[material]
    axis = {"west": 0, "east": 0, "down": 1, "up": 1, "north": 2, "south": 2}[direction]
    u_axis, v_axis = [coordinate for coordinate in range(3) if coordinate != axis]
    if axis == 1:
        u_axis, v_axis = 0, 2
    width = min(TILE, max(1.0, (end[u_axis] - origin[u_axis]) * 2))
    height = min(TILE, max(1.0, (end[v_axis] - origin[v_axis]) * 2))
    u0 = column * TILE + (TILE - width) / 2
    v0 = row * TILE + (TILE - height) / 2
    return [u0, v0, u0 + width, v0 + height]


def _elements(parts, seed):
    elements = []
    for index, part in enumerate(parts):
        element = {
            "name": part["name"], "type": "cube",
            "uuid": str(uuid.uuid5(uuid.NAMESPACE_URL, f"voidcraft/adr-0124/{seed}/{index}")),
            "from": part["from"], "to": part["to"], "faces": {},
        }
        for direction in DIRECTIONS:
            element["faces"][direction] = {"uv": _uv(part["material"], part["from"], part["to"], direction),
                                           "texture": 0}
        elements.append(element)
    # Leave out every face another cube's volume covers: invisible, and refused by the pipeline if emitted.
    candidates = tuple(range(len(elements)))
    for index, element in enumerate(elements):
        for direction in DIRECTIONS:
            if asset_pipeline._covered(elements, index, element["from"], element["to"], direction, candidates):
                element["faces"][direction] = {"uv": element["faces"][direction]["uv"], "texture": None}
            elif _boundary_direction(element["from"], element["to"], direction):
                element["faces"][direction]["cullface"] = direction
    return elements


def _png(variant, kind):
    """The 128-pixel atlas: gunmetal shell, titanium trim, quilted padding, emissive accents tinted by alert."""
    size = RESOLUTION
    tint = {"alert_0": (88, 214, 238), "alert_1": (88, 214, 238), "alert_2": (236, 178, 74),
            "alert_3": (236, 82, 76)}[variant]
    if kind == "command_chair" and variant in ("alert_0", "alert_1"):
        tint = (120, 200, 255)
    base = {
        "shell": (44, 49, 56), "trim": (142, 152, 162), "dark": (20, 25, 31), "accent": tint,
        "padding": (42, 45, 51), "strap": (58, 63, 71), "vent": (26, 30, 36), "lens": tint,
        "keypad": (22, 28, 34), "grip": (36, 38, 42), "screen": (16, 22, 30), "brass": (196, 160, 92),
        "quilt": (48, 51, 58), "ring": tint, "rubber": (30, 31, 34), "seam": (70, 74, 82),
    }
    order = {position: material for material, position in TILES.items()}
    rows = []
    for y in range(size):
        row = bytearray([0])
        for x in range(size):
            material = order[(x // TILE, y // TILE)]
            lx, ly = x % TILE, y % TILE
            r, g, bl = base[material]
            shade = ((x * 13 + y * 7) % 5) - 2
            if material == "shell":
                if ly in (7, 23) or lx in (15,):
                    shade -= 14  # machined panel lines
                if ly in (8, 24):
                    shade += 8
            elif material == "trim":
                shade += (lx * 3) % 9 - 4  # brushed grain
            elif material in ("quilt", "padding"):
                diamond = (lx + ly) % 8 == 0 or (lx - ly) % 8 == 0
                shade += -16 if diamond else (6 if (lx + ly) % 8 == 4 else 0)
            elif material == "strap":
                if lx in (2, TILE - 3):
                    shade += 18  # stitching
            elif material == "vent":
                shade += -12 if ly % 4 < 2 else 6
            elif material in ("accent", "ring"):
                shade += 20 if (lx + 2 * ly) % 9 < 3 else 0
            elif material == "lens":
                dx, dy = lx - TILE / 2 + 0.5, ly - TILE / 2 + 0.5
                distance = (dx * dx + dy * dy) ** 0.5
                glow = max(0.0, 1.0 - distance / (TILE / 2))
                r, g, bl = (int(r + (255 - r) * glow * 0.8), int(g + (255 - g) * glow * 0.8),
                            int(bl + (255 - bl) * glow * 0.8))
            elif material == "keypad":
                if (lx % 6 in (1, 2, 3, 4)) and (ly % 6 in (1, 2, 3, 4)):
                    r, g, bl = (int(tint[0] * 0.55), int(tint[1] * 0.55), int(tint[2] * 0.55))
            elif material == "screen":
                if ly % 4 == 1 and 3 < lx < TILE - 4 and (lx * 7 + ly) % 11 < 7:
                    r, g, bl = tint
            elif material == "seam":
                shade += 10 if ly % 3 == 0 else -6
            rows_value = (max(0, min(255, r + shade)), max(0, min(255, g + shade)),
                          max(0, min(255, bl + shade)), 255)
            row.extend(rows_value)
        rows.append(row)

    def chunk(kind_tag, payload):
        return (struct.pack(">I", len(payload)) + kind_tag + payload
                + struct.pack(">I", zlib.crc32(kind_tag + payload)))

    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(b"".join(rows), 9)) + chunk(b"IEND", b""))


def _bbmodel(name, elements, texture):
    return {
        "meta": {"format_version": "5.0", "model_format": "java_block", "box_uv": False},
        "name": name, "parent": "block/block",
        "resolution": {"width": RESOLUTION, "height": RESOLUTION},
        "elements": elements, "outliner": [element["uuid"] for element in elements],
        "textures": [{"name": texture, "id": "0", "relative_path": texture,
                      "uuid": str(uuid.uuid5(uuid.NAMESPACE_URL, f"voidcraft/adr-0124/{texture}"))}],
    }


def _write_asset(name, parts, kind, destination):
    """One block's asset: its default model, three alert variants, and the facing x alert lattice."""
    dest = Path(destination) / name
    dest.mkdir(parents=True, exist_ok=True)
    variants = {}
    for level in range(4):
        model_name = name if level == 0 else f"{name}_alert_{level}"
        texture = f"{model_name}.png"
        elements = _elements(parts, name)
        (dest / f"{model_name}.bbmodel").write_text(
            json.dumps(_bbmodel(model_name, elements, texture), indent=2) + "\n",
            encoding="utf-8", newline="\n")
        (dest / texture).write_bytes(_png(f"alert_{level}", kind))
        if level:
            variants[f"alert_{level}"] = {"model": f"{model_name}.bbmodel", "textures": [texture]}
    blockstates = {f"alert_level={level},facing={direction}": "default" if level == 0 else f"alert_{level}"
                   for level in range(4) for direction in HORIZONTAL}
    manifest = {"namespace": "voidcraft", "name": name, "model": f"{name}.bbmodel",
                "textures": [f"{name}.png"], "resolution": RESOLUTION, "quad_budget": QUAD_BUDGET,
                "variants": variants, "facings": {d: FACINGS[d] for d in HORIZONTAL},
                "blockstates": blockstates}
    (dest / "asset.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8", newline="\n")


def author(kind, destination):
    """A chair is two blocks: the seat (which carries the station) and its backrest above it."""
    if kind not in ("conn_seat", "command_chair"):
        raise ValueError(f"unknown chair: {kind}")
    _write_asset(kind, lower_half(kind), kind, destination)
    _write_asset(f"{kind}_back", upper_half(kind), kind, destination)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--destination", type=Path, required=True,
                        help="explicit source directory; never overwrites tracked art implicitly")
    args = parser.parse_args()
    for kind in ("conn_seat", "command_chair"):
        author(kind, args.destination)


if __name__ == "__main__":
    main()
