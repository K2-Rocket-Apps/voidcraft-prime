"""Render the editable sources in a running local Blockbench MCP session."""

import base64
import json
import subprocess
import sys
from argparse import ArgumentParser
from collections import defaultdict
from pathlib import Path
from urllib.request import Request, urlopen

root = Path(__file__).resolve().parents[2]
stage = root / "verification/repair-drone-stage3-models/blockbench-scripts"
evidence = Path(__file__).resolve().parent


def call(action, **params):
    payload = json.dumps(
        {"id": "repair-drone-preview", "action": action, "params": params}
    )
    request = Request(
        "http://127.0.0.1:8787/command",
        data=payload.encode(),
        headers={"Content-Type": "application/json"},
    )
    with urlopen(request, timeout=480) as response:
        data = json.load(response)
    if not data["ok"]:
        raise RuntimeError(data["error"])
    return data["result"]


def js(code, **params):
    return call(
        "execute_script", code="return (async()=>{" + code + "})()", params=params
    )


def openmod(model):
    project = root / "art/blockbench" / model / (model + ".bbmodel")
    call("load_project", path=str(project))
    js((stage / "lib.js").read_text())


def attach(ship, grade, stills_only=False):
    js("window.dockOccupant?.removeFromParent();return true;")
    openmod("repair_drone_" + grade)
    js((evidence / "occupant.js").read_text(), stills_only=stills_only)
    openmod("drone_bay_" + ship)
    js("Canvas.scene.add(window.dockOccupant);return true;")


def texture_variant():
    texture = (
        root
        / "modules/voidcraft-client/src/main/resources/assets/voidcraft/textures/block/drone_bay_endeavour_capital.png"
    )
    data = base64.b64encode(texture.read_bytes()).decode()
    js(
        "const t=Texture.all[0];t.fromDataURL(params.source);await t.img.decode();return true;",
        source="data:image/png;base64," + data,
    )


def install_cutaway(ship, grade, hull_dir):
    preset = "endeavour2" if ship == "endeavour" and grade == "capital" else ship
    cells = {}
    for line in (hull_dir / (preset + ".tsv")).read_text().splitlines():
        x, y, z, block, _ = line.split("\t")
        cells[int(x), int(y), int(z)] = block
    ox, oy, oz = max(
        cell
        for cell, block in cells.items()
        if block == "voidcraft:drone_bay_controller"
    )
    shift = 8 if ship == "bastion" else 0
    half = 32 if ship == "bastion" else 24
    height = {"bastion": 176, "strake": 80, "endeavour": 80}[ship]
    blocks = defaultdict(list)
    for (x, y, z), block in cells.items():
        cx, cy, cz = (x - ox) * 16 - shift, (y - oy) * 16 + 8, (z - oz) * 16 - shift
        if max(abs(cx), abs(cz)) > half + 32 or cy < 8 or cy > height + 16:
            continue
        if block.endswith(("drone_bay_controller", "drone_bay_leaf")) or (
            cx > -half and cz < half
        ):
            continue
        blocks[block].append([cx, cy, cz])
    images = {}
    folder = (
        root
        / "modules/voidcraft-client/src/main/resources/assets/voidcraft/textures/block"
    )
    for block in blocks:
        block_name = block.split(":")[-1]
        texture = folder / (block_name + ".png")
        model = folder.parent.parent / "models/block" / (block_name + ".json")
        if block.startswith("voidcraft:") and not texture.is_file() and model.is_file():
            faces = json.loads(model.read_text()).get("textures", {})
            reference = faces.get("all") or faces.get("side") or faces.get("particle", "")
            if reference.startswith("voidcraft:block/"):
                texture = folder / (reference.removeprefix("voidcraft:block/") + ".png")
        if texture.is_file():
            images[block] = (
                "data:image/png;base64,"
                + base64.b64encode(texture.read_bytes()).decode()
            )
    js((evidence / "cutaway.js").read_text(), blocks=blocks, images=images)


def capture_still(ship, grade):
    output = evidence / f"blockbench-{ship}-{grade}-occupied.png"
    door = (
        evidence / "blockbench-endeavour-door-after.png"
        if (ship, grade) == ("endeavour", "standard")
        else None
    )
    js(
        (evidence / "closeup.js").read_text(),
        ship=ship,
        grade=grade,
        output=str(output),
        door=str(door) if door else None,
    )
    print(output, flush=True)


def record(ship, grade, hull_dir=None, stills_only=False):
    bay = ship != "drone"
    if bay:
        attach(ship, grade, stills_only=stills_only)
        if ship == "endeavour" and grade == "capital":
            texture_variant()
        if hull_dir:
            install_cutaway(ship, grade, hull_dir)
    else:
        js(
            "window.dockOccupant?.removeFromParent(); Canvas.scene.getObjectByName('capture_hull')?.removeFromParent(); return true;"
        )
        openmod("repair_drone_" + grade)
    setup = (evidence / "capture-viewport.js").read_text()
    sequence = js(setup, ship=ship, grade=grade)
    if stills_only:
        capture_still(ship, grade)
        return
    for mode, length in sequence:
        output = evidence / f"blockbench-{ship}-{grade}-{mode}.mp4"
        pending = output.with_suffix(".working.mp4")
        encoder = subprocess.Popen(
            [
                "ffmpeg",
                "-loglevel",
                "error",
                "-y",
                "-threads",
                "1",
                "-f",
                "image2pipe",
                "-framerate",
                "30",
                "-vcodec",
                "mjpeg",
                "-i",
                "-",
                "-an",
                "-c:v",
                "libx264",
                "-threads",
                "2",
                "-crf",
                "18",
                "-pix_fmt",
                "yuv420p",
                "-movflags",
                "+faststart",
                str(pending),
            ],
            stdin=subprocess.PIPE,
        )
        frames = round(length * 30) + 1
        try:
            for first in range(0, frames, 12):
                images = js(
                    """
                    return Array.from({length:params.count}, (_, i) =>
                        window.droneCapture.frame(params.mode, (params.first+i)/30));
                """,
                    mode=mode,
                    first=first,
                    count=min(12, frames - first),
                )
                for data in images:
                    encoder.stdin.write(base64.b64decode(data))
            encoder.stdin.close()
            if encoder.wait():
                raise RuntimeError("FFmpeg failed")
            pending.replace(output)
            print(output, flush=True)
        finally:
            if encoder.poll() is None:
                encoder.kill()
                encoder.wait()
            pending.unlink(missing_ok=True)
    if bay:
        capture_still(ship, grade)


if __name__ == "__main__":
    parser = ArgumentParser(description=__doc__)
    parser.add_argument(
        "--hulls", type=Path, help="Fitted Census TSV directory for cutaway previews."
    )
    parser.add_argument("pairs", nargs="+", help="A family/grade or drone/grade pair.")
    parser.add_argument(
        "--stills-only", action="store_true", help="Capture occupied close-ups."
    )
    args = parser.parse_args()
    for pair in args.pairs:
        record(*pair.split("/"), hull_dir=args.hulls, stills_only=args.stills_only)
