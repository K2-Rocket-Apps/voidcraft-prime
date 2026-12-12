#!/usr/bin/env python3
"""Renders ADR-0174's supercapital and strategic class variants, and their hull materials.

Deterministic and dependency-free (standard library only), like the other render-*.py scripts, so
`python3 scripts/render-five-class-textures.py` regenerates every file it owns byte for byte. It reuses
`render-component-class-textures.py`'s PNG reader and writer and touches nothing that script, or any other
family's script, writes: it only *adds* `_supercapital` and `_strategic` assets.

Two jobs:

1. Class variants. For every graded family the standard block's blockstate, every block model it names, the
   item model, and every voidcraft texture those models use (their parents' included) are read back and
   re-emitted under the variant's name, with each texture carrying the class's mark:

   - supercapital: a frame darkened to half, **two** narrow violet-white bands with a one-pixel gap between
     them across the lower third, and a chevron at each top corner;
   - strategic: a frame darkened to two fifths, **one wide** cyan-white band with a dark diamond notch at its
     centre and a bright emissive seam through it, and a rail down each side.

   Light is one narrow band and capital one wide notched band (ADR-0070 D7), so the five classes differ in the
   number, width and shape of their marks as well as in colour, and read apart in greyscale
   (`ComponentClassBandContrastTest`). Every mark is drawn in sixteenths of the texture, so a 64- or 128-pixel
   texture carries the same mark at its own resolution, and an animation strip carries it on every frame.

2. Hull materials, drawn procedurally: `supercapital_hull_plate` and `supercapital_armor`, `strategic_hull_plate`
   and `strategic_armor`. They carry no class band (they are hull, not components) and are told from capital
   hull by their seam pattern, not only by their paint: the supercapital armour is laid in three courses with a
   diagonal brace, the strategic armour is a diamond lattice between two rails, and each plate has its own
   panel layout.

The block ids are the Fabric `*Ids` constants and `GradedBlocks.variant`'s rule; `ComponentClassAssetsTest` and
`ClientAssetCompletenessTest` check that every registered id has its assets.
"""

import importlib.util
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "modules" / "voidcraft-client" / "src" / "main" / "resources" / "assets" / "voidcraft"
TEXTURES = ASSETS / "textures" / "block"
MODELS = ASSETS / "models" / "block"
ITEMS = ASSETS / "models" / "item"
STATES = ASSETS / "blockstates"

_spec = importlib.util.spec_from_file_location(
    "component_class_textures", ROOT / "scripts" / "render-component-class-textures.py")
_base = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(_base)
read_png = _base.read_png
write_png = _base.write_png
tint = _base.tint
darken = _base.darken
shade = _base.shade
grain = _base.grain
panelled = _base.panelled

SUPERCAPITAL = "supercapital"
STRATEGIC = "strategic"
GRADES = (SUPERCAPITAL, STRATEGIC)

# Every family built in the two classes above capital (ADR-0174), by its standard block id.
FAMILIES = (
    "beam_mount", "spinal_mount", "phaser_array", "nullstar_launcher", "flak_cannon",
    "launcher_mount", "launcher_magazine", "pointdefense_mount",
    "thruster", "main_engine", "lift_engine",
    "reactor_core", "power_storage", "power_conduit",
    "shield_emitter", "search_array", "survey_array",
    "life_support_unit", "jammer_array", "decoy_launcher",
    "gravity_generator", "warp_coil", "tractor_emitter",
    "hull_field_emitter", "cloaking_device",
    "transporter_core", "pattern_buffer", "transporter_inhibitor", "holo_projector",
)

# Textures a renderer names in code rather than through a model: the flak turret's housing and barrel
# (`FlakCannonRenderer`, by suffix).
CODE_TEXTURES = ("flak_cannon_housing", "flak_cannon_barrel")

VIOLET_WHITE = (198, 176, 240)
VIOLET_DARK = (88, 62, 140)
CYAN_WHITE = (150, 232, 240)
CYAN_CORE = (236, 255, 255)
CYAN_DARK = (24, 70, 84)


# --------------------------------------------------------------------------------------- marks

def _frames(rows):
    """Splits a texture into square frames (an animation strip is a column of them)."""
    width = len(rows[0])
    return [rows[top:top + width] for top in range(0, len(rows), width)]


