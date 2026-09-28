#!/usr/bin/env python3
"""Renders the artificial-gravity generator's faces (ADR-0079).

Deterministic and dependency-free (standard library only), like the other render-*.py scripts, so
`python3 scripts/render-gravity-generator-texture.py` regenerates the committed PNGs byte-for-byte.

The side is a machine casing round a violet field coil seen edge-on: three lit rings stacked
between steel bands, so a generator reads from across a room as the thing that holds the deck.
The top and bottom are the coil's end: concentric violet rings round a dark core.
"""

import struct
import zlib
from pathlib import Path

SIZE = 16

TEXTURES = (Path(__file__).resolve().parent.parent / "modules" / "voidcraft-client" / "src" / "main"
            / "resources" / "assets" / "voidcraft" / "textures" / "block")

CASING = (58, 62, 72)
CASING_EDGE = (34, 37, 44)
BOLT = (120, 128, 140)
BAND = (92, 98, 110)
COIL = (150, 96, 230)
COIL_HOT = (214, 180, 255)
CORE = (26, 20, 40)


def side(x, y):
    if x in (0, SIZE - 1) or y in (0, SIZE - 1):
        return CASING_EDGE
    if (x, y) in ((1, 1), (SIZE - 2, 1), (1, SIZE - 2), (SIZE - 2, SIZE - 2)):
        return BOLT
    if y in (3, 7, 11):
        return BAND
    if 3 <= x <= 12 and y in (5, 9, 13) or 3 <= x <= 12 and y in (4, 8, 12) and 5 <= x <= 10:
        return COIL_HOT if 6 <= x <= 9 else COIL
    return CASING


def end(x, y):
    if x in (0, SIZE - 1) or y in (0, SIZE - 1):
        return CASING_EDGE
    cx = cy = (SIZE - 1) / 2.0
    r = ((x - cx) ** 2 + (y - cy) ** 2) ** 0.5
    if r < 2.0:
        return CORE
    if 2.8 <= r <= 3.6 or 5.2 <= r <= 6.0:
        return COIL_HOT if r < 4 else COIL
    return CASING


def png(width, height, rows):
    raw = b"".join(b"\x00" + bytes(channel for rgb in row for channel in rgb) for row in rows)

    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(raw, 9))
            + chunk(b"IEND", b""))


def main():
    for name, face in (("gravity_generator_side.png", side), ("gravity_generator_end.png", end)):
        rows = [[face(x, y) for x in range(SIZE)] for y in range(SIZE)]
        (TEXTURES / name).write_bytes(png(SIZE, SIZE, rows))


if __name__ == "__main__":
    main()
