#!/usr/bin/env python3
"""Contact sheets of the poses: a row a moment, a column a place, a sheet a look. Needs Pillow.

sheets.py <folder of poses> <folder for the sheets>
"""
import sys
from pathlib import Path

from PIL import Image, ImageDraw

import poses as programme

WIDE, HIGH, GAP, TOP = 384, 216, 4, 20
PLACES = ["cockpit", "side", "viewscreen", "bridge", "hull"]


def sheet(rows, columns, find, out):
    """rows: (label, key); columns: (label, key); find(row, column) is a picture or None."""
    picture = Image.new("RGB", (len(columns) * (WIDE + GAP) + GAP, len(rows) * (HIGH + GAP) + GAP + TOP), (7, 8, 12))
    draw = ImageDraw.Draw(picture)
    for i, (label, _) in enumerate(columns):
        draw.text((GAP + i * (WIDE + GAP) + 4, 5), label, fill=(213, 219, 230))
    drawn = 0
    for j, (label, row) in enumerate(rows):
        for i, (_, column) in enumerate(columns):
            path = find(row, column)
            if path is None or not path.exists():
                continue
            x, y = GAP + i * (WIDE + GAP), TOP + GAP + j * (HIGH + GAP)
            picture.paste(Image.open(path).convert("RGB").resize((WIDE, HIGH), Image.LANCZOS), (x, y))
            draw.rectangle((x, y + HIGH - 15, x + 6 * len(label) + 10, y + HIGH), fill=(7, 8, 12))
            draw.text((x + 5, y + HIGH - 13), label, fill=(213, 219, 230))
            drawn += 1
    if drawn:
        picture.save(out, quality=78, optimize=True, progressive=True)
        print(out, drawn, "pictures")


def main(folder, away):
    away.mkdir(parents=True, exist_ok=True)
    columns = [(place, place) for place in PLACES]
    for look, some in [(look[0], look[4]) for look in programme.LOOKS + [programme.PACK, programme.FABULOUS]]:
        rows = [(stage, stage) for stage, _ in programme.STAGES if some is None or stage in some]
        for part in range(0, len(rows), 10):
            sheet(rows[part:part + 10], columns, lambda row, column: folder / f"{look}.{column}.{row}.png",
                  away / f"boreshot-{look}{'-' + str(part // 10 + 1) if len(rows) > 10 else ''}.jpg")
    sky = sorted(folder.glob("sky.*.png"))
    sheet([(str(i), sky[i:i + 3]) for i in range(0, len(sky), 3)],
          [("without a room in front", 0), ("", 1), ("", 2)],
          lambda row, column: row[column] if column < len(row) else None, away / "boreshot-sky.jpg")
    sheet([("before any warp", "before"), ("after the last", "after")], columns,
          lambda row, column: folder / f"{row}.{column}.png", away / "boreshot-put-back.jpg")


if __name__ == "__main__":
    main(Path(sys.argv[1]), Path(sys.argv[2]))
