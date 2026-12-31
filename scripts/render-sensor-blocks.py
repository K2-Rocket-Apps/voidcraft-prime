#!/usr/bin/env python3
"""Renders the long-range array's and the four survey instruments' textures, models and blockstates (ADR-0184).

Deterministic and dependency-free (standard library only), like the other render-*.py scripts, so
`python3 scripts/render-sensor-blocks.py` regenerates the committed files byte for byte, and
`python3 scripts/render-sensor-blocks.py --check` fails when any committed file differs from what it would write.

Every block is an orientable cube placed facing a way, as an array is: its front is the instrument's eye, its
sides are hull panels with a lit status strip, its top a vent grille. Each instrument has its own eye and colour so
a crew can tell them apart across a deck:

* long-range array: a listening ear of concentric rings, cyan;
* planet scanner: a banded planet under a scan line, green;
* far planet scanner: a telescope's lens and baffles, amber;
* solar system scanner: a star with a corona, gold;
* space sensor: a lattice dish with a sweep, violet.

The class shows the way it does on every other family: the number of pips on the status strip (one for light to
five for strategic), a heavier casing as the class rises, and a gold (supercapital) or red (strategic) trim.
"""

import json
import math
import struct
import sys
import zlib
from pathlib import Path

SIZE = 32
ROOT = Path(__file__).resolve().parent.parent / "modules" / "voidcraft-client" / "src" / "main" / "resources" \
    / "assets" / "voidcraft"
TEXTURES = ROOT / "textures" / "block"
BLOCK_MODELS = ROOT / "models" / "block"
ITEM_MODELS = ROOT / "models" / "item"
BLOCKSTATES = ROOT / "blockstates"

# suffix -> pips, casing, edge, trim
CLASSES = {
    "_light": (1, (78, 84, 94), (48, 52, 60), None),
    "": (2, (64, 70, 82), (38, 42, 50), None),
    "_capital": (3, (52, 56, 66), (28, 30, 36), None),
    "_supercapital": (4, (44, 47, 56), (22, 24, 30), (200, 160, 70)),
    "_strategic": (5, (36, 38, 46), (16, 17, 22), (190, 60, 60)),
}

# block -> (lit colour, bright colour)
INSTRUMENTS = {
    "long_range_array": ((40, 170, 190), (150, 240, 250)),
    "planet_scanner": ((60, 170, 90), (170, 250, 180)),
    "deep_planet_scanner": ((200, 140, 50), (255, 215, 140)),
    "stellar_scanner": ((215, 175, 50), (255, 245, 180)),
    "space_sensor": ((130, 90, 200), (210, 180, 255)),
}


def blank(colour):
    return [[colour for _ in range(SIZE)] for _ in range(SIZE)]


def mix(a, b, t):
    t = max(0.0, min(1.0, t))
    return tuple(int(round(a[i] + (b[i] - a[i]) * t)) for i in range(3))


def frame(rows, casing, edge, trim):
    """A riveted casing: a dark edge, a bevel, and a trim line for the two heaviest classes."""
    for y in range(SIZE):
        for x in range(SIZE):
            border = min(x, y, SIZE - 1 - x, SIZE - 1 - y)
            if border == 0:
                rows[y][x] = edge
            elif border == 1:
                rows[y][x] = mix(casing, (255, 255, 255), 0.12) if x < y else mix(casing, edge, 0.5)
            elif border == 2 and trim is not None:
                rows[y][x] = trim
    for x, y in ((3, 3), (SIZE - 4, 3), (3, SIZE - 4), (SIZE - 4, SIZE - 4)):
        rows[y][x] = mix(casing, (255, 255, 255), 0.35)
        rows[y + 1][x] = mix(casing, edge, 0.6)


