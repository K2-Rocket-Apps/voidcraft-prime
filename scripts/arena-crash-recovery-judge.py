#!/usr/bin/env python3
"""Judges scripts/arena-crash-recovery-smoke.sh's three boots (Issue #315, ADR-0124) with one PASS/FAIL line each.

Usage: arena-crash-recovery-judge.py <report_dir> <summary_file> <phases>
Exit:  0 only when every check of every phase run holds.
"""

import os
import re
import sys

report_dir, summary_path, phases = sys.argv[1], sys.argv[2], sys.argv[3].split(",")
summary = open(summary_path, encoding="utf-8", errors="replace").read()
results = []


def check(name, ok, detail=""):
    results.append(bool(ok))
    print(("PASS " if ok else "FAIL ") + name + (": " + detail if detail else ""))


def note(line):
    print("NOTE " + line)


def recorded(key):
    found = re.findall(rf"^{re.escape(key)}=(.*)$", summary, re.M)
    return found[-1] if found else ""


def read(name):
    path = os.path.join(report_dir, f"arena-crash-recovery-{name}.log")
    return open(path, encoding="utf-8", errors="replace").read() if os.path.exists(path) else ""


def answer(log, label):
    m = re.search(rf"ARENA-BEGIN-{re.escape(label)}(.*?)ARENA-END-{re.escape(label)}", log, re.S)
    return m.group(1) if m else ""


def no_forced(text):
    return "No force loaded chunks were found" in text


# ------------------------------------------------------------------------------------------------------------- crash
if "crash" in phases:
    log = read("crash")
    check("crash: the arena was checked and ready", "match arena ready: voidcraft:space" in log)
    check("crash: match 1 went LIVE", "match 1: COUNTDOWN -> LIVE" in log)
    built = sorted(set(re.findall(r"\[FLEET BATTLE[^\]]*\] (Endeavour [AB]1) built", log)))
    check("crash: both Endeavours were built", built == ["Endeavour A1", "Endeavour B1"], ", ".join(built))
    turned = re.search(r"Endeavour B1 faces NORTH, ([0-9.]+) degrees off", log)
    check("crash: side B was turned bow north within 5 degrees by /vs teleport",
          turned is not None and float(turned.group(1)) <= 5.0, turned.group(0) if turned else "no turn note")
    faced = re.search(r"Endeavour A1 faces SOUTH, ([0-9.]+) degrees off", log)
    check("crash: side A faces south within 5 degrees", faced is not None and float(faced.group(1)) <= 5.0,
          faced.group(0) if faced else "no note")
    check("crash: no pad was laid", "endeavour-pad" not in log)
    check("crash: two tagged stand-ins stood before the kill",
          re.search(r"Test passed, count: 2", answer(log, "crew")) is not None, answer(log, "crew").strip()[-80:])
    forced_before = answer(log, "forced")
    m = re.search(r"(\d+) force loaded chunks were found", forced_before)
    check("crash: the match held chunks forced in voidcraft:space before the kill", m is not None,
          m.group(0) if m else forced_before.strip()[-120:])
    check("crash: the server was killed with kill -KILL mid-match", recorded("KILLED_crash") == "1")
    check("crash: the reset never ran", "match 1: LIVE -> ENDED" not in log and "RESETTING" not in log)

