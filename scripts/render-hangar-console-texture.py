#!/usr/bin/env python3
"""Renders the hangar console's three faces (ADR-0076).

Deterministic and dependency-free (standard library only), like the other render-*.py scripts, so
`python3 scripts/render-hangar-console-texture.py` regenerates the committed PNGs byte-for-byte.

The front is the panel a crew member reads: a dark screen with an amber launch strip along its top,
a green docking bar under it, and a hatched deck line at the bottom, so a hangar console reads as
"flight deck" beside the blue bridge consoles. The side is the console's steel housing with a lit
seam; the top is its bezel.
"""

import struct
import zlib
from pathlib import Path

SIZE = 16

TEXTURES = (Path(__file__).resolve().parent.parent / "modules" / "voidcraft-client" / "src" / "main"
            / "resources" / "assets" / "voidcraft" / "textures" / "block")

FRAME = (38, 42, 48)
BEZEL = (70, 76, 86)
SCREEN = (16, 22, 28)
AMBER = (255, 176, 46)
AMBER_DIM = (150, 100, 30)
GREEN = (96, 214, 120)
HATCH_DARK = (30, 30, 30)
HATCH_LIGHT = (230, 196, 60)
STEEL = (86, 94, 106)
SEAM = (255, 176, 46)


def front(x, y):
    if x in (0, SIZE - 1) or y in (0, SIZE - 1):
        return FRAME
    if x in (1, SIZE - 2) or y in (1, SIZE - 2):
        return BEZEL
    if y in (3, 4) and 3 <= x <= 12:
        return AMBER if x % 3 != 0 else AMBER_DIM
    if y == 7 and 4 <= x <= 11:
        return GREEN
    if y in (12, 13):
        return HATCH_LIGHT if (x + y) % 4 < 2 else HATCH_DARK
    return SCREEN


def side(x, y):
    if x in (0, SIZE - 1) or y in (0, SIZE - 1):
        return FRAME
    if y == 5:
        return SEAM if x % 4 != 0 else STEEL
    return STEEL


def top(x, y):
    if x in (0, SIZE - 1) or y in (0, SIZE - 1):
        return FRAME
    if x in (1, SIZE - 2) or y in (1, SIZE - 2):
        return BEZEL
    return STEEL


def png(width, height, rows):
    raw = b"".join(b"\x00" + bytes(channel for rgb in row for channel in rgb) for row in rows)

    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(raw, 9))
            + chunk(b"IEND", b""))


def main():
    for name, face in (("hangar_console_front.png", front), ("hangar_console_side.png", side),
                       ("hangar_console_top.png", top)):
        rows = [[face(x, y) for x in range(SIZE)] for y in range(SIZE)]
        (TEXTURES / name).write_bytes(png(SIZE, SIZE, rows))


if __name__ == "__main__":
    main()
