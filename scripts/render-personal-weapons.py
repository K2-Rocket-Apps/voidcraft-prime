#!/usr/bin/env python3
"""Renders ADR-0149's handheld phaser assets: the pistol, the rifle, their cells, the armory rack and the stun icon.

Deterministic and standard-library only, like the repository's other render-*.py scripts. Run it from anywhere:

    python3 scripts/render-personal-weapons.py

It writes, under modules/voidcraft-client/src/main/resources/assets/voidcraft/:

  models/item/phaser_pistol.json, phaser_rifle.json, phaser_cell.json, phaser_power_pack.json, phaser_armory.json
  models/block/phaser_armory.json, blockstates/phaser_armory.json
  textures/item/phaser_kit.png        one 32x32 material sheet every weapon and cell face samples
  textures/block/phaser_armory.png    the rack's 32x32 material sheet
  textures/mob_effect/stunned.png     the 18x18 stun icon

The weapons are real 3D models built from boxes: the pistol from 15, the rifle from 24, each face mapped to a 4x4
swatch of the material sheet (gunmetal, dark polymer, light panel, emitter gold, cyan cell glow, grip, white-hot tip,
red accent), with panel lines and wear in each swatch so they read as manufactured equipment, not flat colour. The
barrel runs along -Z, so every display transform below points the emitter away from the holder.
"""

import json
import pathlib
import struct
import zlib

ROOT = pathlib.Path(__file__).resolve().parent.parent
ASSETS = ROOT / "modules/voidcraft-client/src/main/resources/assets/voidcraft"

# Material swatches on the 32x32 sheet: (column, row) of an 8x8 grid of 4-pixel swatches.
MATERIALS = {
    "gunmetal": ((0x48, 0x50, 0x5A), (0, 0)),
    "dark": ((0x22, 0x26, 0x2C), (1, 0)),
    "panel": ((0x9A, 0xA4, 0xAE), (2, 0)),
    "gold": ((0xFF, 0xC2, 0x3A), (3, 0)),
    "cyan": ((0x4F, 0xD8, 0xFF), (4, 0)),
    "grip": ((0x16, 0x19, 0x1D), (5, 0)),
    "tip": ((0xFF, 0xF4, 0xDC), (6, 0)),
    "red": ((0xD8, 0x3A, 0x2A), (7, 0)),
}

RACK_MATERIALS = {
    "frame": ((0x3A, 0x41, 0x4A), (0, 0)),
    "back": ((0x1E, 0x23, 0x2A), (1, 0)),
    "trim": ((0xB8, 0xBE, 0xC6), (2, 0)),
    "gold": ((0xFF, 0xC2, 0x3A), (3, 0)),
    "cyan": ((0x4F, 0xD8, 0xFF), (4, 0)),
    "rubber": ((0x12, 0x14, 0x17), (5, 0)),
}


def clamp(value):
    return max(0, min(255, int(round(value))))


def write_png(path, width, height, pixels):
    """Writes RGBA rows as an 8-bit RGBA PNG with fixed compression, so the bytes are reproducible."""
    raw = bytearray()
    for row in pixels:
        raw.append(0)
        for r, g, b, a in row:
            raw += bytes((clamp(r), clamp(g), clamp(b), clamp(a)))

    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    header = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    data = (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(bytes(raw), 9))
            + chunk(b"IEND", b""))
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)


def noise(x, y, seed):
    """A small deterministic hash in [-1, 1]."""
    n = (x * 73856093) ^ (y * 19349663) ^ (seed * 83492791)
    n = (n ^ (n >> 13)) * 1274126177
    return ((n & 0xFFFF) / 0x7FFF) - 1.0


def material_sheet(materials, seed):
    """32x32: each material a 4x4 swatch with a lit top edge, a shadowed bottom edge and fine wear."""
    pixels = [[(0, 0, 0, 0) for _ in range(32)] for _ in range(32)]
    for name, (rgb, (column, row)) in materials.items():
        glow = name in ("gold", "cyan", "tip")
        for dy in range(4):
            for dx in range(4):
                x = column * 4 + dx
                y = row * 4 + dy
                shade = 1.0 + 0.06 * noise(x, y, seed)
                if dy == 0:
                    shade += 0.12
                if dy == 3:
                    shade -= 0.14
                if dx == 3 and not glow:
                    shade -= 0.06
                if glow:
                    shade = 1.05 + 0.04 * noise(x, y, seed)
                pixels[y][x] = (rgb[0] * shade, rgb[1] * shade, rgb[2] * shade, 255)
        # A second, dimmer row of the same material for long faces.
        for dy in range(4):
            for dx in range(4):
                x = column * 4 + dx
                y = (row + 1) * 4 + dy
                line = 0.82 if dx == 1 else 1.0
                pixels[y][x] = (rgb[0] * 0.9 * line, rgb[1] * 0.9 * line, rgb[2] * 0.9 * line, 255)
    return pixels