# ----------------------------------------------------------------------------------------------------------- recover
if "recover" in phases:
    log = read("recover")
    sweep = re.search(r"match crash sweep: ((?:match \d+ was left|nothing was left)[^\n]*)", log)
    line = sweep.group(1) if sweep else ""
    first_match = log.find("IDLE -> STAGING")
    check("recover: the crash sweep ran before any match",
          sweep is not None and (first_match < 0 or sweep.start() < first_match), line)
    check("recover: the sweep names the dead match", "match 1 was left by the last server" in line, line)
    check("recover: the sweep deleted both ships", "deleted 2 ship(s)" in line, line)
    released = re.search(r"released (\d+) forced chunk", line)
    check("recover: the sweep released the chunks the match forced", released is not None
          and int(released.group(1)) > 0, line)
    removed = re.search(r"removed (\d+) crew entit", line)
    guarded = len(re.findall(r"match entity guard: removed", log))
    crew_removed = (int(removed.group(1)) if removed else 0) + guarded
    check("recover: both tagged crew stand-ins were removed (by the sweep or the guard as their chunk loaded)",
          crew_removed == 2, f"sweep {removed.group(1) if removed else '?'}, guard {guarded}")
    check("recover: nothing was left behind", "LEFT:" not in line, line)
    check("recover: forceload query in voidcraft:space is empty", no_forced(answer(log, "forced_space")),
          answer(log, "forced_space").strip()[-120:])
    check("recover: forceload query in the overworld is empty", no_forced(answer(log, "forced_overworld")),
          answer(log, "forced_overworld").strip()[-120:])
    status = answer(log, "status")
    check("recover: no engine ship is named voidcraft-match-*", "named voidcraft-match-*: 0" in status,
          (re.search(r"Engine ships:[^\n]*", status) or re.search("", "")).group(0))
    check("recover: no crew entity is loaded", "crew entities: 0" in status)
    check("recover: the ledger is empty", "Ledger: 0 ship(s), 0 forced chunk(s), 0 key(s)" in status)
    check("recover: in the stand-ins' chunk, no tagged crew entity is left",
          "Test failed" in answer(log, "crew_after"), answer(log, "crew_after").strip()[-80:])
    check("recover: ... and the untagged control stand is still there (the chunk's entities did load)",
          "Test passed, count: 1" in answer(log, "control_after"), answer(log, "control_after").strip()[-80:])
    sizes = {int(n): int(b) for n, b in re.findall(r"ARENA-SAVE-(\d+)-(\d+)", log)}
    matches = [n for n in range(1, 11) if f"match {n}: RESETTING -> IDLE" in log]
    check("recover: ten consecutive matches ran to IDLE", len(matches) == 10, f"{len(matches)} of 10")
    clean = len(re.findall(r"match \d+: reset verified clean", log))
    check("recover: each of the ten resets was verified clean", clean == 10, f"{clean} of 10")
    check("recover: no reset reported a problem", "reset left" not in log and "ARENA_NOT_CLEAN" not in log)
    check("recover: forceload query in voidcraft:space is empty after the ten",
          no_forced(answer(log, "final_forced")), answer(log, "final_forced").strip()[-120:])
    if 0 in sizes and len(sizes) >= 2:
        last = max(sizes)
        growth = [sizes[n] - sizes[n - 1] for n in range(1, last + 1) if n in sizes and n - 1 in sizes]
        per = (sizes[last] - sizes[0]) / max(1, last)
        note("world folder bytes after each match: " + ", ".join(f"{n}:{sizes[n]}" for n in sorted(sizes)))
        note(f"growth per match: mean {per:.0f} B, each " + ", ".join(str(g) for g in growth))
        check("recover: save growth per match was recorded over 10 matches", last >= 10, f"mean {per:.0f} B")
        purged = re.findall(r"purged the deleted ship's saved shipyard .*?: (\d+) region file\(s\), (\d+) bytes", log)
        note(f"recover: {len(purged)} deleted ships' shipyards purged, {sum(int(b) for _, b in purged)} bytes")
        check("recover: every deleted ship's saved shipyard was purged (22 ships)", len(purged) == 22, str(len(purged)))
        check("recover: save growth per match is bounded: under 1 MB a match after the purge", per < 1_000_000,
              f"mean {per:.0f} B")
    else:
        check("recover: save growth per match was recorded over 10 matches", False, "no sizes")

