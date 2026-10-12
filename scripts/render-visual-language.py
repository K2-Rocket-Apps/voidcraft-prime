#!/usr/bin/env python3
"""Renders Issue #139's production block textures and the models a cube cannot carry.

Deterministic and dependency-free, matching the other ``scripts/render-*.py`` tools. Running
``python3 scripts/render-visual-language.py`` repaints every standard block texture to the
visual language in ``docs/visual-language.md``, writes the open and nozzle models, then
re-derives Issue #271's light and capital variants from those textures.

Textures stay 16x16. That is the resolution standard, and it is also the atlas budget: this
pass does not add texels.
"""

import importlib.util
import json
import struct
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "modules" / "voidcraft-client" / "src" / "main" / "resources" / "assets" / "voidcraft"
TEXTURES = ASSETS / "textures" / "block"
MODELS = ASSETS / "models" / "block"
BLOCKSTATES = ASSETS / "blockstates"
SIZE = 16

# Default palette. These hex values are the ones VisualPaletteTest requires the script to keep:
# power #E8A317, coolant #2E9ED6, danger #D64545, neutral #8A929C.
POWER = (232, 163, 23)
COOLANT = (46, 158, 214)
DANGER = (214, 69, 69)
NEUTRAL = (138, 146, 156)
FRAME = (42, 48, 56)
ARMOUR = (78, 84, 92)
MACHINERY = (118, 96, 74)
GLASS = (186, 214, 224)
GLASS_FRAME = (28, 36, 44)

OWNED_BY_CLASS_SCRIPT = {
    "capital_hull_plate",
    "capital_armor",
    "hull_marking",
    "hull_marking_light",
    "phaser_array_front",
    "phaser_array_side",
}

CONSOLES = (
    "helm_console",
    "engineering_console",
    "tactical_console",
    "science_console",
    "captain_console",
    "damage_control_console",
    "hangar_console",
    "viewscreen_console",
)


def chunk(kind, payload):
    body = kind + payload
    return struct.pack(">I", len(payload)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)


def write_png(path, rows):
    height = len(rows)
    width = len(rows[0])
    raw = b"".join(b"\x00" + bytes(channel for pixel in row for channel in pixel) for row in rows)
    png = (b"\x89PNG\r\n\x1a\n"
           + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
           + chunk(b"IDAT", zlib.compress(raw, 9))
           + chunk(b"IEND", b""))
    path.write_bytes(png)


def grain(x, y, salt):
    value = (x * 17 + y * 31 + salt * 13) & 7
    return value - 3


def shade(colour, delta):
    return tuple(max(0, min(255, channel + delta)) for channel in colour) + (255,)


def role_of(name):
    if name.startswith("hangar"):
        return POWER
    if ("coolant" in name or "life_support" in name or name.startswith("atmosphere_vent")
            or name.startswith("helm") or name.startswith("science") or "viewscreen" in name):
        return COOLANT
    if "viewport" in name:
        return GLASS
    if any(word in name for word in ("slag", "fire_", "emergency", "tactical", "damage_control")):
        return DANGER
    if any(word in name for word in ("power_", "reactor", "engineering", "captain")):
        return POWER
    return None


def material_of(name):
    if "viewport" in name:
        return GLASS, GLASS_FRAME
    if any(word in name for word in ("armor", "armour", "belt_armor")):
        return ARMOUR, FRAME
    if any(word in name for word in ("grate", "catwalk", "structural_rib")):
        return (92, 100, 110), FRAME
    if any(word in name for word in ("hull", "plate", "wall_panel", "ablative", "reactive", "spall", "marking")):
        return NEUTRAL, FRAME
    return MACHINERY, FRAME


def paint(name):
    base, frame = material_of(name)
    accent = role_of(name)
    rows = []
    for y in range(SIZE):
        row = []
        for x in range(SIZE):
            row.append(pixel(name, x, y, base, frame, accent))
        rows.append(row)
    return rows


