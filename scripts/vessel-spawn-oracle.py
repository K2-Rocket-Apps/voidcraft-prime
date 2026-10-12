"""Judges the evidence scripts/vessel-spawn-smoke.sh collected (Issue #414, ADR-0111).

Prints PASS or FAIL for each assertion with the evidence behind it, and exits non-zero when any fails. It reads only
what the run wrote: the server logs, the copies of the ledger file taken after each boot, the client log and the
summary file. A phase that was not asked for is not judged.
"""
import os
import re
import struct
import sys

report_dir, summary_path, client_log_path, client_dir, phases, site_x, site_y, site_z = sys.argv[1:9]
phases = phases.split()
site_x, site_y, site_z = int(site_x), int(site_y), int(site_z)

results = []


def check(label, ok, detail=""):
    results.append(bool(ok))
    print(("PASS " if ok else "FAIL ") + label + ((" -- " + str(detail)[:300]) if detail != "" else ""))


def read(path):
    try:
        return open(path, encoding="utf-8", errors="replace").read()
    except OSError:
        return ""


def log(name):
    return read(os.path.join(report_dir, "vessel-spawn-smoke-%s.log" % name))


def block(text, label):
    match = re.search(r"VESSEL-BEGIN-" + re.escape(label) + r"(.*?)VESSEL-END-" + re.escape(label), text, re.S)
    return match.group(1) if match else ""


def lines_with(text, pattern):
    return [line for line in text.splitlines() if re.search(pattern, line)]


def last_poll(text):
    polls = re.findall(r"VESSEL-BEGIN-(poll\d+)", text)
    return block(text, polls[-1]) if polls else ""


def ledger(name):
    """The records of a copy of space-vessels.dat: (key, revision, state), or None when there is no such file."""
    path = os.path.join(report_dir, "vessel-ledger-%s.dat" % name)
    if not os.path.exists(path):
        return None
    data = open(path, "rb").read()
    count = struct.unpack(">i", data[12:16])[0]
    offset = 16
    records = []
    for _ in range(count):
        n = struct.unpack(">H", data[offset:offset + 2])[0]
        namespace = data[offset + 2:offset + 2 + n].decode()
        offset += 2 + n
        n = struct.unpack(">H", data[offset:offset + 2])[0]
        path_text = data[offset + 2:offset + 2 + n].decode()
        offset += 2 + n
        revision = struct.unpack(">i", data[offset:offset + 4])[0]
        state = ["SPAWNING", "STANDING", "REMOVED"][data[offset + 4]]
        offset += 4 + 1 + 8 + 8
        records.append((namespace + ":" + path_text, revision, state))
    return records


summary = read(summary_path)


def summary_value(name):
    values = re.findall(r"^" + re.escape(name) + r"=(.*)$", summary, re.M)
    return values[-1] if values else ""


def vessel_line(text, key):
    for line in text.splitlines():
        if re.search(re.escape(key) + r" r1 ", line):
            return line
    return ""


def ship_of(line):
    match = re.search(r"ship#(\d+)", line)
    return match.group(1) if match else None


def blocks_of(line):
    match = re.search(r"(\d+) blocks now", line)
    return int(match.group(1)) if match else None


SKIFF = "voidcraft:cradle_skiff"
SECOND = "voidcraft:cradle_skiff_b"

# --- 1 baseline --------------------------------------------------------------------------------------------------------
if "1" in phases:
    print("-- 1 baseline")
    text = log("baseline")
    check("baseline: the server booted and stopped cleanly", summary_value("EXIT_baseline") == "0",
          summary_value("EXIT_baseline"))
    check("baseline: `space vessels status` reports no vessel declared with a spawn",
          "0 declared with a spawn" in block(text, "status"), block(text, "status")[:200])
    near = block(text, "near")
    # "<key> <class> <distance> m <angular radius> rad": the object's radius is about distance times its angular radius.
    edges = [float(m.group(1)) * (1.0 - float(m.group(2)))
             for m in re.finditer(r" ([0-9]+(?:\.[0-9]+)?) m ([0-9]+(?:\.[0-9]+)?) rad", near)]
    counted = re.search(r"(\d+) object\(s\) within", near)
    check("baseline: `space objects near` answered, and no object the content places has its surface within 40 m of "
          "the site, so the spawn (a hull of 14 m and a margin of 8) is not refused by a rock",
          counted is not None and len(edges) == int(counted.group(1)) and all(edge > 40.0 for edge in edges),
          near[:300])

