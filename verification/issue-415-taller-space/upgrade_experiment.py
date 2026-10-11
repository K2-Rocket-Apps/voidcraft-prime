#!/usr/bin/env python3
"""Upgrade safety by experiment (Issue #415): what happens to a world built at 384 m when voidcraft:space's
dimension type changes under it, and when the change is taken back.

  upgrade_experiment.py pristine                 build the pre-change world on the shipped 384 m dimension
  upgrade_experiment.py scenario <name> ...      copy it, change the dimension type, boot, look, change blocks,
                                                 boot again, look again; optionally roll the type back
  upgrade_experiment.py all                      pristine, then every scenario below

The dimension type is overridden by a world datapack, so the mod's jar is never touched. Every observation is
the server's own: the probe's block, light, height and section readers, vanilla commands, Voidcraft's dev
commands, and the bytes of the region files read directly by region.py.

Scenarios (min_y, height):
  up-1024        -64, 1024    extend upward only, min_y kept
  sym-1024       -384, 1024   extend both ways about y=128, the middle of the old range
  up-2096        -64, 2096    the most an upward-only type can be
  chain          -64, 1024 then -64, 2096     a second extension: the packed heightmap length is the same
  shift-448      -128, 448    a symmetric change that keeps the heightmap bit width (9 bits)
  rollback-up    up-1024 with a ship assembled afterwards, then back to 384
  rollback-sym   sym-1024 with a ship assembled afterwards, then back to 384
"""
import hashlib
import json
import os
import re
import shutil
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import h415  # noqa: E402
import region  # noqa: E402

WORLD = "world"
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "results")
PRISTINE = os.path.join(h415.HOME, "pristine")

SPAWN_SHIP = (40, 100, 40)
SECOND_SHIP = (60, 100, 60)
BLOCKS = [(8, 319, 8), (0, 319, 0), (15, 318, 15), (8, -64, 8), (0, -64, 0), (20, 317, 22), (20, -62, 22),
          (20, 300, 20), (20, 317, 20)]
LIGHTS = [(8, 319, 8), (8, 318, 8), (9, 319, 8), (8, 316, 8), (8, 300, 8), (8, 320, 8), (8, 325, 8), (8, 334, 8),
          (8, -64, 8), (8, -63, 8), (11, -61, 8), (8, -50, 8), (8, -65, 8), (8, -70, 8)]
HEIGHTS = [(8, 8), (20, 20), (40, 40), (50, 50)]
CHUNKS = [(0, 0), (1, 0), (0, 1), (2, 2)]


def sha256(path):
    return hashlib.sha256(open(path, "rb").read()).hexdigest() if os.path.exists(path) else None


def in_space(command):
    return "execute in voidcraft:space run " + command


def vanilla(server, command, timeout=60):
    """Run a vanilla command in voidcraft:space and return whether it reported success, and what it said."""
    found = server.ask(in_space(command),
                       r"(Changed the block|Successfully filled|Summoned new|Block at [^\n]*|No blocks were filled|"
                       r"That position is out of this world|Could not set the block|Found no elements|"
                       r"Unable to modify|The target block has no data|Test passed[^\n]*|Test failed)", timeout)
    text = found.group(0)
    return (not re.search(r"out of this world|Could not set|No blocks|Found no|Unable|failed|no data", text)), text


def entity_present(server, tag):
    found = server.ask("execute in voidcraft:space if entity @e[tag=%s]" % tag, r"Test passed[^\n]*|Test failed", 30)
    return found.group(0).startswith("Test passed")


def ship_ids(server):
    found = server.ask("voidcraftdev ship list", r"active ships:[^\n]*|no active ships", 30)
    return [int(n) for n in re.findall(r"ship#(\d+)", found.group(0))]


def wait_ship(server, count, timeout=120):
    deadline = time.time() + timeout
    while time.time() < deadline:
        ids = ship_ids(server)
        if len(ids) >= count:
            return ids
        time.sleep(3)
    raise TimeoutError("no %d active ships after %ds" % (count, timeout))


def inspect_ship(server, ship):
    offset = server.mark()
    server.cmd("voidcraftdev inspect ship %d" % ship)
    time.sleep(2.5)
    text = server.text().encode()[offset:].decode("utf-8", "replace")
    lines = [line.split("]: ", 1)[-1] for line in text.splitlines() if "voidcraft" in line.lower() or "anchor" in line]
    joined = "\n".join(lines)
    # The tick stamps differ on every boot and say nothing about the ship; everything else is the frame.
    return re.sub(r", sourceTick=TickStamp\[tick=\d+\], physTickIndex=\d+", "", joined)