def pixel(name, x, y, base, frame, accent):
    if x in (0, SIZE - 1) or y in (0, SIZE - 1):
        return shade(frame, grain(x, y, 1))
    if "grate" in name and y % 4 != 1:
        return shade(frame, -8)
    if "nozzle" in name or name.endswith("_grille"):
        dx = x - 7.5
        dy = y - 7.5
        distance = dx * dx + dy * dy
        if distance < 9:
            return (16, 18, 22, 255)
        if distance < 25:
            return shade(accent or POWER, 10)
        return shade(base, grain(x, y, 2))
    if x % 5 == 0 or y % 5 == 0:
        colour = shade(frame, 8)
    elif x in (2, SIZE - 3) and y in (2, SIZE - 3):
        colour = (220, 224, 228, 255)
    else:
        colour = shade(base, grain(x, y, 4))
    if accent is not None and (y in (6, 7) or ("_front" in name and 4 <= x <= 11 and 4 <= y <= 11)):
        scan = -18 if y % 2 == 0 and "_front" in name else 0
        colour = shade(accent, scan + grain(x, y, 5))
    if "conduit" in name and 5 <= x <= 10:
        colour = shade(accent or POWER, grain(x, y, 6))
    return colour


def face(texture, uv):
    return {"uv": uv, "texture": texture}


def cube(start, end, texture, uv=None):
    uv = uv or [0, 0, 16, 16]
    faces = {side: face(texture, uv) for side in ("down", "up", "north", "south", "west", "east")}
    return {"from": list(start), "to": list(end), "faces": faces}


def model(textures, elements):
    return {"parent": "block/block", "textures": textures, "elements": elements}


def write_model(name, payload):
    path = MODELS / f"{name}.json"
    path.write_text(json.dumps(payload, indent=2) + "\n")


def texture_ref(name):
    return f"voidcraft:block/{name}"


def open_models():
    bars = [cube((0, 0, z), (16, 2, z + 2), "#bars") for z in (1, 7, 13)]
    for x in (1, 7, 13):
        for start, end in ((0, 1), (3, 7), (9, 13), (15, 16)):
            bars.append(cube((x, 0, start), (x + 2, 2, end), "#bars"))
    write_model("grate", model(
        {"particle": texture_ref("grate"), "bars": texture_ref("grate")},
        bars))
    write_model("catwalk", model(
        {"particle": texture_ref("catwalk"), "deck": texture_ref("catwalk")},
        [cube((0, 13, 0), (16, 16, 16), "#deck"),
         cube((0, 0, 0), (2, 16, 2), "#deck"),
         cube((14, 0, 0), (16, 16, 2), "#deck"),
         cube((0, 0, 14), (2, 16, 16), "#deck"),
         cube((14, 0, 14), (16, 16, 16), "#deck")]))
    write_model("structural_rib", model(
        {"particle": texture_ref("structural_rib"), "rib": texture_ref("structural_rib")},
        [cube((6, 0, 6), (10, 16, 10), "#rib"),
         cube((0, 6, 6), (16, 10, 10), "#rib"),
         cube((6, 6, 0), (10, 10, 16), "#rib")]))
    write_pipe("power_conduit", "power_conduit")
    for band, texture in ((1, "power_conduit_load1"), (2, "power_conduit_load2"), (3, "power_conduit_load3")):
        write_pipe(f"power_conduit_load{band}", texture)
    write_pipe("coolant_conduit", "coolant_conduit")
    write_nozzle("thruster", "thruster_side", "thruster_nozzle")
    write_nozzle("main_engine", "main_engine_side", "main_engine_nozzle")
    write_nozzle("lift_engine", "main_engine_side", "lift_engine_grille")
    for console in CONSOLES:
        write_console(console)


def write_pipe(name, texture):
    ref = texture_ref(texture)
    write_model(name, model(
        {"particle": ref, "pipe": ref},
        [cube((5, 5, 0), (11, 11, 16), "#pipe"),
         cube((5, 0, 5), (11, 16, 11), "#pipe"),
         cube((0, 5, 5), (16, 11, 11), "#pipe")]))


