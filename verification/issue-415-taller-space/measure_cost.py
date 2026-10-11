#!/usr/bin/env python3
"""What a taller voidcraft:space costs on a real dedicated server (Issue #415).

For each candidate height, in a fresh world, on the packaged probe server (JDK 17, 4 GB heap), with the
dimension type overridden by a world datapack (the mod's jar is never touched):

  boot 1
    * the server's tick time with nothing loaded in voidcraft:space (the baseline);
    * time to bring a 32x32 and then a 64x64 block of chunk columns to FULL from nothing (generate + light),
      and the heap those chunks hold, after a forced GC, per loaded chunk holder (forcing a column loads the
      ring of lower-status chunks round it too, so the holder count, not the column count, is the divisor);
    * the server's tick time with those chunks resident (200 ticks, START to END of the server tick);
    * time to save, and what the region files hold: chunks, 4 KiB sectors, compressed and NBT bytes;
    * the bytes of one chunk-with-light packet, empty and with a built section at each extreme;
    * a built section at the very top and the very bottom of a 4x4 block of chunks, and a glowstone at each
      extreme, then block light there;
  boot 2, same world
    * time to load the first grid from disk, the heap it holds, and whether block, light and heightmap agree
      with what boot 1 saw.

Usage: measure_cost.py <out.json> [reps] [variant ...]   (shipped-384 override-384 up-1024 up-2096 full-4064)
"""
import json
import os
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import h415  # noqa: E402
import region  # noqa: E402

VARIANTS = {
    "shipped-384": (None, None),
    "override-384": (-64, 384),
    "up-1024": (-64, 1024),
    "up-2096": (-64, 2096),
    "full-4064": (-2032, 4064),
}

WARMUP = (3000, 3000, 8)    # 64 columns, loaded and thrown away to warm the JIT
GRID_A = (1000, 1000, 32)   # 1,024 forced columns
GRID_B = (1100, 1100, 64)   # 4,096 forced columns
BUILD = (1000, 1000)        # a 4x4 block of chunks from here is built, inside grid A

# No gravity blocks: sand and gravel would fall out of the world and measure that instead.
OCTANT_BLOCKS = ["stone", "dirt", "cobblestone", "oak_planks", "iron_block", "glass", "terracotta", "bricks"]


def fill(server, x1, y1, z1, x2, y2, z2, block):
    server.ask("execute in voidcraft:space run fill %d %d %d %d %d %d minecraft:%s" % (x1, y1, z1, x2, y2, z2, block),
               r"Successfully filled|No blocks were filled|out of the world|not loaded|Could not set", 60)


def build_section(server, chunk_x, chunk_z, section_min_y):
    """One 16x16x16 section of eight different blocks, one per octant: a structured, non-trivial section."""
    x0, z0 = chunk_x * 16, chunk_z * 16
    index = 0
    for dx in (0, 8):
        for dy in (0, 8):
            for dz in (0, 8):
                fill(server, x0 + dx, section_min_y + dy, z0 + dz, x0 + dx + 7, section_min_y + dy + 7, z0 + dz + 7,
                     OCTANT_BLOCKS[index])
                index += 1


def space_dir(run):
    return os.path.join(run, "world", "dimensions", "voidcraft", "space", "region")


def light_at(server, points):
    return {"%d,%d,%d" % p: server.probe("light %d %d %d" % p, "LIGHT %d %d %d" % p)["block"] for p in points}


