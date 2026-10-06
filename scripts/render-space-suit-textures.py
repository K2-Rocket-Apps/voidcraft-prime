#!/usr/bin/env python3
"""Renders the space suit's item icons and worn armour layers (ADR-0107).

Deterministic and dependency-free (standard library only), like the other render-*.py scripts, so
`python3 scripts/render-space-suit-textures.py` regenerates the committed PNGs byte-for-byte.

The suit reads as a pressure suit at a glance: white fabric, orange high-visibility bands at the
joints, grey hard parts, and a dark blue visor with a highlight. The worn layers follow vanilla's
64x32 humanoid armour layout; anything a piece does not cover stays transparent.
"""

import struct
import zlib
from pathlib import Path

ASSETS = (Path(__file__).resolve().parent.parent / "modules" / "voidcraft-client" / "src" / "main"
          / "resources" / "assets")
ITEMS = ASSETS / "voidcraft" / "textures" / "item"
# Vanilla resolves an armour material's layers as textures/models/armor/<name>_layer_N.png in the
# minecraft namespace, so the material is named voidcraft_space_suit and its layers live there.
ARMOR = ASSETS / "minecraft" / "textures" / "models" / "armor"

CLEAR = (0, 0, 0, 0)
WHITE = (232, 234, 238, 255)
SHADE = (196, 200, 208, 255)
ORANGE = (240, 128, 32, 255)
GREY = (110, 116, 126, 255)
DARK = (58, 62, 70, 255)
VISOR = (24, 46, 92, 255)
GLINT = (150, 196, 240, 255)
OUTLINE = (40, 42, 48, 255)


def png(width, height, pixels):
    raw = b"".join(b"\x00" + b"".join(bytes(pixels[y][x]) for x in range(width)) for y in range(height))

    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    header = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(raw, 9))
            + chunk(b"IEND", b""))


def canvas(width, height):
    return [[CLEAR for _ in range(width)] for _ in range(height)]


def fill(pixels, x0, y0, x1, y1, colour):
    for y in range(y0, y1):
        for x in range(x0, x1):
            pixels[y][x] = colour


def icon(mask, palette):
    """A 16x16 icon from 16 strings; each character names a palette colour, '.' is clear."""
    return [[palette.get(ch, CLEAR) for ch in row] for row in mask]


PALETTE = {"w": WHITE, "s": SHADE, "o": ORANGE, "g": GREY, "d": DARK, "v": VISOR, "h": GLINT,
           "k": OUTLINE}

HELMET = [
    "................",
    ".....kkkkkk.....",
    "...kkwwwwwwkk...",
    "..kwwwwwwwwwwk..",
    "..kwwkkkkkkwwk..",
    ".kwwkvvvvvvkwwk.",
    ".kwkvhhvvvvvkwk.",
    ".kwkvhvvvvvvkwk.",
    ".kwkvvvvvvvvkwk.",
    ".kwkvvvvvvvvkwk.",
    ".kwwkvvvvvvkwwk.",
    ".kswwkkkkkkwwsk.",
    "..kssggggggssk..",
    "..koooooooooook.",
    "...kkkkkkkkkkk..",
    "................",
]

SUIT = [
    "................",
    "...kkk....kkk...",
    "..kwwwkkkkwwwk..",
    ".kwwwwwggwwwwwk.",
    ".kwwwwgddgwwwwk.",
    ".kwowwgddgwwowk.",
    ".kwowwwggwwwowk.",
    ".kwkwwwwwwwwkwk.",
    ".kwkwwoooowwkwk.",
    ".kskwwwwwwwwksk.",
    ".kokswwwwwwskok.",
    "..k.kswwwwsk.k..",
    "....kssssssk....",
    "....kggggggk....",
    "....kkkkkkkk....",
    "................",
]

