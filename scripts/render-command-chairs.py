#!/usr/bin/env python3
"""Builds the shipped command-chair block models from the approved design (scripts/chair_design.py).

The owner approved the chairs as the box model `chair_design` draws (master plan section 6.2). This turns those same
boxes into the Blockbench sources `scripts/asset_pipeline.py` exports, so the game's chair is the approved chair:

- each box becomes one unrotated cube, in model pixels (16 to a block), with the occupant looking north as every
  block model does (the blockstate turns it to the chair's facing);
- a box that crosses the line between the two blocks is split there, and the face on the split is left out, because
  it lies inside the chair;
- every face another cube covers is left out too (the pipeline's own occlusion proof decides which), every face on the
  cell's boundary carries its cullface, and the quad budget is the count that results;
- the textures are painted here: brushed titanium, gunmetal with panel lines, quilted charcoal upholstery, webbing,
  black rubber, and the emissive strips, which take the alert level's colour (cyan, cyan, amber, red).

It writes art/blockbench/{conn_seat,conn_seat_back,command_chair,command_chair_back}/; run
`python3 scripts/asset_pipeline.py export` afterwards to rebuild the game's models.

Usage: python3 scripts/render-command-chairs.py   (from the repository root; needs Pillow)
"""
import json
import os
import random
import sys
import uuid
import zlib

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import asset_pipeline  # noqa: E402
import chair_design as design  # noqa: E402

ART = os.path.join(HERE, "..", "art", "blockbench")
RESOLUTION = 128
TILE = 32
DIRECTIONS = ("north", "east", "south", "west", "up", "down")

# The alert levels' emissive colour, as the interim chairs and the consoles carry it: levels 0 and 1 the hologram
# cyan, 2 amber, 3 red.
ALERT_COLOURS = {0: (56, 225, 255), 1: (56, 225, 255), 2: (255, 179, 71), 3: (255, 77, 94)}

# Which tile of the texture each design colour paints.
TILE_OF = {design.GUNMETAL: 0, design.TITANIUM: 1, design.CUSHION: 2, design.STRAP: 3, design.DARK: 4}
EMISSIVE_TILE = 5
AMBER_TILE = 6


def tile_for(colour, emissive):
    if emissive:
        return AMBER_TILE if colour == design.AMBER else EMISSIVE_TILE
    return TILE_OF[colour]


# ------------------------------------------------------------------------------------------------- the textures

def clamp(value):
    return max(0, min(255, int(round(value))))


def shade(rgb, delta):
    return tuple(clamp(c + delta) for c in rgb)


