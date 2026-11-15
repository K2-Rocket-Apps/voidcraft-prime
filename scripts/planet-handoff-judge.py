#!/usr/bin/env python3
"""Judge Issue #39's two-client handoff evidence. Missing evidence always fails closed."""
import argparse
import hashlib
import json
import math
from pathlib import Path
from PIL import Image

CROSSINGS = (("outbound", "minecraft:overworld", "voidcraft:space"),
             ("return", "voidcraft:space", "minecraft:overworld"))
FRAME_FIELDS = ("index", "nano", "dimension", "screen", "engine_id", "hulls", "hull_pixels",
                "terrain_pixels", "world_ready", "camera_yaw", "image_hash", "input_sent", "input_ack",
                "preview", "native_hulls", "server_yaw", "hull_x", "all_native_hulls",
                "hull_blocks", "native_dimension_matches")


def colours(pixel):
    r, g, b = pixel[:3]
    return (r >= 12 and b >= 12 and r > g * 1.5 and b > g * 1.5,
            g >= 12 and g > r * 1.25 and g > b * 1.5)


def footprint_coverage(image, polygon):
    """Measure the expected terrain silhouette, allowing the magenta hull to occlude it."""
    total = matched = 0
    top = max(1, math.floor(min(p[1] for p in polygon))) | 1
    bottom = min(image.height, math.ceil(max(p[1] for p in polygon)))
    left = max(1, math.floor(min(p[0] for p in polygon))) | 1
    right = min(image.width, math.ceil(max(p[0] for p in polygon)))
    edges = [(a[1] - b[1], b[0] - a[0], b[1] * a[0] - b[0] * a[1])
             for a, b in zip(polygon, polygon[1:] + polygon[:1])]
    pixels = image.load()
    for y in range(top, bottom, 2):
        for x in range(left, right, 2):
            sides = [a * x + b * y + c for a, b, c in edges]
            if all(s >= 0 for s in sides) or all(s <= 0 for s in sides):
                total += 1
                matched += any(colours(pixels[x, y]))
    return matched / total if total else 0.0


def hull_coverage(image, bounds):
    left, top, right, bottom = bounds
    total = matched = 0
    for y in range(max(0, math.ceil(top)), min(image.height, math.floor(bottom)), 2):
        for x in range(max(0, math.ceil(left)), min(image.width, math.floor(right)), 2):
            total += 1
            matched += colours(image.getpixel((x, y)))[0]
    return matched / total if total else 0.0


def project(point, camera, width, height):
    x, y, z = [p - c for p, c in zip(point, camera[:3])]
    pitch, yaw = map(math.radians, camera[3:5])
    yaw += math.pi
    rx, rz = math.cos(yaw) * x + math.sin(yaw) * z, -math.sin(yaw) * x + math.cos(yaw) * z
    ry, rz = math.cos(pitch) * y - math.sin(pitch) * rz, math.sin(pitch) * y + math.cos(pitch) * rz
    if rz >= -0.05:
        raise ValueError("fixture behind camera")
    focal = height / (2 * math.tan(math.radians(35)))
    return width / 2 + rx * focal / -rz, height / 2 - ry * focal / -rz


def capture_metrics(image, event):
    camera = event["camera"]
    polygon = [project(p, camera, image.width, image.height)
               for p in [(-16, 86, -16), (17, 86, -16), (17, 86, 17), (-16, 86, 17)]]
    bounds = event["hull_bounds"]
    hull = [project((x, y, z), camera, image.width, image.height)
            for x in (bounds[0], bounds[3]) for y in (bounds[1], bounds[4]) for z in (bounds[2], bounds[5])]
    rectangle = (min(p[0] for p in hull), min(p[1] for p in hull),
                 max(p[0] for p in hull), max(p[1] for p in hull))
    return footprint_coverage(image, polygon), hull_coverage(image, rectangle)


