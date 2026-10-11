#!/usr/bin/env python3
"""What it costs to save freshly generated void chunks at each height (Issue #415).

measure_cost.py's `save` ran a minute after the chunks were made, by which time most were already written, so it
is not a clean measure. Here `save` is the very next console command after `load`, with Minecraft's default
sync-chunk-writes=true (each chunk write is synchronous), no profiler attached. A second `save` straight after it
finds nothing dirty and is the baseline.

Usage: measure_save.py <out.json> [reps] [variant ...]
"""
import json
import os
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import h415  # noqa: E402
import region  # noqa: E402

VARIANTS = {"shipped-384": (None, None), "up-1024": (-64, 1024), "up-2096": (-64, 2096), "full-4064": (-2032, 4064)}


def one(name, rep, out):
    min_y, height = VARIANTS[name]
    run = h415.prepare_run("save-%s-r%d" % (name, rep), extra_props={"max-tick-time": "-1"})
    h415.set_dimension_type(run, "world", min_y, height)
    server = h415.Server(run).start()
    record = {"variant": name, "rep": rep, "loadAverageAtStart": h415.load_average(),
              "info": server.probe("info", "INFO")}
    server.probe("load 3000 3000 8", "LOAD", 600)
    server.probe("unload 3000 3000 8", "UNLOAD")
    time.sleep(10)
    record["load"] = server.probe("load 1000 1000 64", "LOAD", 900)
    record["saveFresh"] = server.probe("save", "SAVE", 1800)
    record["saveClean"] = server.probe("save", "SAVE", 600)
    record["regionDir"] = region.summarize_dir(os.path.join(run, "world", "dimensions", "voidcraft", "space", "region"))
    server.probe("unload 1000 1000 64", "UNLOAD")
    server.stop()
    n = int(record["load"]["loadedDelta"])
    s = record["saveFresh"]
    record["perChunk"] = {"wallMs": round(int(s["ms"]) / n, 3), "processCpuMs": round(int(s["processCpuMs"]) / n, 3),
                          "serverThreadCpuMs": round(int(s["serverThreadCpuMs"]) / n, 3)}
    h415.log("%s r%d: save of %d chunks wall %s ms, process CPU %s ms, server thread CPU %s ms; clean save %s ms" % (
        name, rep, n, s["ms"], s["processCpuMs"], s["serverThreadCpuMs"], record["saveClean"]["ms"]))
    out.append(record)


def main():
    destination = sys.argv[1]
    reps = int(sys.argv[2]) if len(sys.argv) > 2 else 3
    names = sys.argv[3:] or list(VARIANTS)
    results = {"host": h415.host_summary(), "jvm": "-Xms4G -Xmx4G", "records": []}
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
