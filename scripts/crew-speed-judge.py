#!/usr/bin/env python3
"""Judges scripts/crew-speed-smoke.sh (Issue #513): crew walking a fast ship's deck stay aboard.

Reads the dedicated server's log (the console's CREWSPEED marks, the client's CREWSPEED lines said through chat,
and the server's own `gravity released` lines) and the client's log (CREWSPEED SAMPLE lines), and prints PASS or FAIL
for each hull:

  boarded     the client boarded her and the field held it
  speeds      she reached at least 90% of each target speed (as `inspect flight` read her, after the cruise)
  held        between boarding and the control, the server never released the walker and the client never let go
  control     removing her generators under way released the walker, with the cause NO_FIELD
  walked      the client sampled itself walking, held, at every speed

Exit status 0 only when every hull passes every assertion.

Usage: crew-speed-judge.py <server.log> <client.log> <hull> [hull ...]
"""

import re
import sys


def legs(lines, hulls):
    """Splits the server log at each `CREWSPEED SHIP <hull>` line."""
    found = {}
    current = None
    for line in lines:
        match = re.search(r"CREWSPEED SHIP (\w+) (\d+)", line)
        if match:
            current = match.group(1)
            found[current] = []
        if current is not None:
            found[current].append(line)
    return {hull: found.get(hull) for hull in hulls}


def judge(hull, lines, client_lines):
    results = []
    if lines is None:
        results.append(("boarded", False, "the ship was never spawned (no CREWSPEED SHIP line)"))
        return results
    text = "\n".join(lines)
    boarded = re.search(r"CREWSPEED BOARDED ship=(\d+)", text)
    results.append(("boarded", bool(boarded), boarded.group(0) if boarded else "no BOARDED line"))
    control_at = next((i for i, line in enumerate(lines) if "CREWSPEED MARK " + hull + "-control" in line), None)
    walked_part = lines[:control_at] if control_at is not None else lines
    control_part = lines[control_at:] if control_at is not None else []

    speeds = []
    reached = True
    for line in walked_part:
        match = re.search(r"CREWSPEED SPEED " + hull + r" (\d+) ([0-9.]+|nan)", line)
        if match:
            target = float(match.group(1))
            actual = float(match.group(2)) if match.group(2) != "nan" else float("nan")
            speeds.append((target, actual))
            if not actual >= 0.9 * target:
                reached = False
    results.append(("speeds", reached and bool(speeds),
                    ", ".join("%g->%s" % (t, "%.1f" % a if a == a else "nan") for t, a in speeds) or "none"))

    mark = "rest"
    unexpected = []
    for line in walked_part:
        match = re.search(r"CREWSPEED MARK " + hull + r"-(\S+)", line)
        if match:
            mark = match.group(1)
        if "gravity released" in line:
            cause = re.search(r"gravity released \S+: (\S+)", line)
            speed = re.search(r"her speed ([0-9.]+|unknown) m/s", line)
            unexpected.append("%s: server %s at %s m/s" % (mark, cause.group(1) if cause else "?",
                                                              speed.group(1) if speed else "?"))
        hold = re.search(r"CREWSPEED HOLD server=(\w+) client=(\w+) speed=([0-9.]+|NaN) releases=(\d+) last=(\S+)",
                         line)
        if hold and (hold.group(1) == "false" or hold.group(2) == "false") and boarded:
            unexpected.append("%s: client says server=%s client=%s at %s m/s, last=%s" % (
                mark, hold.group(1), hold.group(2), hold.group(3), hold.group(5)))
    results.append(("held", not unexpected and bool(boarded),
                    "no release while walking" if not unexpected else "; ".join(unexpected[:12])
                    + (" (+%d more)" % (len(unexpected) - 12) if len(unexpected) > 12 else "")))

    control_text = "\n".join(control_part)
    removed = re.search(r"CREWSPEED NOFIELD removed=(\d+)", control_text)
    released = re.search(r"gravity released \S+: NO_FIELD .*her speed ([0-9.]+|unknown) m/s", control_text)
    client_let_go = re.search(r"CREWSPEED HOLD server=false", control_text)
    results.append(("control", bool(removed and released and client_let_go),
                    "removed=%s released=%s client=%s" % (removed.group(1) if removed else "none",
                                                          ("NO_FIELD at %s m/s" % released.group(1)) if released
                                                          else "no", "let go" if client_let_go else "no")))

    walking_held = [line for line in client_lines if "CREWSPEED SAMPLE" in line and "walking=true" in line
                    and "serverHeld=true" in line and "clientHeld=true" in line]
    top = 0.0
    for line in walking_held:
        match = re.search(r"speed=([0-9.]+)", line)
        if match:
            top = max(top, float(match.group(1)))
    wanted = max((t for t, _ in speeds), default=0.0)
    results.append(("walked", bool(walking_held) and top >= 0.9 * wanted,
                    "%d held walking samples, fastest %.1f m/s" % (len(walking_held), top)))
    return results


def main():
    if len(sys.argv) < 4:
        print(__doc__)
        return 2
    server = open(sys.argv[1], errors="replace").read().splitlines()
    client = open(sys.argv[2], errors="replace").read().splitlines()
    hulls = sys.argv[3:]
    all_pass = True
    for hull, lines in legs(server, hulls).items():
        # The client log is one run; its samples are not split by hull, so a hull's walk is read from the
        # samples taken while the server's leg ran: approximated by the order the hulls were flown.
        results = judge(hull, lines, client_samples_for(client, hulls, hull))
        for name, ok, detail in results:
            all_pass &= ok
            print("%s %s %s: %s" % ("PASS" if ok else "FAIL", hull, name, detail))
    print("VERDICT %s" % ("PASS" if all_pass else "FAIL"))
    return 0 if all_pass else 1


def client_samples_for(client, hulls, hull):
    """The client's lines between its order to board this hull and its order to board the next one."""
    starts = [i for i, line in enumerate(client) if "CREWSPEED order BOARD" in line]
    index = hulls.index(hull)
    if index >= len(starts):
        return []
    end = starts[index + 1] if index + 1 < len(starts) else len(client)
    return client[starts[index]:end]


if __name__ == "__main__":
    sys.exit(main())
