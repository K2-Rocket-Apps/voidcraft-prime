#!/usr/bin/env python3
"""The swivel engine's assets (ADR-0197): its block's model, blockstate, item and two textures, and the sheet its nozzle
is drawn with (SwivelEngineRenderer: plate, gunmetal, steel and plain, a quarter each).

    python3 scripts/render-swivel-engine.py           writes them
    python3 scripts/render-swivel-engine.py --check   fails when a committed file differs

Needs nothing but Python: the pictures come from its own seeded noise, so they are the same on every run.
"""
import json
import pathlib
import random
import struct
import sys
import zlib

ROOT = pathlib.Path(__file__).resolve().parent.parent
ASSETS = ROOT / "modules/voidcraft-client/src/main/resources/assets/voidcraft"


def pixels(raw):
    """The picture in a PNG this script wrote, whatever zlib packed it."""
    at, data = 8, b""
    while at < len(raw):
        size = struct.unpack(">I", raw[at:at + 4])[0]
        if raw[at + 4:at + 8] == b"IDAT":
            data += raw[at + 8:at + 8 + size]
        at += size + 12
    return raw[16:29], zlib.decompress(data)


def png(rows):
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)
    raw = b"".join(b"\0" + b"".join(bytes(max(0, min(255, round(c))) for c in p) + b"\xff" for p in row) for row in rows)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", len(rows[0]), len(rows), 8, 6, 0, 0, 0)) \
        + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")


def metal(seed, size, base, grain, across=0.0):
    """Metal: fine grain, drawn out into streaks along x by `across`."""
    rng = random.Random(seed)
    rows = []
    for y in range(size):
        streak = rng.uniform(-grain, grain) * across
        rows.append([[c + streak + rng.uniform(-grain, grain) * (1 - across) for c in base] for _ in range(size)])
    return rows


def rect(rows, x0, y0, x1, y1, add):
    for y in range(y0, y1):
        for x in range(x0, x1):
            rows[y % len(rows)][x % len(rows)] = [c + add for c in rows[y % len(rows)][x % len(rows)]]


def panel(rows, x0, y0, x1, y1, edge):
    """A plate let into the metal: a dark seam with a lit edge inside it."""
    rect(rows, x0, y0, x1, y0 + 1, -edge)
    rect(rows, x0, y0, x0 + 1, y1, -edge)
    rect(rows, x0 + 1, y0 + 1, x1, y0 + 2, edge * 0.45)
    rect(rows, x0 + 1, y0 + 1, x0 + 2, y1, edge * 0.3)


def plate():
    rows = metal(1, 64, (196, 203, 212), 4)
    for box in ((0, 0, 40, 30), (40, 0, 64, 18), (40, 18, 64, 46), (0, 30, 22, 64), (22, 30, 40, 64), (40, 46, 64, 64)):
        panel(rows, *box, 62)
    for x, y in ((4, 4), (35, 4), (4, 25), (35, 25), (44, 22), (59, 41), (44, 41), (26, 34), (26, 59), (5, 59)):
        rect(rows, x, y, x + 2, y + 2, -58)
    for y in range(50, 60):
        for x in range(44, 60):
            if (x + y) % 8 < 4:
                rows[y][x] = [214, 150, 52]
            else:
                rows[y][x] = [44, 47, 54]
    return rows


def gunmetal():
    rows = metal(2, 64, (74, 80, 91), 5, 0.3)
    for y in (0, 21, 42):
        rect(rows, 0, y, 64, y + 1, -34)
        rect(rows, 0, y + 1, 64, y + 2, 26)
    for x in (0, 16, 32, 48):
        rect(rows, x, 0, x + 1, 64, -26)
        rect(rows, x + 1, 0, x + 2, 64, 16)
        for y in (5, 26, 47):
            rect(rows, x + 5, y, x + 12, y + 2, -22)
            rect(rows, x + 5, y + 4, x + 12, y + 6, -22)
    return rows


def steel():
    """Brushed steel, blued and browned by heat towards the mouth (down the picture)."""
    rows = metal(3, 64, (138, 146, 157), 9, 0.8)
    tints = ((0.45, (0, 0, 0)), (0.62, (18, 2, -34)), (0.78, (-14, -22, 30)), (0.9, (-46, -40, 6)), (1.01, (-66, -64, -50)))
    for y, row in enumerate(rows):
        at = y / 63
        low = (0.0, (0, 0, 0))
        for high in tints:
            if at <= high[0]:
                by = (at - low[0]) / (high[0] - low[0])
                tint = [a + (b - a) * by for a, b in zip(low[1], high[1])]
                break
            low = high
        for x in range(64):
            row[x] = [c + t for c, t in zip(row[x], tint)]
    for x in (0, 62):
        rect(rows, x, 0, x + 2, 64, -38)
    rect(rows, 20, 4, 44, 8, -30)
    return rows


