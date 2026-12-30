#!/usr/bin/env python3
"""Renders Issue #271's class-variant textures and assets, and its capital hull textures.

Deterministic and dependency-free (standard library only), like the other render-*.py scripts, so
`python3 scripts/render-component-class-textures.py` regenerates every committed file byte for byte.

Two jobs:

1. Component classes (ADR-0070), derived from what is already committed. For every graded
   family, every voidcraft texture its standard block model names is read back and re-emitted
   twice: `<texture>_light.png` with a blue-grey band across its lower third, and
   `<texture>_capital.png` with a wider amber band and a darker frame. The bands differ in width
   as well as colour, so the two classes stay distinguishable without colour.
   The standard block's blockstate and block model are then rewritten to name the variant model and
   textures, and an item model is written that parents the variant block model. Nothing else about
   a variant's look is invented: a light thruster is a thruster with a light band.

2. Capital hull and hull markings, drawn procedurally rather than derived, and carrying no class
   band: they clad a Starfleet-style flagship. `capital_hull_plate` is a light Starfleet grey
   (#B8BEC6) with subtly darker aztec panel lines and faint bevels at the seams; `capital_armor` a
   darker gunmetal (#6E757E) with heavy recessed plate seams in two brick-bonded belts; and
   `hull_marking` (#1C2026) and `hull_marking_light` (#E8ECEF) are flat paint for lettering on
   light and dark hull respectively. Each is a plain 16x16 `cube_all` block.

The block ids themselves are the Fabric `*Ids` constants and the domain's `GradedBlocks.variant`
rule (standard path, then `_light` or `_capital`); `ComponentClassAssetsTest` checks that every
id this script writes an asset for is one the mod registers, and `ClientAssetCompletenessTest` that
every registered id has its assets.
"""

import json
import struct
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "modules" / "voidcraft-client" / "src" / "main" / "resources" / "assets" / "voidcraft"
TEXTURES = ASSETS / "textures" / "block"

LIGHT = "light"
CAPITAL = "capital"
BOTH = (LIGHT, CAPITAL)

# Every graded family's standard block id and the classes it is built in beyond standard. Mirrors
# the *Types.GRADES constants in the domain; spinal mounts and gravity generators have no light class.
FAMILIES = {
    "beam_mount": BOTH,
    "spinal_mount": (CAPITAL,),
    "launcher_mount": BOTH,
    "launcher_magazine": BOTH,
    "pointdefense_mount": BOTH,
    "thruster": BOTH,
    "main_engine": BOTH,
    "lift_engine": BOTH,
    "reactor_core": BOTH,
    "power_storage": BOTH,
    "shield_emitter": BOTH,
    "search_array": BOTH,
    "survey_array": BOTH,
    "life_support_unit": BOTH,
    "jammer_array": BOTH,
    "decoy_launcher": BOTH,
    "gravity_generator": (CAPITAL,),
    "phaser_array": BOTH,
    "tractor_emitter": BOTH,
    "fire_control_array": BOTH,
    "structural_scanner": BOTH,
}

BLUE_GREY = (118, 150, 196)
AMBER = (226, 152, 36)
AMBER_DARK = (150, 92, 18)


# ---------------------------------------------------------------------------------------------- PNG

