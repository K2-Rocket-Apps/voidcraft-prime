#!/usr/bin/env python3
"""Renders ADR-0149's handheld phaser assets: the pistol, the rifle, their cells, the armory rack and the stun icon.

Deterministic and standard-library only, like the repository's other render-*.py scripts. Run it from anywhere:

    python3 scripts/render-personal-weapons.py

It writes, under modules/voidcraft-client/src/main/resources/assets/voidcraft/:

  models/item/phaser_pistol.json, phaser_rifle.json, phaser_cell.json, phaser_power_pack.json, phaser_armory.json
  models/block/phaser_armory.json, blockstates/phaser_armory.json
  textures/item/phaser_kit.png        the 128x128 material kit every weapon and cell face samples
  textures/block/phaser_armory.png    the rack's 32x32 material sheet
  textures/mob_effect/stunned.png     the 18x18 stun icon

The weapons are detailed 3D models built from boxes (the pistol from about 90, the rifle from about 135): stepped
ceramic shells over gunmetal receivers, octagonal emitters with chrome cooling rings, a gold focusing crystal and a
white-hot lens, louvered vents over a glowing core, a holographic sight or a scope, setting lights, segmented charge
meters, carbon grip panels and, on the rifle, a capacitor bank and a skeleton stock. Round parts are a square and the
same square turned 45 degrees. The kit holds sixteen 32x32 materials (ceramic with panel seams, brushed gunmetal,
polymer, carbon weave, gold, cyan glow, the white-hot tip, red, vent, knurl, chrome, green and amber lights, a hex
glow grid, steel blue and dark glass), and every face samples its material at three texels per model unit from a
stable spot, so panel lines and weave keep their scale on a long face and on a small one. The barrel runs along -Z,
so every display transform below points the emitter away from the holder.
"""

import json
import math
import pathlib
import struct
import zlib

ROOT = pathlib.Path(__file__).resolve().parent.parent
ASSETS = ROOT / "modules/voidcraft-client/src/main/resources/assets/voidcraft"

# The rack's material swatches on its 32x32 sheet: (column, row) of an 8x8 grid of 4-pixel swatches.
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


def box(frm, to, material, materials, texture, rotation=None):
    element = {"from": [round(v, 3) for v in frm], "to": [round(v, 3) for v in to],
               "faces": faces(material, materials, texture)}
    if rotation is not None:
        element["rotation"] = rotation
    return element


# --- The weapons' material kit: a 128x128 sheet of sixteen 32x32 materials ------------------------------------------

KIT_SIZE = 128
KIT_CELL = 32  # pixels per material
KIT_UV_PER_CELL = 16.0 * KIT_CELL / KIT_SIZE  # 4 UV units
KIT_PX_PER_UNIT = 3.0  # texels per model unit (1/16 block) on a face
KIT = [
    "ceramic", "gunmetal", "polymer", "carbon",
    "gold", "cyan", "tip", "red",
    "vent", "knurl", "chrome", "green",
    "amber", "hex", "steel", "glass",
]


def _mix(a, b, t):
    return tuple(a[i] + (b[i] - a[i]) * t for i in range(3))