# --- 2 build ------------------------------------------------------------------------------------------------------------
build_ship = None
if "2" in phases:
    print("-- 2 build")
    text = log("build")
    check("build: the server booted and stopped cleanly", summary_value("EXIT_build") == "0", summary_value("EXIT_build"))
    spawning = lines_with(text, r"vessel voidcraft:cradle_skiff r1 SPAWNING")
    standing = lines_with(text, r"vessel voidcraft:cradle_skiff r1 STANDING ship#\d+")
    check("build: the log says SPAWNING and then STANDING with a ship number",
          len(spawning) == 1 and len(standing) == 1 and text.index(spawning[0]) < text.index(standing[0]),
          (spawning, standing))
    status = vessel_line(block(text, "status"), SKIFF)
    build_ship = ship_of(status)
    check("build: `space vessels status` shows STANDING with that ship number", "STANDING" in status and build_ship,
          status)
    match = re.search(r"at \(([-0-9.]+), ([-0-9.]+), ([-0-9.]+)\)", status)
    near_site = bool(match) and abs(float(match.group(1)) - site_x) <= 10 and abs(float(match.group(2)) - site_y) <= 10 \
        and abs(float(match.group(3)) - site_z) <= 10
    check("build: the ship stands within 10 m of the declared place", near_site, status)
    check("build: it holds the template's 299 blocks and the plate's 49", blocks_of(status) == 348, status)
    ships = block(text, "ships")
    check("build: it is the only ship, and `ship list` names it", len(re.findall(r"ship#\d+@", ships)) == 1
          and ("ship#" + str(build_ship)) in ships, ships[:200])
    records = ledger("build")
    check("build: the ledger file exists and holds one record, STANDING",
          records == [("voidcraft:cradle_skiff", 1, "STANDING")], records)

# --- 3 restart ----------------------------------------------------------------------------------------------------------
if "3" in phases:
    print("-- 3 graceful restart")
    text = log("restart")
    check("restart: the server booted and stopped cleanly", summary_value("EXIT_restart") == "0",
          summary_value("EXIT_restart"))
    status = vessel_line(block(text, "status"), SKIFF)
    check("restart: the same ship number, STANDING", build_ship is not None and ship_of(status) == build_ship
          and "STANDING" in status, status)
    check("restart: nothing was built: no SPAWNING and no STANDING line in this boot",
          not lines_with(text, r"vessel voidcraft:cradle_skiff r1 (SPAWNING|STANDING)"),
          lines_with(text, r"vessel voidcraft:cradle_skiff r1 (SPAWNING|STANDING)"))
    ships = block(text, "ships")
    check("restart: exactly one ship exists", len(re.findall(r"ship#\d+@", ships)) == 1, ships[:200])
    check("restart: the ledger file is byte for byte what the build left",
          summary_value("LEDGER_AFTER_BUILD") != "" and summary_value("LEDGER_AFTER_BUILD")
          == summary_value("LEDGER_AFTER_RESTART"), (summary_value("LEDGER_AFTER_BUILD"),
                                                       summary_value("LEDGER_AFTER_RESTART")))

# --- 4, 5 a modified vessel keeps its modification -----------------------------------------------------------------------
hit_blocks = None
if "4" in phases:
    print("-- 4 a hit takes blocks out")
    text = log("modify")
    before = blocks_of(vessel_line(block(text, "before"), SKIFF))
    after_line = vessel_line(block(text, "after"), SKIFF)
    hit_blocks = blocks_of(after_line)
    check("modify: the hull held 348 blocks before the hit and fewer after it",
          before == 348 and hit_blocks is not None and hit_blocks < 348, (before, hit_blocks))
