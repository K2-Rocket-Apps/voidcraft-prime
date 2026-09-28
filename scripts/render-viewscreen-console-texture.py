#!/usr/bin/env python3
"""Renders the block textures for the ADR-0078 viewscreen console.

Deterministic and dependency-free: standard library only, the same PNG writer as
`scripts/render-bridge-console-textures.py`, so every committed PNG can be regenerated
byte-for-byte with `python3 scripts/render-viewscreen-console-texture.py`.

The console is the main viewer's own station, so its front face is a small picture — a sky over a
horizon, with a lock bracket in it — above a row of keys, in the same gunmetal frame as the other
bridge consoles. Its accent is the cyan the console screen's border uses.
"""

import struct
import zlib
from pathlib import Path

SIZE = 16

TEXTURES_DIR = (Path(__file__).resolve().parent.parent / "modules" / "voidcraft-client" / "src"
                / "main" / "resources" / "assets" / "voidcraft" / "textures" / "block")

FRAME_DARK = (28, 30, 34)
METAL_MID = (74, 78, 86)
METAL_LIGHT = (108, 112, 120)
ACCENT = (64, 200, 224)
SKY_HIGH = (36, 72, 120)
SKY_LOW = (84, 132, 176)
GROUND = (44, 70, 52)
BRACKET = (236, 196, 72)
KEY = (32, 44, 56)
KEY_LIT = (64, 200, 224)


def front_pixel(x, y):
    """A picture above a row of keys, in a dark frame."""
    if x in (0, SIZE - 1) or y in (0, SIZE - 1):
        return (*FRAME_DARK, 255)
    if 2 <= x <= SIZE - 3 and 2 <= y <= 9:
        # The lock bracket's four corners around the middle of the picture.
        corner = (x in (5, 10) and y in (3, 4, 7, 8)) or (y in (3, 8) and x in (5, 6, 9, 10))
        if corner:
            return (*BRACKET, 255)
        if y >= 8:
            return (*GROUND, 255)
        return (*(SKY_HIGH if y <= 5 else SKY_LOW), 255)
    if y in (11, 12) and 2 <= x <= SIZE - 3:
        # Four keys, the first lit: the view on screen.
        column = (x - 2) % 3
        if column == 2:
            return (*METAL_MID, 255)
        return (*(KEY_LIT if x <= 3 else KEY), 255)
    return (*METAL_MID, 255)


def side_pixel(x, y):
    """Side face: mid-metal panel with a thin accent stripe naming the console's tint."""
    if x in (0, SIZE - 1) or y in (0, SIZE - 1):
        return (*FRAME_DARK, 255)
    if y in (7, 8):
        return (*ACCENT, 255)
    return (*METAL_MID, 255)


def top_pixel(x, y):
    """Top face: light metal with a small centred accent dot, seen when looking down."""
    if x in (0, SIZE - 1) or y in (0, SIZE - 1):
        return (*FRAME_DARK, 255)
    cx = cy = SIZE / 2.0 - 0.5
    if (x - cx) ** 2 + (y - cy) ** 2 <= 4.0:
        return (*ACCENT, 255)
    return (*METAL_LIGHT, 255)


def rows(pixel_fn):
    for y in range(SIZE):
        row = bytearray([0])  # PNG filter type 0 (None) for this scanline.
        for x in range(SIZE):
            row += bytes(pixel_fn(x, y))
        yield bytes(row)


def chunk(kind, payload):
    body = kind + payload
    return struct.pack(">I", len(payload)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)


def write_png(path, pixel_fn):
    raw = b"".join(rows(pixel_fn))
    png = b"\x89PNG\r\n\x1a\n"
    png += chunk(b"IHDR", struct.pack(">IIBBBBB", SIZE, SIZE, 8, 6, 0, 0, 0))
    png += chunk(b"IDAT", zlib.compress(raw, 9))
    png += chunk(b"IEND", b"")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(png)
    print(f"wrote {path} ({SIZE}x{SIZE}, {len(png)} bytes)")


def main():
    write_png(TEXTURES_DIR / "viewscreen_console_front.png", front_pixel)
    write_png(TEXTURES_DIR / "viewscreen_console_side.png", side_pixel)
    write_png(TEXTURES_DIR / "viewscreen_console_top.png", top_pixel)


if __name__ == "__main__":
    main()