def faces(material, materials, texture):
    """Every face of a box samples its material's swatch (UVs are in 16ths of the sheet: a swatch is 2x2)."""
    (_, (column, row)) = materials[material]
    u0, v0 = column * 2, row * 2
    uv = [u0, v0, u0 + 2, v0 + 2]
    return {side: {"uv": uv, "texture": texture} for side in ("north", "east", "south", "west", "up", "down")}


def box(frm, to, material, materials=MATERIALS, texture="#kit", rotation=None):
    element = {"from": [round(v, 3) for v in frm], "to": [round(v, 3) for v in to],
               "faces": faces(material, materials, texture)}
    if rotation is not None:
        element["rotation"] = rotation
    return element


def pistol_elements():
    return [
        box([7.0, 7.0, 3.0], [9.0, 10.0, 12.0], "gunmetal"),          # receiver
        box([7.3, 10.0, 4.0], [8.7, 10.6, 11.0], "panel"),            # top panel
        box([7.6, 10.6, 10.0], [8.4, 11.1, 11.0], "dark"),            # rear sight
        box([7.8, 10.6, 4.0], [8.2, 10.9, 4.6], "dark"),              # front sight
        box([7.2, 7.4, 1.5], [8.8, 9.6, 3.0], "dark"),                # emitter housing
        box([7.6, 8.0, 0.8], [8.4, 9.0, 1.5], "gold"),                # emitter crystal
        box([7.75, 8.2, 0.5], [8.25, 8.8, 0.8], "tip"),               # emitter focus
        box([7.2, 2.0, 9.5], [8.8, 7.0, 12.0], "grip",                # grip, raked back
            rotation={"angle": -22.5, "axis": "x", "origin": [8, 7, 10.5]}),
        box([6.9, 3.5, 10.2], [7.2, 6.4, 11.4], "cyan",               # cell window, left
            rotation={"angle": -22.5, "axis": "x", "origin": [8, 7, 10.5]}),
        box([8.8, 3.5, 10.2], [9.1, 6.4, 11.4], "cyan",               # cell window, right
            rotation={"angle": -22.5, "axis": "x", "origin": [8, 7, 10.5]}),
        box([7.6, 5.6, 7.0], [8.4, 6.0, 9.2], "dark"),                # trigger guard
        box([7.85, 6.0, 8.0], [8.15, 7.0, 8.4], "red"),               # trigger
        box([6.92, 8.2, 4.5], [7.0, 8.6, 10.5], "gold"),              # power strip, left
        box([9.0, 8.2, 4.5], [9.08, 8.6, 10.5], "gold"),              # power strip, right
        box([7.4, 7.0, 11.5], [8.6, 9.6, 12.4], "panel"),             # rear cap
    ]