# --------------------------------------------------------------------------------------------------------------- fly
if "fly" in phases:
    log = read("fly")
    if "ArenaPilot" in log:
        check("fly: a real client joined", "ArenaPilot joined the game" in log)
    check("fly: match 1 went LIVE", "match 1: COUNTDOWN -> LIVE" in log)
    depths = [(zone, float(d), w) for zone, d, w in re.findall(
        r"Side A Endeavour A1=ship#\d+[^\n]*?, (INSIDE|NEAR_EDGE|OUTSIDE) ([0-9.]+) m (inside|outside)", log)]
    positions = re.findall(r"Side A Endeavour A1=ship#\d+[^\n]*?, at (-?[0-9.]+) (-?[0-9.]+) (-?[0-9.]+)", log)
    zs = [float(p[2]) for p in positions]
    check("fly: Endeavour A1's pose kept changing as she flew to the edge", len(set(zs)) >= 3,
          f"{len(zs)} readings, z from {zs[0] if zs else '?'} to {zs[-1] if zs else '?'}")
    near = [d for d in depths if d[0] == "NEAR_EDGE"]
    check("fly: she was read inside the edge warning, still loaded and moving", len(near) >= 1,
          f"{len(near)} NEAR_EDGE readings")
    check("fly: her crew were warned near the edge", "to Endeavour A1's crew: Endeavour A1 is within" in log)
    check("fly: she left the arena", re.search(r"match 1: Endeavour A1 left the arena", log) is not None)
    check("fly: she was counted out 10 s after leaving",
          "match 1: Endeavour A1 counted out after 200 ticks outside the arena" in log)
    check("fly: everyone was told she is out of the fight",
          "Endeavour A1 is OUT of the fight: outside the arena for 10 s" in log)
    stats = answer(log, "live_stats")
    whole = re.search(r"server whole tick:[^\n]*", stats)
    loaded = re.search(r"server chunks loaded:[^\n]*", stats)
    forced = re.search(r"(\d+) force loaded chunks? (?:was|were) found in voidcraft:space|No force loaded chunks were found"
                       r" in voidcraft:space", answer(log, "live_forced"))
    note("fly: live match, 40 s, nobody flying: " + (whole.group(0) if whole else "no whole-tick line") + "; "
         + (loaded.group(0) if loaded else "no chunks line") + "; forced: " + (forced.group(0) if forced else "?"))
    check("fly: the live match's tick and chunk numbers were recorded", whole is not None and forced is not None)
    out_status = answer(log, "out_status")
    check("fly: outside past the grace she stands MISSION_KILLED in the match, and her side's repair window is open",
          re.search(r"Side A Endeavour A1=ship#\d+ MISSION_KILLED[^\n]*OUTSIDE", out_status) is not None
          and "Side A repair window" in out_status, out_status.strip()[-300:])
    result = re.search(r"match 1 result: ([^\n]*)", log)
    note("fly: the match ended " + (result.group(1) if result else "without a result line")
         + " (headless, nobody is connected, so ADR-0120 D4 rule 6 abandons it at 60 s, before the repair window)")
    check("fly: the reset after the flight was verified clean", "match 1: reset verified clean" in log)
    poses = {}
    for label, x, y, z in re.findall(r"ARENA-BEGIN-pose-\d+-([a-z0-9-]+).*?9 pose: at \((-?[0-9.]+), (-?[0-9.]+), "
                                     r"(-?[0-9.]+)\)", log, re.S):
        poses[label] = (float(x), float(y), float(z))
    note("#294 poses: " + ", ".join(f"{k}={v}" for k, v in poses.items() if not k.startswith("out")))
    out_moved = [k for k in poses if k.startswith("out-")]
    check("fly #294: the spawned Endeavour flew away from where she was built",
          len(out_moved) >= 2 and poses[out_moved[0]] != poses[out_moved[-1]],
          f"{poses.get(out_moved[0]) if out_moved else '?'} -> {poses.get(out_moved[-1]) if out_moved else '?'}")
    rest = [poses.get("rest-1"), poses.get("rest-2")]
    moved = [poses.get("move-1"), poses.get("move-2")]
    if all(rest) and all(moved):
        drift = sum((a - b) ** 2 for a, b in zip(rest[0], rest[1])) ** 0.5
        travel = sum((a - b) ** 2 for a, b in zip(rest[1], moved[1])) ** 0.5
        check("fly #294: at rest outside every forced chunk, she moved again when flown",
              travel > 1.0 and travel > 5 * drift, f"rest drift {drift:.2f} m, then {travel:.2f} m under thrust")
    else:
        check("fly #294: at rest outside every forced chunk, she moved again when flown", False,
              f"rest {rest}, moved {moved}")

failed = results.count(False)
print(f"{len(results) - failed}/{len(results)} checks passed")
sys.exit(0 if failed == 0 and results else 1)
