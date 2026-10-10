#!/usr/bin/env python3
"""Judge the evidence scripts/space-realization-smoke.sh collected for Issue #38 slice 2.

Every assertion prints PASS or FAIL and the exit status is non-zero if any failed. The judge reads only what the
run wrote: the server and client logs, the screenshots, and the bytes of space-objects.dat before and after.

Usage: space-realization-judge.py REPORT_DIR CLIENT_DIR STAGES STATUS_A STATUS_B STATUS_C1 STATUS_C2
"""
import os
import re
import struct
import sys
import zlib

report_dir, client_dir, stages, status_a, status_b, status_c1, status_c2 = sys.argv[1:8]

results = []


def check(description, passed, detail=""):
    results.append((bool(passed), description, detail))
    print(("PASS " if passed else "FAIL ") + description + ((" -- " + detail) if detail else ""))


def read(name):
    try:
        return open(os.path.join(report_dir, name), encoding="utf-8", errors="replace").read()
    except OSError:
        return ""


def capture(log_text, label):
    lines, inside = [], False
    for line in log_text.splitlines():
        if "SPACE-REALIZATION-BEGIN-" + label in line:
            lines, inside = [], True
        elif "SPACE-REALIZATION-END-" + label in line:
            inside = False
        elif inside:
            lines.append(line)
    return lines


ENTRY = re.compile(r"(\S+:\S+) (\w+) (\w+) (\w+) since=(\d+) chunks=(\d+) resident=(\d+) realized=(\w+) "
                   r"modified=(\w+) job=(\S+)(?: placed=\d+)? : (.*)$")
EVENT = re.compile(r"(\d+) (\S+:\S+) ([A-Z]+)->([A-Z]+) ([A-Z_]+) (.*)$")
SUMMARY = re.compile(r"space activity: tick=(\d+) held=(\d+)/(\d+) deferred=(\d+) chunks=(\d+)/(\d+) "
                     r"records=(\d+)/(\d+) realized=(\d+) modified=(\d+) unappliedGenerations=(\d+)")
PLACER = re.compile(r"space placer: backlog=(\d+) budget=(\d+) maxPerTick=(\d+) placed=(\d+) examined=(\d+) "
                    r"renewalSets=(\d+)")
VERIFY = re.compile(r"space verify (\S+): expected=(\d+) present=(\d+) missing=(\d+) unloaded=(\d+) "
                    r"realized=(\w+) modified=(\w+)")


def activity(lines):
    parsed = {"entries": {}, "events": [], "summary": None, "placer": None}
    for line in lines:
        match = SUMMARY.search(line)
        if match:
            keys = ("tick", "held", "cap", "deferred", "chunks", "chunkCap", "records", "recordCap", "realized",
                    "modified", "unapplied")
            parsed["summary"] = dict(zip(keys, map(int, match.groups())))
            continue
        match = PLACER.search(line)
        if match:
            keys = ("backlog", "budget", "maxPerTick", "placed", "examined", "renewalSets")
            parsed["placer"] = dict(zip(keys, map(int, match.groups())))
            continue
        match = EVENT.search(line)
        if match:
            parsed["events"].append({"tick": int(match.group(1)), "key": match.group(2), "from": match.group(3),
                                     "to": match.group(4), "cause": match.group(5), "detail": match.group(6)})
            continue
        match = ENTRY.search(line)
        if match:
            parsed["entries"][match.group(1)] = {
                "class": match.group(2), "state": match.group(3), "cause": match.group(4),
                "chunks": int(match.group(6)), "resident": int(match.group(7)),
                "realized": match.group(8) == "true", "modified": match.group(9) == "true",
                "detail": match.group(11)}
    return parsed


def verify(lines):
    for line in lines:
        match = VERIFY.search(line)
        if match:
            return {"key": match.group(1), "expected": int(match.group(2)), "present": int(match.group(3)),
                    "missing": int(match.group(4)), "unloaded": int(match.group(5)),
                    "realized": match.group(6) == "true", "modified": match.group(7) == "true"}
    return None


SKY = re.compile(r"REALIZATION-WITNESS SKY (\S+) dimension=(\S+) available=(\w+) revision=(\d+) received=(\d+) "
                 r"total=(\d+) simulated=(\d+) drawn=(\d+) drawnWithoutSimulated=(\d+) drawnIfGlyphs=(\d+) "
                 r"sameDrawsWithoutSimulated=(\w+) objects=(\S+)")
