#!/usr/bin/env python3
"""How much heap a big block of resident void columns takes at 384 m and 2,096 m (Issue #415).

128 x 128 forced columns, with the ring the engine loads round them, are 24,335 chunks. On a 4 GB heap that fits at
384 m and, at 2,096 m, nearly fills it. The LOAD line the probe prints is recorded; if the server cannot finish the load in
the time given, that is recorded too, and the server is killed (a collector thrashing on a full heap is the result).

Usage: heap_pressure.py <out.json>
"""
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import h415  # noqa: E402

results = []
for name, (min_y, height) in (("shipped-384", (None, None)), ("up-2096", (-64, 2096)), ("up-1024", (-64, 1024))):
    run = h415.prepare_run("pressure-%s" % name, extra_props={"max-tick-time": "-1"})
    h415.set_dimension_type(run, "world", min_y, height)
    server = h415.Server(run, heap="4G").start()
    record = {"variant": name, "heap": "4G", "info": server.probe("info", "INFO")}
    try:
        record["load"] = server.probe("load 1000 1000 128", "LOAD", 360)
        record["completed"] = True
    except Exception as failure:
        record["completed"] = False
        record["note"] = "the load did not finish in 360 s: " + str(failure)[:120]
    h415.kill_all()
    h415.log("%s: %s" % (name, record.get("load") or record["note"]))
    results.append(record)
json.dump(results, open(sys.argv[1], "w"), indent=1)