def anchor_of(text):
    found = re.search(r"modelAnchor=ModelPoint\[x=([^,\]]+), y=([^,\]]+), z=([^,\]]+)\]", text)
    return [float(found.group(i)) for i in (1, 2, 3)] if found else None


def observe(server, ships=()):
    o = {"info": server.probe("info", "INFO")}
    o["blocks"] = {"%d,%d,%d" % p: server.probe("block %d %d %d" % p, "BLOCK %d %d %d" % p)["id"] for p in BLOCKS}
    o["light"] = {"%d,%d,%d" % p: int(server.probe("light %d %d %d" % p, "LIGHT %d %d %d" % p)["block"])
                  for p in LIGHTS}
    o["height"] = {"%d,%d" % p: server.probe("height %d %d" % p, "HEIGHT %d %d" % p) for p in HEIGHTS}
    o["scan"] = {"%d,%d" % c: server.probe("scan %d %d" % c, "SCAN cx=%d cz=%d" % c)["filled"] for c in CHUNKS}
    chest_pattern = r"(-?\d+, -?\d+, -?\d+ has the following block data[^\n]*|The target block has no data[^\n]*|Found no elements[^\n]*)"
    o["chestTop"] = server.ask(in_space("data get block 20 317 22 Items"), chest_pattern, 30).group(1)
    o["chestBottom"] = server.ask(in_space("data get block 20 -62 22 Items"), chest_pattern, 30).group(1)
    o["standTop"] = entity_present(server, "h415top")
    o["standBottom"] = entity_present(server, "h415bottom")
    o["standSky"] = entity_present(server, "h415sky")
    o["ships"] = {}
    for ship in ships:
        text = inspect_ship(server, ship)
        o["ships"][str(ship)] = {"text": text, "anchor": anchor_of(text)}
        if o["ships"][str(ship)]["anchor"]:
            a = o["ships"][str(ship)]["anchor"]
            o["ships"][str(ship)]["shipyardScan"] = server.probe(
                "scan %d %d" % (int(a[0]) >> 4, int(a[2]) >> 4), "SCAN cx=%d cz=%d" % (int(a[0]) >> 4, int(a[2]) >> 4))["filled"]
    status = server.ask("voidcraftdev space content status", r"space content: [^\n]*", 30).group(0)
    o["contentStatus"] = status
    cradle = server.ask("execute positioned 150000.5 128.5 0.5 run voidcraftdev space objects near 4000 500",
                        r"\d+ object\(s\) within[^\n]*", 60)
    time.sleep(1.0)
    text = server.text()
    block = text[text.rfind(cradle.group(0)):]
    o["objectsNear"] = [line.split("]: ", 1)[-1] for line in block.splitlines()[:60]
                        if re.search(r"voidcraft:\S+ asteroid", line)]
    o["objectsNearHeader"] = cradle.group(0)
    return o


def diff(a, b, path=""):
    """Every difference between two observations, as (path, a, b)."""
    out = []
    if isinstance(a, dict) and isinstance(b, dict):
        for key in sorted(set(a) | set(b)):
            out += diff(a.get(key), b.get(key), path + "/" + str(key))
    elif a != b:
        out.append((path, a, b))
    return out


