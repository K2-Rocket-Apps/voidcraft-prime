#!/usr/bin/env python3
"""ADR-0176's live check: Luna and Mars generate from real NASA terrain, bind themselves, and take an Endeavour.

A dedicated server (developer flag on, for the spawn and fixture moves only) in a fresh world, with the terrain sets
built by tools/planet-terrain copied into <world>/voidcraft/terrain/. The rig:

  1. boots, waits for Mars and Luna to bind themselves ("autobind: <body> bound"; Luna is drawn 1 km in space and
     mapped onto her 1:44 surface, ADR-0176 D5a), and for the generator to log which terrain set each uses;
  2. generates the chunk under each landmark (Olympus Mons, Hellas, Valles Marineris, Gale, the Mars north cap;
     Tycho, Copernicus, Mare Imbrium, the Moon's far-side highlands) and reads its surface height back with vanilla
     commands (a marker summoned at `positioned over world_surface`), next to the height the terrain set predicts;
  3. for each body, spawns an Endeavour in space, parks her above it (the developer fixture), asks her Helm to
     enter orbit through the production request path, and then sets her down on its surface (Gale crater on Mars,
     Mare Imbrium on Luna) and lets the body's gravity hold her.

Evidence (the console log and a JSON summary) goes to build/reports/runtime/planet-surface/.

  python3 scripts/planet-surface-smoke.py --terrain <dir with mars/ and luna/ terrain sets>
"""

from __future__ import annotations

import argparse
import json
import math
import shutil
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from planet_live import ROOT, RUN, Server, free_port  # noqa: E402

REPORT = ROOT / "build" / "reports" / "runtime" / "planet-surface"
WORLD = "planet-surface"
EARTH_SCALE = 6_371_000 / 145_000
FACES = ["POS_X", "NEG_X", "POS_Y", "NEG_Y", "POS_Z", "NEG_Z"]
BASES = {  # CubeFace: (u, normal, v)
    "POS_X": ((0, 0, 1), (1, 0, 0), (0, 1, 0)), "NEG_X": ((0, 0, 1), (-1, 0, 0), (0, -1, 0)),
    "POS_Y": ((1, 0, 0), (0, 1, 0), (0, 0, 1)), "NEG_Y": ((1, 0, 0), (0, -1, 0), (0, 0, -1)),
    "POS_Z": ((1, 0, 0), (0, 0, 1), (0, -1, 0)), "NEG_Z": ((1, 0, 0), (0, 0, -1), (0, 1, 0)),
}
PLANETS = {
    "mars": {"real": 3_389_500, "offset": 226.2, "landmarks": [
        ("Olympus Mons summit", 18.65, 226.2), ("Hellas floor", -42.4, 70.5),
        ("Valles Marineris, Coprates Chasma", -13.5, 299.0), ("Gale crater floor", -5.1, 137.0),
        ("North polar cap", 87.0, 0.0)]},
    "luna": {"real": 1_737_400, "offset": 0.0, "landmarks": [
        ("Tycho floor", -43.31, 348.64), ("Copernicus floor", 9.62, 339.92),
        ("Mare Imbrium", 33.0, 344.0), ("Far-side highlands", 5.0, 200.0)]},
}


def radius(real: float) -> int:
    return round(real / EARTH_SCALE)


def chart(lat: float, lon: float, offset: float):
    la, lo = math.radians(lat), math.radians(lon - offset)
    d = (math.cos(la) * math.cos(lo), math.sin(la), -math.cos(la) * math.sin(lo))
    a = [abs(c) for c in d]
    face = ("POS_X" if d[0] >= 0 else "NEG_X") if a[0] >= a[1] and a[0] >= a[2] else \
        ("POS_Y" if d[1] >= 0 else "NEG_Y") if a[1] >= a[2] else ("POS_Z" if d[2] >= 0 else "NEG_Z")
    u, n, v = BASES[face]
    m = sum(x * y for x, y in zip(d, n))
    return face, sum(x * y for x, y in zip(d, u)) / m, sum(x * y for x, y in zip(d, v)) / m


