#!/usr/bin/env python3
"""Turn results/cost.json into the tables the ADR quotes: medians and ranges per height, and the per-section slope.

Usage: analyze_cost.py results/cost.json [--names mojmap-mappings.tiny] > results/cost-summary.txt
"""
import json
import os
import re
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

MAPPINGS = os.path.expanduser(
    "~/.gradle/caches/fabric-loom/1.20.1/loom.mappings.1_20_1.layered+hash.2198-v2/mappings.tiny")


def mojmap():
    names = {}
    if not os.path.exists(MAPPINGS):
        return names
    for line in open(MAPPINGS):
        if line.startswith("c\t"):
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 4:
                names[parts[2].replace("/", ".")] = parts[3].replace("/", ".")
    return names


def med(values):
    return statistics.median(values) if values else float("nan")


def rng(values):
    return "%s..%s" % (min(values), max(values)) if values else "-"


def main():
    data = json.load(open(sys.argv[1]))
    records = [r for r in data["records"] if "error" not in r]
    failed = [r for r in data["records"] if "error" in r]
    by = {}
    for r in records:
        by.setdefault(r["variant"], []).append(r)
    order = [v for v in ("shipped-384", "override-384", "up-1024", "up-2096", "full-4064") if v in by]
    print("host:", json.dumps(data["host"]))
    print("jvm:", data["jvm"], "| runs:", {v: len(by[v]) for v in order}, "| failed:", len(failed))
    print("load average at the start of each run:", {v: [r["loadAverageAtStart"][0] for r in by[v]] for v in order})
    print()

    def row(label, getter, unit, fmt="%.1f"):
        cells = []
        for v in order:
            values = [getter(r) for r in by[v]]
            cells.append(("%s (%s)" % (fmt % med(values), rng([fmt % x for x in values]))))
        print("%-46s %s" % (label + " [" + unit + "]", " | ".join("%-34s" % c for c in cells)))

    print("%-46s %s" % ("", " | ".join("%-34s" % v for v in order)))
    row("sections per column", lambda r: int(r["info"]["sections"]), "n", "%d")
    row("heightmap raw longs", lambda r: int(r["info"]["heightmapRawLongs"]), "n", "%d")
    row("heap per loaded chunk, 3,599 chunks", lambda r: r["loadA"]["heapPerLoadedChunk"], "B", "%d")
    row("heap per loaded chunk, 8,463 chunks", lambda r: r["loadB"]["heapPerLoadedChunk"], "B", "%d")
    row("heap per loaded chunk after restart", lambda r: r["reloadA"]["heapPerLoadedChunk"], "B", "%d")
    row("generate+light, CPU ms per chunk (8,463)", lambda r: r["loadB"]["cpuMsPerLoadedChunk"], "ms", "%.3f")
    row("generate+light, CPU ms per chunk (3,599)", lambda r: r["loadA"]["cpuMsPerLoadedChunk"], "ms", "%.3f")
    row("generate+light, wall ms per chunk (8,463)", lambda r: r["loadB"]["msPerLoadedChunk"], "ms", "%.3f")
    row("reload from disk, CPU ms per chunk (3,599)", lambda r: r["reloadA"]["cpuMsPerLoadedChunk"], "ms", "%.3f")
    row("reload from disk, wall ms per chunk (3,599)", lambda r: r["reloadA"]["msPerLoadedChunk"], "ms", "%.3f")
    row("server-thread CPU per tick, nothing loaded: mean", lambda r: int(r["ticksBaseline"]["cpuMeanMicros"]) / 1000, "ms", "%.2f")
    row("server-thread CPU per tick, resident: mean", lambda r: int(r["ticksLoaded"]["cpuMeanMicros"]) / 1000, "ms", "%.2f")
    row("server-thread CPU per tick, resident: p95", lambda r: int(r["ticksLoaded"]["cpuP95Micros"]) / 1000, "ms", "%.2f")
    row("server-thread CPU per tick, resident: p99", lambda r: int(r["ticksLoaded"]["cpuP99Micros"]) / 1000, "ms", "%.2f")
    row("wall time per tick, resident: mean (noisy host)", lambda r: int(r["ticksLoaded"]["meanMicros"]) / 1000, "ms", "%.2f")
    row("save of all resident chunks: process CPU", lambda r: int(r["saveEmpty"]["processCpuMs"]), "ms", "%d")
    row("save of all resident chunks: server-thread CPU", lambda r: int(r["saveEmpty"]["serverThreadCpuMs"]), "ms", "%d")
    row("save of all resident chunks: wall", lambda r: int(r["saveEmpty"]["ms"]), "ms", "%d")
    row("chunks stored", lambda r: r["regionEmpty"]["chunks"], "n", "%d")
    row("4 KiB sectors used", lambda r: r["regionEmpty"]["sectors"], "n", "%d")
    row("region file bytes", lambda r: r["regionEmpty"]["fileBytes"], "B", "%d")
    row("compressed bytes per stored chunk", lambda r: r["regionEmpty"]["compressedBytes"] / r["regionEmpty"]["chunks"], "B", "%.0f")
    row("NBT bytes per stored chunk", lambda r: r["regionEmpty"]["nbtBytes"] / r["regionEmpty"]["chunks"], "B", "%.0f")
    row("packet, empty column, raw", lambda r: int(r["packetEmpty"]["rawBytes"]), "B", "%d")
    row("packet, empty column, deflated", lambda r: int(r["packetEmpty"]["deflatedBytes"]), "B", "%d")
    row("packet, 2 built sections, raw", lambda r: int(r["packetBuilt"]["rawBytes"]), "B", "%d")
    row("packet, 2 built sections, deflated", lambda r: int(r["packetBuilt"]["deflatedBytes"]), "B", "%d")
    row("region file bytes added by 32 built sections",
        lambda r: r["regionBuilt"]["fileBytes"] - r["regionEmpty"]["fileBytes"], "B", "%d")
    row("compressed bytes added by 32 built sections",
        lambda r: r["regionBuilt"]["compressedBytes"] - r["regionEmpty"]["compressedBytes"], "B", "%d")
    print()

    # Per-section slope, from the medians (heap per chunk against sections).
    xs, ys = [], []
    for v in order:
        for r in by[v]:
            xs.append(int(r["info"]["sections"]))
            ys.append(r["loadB"]["heapPerLoadedChunk"])
    n = len(xs)
    mx, my = sum(xs) / n, sum(ys) / n
    slope = sum((x - mx) * (y - my) for x, y in zip(xs, ys)) / sum((x - mx) ** 2 for x in xs)
    print("heap per loaded chunk = %.0f + %.0f * sections  (least squares over every run, 8,463-chunk load)" % (
        my - slope * mx, slope))
    xs, ys = [], []
    for v in order:
        for r in by[v]:
            xs.append(int(r["info"]["sections"]))
            ys.append(int(r["ticksLoaded"]["cpuMeanMicros"]) - int(r["ticksBaseline"]["cpuMeanMicros"]))
    n = len(xs)
    mx, my = sum(xs) / n, sum(ys) / n
    slope = sum((x - mx) * (y - my) for x, y in zip(xs, ys)) / sum((x - mx) ** 2 for x in xs)
    print("server-thread CPU micros per tick added by 12,064 resident chunks = %.0f + %.0f * sections" % (my - slope * mx, slope))
    print()

    print("light and agreement after restart, every run:")
    for v in order:
        for r in by[v]:
            print("  %-12s r%d same=%s light=%s" % (v, r["rep"], r["sameAfterRestart"], r["lightBefore"]))
    print()

    names = mojmap()
    print("heap histogram, first run of each height, the classes that scale (top 14 by bytes, mojmap names):")
    for v in order:
        r = by[v][0]
        print(" ", v)
        shown = 0
        for line in r["histogramTop"]:
            m = re.match(r"\s*\d+:\s+(\d+)\s+(\d+)\s+(\S+)", line)
            if not m:
                continue
            cls = m.group(3)
            base = cls.split("$")[0]
            readable = names.get(base, base) + (("$" + cls.split("$", 1)[1]) if "$" in cls else "")
            print("    %12s instances %12s bytes  %s" % (m.group(1), m.group(2), readable))
            shown += 1
            if shown >= 14:
                break


if __name__ == "__main__":
    main()