def build_old_world():
    run = h415.prepare_run("upgrade-pristine", extra_props={"max-tick-time": "-1"})
    server = h415.Server(run).start()
    record = {"contentBoot": server.wait_for(r"Voidcraft space content: [^\n]*", 60, start=0).group(0)}
    server.probe("load 0 0 4", "LOAD", 300)
    ok, _ = vanilla(server, "fill 0 318 0 15 319 15 minecraft:stone")
    assert ok
    vanilla(server, "fill 0 -64 0 15 -63 15 minecraft:stone")
    vanilla(server, "fill 20 300 20 20 317 20 minecraft:oak_planks")
    vanilla(server, "setblock 8 319 8 minecraft:glowstone")
    vanilla(server, "setblock 8 -64 8 minecraft:glowstone")
    vanilla(server, "setblock 20 317 22 minecraft:chest{Items:[{Slot:0b,id:\"minecraft:diamond\",Count:5b}]}")
    vanilla(server, "setblock 20 -62 22 minecraft:chest{Items:[{Slot:0b,id:\"minecraft:emerald\",Count:3b}]}")
    vanilla(server, "summon minecraft:armor_stand 24.5 316 24.5 {Tags:[\"h415top\"],NoGravity:1b}")
    vanilla(server, "summon minecraft:armor_stand 24.5 -60 24.5 {Tags:[\"h415bottom\"],NoGravity:1b}")
    # An entity above the old top: the dimension never stopped one being there, only a block.
    vanilla(server, "summon minecraft:armor_stand 24.5 400 24.5 {Tags:[\"h415sky\"],NoGravity:1b}")
    # And one below the void line, min_y - 64 = -128 in the old type: living entities are killed there.
    vanilla(server, "summon minecraft:armor_stand 28.5 -200 24.5 {Tags:[\"h415void\"],NoGravity:1b}")
    time.sleep(3)
    record["standBelowVoidLineSurvivesAtOldType"] = entity_present(server, "h415void")
    record["setblockAboveOldTop"] = vanilla(server, "setblock 0 320 0 minecraft:stone")
    record["setblockBelowOldBottom"] = vanilla(server, "setblock 0 -65 0 minecraft:stone")
    server.cmd(in_space("voidcraftdev ship spawnfixture %d %d %d" % SPAWN_SHIP))
    server.wait_for(r"Voidcraft developer test ship assembled", 90)
    ids = wait_ship(server, 1)
    time.sleep(5)
    record["observation"] = observe(server, ids)
    record["shipIds"] = ids
    server.probe("save", "SAVE", 300)
    server.stop()
    record["files"] = file_state(run)
    json.dump(record, open(os.path.join(OUT, "upgrade-pristine.json"), "w"), indent=1)
    shutil.rmtree(PRISTINE, ignore_errors=True)
    os.makedirs(PRISTINE)
    shutil.copytree(os.path.join(run, WORLD), os.path.join(PRISTINE, WORLD))
    h415.log("pristine built: %s" % record["contentBoot"])
    return record


def file_state(run):
    base = os.path.join(run, WORLD)
    return {
        "space.dat": sha256(os.path.join(base, "voidcraft", "space.dat")),
        "space-objects.dat": sha256(os.path.join(base, "voidcraft", "space-objects.dat")),
        "ship-identity.bin": sha256(os.path.join(base, "voidcraft", "ship-identity.bin")),
        "regionSummary": region.summarize_dir(os.path.join(base, "dimensions", "voidcraft", "space", "region")),
        "chunk(0,0)": region.describe(region.chunk_nbt(
            os.path.join(base, "dimensions", "voidcraft", "space", "region"), 0, 0) or {"sections": []}),
    }


def boot_scenario(label, min_y, height, fresh=True, server_dir=None, datapack=True):
    run = os.path.join(h415.RUNS, label)
    if fresh:
        h415.prepare_run(label, extra_props={"max-tick-time": "-1"}, server_dir=server_dir)
        shutil.rmtree(os.path.join(run, WORLD), ignore_errors=True)
        shutil.copytree(os.path.join(PRISTINE, WORLD), os.path.join(run, WORLD))
    if datapack:
        h415.set_dimension_type(run, WORLD, min_y, height)
    return run


def start(run):
    server = h415.Server(run).start()
    time.sleep(6)  # forced chunks load just after the server reports it is done
    log = server.text()
    warnings = {
        "heightmapIgnored": len(re.findall(r"Ignoring heightmap data for chunk", log)),
        "errors": [line for line in log.splitlines() if "/ERROR]" in line][:10],
        "wrongLocation": len(re.findall(r"wrong location", log)),
        "failedBlockEntity": len(re.findall(r"Tried to load a block entity", log)),
        "spaceBoot": re.search(r"Voidcraft space content: [^\n]*", log).group(0) if
        re.search(r"Voidcraft space content: [^\n]*", log) else None,
    }
    return server, warnings


