#!/usr/bin/env python3
"""Builds the transporter blocks' Blockbench sources (ADR-0152) from their box models (scripts/transporter_design.py).

`transporter_design` is the one source of truth for the seven transporter blocks. This script writes, for each, the
block's model and texture in each of its three `condition` looks (offline, active, damaged) under
art/blockbench/<block>/, and the manifest `scripts/asset_pipeline.py export` reads. The geometry, the face packing and
the painting are the computer blocks' (scripts/render-computer-blocks.py), reused rather than copied, so the
transporter's machinery reads as the same hardware family. The one thing that differs is the glow: offline is dark
glass, not a dim lamp, so an offline block's emissive parts are painted unlit.

    python3 scripts/render-transporter-blocks.py           # rewrite the sources
    python3 scripts/render-transporter-blocks.py --check   # fail when they differ from the design
"""
import importlib.util
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import transporter_design as design  # noqa: E402

_spec = importlib.util.spec_from_file_location("render_computer_blocks", os.path.join(HERE, "render-computer-blocks.py"))
computer = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(computer)

ART = computer.ART
HORIZONTAL = computer.HORIZONTAL
ALL_FACINGS = {"north": {}, "east": {"y": 90}, "south": {"y": 180}, "west": {"y": 270},
               "up": {"x": 270}, "down": {"x": 90}}

# Each look's emissive colour. Offline is the colour of unlit glass, painted without the lit core `hot` gives a lamp.
OFFLINE = (24, 32, 40)
LOOKS = {"offline": OFFLINE, "active": (56, 225, 255), "damaged": (255, 77, 94)}
DEFAULT_LOOK = "offline"

_lit = computer.hot


def _hot(colour, amount=0.45):
    """The computer renderer's lit emissive, except for offline glass, which stays dark."""
    return colour if colour == OFFLINE else _lit(colour, amount)


computer.hot = _hot

# The transport beacon's looks (plan section 5.9) and the block-state property that names them.
BEACON_LOOKS = {"offline": OFFLINE, "transmitting": (64, 236, 120), "low": (255, 176, 46), "damaged": (255, 77, 94)}

# (block, design, quad budget, facings): facings None is a block with no facing property.
BLOCKS = (
    ("transporter_core", design.transporter_core, design.CORE_BUDGET, HORIZONTAL),
    ("transporter_core_light", design.transporter_core_light, design.CORE_BUDGET, HORIZONTAL),
    ("transporter_core_capital", design.transporter_core_capital, design.CORE_BUDGET, HORIZONTAL),
    ("transporter_pad", design.transporter_pad, design.PAD_BUDGET, None),
    ("transporter_emitter", design.transporter_emitter, design.EMITTER_BUDGET, tuple(ALL_FACINGS)),
    ("pattern_buffer", design.pattern_buffer, design.BUFFER_BUDGET, HORIZONTAL),
    ("pattern_buffer_capital", design.pattern_buffer_capital, design.BUFFER_BUDGET, HORIZONTAL),
    ("brig_receiver", design.brig_receiver, design.BRIG_BUDGET, None),
    ("transporter_inhibitor", design.transporter_inhibitor, design.INHIBITOR_BUDGET, HORIZONTAL),
    ("transporter_inhibitor_light", design.transporter_inhibitor_light, design.INHIBITOR_BUDGET, HORIZONTAL),
    ("transporter_inhibitor_capital", design.transporter_inhibitor_capital, design.INHIBITOR_BUDGET, HORIZONTAL),
    ("holo_projector", design.holo_projector, design.PROJECTOR_BUDGET, HORIZONTAL),
    ("holo_projector_capital", design.holo_projector_capital, design.PROJECTOR_BUDGET, HORIZONTAL),
    ("transport_beacon", design.transport_beacon, design.BEACON_BUDGET, HORIZONTAL),
)

# The blocks whose looks are not the transporter's condition: (property, looks, the inventory's look).
OWN_LOOKS = {"transport_beacon": ("signal", BEACON_LOOKS, "transmitting")}


def looks_of(name):
    """@return the block's state property, its looks and the look its item shows."""
    return OWN_LOOKS.get(name, ("condition", LOOKS, "active"))


def suffix(look):
    return "" if look == DEFAULT_LOOK else f"_{look}"