def measure_variant(name, rep, out):
    min_y, height = VARIANTS[name]
    run = h415.prepare_run("cost-%s-r%d" % (name, rep), extra_props={"max-tick-time": "-1"})
    record = {"variant": name, "rep": rep, "loadAverageAtStart": h415.load_average()}
    started = time.time()

    h415.set_dimension_type(run, "world", min_y, height)
    server = h415.Server(run).start()
    record["info"] = server.probe("info", "INFO")
    top_y = int(record["info"]["maxBuildHeight"]) - 1
    bottom_y = int(record["info"]["minBuildHeight"])

    server.probe("load %d %d %d" % WARMUP, "LOAD", 600)
    server.probe("unload %d %d %d" % WARMUP, "UNLOAD")
    record["bootHeapAfterGc"] = h415.as_int(server.probe("gc", "GC")["usedHeapBytes"])

    time.sleep(10)  # let the warm-up's unload and any queued chunk work finish before the baseline
    server.cmd("h415 ticks 400")
    record["ticksBaseline"] = h415.fields(server.wait_for(r"H415 TICKS[^\n]*", 180).group(0))

    record["loadA"] = server.probe("load %d %d %d" % GRID_A, "LOAD", 900)
    record["loadB"] = server.probe("load %d %d %d" % GRID_B, "LOAD", 1800)
    record["heapAfterBothGc"] = h415.as_int(server.probe("gc", "GC")["usedHeapBytes"])
    for key in ("loadA", "loadB"):
        r = record[key]
        r["heapPerLoadedChunk"] = round(int(r["heapDeltaBytes"]) / int(r["loadedDelta"]))
        r["msPerLoadedChunk"] = round(int(r["totalMs"]) / int(r["loadedDelta"]), 4)
        r["cpuMsPerLoadedChunk"] = round(int(r["processCpuMs"]) / int(r["loadedDelta"]), 4)
    h415.log("%s r%d sections=%s: A %s chunks %s ms (%s ms/chunk, %s B/chunk); B %s chunks %s ms (%s ms/chunk, %s B/chunk)" % (
        name, rep, record["loadA"]["sections"], record["loadA"]["loadedDelta"], record["loadA"]["totalMs"],
        record["loadA"]["msPerLoadedChunk"], record["loadA"]["heapPerLoadedChunk"], record["loadB"]["loadedDelta"],
        record["loadB"]["totalMs"], record["loadB"]["msPerLoadedChunk"], record["loadB"]["heapPerLoadedChunk"]))

    record["histogramTop"] = server.jcmd("GC.class_histogram").splitlines()[:45]

    time.sleep(20)  # settle: pending proto-chunk cleanup and light work finish before the ticks are timed
    server.cmd("h415 ticks 400")
    record["ticksLoaded"] = h415.fields(server.wait_for(r"H415 TICKS[^\n]*", 300).group(0))

    record["saveEmpty"] = server.probe("save", "SAVE", 900)
    record["regionEmpty"] = region.summarize_dir(space_dir(run))
    record["packetEmpty"] = server.probe("packet %d %d" % (GRID_A[0] + 20, GRID_A[1] + 20), "PACKET")

    top_section = top_y + 1 - 16
    for chunk_x in range(BUILD[0], BUILD[0] + 4):
        for chunk_z in range(BUILD[1], BUILD[1] + 4):
            build_section(server, chunk_x, chunk_z, top_section)
            build_section(server, chunk_x, chunk_z, bottom_y)
    gx, gz = BUILD[0] * 16 + 8, BUILD[1] * 16 + 8
    fill(server, gx, top_y, gz, gx, top_y, gz, "glowstone")
    fill(server, gx, bottom_y, gz, gx, bottom_y, gz, "glowstone")
    record["builtSections"] = 4 * 4 * 2
    record["scanBuilt"] = server.probe("scan %d %d" % BUILD, "SCAN")
    record["packetBuilt"] = server.probe("packet %d %d" % BUILD, "PACKET")
    record["saveBuilt"] = server.probe("save", "SAVE", 900)
    record["regionBuilt"] = region.summarize_dir(space_dir(run))

    points = [(gx, top_y, gz), (gx, top_y - 1, gz), (gx + 3, top_y, gz), (gx + 3, top_y - 3, gz + 3),
              (gx, bottom_y, gz), (gx, bottom_y + 1, gz), (gx + 3, bottom_y + 3, gz + 3), (gx, bottom_y + 14, gz)]
    record["lightBefore"] = light_at(server, points)
    record["heightBefore"] = server.probe("height %d %d" % (gx, gz), "HEIGHT")

    # Leave nothing forced, so the second boot loads nothing by itself and its load is a clean disk read.
    server.probe("unload %d %d %d" % GRID_A, "UNLOAD")
    server.probe("unload %d %d %d" % GRID_B, "UNLOAD")
    server.stop()

    server = h415.Server(run).start()
    record["bootHeapAfterGc2"] = h415.as_int(server.probe("gc", "GC")["usedHeapBytes"])
    reload_a = server.probe("load %d %d %d" % GRID_A, "LOAD", 900)
    reload_a["heapPerLoadedChunk"] = round(int(reload_a["heapDeltaBytes"]) / int(reload_a["loadedDelta"]))
    reload_a["msPerLoadedChunk"] = round(int(reload_a["totalMs"]) / int(reload_a["loadedDelta"]), 4)
    reload_a["cpuMsPerLoadedChunk"] = round(int(reload_a["processCpuMs"]) / int(reload_a["loadedDelta"]), 4)
    record["reloadA"] = reload_a
    record["scanBuiltAfter"] = server.probe("scan %d %d" % BUILD, "SCAN")
    record["lightAfter"] = light_at(server, points)
    record["heightAfter"] = server.probe("height %d %d" % (gx, gz), "HEIGHT")
    record["sameAfterRestart"] = {
        "scan": record["scanBuilt"]["filled"] == record["scanBuiltAfter"]["filled"],
        "light": record["lightBefore"] == record["lightAfter"],
        "height": record["heightBefore"] == record["heightAfter"],
    }
    h415.log("%s r%d: reload A %s chunks %s ms (%s ms/chunk, %s B/chunk); same after restart %s" % (
        name, rep, reload_a["loadedDelta"], reload_a["totalMs"], reload_a["msPerLoadedChunk"],
        reload_a["heapPerLoadedChunk"], record["sameAfterRestart"]))
    server.stop()
    record["wallSeconds"] = round(time.time() - started, 1)
    out.append(record)


def main():
    destination = sys.argv[1]
    reps = int(sys.argv[2]) if len(sys.argv) > 2 else 3
    names = sys.argv[3:] or ["shipped-384", "up-1024", "up-2096", "full-4064"]
    results = {"host": h415.host_summary(), "jvm": "-Xms4G -Xmx4G", "records": []}
    for rep in range(1, reps + 1):
        for name in names:
            try:
                measure_variant(name, rep, results["records"])
            except Exception as failure:  # keep what we have
                h415.kill_all()
                h415.log("FAILED %s r%d: %r" % (name, rep, failure))
                results["records"].append({"variant": name, "rep": rep, "error": repr(failure)})
            with open(destination, "w") as handle:
                json.dump(results, handle, indent=1)


if __name__ == "__main__":
    main()