def mutations(server, min_y, height, record):
    top, bottom = min_y + height - 1, min_y
    m = {}
    m["setblockAtNewTop"] = vanilla(server, "setblock 0 %d 0 minecraft:stone" % top)
    m["setblockOneAboveNewTop"] = vanilla(server, "setblock 0 %d 0 minecraft:stone" % (top + 1))
    m["setblockAtNewBottom"] = vanilla(server, "setblock 41 %d 41 minecraft:stone" % bottom)
    m["setblockOneBelowNewBottom"] = vanilla(server, "setblock 41 %d 41 minecraft:stone" % (bottom - 1))
    column = [(8, y, 8) for y in range(317, 336)]
    # Stale light: break the glowstone at the old top and read the whole column up through the new sections.
    vanilla(server, "setblock 8 319 8 minecraft:air")
    m["lightAfterBreak"] = {str(p[1]): int(server.probe("light %d %d %d" % p, "LIGHT %d %d %d" % p)["block"])
                            for p in column}
    # And again placed: light must now run up into the new sections.
    vanilla(server, "setblock 8 319 8 minecraft:glowstone")
    m["lightAfterReplace"] = {str(p[1]): int(server.probe("light %d %d %d" % p, "LIGHT %d %d %d" % p)["block"])
                              for p in column}
    # A light source in the new space, above the old top, and what reaches down across the old boundary.
    if top >= 335:
        vanilla(server, "setblock 40 330 40 minecraft:glowstone")
        m["lightFromNewSpace"] = {str(y): int(server.probe("light 40 %d 40" % y, "LIGHT 40 %d 40" % y)["block"])
                                  for y in (330, 329, 325, 319, 318, 316)}
    # The void line is min_y - 64: an armor stand at -200 dies in the old type and in an upward-only one, and
    # survives where min_y is below -136.
    vanilla(server, "summon minecraft:armor_stand 32.5 -200 24.5 {Tags:[\"h415void2\"],NoGravity:1b}")
    time.sleep(3)
    m["standAtMinus200Survives"] = entity_present(server, "h415void2")
    # A built section well inside the new space, saved and read back.
    vanilla(server, "fill 0 %d 0 15 %d 15 minecraft:stone" % (top - 15, top - 8))
    record["mutations"] = m
    return m


def scenario(name, steps, server_dir=None, datapack=True):
    """steps: list of (min_y, height) applied in order, a boot (and a save) after each. With datapack False the
    type comes from the jar in server_dir and no datapack is written."""
    label = "upgrade-" + name
    record = {"name": name, "steps": steps}
    pristine = json.load(open(os.path.join(OUT, "upgrade-pristine.json")))
    ships = pristine["shipIds"]
    run = boot_scenario(label, steps[0][0], steps[0][1], server_dir=server_dir, datapack=datapack)
    record["boots"] = []
    previous = pristine["observation"]
    for index, (min_y, height) in enumerate(steps):
        if index > 0 and datapack:
            h415.set_dimension_type(run, WORLD, min_y, height)
        server, warnings = start(run)
        entry = {"step": index, "minY": min_y, "height": height, "warnings": warnings, "typeFrom": "datapack" if datapack else "jar"}
        known = ships if index == 0 else record["boots"][0]["shipIdsAfter"]
        entry["observation"] = observe(server, known)
        entry["diffAgainstPrevious"] = diff(previous, entry["observation"])
        previous = entry["observation"]
        if index == 0:
            entry["mutations"] = mutations(server, min_y, height, entry)
            server.cmd(in_space("voidcraftdev ship spawnfixture %d %d %d" % SECOND_SHIP))
            server.wait_for(r"Voidcraft developer test ship assembled", 90)
            entry["shipIdsAfter"] = wait_ship(server, 2)
            time.sleep(5)
            entry["secondShip"] = {str(i): None for i in entry["shipIdsAfter"] if i not in ships}
            for i in entry["secondShip"]:
                text = inspect_ship(server, int(i))
                a = anchor_of(text)
                entry["secondShip"][i] = {"anchor": a, "text": text}
                if a:
                    entry["secondShip"][i]["shipyardScan"] = server.probe(
                        "scan %d %d" % (int(a[0]) >> 4, int(a[2]) >> 4), "SCAN cx=%d cz=%d" % (int(a[0]) >> 4, int(a[2]) >> 4))["filled"]
            entry["afterMutations"] = observe(server, entry["shipIdsAfter"])
            previous = entry["afterMutations"]
        server.probe("save", "SAVE", 300)
        server.stop()
        entry["files"] = file_state(run)
        record["boots"].append(entry)
    # A final boot on the last type, to see that what was saved is what is read.
    min_y, height = steps[-1]
    server, warnings = start(run)
    last = {"step": "reboot", "warnings": warnings, "observation": observe(server, record["boots"][0].get("shipIdsAfter", ships))}
    last["diffAgainstPrevious"] = diff(previous, last["observation"])
    server.stop()
    record["reboot"] = last
    json.dump(record, open(os.path.join(OUT, "upgrade-%s.json" % name), "w"), indent=1)
    h415.log("scenario %s done" % name)
    return record