def manifest(name, budget, facings):
    prop, looks, item = looks_of(name)
    data = {"namespace": "voidcraft", "name": name, "model": f"{name}.bbmodel", "textures": [f"{name}.png"],
            "resolution": computer.RESOLUTION, "quad_budget": budget,
            "variants": {look: {"model": f"{name}_{look}.bbmodel", "textures": [f"{name}_{look}.png"]}
                         for look in looks if look != DEFAULT_LOOK}}
    if facings:
        data["facings"] = {facing: ALL_FACINGS[facing] for facing in facings}
        data["blockstates"] = {f"facing={facing},{prop}={look}" if prop > "facing"
                               else f"{prop}={look},facing={facing}": "default" if look == DEFAULT_LOOK else look
                               for look in looks for facing in facings}
    else:
        data["blockstates"] = {f"{prop}={look}": "default" if look == DEFAULT_LOOK else look for look in looks}
    # The inventory shows the block lit, as a player picks it out of the creative tab.
    data["item_variant"] = item
    return data


def write_asset(root, name, parts, budget, facings, textures=True):
    computer.check_grid(name, parts)
    elements = computer.elements_for(parts, name)
    computer.check_coplanar(name, parts, elements)
    quads = sum(len(element["faces"]) for element in elements)
    if quads > budget:
        raise ValueError(f"{name}: {quads} quads exceed the design's budget of {budget}")
    placed, swatches, used = computer.pack(parts, elements)
    folder = os.path.join(root, name)
    os.makedirs(folder, exist_ok=True)
    for look, glow in looks_of(name)[1].items():
        texture_name = f"{name}{suffix(look)}.png"
        if textures:
            computer.texture(name, parts, elements, placed, swatches, glow).save(
                os.path.join(folder, texture_name), optimize=True)
        with open(os.path.join(folder, f"{name}{suffix(look)}.bbmodel"), "w", encoding="utf-8", newline="\n") as out:
            json.dump(computer.bbmodel(name + suffix(look), texture_name, elements), out, indent=2)
            out.write("\n")
    with open(os.path.join(folder, "asset.json"), "w", encoding="utf-8", newline="\n") as out:
        json.dump(manifest(name, budget, facings), out, indent=2)
        out.write("\n")
    return quads, len(elements), used


def render(root, textures=True):
    for name, parts, budget, facings in BLOCKS:
        quads, cubes, used = write_asset(root, name, parts(), budget, facings, textures)
        print(f"{name}: {cubes} cubes, {quads} quads (budget {budget}), texture rows used {used} of "
              f"{computer.RESOLUTION}")


def check():
    """Renders into a scratch folder and compares it with art/blockbench, as the computer blocks' check does."""
    import filecmp
    import tempfile
    try:
        from PIL import Image
    except ImportError:
        Image = None
    problems = []
    with tempfile.TemporaryDirectory() as scratch:
        render(scratch, textures=Image is not None)
        for name, _, _, _ in BLOCKS:
            fresh_names = set(os.listdir(os.path.join(scratch, name)))
            kept_folder = os.path.join(ART, name)
            kept_names = set(os.listdir(kept_folder)) if os.path.isdir(kept_folder) else set()
            if Image is None:
                kept_names = {n for n in kept_names if not n.endswith(".png")}
            for extra in sorted(kept_names - fresh_names):
                problems.append(f"{name}/{extra} is in art/blockbench but the design does not draw it")
            for item in sorted(fresh_names):
                fresh = os.path.join(scratch, name, item)
                kept = os.path.join(kept_folder, item)
                if not os.path.exists(kept):
                    problems.append(f"{name}/{item} is not in art/blockbench")
                elif item.endswith(".png"):
                    a, b = Image.open(fresh).convert("RGBA"), Image.open(kept).convert("RGBA")
                    if a.size != b.size or a.tobytes() != b.tobytes():
                        problems.append(f"{name}/{item} differs from the design's texture")
                elif not filecmp.cmp(fresh, kept, shallow=False):
                    problems.append(f"{name}/{item} differs from the design")
    for problem in problems:
        print("FAIL: " + problem)
    if problems:
        print("The transporter blocks in art/blockbench are not what scripts/transporter_design.py draws: run "
              "python3 scripts/render-transporter-blocks.py, then python3 scripts/asset_pipeline.py export.")
        return 1
    if Image is None:
        print("PASS: the transporter blocks' geometry in art/blockbench is the design's "
              "(textures not compared: Pillow is not installed)")
    else:
        print("PASS: the transporter blocks in art/blockbench are the design's")
    return 0


def main():
    if sys.argv[1:] == ["--check"]:
        sys.exit(check())
    if sys.argv[1:]:
        sys.exit("usage: render-transporter-blocks.py [--check]")
    render(ART)


if __name__ == "__main__":
    main()