def rifle_elements():
    return [
        box([6.8, 7.0, 6.0], [9.2, 10.5, 14.0], "gunmetal"),          # receiver
        box([7.1, 7.6, -6.0], [8.9, 9.8, 6.0], "dark"),               # barrel shroud
        box([7.0, 9.8, -4.0], [9.0, 10.2, 5.0], "panel"),             # shroud top plate
        box([6.75, 8.5, -5.0], [6.85, 9.0, 12.0], "gold"),            # power strip, left
        box([9.15, 8.5, -5.0], [9.25, 9.0, 12.0], "gold"),            # power strip, right
        box([7.4, 8.0, -8.0], [8.6, 9.4, -6.0], "gold"),              # emitter
        box([7.7, 8.3, -8.6], [8.3, 9.1, -8.0], "tip"),               # emitter focus
        box([7.2, 7.4, -7.0], [8.8, 10.0, -6.4], "dark"),             # emitter collar
        box([7.4, 5.0, 0.0], [8.6, 7.6, 2.0], "grip"),                # foregrip
        box([7.3, 3.0, 10.5], [8.7, 7.0, 12.5], "grip",               # pistol grip, raked back
            rotation={"angle": -22.5, "axis": "x", "origin": [8, 7, 11.5]}),
        box([7.0, 5.2, 6.5], [9.0, 7.0, 10.0], "panel"),              # power pack housing
        box([6.9, 5.6, 7.0], [7.0, 6.6, 9.5], "cyan"),                # pack window, left
        box([9.0, 5.6, 7.0], [9.1, 6.6, 9.5], "cyan"),                # pack window, right
        box([7.6, 6.0, 10.0], [8.4, 6.4, 11.6], "dark"),              # trigger guard
        box([7.85, 6.4, 10.4], [8.15, 7.0, 10.8], "red"),             # trigger
        box([7.4, 10.5, 4.0], [8.6, 11.6, 11.0], "gunmetal"),         # sensor rail
        box([7.6, 10.7, 3.6], [8.4, 11.4, 4.0], "cyan"),              # sensor lens
        box([7.0, 5.0, 14.0], [9.0, 9.0, 22.0], "gunmetal"),          # stock
        box([7.2, 9.0, 15.0], [8.8, 9.8, 20.0], "grip"),              # cheek rest
        box([7.1, 4.6, 21.0], [8.9, 9.4, 22.6], "grip"),              # butt pad
        box([6.9, 6.2, 16.0], [7.0, 7.6, 20.0], "gold"),              # stock accent, left
        box([9.0, 6.2, 16.0], [9.1, 7.6, 20.0], "gold"),              # stock accent, right
        box([7.5, 6.6, 2.0], [8.5, 7.6, 6.0], "dark"),                # lower rail
        box([7.0, 7.0, 13.4], [9.0, 10.0, 14.2], "panel"),            # receiver end cap
    ]


def cell_elements(large):
    if large:
        return [
            box([5.0, 2.0, 5.0], [11.0, 12.0, 11.0], "panel"),
            box([4.9, 4.0, 6.0], [11.1, 10.0, 10.0], "cyan"),
            box([6.0, 12.0, 6.0], [10.0, 13.0, 10.0], "gold"),
            box([5.5, 1.0, 5.5], [10.5, 2.0, 10.5], "dark"),
        ]
    return [
        box([6.5, 3.0, 6.5], [9.5, 11.0, 9.5], "panel"),
        box([6.4, 4.5, 7.2], [9.6, 9.5, 8.8], "cyan"),
        box([7.0, 11.0, 7.0], [9.0, 12.0, 9.0], "gold"),
        box([7.0, 2.4, 7.0], [9.0, 3.0, 9.0], "dark"),
    ]


def weapon_display(rifle):
    scale = 1.0 if not rifle else 0.85
    return {
        "firstperson_righthand": {"rotation": [0, 0, 0], "translation": [0, 1.5, -2], "scale": [scale] * 3},
        "firstperson_lefthand": {"rotation": [0, 0, 0], "translation": [0, 1.5, -2], "scale": [scale] * 3},
        "thirdperson_righthand": {"rotation": [-90, 0, 0], "translation": [0, 3, 1], "scale": [0.75 * scale] * 3},
        "thirdperson_lefthand": {"rotation": [-90, 0, 0], "translation": [0, 3, 1], "scale": [0.75 * scale] * 3},
        "gui": {"rotation": [20, 120, 0], "translation": [0, 0, 0], "scale": [0.85 if not rifle else 0.6] * 3},
        "ground": {"rotation": [0, 0, 0], "translation": [0, 2, 0], "scale": [0.5] * 3},
        "fixed": {"rotation": [0, 90, 0], "translation": [0, 0, 0], "scale": [0.9 if not rifle else 0.6] * 3},
        "head": {"rotation": [0, 180, 0], "translation": [0, 13, 7], "scale": [1, 1, 1]},
    }


def cell_display():
    return {
        "firstperson_righthand": {"rotation": [0, 45, 0], "translation": [0, 2, 0], "scale": [0.6] * 3},
        "thirdperson_righthand": {"rotation": [75, 45, 0], "translation": [0, 2.5, 0], "scale": [0.45] * 3},
        "gui": {"rotation": [30, 225, 0], "translation": [0, 0, 0], "scale": [0.8] * 3},
        "ground": {"rotation": [0, 0, 0], "translation": [0, 3, 0], "scale": [0.35] * 3},
        "fixed": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [0.6] * 3},
    }


