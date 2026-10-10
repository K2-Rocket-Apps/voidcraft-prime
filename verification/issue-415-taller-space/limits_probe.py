#!/usr/bin/env python3
"""The real limits of a dimension type in Minecraft 1.20.1, by boot, not by recollection (Issue #415).

Each case overrides voidcraft:space's dimension type with a world datapack and boots the packaged server. A type
the game accepts boots and reports its build height through the probe; one it refuses says why in the log, and
the server does not start with it. The refusal text is recorded as the game wrote it.

Usage: limits_probe.py <out.json>
"""
import json
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import h415  # noqa: E402

CASES = [
    # (label, min_y, height, logical_height)
    ("the most: min_y -2032, height 4064", -2032, 4064, None),
    ("one section more than the most: height 4080", -2032, 4080, None),
    ("min_y + height = 2032 exactly: -64 + 2096", -64, 2096, None),
    ("min_y + height = 2048, over by 16: -64 + 2112", -64, 2112, None),
    ("min_y below the floor: -2048", -2048, 2080, None),
    ("min_y -384 height 1024 (symmetric about y=128)", -384, 1024, None),
    ("height not a multiple of 16: 1000", -64, 1000, None),
    ("min_y not a multiple of 16: -60", -60, 1024, None),
    ("height 8, under the minimum of 16", -64, 8, None),
    ("logical_height above height", -64, 1024, 2048),
]


def main():
    results = []
    for index, (label, min_y, height, logical) in enumerate(CASES):
        run = h415.prepare_run("limits-%d" % index, extra_props={"max-tick-time": "-1"})
        h415.set_dimension_type(run, "world", min_y, height, logical)
        server = h415.Server(run)
        record = {"case": label, "min_y": min_y, "height": height, "logical_height": logical or height}
        try:
            server.start(timeout=120)
            info = server.probe("info", "INFO", 60)
            record["accepted"] = True
            record["info"] = info
            server.stop()
        except Exception as failure:  # the server refused to start, or never said it was ready
            record["accepted"] = False
            h415.kill_all()
            log = server.text()
            reasons = []
            for line in log.splitlines():
                tail = re.search(r"\}: ([^{}]+)$", line) if "Caught exception decoding" in line else None
                if tail:
                    reasons.append(tail.group(1))
                elif re.search(r"Caused by: java.lang.RuntimeException: Value .* outside of range", line):
                    reasons.append(line.split("RuntimeException: ", 1)[1])
            record["refusal"] = sorted(set(reasons)) or ["(no reason line found)"]
        h415.log("%s -> %s" % (label, "accepted" if record["accepted"] else "REFUSED " + str(record.get("refusal", [])[:2])))
        results.append(record)
    json.dump(results, open(sys.argv[1], "w"), indent=1)


if __name__ == "__main__":
    main()