if "5" in phases:
    print("-- 5 restart after the hit")
    text = log("restart-modified")
    status = vessel_line(block(text, "status"), SKIFF)
    check("restart-modified: the hull has exactly the blocks it had after the hit; nothing was rebuilt",
          hit_blocks is not None and blocks_of(status) == hit_blocks, (blocks_of(status), hit_blocks))
    check("restart-modified: no SPAWNING and no STANDING line in this boot",
          not lines_with(text, r"vessel voidcraft:cradle_skiff r1 (SPAWNING|STANDING)"))
    check("restart-modified: the same ship number", build_ship is not None and ship_of(status) == build_ship, status)

# --- 6, 7, 8 a kill in the middle of a spawn ------------------------------------------------------------------------------
second_ship = None
if "6" in phases:
    print("-- 6 a kill the moment the second vessel's intent is written")
    text = log("kill")
    check("kill: the second vessel reached SPAWNING and the process was killed after it (a kill was made, and the "
          "server did not exit by itself)",
          lines_with(text, r"vessel voidcraft:cradle_skiff_b r1 SPAWNING") and "KILLED_kill=" in summary
          and "KILL_TIMEOUT_kill" not in summary and summary_value("EXIT_kill") not in ("", "0"),
          (lines_with(text, r"cradle_skiff_b"), summary_value("EXIT_kill")))
    check("kill: it never said STANDING for the second vessel",
          not lines_with(text, r"vessel voidcraft:cradle_skiff_b r1 STANDING"))
if "7" in phases:
    print("-- 7 recovery")
    text = log("recover")
    status_text = block(text, "status")
    second = vessel_line(status_text, SECOND)
    second_ship = ship_of(second)
    check("recover: the second vessel stands, exactly once", "STANDING" in second and second_ship, second)
    check("recover: the log says what recovery did: it adopted the unfinished ship, or built the vessel again",
          bool(lines_with(text, r"adopting ship#")) or len(lines_with(text, r"test ship assembled")) >= 1,
          (lines_with(text, r"adopting ship#")[:1], lines_with(text, r"test ship assembled")[:1]))
    check("recover: this boot ended by a second hard stop, after STANDING and before anything saved the identity "
          "mapping: the process was killed (not stopped) and no save-all was sent",
          "KILLED_recover=" in summary and "KILL_TIMEOUT_recover" not in summary
          and summary_value("EXIT_recover") not in ("", "0")
          and not lines_with(text, r"Saved the game"),
          (summary_value("EXIT_recover"), lines_with(text, r"Saved the game")[:2]))
    ships = block(text, "ships")
    check("recover: exactly two ships exist: one per vessel, never a duplicate",
          len(re.findall(r"ship#\d+@", ships)) == 2, ships[:300])
    first = vessel_line(status_text, SKIFF)
    check("recover: the first vessel is untouched: the same ship number and the hit's block count",
          build_ship is not None and ship_of(first) == build_ship and (hit_blocks is None
                                                                       or blocks_of(first) == hit_blocks), first)
    records = ledger("recover") or []
    check("recover: the ledger says STANDING for both",
          sorted(records) == [("voidcraft:cradle_skiff", 1, "STANDING"), ("voidcraft:cradle_skiff_b", 1, "STANDING")],
          records)
if "8" in phases:
    print("-- 8 keys after a hard stop")
    text = log("after-second-kill")
    status_text = block(text, "status")
    check("keys: both vessels have the ship numbers they had before the second kill",
          build_ship is not None and second_ship is not None
          and ship_of(vessel_line(status_text, SKIFF)) == build_ship
          and ship_of(vessel_line(status_text, SECOND)) == second_ship,
          (vessel_line(status_text, SKIFF), vessel_line(status_text, SECOND)))
    check("keys: nothing was built in this boot", not lines_with(text, r"vessel voidcraft:\w+ r1 (SPAWNING|STANDING)"),
          lines_with(text, r"vessel voidcraft:\w+ r1 (SPAWNING|STANDING)"))