def block_of(planet: str, lat: float, lon: float):
    """World x, z of a latitude and longitude in a generated world (home +Y chart at the origin, ADR-0163 layout)."""
    p = PLANETS[planet]
    r = radius(p["real"])
    face, s, t = chart(lat, lon, p["offset"])
    stride = 2 * r + 64
    i = FACES.index(face)
    return face, s, t, int(math.floor((i % 3 - 2) * stride + s * r)), int(math.floor((i // 3) * stride + t * r))


def predicted_y(terrain: Path, planet: str, face: str, s: float, t: float):
    props = dict(line.split("=", 1) for line in (terrain / planet / "terrain.properties").read_text().splitlines()
                 if "=" in line)
    n = int(props["face_samples"])
    col = min(n - 1, int((s + 1) / 2 * n))
    row = min(n - 1, int((t + 1) / 2 * n))
    with open(terrain / planet / "heights" / f"{face}.bin", "rb") as fh:
        fh.seek(2 * (row * n + col))
        metres = int.from_bytes(fh.read(2), "big", signed=True)
    return metres, 64 + metres / EARTH_SCALE


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--terrain", required=True, type=Path)
    parser.add_argument("--skip-ship", action="store_true")
    args = parser.parse_args()
    REPORT.mkdir(parents=True, exist_ok=True)
    summary: dict = {"landmarks": [], "ship": {}, "binds": []}
    # The Endeavour is spawned at 0 0 0 in space, inside Sol; this rig judges terrain and landing, not heat (ADR-0180).
    server = Server(WORLD, REPORT / "server.log", free_port(), extra_jvm=["-Dvoidcraft.environment=off"])
    server.write_properties(fresh=True)
    target = RUN / WORLD / "voidcraft" / "terrain"
    target.mkdir(parents=True, exist_ok=True)
    for planet in PLANETS:
        shutil.copytree(args.terrain / planet, target / planet, dirs_exist_ok=True)
    server.start()
    try:
        if not server.wait(r"For help, type", 1800):
            summary["fatal"] = "server did not boot"
            return 2
        for planet in PLANETS:
            bound = server.wait(rf"autobind: {planet} bound: (.*)|autobind {planet} refused: (.*)", 180)
            summary["binds"].append(bound.group(0) if bound and bound.group(1) else f"{planet}: NOT BOUND "
                                    + (bound.group(0) if bound else ""))
        for planet, spec in PLANETS.items():
            dim = f"voidcraft:{planet}"
            for name, lat, lon in spec["landmarks"]:
                face, s, t, x, z = block_of(planet, lat, lon)
                metres, expected = predicted_y(args.terrain, planet, face, s, t)
                server.ask(f"execute in {dim} run forceload add {x} {z}", r"Marked|already|loaded", 60)
                began = time.monotonic()
                for _ in range(240):  # the forced chunk generates asynchronously
                    loaded = server.ask(f"execute in {dim} if loaded {x} 0 {z}", r"Test (passed|failed)", 10)
                    if loaded and loaded.group(1) == "passed":
                        break
                    time.sleep(0.5)
                server.send(f"execute in {dim} positioned {x} 0 {z} positioned over world_surface run summon "
                            f"minecraft:marker ~ ~ ~ {{Tags:[\"vcprobe\"]}}")
                got = server.ask(f"execute in {dim} run data get entity @e[type=minecraft:marker,tag=vcprobe,limit=1]"
                                 " Pos[1]", r"has the following entity data: ([-0-9.]+)d", 180)
                took = time.monotonic() - began
                server.send(f"execute in {dim} run kill @e[type=minecraft:marker,tag=vcprobe]")
                server.send(f"execute in {dim} run forceload remove {x} {z}")
                y = float(got.group(1)) if got else None
                entry = {"planet": planet, "landmark": name, "lat": lat, "lon": lon, "face": face, "x": x, "z": z,
                         "real_metres": metres, "predicted_y": round(expected, 1), "surface_y": y,
                         "seconds": round(took, 2)}
                entry["ok"] = y is not None and abs((y - 1) - expected) <= 25
                summary["landmarks"].append(entry)
                server.send(f"say PLANETRIG {planet} {name}: surface y {y} predicted {expected:.1f} ({metres} m)")
        if not args.skip_ship:
            # Gale crater floor; Mare Imbrium. Parked inside each body's upper-orbit band (24,686 m and 12,654 m).
            summary["ship"] = {"mars": land_endeavour(server, args.terrain, "mars", -5.1, 137.0, 20_000),
                               "luna": land_endeavour(server, args.terrain, "luna", 33.0, 344.0, 10_000)}
    finally:
        server.stop()
        (REPORT / "summary.json").write_text(json.dumps(summary, indent=2) + "\n")
        print(json.dumps(summary, indent=2))
    ok = all(e["ok"] for e in summary["landmarks"]) and all("NOT" not in b for b in summary["binds"])
    return 0 if ok and (args.skip_ship or all(v.get("ok") for v in summary["ship"].values())) else 1


def land_endeavour(server: Server, terrain: Path, planet: str, lat: float, lon: float, park: float) -> dict:
    out: dict = {}
    # Spawned in space: the park fixture moves a ship only within her own dimension.
    server.ask("execute in voidcraft:space run forceload add -48 -16 48 112", r"Marked|already", 60)
    time.sleep(3)
    mark = server.mark()
    server.send("execute in voidcraft:space run voidcraftdev ship spawn endeavour 0 0 0")
    built = server.wait(r"spawned as ship#(\d+) at cell", 1200, mark)
    if not built:
        out["fatal"] = "spawn failed"
        return out
    ship = built.group(1)
    out["ship"] = ship
    time.sleep(8)
    r = radius(PLANETS[planet]["real"])
    face, s, t, x, z = block_of(planet, lat, lon)
    parked = server.ask(f"voidcraftdev planet park {ship} {face} {s * r:.1f} {t * r:.1f} {park} body={planet}",
                        r"parked ship .*|planet: .*", 60)
    out["park"] = parked.group(0) if parked else None
    time.sleep(5)
    asked = server.ask(f"voidcraftdev planet request {ship} enter-orbit body={planet}", r"ACCEPTED.*|refused.*|.*error.*",
                       60)
    out["enter_orbit"] = asked.group(0) if asked else None
    arrived = None
    for _ in range(60):
        time.sleep(5)
        arrived = server.ask(f"voidcraftdev planet where {ship}", r"ship \d+ epoch \d+ in ([a-z_:]+) .*", 20)
        if arrived and arrived.group(1) == f"voidcraft:{planet}":
            break
    out["after_orbit"] = arrived.group(0) if arrived else None
    if not arrived or arrived.group(1) != f"voidcraft:{planet}":
        out["ok"] = False
        return out
    _, expected = predicted_y(terrain, planet, face, s, t)
    height = expected - 64 + 12
    server.ask(f"execute in voidcraft:{planet} run forceload add {x - 48} {z - 48} {x + 48} {z + 48}", r"Marked|already",
               120)
    settled = server.ask(f"voidcraftdev planet park {ship} {face} {s * r:.1f} {t * r:.1f} {height:.1f} body={planet}",
                         r"parked ship .*|planet: .*", 60)
    out["set_down"] = settled.group(0) if settled else None
    samples = []
    for _ in range(12):
        time.sleep(5)
        at = server.ask(f"voidcraftdev planet where {ship}",
                        r"ship \d+ epoch \d+ in ([a-z_:]+) at WorldPoint\[x=([-0-9.E]+), "
                        r"y=([-0-9.E]+), z=([-0-9.E]+)\]", 20)
        if at:
            samples.append((at.group(1), float(at.group(3))))
    out["samples"] = samples
    gravity = server.ask("voidcraftdev gravity", r".*", 10)
    out["gravity_reply"] = gravity.group(0) if gravity else None
    still = len(samples) >= 4 and all(d == f"voidcraft:{planet}" for d, _ in samples) and \
        abs(samples[-1][1] - samples[-4][1]) < 0.5
    out["ok"] = bool(still)
    return out


if __name__ == "__main__":
    sys.exit(main())
