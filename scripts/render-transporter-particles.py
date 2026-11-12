#!/usr/bin/env python3
"""The transporter's two particle sprites (plan section 14.3): a soft round mote and a four-pointed spark, 16 by 16,
white with alpha, so the beam's colour tints them. Drawn from a formula, so the same on every run; plain Python, so
the check runs where numpy is not installed.

    python3 scripts/render-transporter-particles.py           writes them
    python3 scripts/render-transporter-particles.py --check   fails when a committed sprite differs
"""
import math
import struct
import sys
import zlib

SIZE = 16
ROOT = "modules/voidcraft-client/src/main/resources/assets/voidcraft/textures/particle/"


def _clip(value, low, high):
    return min(max(value, low), high)


def _points():
    centre = (SIZE - 1) / 2.0
    for row in range(SIZE):
        yield [((column - centre) / centre, (row - centre) / centre) for column in range(SIZE)]


def mote():
    return [[_clip(1.0 - math.sqrt(x * x + y * y), 0.0, 1.0) ** 1.6 for x, y in row] for row in _points()]


def _spark(x, y):
    r = math.sqrt(x * x + y * y)
    arms = max(_clip(1.0 - abs(x) * 6.0, 0, 1) * _clip(1.0 - abs(y), 0, 1),
               _clip(1.0 - abs(y) * 6.0, 0, 1) * _clip(1.0 - abs(x), 0, 1))
    core = _clip(1.0 - r * 2.5, 0.0, 1.0)
    return _clip(max(arms, core), 0.0, 1.0)


def spark():
    return [[_spark(x, y) for x, y in row] for row in _points()]


def png(alpha):
    rows = []
    for row in alpha:
        line = bytearray(b"\x00")
        for value in row:
            line += bytes((255, 255, 255, int(round(value * 255))))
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
