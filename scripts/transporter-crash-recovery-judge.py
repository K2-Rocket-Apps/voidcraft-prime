#!/usr/bin/env python3
"""Judge scripts/transporter-crash-recovery-smoke.sh (plan section 19.6) from its server and client logs.

Usage: transporter-crash-recovery-judge.py <report-dir> <passenger> <point> [<point> ...]

For each fault point: the point was reached and the server killed there; the reboot's journal settled the operation
(for every point after the intent is acknowledged) and moved nobody; the passenger rejoined once, at the source or
aboard the Strake, never both; the passenger's inventory is what it was. Lines are matched whole.
"""

import math
import os
import re
import sys


def read(path):
    try:
        with open(path, encoding="utf-8", errors="replace") as handle:
            return handle.read()
    except OSError:
        return ""


def point_of(text):
    try:
        return tuple(float(v) for v in text.split(","))
    except ValueError:
        return None


def samples(log, player):
    pattern = re.compile(r"TSTS-SAMPLE player=" + re.escape(player) + r" tick=\d+ aboard=(\S+) at=(\S+) "
                         r"endeavour=(\S+) strake=(\S+) effects=\d+ other=\S+$", re.M)
    return [{"aboard": m.group(1), "at": point_of(m.group(2)), "strake": point_of(m.group(4))}
            for m in pattern.finditer(log)]


def inventory(server, marker):
    index = server.find(marker)
    if index < 0:
        return None
    after = server[index:]
    found = re.search(r"(has the following entity data: .*|Found no elements matching .*)$", after, re.M)
    return found.group(1).strip() if found else None


def main():
    report, passenger, points = sys.argv[1], sys.argv[2], sys.argv[3:]
    summary = read(os.path.join(report, "processes.txt"))
    results = []

    def check(name, ok, detail=""):
        results.append(bool(ok))
        print(("PASS " if ok else "FAIL ") + name + (": " + detail if detail else ""))

    for point in points:
        crash = read(os.path.join(report, f"{point}-crash-server.log"))
        reboot = read(os.path.join(report, f"{point}-reboot-server.log"))
        crash_client = read(os.path.join(report, f"{point}-crash-client.log"))
        reboot_client = read(os.path.join(report, f"{point}-reboot-client.log"))
        check(f"{point}: the server reached the point and was killed there",
              f"TRANSPORTER_FAULT_POINT {point}" in crash and re.search(rf"^KILLED {point} ", summary, re.M),
              "reached" if f"TRANSPORTER_FAULT_POINT {point}" in crash else "never reached")
        settled = re.findall(r"Transport journal: settled (.+?) as (\S+) on boot; nobody was moved", reboot)
        if point == "BEFORE_INTENT_ACK":
            check(f"{point}: the reboot settled anything it found and moved nobody",
                  "Transport journal" not in reboot or bool(settled), f"settled {settled}" if settled else "nothing to settle")
        else:
            check(f"{point}: the reboot's journal settled the operation and moved nobody", bool(settled),
                  f"settled {settled}" if settled else "no settled line")
        check(f"{point}: the passenger rejoined", f"{passenger} joined the game" in reboot)
        one = re.search(r"There are (\d+) of a max", reboot)
        check(f"{point}: one player on the server, not two", one is not None and one.group(1) == "1",
              one.group(0) if one else "no list reply")
        found = re.findall(r"TSTS-FIND player=" + re.escape(passenger) + r" endeavour=(-?\d+) strake=(-?\d+) ",
                           reboot_client)
        before = [s for s in samples(crash_client, passenger)]
        after = samples(reboot_client, passenger)
        ids_before = re.findall(r"TSTS-FIND player=" + re.escape(passenger) + r" endeavour=(-?\d+) strake=(-?\d+) ",
                                crash_client)
        source = next((s["at"] for s in reversed(before) if ids_before and s["aboard"] == ids_before[-1][0]), None)
        if after and found:
            last = after[-1]
            endeavour, strake = found[-1]
            at_source = source is not None and last["at"] is not None and math.dist(source, last["at"]) < 3.0
            aboard_strake = last["aboard"] == strake and strake != "-1"
            check(f"{point}: the passenger is at the source or aboard the Strake, and not both",
                  at_source != aboard_strake,
                  f"aboard={last['aboard']} (Endeavour {endeavour}, Strake {strake}), "
                  f"{math.dist(source, last['at']):.1f} m from the source" if source and last["at"] else "no position")
        else:
            check(f"{point}: the passenger is at the source or aboard the Strake, and not both", False,
                  "no samples after the reboot")
        inv_before = inventory(crash, "TCR-INVENTORY-BEFORE")
        inv_after = inventory(reboot, "TCR-INVENTORY-AFTER")
        check(f"{point}: the passenger's inventory is what it was", inv_before is not None and inv_before == inv_after
              and "diamond" in (inv_before or ""), (inv_before or "none")[:120])
    ran = [p for p in points if re.search(rf"^KILLED {p} ", summary, re.M)]
    check("every fault point ran", len(ran) == len(points), f"{len(ran)}/{len(points)}")
    print(f"{sum(results)}/{len(results)} checks passed")
    return 0 if all(results) else 1


if __name__ == "__main__":
    sys.exit(main())