def read_png(path):
    """Decodes an 8-bit, non-interlaced RGB or RGBA PNG into rows of (r, g, b, a) tuples."""
    data = path.read_bytes()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError(f"{path} is not a PNG")
    offset = 8
    width = height = bit_depth = colour_type = None
    idat = b""
    while offset < len(data):
        length = struct.unpack(">I", data[offset:offset + 4])[0]
        kind = data[offset + 4:offset + 8]
        body = data[offset + 8:offset + 8 + length]
        offset += 12 + length
        if kind == b"IHDR":
            width, height, bit_depth, colour_type, _, _, interlace = struct.unpack(">IIBBBBB", body)
            if bit_depth != 8 or colour_type not in (2, 6) or interlace != 0:
                raise ValueError(f"{path}: unsupported PNG layout {bit_depth}/{colour_type}/{interlace}")
        elif kind == b"IDAT":
            idat += body
        elif kind == b"IEND":
            break
    channels = 4 if colour_type == 6 else 3
    raw = zlib.decompress(idat)
    stride = width * channels
    rows = []
    previous = bytearray(stride)
    position = 0
    for _ in range(height):
        kind = raw[position]
        line = bytearray(raw[position + 1:position + 1 + stride])
        position += 1 + stride
        for i in range(stride):
            left = line[i - channels] if i >= channels else 0
            up = previous[i]
            corner = previous[i - channels] if i >= channels else 0
            if kind == 1:
                line[i] = (line[i] + left) & 0xFF
            elif kind == 2:
                line[i] = (line[i] + up) & 0xFF
            elif kind == 3:
                line[i] = (line[i] + (left + up) // 2) & 0xFF
            elif kind == 4:
                estimate = left + up - corner
                pa, pb, pc = abs(estimate - left), abs(estimate - up), abs(estimate - corner)
                predictor = left if pa <= pb and pa <= pc else up if pb <= pc else corner
                line[i] = (line[i] + predictor) & 0xFF
            elif kind != 0:
                raise ValueError(f"{path}: unknown filter {kind}")
        rows.append([tuple(line[x * channels:x * channels + channels]) + ((255,) if channels == 3 else ())
                     for x in range(width)])
        previous = line
    return rows


def write_png(path, rows):
    """Writes RGBA rows as an 8-bit RGBA PNG with no filtering, byte-for-byte reproducibly."""
    height = len(rows)
    width = len(rows[0])
    raw = b"".join(b"\x00" + bytes(channel for pixel in row for channel in pixel) for row in rows)

    def chunk(kind, payload):
        body = kind + payload
        return struct.pack(">I", len(payload)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    png = (b"\x89PNG\r\n\x1a\n"
           + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
           + chunk(b"IDAT", zlib.compress(raw, 9))
           + chunk(b"IEND", b""))
    path.write_bytes(png)
    print(f"wrote {path.relative_to(ROOT)} ({len(png)} bytes)")


def luminance(pixel):
    r, g, b = pixel[:3]
    return (0.299 * r + 0.587 * g + 0.114 * b) / 255.0


def tint(colour, pixel, weight):
    """The band colour, shaded by the pixel under it so the texture's detail shows through."""
    shade = 0.62 + 0.5 * luminance(pixel)
    blended = [colour[i] * shade * weight + pixel[i] * (1.0 - weight) for i in range(3)]
    return tuple(max(0, min(255, int(round(value)))) for value in blended) + (pixel[3],)


def darken(pixel, factor):
    return tuple(max(0, min(255, int(round(pixel[i] * factor)))) for i in range(3)) + (pixel[3],)


# --------------------------------------------------------------------------------- class variants

def light_variant(rows):
    """A two-pixel blue-grey band across rows 11-12, inside the one-pixel frame."""
    size = len(rows)
    out = [list(row) for row in rows]
    for y in (size - 5, size - 4):
        for x in range(1, size - 1):
            out[y][x] = tint(BLUE_GREY, rows[y][x], 0.85)
    return out


def capital_variant(rows):
    """A darker frame, and a three-pixel amber band across rows 10-12 with dark hazard notches."""
    size = len(rows)
    out = [list(row) for row in rows]
    for y in range(size):
        for x in range(size):
            if x in (0, size - 1) or y in (0, size - 1):
                out[y][x] = darken(rows[y][x], 0.6)
    for y in (size - 6, size - 5, size - 4):
        for x in range(1, size - 1):
            notch = (x + y) % 4 == 0
            out[y][x] = tint(AMBER_DARK if notch else AMBER, rows[y][x], 0.9)
    return out


def textures_of(model):
    return [value.split("/", 1)[1] for value in model.get("textures", {}).values()
            if value.startswith("voidcraft:block/")]


def rewrite(text, old, new):
    """Replaces one quoted resource reference, whole-token, in a JSON asset's own text."""
    return text.replace(f'"voidcraft:block/{old}"', f'"voidcraft:block/{new}"')


def render_class_variants():
    derived = set()
    for block, grades in FAMILIES.items():
        blockstate = (ASSETS / "blockstates" / f"{block}.json").read_text()
        model_text = (ASSETS / "models" / "block" / f"{block}.json").read_text()
        model = json.loads(model_text)
        for grade in grades:
            variant = f"{block}_{grade}"
            (ASSETS / "blockstates" / f"{variant}.json").write_text(rewrite(blockstate, block, variant))
            variant_model = model_text
            for texture in sorted(set(textures_of(model))):
                variant_model = rewrite(variant_model, texture, f"{texture}_{grade}")
                derived.add((texture, grade))
            (ASSETS / "models" / "block" / f"{variant}.json").write_text(variant_model)
            (ASSETS / "models" / "item" / f"{variant}.json").write_text(
                '{\n  "parent": "voidcraft:block/%s"\n}\n' % variant)
            print(f"wrote assets for voidcraft:{variant}")
    for texture, grade in sorted(derived):
        rows = read_png(TEXTURES / f"{texture}.png")
        out = light_variant(rows) if grade == LIGHT else capital_variant(rows)
        write_png(TEXTURES / f"{texture}_{grade}.png", out)


# -------------------------------------------------------------------------------- capital hull

# The four capital hull and marking blocks are drawn procedurally, not derived from a standard
# texture: they clad a Starfleet-style flagship, so they carry no class band and read as a clean
# painted hull rather than a tinted `hull_plate`. Every value below is a fixed constant and the only
# "noise" is an integer hash of the pixel's own coordinates, so the output is byte-for-byte stable.

SIZE = 16
STARFLEET_GREY = (184, 190, 198)   # #B8BEC6 - capital_hull_plate
GUNMETAL = (110, 117, 126)         # #6E757E - capital_armor
MARKING_DARK = (28, 32, 38)        # #1C2026 - hull_marking
MARKING_LIGHT = (232, 236, 239)    # #E8ECEF - hull_marking_light

# The hull plate's aztec layout: five interlocking panels, one letter per pixel, sixteen columns by
# sixteen rows. The tile wraps, and the layout is drawn so that a block's edges are mostly *not*
# seams: panels A and B run straight through the top/bottom edge and panel D through the
# left/right one, so a large hull reads as continuous plating rather than a one-block grid. A seam
# is drawn wherever a pixel's panel differs from the panel to its left or above it.
AZTEC = (
    "AAAAAAAAAAAABBBB",
    "AAAAAAAAAAAABBBB",
    "AAAAAAAAAAAABBBB",
    "AAAAAACCCCCCBBBB",
    "AAAAAACCCCCCBBBB",
    "AAAAAACCCCCCBBBB",
    "DDDDDDCCCCCCBBDD",
    "DDDDDDCCCCCCCCDD",
    "DDDDDDCCCCCCCCDD",
    "DDDDDDEEEEEEEEDD",
    "DDDDDDEEEEEEEEDD",
    "DDDDDDEEEEEEEEDD",
    "AAAAAAAAAAEEEEEE",
    "AAAAAAAAAAEEEEEE",
    "AAAAAAAAAAAABBBB",
    "AAAAAAAAAAAABBBB",
)
# Each aztec panel's paint is a few shades off its neighbours, which is the whole of the effect.
AZTEC_TONE = {"A": 0, "B": 4, "C": -4, "D": 2, "E": -3}


def aztec_seam(x, y):
    panel = AZTEC[y][x]
    return panel != AZTEC[y][(x - 1) % SIZE] or panel != AZTEC[(y - 1) % SIZE][x]


def armour_seam(x, y):
    """Capital armour's belts: two eight-row courses, the lower one offset half a plate (brick bond)."""
    if y in (0, SIZE // 2):
        return True
    return x == (0 if y < SIZE // 2 else SIZE // 2)


def armour_plate(x, y):
    """Which course a non-seam armour pixel belongs to, for its tone. Each course is one plate: the
    lower one runs from its butt joint at x=8 across the block edge to the next block's x=7."""
    return 0 if y < SIZE // 2 else 1


def grain(x, y, salt):
    """A deterministic value in [-1, 1] from the pixel's coordinates: paint grain, not randomness."""
    h = (x * 73856093) ^ (y * 19349663) ^ (salt * 83492791)
    h = ((h ^ (h >> 13)) * 1274126177) & 0xFFFFFFFF
    return ((h >> 8) % 201 - 100) / 100.0


def shade(colour, delta):
    return tuple(max(0, min(255, int(round(channel + delta)))) for channel in colour) + (255,)


def panelled(base, seam, tone, seam_delta, bevel, grain_amplitude, salt):
    """A painted panel texture: seams recessed, a lit and a shadowed bevel either side of each seam.

    Light falls from above, so the pixel just below a horizontal seam is the groove's lit wall and
    the pixel just above it the shadowed one; vertical seams, side-lit, get the same bevel at half
    strength. Every neighbour wraps, so the bevel is continuous across block edges.
    """
    rows = []
    for y in range(SIZE):
        row = []
        for x in range(SIZE):
            if seam(x, y):
                delta = seam_delta + grain(x, y, salt) * grain_amplitude * 0.5
            else:
                delta = tone(x, y) + grain(x, y, salt) * grain_amplitude
                if seam(x, (y - 1) % SIZE):
                    delta += bevel
                elif seam((x - 1) % SIZE, y):
                    delta += bevel / 2
                if seam(x, (y + 1) % SIZE):
                    delta -= bevel
                elif seam((x + 1) % SIZE, y):
                    delta -= bevel / 2
            row.append(shade(base, delta))
        rows.append(row)
    return rows


def capital_hull_plate():
    """Light Starfleet grey, subtly darker aztec panel lines, faint bevels at the seams."""
    return panelled(STARFLEET_GREY, aztec_seam, lambda x, y: AZTEC_TONE[AZTEC[y][x]],
                    seam_delta=-11, bevel=4, grain_amplitude=1.0, salt=1)


# One bolt head at each end of every armour plate, drawn in the plate's own grey: a raised pixel
# and the shadow it casts down and to the right.
ARMOUR_BOLTS = ((3, 4), (13, 4), (5, 12), (11, 12))
ARMOUR_TONE = (0, -4)


def capital_armour():
    """Darker gunmetal armour belts with heavy recessed plate seams and deep bevels."""
    rows = panelled(GUNMETAL, armour_seam, lambda x, y: ARMOUR_TONE[armour_plate(x, y)],
                    seam_delta=-46, bevel=14, grain_amplitude=2.5, salt=2)
    for (x, y) in ARMOUR_BOLTS:
        rows[y][x] = shade(GUNMETAL, ARMOUR_TONE[armour_plate(x, y)] + 20)
        rows[y + 1][x + 1] = shade(GUNMETAL, -18)
    return rows


def flat_paint(colour, salt):
    """Flat marking paint: one colour, a grain too faint to read as texture, and no seams, so
    letters laid out in these blocks read as continuous strokes."""
    return [[shade(colour, grain(x, y, salt)) for x in range(SIZE)] for y in range(SIZE)]


def write_cube(block, texture):
    (ASSETS / "blockstates" / f"{block}.json").write_text(
        '{\n  "variants": {\n    "": {\n      "model": "voidcraft:block/%s"\n    }\n  }\n}\n' % block)
    (ASSETS / "models" / "block" / f"{block}.json").write_text(
        '{\n  "parent": "block/cube_all",\n  "textures": {\n    "all": "voidcraft:block/%s"\n  }\n}\n'
        % texture)
    (ASSETS / "models" / "item" / f"{block}.json").write_text(
        '{\n  "parent": "voidcraft:block/%s"\n}\n' % block)
    print(f"wrote assets for voidcraft:{block}")


def render_capital_hull():
    write_png(TEXTURES / "capital_hull_plate.png", capital_hull_plate())
    write_png(TEXTURES / "capital_armor.png", capital_armour())
    write_png(TEXTURES / "hull_marking.png", flat_paint(MARKING_DARK, 3))
    write_png(TEXTURES / "hull_marking_light.png", flat_paint(MARKING_LIGHT, 4))
    for block in ("capital_armor", "capital_hull_plate", "hull_marking", "hull_marking_light"):
        write_cube(block, block)


# ---------------------------------------------------------------------------------- phaser array

# Issue #272's phaser array has no pre-existing standard texture to derive from, so its standard
# front and side are drawn here, before the class pass derives its light and capital variants from
# them exactly as it does every other family's. The front is a gunmetal mount carrying a long
# golden emitter strip - the part of a phaser array that glows when it fires - between dark end
# caps, kept in the upper half so the light and capital class bands below never run into it; the
# side is the mount's plating with the strip's edge showing as a dim gold line.

PHASER_PLATE = (86, 93, 102)
PHASER_FRAME = (42, 46, 52)
PHASER_CORE = (255, 214, 92)
PHASER_EDGE = (200, 132, 30)
PHASER_CAP = (30, 32, 36)
PHASER_DIM = (154, 106, 30)


def phaser_front():
    rows = []
    for y in range(SIZE):
        row = []
        for x in range(SIZE):
            if x in (0, SIZE - 1) or y in (0, SIZE - 1):
                colour = PHASER_FRAME
            elif 4 <= y <= 7 and x in (1, 2, SIZE - 3, SIZE - 2):
                colour = PHASER_CAP
            elif y in (5, 6) and 3 <= x <= SIZE - 4:
                colour = shade(PHASER_CORE, 6 * grain(x, y, 5))[:3]
            elif y in (4, 7) and 3 <= x <= SIZE - 4:
                colour = shade(PHASER_EDGE, 8 * grain(x, y, 6))[:3]
            elif y in (2, 9) and x % 3 == 1:
                colour = PHASER_FRAME
            else:
                colour = shade(PHASER_PLATE, 5 * grain(x, y, 7))[:3]
            row.append(colour + (255,))
        rows.append(row)
    return rows


def phaser_side():
    rows = []
    for y in range(SIZE):
        row = []
        for x in range(SIZE):
            if x in (0, SIZE - 1) or y in (0, SIZE - 1) or y in (3, 9):
                colour = PHASER_FRAME
            elif y == 6 and 2 <= x <= SIZE - 3:
                colour = PHASER_DIM
            else:
                colour = shade(PHASER_PLATE, 5 * grain(x, y, 8))[:3]
            row.append(colour + (255,))
        rows.append(row)
    return rows


def render_phaser_array():
    write_png(TEXTURES / "phaser_array_front.png", phaser_front())
    write_png(TEXTURES / "phaser_array_side.png", phaser_side())
    (ASSETS / "blockstates" / "phaser_array.json").write_text(
        (ASSETS / "blockstates" / "beam_mount.json").read_text()
        .replace('"voidcraft:block/beam_mount"', '"voidcraft:block/phaser_array"'))
    (ASSETS / "models" / "block" / "phaser_array.json").write_text(
        '{\n  "parent": "block/orientable",\n  "textures": {\n'
        '    "top": "voidcraft:block/phaser_array_side",\n'
        '    "front": "voidcraft:block/phaser_array_front",\n'
        '    "side": "voidcraft:block/phaser_array_side"\n  }\n}\n')
    (ASSETS / "models" / "item" / "phaser_array.json").write_text(
        '{\n  "parent": "voidcraft:block/phaser_array"\n}\n')
    print("wrote assets for voidcraft:phaser_array")


# ---------------------------------------------------------------------------- fire-control array

# ADR-0192's fire-control array has no earlier texture either. Its front is the search and survey
# arrays' gunmetal with a ranging glass in it: dark, with a lit red crosshair through it and a pale
# aperture, the red of Tactical's keys, kept above the class bands as the phaser's strip is. Its
# sides are the point-defense mount's plating, which the other two arrays already wear.

FIRE_PLATE = (78, 84, 94)
FIRE_FRAME = (40, 44, 50)
FIRE_GLASS = (22, 26, 32)
FIRE_RIM = (120, 128, 138)
FIRE_RED = (255, 74, 61)
FIRE_PALE = (255, 180, 168)


def fire_control_front():
    rows = []
    cx, cy, radius = 7.5, 6.0, 4.6
    for y in range(SIZE):
        row = []
        for x in range(SIZE):
            dx, dy = x - cx, y - cy
            r = (dx * dx + dy * dy) ** 0.5
            if x in (0, SIZE - 1) or y in (0, SIZE - 1):
                colour = FIRE_FRAME
            elif r < 0.9:
                colour = FIRE_PALE
            elif r < radius - 0.6 and (abs(dx) < 0.6 or abs(dy - 0.5) < 0.6 or abs(dy + 0.5) < 0.1):
                colour = FIRE_RED if r > 1.6 else FIRE_PALE
            elif r < radius - 0.6:
                colour = shade(FIRE_GLASS, 4 * grain(x, y, 11))[:3]
            elif r < radius + 0.4:
                colour = FIRE_RIM
            elif y == 12 and 3 <= x <= SIZE - 4 and x % 2:
                colour = FIRE_RED
            else:
                colour = shade(FIRE_PLATE, 5 * grain(x, y, 12))[:3]
            row.append(colour + (255,))
        rows.append(row)
    return rows


def render_fire_control_array():
    write_png(TEXTURES / "fire_control_array_front.png", fire_control_front())
    (ASSETS / "models" / "block" / "fire_control_array.json").write_text(
        '{\n  "parent": "block/orientable",\n  "textures": {\n'
        '    "top": "voidcraft:block/pointdefense_mount_side",\n'
        '    "front": "voidcraft:block/fire_control_array_front",\n'
        '    "side": "voidcraft:block/pointdefense_mount_side"\n  }\n}\n')
    print("wrote assets for voidcraft:fire_control_array")


# --------------------------------------------------------------------------- structural scanner

# Plan 6.3's structural scanner. Its front is the same gunmetal with a square raster glass in it: dark, ruled across
# with the dim lines it sweeps a hull in and one of them lit hot where the sweep is, amber because it runs hotter than
# anything else a ship senses with. Two heat slots under it, and the point-defense mount's plating on its sides.

SCAN_AMBER = (255, 154, 46)
SCAN_HOT = (255, 224, 176)


def structural_scanner_front():
    rows = []
    sweep = 5
    for y in range(SIZE):
        row = []
        for x in range(SIZE):
            if x in (0, SIZE - 1) or y in (0, SIZE - 1):
                colour = FIRE_FRAME
            elif 2 <= x <= SIZE - 3 and 2 <= y <= 10:
                if x in (2, SIZE - 3) or y in (2, 10):
                    colour = FIRE_RIM
                elif y == sweep:
                    colour = SCAN_HOT if 4 <= x <= SIZE - 5 else SCAN_AMBER
                elif y % 2 == 0:
                    colour = shade(SCAN_AMBER, -70 - 8 * abs(y - sweep))[:3]
                else:
                    colour = shade(FIRE_GLASS, 4 * grain(x, y, 13))[:3]
            elif y in (12, 13) and 3 <= x <= SIZE - 4 and x % 3 != 2:
                colour = SCAN_AMBER if y == 12 else shade(SCAN_AMBER, -60)[:3]
            else:
                colour = shade(FIRE_PLATE, 5 * grain(x, y, 14))[:3]
            row.append(colour + (255,))
        rows.append(row)
    return rows


def render_structural_scanner():
    write_png(TEXTURES / "structural_scanner_front.png", structural_scanner_front())
    (ASSETS / "models" / "block" / "structural_scanner.json").write_text(
        '{\n  "parent": "block/orientable",\n  "textures": {\n'
        '    "top": "voidcraft:block/pointdefense_mount_side",\n'
        '    "front": "voidcraft:block/structural_scanner_front",\n'
        '    "side": "voidcraft:block/pointdefense_mount_side"\n  }\n}\n')
    print("wrote assets for voidcraft:structural_scanner")


def main():
    render_phaser_array()
    render_fire_control_array()
    render_structural_scanner()
    render_class_variants()
    render_capital_hull()


if __name__ == "__main__":
    main()
