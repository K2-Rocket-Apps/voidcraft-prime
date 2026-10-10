#!/usr/bin/env python3
"""Who the hot samples belong to, from the two Java Flight Recordings profile_load.py takes (Issue #415).

Reads build/h415/runs/profile-<variant>/load.jfr (not committed: several MB each) and prints, per variant and for the server
thread and the Valkyrien Skies physics thread, the top self-time frames and how many samples are in
BlockPos2ObjectOpenHashMap.find. Output: results/profile-callers.txt.
"""
import collections
import os
import re
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import h415  # noqa: E402
import profile_load as pl  # noqa: E402

classes, methods = pl.read_mappings()
for variant in ("shipped-384", "up-2096"):
    path = os.path.join(h415.RUNS, "profile-%s" % variant, "load.jfr")
    out = subprocess.run([pl.JFR, "print", "--stack-depth", "14", "--events", "jdk.ExecutionSample", path],
                         capture_output=True, text=True).stdout
    samples = out.split("jdk.ExecutionSample {")[1:]
    total = 0
    find_total = 0
    by_thread = collections.Counter()
    top = {"Server": collections.Counter(), "Physics": collections.Counter()}
    for s in samples:
        thread = re.search(r'sampledThread = "([^"]+)"', s)
        frames = re.findall(r"^\s+([\w.$<>]+\.[\w<>]+\([^)]*\))\s+line:", s, re.M)
        if not thread or not frames:
            continue
        total += 1
        name = thread.group(1)
        by_thread[re.sub(r"[-\d]+$", "", name)] += 1
        first = pl.unmap(frames[0], classes, methods)
        if "BlockPos2ObjectOpenHashMap.find" in first:
            find_total += 1
        for key in top:
            if name.startswith(key):
                top[key][first] += 1
    print("== %s: %d samples; BlockPos2ObjectOpenHashMap.find on top: %d (%.1f%%); by thread %s" % (
        variant, total, find_total, 100.0 * find_total / max(total, 1), by_thread.most_common(5)))
    for key, counter in top.items():
        print("   %s thread, top self frames: %s" % (key, counter.most_common(4)))
