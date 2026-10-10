#!/usr/bin/env python3
"""Medians and ranges for save.json (measure_save.py) and ticks.json (measure_ticks.py).

Usage: summarize_extra.py <save.json|ticks.json> ...
"""
import json
import statistics
import sys


def med_range(values, fmt="%.2f"):
    return "%s (%s..%s)" % (fmt % statistics.median(values), fmt % min(values), fmt % max(values))


def save(data):
    by = {}
    for r in data["records"]:
        if "error" not in r:
            by.setdefault(r["variant"], []).append(r)
    order = [v for v in ("shipped-384", "up-1024", "up-2096", "full-4064") if v in by]
    print("save of freshly generated void chunks, the next console command after the load (sync-chunk-writes=true)")
    print("runs:", {v: len(by[v]) for v in order})
    print("%-44s %s" % ("", " | ".join("%-30s" % v for v in order)))
    rows = [("sections", lambda r: int(r["info"]["sections"]), "%d"),
            ("chunks saved", lambda r: int(r["load"]["loadedDelta"]), "%d"),
            ("wall ms per chunk", lambda r: r["perChunk"]["wallMs"], "%.2f"),
            ("process CPU ms per chunk", lambda r: r["perChunk"]["processCpuMs"], "%.2f"),
            ("server-thread CPU ms per chunk", lambda r: r["perChunk"]["serverThreadCpuMs"], "%.3f"),
            ("whole save, wall s", lambda r: int(r["saveFresh"]["ms"]) / 1000, "%.1f"),
            ("whole save, server-thread CPU s", lambda r: int(r["saveFresh"]["serverThreadCpuMs"]) / 1000, "%.2f"),
            ("a second save straight after, wall ms", lambda r: int(r["saveClean"]["ms"]), "%d"),
            ("region file bytes", lambda r: r["regionDir"]["fileBytes"], "%d")]
    for label, getter, fmt in rows:
        print("%-44s %s" % (label, " | ".join("%-30s" % med_range([getter(r) for r in by[v]], fmt) for v in order)))


def ticks(data):
    by = {}
    for r in data["records"]:
        if "error" not in r:
            by.setdefault(r["variant"], []).append(r)
    order = [v for v in ("shipped-384", "up-1024", "up-2096", "full-4064") if v in by]
    print("every thread's CPU per server tick (process CPU over 600 ticks / 600), voidcraft:space")
    print("runs:", {v: len(by[v]) for v in order})
    print("%-52s %s" % ("", " | ".join("%-30s" % v for v in order)))
    rows = [("sections", lambda r: int(r["info"]["sections"]), "%d"),
            ("chunks resident when measured", lambda r: int(r["resident"]["loadedChunks"]), "%d"),
            ("idle, nothing loaded: process CPU us per tick", lambda r: int(r["baseline"]["processCpuMicrosPerTick"]), "%d"),
            ("resident: process CPU us per tick", lambda r: int(r["resident"]["processCpuMicrosPerTick"]), "%d"),
            ("resident: server-thread CPU us per tick, mean", lambda r: int(r["resident"]["cpuMeanMicros"]), "%d"),
            ("resident: server-thread CPU us per tick, p99", lambda r: int(r["resident"]["cpuP99Micros"]), "%d"),
            ("resident: wall us per tick", lambda r: int(r["resident"]["wallMicrosPerTick"]), "%d")]
    for label, getter, fmt in rows:
        print("%-52s %s" % (label, " | ".join("%-30s" % med_range([getter(r) for r in by[v]], fmt) for v in order)))


for path in sys.argv[1:]:
    data = json.load(open(path))
    print("== %s | host: %s" % (path, data["host"]["cpu"]))
    (save if "saveFresh" in data["records"][0] else ticks)(data)
    print()
