#!/usr/bin/env python3
"""The Transporter Operations console's model (ADR-0152): the Operations console's committed mesh and its three alert
variants, re-pointed at textures that are the Operations console's recoloured from its gold to the transporter's teal,
as `scripts/render-hull-defense-assets.py` makes the Defense Console. It stands on the bridge as one of its consoles,
and the live monitor readout is drawn on its screen.

    python3 scripts/render-transporter-console.py           # write the textures, models, blockstate and index
    python3 scripts/render-transporter-console.py --check   # fail when the committed files differ

The item model carries the mesh itself and `transporter_console_index.json` names the meshes, since the mesh loader
(StaticMeshModels) loads only the models an owned index names.
"""
import colorsys
import hashlib
import importlib.util
import json
import os
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
_spec = importlib.util.spec_from_file_location("render_hull_defense_assets", HERE / "render-hull-defense-assets.py")
hull = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(hull)

ASSETS = hull.ASSETS
HUE = 0.47


def recolour(pixels):
    """The source console's accent hues turned to the transporter's teal; greys and darks kept."""
    out = []
    for row in pixels:
        line = []
        for r, g, b, a in row:
            h, sat, v = colorsys.rgb_to_hsv(r / 255.0, g / 255.0, b / 255.0)
            if sat > 0.25 and v > 0.15:
                nr, ng, nb = colorsys.hsv_to_rgb(HUE, min(1.0, sat * 1.05), v)
                line.append((nr * 255, ng * 255, nb * 255, a))
            else:
                line.append((r, g, b, a))
        out.append(line)
    return out


def render(assets):
    textures = assets / "textures" / "block"
    blocks = assets / "models" / "block"
    items = assets / "models" / "item"
    states = assets / "blockstates"
    meshes = []
    for suffix in ("", "_alert_1", "_alert_2", "_alert_3"):
        source = "operations_console" + suffix
        target = "transporter_console" + suffix
        width, height, pixels = hull.read_png(ASSETS / "textures" / "block" / (source + ".png"))
        hull.write_png(textures / (target + ".png"), width, height, recolour(pixels))
        model = json.loads((ASSETS / "models" / "block" / (source + ".json")).read_text())
        model["textures"] = {key: value.replace(source, target) for key, value in model["textures"].items()}
        hull.write_json(blocks / (target + ".json"), model)
        meshes.append(("models/block/" + target + ".json", blocks / (target + ".json")))
        if not suffix:
            hull.write_json(items / (target + ".json"), model)
            meshes.append(("models/item/" + target + ".json", items / (target + ".json")))
    state = json.loads((ASSETS / "blockstates" / "operations_console.json").read_text())
    for variant in state["variants"].values():
        variant["model"] = variant["model"].replace("operations_console", "transporter_console")
    hull.write_json(states / "transporter_console.json", state)
    generated = {name: hashlib.sha256(path.read_bytes()).hexdigest() for name, path in sorted(meshes)}
    hull.write_json(assets / "transporter_console_index.json", {"generated": generated})
    names = [name for name, _ in meshes]
    names += ["textures/block/transporter_console" + s + ".png" for s in ("", "_alert_1", "_alert_2", "_alert_3")]
    names += ["blockstates/transporter_console.json", "transporter_console_index.json"]
    return names


def check():
    with tempfile.TemporaryDirectory() as scratch:
        names = render(Path(scratch))
        problems = [name for name in names
                    if not (ASSETS / name).exists() or (Path(scratch) / name).read_bytes() != (ASSETS / name).read_bytes()]
    for name in problems:
        print("FAIL: " + name + " differs from what scripts/render-transporter-console.py writes")
    if problems:
        return 1
    print("PASS: the Transporter Operations console's assets are the script's")
    return 0


def main():
    if sys.argv[1:] == ["--check"]:
        sys.exit(check())
    if sys.argv[1:]:
        sys.exit("usage: render-transporter-console.py [--check]")
    for name in render(ASSETS):
        print("wrote " + name)


if __name__ == "__main__":
    main()
