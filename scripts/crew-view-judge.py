#!/usr/bin/env python3
"""Judges scripts/crew-view-smoke.sh (ADR-0127 Amendment 2), PASS or FAIL per assertion.

Usage: crew-view-judge.py <server.log> <state.txt> <client-crew.log> <summary.txt>

The server log is split into beats on the smoke's `say CREW-<beat>` markers. Who reads a ship's picture, and who only
through an occupied chair, is the server's own `voidcraft/tactical-picture` readers line; what Crew's client drew is its
own `voidcraft/crew-rig` line. Both are INFO under -Dvoidcraft.bridgeDiagnostics=true.
"""
import re
import sys

server_log, state_file, crew_log, summary_file = sys.argv[1:5]
lines = open(server_log, encoding="utf-8", errors="replace").read().splitlines()
state = open(state_file, encoding="utf-8", errors="replace").read().splitlines()
crew = open(crew_log, encoding="utf-8", errors="replace").read().splitlines()
results = []


def check(ok, what):
    results.append(("PASS " if ok else "FAIL ") + what)


MARK = re.compile(r"\[Server\] CREW-(\S+)$")
beats, order, current = {}, [], "setup"
for line in lines:
    m = MARK.search(line)
    if m:
        current = m.group(1)
        if current not in beats:
            order.append(current)
        beats.setdefault(current, [])
        continue
    beats.setdefault(current, []).append(line)


def beat(name):
    return beats.get(name, [])


def span(first, last):
    out, inside = [], False
    for name in order:
        if name == first:
            inside = True
        if name == last:
            break
        if inside:
            out.extend(beats[name])
    return out


def recall(key):
    return next((line.split("=", 1)[1] for line in state if line.startswith(key + "=")), None)


for problem in ("TIMEOUT", "NO-PILOT", "NO-CREW", "NO-HALCYON", "NO-ENDEAVOUR"):
    stuck = [name for name in order if problem in name]
    check(not stuck, f"no {problem.lower().replace('-', ' ')} ({', '.join(stuck) or 'none'})")

STATION = re.compile(r"StationLine\[stationId=\d+, role=voidcraft:conn, .*holders=(\d+), "
                     r"leaseId=Optional(?:\[(\d+)\]|\.empty), holderActor=Optional(?:\[(-?\d+)\]|\.empty)")


def holder(name):
    """The actor holding a Conn station's lease in one beat's `inspect station`, or None."""
    for line in beat(name):
        m = STATION.search(line)
        if m and m.group(1) == "1" and m.group(3):
            return m.group(3)
    return None


READERS = re.compile(r"tactical picture readers: \{(.*?)\}, through a chair: \[(.*?)\]")


def readers(chunk):
    """Every readers line in a chunk: (the actor -> ship map as text, the set of actors reading through a chair)."""
    out = []
    for line in chunk:
        m = READERS.search(line)
        if m:
            through = {a.strip() for a in m.group(2).split(",") if a.strip()}
            out.append((m.group(1), through))
    return out


RIG = re.compile(r"crew rig: drawing the chair at (.+?) of ship (\d+), own picture (.*)$")


def rig_lines(first_mark, last_mark):
    """Crew's client's drawing lines between two of its harness's done-lines (by their text)."""
    out, inside = [], first_mark is None
    for line in crew:
        if first_mark and first_mark in line:
            inside = True
        if last_mark and last_mark in line:
            break
        m = RIG.search(line)
        if inside and m:
            out.append(m)
    return out


halcyon, endeavour = recall("HALCYON"), recall("ENDEAVOUR")

# --- the Halcyon: no screen ---------------------------------------------------------------------------------------
pilot_h = holder("HALCYON-SEATED") or holder("HALCYON-HELD")
check(pilot_h is not None, f"the Pilot sat in the Halcyon's Conn seat and holds its lease (actor {pilot_h})")
# The readers line is logged when the readers change, which is as the Crew steps up, not at a marker: each check
# reads its whole phase. A reader through a chair exists only while a chair is occupied.
halcyon_span = span("HALCYON-BEFORE", "MOVE")
def names(text, ship):
    """Whether a readers map names a ship, by its key `ship#N` (with or without an engine suffix)."""
    return ship is not None and re.search(rf"=ship#{ship}(?:@\d+)?(?:,|$)", text) is not None


leaked = [r for r in readers(halcyon_span) if names(r[0], halcyon)]
check(halcyon is not None and not leaked,
      f"nobody was made a reader of the Halcyon's picture, through her chair or otherwise, while the Crew stood "
      f"1.4 m from her seated pilot ({leaked[:1] or 'no line names her'})")
crew_done = [line for line in state if line.startswith("CREW ")]
board_h = next((line for line in crew_done if "boarded at" in line), None)
check(board_h is not None, f"the Crew stood on her deck in front of the seat ({board_h})")
rig_h = rig_lines(None, "crew-view-halcyon")
none_h = [m for m in rig_h if m.group(3).startswith("none")]
manned_h = [m for m in rig_h if m.group(3).startswith("manned")]
check(bool(none_h) and not manned_h,
      f"the Crew's client drew the Pilot's chair with no picture of its own: no values ({len(none_h)} line(s), "
      f"{len(manned_h)} with a picture)")

check(not any("crew status held" in m.group(3) for m in rig_h),
      "and no crew status of the Halcyon reached it: her own-ship glass reads NO FEED (ADR-0127 Amendment 3)")

# --- the Endeavour: a live screen ---------------------------------------------------------------------------------
pilot_e = holder("ENDEAVOUR-SEATED") or holder("ENDEAVOUR-HELD")
check(pilot_e is not None, f"the Pilot sat in the Conn seat set on the Endeavour's bridge (actor {pilot_e})")
endeavour_span = span("MOVE", "END")
through = set().union(*[r[1] for r in readers(endeavour_span) if names(r[0], endeavour)] or [set()])
check(bool(through) and pilot_e not in through,
      f"on the Endeavour the Crew was named a reader through the occupied chair, and the seated Pilot was not "
      f"(through a chair: {sorted(through)}, pilot {pilot_e})")
rig_e = rig_lines("crew-view-halcyon", "crew-view-endeavour")
manned_e = [m for m in rig_e if m.group(3).startswith("manned")]
check(bool(manned_e), f"the Crew's client drew the chair from its own manned picture of the Endeavour "
                      f"({manned_e[-1].group(0) if manned_e else 'no such line'})")

held_e = [m for m in rig_e if "crew status held" in m.group(3)]
check(bool(held_e), "and the Crew's client held the Endeavour's crew status, so her own-ship glass shows her shields, "
                    f"power and hull (ADR-0127 Amendment 3) ({held_e[-1].group(0) if held_e else 'no such line'})")

check(any("All dimensions are saved" in line for line in lines), "the server saved every dimension and stopped")

failed = [line for line in results if line.startswith("FAIL")]
summary = "\n".join(results) + f"\n\n{len(results) - len(failed)} of {len(results)} assertions passed\n"
open(summary_file, "w").write(summary)
print(summary)
sys.exit(1 if failed else 0)
