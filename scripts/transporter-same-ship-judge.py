#!/usr/bin/env python3
"""Judge scripts/transporter-same-ship-smoke.sh (plan T3 item 8) from the server's log and the client's.

Usage: transporter-same-ship-judge.py <report-dir> <operator-name>

Every assertion prints PASS or FAIL with what it was decided from. The exit status is 0 only when all pass. Each line
is matched whole: a line that says something did not happen never passes for one that says it did.
"""

import os
import re
import sys


def read(path):
    try:
        with open(path, encoding="utf-8", errors="replace") as handle:
            return handle.read()
    except OSError:
        return ""


def main():
    report, operator = sys.argv[1], sys.argv[2]
    server = read(os.path.join(report, "server.log"))
    client = read(os.path.join(report, "client.log"))
    summary = read(os.path.join(report, "processes.txt"))
    who = re.escape(operator)
    results = []

    def check(name, ok, detail=""):
        results.append(bool(ok))
        print(("PASS " if ok else "FAIL ") + name + (": " + detail if detail else ""))

    check("the operator joined the dedicated server", f"{operator} joined the game" in server)
    bastion = re.search(r"^BASTION=(\d+)$", summary, re.M)
    check("the Bastion was spawned", bastion, f"ship#{bastion.group(1)}" if bastion else "no spawn line")
    found = re.search(r"TSS-FIND player=" + who + r" bastion=(-?\d+) length=(-?\d+)$", client, re.M)
    check("the client holds her", found and found.group(1) != "-1", found.group(0) if found else "no find line")
    console = re.search(r"^CONSOLE=(-?\d+ -?\d+ -?\d+)$", summary, re.M)
    check("her Transporter console was found in the server's binding lines", console,
          console.group(1) if console else "none")
    opened = re.search(r"TSS-PRESS player=" + who + r" button=\d+ menu=TransporterConsoleMenu$", client, re.M)
    check("right-clicking the console opened it", opened, opened.group(0) if opened else "no press reached its menu")
    pads = re.search(r"TSS-PADS player=" + who + r" source=1 destination=4 pads=(\d+) presses=(\d+)$", client, re.M)
    check("the console's keys chose pad 1 as the source and pad 4 as the destination", pads,
          pads.group(0) if pads else (re.findall(r"TSS-PADS .*$", client, re.M) or ["no pads line"])[-1])
    check("she has four pads", pads and pads.group(1) == "4", f"pads={pads.group(1) if pads else '-'}")
    locked = re.search(r"TSS-VIEW player=" + who + r" when=locked stage=LOCKED .*$", client, re.M)
    last = re.findall(r"TSS-VIEW player=" + who + r" when=locked .*$", client, re.M)
    check("LOCK reached LOCKED", locked, (locked.group(0) if locked else (last[-1] if last else "no view"))[:200])

    samples = re.findall(r"TSS-SAMPLE player=" + who + r" tick=\d+ pad=(\S+) local=\S+$", client, re.M)
    on = [p for p in samples if p != "none"]
    runs = [p for i, p in enumerate(on) if i == 0 or on[i - 1] != p]
    check("the client sampled where the operator stood", len(samples) > 20, f"{len(samples)} samples")
    check("the operator stood on pad 1 and ended on pad 4", runs[-2:] == ["1", "4"] if len(runs) >= 2 else False,
          f"pads stood on, in order: {runs}")
    check("the operator arrived on pad 4 once and was never sent back", runs.count("4") == 1 and "1" not in
          runs[runs.index("4"):] if "4" in runs else False, f"{runs}")

    inspects = re.findall(r"operation core .* transports=(\d+)", server)
    check("the server counted exactly one transport", inspects and inspects[-1] == "1",
          f"transports={inspects[-1] if inspects else '-'}")
    rejected = re.findall(r"transporter command (\S+) \(sequence \d+\) from session \d+: REJECTED (\S+)", server)
    check("no transporter command was rejected", not rejected, ", ".join(f"{k} {w}" for k, w in rejected))
    faults = re.findall(r"operation core .* fault=(\w+) ", server)
    check("no transport fault on the server", not [f for f in faults if f != "none"], f"faults {faults[-3:]}")
    errors = re.findall(r"^.*(?:Exception|ERROR).*voidcraft.*$", server, re.M)
    check("no Voidcraft exception or error on the server", not errors, errors[0][:200] if errors else "")
    frames = [f for f in os.listdir(os.path.join(report, "screenshots")) if f.endswith(".png")] \
        if os.path.isdir(os.path.join(report, "screenshots")) else []
    check("the frame after the transport was taken", frames, ", ".join(sorted(frames)))

    print(f"{sum(results)}/{len(results)} checks passed")
    return 0 if all(results) else 1


if __name__ == "__main__":
    sys.exit(main())
