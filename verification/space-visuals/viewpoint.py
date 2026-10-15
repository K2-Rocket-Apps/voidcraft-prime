#!/usr/bin/env python3
"""Where capture.sh stands the camera: a named viewpoint around Earth at a given game time.

Reads the packaged default pack and evaluates Earth's orbit exactly as CelestialEphemeris does (angle
2*pi*((tick + phase) mod period) / period, x = r cos, z = r sin, about the Sun at the origin), then
prints "x y z" in world metres, at y 128.5 so a block can be built beside the camera.

Viewpoints, all relative to Earth's drawn radius R:
  earth-lit-<k>   k R from Earth's centre, 50 degrees round from the Sun, so the lit face shows with its terminator
  earth-crescent  3 R out, 150 degrees round from the Sun: a thin lit crescent and a lit atmosphere limb
  earth-air       inside the air: 1.03 R out on the day side
  earth-shadow    4 R out directly behind Earth from the Sun: in its shadow, the Sun hidden
"""
import json
import math
import sys
from pathlib import Path

PACK = Path(__file__).resolve().parent.parent.parent / (
    "modules/voidcraft-bootstrap/src/main/resources/data/voidcraft/space/default-pack.json")


def main():
    name, tick = sys.argv[1], int(sys.argv[2])
    pack = json.loads(PACK.read_text())
    scale = pack["systems"][0]["metres_per_world_metre"]
    earth = next(b for b in pack["bodies"] if b["id"] == "voidcraft:sol/earth")
    orbit = earth["orbit"]
    radius = orbit["radius_m"] / scale
    angle = 2.0 * math.pi * ((tick + orbit["phase_ticks"]) % orbit["period_ticks"]) / orbit["period_ticks"]
    ex, ez = radius * math.cos(angle), radius * math.sin(angle)
    drawn = earth["visual_radius_m"] / scale
    toward_sun = math.atan2(-ez, -ex)

    if name.startswith("earth-lit-"):
        k, round_from_sun = float(name.split("-")[-1]), 50.0
    elif name == "earth-crescent":
        k, round_from_sun = 3.0, 150.0
    elif name == "earth-air":
        k, round_from_sun = 1.03, 20.0
    elif name == "earth-shadow":
        k, round_from_sun = 4.0, 180.0
    else:
        raise SystemExit(f"unknown viewpoint {name}")
    heading = toward_sun + math.radians(round_from_sun)
    x = ex + k * drawn * math.cos(heading)
    z = ez + k * drawn * math.sin(heading)
    print(f"{x:.1f} 128.5 {z:.1f}")


if __name__ == "__main__":
    main()
