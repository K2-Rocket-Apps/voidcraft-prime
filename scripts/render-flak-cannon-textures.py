#!/usr/bin/env python3
"""Writes the flak cannon's block textures (Issue #716): original 16x16 pixel art, one set per class.

Every pixel is drawn here from a seeded generator, so the art is reproducible and owes nothing to any
other game's assets. Run from the repository root:

    python3 scripts/render-flak-cannon-textures.py

Classes differ by armour tone and by their stripe: light is pale steel with one safety-orange band,
standard is gunmetal with two amber bands, capital is dark blued steel with a gold hazard band.
"""

import random
from pathlib import Path

from PIL import Image

OUT = Path("modules/voidcraft-client/src/main/resources/assets/voidcraft/textures/block")

CLASSES = {
    "_light": {"steel": (150, 156, 164), "stripe": (255, 122, 26), "bands": 1},
    "": {"steel": (108, 114, 124), "stripe": (255, 170, 40), "bands": 2},
    "_capital": {"steel": (64, 70, 84), "stripe": (232, 186, 64), "bands": 3},
}


def shade(colour, amount):
    return tuple(max(0, min(255, c + amount)) for c in colour) + (255,)


def noise(rng, spread):
    return rng.randint(-spread, spread)


def base(spec, rng):
    """The armoured ring plate: riveted panels around a darker ring seat, the class stripe across."""
    img = Image.new("RGBA", (16, 16))
    steel = spec["steel"]
    for y in range(16):
        for x in range(16):
            value = shade(steel, noise(rng, 6))
            if x in (0, 15) or y in (0, 15):
                value = shade(steel, -34)
            elif x in (1, 14) or y in (1, 14):
                value = shade(steel, 14)
            if (x, y) in ((3, 3), (12, 3), (3, 12), (12, 12)):
                value = shade(steel, 40)
            dx, dy = x - 7.5, y - 7.5
            if 3.2 <= (dx * dx + dy * dy) ** 0.5 <= 4.6:
                value = shade(steel, -46 + noise(rng, 4))
            img.putpixel((x, y), value)
    for band in range(spec["bands"]):
        y = 13 - band * 2 if spec["bands"] < 3 else 13
        for x in range(2, 14):
            if spec["bands"] == 3 and (x + band) % 4 < 2:
                continue
            img.putpixel((x, y if spec["bands"] < 3 else 13 - band), shade(spec["stripe"], noise(rng, 10)))
    return img


def housing(spec, rng):
    """The turret housing: sloped glacis plates with a panel seam and a sighting slit."""
    img = Image.new("RGBA", (16, 16))
    steel = spec["steel"]
    for y in range(16):
        for x in range(16):
            value = shade(steel, 10 - y + noise(rng, 5))
            if y in (5, 11):
                value = shade(steel, -30)
            if x in (0, 15):
                value = shade(steel, -24)
            img.putpixel((x, y), value)
    for x in range(5, 11):
        img.putpixel((x, 3), (28, 30, 34, 255))
    img.putpixel((11, 3), shade(spec["stripe"], 0))
    return img


def barrel(spec, rng):
    """A barrel: dark bored steel with heat-sink rings and one class-coloured band near the muzzle."""
    img = Image.new("RGBA", (16, 16))
    dark = shade(spec["steel"], -40)[:3]
    for y in range(16):
        for x in range(16):
            value = shade(dark, (8 if x % 8 in (2, 3) else 0) + noise(rng, 4))
            if y % 4 == 0:
                value = shade(dark, -22)
            if y in (1, 2):
                value = shade(spec["stripe"], -20 + noise(rng, 8))
            img.putpixel((x, y), value)
    return img


def muzzle(rng):
    """The muzzle face: a black bore inside a scorched ring."""
    img = Image.new("RGBA", (16, 16))
    for y in range(16):
        for x in range(16):
            dx, dy = x - 7.5, y - 7.5
            radius = (dx * dx + dy * dy) ** 0.5
            if radius < 4.0:
                value = (14, 12, 12, 255)
            elif radius < 6.0:
                value = shade((92, 74, 60), noise(rng, 8))
            else:
                value = shade((70, 72, 78), noise(rng, 6))
            img.putpixel((x, y), value)
    return img


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    for suffix, spec in CLASSES.items():
        rng = random.Random("flak" + suffix)
        base(spec, rng).save(OUT / f"flak_cannon_base{suffix}.png")
        housing(spec, rng).save(OUT / f"flak_cannon_housing{suffix}.png")
        barrel(spec, rng).save(OUT / f"flak_cannon_barrel{suffix}.png")
    muzzle(random.Random("flak-muzzle")).save(OUT / "flak_cannon_muzzle.png")


if __name__ == "__main__":
    main()