def judge(server, clients):
    failures = []
    scenarios = [event for event in server if event.get("event") == "scenario"]
    if len(scenarios) != 1 or scenarios[0].get("clients") != ["A", "B"]:
        return ["missing two-client scenario"]
    identity = scenarios[0].get("engine_id")
    duplicates = [e for e in server if e.get("event") == "inject_duplicate"]
    if (len(duplicates) != 2 or {e.get("request") for e in duplicates} != {180, 320}
            or any(e.get("engine_id") != identity for e in duplicates)):
        failures.append("missing native duplicate injection")
    for event in server:
        if event.get("event") == "error":
            failures.append("server error " + str(event.get("message")))
    for crossing, source, destination in CROSSINGS:
        calls = [event for event in server if event.get("event") == "engine_call"
                 and event.get("crossing") == crossing]
        if len(calls) != 1 or calls[0].get("static") is not False or abs(calls[0].get("velocity_x", 0)) < 0.05:
            failures.append(crossing + ": engine body not moving")
        results = [event for event in server if event.get("event") == "result"
                   and event.get("crossing") == crossing]
        if len(results) != 1:
            failures.append(crossing + ": missing server result")
        else:
            result = results[0]
            if (result.get("engine_id") != identity or result.get("hulls") != 1
                    or result.get("dimension") != destination):
                failures.append(crossing + ": server ship ownership")
            if result.get("cargo") != 13 or result.get("source_cargo") != 0:
                failures.append(crossing + ": cargo ownership")
            if result.get("hull_blocks") != 50 or result.get("source_blocks") != 0:
                failures.append(crossing + ": hull block ownership")
        for name in ("A", "B"):
            if name not in clients:
                if "missing client " + name not in failures:
                    failures.append("missing client " + name)
                continue
            prefix = name + " " + crossing + ": "
            frames = [event for event in clients[name] if event.get("event") == "frame"
                      and event.get("crossing") == crossing]
            if len(frames) < 4:
                failures.append(prefix + "missing frames")
                continue
            if any(any(field not in frame for field in FRAME_FIELDS) for frame in frames):
                failures.append(prefix + "malformed frame")
                continue
            try:
                if any(frame["screen"] != "game" for frame in frames):
                    failures.append(prefix + "loading or interrupted screen")
                if any(frame["hulls"] != 1 or frame["engine_id"] != identity for frame in frames):
                    failures.append(prefix + "ship ownership count")
                if any(frame["all_native_hulls"] > 1 for frame in frames):
                    failures.append(prefix + "duplicate native hull")
                if any(not frame["preview"] and (frame["hull_blocks"] != 50
                        or frame["native_dimension_matches"] is not True) for frame in frames):
                    failures.append(prefix + "incomplete native hull")
                if any(frame["hull_pixels"] <= 0 for frame in frames):
                    failures.append(prefix + "missing hull")
                if any(frame["terrain_pixels"] <= 0 or not frame["world_ready"] for frame in frames):
                    failures.append(prefix + "missing terrain")
                if len({frame["image_hash"] for frame in frames}) < 3:
                    failures.append(prefix + "frozen image")
                if len({frame["camera_yaw"] for frame in frames}) < 3:
                    failures.append(prefix + "camera not moving")
                moving = [f["hull_x"] for f in frames if f["preview"]]
                if len(moving) < 2 or max(moving) - min(moving) < 0.05:
                    failures.append(prefix + "hull preview not moving")
                if max(frame["input_ack"] for frame in frames) <= min(frame["input_ack"] for frame in frames):
                    failures.append(prefix + "input not acknowledged")
                if not any(frame["dimension"] == destination for frame in frames):
                    failures.append(prefix + "missing destination scene")
                if not any(frame["dimension"] == destination and not frame["preview"]
                           and frame["native_hulls"] == 1 for frame in frames):
                    failures.append(prefix + "destination never became native")
                if max(frame["server_yaw"] for frame in frames) - min(frame["server_yaw"] for frame in frames) < 1:
                    failures.append(prefix + "game input did not reach server")
                if not any(frame["dimension"] == source for frame in frames):
                    failures.append(prefix + "missing source scene")
                if not any(frame["dimension"] == source and not frame["preview"]
                           and frame["native_hulls"] == 1 for frame in frames):
                    failures.append(prefix + "missing native source")
                if any(frame["dimension"] not in (source, destination) for frame in frames):
                    failures.append(prefix + "wrong dimension")
                if any(b["nano"] <= a["nano"] or b["index"] != a["index"] + 1
                       for a, b in zip(frames, frames[1:])):
                    failures.append(prefix + "missing or reordered frame")
            except (TypeError, ValueError):
                failures.append(prefix + "malformed frame")
    for name, events in clients.items():
        duplicates = [e for e in events if e.get("event") == "duplicate_remove_absent"]
        if {e.get("request") for e in duplicates} != {180, 320}:
            failures.append(name + ": missing absent-hull duplicate check")
        if any(e.get("present") is not False or e.get("active") is not True
               or e.get("current_world") is not True or e.get("scope_matches") is not True for e in duplicates):
            failures.append(name + ": unsafe native removal suppression")
        for reason in ("wrong-source", "stale-request", "wrong-epoch", "wrong-ship"):
            checks = [e for e in events if e.get("event") == "packet_refused" and e.get("reason") == reason]
            if len(checks) != 2 or {e.get("request") for e in checks} != {180, 320}:
                failures.append(name + ": missing " + reason + " packet check")
            elif any(e.get("active_before") is not True or e.get("active_after") is not True for e in checks):
                failures.append(name + ": " + reason + " changed active preview")
        for phase in ("resize", "reload", "disconnect"):
            checks = [e for e in events if e.get("event") == "lifecycle" and e.get("phase") == phase]
            if len(checks) != 1 or checks[0].get("active_before") is not True:
                failures.append(name + ": missing " + phase + " lifecycle check")
            elif phase != "resize" and checks[0].get("active_after") is not False:
                failures.append(name + ": " + phase + " retained preview")
            elif phase == "resize" and (checks[0].get("width") != 800 or checks[0].get("height") != 450
                                        or checks[0].get("active_after") is not True):
                failures.append(name + ": resize failed")
        for event in events:
            if event.get("event") == "error":
                failures.append(name + ": client error " + str(event.get("message")))
    return failures