BLOCKS = re.compile(r"REALIZATION-WITNESS BLOCKS (\S+) radius=(\d+) solid=(\d+) voidcraft=(\d+) chests=(\d+)")
PIXELS = re.compile(r"REALIZATION-WITNESS PIXELS (\S+) width=(\d+) height=(\d+) bright=(\d+) meanLuma=([0-9.]+) "
                    r"grid=([0-9a-f]+)")
BROKE = re.compile(r"REALIZATION-WITNESS BROKE (\S+) \((-?\d+), (-?\d+), (-?\d+)\) (\w+)")


def sessions(client_text):
    """The client log is one file for the whole run; each client start is announced by its harness line."""
    parts = re.split(r"(?m)^.*REALIZATION-WITNESS harness installed.*$", client_text)
    return parts[1:]


def last_sky(session, tag):
    found = None
    for line in session.splitlines():
        match = SKY.search(line)
        if match and match.group(1) == tag:
            objects = {}
            if match.group(12) != "-":
                for item in match.group(12).split(","):
                    key, _, lod = item.rpartition(":")
                    objects[key] = lod
            found = {"dimension": match.group(2), "received": int(match.group(5)), "simulated": int(match.group(7)),
                     "drawn": int(match.group(8)), "without": int(match.group(9)), "ifGlyphs": int(match.group(10)),
                     "same": match.group(11) == "true", "objects": objects}
    return found


def last_blocks(session, tag):
    found = None
    for line in session.splitlines():
        match = BLOCKS.search(line)
        if match and match.group(1) == tag:
            found = {"solid": int(match.group(3)), "voidcraft": int(match.group(4)), "chests": int(match.group(5))}
    return found


def pixels(session, tag):
    found = None
    for line in session.splitlines():
        match = PIXELS.search(line)
        if match and match.group(1) == tag:
            found = {"bright": int(match.group(4)), "mean": float(match.group(5)), "grid": match.group(6)}
    return found


def sha_of(name):
    text = read(name).strip()
    return text.split()[0] if text else ""


def decode_objects_file(path):
    """space-objects.dat: an 8-byte CRC-32 of the payload, then a 4-byte schema version and the body."""
    data = open(path, "rb").read()
    crc = struct.unpack(">q", data[:8])[0] & 0xFFFFFFFF
    payload = data[8:]
    if zlib.crc32(payload) & 0xFFFFFFFF != crc:
        return None
    version = struct.unpack(">i", payload[:4])[0]
    body = payload[4:]
    span, magnitude, seed, generation = struct.unpack(">qiqi", body[:24])
    result = {"version": version, "generation": generation, "records": {}}
    if version < 2:
        return result
    count = struct.unpack(">i", body[24:28])[0]
    offset = 28
    for _ in range(count):
        parts = []
        for _ in range(2):
            length = struct.unpack(">H", body[offset:offset + 2])[0]
            parts.append(body[offset + 2:offset + 2 + length].decode("ascii"))
            offset += 2 + length
        flags = body[offset]
        radius, record_seed = struct.unpack(">qq", body[offset + 1:offset + 17])
        cx, cy, cz = struct.unpack(">iii", body[offset + 17:offset + 29])
        offset += 29
        result["records"][parts[0] + ":" + parts[1]] = {"realized": bool(flags & 1), "modified": bool(flags & 2),
                                                          "radius": radius, "centre": (cx, cy, cz)}
    return result


STATION = "voidcraft:cradle_station"
ROCK = "voidcraft:first_rock"
WRECK = "voidcraft:cradle_wreck"
CAP_A = "test:cap_a"
CAP_B = "test:cap_b"

client_text = read("space-realization-client.log")
client_sessions = sessions(client_text)