def eye(block, lit, bright, casing):
    rows = blank(casing)
    c = (SIZE - 1) / 2.0
    well = mix(casing, (0, 0, 0), 0.55)
    for y in range(SIZE):
        for x in range(SIZE):
            dx, dy = x - c, y - c
            r = math.hypot(dx, dy)
            angle = math.atan2(dy, dx)
            if r > 11.5:
                continue
            colour = mix(well, casing, r / 14.0)
            if block == "long_range_array":
                ring = r % 3.0
                if ring < 1.0 and r > 2:
                    colour = mix(lit, bright, 1.0 - r / 12.0)
                if r < 2.0:
                    colour = bright
            elif block == "planet_scanner":
                if r < 8.5:
                    band = int((dy + 9) / 3) % 2
                    colour = mix(lit, (30, 90, 50), 0.45 if band else 0.0)
                    colour = mix(colour, (0, 0, 0), max(0.0, (dx + dy) / 18.0))
                if abs(dy + 3) < 0.6 and r < 11:
                    colour = bright
            elif block == "deep_planet_scanner":
                if r < 9.5 and int(r) % 3 == 0:
                    colour = mix(casing, (0, 0, 0), 0.3)
                if r < 5.0:
                    colour = mix(lit, bright, 1.0 - r / 5.0)
                if 2.0 < r < 3.2 and -2.4 < angle < -1.2:
                    colour = (255, 255, 255)
            elif block == "stellar_scanner":
                spokes = abs(math.cos(angle * 4))
                if r < 4.0:
                    colour = mix(bright, (255, 255, 255), 1.0 - r / 4.0)
                elif r < 10.5 and spokes > 0.92:
                    colour = mix(lit, well, (r - 4) / 7.0)
                elif r < 6.0:
                    colour = mix(lit, well, (r - 4) / 2.0)
            elif block == "space_sensor":
                if r < 10.5 and (x % 4 == 0 or y % 4 == 0):
                    colour = mix(lit, well, r / 12.0)
                if r < 10.5 and -0.35 < angle < 0.0:
                    colour = mix(bright, colour, r / 14.0)
                if r < 1.6:
                    colour = bright
            rows[y][x] = colour
    return rows


def side(lit, bright, casing, pips):
    rows = blank(casing)
    for y in range(6, SIZE - 6, 6):
        for x in range(4, SIZE - 4):
            rows[y][x] = mix(casing, (0, 0, 0), 0.3)
            rows[y + 1][x] = mix(casing, (255, 255, 255), 0.08)
    # The status strip: one lit pip per class step, the rest dark.
    strip_y = SIZE - 9
    for x in range(5, SIZE - 5):
        rows[strip_y][x] = (18, 20, 26)
        rows[strip_y + 1][x] = (18, 20, 26)
    for pip in range(5):
        x0 = 7 + pip * 4
        colour = bright if pip < pips else mix(lit, (18, 20, 26), 0.7)
        for x in range(x0, x0 + 2):
            rows[strip_y][x] = colour
            rows[strip_y + 1][x] = mix(colour, lit, 0.5)
    return rows


def top(casing, lit):
    rows = blank(casing)
    for y in range(6, SIZE - 6):
        for x in range(6, SIZE - 6):
            rows[y][x] = (20, 22, 28) if (y // 2) % 2 == 0 else mix(casing, (0, 0, 0), 0.2)
    for x in range(6, SIZE - 6):
        rows[SIZE // 2][x] = mix(lit, (20, 22, 28), 0.6)
    return rows


def png(rows):
    raw = b"".join(b"\x00" + bytes(channel for rgb in row for channel in rgb) for row in rows)

    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    header = struct.pack(">IIBBBBB", SIZE, SIZE, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(raw, 9)) \
        + chunk(b"IEND", b"")


def as_json(value):
    return (json.dumps(value, indent=2) + "\n").encode()


def outputs():
    files = {}
    for base, (lit, bright) in INSTRUMENTS.items():
        for suffix, (pips, casing, edge, trim) in CLASSES.items():
            block = f"{base}{suffix}"
            faces = {"front": eye(base, lit, bright, casing), "side": side(lit, bright, casing, pips),
                     "top": top(casing, lit)}
            for face, rows in faces.items():
                frame(rows, casing, edge, trim)
                files[TEXTURES / f"{block}_{face}.png"] = png(rows)
            files[BLOCK_MODELS / f"{block}.json"] = as_json({"parent": "block/orientable", "textures": {
                "top": f"voidcraft:block/{block}_top", "front": f"voidcraft:block/{block}_front",
                "side": f"voidcraft:block/{block}_side"}})
            files[ITEM_MODELS / f"{block}.json"] = as_json({"parent": f"voidcraft:block/{block}"})
            model = f"voidcraft:block/{block}"
            files[BLOCKSTATES / f"{block}.json"] = as_json({"variants": {
                "facing=north": {"model": model},
                "facing=east": {"model": model, "y": 90},
                "facing=south": {"model": model, "y": 180},
                "facing=west": {"model": model, "y": 270},
                "facing=up": {"model": model, "x": 270},
                "facing=down": {"model": model, "x": 90}}})
    return files


def main():
    check = "--check" in sys.argv[1:]
    stale = []
    for path, data in outputs().items():
        if check:
            if not path.exists() or path.read_bytes() != data:
                stale.append(path)
            continue
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
    if check:
        for path in stale:
            print(f"stale: {path}")
        print("sensor block assets: " + ("STALE" if stale else "current"))
        return 1 if stale else 0
    print(f"wrote {len(outputs())} sensor block files")
    return 0


if __name__ == "__main__":
    sys.exit(main())