def rollback(name, forward):
    """Take the forward scenario's world, with a ship assembled after the change, back to the shipped 384 m type."""
    forward_run = os.path.join(h415.RUNS, "upgrade-" + forward)
    label = "upgrade-" + name
    run = h415.prepare_run(label, extra_props={"max-tick-time": "-1"})
    shutil.rmtree(os.path.join(run, WORLD), ignore_errors=True)
    shutil.copytree(os.path.join(forward_run, WORLD), os.path.join(run, WORLD))
    forward_record = json.load(open(os.path.join(OUT, "upgrade-%s.json" % forward)))
    ships = forward_record["boots"][0]["shipIdsAfter"]
    before = forward_record["reboot"]["observation"]
    h415.set_dimension_type(run, WORLD, None, None)  # the shipped type again
    server, warnings = start(run)
    record = {"name": name, "from": forward, "warnings": warnings, "observation": observe(server, ships)}
    record["diffAgainstForward"] = diff(before, record["observation"])
    record["shipsAfterAssembly"] = forward_record["boots"][0].get("secondShip")
    server.probe("save", "SAVE", 300)
    server.stop()
    record["files"] = file_state(run)
    json.dump(record, open(os.path.join(OUT, "upgrade-%s.json" % name), "w"), indent=1)
    h415.log("rollback %s done" % name)
    return record


def fixture_check(args):
    """Boot the committed fixture (trim_fixture.py's output) and require every observation to equal the untrimmed
    pre-change world's. With `<min_y> <height>` it does so on a world datapack type, else on the shipped 384 m one."""
    fixture = os.path.join(os.path.dirname(os.path.abspath(__file__)), "fixture-g1-384", "world")
    label = "fixture-" + ("-".join(args) if args else "shipped")
    run = h415.prepare_run(label, extra_props={"max-tick-time": "-1"})
    shutil.copytree(fixture, os.path.join(run, WORLD))
    if args:
        h415.set_dimension_type(run, WORLD, int(args[0]), int(args[1]))
    pristine = json.load(open(os.path.join(OUT, "upgrade-pristine.json")))
    server, warnings = start(run)
    observation = observe(server, pristine["shipIds"])
    server.stop()
    differences = [d for d in diff(pristine["observation"], observation) if not d[0].startswith("/info")
                   and not d[0].endswith("rawLongs")]
    record = {"label": label, "warnings": warnings, "typeInfo": observation["info"], "differences": differences,
              "files": file_state(run)}
    json.dump(record, open(os.path.join(OUT, "fixture-%s.json" % ("-".join(args) if args else "shipped")), "w"), indent=1)
    h415.log("fixture %s: %d differences from the untrimmed pre-change world; heightmap warnings %d" % (
        label, len(differences), warnings["heightmapIgnored"]))
    for d in differences[:10]:
        h415.log("   %s" % (d,))


SCENARIOS = {
    "up-1024": [(-64, 1024)],
    "sym-1024": [(-384, 1024)],
    "up-2096": [(-64, 2096)],
    "chain": [(-64, 1024), (-64, 2096)],
    "shift-448": [(-128, 448)],
}


def main():
    command = sys.argv[1]
    os.makedirs(OUT, exist_ok=True)
    if command == "pristine":
        build_old_world()
    elif command == "scenario":
        for name in sys.argv[2:]:
            scenario(name, SCENARIOS[name])
    elif command == "fixture":
        fixture_check(sys.argv[2:])
    elif command == "jar":
        scenario("jar-sym-1024", [(-384, 1024)], server_dir=os.path.join(h415.HOME, "server-jar--384-1024"), datapack=False)
    elif command == "rollback":
        rollback(sys.argv[2], sys.argv[3])
    elif command == "all":
        build_old_world()
        for name in SCENARIOS:
            scenario(name, SCENARIOS[name])
        rollback("rollback-up", "up-1024")
        rollback("rollback-sym", "sym-1024")


if __name__ == "__main__":
    main()