if "A" in stages:
    log_a = read("space-realization-a.log")
    session_a = client_sessions[0] if client_sessions else ""
    check("stage A: the server exited cleanly", status_a == "0", "exit " + status_a)
    status_line = "\n".join(capture(log_a, "status"))
    boot = re.search(r"space content: types=(\d+) regions=(\d+) distributions=(\d+) curated=(\d+)", status_line)
    check("the default pack booted with the station, the wreck, the rock and the ion current: 4 types, 9 regions, "
          "10 distributions, 4 curated, procedural placement on",
          bool(boot) and boot.groups() == ("4", "9", "10", "4") and "procedural=on" in status_line, status_line[:140])
    check("no content refusal was logged", "Voidcraft space content refused" not in log_a)
    idle = activity(capture(log_a, "activity_boot"))
    check("with nobody in the dimension nothing is held and nothing has been built",
          bool(idle["summary"]) and idle["summary"]["held"] == 0 and idle["summary"]["records"] == 0
          and idle["placer"]["placed"] == 0, str(idle["summary"]))
    check("the client joined the server", "REALIZATION-WITNESS JOINED" in session_a)
    reports = {m.group(1): m for m in re.finditer(
        r"REALIZATION-WITNESS REPORT (\S+) pos=\(([-0-9.]+),([-0-9.]+),([-0-9.]+)\) dimension=(\S+) mode=(\S+)"
        r"(?: yaw=(-?[0-9.]+) pitch=(-?[0-9.]+))?", session_a)}
    went = reports.get("after-go")
    check("`space go` put the client in voidcraft:space at the default arrival (150000.5, 128.5, 3000.5)",
          bool(went) and went.group(5) == "voidcraft:space"
          and abs(float(went.group(2)) - 150000.5) < 0.01 and abs(float(went.group(3)) - 128.5) < 0.01
          and abs(float(went.group(4)) - 3000.5) < 0.01,
          went.group(0)[-90:] if went else "no REPORT after-go")
    check("and turned it to face the waystation: yaw about -166.2 and pitch about -0.2 (Minecraft's own convention)",
          bool(went) and went.group(7) is not None and abs(float(went.group(7)) + 166.2) < 0.5
          and abs(float(went.group(8)) + 0.2) < 0.5,
          "yaw %s pitch %s" % (went.group(7), went.group(8)) if went else "no REPORT after-go")
    before = reports.get("before-go")
    check("the client was not already there (it joined in the overworld), so the command did the moving",
          bool(before) and before.group(5) != "voidcraft:space", before.group(0)[-90:] if before else "no REPORT")

    sky_checks = []
    for name, key, klass, floor in (("station", STATION, "station", 3000), ("rock", ROCK, "asteroid", 20000),
                                    ("wreck", WRECK, "derelict", 1500)):
        held = activity(capture(log_a, "activity_" + name))
        entry = held["entries"].get(key)
        check(name + ": activated by a player in range and built: state ACTIVE, cause PLAYER_RANGE, realized",
              bool(entry) and entry["state"] == "ACTIVE" and entry["cause"] == "PLAYER_RANGE" and entry["realized"],
              str(entry))
        audit = verify(capture(log_a, "verify_" + name))
        check(name + ": the world holds every block of its blueprint (none missing, none unloaded)",
              bool(audit) and audit["expected"] >= floor and audit["present"] == audit["expected"]
              and audit["missing"] == 0 and audit["unloaded"] == 0 and audit["realized"], str(audit))
        sky = last_sky(session_a, name)
        check(name + ": the client was told SIMULATED, its scene builder draws no glyph for it, and would draw "
              "one if it were an ordinary object",
              bool(sky) and sky["dimension"] == "voidcraft:space" and sky["objects"].get(key) == "SIMULATED"
              and sky["same"] and sky["drawn"] == sky["without"] and sky["ifGlyphs"] == sky["drawn"] + sky["simulated"]
              and sky["simulated"] >= 1, str(sky))
        blocks = last_blocks(session_a, name)
        check(name + ": the blocks reached the client's own level (counted in the cube round the object)",
              bool(blocks) and blocks["solid"] >= (floor // 2), str(blocks))

    wreck_blocks = last_blocks(session_a, "wreck")
    chest_outputs = [capture(log_a, "chest%d" % i) for i in range(1, 4)]
    chest_outputs = [text for text in chest_outputs if text]
    check("the wreck has chests, and every chest holds items",
          len(chest_outputs) >= 1 and all(any("Items" in line or "id:" in line for line in text)
                                          and not any("no data" in line.lower() or "found no elements" in line.lower()
                                                      for line in text) for text in chest_outputs),
          str(len(chest_outputs)) + " chests; " + ("; ".join(" ".join(t)[:100] for t in chest_outputs[:1])))
    check("the client's level holds the wreck's chests", bool(wreck_blocks) and wreck_blocks["chests"] >= 1,
          str(wreck_blocks))

    held = activity(capture(log_a, "activity_held"))
    check("230 m from the edge the station is held by hysteresis, beyond what the client can see",
          bool(held["entries"].get(STATION)) and held["entries"][STATION]["state"] == "ACTIVE"
          and held["entries"][STATION]["cause"] == "HYSTERESIS", str(held["entries"].get(STATION)))
    loaded_there = " ".join(capture(log_a, "loaded_held"))
    check("... and its chunk is loaded there (the position is readable), which only its renewed tickets can explain",
          ("Test passed" in loaded_there or "Test failed" in loaded_there) and "not loaded" not in loaded_there,
          loaded_there[:100])
    station_held = held["entries"].get(STATION) or {}
    check("... and the server's own count agrees: every chunk of its footprint was loaded when its tickets were last "
          "renewed, with the player 230 m away",
          station_held.get("chunks", 0) > 0 and station_held.get("resident") == station_held.get("chunks"),
          str(station_held))
    ticking_there = " ".join(capture(log_a, "ticking_held"))
    check("... loaded to full status without ticking, as a ticket at level 33 does: it is not entity-ticking",
          "Test failed" in ticking_there, ticking_there[:100])

    grace = activity(capture(log_a, "activity_grace"))
    check("retreating 3 km: the station is RELEASING with cause GRACE, not gone at once",
          bool(grace["entries"].get(STATION)) and grace["entries"][STATION]["state"] == "RELEASING"
          and grace["entries"][STATION]["cause"] == "GRACE", str(grace["entries"].get(STATION)))
    try:
        released = int(read("space-realization.released-at").strip())
        gone = int(read("space-realization.gone-at").strip())
    except ValueError:
        released = gone = 0
    check("the grace is about ten seconds: the station was gone after at least 6 and at most 40",
          6 <= gone - released <= 40, str(gone - released) + " s")
    check("its chunk is no longer loaded a few seconds later: the tickets lapsed",
          "lapsed=1" in read("space-realization.lapse"), read("space-realization.lapse").strip())
    sky = last_sky(session_a, "retreat")
    check("far away the glyph is back: the client is told the station at its ordinary level, not SIMULATED",
          bool(sky) and STATION in sky["objects"] and sky["objects"][STATION] != "SIMULATED", str(sky))

    protected = activity(capture(log_a, "activity_cap_protected"))
    check("at a cap of one, the object the player is at stays ACTIVE while the second demand is deferred "
          "with CAP_DEFERRED",
          bool(protected["entries"].get(CAP_A)) and protected["entries"][CAP_A]["state"] == "ACTIVE"
          and bool(protected["entries"].get(CAP_B)) and protected["entries"][CAP_B]["state"] == "DEFERRED"
          and protected["entries"][CAP_B]["cause"] == "CAP_DEFERRED", str(protected["entries"]))
    warnings = len(re.findall(r"Voidcraft space deferred test:cap_b: CAP_DEFERRED", log_a))
    check("... and that deferral was warned about exactly once, however long it lasted", warnings == 1,
          str(warnings) + " warnings")
    evicted = activity(capture(log_a, "activity_cap_evicted"))
    check("when the player is at the second and the first is held by hysteresis alone, the first is evicted "
          "with CAP_EVICTED and the second is ACTIVE",
          CAP_A not in evicted["entries"] and bool(evicted["entries"].get(CAP_B))
          and evicted["entries"][CAP_B]["state"] == "ACTIVE"
          and any(event["key"] == CAP_A and event["cause"] == "CAP_EVICTED" and event["to"] == "DISTANT"
                  for event in evicted["events"]), str(evicted["entries"]))
    check("... and the eviction is in the log with its cause",
          bool(re.search(r"Voidcraft space evicted test:cap_a: CAP_EVICTED", log_a)))

    waiting = activity(capture(log_a, "activity_occupied"))
    check("a player standing inside the second object is not built into: it is ACTIVATING with OCCUPIED, not realized",
          bool(waiting["entries"].get(CAP_B)) and waiting["entries"][CAP_B]["state"] == "ACTIVATING"
          and waiting["entries"][CAP_B]["cause"] == "OCCUPIED" and not waiting["entries"][CAP_B]["realized"],
          str(waiting["entries"].get(CAP_B)))
    check("... the cell the player stands in is still air, in the middle of a rock that is otherwise built",
          any("Test passed" in line for line in capture(log_a, "air_at_player")),
          " ".join(capture(log_a, "air_at_player"))[:100])
    waits = len(re.findall(r"Voidcraft space test:cap_b waits:", log_a))
    check("... and the wait was logged exactly once", waits == 1, str(waits) + " lines")

    modified = activity(capture(log_a, "activity_modified"))
    broke = [BROKE.search(line) for line in session_a.splitlines() if BROKE.search(line)]
    check("a block a real client broke in the rock marks it modified",
          bool(broke) and broke[-1].group(5) == "true" and bool(modified["entries"].get(ROCK))
          and modified["entries"][ROCK]["modified"] and modified["summary"]["modified"] == 1,
          str(broke[-1].group(0) if broke else None) + " " + str(modified["entries"].get(ROCK)))

    end = activity(capture(log_a, "activity_end"))
    placer = end["placer"] or {}
    check("the placer never wrote more than its budget in one tick, and did write a full tick's worth",
          placer.get("budget") == 2048 and 0 < placer.get("maxPerTick", 0) <= placer["budget"]
          and placer["maxPerTick"] == placer["budget"], str(placer))

    after_a = os.path.join(report_dir, "space-realization.after-a.dat")
    persisted = decode_objects_file(after_a) if os.path.isfile(after_a) else None
    records = (persisted or {}).get("records", {})
    check("after the server stopped, space-objects.dat is schema 3 (slice 3's, which appends discoveries and bindings "
          "after the object state this reads) with a record for every object built",
          bool(persisted) and persisted["version"] == 3 and bool(end["summary"])
          and len(records) == end["summary"]["records"] and len(records) >= 5, str(persisted and persisted["version"])
          + " " + str(len(records)))
    check("... the station and wreck are realized and untouched, the rock is realized and modified",
          STATION in records and records[STATION]["realized"] and not records[STATION]["modified"]
          and WRECK in records and records[WRECK]["realized"] and not records[WRECK]["modified"]
          and ROCK in records and records[ROCK]["realized"] and records[ROCK]["modified"],
          str({k: records.get(k) for k in (STATION, WRECK, ROCK)}))
    for tag in ("station-near", "station-close", "station-above", "rock-near", "wreck-near"):
        path = os.path.join(client_dir, "screenshots", tag + ".png")
        check("the " + tag + " screenshot was saved", os.path.isfile(path) and os.path.getsize(path) > 5000, path)
    shots = [pixels(session_a, tag) for tag in ("station-near", "rock-near", "wreck-near", "station-above")]
    check("the framebuffers are not blank: stars and the built object were drawn, and the four differ",
          all(shots) and all(s["bright"] >= 150 for s in shots) and len({s["grid"] for s in shots}) == 4,
          str([s and s["bright"] for s in shots]))
    check("no render-thread exception on the client", 'Exception in thread "Render thread"' not in client_text)
    check("the sky renderer never logged a failure", "The space sky failed to draw" not in session_a)
    check("no Voidcraft class failed to load on the client",
          not re.search(r"dev[./]voidcraft.*(NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError)",
                        client_text))
    check("no tick or realization failure was logged by the server",
          "could not realize its objects" not in log_a and "could not snapshot" not in log_a
          and "space-objects.dat did not save" not in log_a)

if "B" in stages:
    log_b = read("space-realization-b.log")
    log_a = read("space-realization-a.log")
    session_b = client_sessions[1] if len(client_sessions) > 1 else ""
    end_a = activity(capture(log_a, "activity_end"))
    check("stage B: the restarted server exited cleanly", status_b == "0", "exit " + status_b)
    boot_b = activity(capture(log_b, "activity_boot"))
    check("after the restart the records are exactly the ones the first run ended with, none held",
          bool(boot_b["summary"]) and bool(end_a["summary"]) and boot_b["summary"]["records"] ==
          end_a["summary"]["records"] and boot_b["summary"]["realized"] == end_a["summary"]["realized"]
          and boot_b["summary"]["modified"] == end_a["summary"]["modified"] and boot_b["summary"]["held"] == 0,
          str(boot_b["summary"]) + " | " + str(end_a["summary"]))
    for name, key in (("station", STATION), ("wreck", WRECK)):
        now = activity(capture(log_b, "activity_" + name))
        audit_b = verify(capture(log_b, "verify_" + name))
        audit_a = verify(capture(log_a, "verify_" + name))
        restored = [e for e in now["events"] if e["key"] == key and e["cause"] == "RESTORED_FROM_SAVE"
                    and e["to"] == "ACTIVATING"]
        check(name + ": after the restart it was verified, not built again (RESTORED_FROM_SAVE), and holds exactly "
              "the blocks it did",
              bool(restored) and bool(audit_a) and bool(audit_b) and audit_b["expected"] == audit_a["expected"]
              and audit_b["present"] == audit_a["present"] and audit_b["missing"] == 0, str(audit_b))
    now = activity(capture(log_b, "activity_rock"))
    audit_b = verify(capture(log_b, "verify_rock"))
    audit_a = verify(capture(log_a, "verify_rock"))
    checking = [e for e in now["events"] if e["key"] == ROCK and e["cause"] == "RESTORED_FROM_SAVE"
                and e["to"] == "ACTIVATING" and "touched" in e["detail"]]
    checked = [e for e in now["events"] if e["key"] == ROCK and e["from"] == "ACTIVATING" and e["to"] == "ACTIVE"
               and "only chunks a crash lost were refilled" in e["detail"]]
    check("the rock the client broke a block of is checked for chunks a crash lost, not verified: nothing is "
          "refilled, and the one block is still missing",
          bool(checking) and bool(checked) and bool(audit_a) and bool(audit_b)
          and audit_b["expected"] == audit_a["expected"] and audit_b["missing"] == 1 and audit_b["modified"],
          str(audit_b))
    end_b = activity(capture(log_b, "activity_end"))
    check("the restart wrote no block at all, and no record was added",
          bool(end_b["placer"]) and end_b["placer"]["placed"] == 0 and end_b["placer"]["maxPerTick"] == 0
          and end_b["summary"]["records"] == end_a["summary"]["records"], str(end_b["placer"]))
    inside = activity(capture(log_b, "activity_inside"))
    inside_entry = inside["entries"].get(STATION)
    check("a player standing in the station's ring while it is verified does not hold the check: ACTIVE, realized, no "
          "OCCUPIED",
          bool(inside_entry) and inside_entry["state"] == "ACTIVE" and inside_entry["realized"]
          and not any(event["cause"] == "OCCUPIED" for event in inside["events"]), str(inside_entry))
    sky_inside = last_sky(session_b, "inside")
    check("... and the client, with that player in the ring, is told SIMULATED for the station",
          bool(sky_inside) and sky_inside["objects"].get(STATION) == "SIMULATED", str(sky_inside))
    sky = last_sky(session_b, "station")
    check("the client is told SIMULATED for the station again after the restart",
          bool(sky) and sky["objects"].get(STATION) == "SIMULATED" and sky["same"], str(sky))
    check("space-objects.dat is byte for byte what it was after a restart that changed nothing",
          sha_of("space-realization.b-before.sha") != "" and
          sha_of("space-realization.b-before.sha") == sha_of("space-realization.b-after.sha"),
          sha_of("space-realization.b-before.sha")[:16] + " | " + sha_of("space-realization.b-after.sha")[:16])
    path = os.path.join(client_dir, "screenshots", "station-restart.png")
    check("the station-restart screenshot was saved", os.path.isfile(path) and os.path.getsize(path) > 5000, path)
    check("the restarted client's sky renderer never logged a failure",
          "The space sky failed to draw" not in session_b and bool(session_b))

if "C" in stages:
    for tag, status, name in (("c1", status_c1, "a corrupt"), ("c2", status_c2, "a newer-schema")):
        log = read("space-realization-%s.log" % tag)
        check("stage C: the server with " + name + " file exited cleanly", status == "0", "exit " + status)
        status_text = "\n".join(capture(log, "status"))
        check(name + " space-objects.dat: procedural placement is OFF and the log says the file was left in place",
              "procedural=OFF" in status_text and re.search(r"could not be used \(.*\) and was left in place", log) is not None,
              status_text[:140])
        near = "\n".join(capture(log, "near"))
        check(name + " file: the curated rock is still there and no procedural object is",
              "voidcraft:first_rock" in near and not re.search(r"/g\d+/", near), near[:120])
        before, after = sha_of("space-realization.%s-before.sha" % tag), sha_of("space-realization.%s-after.sha" % tag)
        check(name + " file: it is byte for byte as it was after the run, never overwritten",
              before != "" and before == after, before[:16] + " | " + after[:16])
        check(name + " file: nothing in the log says it was written", "pinned this world" not in log)

failed = [r for r in results if not r[0]]
with open(os.path.join(report_dir, "space-realization-judgement.txt"), "w", encoding="utf-8") as out:
    for passed, description, detail in results:
        out.write(("PASS " if passed else "FAIL ") + description + ((" -- " + detail) if detail else "") + "\n")
    out.write(("PASS" if not failed else "FAIL") + ": " + str(len(results) - len(failed)) + " of " + str(len(results))
              + " assertions\n")
print(("PASS" if not failed else "FAIL") + ": " + str(len(results) - len(failed)) + " of " + str(len(results))
      + " assertions")
sys.exit(1 if failed else 0)