def _scaled(frame):
    size = len(frame)
    unit = max(1, size // 16)
    return size, unit


def supercapital_frame(frame):
    size, u = _scaled(frame)
    out = [list(row) for row in frame]
    for y in range(size):
        for x in range(size):
            if x < u or x >= size - u or y < u or y >= size - u:
                out[y][x] = darken(frame[y][x], 0.5)
    # Two narrow bands, rows 9-10 and 12-13 in sixteenths, with row 11 between them left as it was.
    for band_top in (9, 12):
        for y in range(band_top * u, (band_top + 2) * u):
            for x in range(u, size - u):
                out[y][x] = tint(VIOLET_WHITE, frame[y][x], 0.88)
    # A chevron at each top corner: three pixels (in sixteenths) on a diagonal.
    for i in range(3):
        for dy in range(u):
            for dx in range(u):
                y = (1 + i) * u + dy
                left = (1 + i) * u + dx
                right = size - (2 + i) * u + dx
                out[y][left] = tint(VIOLET_DARK, frame[y][left], 0.95)
                out[y][right] = tint(VIOLET_DARK, frame[y][right], 0.95)
    return out


def strategic_frame(frame):
    size, u = _scaled(frame)
    out = [list(row) for row in frame]
    for y in range(size):
        for x in range(size):
            if x < u or x >= size - u or y < u or y >= size - u:
                out[y][x] = darken(frame[y][x], 0.4)
    # Rails down both sides, just inside the frame.
    for y in range(u, size - u):
        for x in list(range(u, 2 * u)) + list(range(size - 2 * u, size - u)):
            out[y][x] = tint(CYAN_WHITE, frame[y][x], 0.7)
    # One wide band, rows 9-12 in sixteenths, with a bright seam through rows 10-11.
    for y in range(9 * u, 13 * u):
        for x in range(2 * u, size - 2 * u):
            seam = 10 * u <= y < 12 * u
            out[y][x] = tint(CYAN_CORE if seam else CYAN_WHITE, frame[y][x], 0.95 if seam else 0.88)
    # A dark diamond notch centred on the band.
    centre_x = size / 2.0
    centre_y = 11 * u
    radius = 2 * u
    for y in range(9 * u, 13 * u):
        for x in range(2 * u, size - 2 * u):
            if abs(x + 0.5 - centre_x) + abs(y + 0.5 - centre_y) <= radius:
                out[y][x] = tint(CYAN_DARK, frame[y][x], 0.95)
    return out


def marked(rows, grade):
    mark = supercapital_frame if grade == SUPERCAPITAL else strategic_frame
    out = []
    for frame in _frames(rows):
        out.extend(mark(frame))
    return out


# ------------------------------------------------------------------------------- model rewriting

def _load(name):
    return json.loads((MODELS / f"{name}.json").read_text())


def _resolved_textures(name, seen=()):
    """Every texture variable a voidcraft model and its voidcraft parents bind, child first."""
    if name in seen:
        return {}
    model = _load(name)
    textures = {}
    parent = model.get("parent", "")
    if parent.startswith("voidcraft:block/"):
        textures.update(_resolved_textures(parent.split("/", 1)[1], seen + (name,)))
    textures.update(model.get("textures", {}))
    return textures


def _variant_name(block, name, grade):
    """`warp_coil_idle` -> `warp_coil_strategic_idle`; `beam_mount` -> `beam_mount_strategic`."""
    if name == block:
        return f"{block}_{grade}"
    if name.startswith(block + "_"):
        return f"{block}_{grade}{name[len(block):]}"
    return f"{name}_{grade}"


def _variant_model(block, name, grade, derived_textures):
    model = _load(name)
    textures = {}
    for key, value in _resolved_textures(name).items():
        if value.startswith("voidcraft:block/"):
            texture = value.split("/", 1)[1]
            derived_textures.add(texture)
            textures[key] = f"voidcraft:block/{texture}_{grade}"
        else:
            textures[key] = value
    model["textures"] = textures
    parent = model.get("parent", "")
    if parent.startswith("voidcraft:block/"):
        parent_name = parent.split("/", 1)[1]
        # A family's own parent is derived too, so its elements carry the variant; a shared template keeps
        # its geometry and simply has every texture it binds overridden above.
        if parent_name == block or parent_name.startswith(block + "_"):
            variant_parent = _variant_name(block, parent_name, grade)
            _write_model(block, parent_name, grade, derived_textures)
            model["parent"] = f"voidcraft:block/{variant_parent}"
    return model


def _write_model(block, name, grade, derived_textures):
    out = MODELS / f"{_variant_name(block, name, grade)}.json"
    model = _variant_model(block, name, grade, derived_textures)
    out.write_text(json.dumps(model, indent=2) + "\n")


def _rewrite_refs(text, block, grade, names):
    for name in sorted(names, key=len, reverse=True):
        text = text.replace(f'"voidcraft:block/{name}"', f'"voidcraft:block/{_variant_name(block, name, grade)}"')
    return text


def _models_named(text):
    names = set()
    marker = '"voidcraft:block/'
    start = 0
    while True:
        at = text.find(marker, start)
        if at < 0:
            return names
        end = text.find('"', at + len(marker))
        names.add(text[at + len(marker):end])
        start = end


def render_variants():
    derived = set()
    for block in FAMILIES:
        state_text = (STATES / f"{block}.json").read_text()
        item_text = (ITEMS / f"{block}.json").read_text()
        state_models = _models_named(state_text)
        for grade in GRADES:
            variant = f"{block}_{grade}"
            for name in sorted(state_models):
                _write_model(block, name, grade, derived_textures=derived)
            if block not in state_models and (MODELS / f"{block}.json").exists():
                # A family whose blockstate names only state models (the warp coil's) still has a base model named
                # for the block, which the asset completeness check reads; derive it too.
                _write_model(block, block, grade, derived_textures=derived)
            (STATES / f"{variant}.json").write_text(_rewrite_refs(state_text, block, grade, state_models))
            item = json.loads(item_text)
            if "textures" in item:
                # A self-contained item model (the flak cannon's): rewrite its textures like a block model.
                textures = {}
                for key, value in item["textures"].items():
                    if value.startswith("voidcraft:block/"):
                        texture = value.split("/", 1)[1]
                        derived.add(texture)
                        textures[key] = f"voidcraft:block/{texture}_{grade}"
                    else:
                        textures[key] = value
                item["textures"] = textures
            parent = item.get("parent", "")
            if parent.startswith("voidcraft:block/"):
                parent_name = parent.split("/", 1)[1]
                if parent_name not in state_models:
                    _write_model(block, parent_name, grade, derived_textures=derived)
                item["parent"] = f"voidcraft:block/{_variant_name(block, parent_name, grade)}"
            (ITEMS / f"{variant}.json").write_text(json.dumps(item, indent=2) + "\n")
            print(f"wrote assets for voidcraft:{variant}")
    for texture in CODE_TEXTURES:
        derived.add(texture)
    for texture in sorted(derived):
        source = TEXTURES / f"{texture}.png"
        rows = read_png(source)
        meta = TEXTURES / f"{texture}.png.mcmeta"
        for grade in GRADES:
            write_png(TEXTURES / f"{texture}_{grade}.png", marked(rows, grade))
            if meta.exists():
                (TEXTURES / f"{texture}_{grade}.png.mcmeta").write_text(meta.read_text())


# --------------------------------------------------------------------------------- hull materials

SIZE = 16
# Supercapital hull: a cooler, darker grey than capital's Starfleet grey, with a violet cast.
SUPERCAPITAL_GREY = (150, 152, 166)
SUPERCAPITAL_GUNMETAL = (78, 80, 96)
# Strategic hull: deep graphite with a cyan cast.
STRATEGIC_GREY = (104, 116, 122)
STRATEGIC_GRAPHITE = (46, 54, 60)
STRATEGIC_RAIL = (120, 206, 214)

# Supercapital plate: long horizontal panels in three staggered courses (a capital plate is an aztec of five).
SC_PLATE = (
    "AAAAAAAAAABBBBBB",
    "AAAAAAAAAABBBBBB",
    "AAAAAAAAAABBBBBB",
    "AAAAAAAAAABBBBBB",
    "AAAAAAAAAABBBBBB",
    "CCCCCDDDDDDDDDDD",
    "CCCCCDDDDDDDDDDD",
    "CCCCCDDDDDDDDDDD",
    "CCCCCDDDDDDDDDDD",
    "CCCCCDDDDDDDDDDD",
    "CCCCCDDDDDDDDDDD",
    "EEEEEEEEEEEEEEFF",
    "EEEEEEEEEEEEEEFF",
    "EEEEEEEEEEEEEEFF",
    "EEEEEEEEEEEEEEFF",
    "EEEEEEEEEEEEEEFF",
)
SC_TONE = {"A": 0, "B": -3, "C": 3, "D": -1, "E": 2, "F": -4}

# Strategic plate: a square-in-square inlay, so each block reads as one heavy tile.
ST_PLATE = (
    "AAAAAAAAAAAAAAAA",
    "ABBBBBBBBBBBBBBA",
    "ABBBBBBBBBBBBBBA",
    "ABBCCCCCCCCCCBBA",
    "ABBCCCCCCCCCCBBA",
    "ABBCCDDDDDDCCBBA",
    "ABBCCDDDDDDCCBBA",
    "ABBCCDDDDDDCCBBA",
    "ABBCCDDDDDDCCBBA",
    "ABBCCDDDDDDCCBBA",
    "ABBCCDDDDDDCCBBA",
    "ABBCCCCCCCCCCBBA",
    "ABBCCCCCCCCCCBBA",
    "ABBBBBBBBBBBBBBA",
    "ABBBBBBBBBBBBBBA",
    "AAAAAAAAAAAAAAAA",
)
ST_TONE = {"A": -2, "B": 0, "C": 3, "D": -2}


def _layout_seam(layout):
    def seam(x, y):
        panel = layout[y][x]
        return panel != layout[y][(x - 1) % SIZE] or panel != layout[(y - 1) % SIZE][x]
    return seam


def supercapital_hull_plate():
    return panelled(SUPERCAPITAL_GREY, _layout_seam(SC_PLATE), lambda x, y: SC_TONE[SC_PLATE[y][x]],
                    seam_delta=-14, bevel=5, grain_amplitude=1.2, salt=11)


def strategic_hull_plate():
    return panelled(STRATEGIC_GREY, _layout_seam(ST_PLATE), lambda x, y: ST_TONE[ST_PLATE[y][x]],
                    seam_delta=-18, bevel=6, grain_amplitude=1.4, salt=12)


def _sc_armour_seam(x, y):
    """Three courses (rows 0, 5, 11) with offset butt joints, and a diagonal brace across the middle course."""
    if y in (0, 5, 11):
        return True
    if y < 5:
        return x == 0
    if y < 11:
        return x == 8 or (x - y) % 16 == 0
    return x == 4


def supercapital_armour():
    rows = panelled(SUPERCAPITAL_GUNMETAL, _sc_armour_seam, lambda x, y: (0, -5, 3)[0 if y < 5 else 1 if y < 11 else 2],
                    seam_delta=-40, bevel=13, grain_amplitude=2.4, salt=13)
    for (x, y) in ((3, 2), (12, 2), (2, 8), (13, 8), (7, 13)):
        rows[y][x] = shade(SUPERCAPITAL_GUNMETAL, 22)
        rows[(y + 1) % SIZE][(x + 1) % SIZE] = shade(SUPERCAPITAL_GUNMETAL, -20)
    return rows


def _st_armour_seam(x, y):
    """A diamond lattice between rails at columns 0 and 15."""
    if x in (0, SIZE - 1):
        return True
    return (x + y) % 8 == 0 or (x - y) % 8 == 0


def strategic_armour():
    rows = panelled(STRATEGIC_GRAPHITE, _st_armour_seam, lambda x, y: ((x + y) // 8 + (x - y) // 8) % 2 * 4,
                    seam_delta=-30, bevel=12, grain_amplitude=2.0, salt=14)
    for y in range(SIZE):
        for x in (0, SIZE - 1):
            rows[y][x] = shade(STRATEGIC_RAIL, -60 + 10 * grain(x, y, 15))
    return rows


def _write_cube(block):
    (STATES / f"{block}.json").write_text(
        '{\n  "variants": {\n    "": {\n      "model": "voidcraft:block/%s"\n    }\n  }\n}\n' % block)
    (MODELS / f"{block}.json").write_text(
        '{\n  "parent": "block/cube_all",\n  "textures": {\n    "all": "voidcraft:block/%s"\n  }\n}\n' % block)
    (ITEMS / f"{block}.json").write_text('{\n  "parent": "voidcraft:block/%s"\n}\n' % block)
    print(f"wrote assets for voidcraft:{block}")


def render_hull():
    for block, draw in (("supercapital_hull_plate", supercapital_hull_plate),
                        ("supercapital_armor", supercapital_armour),
                        ("strategic_hull_plate", strategic_hull_plate),
                        ("strategic_armor", strategic_armour)):
        write_png(TEXTURES / f"{block}.png", draw())
        _write_cube(block)


if __name__ == "__main__":
    render_variants()
    render_hull()
