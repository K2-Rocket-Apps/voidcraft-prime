#!/usr/bin/env python3
"""Writes the flak burst effect atlas (Issue #716): voidcraft:textures/effect/flak_fx.png.

128x128, four 64x64 tiles, every texel white with the shape in alpha (the renderer tints by vertex colour):

    tile 0 (top left)      soft radial glow, opaque centre to clear rim
    tile 1 (top right)     star flash: a hot core with seeded irregular rays
    tile 2 (bottom left)   smoke puff, seeded billow noise
    tile 3 (bottom right)  a second smoke puff, different seed

Drawn here from a seeded generator, so the art is reproducible and original. Run from the repository root:

    python3 scripts/render-flak-fx-texture.py

FlakFxAtlas in voidcraft-client describes the same layout; the two change together.
"""

import math
import random
from pathlib import Path

from PIL import Image

OUT = Path("modules/voidcraft-client/src/main/resources/assets/voidcraft/textures/effect/flak_fx.png")
OUT_ADDITIVE = OUT.with_name("flak_fx_add.png")
TILE = 64


def glow(x, y):
    r = math.hypot(x - 31.5, y - 31.5) / 31.5
    return max(0.0, 1.0 - r) ** 2.2


def star(rng):
    rays = [(rng.uniform(0, 2 * math.pi), rng.uniform(0.55, 1.0), rng.uniform(0.04, 0.10)) for _ in range(14)]

    def f(x, y):
        dx, dy = x - 31.5, y - 31.5
        r = math.hypot(dx, dy) / 31.5
        a = math.atan2(dy, dx)
        core = max(0.0, 1.0 - r / 0.62) ** 1.4
        ray = 0.0
        for angle, reach, width in rays:
            d = abs((a - angle + math.pi) % (2 * math.pi) - math.pi)
            if r < reach:
                ray = max(ray, max(0.0, 1.0 - d / width) * (1.0 - r / reach) ** 1.3)
        return min(1.0, core + 0.8 * ray)
    return f


def noise_field(rng, size=8):
    grid = [[rng.random() for _ in range(size + 1)] for _ in range(size + 1)]

    def sample(u, v):
        x, y = u * size, v * size
        i, j = int(x), int(y)
        fx, fy = x - i, y - j
        i1, j1 = min(i + 1, size), min(j + 1, size)
        sx, sy = fx * fx * (3 - 2 * fx), fy * fy * (3 - 2 * fy)
        top = grid[j][i] * (1 - sx) + grid[j][i1] * sx
        bottom = grid[j1][i] * (1 - sx) + grid[j1][i1] * sx
        return top * (1 - sy) + bottom * sy
    return sample


def smoke(rng):
    octaves = [noise_field(rng, s) for s in (3, 5, 9, 17)]
    weights = (0.45, 0.27, 0.17, 0.11)
    lobes = [(rng.uniform(-0.22, 0.22), rng.uniform(-0.22, 0.22), rng.uniform(0.28, 0.42)) for _ in range(7)]

    def f(x, y):
        u, v = x / 63.0, y / 63.0
        n = sum(w * o(u, v) for w, o in zip(weights, octaves))
        body = 0.0
        for cx, cy, rad in lobes:
            d = math.hypot(u - 0.5 - cx, v - 0.5 - cy) / rad
            body = max(body, max(0.0, 1.0 - d * d))
        rim = max(0.0, 1.0 - math.hypot(u - 0.5, v - 0.5) / 0.5)
        billow = max(0.0, min(1.0, (n - 0.28) * 2.4))
        return max(0.0, min(1.0, (0.25 * body + 0.85 * body * billow) * rim ** 0.5))
    return f


def main():
    image = Image.new("RGBA", (TILE * 2, TILE * 2), (255, 255, 255, 0))
    # The block-entity flash draws through RenderType.eyes, which adds texture colour and ignores alpha, so it
    # gets a copy with the shape premultiplied into the colour.
    added = Image.new("RGBA", (TILE * 2, TILE * 2), (0, 0, 0, 255))
    tiles = [glow, star(random.Random(7161)), smoke(random.Random(7162)), smoke(random.Random(7163))]
    for index, shape in enumerate(tiles):
        ox, oy = (index % 2) * TILE, (index // 2) * TILE
        for y in range(TILE):
            for x in range(TILE):
                # A one-texel clear gutter so blurred sampling never bleeds a neighbour in.
                edge = x in (0, TILE - 1) or y in (0, TILE - 1)
                alpha = 0 if edge else int(round(255 * shape(x, y)))
                image.putpixel((ox + x, oy + y), (255, 255, 255, alpha))
                added.putpixel((ox + x, oy + y), (alpha, alpha, alpha, 255))
    OUT.parent.mkdir(parents=True, exist_ok=True)
    image.save(OUT)
    added.save(OUT_ADDITIVE)
    print("wrote", OUT, OUT_ADDITIVE)


if __name__ == "__main__":
    main()
