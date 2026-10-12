#!/usr/bin/env python3
"""What resident chunks cost every tick, at each height, counting every thread (Issue #415).

measure_cost.py timed the server thread's CPU per tick; Valkyrien Skies' physics thread and the garbage collector
are not on it. Here the whole JVM's CPU over the tick window is divided by the ticks, so a cost on any thread
shows. Nothing is loaded in voidcraft:space, then 5,120 forced chunk columns (and their ring) are, then the server
idles for 20 s and 600 ticks are measured. A player-free server: the physics thread has no ship to integrate.

Usage: measure_ticks.py <out.json> [reps] [variant ...]
"""
import json
import os
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import h415  # noqa: E402

VARIANTS = {"shipped-384": (None, None), "up-1024": (-64, 1024), "up-2096": (-64, 2096), "full-4064": (-2032, 4064)}


def one(name, rep, out):
    min_y, height = VARIANTS[name]
    run = h415.prepare_run("ticks-%s-r%d" % (name, rep), extra_props={"max-tick-time": "-1"})
    h415.set_dimension_type(run, "world", min_y, height)
    server = h415.Server(run).start()
    record = {"variant": name, "rep": rep, "loadAverageAtStart": h415.load_average(),
              "info": server.probe("info", "INFO")}
    time.sleep(15)
    server.cmd("h415 ticks 600")
    record["baseline"] = h415.fields(server.wait_for(r"H415 TICKS[^\n]*", 240).group(0))
    server.probe("load 1000 1000 32", "LOAD", 900)
    server.probe("load 1100 1100 64", "LOAD", 900)
    time.sleep(20)
    server.cmd("h415 ticks 600")
    record["resident"] = h415.fields(server.wait_for(r"H415 TICKS[^\n]*", 240).group(0))
    server.stop()
    b, r = record["baseline"], record["resident"]
    h415.log("%s r%d: process CPU per tick %s us idle, %s us with %s chunks resident; server-thread CPU %s us" % (
        name, rep, b["processCpuMicrosPerTick"], r["processCpuMicrosPerTick"], r["loadedChunks"], r["cpuMeanMicros"]))
    out.append(record)


def main():
    destination = sys.argv[1]
    reps = int(sys.argv[2]) if len(sys.argv) > 2 else 3
    names = sys.argv[3:] or list(VARIANTS)
    heap = os.environ.get("H415_HEAP", "4G")
    results = {"host": h415.host_summary(), "jvm": "-Xms%s -Xmx%s" % (heap, heap), "records": []}
    for rep in range(1, reps + 1):
        for name in names:
            try:
                one(name, rep, results["records"])
            except Exception as failure:
                h415.kill_all()
                h415.log("FAILED %s r%d: %r" % (name, rep, failure))
                results["records"].append({"variant": name, "rep": rep, "error": repr(failure)})
            json.dump(results, open(destination, "w"), indent=1)


if __name__ == "__main__":
    main()
