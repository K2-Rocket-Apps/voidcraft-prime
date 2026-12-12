#!/usr/bin/env python3
"""Judge an Xvfb client log from the D5 and C9 cases with COLLISION_AUDIO_PROBE=1."""
import pathlib
import re
import sys


def judge(text):
    def require(pattern):
        match = re.search(pattern, text)
        if not match:
            raise SystemExit("missing collision evidence: " + pattern)
        return match

    require(r"Sound engine started")
    require(r"collision audio CRUSH .*episode=ce-(?!9223372036854775807).*cues=\[COLLISION_(IMPACT|CRUSH)")
    require(r"collision audio CONTACT_CUE .*cues=\[COLLISION_BUMP")
    require(r"collision audio SHIELD_CONTACT .*cues=\[COLLISION_SHIELD_CRACKLE")
    require(r"collision audio GEAR_FAILURE .*cues=\[COLLISION_GEAR_FAILURE")
    require(r"collision audio CRUSH SEVERE .*cues=\[COLLISION_IMPACT_SEVERE")
    loop = require(r"collision scrape \w+ (ship=\d+ episode=ce-\d+-\d+) touch=STARTED")[1]
    require(r"collision scrape end " + re.escape(loop) + r" cause=IDLE played=20 ticks")
    jolt = require(r"collision jolt felt=([\d.]+) tier=\d+ amplitude=([\d.]+) share=1.00")
    if abs(min(4, float(jolt[1])*0.12) - float(jolt[2])) > 0.002:
        raise SystemExit("jolt did not follow post-damper motion")
    counters = r" .*played=(\d+) sounded=(\d+) clustered=(\d+) dropped=(\d+)"
    start = require("collision probe begin" + counters)
    end = require("collision probe burst" + counters)
    plays, sounded, clustered, dropped = [int(end[i])-int(start[i]) for i in range(1, 5)]
    if (sounded, clustered, dropped) != (4, 0, 96) or not 4 <= plays <= 7:
        raise SystemExit(f"unexpected burst: {plays=} {sounded=} {clustered=} {dropped=}")
    cost = require(r"collision probe windowNs=(\d+) soundThreadCpuNs=(\d+)")
    print(f"PASS: 100 events, {sounded} clusters, {plays} one-shots, {dropped} dropped. "
          f"Sound thread {int(cost[2])/1e6:.3f} ms CPU in {int(cost[1])/1e6:.1f} ms.")


if __name__ == "__main__":
    judge(pathlib.Path(sys.argv[1]).read_text(errors="replace"))
