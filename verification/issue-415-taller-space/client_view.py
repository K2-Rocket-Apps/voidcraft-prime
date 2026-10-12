#!/usr/bin/env python3
"""What the height of voidcraft:space costs a real client's heap (Issue #415), at one render distance.

For each height: boot the packaged server with the dimension type overridden, join one real development
client under Xvfb (software rendering: NO frame time is recorded or meaningful), stand it in voidcraft:space
and read the client JVM's own heap with jcmd: used heap after a forced GC, and the instance counts and bytes
of the classes that scale with the section count (the render-section grid, its vertex buffers, the chunk
sections the client holds).

What this shows: Java heap objects, which do not depend on the GPU or the rasteriser.
What it does not show: GPU memory, driver cost, frame time, or Sodium (the client is vanilla rendering).

Usage: client_view.py <out.json> <display> [render_distance] [variant ...]
"""
import json
import os
import re
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import h415  # noqa: E402

VARIANTS = {"shipped-384": (None, None), "sym-1024": (-384, 1024), "up-2096": (-64, 2096)}
INTEREST = re.compile(r"RenderChunk|VertexBuffer|LevelChunkSection|PalettedContainer|ChunkRenderDispatcher|"
                      r"SectionRenderDispatcher|ClientChunkCache|LevelChunk\b|ViewArea|RenderSection")


def measure(name, display, render_distance, results):
    min_y, height = VARIANTS[name]
    run = h415.prepare_run("client-%s" % name, view_distance=render_distance, simulation_distance=4,
                           extra_props={"max-tick-time": "-1"})
    h415.set_dimension_type(run, "world", min_y, height)
    server = h415.Server(run).start()
    client = h415.Client(run, display, h415.read_properties(run)["server-port"], render_distance).start()
    record = {"variant": name, "renderDistance": render_distance}
    try:
        server.wait_for(r"H415 joined the game", 900, start=0)
        record["info"] = server.probe("info", "INFO")
        server.cmd("gamemode spectator H415")
        server.cmd("execute in voidcraft:space run tp H415 8 128 8")
        server.wait_for(r"Teleported H415", 60)
        time.sleep(90)  # chunks arrive and the client builds its section grid; nothing here is timed
        record["clientPid"] = client.pid()
        client.jcmd("GC.run")
        heap = client.jcmd("GC.heap_info")
        record["heapInfo"] = heap.strip().splitlines()
        histogram = client.jcmd("GC.class_histogram").splitlines()
        record["histogramTop"] = histogram[:30]
        record["histogramInteresting"] = [line for line in histogram if INTEREST.search(line)][:40]
        h415.log("%s: heap_info %s" % (name, heap.strip().splitlines()[:2]))
    finally:
        client.stop()
        server.stop()
    results.append(record)


def main():
    destination, display = sys.argv[1], sys.argv[2]
    render_distance = int(sys.argv[3]) if len(sys.argv) > 3 else 16
    names = sys.argv[4:] or list(VARIANTS)
    results = {"host": h415.host_summary(), "records": []}
    for name in names:
        try:
            measure(name, display, render_distance, results["records"])
        except Exception as failure:
            h415.kill_all()
            h415.log("FAILED %s: %r" % (name, failure))
            results["records"].append({"variant": name, "error": repr(failure)})
        with open(destination, "w") as handle:
            json.dump(results, handle, indent=1)


if __name__ == "__main__":
    main()
