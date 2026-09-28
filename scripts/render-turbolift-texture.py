#!/usr/bin/env python3
"""Renders the turbolift pad's two faces (Issue #281).

Deterministic and dependency-free (standard library only), like the other render-*.py scripts, so
`python3 scripts/render-turbolift-texture.py` regenerates the committed PNGs byte-for-byte.

The top is what a crew member stands on: a dark deck plate with a lit blue ring and four chevrons
pointing in, so a pad reads as "stand here" from across a corridor. The side is the plate's edge:
a steel band with a thin lit seam, so a row of pads set into a deck still shows where each one is.
"""

import struct
import zlib
from pathlib import Path

SIZE = 16

TEXTURES = (Path(__file__).resolve().parent.parent / "modules" / "voidcraft-client" / "src" / "main"
            / "resources" / "assets" / "voidcraft" / "textures" / "block")

PLATE = (46, 52, 60)
PLATE_EDGE = (30, 34, 40)
BOLT = (118, 126, 138)
RING = (92, 196, 255)
RING_HOT = (190, 236, 255)
CORE = (24, 40, 58)
CHEVRON = (255, 176, 46)
STEEL = (86, 94, 106)
SEAM = (92, 196, 255)


def top(x, y):
    if x in (0, SIZE - 1) or y in (0, SIZE - 1):
        return PLATE_EDGE
    if (x, y) in ((1, 1), (SIZE - 2, 1), (1, SIZE - 2), (SIZE - 2, SIZE - 2)):
        return BOLT
    cx = cy = (SIZE - 1) / 2.0
    r = ((x - cx) ** 2 + (y - cy) ** 2) ** 0.5
    if 5.2 <= r <= 6.4:
        return RING_HOT if 5.6 <= r <= 6.0 else RING
    # Chevrons at the four compass points, pointing at the centre.
    if (x in (7, 8) and y in (2, 13)) or (y in (7, 8) and x in (2, 13)):
        return CHEVRON
    if r < 5.2:
        glow = max(0.0, 1.0 - r / 5.2)
        return tuple(int(round(CORE[i] + (RING[i] - CORE[i]) * 0.35 * glow)) for i in range(3))
    return PLATE


def side(x, y):
    if y in (0, SIZE - 1):
        return PLATE_EDGE
    if y in (2, 3):
        return SEAM if x % 4 != 0 else STEEL
    if x in (0, SIZE - 1):
        return PLATE_EDGE
    return STEEL if y < 6 else PLATE


def png(width, height, rows):
    raw = b"".join(b"\x00" + bytes(channel for rgb in row for channel in rgb) for row in rows)

    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(raw, 9))
            + chunk(b"IEND", b""))


def main():
    for name, face in (("turbolift_top.png", top), ("turbolift_side.png", side)):
        rows = [[face(x, y) for x in range(SIZE)] for y in range(SIZE)]
        (TEXTURES / name).write_bytes(png(SIZE, SIZE, rows))


if __name__ == "__main__":
    main()
