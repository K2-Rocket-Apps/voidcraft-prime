#!/usr/bin/env python3
"""Renders the tractor emitter's two faces: its emitter lens and its plated sides (ADR-0072).

Deterministic and dependency-free (standard library only), like the other render-*.py scripts, so
`python3 scripts/render-tractor-emitter-texture.py` regenerates the committed PNGs byte-for-byte.

The front — the face the beam leaves through, which is the block's FACING — is a dark plate frame
round a pale blue-white lens ringed by three concentric emitter coils: the beam's own colour
(ADR-0072 D10's "translucent pale blue-white"), so a hull seen from the front reads as something
that reaches rather than something that fires. The sides are the same plate with a single coil band
and corner bolts, so the front is unmistakable when the block is turned with the orientation dialog.
"""

import struct
import zlib
from pathlib import Path

SIZE = 16

TEXTURES = (Path(__file__).resolve().parent.parent / "modules" / "voidcraft-client" / "src" / "main"
            / "resources" / "assets" / "voidcraft" / "textures" / "block")

FRAME = (56, 62, 72)
FRAME_EDGE = (34, 38, 46)
BOLT = (122, 130, 142)
COIL = (78, 118, 150)
COIL_LIT = (120, 176, 214)
LENS_DARK = (40, 66, 92)
LENS = (170, 214, 240)
LENS_HOT = (236, 248, 255)


def front(x, y):
    if x in (0, SIZE - 1) or y in (0, SIZE - 1):
        return FRAME_EDGE
    if (x, y) in ((1, 1), (SIZE - 2, 1), (1, SIZE - 2), (SIZE - 2, SIZE - 2)):
        return BOLT
    cx = cy = (SIZE - 1) / 2.0
    r = ((x - cx) ** 2 + (y - cy) ** 2) ** 0.5
    if r > 6.8:
        return FRAME
    if 6.0 < r <= 6.8 or 4.6 < r <= 5.2:
        return COIL_LIT if (x + y) % 2 == 0 else COIL
    if 5.2 < r <= 6.0:
        return FRAME_EDGE
    heat = max(0.0, 1.0 - r / 4.6)
    base = LENS_HOT if heat > 0.6 else LENS
    shade = 0.35 + 0.65 * heat
    return tuple(int(round(LENS_DARK[i] + (base[i] - LENS_DARK[i]) * shade)) for i in range(3))


def side(x, y):
    if x in (0, SIZE - 1) or y in (0, SIZE - 1):
        return FRAME_EDGE
    if (x, y) in ((2, 2), (SIZE - 3, 2), (2, SIZE - 3), (SIZE - 3, SIZE - 3)):
        return BOLT
    if y in (7, 8):
        return COIL_LIT if x % 2 == 0 else COIL
    if y in (6, 9):
        return FRAME_EDGE
    return FRAME


def png(width, height, rows):
    raw = b"".join(b"\x00" + bytes(channel for rgb in row for channel in rgb) for row in rows)

    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(raw, 9))
            + chunk(b"IEND", b""))


def main():
    for name, painter in (("tractor_emitter_front.png", front), ("tractor_emitter_side.png", side)):
        rows = [[painter(x, y) for x in range(SIZE)] for y in range(SIZE)]
        path = TEXTURES / name
        path.write_bytes(png(SIZE, SIZE, rows))
        print(f"wrote {path}")


if __name__ == "__main__":
    main()
