#!/usr/bin/env python3
"""Medians and ranges for save.json (measure_save.py) and ticks.json (measure_ticks.py).

Usage: summarize_extra.py <save.json|ticks.json> ...
"""
import json
import statistics
import sys
import atexit

class _NoTrailingBlanks:
    """stdout without trailing blanks: the repository's whitespace check refuses them in a committed summary."""

    def __init__(self, out):
        self.out = out
        self.pending = ""

    def write(self, text):
        self.pending += text
        while "\n" in self.pending:
            line, self.pending = self.pending.split("\n", 1)
            self.out.write(line.rstrip() + "\n")
        return len(text)

    def flush(self):
        self.out.flush()

    def close(self):
        if self.pending:
            self.out.write(self.pending.rstrip() + "\n")
            self.pending = ""
        self.out.flush()


sys.stdout = _NoTrailingBlanks(sys.stdout)
atexit.register(sys.stdout.close)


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


def flights(data):
    print("a Valkyrien Skies fixture ship assembled and flown with a real client connected (software rendering, no frame time)")
    for r in data["records"]:
        if "error" in r:
            print(r["variant"], "ERROR", r["error"])
            continue
        print("%s: dimension y %s to %d" % (r["variant"], r["info"]["minBuildHeight"], int(r["info"]["maxBuildHeight"]) - 1))
        for s in r["sites"]:
            b, a = s.get("worldAnchorBefore"), s.get("worldAnchorAfter")
            print("  %-6s plate y %5d  shipyard anchor y %.1f  held helm %-7s  world y %.1f -> %s   (%s m moved)" % (
                s["site"], s["plate"][1], s["modelAnchor"][1], s["direction"], b[1], "%.1f" % a[1] if a else "n/a", s.get("movedMetres")))


def clients(data):
    print("a real client's Java heap after joining voidcraft:space at render distance 16 (software rendering; heap only)")
    for r in data["records"]:
        if "error" in r:
            print(r["variant"], "ERROR", r["error"])
            continue
        used = r["heapInfo"][1].strip()
        grids = {}
        for line in r["histogramInteresting"]:
            parts = line.split()
            if len(parts) >= 4:
                grids[parts[3].split(".")[-1]] = (int(parts[1]), int(parts[2]))
        print("%-12s sections %s | %s | RenderChunk %s | VertexBuffer %s | LevelChunkSection %s" % (
            r["variant"], r["info"]["sections"], used[:60], grids.get("ChunkRenderDispatcher$RenderChunk"),
            grids.get("VertexBuffer"), grids.get("LevelChunkSection")))


for path in sys.argv[1:]:
    data = json.load(open(path))
    print("== %s | host: %s" % (path, data["host"]["cpu"]))
    first = data["records"][0]
    if "sites" in first:
        flights(data)
    elif "histogramInteresting" in first:
        clients(data)
    elif "saveFresh" in first:
        save(data)
    else:
        ticks(data)
    print()
