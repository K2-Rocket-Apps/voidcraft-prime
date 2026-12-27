#!/usr/bin/env python3
"""Renders ADR-0174's supercapital and strategic class variants, and their hull materials.

Deterministic and dependency-free (standard library only), like the other render-*.py scripts, so
`python3 scripts/render-five-class-textures.py` regenerates every file it owns byte for byte, and
`python3 scripts/render-five-class-textures.py --check` changes nothing and fails when a committed file differs
from what it would write. It reuses `render-component-class-textures.py`'s PNG reader and touches nothing that
script, or any other family's script, writes: it only *adds* `_supercapital` and `_strategic` assets.

A family whose two upper classes have a model of their own is listed in `OWN_MODELS` below, and this script then
writes nothing for it: its own script does (docs/design/five-class-model-look.md, scripts/five_class_models.py).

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
import sys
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
sys.path.insert(0, str(ROOT / "scripts"))
from five_class_models import png_bytes  # noqa: E402

read_png = _base.read_png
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
    "shield_emitter", "search_array", "survey_array", "fire_control_array",
    "structural_scanner",
    "life_support_unit", "jammer_array", "decoy_launcher",
    "gravity_generator", "warp_coil", "tractor_emitter",
    "hull_field_emitter", "cloaking_device",
    "transporter_core", "pattern_buffer", "transporter_inhibitor", "holo_projector",
)

# The families whose supercapital and strategic models are drawn by a script of their own. This is the one place that
# says so: a family listed here gets no blockstate, model, item model or texture from this script, so running it can
# never overwrite them, and `--check` only makes sure the family's own files exist. Add a family's standard block id in
# the same change that commits its own models, and delete any texture `--check` then reports as left over.
OWN_MODELS = (
    # scripts/render-five-class-machines.py
    "reactor_core", "power_storage", "power_conduit", "main_engine", "thruster", "lift_engine", "warp_coil",
    "life_support_unit", "gravity_generator", "search_array", "survey_array", "fire_control_array",
    "structural_scanner",
    "transporter_core", "transporter_inhibitor", "pattern_buffer", "holo_projector",
    # scripts/render-five-class-weapons.py
    "beam_mount", "phaser_array", "pointdefense_mount", "launcher_mount", "nullstar_launcher", "spinal_mount",
    "launcher_magazine", "decoy_launcher", "jammer_array", "tractor_emitter", "shield_emitter", "hull_field_emitter",
    "cloaking_device",
    # scripts/render-five-class-flak.py, turrets and all
    "flak_cannon",
)

# Textures a renderer names in code rather than through a model, by family: the flak turret's housing and barrel
# (`FlakCannonRenderer`, by suffix), for as long as its class has no model of its own.
CODE_TEXTURES = {"flak_cannon": ("flak_cannon_housing", "flak_cannon_barrel")}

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

def _text(path):
    return path.read_text(encoding="utf-8")


def _encoded(model):
    return (json.dumps(model, indent=2) + "\n").encode("utf-8")


def _load(name):
    return json.loads(_text(MODELS / f"{name}.json"))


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


def variant_name(block, name, grade):
    """`warp_coil_idle` -> `warp_coil_strategic_idle`; `beam_mount` -> `beam_mount_strategic`."""
    if name == block:
        return f"{block}_{grade}"
    if name.startswith(block + "_"):
        return f"{block}_{grade}{name[len(block):]}"
    return f"{name}_{grade}"


def _variant_model(files, block, name, grade, derived_textures):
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
            variant_parent = variant_name(block, parent_name, grade)
            _add_model(files, block, parent_name, grade, derived_textures)
            model["parent"] = f"voidcraft:block/{variant_parent}"
    return model


def _add_model(files, block, name, grade, derived_textures):
    files[MODELS / f"{variant_name(block, name, grade)}.json"] = _encoded(
        _variant_model(files, block, name, grade, derived_textures))


def _rewrite_refs(text, block, grade, names):
    for name in sorted(names, key=len, reverse=True):
        text = text.replace(f'"voidcraft:block/{name}"', f'"voidcraft:block/{variant_name(block, name, grade)}"')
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


def variant_blockstate(block, grade):
    """The standard block's blockstate with every model renamed to the class's: a class never has other states."""
    text = _text(STATES / f"{block}.json")
    return _rewrite_refs(text, block, grade, _models_named(text))


def _variant_files(block, grade, derived):
    """One family's files in one class, by path; the textures they need are added to `derived`."""
    files = {}
    variant = f"{block}_{grade}"
    state_models = _models_named(_text(STATES / f"{block}.json"))
    for name in sorted(state_models):
        _add_model(files, block, name, grade, derived_textures=derived)
    if block not in state_models and (MODELS / f"{block}.json").exists():
        # A family whose blockstate names only state models (the warp coil's) still has a base model named
        # for the block, which the asset completeness check reads; derive it too.
        _add_model(files, block, block, grade, derived_textures=derived)
    files[STATES / f"{variant}.json"] = variant_blockstate(block, grade).encode("utf-8")
    item = json.loads(_text(ITEMS / f"{block}.json"))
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
            _add_model(files, block, parent_name, grade, derived_textures=derived)
        item["parent"] = f"voidcraft:block/{variant_name(block, parent_name, grade)}"
    files[ITEMS / f"{variant}.json"] = _encoded(item)
    return files


