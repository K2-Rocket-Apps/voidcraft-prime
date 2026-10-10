#!/usr/bin/env python3
"""A Valkyrien Skies ship assembled and flown at the extremes of a taller voidcraft:space (Issue #415).

Valkyrien Skies does not integrate a ship's rigid body on a server nobody is connected to
(scripts/helm-flight-smoke.sh records that), so this joins one real development client under Xvfb, teleports it
beside each plate in voidcraft:space, assembles the ship with `ship spawnfixture`, installs the fixture rig, and
flies it with `helm`. It records, per site: the ship's shipyard anchor (the y a ship's blocks sit at), the world
position before and after, and whether she moved.

Software rendering: no frame time is recorded or meaningful. Only the server's own `inspect` output is read.

Usage: ship_flight.py <out.json> <display> <variant> [<variant> ...]
variants: shipped-384 sym-1024 up-1024 up-2096
"""
import json
import os
import re
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import h415  # noqa: E402

VARIANTS = {"shipped-384": (None, None), "sym-1024": (-384, 1024), "up-1024": (-64, 1024), "up-2096": (-64, 2096)}


def sites(min_y, height):
    top, bottom = min_y + height - 1, min_y
    return [("mid", 4000, 100, 4000, "forward"), ("top", 8000, top - 40, 8000, "up"),
            ("bottom", 12000, bottom + 12, 12000, "down")]


def pose_of(text):
    found = re.search(r"world position[^\n]*", text)
    return found.group(0) if found else None


def latest_ids(server):
    found = server.ask("voidcraftdev ship list", r"active ships:[^\n]*|no active ships", 30)
    return [int(n) for n in re.findall(r"ship#(\d+)", found.group(0))]


def inspect(server, command, until, last):
    """Run an inspect command and return its lines matching `until`, waiting for the line matching `last` that ends its
    output: a busy server answers late, and a fixed sleep once missed a whole reply."""
    offset = server.mark()
    server.cmd(command)
    server.wait_for(last, 90, start=offset)
    time.sleep(1.0)
    text = server.text().encode()[offset:].decode("utf-8", "replace")
    return "\n".join(line.split("]: ", 1)[-1] for line in text.splitlines() if re.search(until, line))


def world_anchor(text):
    found = re.search(r"worldAnchor=WorldPoint\[x=([^,\]]+), y=([^,\]]+), z=([^,\]]+)\]", text)
    return [float(found.group(i)) for i in (1, 2, 3)] if found else None


def model_anchor(text):
    found = re.search(r"modelAnchor=ModelPoint\[x=([^,\]]+), y=([^,\]]+), z=([^,\]]+)\]", text)
    return [float(found.group(i)) for i in (1, 2, 3)] if found else None


def fly(variant, display, results):
    min_y, height = VARIANTS[variant]
    run = h415.prepare_run("ship-%s" % variant, view_distance=6, simulation_distance=6,
                           extra_props={"max-tick-time": "-1"})
    h415.set_dimension_type(run, "world", min_y, height)
    server = h415.Server(run).start()
    client = h415.Client(run, display, h415.read_properties(run)["server-port"], render_distance=6).start()
    record = {"variant": variant, "sites": []}
    try:
        server.wait_for(r"H415 joined the game", 900, start=0)
        record["info"] = server.probe("info", "INFO")
        server.cmd("gamemode creative H415")
        info_min, info_max = int(record["info"]["minBuildHeight"]), int(record["info"]["maxBuildHeight"])
        for label, x, y, z, direction in sites(info_min, info_max - info_min):
            site = {"site": label, "plate": [x, y, z], "direction": direction}
            server.probe("load %d %d 6" % ((x >> 4) - 3, (z >> 4) - 3), "LOAD", 300)
            server.cmd("execute in voidcraft:space run tp H415 %d %d %d" % (x, y + 6, z))
            time.sleep(6)
            known = set(latest_ids(server))
            server.cmd("execute in voidcraft:space run voidcraftdev ship spawnfixture %d %d %d" % (x, y, z))
            server.wait_for(r"Voidcraft developer test ship assembled", 90)
            deadline = time.time() + 120
            ship = None
            while time.time() < deadline and ship is None:
                fresh = [i for i in latest_ids(server) if i not in known]
                ship = fresh[0] if fresh else None
                time.sleep(3)
            site["ship"] = ship
            if ship is None:
                site["error"] = "no new active ship"
                record["sites"].append(site)
                continue
            time.sleep(8)
            inspected = inspect(server, "voidcraftdev inspect ship %d" % ship, r"frame:", r"kinematics: ShipKinematics")
            site["modelAnchor"] = model_anchor(inspected)
            site["worldAnchorBefore"] = world_anchor(inspected)
            server.cmd("voidcraftdev fixture install %d" % ship)
            server.wait_for(r"installed fixture on ", 60)
            time.sleep(6)
            flight0 = inspect(server, "voidcraftdev inspect flight %d" % ship, r".", r"9 pose:")
            site["flightBefore"] = flight0[-1800:]
            server.cmd("voidcraftdev helm %d %s" % (ship, direction))
            time.sleep(14)
            flight1 = inspect(server, "voidcraftdev inspect flight %d" % ship, r".", r"9 pose:")
            site["flightAfter"] = flight1[-1800:]
            site["poseBefore"] = (re.search(r"9 pose: [^\n]*", flight0) or [None])[0] if re.search(r"9 pose: [^\n]*", flight0) else None
            site["poseAfter"] = re.search(r"9 pose: [^\n]*", flight1).group(0) if re.search(r"9 pose: [^\n]*", flight1) else None
            after = inspect(server, "voidcraftdev inspect ship %d" % ship, r"frame:", r"kinematics: ShipKinematics")
            site["worldAnchorAfter"] = world_anchor(after)
            site["modelAnchorAfter"] = model_anchor(after)
            server.cmd("voidcraftdev helm %d stop" % ship)
            b, a = site["worldAnchorBefore"], site["worldAnchorAfter"]
            site["movedMetres"] = None if not (a and b) else round(sum((a[i] - b[i]) ** 2 for i in range(3)) ** 0.5, 2)
            site["deltaY"] = None if not (a and b) else round(a[1] - b[1], 2)
            site["buildLimits"] = [info_min, info_max]
            h415.log("%s %s: ship %s modelAnchor %s world %s -> %s moved %s m" % (
                variant, label, ship, site["modelAnchor"], b, a, site["movedMetres"]))
            record["sites"].append(site)
        record["serverErrors"] = [line for line in server.text().splitlines() if "/ERROR]" in line][-10:]
    finally:
        client.stop()
        server.stop()
    results.append(record)


def main():
    destination, display = sys.argv[1], sys.argv[2]
    results = {"host": h415.host_summary(), "records": []}
    for variant in sys.argv[3:]:
        try:
            fly(variant, display, results["records"])
        except Exception as failure:
            h415.kill_all()
            h415.log("FAILED %s: %r" % (variant, failure))
            results["records"].append({"variant": variant, "error": repr(failure)})
        json.dump(results, open(destination, "w"), indent=1)


if __name__ == "__main__":
    main()