def rack_elements():
    t = "#rack"
    m = RACK_MATERIALS
    elements = [
        box([0, 0, 14], [16, 16, 16], "back", m, t),                  # back plate
        box([0, 0, 8], [1.5, 16, 16], "frame", m, t),                 # left post
        box([14.5, 0, 8], [16, 16, 16], "frame", m, t),               # right post
        box([0, 15, 8], [16, 16, 16], "frame", m, t),                 # top cap
        box([0, 0, 8], [16, 1.5, 16], "frame", m, t),                 # base
        box([1.5, 7.4, 11], [14.5, 8.4, 16], "trim", m, t),           # middle shelf
        box([2, 14.0, 13.6], [14, 14.6, 14], "cyan", m, t),           # status strip
        box([2, 1.6, 13.6], [14, 2.0, 14], "gold", m, t),             # base strip
    ]
    for column in range(3):
        x = 2.5 + column * 4.5
        for y in (12.0, 4.0):
            elements.append(box([x, y, 12], [x + 2, y + 0.6, 14], "rubber", m, t))
            elements.append(box([x + 0.5, y + 0.6, 13.4], [x + 1.5, y + 1.0, 14], "gold", m, t))
    return elements


def stun_icon():
    pixels = [[(0, 0, 0, 0) for _ in range(18)] for _ in range(18)]
    bolt = [(9, 1), (8, 2), (8, 3), (7, 4), (7, 5), (6, 6), (6, 7), (7, 8), (8, 8), (9, 8), (10, 8), (10, 9),
            (9, 10), (9, 11), (8, 12), (8, 13), (7, 14), (7, 15), (6, 16)]
    for x, y in bolt:
        for dx, dy, alpha in ((0, 0, 255), (1, 0, 255), (-1, 0, 110), (2, 0, 110)):
            px, py = x + dx, y + dy
            if 0 <= px < 18 and 0 <= py < 18:
                core = alpha == 255
                pixels[py][px] = (0xE6 if core else 0x4F, 0xFB if core else 0xD8, 0xFF, alpha)
    return pixels


def write_json(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, indent=2) + "\n", encoding="utf-8")


def main():
    kit = {"kit": "voidcraft:item/phaser_kit", "particle": "voidcraft:item/phaser_kit"}
    write_json(ASSETS / "models/item/phaser_pistol.json",
               {"textures": kit, "elements": pistol_elements(), "display": weapon_display(False)})
    write_json(ASSETS / "models/item/phaser_rifle.json",
               {"textures": kit, "elements": rifle_elements(), "display": weapon_display(True)})
    write_json(ASSETS / "models/item/phaser_cell.json",
               {"textures": kit, "elements": cell_elements(False), "display": cell_display()})
    write_json(ASSETS / "models/item/phaser_power_pack.json",
               {"textures": kit, "elements": cell_elements(True), "display": cell_display()})
    write_json(ASSETS / "models/block/phaser_armory.json",
               {"textures": {"rack": "voidcraft:block/phaser_armory", "particle": "voidcraft:block/phaser_armory"},
                "elements": rack_elements()})
    write_json(ASSETS / "models/item/phaser_armory.json", {"parent": "voidcraft:block/phaser_armory"})
    write_json(ASSETS / "blockstates/phaser_armory.json", {"variants": {
        "facing=north": {"model": "voidcraft:block/phaser_armory"},
        "facing=east": {"model": "voidcraft:block/phaser_armory", "y": 90},
        "facing=south": {"model": "voidcraft:block/phaser_armory", "y": 180},
        "facing=west": {"model": "voidcraft:block/phaser_armory", "y": 270},
    }})
    write_png(ASSETS / "textures/item/phaser_kit.png", 32, 32, material_sheet(MATERIALS, 149))
    write_png(ASSETS / "textures/block/phaser_armory.png", 32, 32, material_sheet(RACK_MATERIALS, 1490))
    write_png(ASSETS / "textures/mob_effect/stunned.png", 18, 18, stun_icon())
    print("wrote ADR-0149 personal weapon assets under", ASSETS)


if __name__ == "__main__":
    main()