def paint_tile(image, index, painter):
    ox, oy = (index % 4) * TILE, (index // 4) * TILE
    rng = random.Random(1000 + index)
    for y in range(TILE):
        for x in range(TILE):
            image.putpixel((ox + x, oy + y), painter(x, y, rng) + (255,))


def gunmetal(x, y, rng):
    rgb = shade(design.GUNMETAL, rng.randint(-3, 3) - y * 0.12)
    if y % 16 == 0 or x % 16 == 0:
        return shade(design.GUNMETAL, -18)
    if y % 16 == 1 or x % 16 == 1:
        return shade(design.GUNMETAL, 12)
    if (x % 16, y % 16) in ((3, 3), (12, 3), (3, 12), (12, 12)):
        return shade(design.TITANIUM, -20)
    return rgb


def titanium(x, y, rng):
    streak = (zlib.crc32(bytes([y])) % 13) - 6
    return shade(design.TITANIUM, streak + rng.randint(-4, 4))


def cushion(x, y, rng):
    if (x + y) % 8 == 0 or (x - y) % 8 == 0:
        return shade(design.CUSHION, -16)
    # A soft rise in the middle of each quilted diamond.
    u, v = (x + y) % 8 - 4, (x - y) % 8 - 4
    rise = 6 - (abs(u) + abs(v))
    return shade(design.CUSHION, rise * 1.5 + rng.randint(-2, 2))


def strap(x, y, rng):
    return shade(design.STRAP, (6 if (x + (y // 2)) % 2 == 0 else -4) + rng.randint(-2, 2))


def dark(x, y, rng):
    return shade(design.DARK, rng.randint(-3, 3))


def glow(colour):
    def painter(x, y, rng):
        # Bright, nearly white at the centre of the strip, the alert colour toward its edges.
        d = max(abs(x - 15.5), abs(y - 15.5)) / 16.0
        mix = max(0.0, 0.55 - d * 0.6)
        return tuple(clamp(c + (255 - c) * mix) for c in colour)
    return painter


def texture(level):
    image = Image.new("RGBA", (RESOLUTION, RESOLUTION), (0, 0, 0, 0))
    for index, painter in enumerate((gunmetal, titanium, cushion, strap, dark)):
        paint_tile(image, index, painter)
    paint_tile(image, EMISSIVE_TILE, glow(ALERT_COLOURS[level]))
    paint_tile(image, AMBER_TILE, glow(design.AMBER))
    return image


# --------------------------------------------------------------------------------------------------- the geometry

def snap(value):
    return round(value * 16) / 16


def to_pixels(part, half):
    """The part of one design box inside one half, in model pixels, and the faces it leaves out (a split's)."""
    x0, y0, z0, x1, y1, z1, colour, emissive = part
    lo, hi = (0.0, 1.0) if half == 0 else (1.0, 2.0)
    if y1 <= lo or y0 >= hi:
        return None
    omit = set()
    if y0 < lo:
        omit.add("down")
    if y1 > hi:
        omit.add("up")
    ys = max(y0, lo) - lo, min(y1, hi) - lo
    origin = [snap(8 + x0 * 16), snap(ys[0] * 16), snap(8 - z1 * 16)]
    end = [snap(8 + x1 * 16), snap(ys[1] * 16), snap(8 - z0 * 16)]
    for axis in range(3):
        origin[axis] = min(max(origin[axis], 0.0), 16.0)
        end[axis] = min(max(end[axis], 0.0), 16.0)
        if end[axis] - origin[axis] < 0.125:
            # The design's thinnest parts (the lit keypads) still need a face to show.
            centre = (origin[axis] + end[axis]) / 2
            origin[axis] = max(0.0, centre - 0.0625)
            end[axis] = min(16.0, origin[axis] + 0.125)
    return origin, end, tile_for(colour, emissive), omit


def face_size(origin, end, direction):
    dx, dy, dz = (end[i] - origin[i] for i in range(3))
    return {"north": (dx, dy), "south": (dx, dy), "east": (dz, dy), "west": (dz, dy),
            "up": (dx, dz), "down": (dx, dz)}[direction]


def uv_for(tile, origin, end, direction, salt):
    width, height = face_size(origin, end, direction)
    span_u = min(TILE, max(0.5, width * 2))
    span_v = min(TILE, max(0.5, height * 2))
    room_u, room_v = TILE - span_u, TILE - span_v
    u = (salt % 97) / 97.0 * room_u
    v = (salt // 97 % 89) / 89.0 * room_v
    tx, ty = (tile % 4) * TILE, (tile // 4) * TILE
    return [round(tx + u, 3), round(ty + v, 3), round(tx + u + span_u, 3), round(ty + v + span_v, 3)]


def elements_for(parts, half, name):
    elements = []
    for index, part in enumerate(parts):
        cube = to_pixels(part, half)
        if cube is None:
            continue
        origin, end, tile, omit = cube
        faces = {}
        for d, direction in enumerate(DIRECTIONS):
            if direction in omit:
                continue
            face = {"uv": uv_for(tile, origin, end, direction, zlib.crc32(f"{name}{index}{d}".encode())),
                    "texture": 0}
            if asset_pipeline._boundary(origin, end, direction):
                face["cullface"] = direction
            faces[direction] = face
        elements.append({"name": f"part {index}", "type": "cube",
                         "uuid": str(uuid.uuid5(uuid.NAMESPACE_URL, f"voidcraft:{name}:{index}")),
                         "from": origin, "to": end, "faces": faces})
    # Leave out every face another cube covers, by the pipeline's own proof, until none is left.
    while True:
        cache = {}
        hidden = [(i, direction) for i, element in enumerate(elements) for direction in list(element["faces"])
                  if asset_pipeline._hidden(elements, i, element["from"], element["to"], direction, cache)]
        if not hidden:
            break
        for i, direction in hidden:
            elements[i]["faces"].pop(direction, None)
        elements = [element for element in elements if element["faces"]]
    return elements


# ------------------------------------------------------------------------------------------------------ the files

def bbmodel(name, texture_name, elements):
    return {
        "meta": {"format_version": "5.0", "model_format": "java_block", "box_uv": False},
        "name": name,
        "parent": "block/block",
        "resolution": {"width": RESOLUTION, "height": RESOLUTION},
        "elements": elements,
        "outliner": [element["uuid"] for element in elements],
        "textures": [{"name": texture_name, "id": "0", "relative_path": texture_name,
                      "uuid": str(uuid.uuid5(uuid.NAMESPACE_URL, "voidcraft:texture:" + texture_name))}],
    }


def write_asset(name, elements):
    folder = os.path.join(ART, name)
    os.makedirs(folder, exist_ok=True)
    manifest_path = os.path.join(folder, "asset.json")
    with open(manifest_path, encoding="utf-8") as source:
        manifest = json.load(source)
    quads = sum(len(element["faces"]) for element in elements)
    manifest["quad_budget"] = quads
    for level in range(4):
        suffix = "" if level == 0 else f"_alert_{level}"
        texture_name = f"{name}{suffix}.png"
        texture(level).save(os.path.join(folder, texture_name), optimize=True)
        with open(os.path.join(folder, f"{name}{suffix}.bbmodel"), "w", encoding="utf-8") as out:
            json.dump(bbmodel(name + suffix, texture_name, elements), out, indent=2)
            out.write("\n")
    with open(manifest_path, "w", encoding="utf-8") as out:
        json.dump(manifest, out, indent=2)
        out.write("\n")
    return quads


def main():
    for chair, parts in (("conn_seat", design.conn_seat()), ("command_chair", design.command_chair())):
        lower = write_asset(chair, elements_for(parts, 0, chair))
        upper = write_asset(chair + "_back", elements_for(parts, 1, chair + "_back"))
        print(f"{chair}: lower {lower} quads, upper {upper} quads")


if __name__ == "__main__":
    main()
