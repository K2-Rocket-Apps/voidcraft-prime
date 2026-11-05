#!/usr/bin/env python3
"""Paints the transporter's hand-held items' inventory icons (plan section 5.11): the personal scrambler.

Deterministic: the same script always writes the same bytes, and `--check` fails when the committed icon differs.
The scrambler is a belt-clip disc of brushed metal round a blue crystalline core, in the 16 x 16 item style of the
communicator beside it.

    python3 scripts/render-transporter-items.py           # write the icons
    python3 scripts/render-transporter-items.py --check   # fail when they differ
"""
import io
import math
import os
import sys

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
TEXTURES = os.path.join(HERE, "..", "modules", "voidcraft-client", "src", "main", "resources", "assets", "voidcraft",
                        "textures", "item")

RIM = (58, 64, 74, 255)
METAL = (128, 138, 152, 255)
METAL_LIGHT = (176, 186, 198, 255)
CLIP = (44, 48, 56, 255)
CORE_DEEP = (22, 70, 160, 255)
CORE = (56, 140, 236, 255)
CORE_LIT = (150, 214, 255, 255)
SPARK = (230, 248, 255, 255)


def scrambler():
    image = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    pixels = image.load()
    cx, cy = 7.5, 8.5
    for y in range(16):
        for x in range(16):
            d = math.hypot(x - cx, y - cy)
            if d <= 6.6:
                if d > 5.6:
                    pixels[x, y] = RIM
                elif d > 3.4:
                    # Brushed metal, lit from the upper left.
                    pixels[x, y] = METAL_LIGHT if (x - cx) + (y - cy) < -2.5 else METAL
                elif d > 2.3:
                    pixels[x, y] = CORE_DEEP
                elif d > 1.2:
                    pixels[x, y] = CORE
                else:
                    pixels[x, y] = CORE_LIT
    # The crystal's facets and a glint.
    for x, y in ((6, 7), (8, 9), (7, 10)):
        pixels[x, y] = CORE
    pixels[6, 7] = SPARK
    # The belt clip across the top.
    for x in range(5, 11):
        pixels[x, 1] = CLIP
    pixels[5, 2] = CLIP
    pixels[10, 2] = CLIP
    return image


ICONS = {"personal_scrambler": scrambler}


def png(image):
    out = io.BytesIO()
    image.save(out, format="PNG", optimize=False)
    return out.getvalue()


def main():
    check = "--check" in sys.argv[1:]
    failures = 0
    for name, paint in ICONS.items():
        path = os.path.join(TEXTURES, name + ".png")
        data = png(paint())
        if check:
            with open(path, "rb") as existing:
                if existing.read() != data:
                    print("differs: " + path)
                    failures += 1
        else:
            with open(path, "wb") as out:
                out.write(data)
            print("wrote " + os.path.normpath(path))
    if failures:
        raise SystemExit(f"{failures} icon(s) differ from scripts/render-transporter-items.py")


if __name__ == "__main__":
    main()
