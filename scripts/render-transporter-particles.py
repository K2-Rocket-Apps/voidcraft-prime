#!/usr/bin/env python3
"""The transporter's two particle sprites (plan section 14.3): a soft round mote and a four-pointed spark, 16 by 16,
white with alpha, so the beam's colour tints them. Drawn from a formula, so the same on every run.

    python3 scripts/render-transporter-particles.py           writes them
    python3 scripts/render-transporter-particles.py --check   fails when a committed sprite differs
"""
import struct
import sys
import zlib

import numpy as np

SIZE = 16
ROOT = "modules/voidcraft-client/src/main/resources/assets/voidcraft/textures/particle/"


def _grid():
    centre = (SIZE - 1) / 2.0
    y, x = np.mgrid[0:SIZE, 0:SIZE]
    return (x - centre) / centre, (y - centre) / centre


def mote():
    x, y = _grid()
    r = np.sqrt(x * x + y * y)
    return np.clip(1.0 - r, 0.0, 1.0) ** 1.6


def spark():
    x, y = _grid()
    r = np.sqrt(x * x + y * y)
    arms = np.maximum(np.clip(1.0 - np.abs(x) * 6.0, 0, 1) * np.clip(1.0 - np.abs(y), 0, 1),
                      np.clip(1.0 - np.abs(y) * 6.0, 0, 1) * np.clip(1.0 - np.abs(x), 0, 1))
    core = np.clip(1.0 - r * 2.5, 0.0, 1.0)
    return np.clip(np.maximum(arms, core), 0.0, 1.0)


def png(alpha):
    a = (np.round(alpha * 255)).astype(np.uint8)
    rows = []
    for row in a:
        line = bytearray(b"\x00")
        for value in row:
            line += bytes((255, 255, 255, int(value)))
        rows.append(bytes(line))
    raw = b"".join(rows)

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)
    header = struct.pack(">IIBBBBB", SIZE, SIZE, 8, 6, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")


SPRITES = {"transporter_mote.png": mote, "transporter_spark.png": spark}


def main():
    check = sys.argv[1:] == ["--check"]
    differs = []
    for name, draw in SPRITES.items():
        data = png(draw())
        path = ROOT + name
        if check:
            try:
                with open(path, "rb") as kept:
                    if kept.read() != data:
                        differs.append(name)
            except FileNotFoundError:
                differs.append(name)
        else:
            with open(path, "wb") as out:
                out.write(data)
    if differs:
        print("transporter particle sprites differ from the script: " + ", ".join(differs))
        return 1
    print("transporter particle sprites " + ("match" if check else "written"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
