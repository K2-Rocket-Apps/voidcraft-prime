#!/usr/bin/env python3
"""Renders the warp coils' textures, block models, item models and blockstates (Issue #43, ADR-0171).

Deterministic and dependency-free (standard library only), like the other render-*.py scripts, so
`python3 scripts/render-warp-blocks.py` regenerates the committed files byte for byte, and
`python3 scripts/render-warp-blocks.py --check` fails when any committed file differs from what it would write.

A coil is a column like a log: its `axis` block state is the way its rings run, its end is the ring seen
head-on, and its sides are the ring bands seen edge-on. The bands are what light up. The server writes the
coil's `glow` (idle, charging, ready, engaged, venting, fault) and, while charging, `charge` (0 to 4 quarters
of the field) onto the block state from committed warp state; each pair gets its own side texture, so a
charging nacelle visibly fills band by band and burns white-blue at warp. Three classes differ in casing and
band count: a light coil has three bands, a standard four, a capital five with a heavier casing.
"""

import json
import struct
import sys
import zlib
from pathlib import Path

SIZE = 16
ROOT = Path(__file__).resolve().parent.parent / "modules" / "voidcraft-client" / "src" / "main" / "resources" \
    / "assets" / "voidcraft"
TEXTURES = ROOT / "textures" / "block"
BLOCK_MODELS = ROOT / "models" / "block"
ITEM_MODELS = ROOT / "models" / "item"
BLOCKSTATES = ROOT / "blockstates"

CLASSES = {
    "_light": {"bands": 3, "casing": (66, 72, 82), "edge": (40, 44, 52)},
    "": {"bands": 4, "casing": (56, 62, 74), "edge": (32, 36, 44)},
    "_capital": {"bands": 5, "casing": (44, 48, 58), "edge": (24, 26, 32)},
}
GLOWS = ("idle", "charging", "ready", "engaged", "venting", "fault")
DARK_BAND = (30, 40, 62)
# Each glow's lit band colour and its bright core line.
LIT = {
    "charging": ((60, 140, 255), (150, 205, 255)),
    "ready": ((90, 170, 255), (200, 230, 255)),
    "engaged": ((170, 215, 255), (250, 252, 255)),
    "venting": ((230, 120, 40), (255, 190, 120)),
    "fault": ((200, 40, 40), (255, 110, 90)),
}
BOLT = (128, 136, 150)


def band_rows(bands):
    """The y of each band's top row: bands two pixels tall, spaced evenly between the casing edges."""
    gap = (SIZE - 2 - 2 * bands) / (bands + 1)
    return [round(1 + gap * (i + 1) + 2 * i) for i in range(bands)]


def side(spec, glow, charge):
    bands = band_rows(spec["bands"])
    lit = 0
    if glow == "charging":
        lit = round(spec["bands"] * charge / 4)
    elif glow in ("ready", "engaged", "venting", "fault"):
        lit = spec["bands"]
    rows = []
    for y in range(SIZE):
        row = []
        for x in range(SIZE):
            pixel = spec["casing"]
            if x in (0, SIZE - 1) or y in (0, SIZE - 1):
                pixel = spec["edge"]
            elif (x, y) in ((1, 1), (SIZE - 2, 1), (1, SIZE - 2), (SIZE - 2, SIZE - 2)):
                pixel = BOLT
            elif x in (2, SIZE - 3):
                pixel = spec["edge"]
            else:
                for index, top in enumerate(bands):
                    if top <= y <= top + 1 and 3 <= x <= SIZE - 4:
                        on = index < lit
                        if glow == "fault":
                            on = (index + x // 3) % 2 == 0
                        if on:
                            colour, core = LIT[glow]
                            pixel = core if y == top and 5 <= x <= SIZE - 6 else colour
                        else:
                            pixel = DARK_BAND
            row.append(pixel)
        rows.append(row)
    return rows


def end(spec, glow):
    rows = []
    centre = (SIZE - 1) / 2.0
    colour, core = LIT.get(glow, (DARK_BAND, DARK_BAND))
    for y in range(SIZE):
        row = []
        for x in range(SIZE):
            r = ((x - centre) ** 2 + (y - centre) ** 2) ** 0.5
            pixel = spec["casing"]
            if x in (0, SIZE - 1) or y in (0, SIZE - 1):
                pixel = spec["edge"]
            elif r < 2.2:
                pixel = core if glow in ("engaged", "ready") else (18, 22, 34)
            elif 4.2 <= r <= 5.4:
                pixel = colour if glow != "idle" else DARK_BAND
            elif 6.2 <= r <= 6.9:
                pixel = spec["edge"]
            row.append(pixel)
        rows.append(row)
    return rows


def png(rows):
    raw = b"".join(b"\x00" + bytes(channel for rgb in row for channel in rgb) for row in rows)

    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    header = struct.pack(">IIBBBBB", SIZE, SIZE, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(raw, 9)) \
        + chunk(b"IEND", b"")


def variant_name(glow, charge):
    return glow if glow != "charging" else f"charging_{charge}"


def outputs():
    files = {}
    for suffix, spec in CLASSES.items():
        block = f"warp_coil{suffix}"
        variants = {}
        for glow in GLOWS:
            files[TEXTURES / f"{block}_end_{glow}.png"] = png(end(spec, glow))
            charges = range(5) if glow == "charging" else (0,)
            for charge in charges:
                name = variant_name(glow, charge)
                files[TEXTURES / f"{block}_side_{name}.png"] = png(side(spec, glow, charge))
                model = {"parent": "minecraft:block/cube_column", "textures": {
                    "end": f"voidcraft:block/{block}_end_{glow}",
                    "side": f"voidcraft:block/{block}_side_{name}"}}
                files[BLOCK_MODELS / f"{block}_{name}.json"] = (json.dumps(model, indent=2) + "\n").encode()
        for axis, rotation in (("y", {}), ("z", {"x": 90}), ("x", {"x": 90, "y": 90})):
            for glow in GLOWS:
                for charge in range(5):
                    name = variant_name(glow, charge if glow == "charging" else 0)
                    entry = {"model": f"voidcraft:block/{block}_{name}"}
                    entry.update(rotation)
                    variants[f"axis={axis},charge={charge},glow={glow}"] = entry
        files[BLOCKSTATES / f"{block}.json"] = (json.dumps({"variants": variants}, indent=2) + "\n").encode()
        files[ITEM_MODELS / f"{block}.json"] = (json.dumps({"parent": f"voidcraft:block/{block}_ready"}, indent=2)
                                                + "\n").encode()
        # The block's own model, as every registered block has: the dark, idle coil.
        files[BLOCK_MODELS / f"{block}.json"] = (json.dumps({"parent": f"voidcraft:block/{block}_idle"}, indent=2)
                                                 + "\n").encode()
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
        print("warp coil assets: " + ("STALE" if stale else "current"))
        return 1 if stale else 0
    print(f"wrote {len(outputs())} warp coil files")
    return 0


if __name__ == "__main__":
    sys.exit(main())