def read_events(path):
    return [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]


def guard_failures(guard):
    files = guard.get("files", {})
    if (guard.get("passed") is not True or guard.get("developer_commands") is not False
            or not isinstance(guard.get("exit_code"), int) or guard["exit_code"] == 0
            or not isinstance(files, dict) or not files
            or any(not isinstance(v, str) or len(v) != 64 for v in files.values())):
        return ["missing or failed early boot containment"]
    return []


def log_failures(content):
    failures = []
    if "Received ship create packet for already loaded ship" in content:
        failures.append("duplicate native ship create")
    if "Removing ship id:" in content and "failed because it couldn't be found" in content:
        failures.append("native ship removal failure")
    if "Encountered an unexpected exception" in content or "PROBE FAILED" in content:
        failures.append("runtime failure")
    return failures


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--evidence", type=Path, required=True)
    args = parser.parse_args()
    root = args.evidence.resolve()
    try:
        server = read_events(root / "server.jsonl")
        clients = {name: read_events(root / f"client-{name}.jsonl") for name in ("A", "B")
                   if (root / f"client-{name}.jsonl").exists()}
        failures = judge(server, clients)
        failures.extend(guard_failures(json.loads((root / "guard.json").read_text(encoding="utf-8"))))
        if failures:
            for failure in failures:
                print("FAIL " + failure)
            return 1
        metrics = []
        for name, events in clients.items():
            for event in events:
                if event.get("event") == "frame":
                    capture = (root / str(event.get("capture", "missing"))).resolve()
                    if (not capture.is_relative_to(root) or not capture.is_file()
                            or hashlib.sha256(capture.read_bytes()).hexdigest() != event.get("image_hash")):
                        failures.append(f"{name}: missing or changed capture at frame {event.get('index')}")
                        continue
                    with Image.open(capture) as rendered:
                        terrain, hull = capture_metrics(rendered, event)
                    metrics.append({"client": name, "crossing": event["crossing"], "index": event["index"],
                                    "terrain_coverage": terrain, "hull_coverage": hull})
        for name in clients:
            for crossing, _, _ in CROSSINGS:
                selected = [m for m in metrics if m["client"] == name and m["crossing"] == crossing]
                if not selected or min(m["terrain_coverage"] for m in selected) < 0.85:
                    failures.append(f"{name} {crossing}: incomplete terrain silhouette")
                if not selected or min(m["hull_coverage"] for m in selected) < 0.3:
                    failures.append(f"{name} {crossing}: incomplete hull silhouette")
        (root / "image-metrics.json").write_text(json.dumps(metrics), encoding="utf-8")
        for path in root.glob("*.log"):
            content = path.read_text(errors="replace")
            failures.extend(path.name + ": " + failure for failure in log_failures(content))
    except (OSError, ValueError, TypeError, KeyError, IndexError) as failure:
        failures = ["unreadable evidence: " + str(failure)]
    for failure in failures:
        print("FAIL " + failure)
    if not failures:
        print("PASS both real clients: continuous rendered round trip, one hull and cargo owner")
    return int(bool(failures))


if __name__ == "__main__":
    raise SystemExit(main())
