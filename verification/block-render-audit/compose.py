#!/usr/bin/env python3
"""Lays out block render audit runs for review.

Usage: compose.py <candidate-dir>[+<candidate-dir>...] [<baseline-dir>[+<baseline-dir>...]] <output-dir>

Pictures come from the first directory of each side; the frame table has a row per run, so
alternating runs (candidate, baseline, candidate, baseline) show how far the machine moved them.

Writes, as JPEG so a reviewer can attach them to a pull request without the PNGs:
  contact-sheet.jpg, contact-sheet-baseline.jpg  every voidcraft: block, photographed in-world
  section-<close|medium|far|night>.jpg           baseline above candidate (candidate alone otherwise)
  scene-<interior|exterior|worst>[-baseline].jpg each timed scene as it was measured
  frames.md   the frame-time table against --budget-ms (default 50), per run
  quads.md    every block's baked quad count, baseline beside candidate, largest first

Nothing here judges the pictures; it only lays them out. Every input is a real client screenshot.
"""

import pathlib
import re
import sys

from PIL import Image, ImageDraw, ImageFont

TILE = (256, 180)
COLUMNS = 10
LABEL = 20
SCENES = ("interior", "exterior", "worst")


def font(size):
    for candidate in ("/usr/share/fonts/dejavu-sans-fonts/DejaVuSans.ttf",
                      "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"):
        if pathlib.Path(candidate).exists():
            return ImageFont.truetype(candidate, size)
    return ImageFont.load_default()


def shots(run):
    return (run / "shots.txt").read_text().splitlines()


def blocks(run):
    for line in shots(run):
        if line.startswith("BLOCKAUDIT blocks "):
            return line.split(" ", 3)[3].split(",")
    raise SystemExit(f"{run}: shots.txt lists no blocks")


def quads(run):
    result = {}
    for line in shots(run):
        match = re.search(r"BLOCKAUDIT resolved (\S+) .* quads=(\d+)", line)
        if match:
            result[match.group(1)] = int(match.group(2))
    return result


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


def scaled(path, width=960):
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
    text = "\n".join(shots(run))
    match = re.search(r"BLOCKAUDIT host (.*)", text)
    atlas = re.search(r"BLOCKAUDIT atlas (.*)", text)
    return (match.group(1) if match else "?"), (atlas.group(1) if atlas else "?")


def frame_table(candidates, baselines, budget):
    lines = [
        f"| Scene | Tree | Run | Frames | Mean ms | p50 | p95 | p99 | Max | Over 50 ms | 1-min load |"
        f" Settled | Within {budget:g} ms mean |",
        "|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|",
    ]
    sides = (("baseline", baselines), ("candidate", candidates))
    for scene in SCENES:
        for label, runs in sides:
            for index, run in enumerate(runs, start=1):
                row = frames(run).get(scene)
                if row is None:
                    lines.append(f"| {scene} | {label} | {index} | missing | | | | | | | | | |")
                    continue
                ok = "yes" if float(row["meanMs"]) <= budget else "**no**"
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


def quad_table(candidate, baseline):
    now = quads(candidate)
    before = quads(baseline) if baseline is not None else {}
    order = sorted(now, key=lambda name: (-now[name], name))
    lines = ["| Block | Baseline quads | Candidate quads | Change |", "|---|---:|---:|---:|"]
    for name in order:
        old = before.get(name)
        change = "new" if old is None else f"{now[name] - old:+d}"
        lines.append(f"| {name} | {'' if old is None else old} | {now[name]} | {change} |")
    for name in sorted(set(before) - set(now)):
        lines.append(f"| {name} | {before[name]} | | removed |")
    return "\n".join(lines) + "\n"


def main(argv):
    budget = 50.0
    args = []
    for arg in argv[1:]:
        if arg.startswith("--budget-ms="):
            budget = float(arg.split("=", 1)[1])
        else:
            args.append(arg)
    if len(args) not in (2, 3):
        raise SystemExit(__doc__)
    candidates = [pathlib.Path(part) for part in args[0].split("+")]
    baselines = [pathlib.Path(part) for part in args[1].split("+")] if len(args) == 3 else []
    candidate = candidates[0]
    baseline = baselines[0] if baselines else None
    out = pathlib.Path(args[-1])
    out.mkdir(parents=True, exist_ok=True)

    names = blocks(candidate)
    contact_sheet(candidate, names, f"All {len(names)} voidcraft: blocks in-world (candidate)",
                  out / "contact-sheet.jpg")
    if baseline is not None:
        contact_sheet(baseline, blocks(baseline), "Same harness and camera (baseline)",
                      out / "contact-sheet-baseline.jpg")

    for view in ("close", "medium", "far", "night"):
        panels = []
        if baseline is not None:
            panels.append(labelled(scaled(baseline / f"section-{view}.png"), f"baseline, {view}"))
        panels.append(labelled(scaled(candidate / f"section-{view}.png"), f"candidate, {view}"))
        stack(panels).save(out / f"section-{view}.jpg", quality=88)

    for scene in SCENES:
        scaled(candidate / f"scene-{scene}.png").save(out / f"scene-{scene}.jpg", quality=88)
        if baseline is not None:
            scaled(baseline / f"scene-{scene}.png").save(out / f"scene-{scene}-baseline.jpg", quality=88)
    scaled(candidate / "gallery-overview.png").save(out / "gallery-overview.jpg", quality=88)

    (out / "frames.md").write_text(frame_table(candidates, baselines, budget))
    (out / "quads.md").write_text(quad_table(candidate, baseline))
    print(f"wrote {out}")


if __name__ == "__main__":
    main(sys.argv)