def sheet():
    plain = [[[255, 255, 255]] * 64 for _ in range(64)]
    return [a + b for a, b in zip(plate(), gunmetal())] + [a + b for a, b in zip(steel(), plain)]


def side():
    """The block's sides: the ship's own pale plate with a dark band of machinery before the nozzle's end (the top)."""
    rows = metal(4, 32, (186, 193, 203), 4)
    rect(rows, 0, 0, 32, 8, -112)
    rect(rows, 0, 8, 32, 9, -80)
    for x in range(1, 32, 6):
        rect(rows, x, 2, x + 3, 6, 34)
    panel(rows, 0, 9, 32, 32, 52)
    panel(rows, 6, 14, 26, 27, 44)
    for x, y in ((2, 11), (28, 11), (2, 28), (28, 28)):
        rect(rows, x, y, x + 2, y + 2, -52)
    return rows


def front():
    """The end the nozzle stands on: a dark bed with a bolted ring the turntable sits in."""
    rows = metal(5, 32, (92, 99, 111), 4)
    for y in range(32):
        for x in range(32):
            away = ((x - 15.5) ** 2 + (y - 15.5) ** 2) ** 0.5
            if away < 15.6:
                rows[y][x] = [c + (-40 if away > 14.4 else 30 if away > 12.6 else -46) for c in rows[y][x]]
    panel(rows, 0, 0, 32, 32, 40)
    for x, y in ((2, 2), (28, 2), (2, 28), (28, 28)):
        rect(rows, x, y, x + 2, y + 2, 46)
    return rows


def block_model():
    def face(texture, cull, uv=(0, 0, 16, 16), rotation=0):
        made = {"uv": list(uv), "texture": texture, "cullface": cull}
        if rotation:
            made["rotation"] = rotation
        return made
    return {"parent": "block/block",
            "textures": {"particle": "voidcraft:block/swivel_engine_side", "side": "voidcraft:block/swivel_engine_side",
                         "front": "voidcraft:block/swivel_engine_front"},
            "elements": [{"from": [0, 0, 0], "to": [16, 16, 16], "faces": {
                "north": face("#front", "north"), "south": face("#side", "south", (0, 9, 16, 16)),
                "up": face("#side", "up"), "down": face("#side", "down", rotation=180),
                "east": face("#side", "east", rotation=90), "west": face("#side", "west", rotation=270)}}]}


def item_model():
    def at(rotation, translation, scale):
        return {"rotation": rotation, "translation": translation, "scale": [scale] * 3}
    return {"parent": "builtin/entity", "gui_light": "side",
            "textures": {"particle": "voidcraft:block/swivel_engine_side"},
            "display": {"gui": at([30, 225, 0], [0, -3.4, 0], 0.34), "ground": at([0, 0, 0], [0, 2, 0], 0.2),
                        "fixed": at([0, 0, 0], [0, -3, 0], 0.34),
                        "thirdperson_righthand": at([75, 45, 0], [0, 2.5, 0], 0.252),
                        "firstperson_righthand": at([0, 45, 0], [0, -1, 0], 0.252)}}


def blockstate():
    turns = {"north": {}, "east": {"y": 90}, "south": {"y": 180}, "west": {"y": 270}, "up": {"x": 270}, "down": {"x": 90}}
    return {"variants": {f"facing={way}": {"model": "voidcraft:block/swivel_engine", **turn}
                         for way, turn in turns.items()}}


def files():
    def text(value):
        return (json.dumps(value, indent=2) + "\n").encode()
    return {"blockstates/swivel_engine.json": text(blockstate()),
            "models/block/swivel_engine.json": text(block_model()),
            "models/item/swivel_engine.json": text(item_model()),
            "textures/block/swivel_engine_side.png": png(side()),
            "textures/block/swivel_engine_front.png": png(front()),
            "textures/entity/swivel_engine.png": png(sheet())}


def same(path, made):
    if not path.exists():
        return False
    there = path.read_bytes()
    if path.suffix == ".png":
        return pixels(there) == pixels(made)
    return there.replace(b"\r\n", b"\n") == made


def main():
    bad = []
    for name, made in files().items():
        path = ASSETS / name
        if "--check" in sys.argv:
            if not same(path, made):
                bad.append(name)
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(made)
    if bad:
        sys.exit("differs from scripts/render-swivel-engine.py: " + ", ".join(bad))
    print("swivel engine: " + ("matches" if "--check" in sys.argv else "written"))


if __name__ == "__main__":
    main()
