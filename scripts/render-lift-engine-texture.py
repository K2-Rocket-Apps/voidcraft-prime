#!/usr/bin/env python3
"""Renders the lift engine's nozzle face: a ventral lift fan behind a grille.

Deterministic and dependency-free (standard library only), like the other render-*.py scripts, so
`python3 scripts/render-lift-engine-texture.py` regenerates the committed PNG byte-for-byte. The
lift engine's sides reuse the main engine's side texture; only the face that points where the
exhaust goes is its own: a dark plate frame round a round fan, its blades crossed by grille bars
and lit from inside by the same orange the main engine's nozzle glows, so a hull seen from below
reads as something that pushes.
"""

import struct
import zlib
from pathlib import Path

SIZE = 16

OUTPUT = (Path(__file__).resolve().parent.parent / "modules" / "voidcraft-client" / "src" / "main"
          / "resources" / "assets" / "voidcraft" / "textures" / "block" / "lift_engine_grille.png")

FRAME = (58, 62, 70)
FRAME_EDGE = (36, 39, 45)
BOLT = (120, 126, 136)
DUCT = (22, 18, 16)
GLOW = (255, 138, 43)
GLOW_HOT = (255, 214, 150)
BAR = (84, 90, 100)


def pixel(x, y):
    if x in (0, SIZE - 1) or y in (0, SIZE - 1):
        return FRAME_EDGE
    if (x, y) in ((1, 1), (SIZE - 2, 1), (1, SIZE - 2), (SIZE - 2, SIZE - 2)):
        return BOLT
    cx = cy = (SIZE - 1) / 2.0
    r = ((x - cx) ** 2 + (y - cy) ** 2) ** 0.5
    if r > 6.6:
        return FRAME
    if r > 5.8:
        return FRAME_EDGE
    if y % 3 == 0:
        return BAR
    if r < 1.6:
        return BAR
    heat = max(0.0, 1.0 - r / 5.8)
    base = GLOW_HOT if heat > 0.55 else GLOW
    shade = 0.45 + 0.55 * heat
    return tuple(int(round(DUCT[i] + (base[i] - DUCT[i]) * shade)) for i in range(3))


def png(width, height, rows):
    raw = b"".join(b"\x00" + bytes(channel for rgb in row for channel in rgb) for row in rows)

    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(raw, 9))
            + chunk(b"IEND", b""))


def main():
    rows = [[pixel(x, y) for x in range(SIZE)] for y in range(SIZE)]
    OUTPUT.write_bytes(png(SIZE, SIZE, rows))
    print(f"wrote {OUTPUT}")


if __name__ == "__main__":
    main()
