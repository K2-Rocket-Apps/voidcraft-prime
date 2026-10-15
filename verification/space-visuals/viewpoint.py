#!/usr/bin/env python3
"""Where capture.sh stands the camera: a named viewpoint around Earth at a given game time.

Reads the packaged default pack and evaluates Earth's orbit exactly as CelestialEphemeris does (angle
2*pi*((tick + phase) mod period) / period, x = r cos, z = r sin, about the Sun at the origin), then
prints "x y z" in world metres, at y 128.5 so a block can be built beside the camera.

Viewpoints, all relative to Earth's drawn radius R:
  earth-lit-<k>   k R from Earth's centre, 50 degrees round from the Sun, so the lit face shows with its terminator
  earth-crescent  3 R out, 150 degrees round from the Sun: a thin lit crescent and a lit atmosphere limb
  earth-air       inside the air: 1.03 R out along Earth's spin axis, over a face's centre whatever its turn
  earth-shadow    4 R out directly behind Earth from the Sun: in its shadow, the Sun hidden

"hull <viewpoint> <tick>" prints instead the setblock lines of a small hull between that viewpoint and Earth:
a deck plate below eye level running 4 to 22 m toward Earth and a tower on it, so a shot facing Earth and
pitched a little down holds both the hull and the planet.
"""
import json
import math
import sys
from pathlib import Path

PACK = Path(__file__).resolve().parent.parent.parent / (
    "modules/voidcraft-bootstrap/src/main/resources/data/voidcraft/space/default-pack.json")


def main():
    if sys.argv[1] == "hull":
        hull(sys.argv[2], int(sys.argv[3]))
        return
    x, y, z = where(sys.argv[1], int(sys.argv[2]))
    print(f"{x:.1f} {y:.1f} {z:.1f}")


def hull(name, tick):
    x, y, z = where(name, tick)
    ex, ez = earth_at(tick)
    length = math.hypot(ex - x, ez - z)
    dx, dz = (ex - x) / length, (ez - z) / length
    px, pz = -dz, dx
    blocks = {}
    for s in range(4, 23):
        for w in range(-4, 5):
            bx, bz = math.floor(x + s * dx + w * px), math.floor(z + s * dz + w * pz)
            blocks[(bx, math.floor(y) - 4, bz)] = "minecraft:light_gray_concrete"
            blocks[(bx, math.floor(y) - 5, bz)] = "minecraft:gray_concrete"
            if 10 <= s <= 13 and -4 <= w <= -2:
                for h in range(-3, 3):
                    blocks[(bx, math.floor(y) + h, bz)] = "minecraft:white_concrete"
    lantern = (math.floor(x + 8 * dx + 2 * px), math.floor(y) - 3, math.floor(z + 8 * dz + 2 * pz))
    blocks[lantern] = "minecraft:sea_lantern"
    for (bx, by, bz), block in sorted(blocks.items()):
        print(f"execute in voidcraft:space run setblock {bx} {by} {bz} {block}")


def earth_at(tick):
    pack = json.loads(PACK.read_text())
    scale = pack["systems"][0]["metres_per_world_metre"]
    earth = next(b for b in pack["bodies"] if b["id"] == "voidcraft:sol/earth")
    orbit = earth["orbit"]
    radius = orbit["radius_m"] / scale
    angle = 2.0 * math.pi * ((tick + orbit["phase_ticks"]) % orbit["period_ticks"]) / orbit["period_ticks"]
    return radius * math.cos(angle), radius * math.sin(angle)


def where(name, tick):
    pack = json.loads(PACK.read_text())
    scale = pack["systems"][0]["metres_per_world_metre"]
    earth = next(b for b in pack["bodies"] if b["id"] == "voidcraft:sol/earth")
    ex, ez = earth_at(tick)
    drawn = earth["visual_radius_m"] / scale
    toward_sun = math.atan2(-ez, -ex)

    if name.startswith("earth-lit-"):
        k, round_from_sun = float(name.split("-")[-1]), 50.0
    elif name == "earth-crescent":
        k, round_from_sun = 3.0, 150.0
    elif name == "earth-air":
        # Along the spin axis, (0, cos tilt, sin tilt): the axis is a face's normal, so the camera stands over
        # that face's centre at any turn, outside the cube and inside the air.
        tilt = earth["rotation"]["tilt_mrad"] / 1000.0
        out = 1.03 * drawn
        return ex, out * math.cos(tilt), ez + out * math.sin(tilt)
    elif name == "earth-shadow":
        k, round_from_sun = 4.0, 180.0
    else:
        raise SystemExit(f"unknown viewpoint {name}")
    heading = toward_sun + math.radians(round_from_sun)
    x = ex + k * drawn * math.cos(heading)
    z = ez + k * drawn * math.sin(heading)
    return x, 128.5, z


if __name__ == "__main__":
    main()