def write_nozzle(name, side, front):
    side_ref = texture_ref(side)
    front_ref = texture_ref(front)
    screen = all_faces("#side")
    screen["north"] = face("#front", [0, 0, 16, 16])
    write_model(name, model(
        {"particle": side_ref, "side": side_ref, "front": front_ref},
        [element((0, 0, 4), (16, 16, 16), all_faces("#side")),
         element((0, 0, 0), (16, 16, 4), screen)]))


def write_console(name):
    side = texture_ref(name + "_side")
    front = texture_ref(name + "_front")
    top = texture_ref(name + "_top")
    body = all_faces("#side")
    body["up"] = face("#top", [0, 0, 16, 16])
    body["down"] = face("#top", [0, 0, 16, 16])
    screen = all_faces("#side")
    screen["north"] = face("#front", [0, 0, 16, 16])
    screen["up"] = face("#top", [0, 0, 16, 16])
    screen["down"] = face("#top", [0, 0, 16, 16])
    write_model(name, model(
        {"particle": side, "side": side, "front": front, "top": top},
        [element((0, 0, 3), (16, 16, 16), body),
         element((0, 0, 0), (16, 16, 3), screen)]))


def all_faces(texture):
    return {side: face(texture, [0, 0, 16, 16]) for side in ("down", "up", "north", "south", "west", "east")}


def element(start, end, faces):
    return {"from": list(start), "to": list(end), "faces": faces}


def write_states():
    heat = {
        "variants": {
            f"heat={band}": {"model": "voidcraft:block/reactor_core"} for band in range(4)
        }
    }
    (BLOCKSTATES / "reactor_core.json").write_text(json.dumps(heat, indent=2) + "\n")
    load = {
        "variants": {
            "load=0": {"model": "voidcraft:block/power_conduit"},
            "load=1": {"model": "voidcraft:block/power_conduit_load1"},
            "load=2": {"model": "voidcraft:block/power_conduit_load2"},
            "load=3": {"model": "voidcraft:block/power_conduit_load3"},
        }
    }
    (BLOCKSTATES / "power_conduit.json").write_text(json.dumps(load, indent=2) + "\n")


def paint_textures():
    for path in sorted(TEXTURES.glob("*.png")):
        stem = path.stem
        if stem.endswith("_light") or stem.endswith("_capital") or stem in OWNED_BY_CLASS_SCRIPT:
            continue
        write_png(path, paint(stem))
    for block in ("life_support_unit", "atmosphere_vent"):
        write_png(TEXTURES / f"{block}.png", paint(block))
        write_model(block, {
            "parent": "block/cube_all",
            "textures": {"all": texture_ref(block)},
        })
    for band, bias in ((1, 20), (2, 50), (3, 90)):
        rows = paint("power_conduit")
        bright = [[shade(pixel[:3], bias) if pixel[0] > 140 else pixel for pixel in row] for row in rows]
        write_png(TEXTURES / f"power_conduit_load{band}.png", bright)


def contact_sheet():
    names = sorted(path.stem for path in TEXTURES.glob("*.png")
                   if not path.stem.endswith("_light") and not path.stem.endswith("_capital"))
    columns = 12
    rows_of_tiles = (len(names) + columns - 1) // columns
    sheet = [[(8, 10, 14, 255) for _ in range(columns * SIZE)] for _ in range(rows_of_tiles * SIZE)]
    for index, name in enumerate(names):
        tile = paint(name)
        origin_x = (index % columns) * SIZE
        origin_y = (index // columns) * SIZE
        for y in range(SIZE):
            for x in range(SIZE):
                sheet[origin_y + y][origin_x + x] = tile[y][x]
    destination = ROOT / "docs" / "visual-language-contact.png"
    write_png(destination, sheet)


def derive_classes():
    script = ROOT / "scripts" / "render-component-class-textures.py"
    spec = importlib.util.spec_from_file_location("class_textures", script)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    module.main()


def main():
    paint_textures()
    open_models()
    write_states()
    contact_sheet()
    derive_classes()


if __name__ == "__main__":
    main()
