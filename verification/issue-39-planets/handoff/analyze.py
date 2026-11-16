#!/usr/bin/env python3
"""Summarise raw probe intervals; capture overhead is included, so this is not a benchmark."""
import argparse
import hashlib
import json
import math
from pathlib import Path


def events(path):
    return [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]


def distribution(values):
    ordered = sorted(values)
    if not ordered:
        return {"samples": 0}
    return {"samples": len(ordered), **{name: ordered[math.ceil(len(ordered) * p) - 1]
                                      for name, p in (("p50_ms", .5), ("p95_ms", .95),
                                                      ("p99_ms", .99), ("max_ms", 1))}}


def summarize(root):
    server = events(root / "server.jsonl")
    summary = {"scope": "instrumented preliminary handoff, not completed Issue #39 acceptance",
               "engine_calls": [e for e in server if e.get("event") == "engine_call"], "clients": {},
               "native_packets": [e for e in server if e.get("event") == "native_packet"],
               "hashes": {p.name: hashlib.sha256(p.read_bytes()).hexdigest()
                          for p in root.iterdir() if p.is_file() and p.suffix in (".jsonl", ".log")}}
    for name in ("A", "B"):
        rows = events(root / f"client-{name}.jsonl")
        client = {"lifecycle": [e for e in rows if e.get("event") == "lifecycle"],
                  "packet_refusals": [e for e in rows if e.get("event") == "packet_refused"],
                  "native_removals": [e for e in rows if e.get("event") == "native_remove"]}
        for crossing, source in (("outbound", "minecraft:overworld"), ("return", "voidcraft:space")):
            frames = [e for e in rows if e.get("event") == "frame" and e.get("crossing") == crossing]
            groups = {"all_including_handoff": [], "source_native_control": [], "preview": [],
                      "destination_native": []}

            def stage(frame):
                if frame["preview"]:
                    return "preview"
                return "source_native_control" if frame["dimension"] == source else "destination_native"

            for a, b in zip(frames, frames[1:]):
                interval = (b["nano"] - a["nano"]) / 1e6
                groups["all_including_handoff"].append(interval)
                if stage(a) == stage(b):
                    groups[stage(a)].append(interval)
            client[crossing] = {key: distribution(values) for key, values in groups.items()}
        summary["clients"][name] = client
    if (root / "image-metrics.json").exists():
        pixels = json.loads((root / "image-metrics.json").read_text())
        summary["minimum_image_coverage"] = {
            field: min(row[field] for row in pixels) for field in ("terrain_coverage", "hull_coverage")}
    if (root / "guard.json").exists():
        guard = json.loads((root / "guard.json").read_text())
        summary["guard"] = {"passed": guard["passed"], "world_files": len(guard["files"]),
                            "developer_commands": guard["developer_commands"]}
    return summary


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--evidence", type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(summarize(args.evidence), indent=2))
