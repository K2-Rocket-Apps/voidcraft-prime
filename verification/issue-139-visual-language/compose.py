#!/usr/bin/env python3
"""Composes Issue #139's contact sheets and comparisons from two capture.sh runs.

Usage: compose.py <production-dir>[+<production-dir>...] [<baseline-dir>[+<baseline-dir>...]] <output-dir>

Pictures come from the first directory of each side; the frame table has a row per run, so
alternating runs (production, baseline, production, baseline) show how far the machine moved them.

Writes, as JPEG so the evidence stays small enough to commit:
  contact-sheet.jpg           every voidcraft: block, photographed in-world, production assets
  contact-sheet-baseline.jpg  the same frames with the Layer 1 placeholder assets (if a baseline is given)
  section-<close|medium|far>.jpg  baseline above production at each distance (production alone otherwise)
  emissive-night.jpg, scene-<interior|exterior|worst>.jpg  production frames, scaled
  frames.md                   the frame-time table, baseline beside production, against the 50 ms budget

Nothing here judges the pictures; it only lays them out. Every input is a real client screenshot.
"""

import pathlib
import re
import sys

from PIL import Image, ImageDraw, ImageFont

TILE = (256, 180)
COLUMNS = 10
LABEL = 20
BUDGET_MS = 50.0


def font(size):
    for candidate in ("/usr/share/fonts/dejavu-sans-fonts/DejaVuSans.ttf",
                      "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"):
        if pathlib.Path(candidate).exists():
            return ImageFont.truetype(candidate, size)
    return ImageFont.load_default()


def blocks(run):
    for line in (run / "shots.txt").read_text().splitlines():
        if line.startswith("VISUALLANG blocks "):
            return line.split(" ", 3)[3].split(",")
    raise SystemExit(f"{run}: shots.txt lists no blocks")


def tile(path):
    image = Image.open(path).convert("RGB")
    width, height = image.size
    # The block sits in the middle of the close shot; keep the centre and drop the empty sky.
    crop_w, crop_h = int(width * 0.56), int(width * 0.56 * TILE[1] / TILE[0])
    left, top = (width - crop_w) // 2, (height - crop_h) // 2
    return image.crop((left, top, left + crop_w, top + crop_h)).resize(TILE, Image.LANCZOS)


def contact_sheet(run, names, title, out):
    rows = (len(names) + COLUMNS - 1) // COLUMNS
    header = 34
    sheet = Image.new("RGB", (COLUMNS * TILE[0], header + rows * (TILE[1] + LABEL)), (24, 26, 30))
    draw = ImageDraw.Draw(sheet)
    draw.text((8, 6), title, fill=(235, 235, 235), font=font(18))
    small = font(13)
    for index, name in enumerate(names):
        x = (index % COLUMNS) * TILE[0]
        y = header + (index // COLUMNS) * (TILE[1] + LABEL)
        sheet.paste(tile(run / f"block-{name}.png"), (x, y))
        draw.text((x + 4, y + TILE[1] + 2), name, fill=(220, 220, 220), font=small)
    sheet.save(out, quality=88)


def scaled(path, width=1280):
    image = Image.open(path).convert("RGB")
    if image.width != width:
        image = image.resize((width, int(image.height * width / image.width)), Image.LANCZOS)
    return image


def labelled(image, text):
    canvas = Image.new("RGB", (image.width, image.height + 28), (24, 26, 30))
    canvas.paste(image, (0, 28))
    ImageDraw.Draw(canvas).text((8, 4), text, fill=(235, 235, 235), font=font(18))
    return canvas


def stack(images):
    width = max(image.width for image in images)
    canvas = Image.new("RGB", (width, sum(image.height for image in images)), (24, 26, 30))
    y = 0
    for image in images:
        canvas.paste(image, (0, y))
        y += image.height
    return canvas


def frames(run):
    result = {}
    for line in (run / "frames.txt").read_text().splitlines():
        fields = dict(re.findall(r"(\w+)=(\S+)", line))
        load = re.search(r"load='([0-9.]+)", line)
        fields["load1"] = load.group(1) if load else "?"
        result[fields["scene"]] = fields
    return result


def host(run):
    shots = (run / "shots.txt").read_text()
    match = re.search(r"VISUALLANG host (.*)", shots)
    atlas = re.search(r"VISUALLANG atlas (.*)", shots)
    return (match.group(1) if match else "?"), (atlas.group(1) if atlas else "?")


def frame_table(productions, baselines):
    lines = [
        f"| Scene | Assets | Run | Frames | Mean ms | p50 | p95 | p99 | Max | Over 50 ms | 1-min load | Settled |"
        f" Within {BUDGET_MS:.0f} ms mean |",
        "|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|",
    ]
    sides = (("placeholder", baselines), ("production", productions))
    for scene in ("interior", "exterior", "worst"):
        for label, runs in sides:
            for index, run in enumerate(runs, start=1):
                row = frames(run).get(scene)
                if row is None:
                    lines.append(f"| {scene} | {label} | {index} | missing | | | | | | | | | |")
                    continue
                ok = "yes" if float(row["meanMs"]) <= BUDGET_MS else "**no**"
                lines.append(f"| {scene} | {label} | {index} | {row['n']} | {row['meanMs']} | {row['p50Ms']} |"
                             f" {row['p95Ms']} | {row['p99Ms']} | {row['maxMs']} | {row['over50']} |"
                             f" {row['load1']} | {row['settled']} | {ok} |")
    for label, runs in sides:
        for index, run in enumerate(runs, start=1):
            renderer, atlas = host(run)
            lines.append("")
            lines.append(f"- {label} run {index} host: `{renderer}`")
            lines.append(f"- {label} run {index} atlas: `{atlas}`")
    return "\n".join(lines) + "\n"


def main(argv):
    if len(argv) not in (3, 4):
        raise SystemExit(__doc__)
    productions = [pathlib.Path(part) for part in argv[1].split("+")]
    baselines = [pathlib.Path(part) for part in argv[2].split("+")] if len(argv) == 4 else []
    production = productions[0]
    baseline = baselines[0] if baselines else None
    out = pathlib.Path(argv[-1])
    out.mkdir(parents=True, exist_ok=True)

    names = blocks(production)
    contact_sheet(production, names,
                  f"Voidcraft visual language: all {len(names)} voidcraft: blocks in-world (production)",
                  out / "contact-sheet.jpg")
    if baseline is not None:
        contact_sheet(baseline, blocks(baseline),
                      "Layer 1 placeholder assets, same harness and camera (baseline)",
                      out / "contact-sheet-baseline.jpg")

    for distance in ("close", "medium", "far"):
        panels = []
        if baseline is not None:
            panels.append(labelled(scaled(baseline / f"section-{distance}.png", 960),
                                   f"placeholder, {distance}"))
        panels.append(labelled(scaled(production / f"section-{distance}.png", 960), f"production, {distance}"))
        stack(panels).save(out / f"section-{distance}.jpg", quality=88)

    for name in ("emissive-night", "scene-interior", "scene-exterior", "scene-worst", "gallery-overview"):
        scaled(production / f"{name}.png", 960).save(out / f"{name}.jpg", quality=88)
        if baseline is not None and name.startswith("scene-"):
            scaled(baseline / f"{name}.png", 960).save(out / f"{name}-baseline.jpg", quality=88)

    (out / "frames.md").write_text(frame_table(productions, baselines))
    print(f"wrote {out}")


if __name__ == "__main__":
    main(sys.argv)