# --- 9 malformed entries -------------------------------------------------------------------------------------------------
if "9" in phases:
    print("-- 9 malformed entries")
    text = log("malformed")
    check("malformed: the server booted and stopped cleanly", summary_value("EXIT_malformed") == "0",
          summary_value("EXIT_malformed"))
    reload_text = block(text, "reload") + "\n" + text
    for name in ("no_such", "ghost_block", "in_the_slab", "on_top"):
        check("malformed: %s is refused by name" % name,
              bool(re.search(r"(refused|dropped).*voidcraft:%s|voidcraft:%s.*(refused|dropped|cannot be used)"
                             % (name, name), reload_text)), lines_with(reload_text, name)[:2])
    check("malformed: the template file with a duplicate key is refused by name",
          bool(re.search(r"dup_hull.*(appears twice|refused)|(appears twice).*dup_hull", reload_text, re.S)),
          lines_with(reload_text, "dup_hull")[:2])
    before = block(text, "before")
    after = block(text, "after")
    check("malformed: the good vessels are untouched by the reload: the same ship numbers and block counts",
          ship_of(vessel_line(after, SKIFF)) == build_ship and blocks_of(vessel_line(after, SKIFF)) == hit_blocks
          and ship_of(vessel_line(after, SECOND)) == second_ship,
          (vessel_line(before, SKIFF), vessel_line(after, SKIFF)))
    check("malformed: nothing new was built", not lines_with(text, r"vessel voidcraft:\w+ r1 (SPAWNING|STANDING)"))

# --- 10 a real client ----------------------------------------------------------------------------------------------------
if "10" in phases:
    print("-- 10 a real client")
    text = log("client")
    client = read(client_log_path)

    def bright(tag):
        match = re.search(r"CONTENT-WITNESS PIXELS " + re.escape(tag) + r" .*?bright=(\d+)", client)
        return int(match.group(1)) if match else None

    with_1, with_2 = bright("with-1"), bright("with-2")
    without_1, without_2 = bright("without-1"), bright("without-2")
    check("client: the framebuffer was measured four times", None not in (with_1, with_2, without_1, without_2),
          (with_1, with_2, without_1, without_2))
    if None not in (with_1, with_2, without_1, without_2):
        noise = max(abs(with_1 - with_2), abs(without_1 - without_2))
        gap = abs((with_1 + with_2) / 2 - (without_1 + without_2) / 2)
        # The hull is 40 m off the stern, looking at its centre, with the Sun directly behind it: the hull is dark and
        # hides the Sun's bright disc, so the framebuffer holds FEWER lit pixels with the hull than without it. What
        # the check needs is that the hull changes the picture by far more than two frames of one view differ.
        check("client: the hull changes the framebuffer by thousands of lit pixels (it stands in front of the Sun), "
              "and far more than the noise between two frames of the same view",
              gap > 1000 and gap > 20 * max(noise, 1),
              "with %s,%s without %s,%s noise %s" % (with_1, with_2, without_1, without_2, noise))
    occupied = block(text, "occupied")
    check("client: with the player aboard the despawn is refused by name", "VESSEL_OCCUPIED" in occupied, occupied[:200])
    despawn = block(text, "despawn")
    check("client: after he left, the despawn succeeded and says REMOVED", "REMOVED" in despawn, despawn[:200])
    records = ledger("client") or []
    check("client: the ledger says REMOVED for the first vessel",
          ("voidcraft:cradle_skiff", 1, "REMOVED") in records, records)
    after_status = block(log("after-despawn"), "status")
    check("restart after the despawn: nothing is built, and the vessel reads REMOVED",
          "REMOVED" in vessel_line(after_status, SKIFF) and not lines_with(
              log("after-despawn"), r"vessel voidcraft:cradle_skiff r1 (SPAWNING|STANDING)"),
          vessel_line(after_status, SKIFF))
    shots = sorted(os.listdir(os.path.join(client_dir, "screenshots"))) if os.path.isdir(
        os.path.join(client_dir, "screenshots")) else []
    check("client: the screenshots were kept", any("with-hull" in s for s in shots)
          and any("without-hull" in s for s in shots), shots)

failed = results.count(False)
print("%d assertions, %d passed, %d failed" % (len(results), results.count(True), failed))
sys.exit(1 if failed else 0)