def _checked(own_models):
    unknown = sorted(set(own_models) - set(FAMILIES))
    if unknown:
        raise ValueError(f"OWN_MODELS names no graded family: {', '.join(unknown)}")
    return own_models


def variant_outputs(own_models):
    """Every class variant this script writes, by path: nothing at all for a family in `own_models`."""
    files, derived = {}, set()
    for block in FAMILIES:
        if block in _checked(own_models):
            continue
        for grade in GRADES:
            files.update(_variant_files(block, grade, derived))
        derived.update(CODE_TEXTURES.get(block, ()))
    for texture in sorted(derived):
        rows = read_png(TEXTURES / f"{texture}.png")
        meta = TEXTURES / f"{texture}.png.mcmeta"
        for grade in GRADES:
            files[TEXTURES / f"{texture}_{grade}.png"] = png_bytes(marked(rows, grade))
            if meta.exists():
                files[TEXTURES / f"{texture}_{grade}.png.mcmeta"] = meta.read_bytes()
    return files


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


def _cube(block):
    return {
        STATES / f"{block}.json":
            ('{\n  "variants": {\n    "": {\n      "model": "voidcraft:block/%s"\n    }\n  }\n}\n' % block).encode(),
        MODELS / f"{block}.json":
            ('{\n  "parent": "block/cube_all",\n  "textures": {\n    "all": "voidcraft:block/%s"\n  }\n}\n'
             % block).encode(),
        ITEMS / f"{block}.json": ('{\n  "parent": "voidcraft:block/%s"\n}\n' % block).encode(),
    }


def hull_outputs():
    files = {}
    for block, draw in (("supercapital_hull_plate", supercapital_hull_plate),
                        ("supercapital_armor", supercapital_armour),
                        ("strategic_hull_plate", strategic_hull_plate),
                        ("strategic_armor", strategic_armour)):
        files[TEXTURES / f"{block}.png"] = png_bytes(draw())
        files.update(_cube(block))
    return files


# -------------------------------------------------------------------------------- writing and checking

def outputs(own_models=None):
    """Every file this script owns, by path. `own_models` defaults to the committed `OWN_MODELS`."""
    own = OWN_MODELS if own_models is None else own_models
    return {**variant_outputs(own), **hull_outputs()}


def stale(files):
    """The outputs that are missing on disk, or differ from what is there, in order."""
    return [path for path, data in sorted(files.items()) if not path.is_file() or path.read_bytes() != data]


def missing_own_models(own_models):
    """The files a family with its own model must still have, and does not: every registered block needs these three."""
    needed = [folder / f"{block}_{grade}.json" for block in own_models for grade in GRADES
              for folder in (STATES, MODELS, ITEMS)]
    return [path for path in needed if not path.is_file()]


def left_over(own_models):
    """Class textures no model or renderer names any more, which a family's own models leave behind."""
    if not own_models:
        return []
    named = {f"{texture}_{grade}" for block, textures in CODE_TEXTURES.items() if block not in own_models
             for texture in textures for grade in GRADES}
    for folder in (MODELS, ITEMS):
        for path in folder.glob("*.json"):
            named |= _models_named(_text(path))
    mine = set(variant_outputs(())) - set(variant_outputs(own_models))
    return sorted(path for path in mine if path.suffix == ".png" and path.is_file() and path.stem not in named)


def main(arguments):
    if arguments not in ([], ["--check"]):
        print("usage: render-five-class-textures.py [--check]")
        return 2
    files = outputs()
    if arguments:
        problems = [f"stale: {path}" for path in stale(files)]
        problems += [f"missing, though its family is in OWN_MODELS: {path}" for path in missing_own_models(OWN_MODELS)]
        problems += [f"left over, no model names it: {path}" for path in left_over(OWN_MODELS)]
        print("\n".join(problems + [f"five-class assets: {'STALE' if problems else 'current'} ({len(files)} files, "
                                    f"{len(OWN_MODELS)} families with their own model)"]))
        return 1 if problems else 0
    for path, data in files.items():
        path.write_bytes(data)
    print(f"wrote {len(files)} files; left alone: {', '.join(OWN_MODELS) or 'no family'}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
