#!/usr/bin/env python3
"""Where the time goes when void chunk columns are generated, lit and saved, at two heights (Issue #415).

A Java Flight Recording is taken on the packaged probe server while six rounds of 64x64 chunk columns (and the ring round
them) are brought to FULL from nothing, saved and let go. The samples are read back with `jfr print`, and each
stack is attributed by which Minecraft methods it passes through, with names mapped from intermediary back to
Mojang's so the report is readable.

Usage: profile_load.py <out.json> [variant ...]     (default: shipped-384 up-2096)
"""
import collections
import json
import os
import re
import subprocess
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import h415  # noqa: E402

VARIANTS = {"shipped-384": (None, None), "up-1024": (-64, 1024), "up-2096": (-64, 2096)}
MAPPINGS = os.path.expanduser(
    "~/.gradle/caches/fabric-loom/1.20.1/loom.mappings.1_20_1.layered+hash.2198-v2/mappings.tiny")
JFR = os.path.join(os.environ["JAVA_HOME"], "bin", "jfr")  # h415 (imported first) refuses to start without JAVA_HOME

WATCH = ["fillBiomesFromNoise", "fillFromNoise", "primeHeightmaps", "lightChunk", "propagateLightSources",
         "ThreadedLevelLightEngine", "saveAllChunks", "ChunkSerializer", "write", "read", "PalettedContainer",
         "LevelChunkSection", "ProtoChunk", "ChunkStatus", "runUpdates", "checkBlock", "setLightEnabled",
         "enableLightSources", "retainData", "getLights", "findBlockLightSources", "NbtIo", "Deflater", "Inflater",
         "isRandomlyTicking", "tickChunk"]


def read_mappings():
    classes, methods = {}, {}
    current = None
    for line in open(MAPPINGS):
        if line.startswith("c\t"):
            parts = line.rstrip("\n").split("\t")
            current = parts[2]
            classes[current.replace("/", ".")] = parts[3].replace("/", ".")
        elif line.startswith("\tm\t") and current:
            parts = line.rstrip("\n").split("\t")
            methods[(current.replace("/", "."), parts[4])] = parts[5] if len(parts) > 5 else parts[4]
    return classes, methods


def unmap(frame, classes, methods):
    match = re.match(r"([\w.$]+)\.(\w+)\(", frame.strip())
    if not match:
        return frame.strip()
    cls, method = match.group(1), match.group(2)
    base = cls.split("$")[0]
    named_class = classes.get(base, cls)
    return "%s.%s" % (named_class.rsplit(".", 1)[-1], methods.get((base, method), method))


def profile(name, results):
    min_y, height = VARIANTS[name]
    run = h415.prepare_run("profile-%s" % name, extra_props={"max-tick-time": "-1"})
    h415.set_dimension_type(run, "world", min_y, height)
    jfr_file = os.path.join(run, "load.jfr")
    server = h415.Server(run, jvm_extra=["-XX:StartFlightRecording=filename=%s,settings=profile,dumponexit=true" % jfr_file,
                                         "-XX:+UnlockDiagnosticVMOptions", "-XX:+DebugNonSafepoints"]).start()
    record = {"variant": name, "info": server.probe("info", "INFO")}
    server.probe("load 3000 3000 8", "LOAD", 600)  # warm-up
    server.probe("unload 3000 3000 8", "UNLOAD")
    time.sleep(10)
    mark = time.time()
    record["loads"] = []
    for round_ in range(6):
        origin = 1000 + 100 * round_
        record["loads"].append(server.probe("load %d %d 64" % (origin, origin), "LOAD", 900))
        record["save%d" % round_] = server.probe("save", "SAVE", 900)
        server.probe("unload %d %d 64" % (origin, origin), "UNLOAD")
        time.sleep(12)  # the unloaded chunks leave the heap before the next round
    record["windowSeconds"] = round(time.time() - mark, 1)
    server.stop()
    classes, methods = read_mappings()
    out = subprocess.run([JFR, "print", "--events", "jdk.ExecutionSample", jfr_file], capture_output=True,
                         text=True).stdout
    samples = out.split("jdk.ExecutionSample {")[1:]
    inclusive = collections.Counter()
    selfs = collections.Counter()
    by_thread = collections.Counter()
    total = 0
    for sample in samples:
        thread = re.search(r'sampledThread = "([^"]+)"', sample)
        frames = re.findall(r"^\s+([\w.$]+\.\w+\([^)]*\))\s+line:", sample, re.M)
        if not frames:
            continue
        total += 1
        by_thread[re.sub(r"[-\d]+$", "", thread.group(1)) if thread else "?"] += 1
        named = [unmap(frame, classes, methods) for frame in frames]
        selfs[named[0]] += 1
        seen = set()
        for frame in named:
            for word in WATCH:
                if word in frame and (word, frame) not in seen:
                    seen.add((word, frame))
                    inclusive[frame] += 1
    record["samples"] = total
    record["byThread"] = by_thread.most_common(12)
    record["selfTop"] = selfs.most_common(25)
    record["inclusiveWatch"] = inclusive.most_common(40)
    results.append(record)
    h415.log("%s: %d samples; top self %s" % (name, total, selfs.most_common(5)))


def main():
    destination = sys.argv[1]
    names = sys.argv[2:] or ["shipped-384", "up-2096"]
    results = {"host": h415.host_summary(), "records": []}
    for name in names:
        try:
            profile(name, results["records"])
        except Exception as failure:
            h415.kill_all()
            h415.log("FAILED %s: %r" % (name, failure))
            results["records"].append({"variant": name, "error": repr(failure)})
        json.dump(results, open(destination, "w"), indent=1)


if __name__ == "__main__":
    main()
