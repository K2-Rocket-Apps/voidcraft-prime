#!/usr/bin/env python3
"""ADR-0126's visual-scale sweep: how big each body of the default pack looks from where players stand.

Reads the packaged default pack, sweeps every orbit through a full turn (one degree a step), and prints
each body's apparent size (full angle, degrees, as the server computes it: 2 * atan2(R, d) with R the
drawn radius) from each named viewpoint, plus its minimum and maximum. It also checks the clearance
VisualClearance enforces at load, with the same extent (a turning cube's corners reach sqrt(3) times its
inscribed radius, air included): a moon clear of its planet, every two planets' sweeps round their star
apart (a planet's sweep carries its moons'), every planet clear of its star, and every place players
stand, with its keep-clear radius, clear of every sweep. VisualClearance is the authority; this is its
check for the default pack's own places, run before anything is screenshotted.

Exits non-zero when a target in TARGETS is missed, so a change to a visual radius that breaks the look
the owner approved fails here before it is screenshotted.

Usage: python3 scripts/space-visual-scale.py [path/to/default-pack.json]
"""
import json
import math
import sys
from pathlib import Path

PACK = Path(__file__).resolve().parent.parent / (
    "modules/voidcraft-bootstrap/src/main/resources/data/voidcraft/space/default-pack.json")

# Where players stand, in world metres (x, z); the system's root is at the origin.
VIEWPOINTS = {
    "cradle": (150_000.0, 0.0),   # the Cradle Field region's centre
    "arena": (40_000.5, 40_000.5),  # the default match arena (ADR-0124)
    "belt": (3_600_000.0, 0.0),   # a belt segment
}

# How far round each viewpoint must stay clear of every drawn body: the Cradle Field's radius and the arena's
# keep-clear radius (VisualClearance's places). The belt point is only a viewpoint.
KEEP_CLEAR = {"cradle": 3_000.0, "arena": 400.0, "belt": 0.0}

# (viewpoint, body, minimum degrees across at its farthest, maximum degrees across at its nearest)
TARGETS = [
    ("cradle", "voidcraft:sol/earth", 10.0, 16.0),
    ("cradle", "voidcraft:sol/venus", 7.0, 16.0),
    ("cradle", "voidcraft:sol", 4.0, 8.0),
    ("arena", "voidcraft:sol/earth", 10.0, 16.0),
    ("arena", "voidcraft:sol", 10.0, 20.0),
    ("belt", "voidcraft:sol/earth", 1.0, 10.0),
]


def bodies(pack):
    systems = {s["id"]: s for s in pack["systems"]}
    out = {}
    for b in pack["bodies"]:
        scale = systems[b["system"]]["metres_per_world_metre"]
        look = b.get("look", {})
        air = look.get("atmosphere", {})
        drawn = b.get("visual_radius_m", b["radius_m"]) / scale
        out[b["id"]] = {
            "kind": b["kind"],
            "parent": b.get("orbit", {}).get("parent"),
            "orbit": b.get("orbit", {}).get("radius_m", 0) / scale,
            "period": b.get("orbit", {}).get("period_ticks", 0),
            "phase": b.get("orbit", {}).get("phase_ticks", 0),
            "fixed": b.get("position"),
            "drawn": drawn,
            # A turning cube's corners sweep sqrt(3) times its inscribed radius, air included (BodyLook).
            "extent": drawn * max(math.sqrt(3.0) * (1.0 + air.get("thickness_permille", 60 if air else 0) / 1000.0),
                                  look.get("ring", {}).get("outer_permille", 0) / 1000.0),
        }
    return out


def position(bs, key, tick):
    b = bs[key]
    if b["parent"] is None:
        p = b["fixed"] or [0, 0, 0]
        return (p[0] / 100000.0, p[2] / 100000.0) if b["fixed"] and any(p) else (0.0, 0.0)
    px, pz = position(bs, b["parent"], tick)
    angle = 2.0 * math.pi * ((tick + b["phase"]) % b["period"]) / b["period"]
    return px + b["orbit"] * math.cos(angle), pz + b["orbit"] * math.sin(angle)


def sweep(bs, viewpoint):
    vx, vz = viewpoint
    longest = max(b["period"] for b in bs.values() if b["period"]) or 1
    result = {}
    for key, b in bs.items():
        sizes = []
        for step in range(720):
            tick = longest * step // 720
            x, z = position(bs, key, tick)
            d = math.hypot(x - vx, z - vz)
            sizes.append(180.0 if d <= b["drawn"] else 2.0 * math.degrees(math.atan2(b["drawn"], d)))
        result[key] = (min(sizes), max(sizes))
    return result


def main():
    path = Path(sys.argv[1]) if len(sys.argv) > 1 else PACK
    bs = bodies(json.loads(path.read_text()))
    failed = []
    print(f"{'body':24} " + " ".join(f"{name:>17}" for name in VIEWPOINTS))
    tables = {name: sweep(bs, at) for name, at in VIEWPOINTS.items()}
    for key in bs:
        cells = " ".join(f"{tables[name][key][0]:7.2f}-{tables[name][key][1]:6.2f} deg" for name in VIEWPOINTS)
        print(f"{key:24} {cells}")
    print()
    for name, key, low, high in TARGETS:
        smallest, largest = tables[name][key]
        ok = smallest >= low and largest <= high
        print(f"{'PASS' if ok else 'FAIL'} {key} from {name}: {smallest:.2f}-{largest:.2f} deg, wanted {low}-{high}")
        if not ok:
            failed.append(key)
    print()
    for key, b in bs.items():
        if b["parent"] and bs[b["parent"]]["parent"] is not None:
            parent = bs[b["parent"]]
            gap = b["orbit"] - b["extent"] - parent["extent"]
            print(f"{'PASS' if gap > 0 else 'FAIL'} {key} orbits {gap / 1000:.1f} km clear of {b['parent']}")
            if gap <= 0:
                failed.append(key)
    print()
    planets = [k for k, b in bs.items() if b["parent"] and bs[b["parent"]]["parent"] is None]
    def reach(key):
        moons = [m for m, mb in bs.items() if mb["parent"] == key]
        return max([bs[key]["extent"]] + [bs[m]["orbit"] + bs[m]["extent"] for m in moons])
    for i, a in enumerate(planets):
        for b in planets[i + 1:]:
            if bs[a]["parent"] != bs[b]["parent"]:
                # Planets of different stars sweep round different roots (ADR-0194 put two more systems in the pack).
                continue
            gap = abs(bs[a]["orbit"] - bs[b]["orbit"]) - reach(a) - reach(b)
            print(f"{'PASS' if gap > 0 else 'FAIL'} {a} and {b} sweep {gap / 1000:.1f} km apart")
            if gap <= 0:
                failed.append(a)
    for key in planets:
        star = bs[bs[key]["parent"]]
        gap = bs[key]["orbit"] - reach(key) - star["extent"]
        print(f"{'PASS' if gap > 0 else 'FAIL'} {key} sweeps {gap / 1000:.1f} km clear of its star")
        if gap <= 0:
            failed.append(key)
    for name, (vx, vz) in VIEWPOINTS.items():
        r = math.hypot(vx, vz)
        for key in planets:
            gap = abs(r - bs[key]["orbit"]) - reach(key) - KEEP_CLEAR[name]
            if gap <= 0:
                print(f"FAIL {name} (and {KEEP_CLEAR[name]:.0f} m round it) is inside {key}'s sweep")
                failed.append(key)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