def _hex(rgb):
    return ((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF)


def kit_texel(name, x, y, seed):
    """One texel of one material at (x, y) inside its 32x32 cell."""
    n = noise(x, y, seed + KIT.index(name) * 7)
    if name == "ceramic":
        base = _mix(_hex(0xE4E8EC), _hex(0xC2C9D0), y / 31.0)
        shade = 1.0 + 0.025 * n
        if x % 16 == 15 or y % 16 == 15:
            shade -= 0.22  # panel seam
        elif x % 16 == 0 or y % 16 == 0:
            shade += 0.05  # seam highlight
        if (x % 16, y % 16) in ((3, 3), (12, 3), (3, 12), (12, 12)):
            shade -= 0.16  # fastener
        return tuple(c * shade for c in base)
    if name == "gunmetal":
        streak = noise(0, y, seed + 31)
        shade = 1.0 + 0.07 * streak + 0.03 * n
        if y % 16 == 15:
            shade -= 0.25
        return tuple(c * shade for c in _hex(0x4E5762))
    if name == "polymer":
        shade = 1.0 + 0.06 * n
        if y % 8 == 7:
            shade -= 0.1
        return tuple(c * shade for c in _hex(0x2A2F36))
    if name == "carbon":
        weave = (x + (y // 2) * 2) % 4 < 2  # a fine 2/2 twill
        base = _hex(0x2A3039) if weave else _hex(0x1D2127)
        shine = 0.08 if (x - y) % 16 < 3 else 0.0
        return tuple(c * (1.0 + shine + 0.03 * n) for c in base)
    if name == "gold":
        band = 0.5 + 0.5 * math.sin(y / 31.0 * math.pi * 2.0 + 0.7)
        base = _mix(_hex(0xB97A12), _hex(0xFFD36A), band)
        return tuple(c * (1.0 + 0.04 * n) for c in base)
    if name == "cyan":
        d = abs(y - 15.5) / 15.5
        base = _mix(_hex(0xC8FBFF), _hex(0x1FA6E8), d ** 0.8)
        if y % 4 == 0:
            base = tuple(c * 0.9 for c in base)
        return base
    if name == "tip":
        d = math.hypot(x - 15.5, y - 15.5) / 22.0
        return _mix(_hex(0xFFFFFF), _hex(0xFFD98A), min(1.0, d))
    if name == "red":
        d = abs(y - 15.5) / 15.5
        return _mix(_hex(0xFF7A5C), _hex(0xB8231A), d)
    if name == "vent":
        if y % 4 in (1, 2):
            return _mix(_hex(0x07090C), _hex(0x0F3A55), 0.35 if y % 4 == 2 else 0.0)
        return tuple(c * (1.0 + 0.04 * n) for c in _hex(0x3C434C))
    if name == "knurl":
        line = (x + y) % 4 == 0 or (x - y) % 4 == 0
        base = _hex(0x2C3138) if line else _hex(0x15181C)
        return tuple(c * (1.0 + 0.04 * n) for c in base)
    if name == "chrome":
        t = y / 31.0
        if t < 0.45:
            base = _mix(_hex(0xF4F8FC), _hex(0xA7B2BE), t / 0.45)
        elif t < 0.5:
            base = _hex(0x5D6672)
        else:
            base = _mix(_hex(0x6F7984), _hex(0xD4DBE2), (t - 0.5) / 0.5)
        return tuple(c * (1.0 + 0.02 * n) for c in base)
    if name in ("green", "amber"):
        d = math.hypot(x - 15.5, y - 15.5) / 22.0
        core, rim = (0xE8FFE8, 0x2BD14E) if name == "green" else (0xFFF3C4, 0xFF9A00)
        return _mix(_hex(core), _hex(rim), min(1.0, d))
    if name == "hex":
        # A honeycomb of 8-texel cells: glowing edges on a dark field.
        row = y // 7
        cx = (x + (4 if row % 2 else 0)) % 8
        cy = y % 7
        edge = cx == 0 or cy == 0 or (cx in (1, 7) and cy in (1, 6))
        return _hex(0x63E6FF) if edge else tuple(c * (1.0 + 0.1 * n) for c in _hex(0x0B1A24))
    if name == "steel":
        base = _mix(_hex(0x3D78B8), _hex(0x234D7E), y / 31.0)
        shade = 1.0 + 0.03 * n
        if y % 16 == 15:
            shade -= 0.25
        return tuple(c * shade for c in base)
    if name == "glass":
        streak = 1.0 if 10 <= (x + y) % 32 <= 13 else 0.0
        return _mix(_hex(0x0B1016), _hex(0x4FB6D8), 0.45 * streak + 0.06 * (1 + n))
    raise ValueError(name)


def kit_sheet(seed):
    pixels = [[(0, 0, 0, 0) for _ in range(KIT_SIZE)] for _ in range(KIT_SIZE)]
    per_row = KIT_SIZE // KIT_CELL
    for index, name in enumerate(KIT):
        ox, oy = (index % per_row) * KIT_CELL, (index // per_row) * KIT_CELL
        for y in range(KIT_CELL):
            for x in range(KIT_CELL):
                r, g, b = kit_texel(name, x, y, seed)
                pixels[oy + y][ox + x] = (r, g, b, 255)
    return pixels


_FACE_AXES = {"north": (0, 1), "south": (0, 1), "east": (2, 1), "west": (2, 1), "up": (0, 2), "down": (0, 2)}


def kbox(frm, to, material, rotation=None, salt=0):
    """A box whose every face samples its material at a fixed texel density, from a stable spot in the material."""
    index = KIT.index(material)
    per_row = KIT_SIZE // KIT_CELL
    u0 = (index % per_row) * KIT_UV_PER_CELL
    v0 = (index // per_row) * KIT_UV_PER_CELL
    k = KIT_PX_PER_UNIT * 16.0 / KIT_SIZE
    faces = {}
    for side, (a, b) in _FACE_AXES.items():
        du = min(KIT_UV_PER_CELL, abs(to[a] - frm[a]) * k)
        dv = min(KIT_UV_PER_CELL, abs(to[b] - frm[b]) * k)
        h = abs(noise(int(frm[0] * 16 + frm[2] * 7), int(frm[1] * 16 + to[2] * 5), salt + len(side)))
        h2 = abs(noise(int(to[1] * 13), int(frm[2] * 11 + to[0] * 3), salt + 3 * len(side)))
        ou = (KIT_UV_PER_CELL - du) * h
        ov = (KIT_UV_PER_CELL - dv) * h2
        uv = [u0 + ou, v0 + ov, u0 + ou + du, v0 + ov + dv]
        faces[side] = {"uv": [round(v, 4) for v in uv], "texture": "#kit"}
    element = {"from": [round(v, 4) for v in frm], "to": [round(v, 4) for v in to], "faces": faces}
    if rotation is not None:
        element["rotation"] = rotation
    return element


def octagon_z(cx, cy, z0, z1, size, material, salt=0):
    """A round-ish bar along Z: a square and the same square turned 45 degrees about the bar's axis."""
    h = size / 2.0
    frm, to = [cx - h, cy - h, z0], [cx + h, cy + h, z1]
    turn = {"angle": 45, "axis": "z", "origin": [cx, cy, (z0 + z1) / 2.0]}
    return [kbox(frm, to, material, salt=salt), kbox(frm, to, material, rotation=turn, salt=salt + 1)]


def mirrored(frm, to, material, rotation=None, salt=0):
    """A box and its mirror across the weapon's centre plane (x = 8)."""
    other_frm = [16.0 - to[0], frm[1], frm[2]]
    other_to = [16.0 - frm[0], to[1], to[2]]
    out = [kbox(frm, to, material, rotation, salt)]
    out.append(kbox(other_frm, other_to, material, rotation, salt + 5))
    return out


def pistol_elements():
    e = []
    # Receiver: a gunmetal core inside a stepped ceramic shell, with a dark spine.
    e.append(kbox([7.0, 7.2, 3.0], [9.0, 9.9, 12.0], "gunmetal"))
    e.append(kbox([6.8, 8.6, 3.6], [9.2, 9.95, 11.6], "ceramic"))
    e.append(kbox([7.0, 9.95, 3.9], [9.0, 10.35, 11.4], "ceramic", salt=1))
    e.append(kbox([7.55, 10.35, 4.2], [8.45, 10.6, 11.2], "polymer"))
    # Panel seams and a steel-blue rank panel on each side.
    for z in (6.0, 9.0):
        e += mirrored([6.75, 8.65, z], [6.8, 9.9, z + 0.12], "polymer")
    e += mirrored([6.76, 9.05, 9.3], [6.8, 9.75, 11.3], "steel")
    # Louvered vents with a cyan glow behind them.
    e += mirrored([6.82, 8.0, 4.4], [6.86, 8.55, 8.4], "cyan")
    for i in range(6):
        z = 4.45 + i * 0.66
        e += mirrored([6.7, 7.95, z], [6.82, 8.6, z + 0.28], "gunmetal", salt=i)
    # Conduits: a gold power line along the shell's lower edge and a cyan line under it.
    e += mirrored([6.76, 8.6, 3.6], [6.8, 8.72, 11.6], "gold")
    e += mirrored([6.94, 7.5, 3.4], [7.0, 7.62, 11.8], "cyan", salt=2)
    # Setting lights on the left, nearest the thumb.
    for i, colour in enumerate(("cyan", "green", "amber", "red")):
        z = 9.5 + i * 0.45
        e.append(kbox([9.2, 9.35, z], [9.3, 9.6, z + 0.25], colour, salt=i))
    # Emitter: collar, barrel, three cooling rings, glow ring, focusing crystal and lens.
    e += octagon_z(8.0, 8.5, 2.5, 3.6, 2.0, "polymer")
    e += octagon_z(8.0, 8.5, 0.4, 2.5, 1.2, "gunmetal", salt=3)
    for i, z in enumerate((2.05, 1.5, 0.95)):
        e += octagon_z(8.0, 8.5, z, z + 0.25, 1.75, "chrome", salt=4 + i)
    e += octagon_z(8.0, 8.5, 0.55, 0.8, 1.45, "cyan", salt=8)
    e += octagon_z(8.0, 8.5, 0.0, 0.4, 0.95, "gold", salt=9)
    e.append(kbox([7.78, 8.28, -0.3], [8.22, 8.72, 0.0], "tip"))
    # Under-emitter shroud and accessory rail.
    e.append(kbox([7.3, 7.1, 1.0], [8.7, 7.55, 3.6], "polymer", salt=3))
    e.append(kbox([7.5, 7.15, 0.7], [8.5, 7.45, 1.0], "gold"))
    for i in range(4):
        z = 3.8 + i * 0.6
        e.append(kbox([7.35, 6.75, z], [8.65, 7.2, z + 0.3], "chrome", salt=10 + i))
    e.append(kbox([7.15, 6.6, 3.6], [8.85, 7.2, 11.2], "polymer", salt=4))
    # Holographic sight on the top rear: base, two posts, a top bar, a glass pane and a red reticle.
    e.append(kbox([7.4, 10.6, 8.4], [8.6, 10.9, 10.6], "polymer", salt=5))
    e += mirrored([7.4, 10.9, 9.3], [7.62, 11.95, 9.7], "chrome")
    e.append(kbox([7.4, 11.95, 9.3], [8.6, 12.15, 9.7], "chrome", salt=6))
    e.append(kbox([7.62, 10.9, 9.47], [8.38, 11.95, 9.53], "glass"))
    e.append(kbox([7.94, 11.36, 9.42], [8.06, 11.48, 9.47], "red"))
    e.append(kbox([7.8, 10.6, 4.3], [8.2, 11.0, 4.7], "polymer", salt=7))
    # Heat sink fins, then the rear cap with a gold coupling.
    for i in range(4):
        z = 11.65 + i * 0.32
        e.append(kbox([7.1, 7.4, z], [8.9, 10.15, z + 0.16], "chrome" if i % 2 else "gunmetal", salt=20 + i))
    e.append(kbox([7.0, 7.3, 12.9], [9.0, 10.2, 13.25], "ceramic", salt=2))
    e.append(kbox([7.6, 8.4, 13.25], [8.4, 9.2, 13.45], "gold", salt=3))
    # Trigger guard and a two-stage trigger.
    e.append(kbox([7.65, 5.1, 6.7], [8.35, 6.6, 7.0], "polymer", salt=8))
    e.append(kbox([7.65, 4.85, 6.7], [8.35, 5.15, 9.6], "polymer", salt=9))
    trig = {"angle": 22.5, "axis": "x", "origin": [8.0, 6.6, 8.2]}
    e.append(kbox([7.82, 5.5, 7.95], [8.18, 6.6, 8.3], "chrome", rotation=trig))
    e.append(kbox([7.8, 5.4, 7.9], [8.2, 5.7, 8.25], "red", rotation=trig))
    # Grip, raked back: core, carbon panels, finger grooves, backstrap, cell base and a charge meter each side.
    rake = {"angle": -22.5, "axis": "x", "origin": [8.0, 7.0, 10.5]}
    e.append(kbox([7.2, 1.6, 9.3], [8.8, 7.0, 12.0], "polymer", rotation=rake, salt=10))
    e += mirrored([7.05, 2.3, 9.7], [7.2, 6.5, 11.7], "carbon", rotation=rake)
    for i, y in enumerate((2.5, 3.6, 4.7)):
        e.append(kbox([7.35, y, 9.05], [8.65, y + 0.55, 9.3], "knurl", rotation=rake, salt=i))
    e.append(kbox([7.3, 1.9, 12.0], [8.7, 6.9, 12.35], "ceramic", rotation=rake, salt=3))
    e.append(kbox([7.25, 1.2, 9.35], [8.75, 1.6, 11.95], "gold", rotation=rake, salt=4))
    e.append(kbox([7.4, 0.95, 9.9], [8.6, 1.2, 11.4], "chrome", rotation=rake, salt=5))
    for i in range(5):
        y = 2.6 + i * 0.72
        e += mirrored([6.95, y, 11.75], [7.05, y + 0.5, 12.0], "cyan", rotation=rake, salt=i)
    return e


def rifle_elements():
    e = []
    # Receiver: gunmetal core, stepped ceramic shell, top deck and a steel-blue side panel.
    e.append(kbox([6.8, 7.0, 4.0], [9.2, 10.3, 14.0], "gunmetal"))
    e.append(kbox([6.6, 8.4, 4.5], [9.4, 10.2, 13.6], "ceramic"))
    e.append(kbox([6.9, 10.2, 5.0], [9.1, 10.6, 13.3], "ceramic", salt=1))
    e += mirrored([6.56, 8.7, 9.6], [6.6, 9.9, 12.8], "steel")
    for z in (7.0, 9.4, 12.9):
        e += mirrored([6.55, 8.45, z], [6.6, 10.15, z + 0.12], "polymer", salt=int(z))
    # Heat-exhaust vent: hex glow under louvers, right side.
    e.append(kbox([9.4, 8.6, 5.2], [9.44, 9.9, 8.6], "hex"))
    for i in range(5):
        z = 5.3 + i * 0.66
        e.append(kbox([9.4, 8.55, z], [9.55, 9.95, z + 0.24], "gunmetal", salt=30 + i))
    # Conduits along the whole weapon.
    e += mirrored([6.56, 8.38, 4.5], [6.6, 8.5, 13.6], "gold")
    e += mirrored([6.74, 7.4, -0.2], [6.8, 7.52, 14.0], "cyan", salt=3)
    # Setting lights on the left.
    for i, colour in enumerate(("cyan", "green", "amber", "red")):
        z = 10.2 + i * 0.5
        e.append(kbox([9.4, 9.3, z], [9.5, 9.6, z + 0.28], colour, salt=i))
    # Power pack bay in front of the trigger, with a segmented charge meter each side.
    e.append(kbox([7.0, 4.4, 6.2], [9.0, 7.0, 9.8], "polymer"))
    e.append(kbox([7.1, 4.1, 6.3], [8.9, 4.4, 9.7], "gold"))
    for i in range(6):
        z = 6.5 + i * 0.52
        e += mirrored([6.92, 4.9, z], [7.0, 6.4, z + 0.36], "cyan", salt=i)
    # Barrel: cooling fin stack, a cyan core, and a vented octagonal shroud whose gaps show the core.
    for i in range(5):
        z = 2.0 + i * 0.4
        e += octagon_z(8.0, 8.7, z, z + 0.16, 2.6, "chrome", salt=40 + i)
    e += octagon_z(8.0, 8.7, -6.6, 4.0, 1.45, "cyan", salt=50)
    for i in range(5):
        z = -6.4 + i * 1.7
        e += octagon_z(8.0, 8.7, z, z + 1.25, 2.0, "gunmetal", salt=60 + i)
    e.append(kbox([7.6, 9.85, -6.2], [8.4, 10.15, 2.0], "polymer"))
    for i in range(6):
        z = -5.8 + i * 1.3
        e.append(kbox([7.5, 10.15, z], [8.5, 10.4, z + 0.5], "chrome", salt=70 + i))
    # Muzzle: collar, glow ring, four prongs, a focusing crystal and the lens.
    e += octagon_z(8.0, 8.7, -7.5, -6.5, 2.4, "polymer", salt=80)
    e += octagon_z(8.0, 8.7, -7.7, -7.5, 1.6, "cyan", salt=81)
    for dx, dy in ((0.0, 0.95), (0.0, -0.95), (0.95, 0.0), (-0.95, 0.0)):
        cx, cy = 8.0 + dx, 8.7 + dy
        e.append(kbox([cx - 0.18, cy - 0.18, -9.7], [cx + 0.18, cy + 0.18, -7.5], "chrome", salt=int(dx * 9 + dy * 5)))
        e.append(kbox([cx - 0.2, cy - 0.2, -9.95], [cx + 0.2, cy + 0.2, -9.7], "gold", salt=int(dx * 7 - dy * 3)))
    e += octagon_z(8.0, 8.7, -9.2, -7.5, 0.95, "gold", salt=82)
    e.append(kbox([7.76, 8.46, -9.55], [8.24, 8.94, -9.2], "tip"))
    # Under-barrel capacitor bank and a vertical foregrip.
    e += octagon_z(8.0, 6.9, -4.6, 1.6, 1.3, "gunmetal", salt=90)
    for i in range(3):
        z = -4.0 + i * 1.8
        e += octagon_z(8.0, 6.9, z, z + 0.5, 1.5, "gold", salt=91 + i)
    e += octagon_z(8.0, 6.9, -4.9, -4.6, 0.8, "cyan", salt=95)
    e.append(kbox([7.4, 3.6, -2.2], [8.6, 6.3, -0.8], "knurl"))
    e.append(kbox([7.25, 3.3, -2.4], [8.75, 3.6, -0.6], "polymer"))
    e.append(kbox([7.45, 6.2, 1.6], [8.55, 7.0, 4.0], "polymer", salt=2))
    # Scope: mounts, tube, objective bell, lenses, turrets and a red rangefinder.
    for z in (6.2, 10.2):
        e.append(kbox([7.35, 10.6, z], [8.65, 11.4, z + 0.7], "chrome", salt=int(z)))
    e += octagon_z(8.0, 12.0, 5.2, 11.2, 1.3, "gunmetal", salt=100)
    e += octagon_z(8.0, 12.0, 4.0, 5.2, 1.85, "polymer", salt=101)
    e += octagon_z(8.0, 12.0, 3.92, 4.0, 1.5, "glass", salt=102)
    e += octagon_z(8.0, 12.0, 11.2, 12.1, 1.6, "polymer", salt=103)
    e += octagon_z(8.0, 12.0, 12.1, 12.16, 1.2, "glass", salt=104)
    e.append(kbox([7.65, 12.6, 7.6], [8.35, 13.2, 8.3], "chrome"))
    e.append(kbox([8.6, 11.65, 7.6], [9.1, 12.35, 8.3], "chrome", salt=3))
    e.append(kbox([6.95, 11.7, 6.0], [7.35, 12.3, 7.4], "polymer"))
    e.append(kbox([7.0, 11.85, 5.95], [7.3, 12.15, 6.0], "red"))
    e += mirrored([7.3, 11.95, 5.2], [7.36, 12.05, 11.2], "cyan", salt=7)
    # Trigger guard and trigger.
    e.append(kbox([7.65, 5.0, 9.8], [8.35, 6.9, 10.1], "polymer", salt=5))
    e.append(kbox([7.65, 4.75, 9.8], [8.35, 5.05, 12.3], "polymer", salt=6))
    trig = {"angle": 22.5, "axis": "x", "origin": [8.0, 6.9, 11.0]}
    e.append(kbox([7.82, 5.6, 10.8], [8.18, 6.9, 11.15], "chrome", rotation=trig))
    e.append(kbox([7.8, 5.5, 10.75], [8.2, 5.8, 11.1], "red", rotation=trig))
    # Pistol grip, raked back.
    rake = {"angle": -22.5, "axis": "x", "origin": [8.0, 7.0, 12.8]}
    e.append(kbox([7.2, 2.6, 11.7], [8.8, 7.0, 13.9], "polymer", rotation=rake, salt=7))
    e += mirrored([7.05, 3.1, 12.0], [7.2, 6.6, 13.6], "carbon", rotation=rake)
    e.append(kbox([7.3, 2.9, 13.9], [8.7, 6.9, 14.2], "ceramic", rotation=rake, salt=2))
    e.append(kbox([7.15, 2.3, 11.6], [8.85, 2.6, 14.0], "gunmetal", rotation=rake, salt=8))
    # Skeleton stock: top bar with cheek rest, lower strut, braces, a glowing conduit and the butt.
    e.append(kbox([7.2, 8.6, 14.0], [8.8, 10.0, 21.6], "ceramic", salt=4))
    e.append(kbox([7.35, 10.0, 15.8], [8.65, 10.55, 20.6], "carbon"))
    e += mirrored([7.15, 9.1, 14.2], [7.2, 9.22, 21.4], "gold", salt=9)
    e.append(kbox([7.4, 4.8, 15.0], [8.6, 5.9, 21.6], "gunmetal", salt=9))
    e.append(kbox([7.3, 5.9, 14.0], [8.7, 8.6, 15.0], "polymer", salt=11))
    brace = {"angle": 45, "axis": "x", "origin": [8.0, 7.25, 18.2]}
    e.append(kbox([7.6, 5.4, 17.9], [8.4, 9.1, 18.5], "polymer", rotation=brace, salt=12))
    e.append(kbox([7.75, 5.9, 15.4], [8.25, 8.6, 21.2], "cyan", salt=13))
    e.append(kbox([7.0, 4.3, 21.6], [9.0, 10.3, 22.8], "polymer", salt=14))
    e.append(kbox([7.1, 4.1, 22.8], [8.9, 10.5, 23.3], "knurl", salt=15))
    e += mirrored([6.96, 6.0, 21.8], [7.0, 8.6, 22.6], "steel", salt=16)
    return e


def cell_elements(large):
    e = []
    if large:
        # The rifle's power pack: a ceramic case, a glowing gauge in a steel frame, a carry handle and contacts.
        e.append(kbox([4.5, 2.0, 5.0], [11.5, 11.5, 11.0], "ceramic"))
        e.append(kbox([4.3, 2.0, 5.2], [11.7, 2.6, 10.8], "gunmetal"))
        e.append(kbox([4.3, 10.9, 5.2], [11.7, 11.5, 10.8], "gunmetal", salt=1))
        e.append(kbox([5.2, 3.2, 4.85], [10.8, 10.2, 5.0], "steel"))
        for i in range(6):
            y = 3.6 + i * 1.08
            e.append(kbox([5.7, y, 4.75], [10.3, y + 0.75, 4.85], "cyan", salt=i))
        e += mirrored([4.35, 3.0, 6.0], [4.5, 10.4, 10.0], "hex")
        e += mirrored([5.4, 11.5, 7.4], [6.2, 13.4, 8.6], "gunmetal", salt=2)
        e.append(kbox([5.4, 13.4, 7.4], [10.6, 14.0, 8.6], "knurl"))
        e.append(kbox([6.6, 1.4, 6.6], [9.4, 2.0, 9.4], "gold"))
        e.append(kbox([7.3, 1.1, 7.3], [8.7, 1.4, 8.7], "chrome"))
        e.append(kbox([10.2, 9.6, 4.8], [10.6, 10.0, 4.9], "green"))
        return e
    # The pistol's cell: an octagonal canister with a glowing core showing through three windows.
    def octagon_y(cx, cz, y0, y1, size, material, salt=0):
        h = size / 2.0
        frm, to = [cx - h, y0, cz - h], [cx + h, y1, cz + h]
        turn = {"angle": 45, "axis": "y", "origin": [cx, (y0 + y1) / 2.0, cz]}
        return [kbox(frm, to, material, salt=salt), kbox(frm, to, material, rotation=turn, salt=salt + 1)]
    e += octagon_y(8.0, 8.0, 3.0, 11.0, 2.6, "cyan")
    for i, (y0, y1) in enumerate(((2.6, 3.6), (5.1, 5.6), (7.6, 8.1), (10.4, 11.4))):
        e += octagon_y(8.0, 8.0, y0, y1, 3.3, "ceramic" if i in (0, 3) else "chrome", salt=10 + i)
    for i, y in enumerate((3.6, 5.6, 8.1)):
        for dx, dz in ((1.35, 0.0), (-1.35, 0.0), (0.0, 1.35), (0.0, -1.35)):
            e.append(kbox([8.0 + dx - 0.3, y, 8.0 + dz - 0.3],
                          [8.0 + dx + 0.3, y + (1.5 if i != 1 else 2.0), 8.0 + dz + 0.3], "gunmetal",
                          salt=i * 4 + int(dx * 3 + dz)))
    e += octagon_y(8.0, 8.0, 11.4, 12.0, 1.8, "gold", salt=20)
    e.append(kbox([7.6, 12.0, 7.6], [8.4, 12.4, 8.4], "chrome"))
    e += octagon_y(8.0, 8.0, 2.2, 2.6, 2.2, "gunmetal", salt=21)
    return e


def weapon_display(rifle):
    # A main-hand phaser held by a humanoid is placed in code (PhaserHold, ADR-0149 Amendment 2) and never uses
    # these hand transforms; they are the fallback for an off-hand phaser and for a model that is not humanoid.
    # The mesh's barrel runs along -z with its top +y; in vanilla's third-person hand frame (x right, y forward
    # from the hanging arm, z up the arm) a +90 degree turn about x puts the barrel forward and the top up, and the
    # translation brings the mesh's grip (pistol 8, 5.2, 11.6; rifle 8, 4.4, 13.9) into the fist.
    scale = 1.0 if not rifle else 0.85
    third = 0.45 if rifle else 0.5
    third_translation = [0, 0.61, 3.08] if rifle else [0, -0.2, 3.0]
    return {
        "firstperson_righthand": {"rotation": [0, 0, 0], "translation": [-1.5, 3.5, -1], "scale": [scale] * 3},
        "firstperson_lefthand": {"rotation": [0, 0, 0], "translation": [1.5, 3.5, -1], "scale": [scale] * 3},
        "thirdperson_righthand": {"rotation": [90, 0, 0], "translation": third_translation, "scale": [third] * 3},
        "thirdperson_lefthand": {"rotation": [90, 0, 0], "translation": third_translation, "scale": [third] * 3},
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
    # The pistol and rifle are Blender meshes (scripts/blender/build_phasers.py) drawn by PhaserMeshRenderer; their
    # item models only carry the display transforms and a particle texture.
    particle = {"particle": "voidcraft:item/phaser_kit"}
    write_json(ASSETS / "models/item/phaser_pistol.json",
               {"parent": "builtin/entity", "gui_light": "side", "textures": particle,
                "display": weapon_display(False)})
    write_json(ASSETS / "models/item/phaser_rifle.json",
               {"parent": "builtin/entity", "gui_light": "side", "textures": particle,
                "display": weapon_display(True)})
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
    write_png(ASSETS / "textures/item/phaser_kit.png", KIT_SIZE, KIT_SIZE, kit_sheet(149))
    write_png(ASSETS / "textures/block/phaser_armory.png", 32, 32, material_sheet(RACK_MATERIALS, 1490))
    write_png(ASSETS / "textures/mob_effect/stunned.png", 18, 18, stun_icon())
    print("wrote ADR-0149 personal weapon assets under", ASSETS)


if __name__ == "__main__":
    main()