LEGGINGS = [
    "................",
    "....kkkkkkkk....",
    "....kggggggk....",
    "....kwwwwwwk....",
    "....kwwwwwwk....",
    "....kwwkkwwk....",
    "....kwwkkwwk....",
    "....kooggook....",
    "....kwwk.kwwk...",
    "....kwwk.kwwk...",
    "...kwwk..kwwk...",
    "...kwwk...kwwk..",
    "...ksok...ksok..",
    "...kssk...kssk..",
    "...kkkk...kkkk..",
    "................",
]

BOOTS = [
    "................",
    "................",
    "................",
    "................",
    "................",
    "...kkkk..kkkk...",
    "...koook.koook..",
    "...kwwwk.kwwwk..",
    "...kwwwk.kwwwk..",
    "...kwwwk.kwwwk..",
    "..kwwwwk.kwwwwk.",
    ".kwwwwwk.kwwwwwk",
    ".kggggdk.kggggdk",
    ".kddddddkddddddk",
    "..kkkkkk.kkkkkk.",
    "................",
]


def layer_one():
    """Helmet, chest piece and boots, on vanilla's 64x32 humanoid layout."""
    p = canvas(64, 32)
    # Head: the 32x16 block at the origin; the front face is (8,8)-(16,16).
    fill(p, 0, 0, 32, 16, WHITE)
    fill(p, 8, 0, 16, 8, SHADE)
    fill(p, 0, 14, 32, 16, ORANGE)
    fill(p, 8, 8, 16, 16, OUTLINE)
    fill(p, 9, 9, 15, 14, VISOR)
    fill(p, 10, 10, 12, 11, GLINT)
    fill(p, 10, 11, 11, 12, GLINT)
    # Body: (16,16)-(40,32); the front face is (20,20)-(28,32), the back (32,20)-(40,32).
    fill(p, 16, 16, 40, 32, WHITE)
    fill(p, 22, 21, 26, 25, GREY)
    fill(p, 23, 22, 25, 24, DARK)
    fill(p, 20, 27, 28, 28, ORANGE)
    fill(p, 33, 20, 39, 31, GREY)
    fill(p, 34, 21, 38, 22, DARK)
    # Arms: (40,16)-(56,32), with an orange band at the elbow and grey gloves.
    fill(p, 40, 16, 56, 32, WHITE)
    fill(p, 40, 25, 56, 26, ORANGE)
    fill(p, 40, 29, 56, 32, GREY)
    fill(p, 48, 16, 52, 20, GREY)
    # Legs carry only the boots here: the lower rows and the soles.
    fill(p, 0, 26, 16, 32, DARK)
    fill(p, 0, 26, 16, 27, ORANGE)
    fill(p, 8, 16, 12, 20, DARK)
    return p


def layer_two():
    """Leggings: the legs, and the belt line of the body region vanilla draws with them."""
    p = canvas(64, 32)
    fill(p, 0, 16, 16, 32, WHITE)
    fill(p, 4, 16, 8, 20, SHADE)
    fill(p, 0, 23, 16, 24, ORANGE)
    fill(p, 4, 22, 8, 25, GREY)
    fill(p, 16, 16, 40, 32, CLEAR)
    fill(p, 16, 28, 40, 32, GREY)
    fill(p, 20, 29, 28, 30, DARK)
    return p


def main():
    ITEMS.mkdir(parents=True, exist_ok=True)
    ARMOR.mkdir(parents=True, exist_ok=True)
    for name, mask in (("space_helmet", HELMET), ("space_suit", SUIT), ("space_leggings", LEGGINGS),
                       ("space_boots", BOOTS)):
        assert len(mask) == 16 and all(len(row) == 16 for row in mask), name
        (ITEMS / f"{name}.png").write_bytes(png(16, 16, icon(mask, PALETTE)))
    (ARMOR / "voidcraft_space_suit_layer_1.png").write_bytes(png(64, 32, layer_one()))
    (ARMOR / "voidcraft_space_suit_layer_2.png").write_bytes(png(64, 32, layer_two()))


if __name__ == "__main__":
    main()
