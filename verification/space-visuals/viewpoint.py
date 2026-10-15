#!/usr/bin/env python3
"""Where capture.sh stands the camera: a named viewpoint around Earth at a given game time.

Reads the packaged default pack and evaluates Earth's orbit exactly as CelestialEphemeris does (angle
2*pi*((tick + phase) mod period) / period, x = r cos, z = r sin, about the Sun at the origin), then
prints "x y z" in world metres, at y 128.5 so a block can be built beside the camera.

Viewpoints, all relative to Earth's drawn radius R:
  earth-lit-<k>   k R from Earth's centre, 50 degrees round from the Sun, so the lit face shows with its terminator
  earth-crescent  3 R out, 150 degrees round from the Sun: a thin lit crescent and a lit atmosphere limb
  earth-air       inside the air: 1.03 R out along Earth's spin axis, over a face's centre whatever its turn
  earth-noon      inside the air: 1.035 R out over the centre of the equatorial face nearest the Sun, turning with
                  Earth's spin (a pole is often ice under cloud with the Sun low)
  earth-shadow    4 R out directly behind Earth from the Sun: in its shadow, the Sun hidden

"track <viewpoint> <tick> <ticks> <aim-file>" prints instead a function for the capture's datapack: one teleport for
each tick from <tick>, to where that viewpoint is at that tick. Earth moves about 7.8 km/s, a twentieth of its drawn
radius a second, so a camera stood once at a close viewpoint has drifted by the time the shot is taken; tracked, it
holds its place beside Earth to the tick. The aim (yaw and pitch) for the air view is written to <aim-file>.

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
    if sys.argv[1] == "track":
        track(sys.argv[2], int(sys.argv[3]), int(sys.argv[4]), sys.argv[5])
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
    for s2 in range(8, 45):
        s = s2 / 2.0
        for w2 in range(-8, 9):
            w = w2 / 2.0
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


NOON_FACE = None


def track(name, start, ticks, aim_file):
    global NOON_FACE
    if name == "earth-noon":
        # The equatorial face nearest the Sun a few seconds in, when the shots are taken; held for the whole track.
        NOON_FACE = max(range(4), key=lambda face: sunward_dot(face_normal(face, start + 200), start + 200))
    for k in range(ticks):
        x, y, z = where(name, start + k)
        print(f"execute if score #t vis matches {start + k} in voidcraft:space run tp VisualsWitness "
              f"{x:.2f} {y:.2f} {z:.2f}")
    with open(aim_file, "w") as out:
        out.write(aim(name, start))


def aim(name, tick):
    """The air view looks along the ground toward the Sun, 8 degrees below the local horizontal: a sunrise over the
    limb. Other views face Earth (the witness's own `look`), so they get no aim."""
    if name != "earth-air":
        return ""
    ex, ez = earth_at(tick)
    up = air_up(tick)
    sun = (-ex, 0.0, -ez)
    length = math.sqrt(sum(c * c for c in sun))
    sun = tuple(c / length for c in sun)
    along = sum(a * b for a, b in zip(sun, up))
    t = tuple(a - along * b for a, b in zip(sun, up))
    tl = math.sqrt(sum(c * c for c in t))
    t = tuple(c / tl for c in t)
    dip = math.radians(8.0)
    d = tuple(math.cos(dip) * a - math.sin(dip) * b for a, b in zip(t, up))
    yaw = math.degrees(math.atan2(-d[0], d[2]))
    pitch = -math.degrees(math.asin(d[1]))
    return f"{yaw:.2f} {pitch:.2f}"


def air_up(tick):
    """The spin axis's pole that faces the Sun, as a unit vector: the lit pole, never one in polar night."""
    pack = json.loads(PACK.read_text())
    earth = next(b for b in pack["bodies"] if b["id"] == "voidcraft:sol/earth")
    tilt = earth["rotation"]["tilt_mrad"] / 1000.0
    axis = (0.0, math.cos(tilt), math.sin(tilt))
    ex, ez = earth_at(tick)
    toward_sun = -ex * axis[0] - ez * axis[2]
    sign = 1.0 if toward_sun >= 0.0 else -1.0
    return tuple(sign * c for c in axis)


def face_normal(face, tick):
    """Earth's equatorial face normal (0 to 3: body +X, +Z, -X, -Z) in world axes at a tick: the body turned by its
    spin about +Y, then tilted about +X so +Y becomes the spin axis, as CelestialPass.worldToBody builds it."""
    pack = json.loads(PACK.read_text())
    earth = next(b for b in pack["bodies"] if b["id"] == "voidcraft:sol/earth")
    rotation = earth["rotation"]
    tilt = rotation["tilt_mrad"] / 1000.0
    period = rotation["period_ticks"]
    spin = 2.0 * math.pi * ((tick + rotation["phase_ticks"] % period) % period) / period
    local = [(1.0, 0.0), (0.0, 1.0), (-1.0, 0.0), (0.0, -1.0)][face]
    lx, lz = local
    # rotateY(spin): x' = cos x + sin z, z' = -sin x + cos z.
    vx = math.cos(spin) * lx + math.sin(spin) * lz
    vz = -math.sin(spin) * lx + math.cos(spin) * lz
    # Then about +X by the tilt: y' = -sin t z, z' = cos t z (the body's y is 0 here).
    return vx, -math.sin(tilt) * vz, math.cos(tilt) * vz


def sunward_dot(normal, tick):
    ex, ez = earth_at(tick)
    length = math.hypot(ex, ez)
    return (-ex * normal[0] - ez * normal[2]) / length


def luna_at(tick):
    pack = json.loads(PACK.read_text())
    scale = pack["systems"][0]["metres_per_world_metre"]
    luna = next(b for b in pack["bodies"] if b["id"] == "voidcraft:sol/luna")
    orbit = luna["orbit"]
    radius = orbit["radius_m"] / scale
    angle = 2.0 * math.pi * ((tick + orbit["phase_ticks"]) % orbit["period_ticks"]) / orbit["period_ticks"]
    ex, ez = earth_at(tick)
    return ex + radius * math.cos(angle), ez + radius * math.sin(angle)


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
        # Over the lit pole, on the spin axis: the axis is a face's normal, so the camera stands over that face's
        # centre at any turn, outside the cube (1.0 R) and inside the air (1.06 R).
        up = air_up(tick)
        out = 1.035 * drawn
        return ex + out * up[0], out * up[1], ez + out * up[2]
    elif name == "earth-noon":
        n = face_normal(NOON_FACE if NOON_FACE is not None else 0, tick)
        out = 1.035 * drawn
        return ex + out * n[0], out * n[1], ez + out * n[2]
    elif name == "earth-shadow":
        k, round_from_sun = 4.0, 180.0
    else:
        raise SystemExit(f"unknown viewpoint {name}")
    heading = toward_sun + math.radians(round_from_sun)
    if name.startswith("earth-lit-"):
        # Of the two sides 50 degrees round from the Sun, the one farther from Luna: close in, one of them can put
        # the camera inside the Moon (a capture once did, at 1.3 R).
        lx, lz = luna_at(tick)
        other = toward_sun - math.radians(round_from_sun)
        def gap(h):
            return math.hypot(ex + k * drawn * math.cos(h) - lx, ez + k * drawn * math.sin(h) - lz)
        if gap(other) > gap(heading):
            heading = other
    x = ex + k * drawn * math.cos(heading)
    z = ez + k * drawn * math.sin(heading)
    return x, 128.5, z


if __name__ == "__main__":
    main()
