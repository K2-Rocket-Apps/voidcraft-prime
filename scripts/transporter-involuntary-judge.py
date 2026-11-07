#!/usr/bin/env python3
"""Judge scripts/transporter-involuntary-smoke.sh (plan T12, ADR-0156 D5) from the target's client log and the server's.

Usage: transporter-involuntary-judge.py <report-dir> <watcher-name> <target-name>

Every assertion prints PASS or FAIL with what it was decided from. The exit status is 0 only when all pass. The
warning's lead is measured on the target's own client clock: from its banner's start (and its tone) to the moment it
left the Strake, where it stood.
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


def between(text, start, end_prefix="TSTS-"):
    at = text.find(start)
    if at < 0:
        return ""
    nxt = text.find(end_prefix, at + len(start))
    return text[at:nxt if nxt > 0 else len(text)]


def main():
    report, watcher, target = sys.argv[1], sys.argv[2], sys.argv[3]
    server = read(os.path.join(report, "server.log"))
    client_b = read(os.path.join(report, "client-b.log"))
    summary = read(os.path.join(report, "processes.txt"))
    who = re.escape(target)
    results = []

    def check(name, ok, detail=""):
        results.append(bool(ok))
        print(("PASS " if ok else "FAIL ") + name + (": " + detail if detail else ""))

    check("both players joined the dedicated server",
          f"{watcher} joined the game" in server and f"{target} joined the game" in server)
    endeavour = re.search(r"^ENDEAVOUR=(\d+)$", summary, re.M)
    strake = re.search(r"^STRAKE=(\d+)$", summary, re.M)
    check("an Endeavour and a Strake were spawned", endeavour and strake)
    found = re.findall(r"TSTS-FIND player=" + who + r" endeavour=(-?\d+) strake=(-?\d+) ", client_b)
    strake_id = found[-1][1] if found else "-1"
    check("the target's client holds the Strake, where the target stands", strake_id != "-1", f"id {strake_id}")
    sealed = len(re.findall(r"Replaced a slot on " + who + r" with ", server[:server.find("TSTS-PHASE second")]))
    check("the target wears a sealed suit (all four pieces)", sealed >= 4, f"{sealed} pieces put on")

    for label in ("first", "second"):
        sign = re.search(r"^LIFE_SIGN_" + label + r"=(\d+)$", summary, re.M)
        check(f"{label}: the Endeavour's scan tracked the target's life sign", sign,
              f"label {sign.group(1) if sign else '-'}, scan tries "
              + (re.search(r"^SCAN_TRIES_" + label + r"=(\d+)$", summary, re.M) or [None, "-"])[1])

    first = between(server, "TSTS-INVOLUNTARY first")
    stages = re.findall(r"core \d+: (\w+) -> (\w+) at tick \d+(?: \(last fault (\w+)\))?", first)
    committed = any(b == "COMMIT" for a, b, f in stages)
    check("first: the server committed the involuntary transport", committed,
          f"stages {[(a, b) for a, b, f in stages][:8]}; faults {[f for a, b, f in stages if f]}")
    refused = re.findall(r"involuntary refused: (\w+)", first)
    if refused:
        print(f"info first: the server refused the involuntary command: {refused}")

    warns = [(int(m.group(1)), int(m.group(2))) for m in
             re.finditer(r"TSTS-WARN player=" + who + r" ms=(\d+) leftMs=(-?\d+)$", client_b, re.M)]
    tone = r"TSTS-SOUND player=" + who + r" id=\S*involuntary_warning ms=(\d+)$"
    sounds = [int(m.group(1)) for m in re.finditer(tone, client_b, re.M)]
    left = [int(m.group(1)) for m in re.finditer(r"TSTS-ABOARD player=" + who + r" from=" + strake_id
                                                 + r" to=\S+ ms=(\d+)$", client_b, re.M)]
    warned = warns[0][0] if warns else None
    heard = next((t for t in sounds if warned is not None and abs(t - warned) < 1500), None)
    moved = next((t for t in left if warned is not None and t > warned), None)
    check("first: the target's client showed the warning banner", warned is not None,
          f"banner at {warned} ms, {warns[0][1] if warns else '-'} ms to the commit" if warns else "no banner")
    check("first: the target's client played the warning tone with it", heard is not None,
          f"tone at {heard} ms" if heard is not None else f"tones {sounds[:3]}")
    lead = (moved - warned) if (moved is not None and warned is not None) else None
    check("first: the warning came at least 2.4 s before the target left the Strake (the client's own clock)",
          lead is not None and lead >= 2400, f"{lead} ms" if lead is not None else "never left after a warning")

    second = between(server, "TSTS-INVOLUNTARY second")
    stages2 = re.findall(r"core \d+: (\w+) -> (\w+) at tick \d+(?: \(last fault (\w+)\))?", second)
    faults2 = [f for a, b, f in stages2 if f]
    scrambler = re.search(r"TSTS-SCRAMBLER player=" + who + r" ms=(\d+) result=(\w+)$", client_b, re.M)
    check("second: the target's client switched the scrambler on when the warning came", scrambler,
          scrambler.group(0) if scrambler else "no scrambler line")
    check("second: the server aborted it as SCRAMBLED and committed nothing",
          "SCRAMBLED" in faults2 and not any(b == "COMMIT" for a, b, f in stages2),
          f"stages {[(a, b) for a, b, f in stages2][:8]}; faults {faults2}")
    later = [t for t in left if scrambler and t > int(scrambler.group(1))]
    check("second: the target stayed aboard the Strake", not later, f"left at {later}" if later else "stayed")

    errors = re.findall(r"^.*(?:Exception|ERROR).*voidcraft.*$", server, re.M)
    check("no Voidcraft exception or error on the server", not errors, errors[0][:200] if errors else "")
    print(f"{sum(results)}/{len(results)} checks passed")
    return 0 if all(results) else 1


if __name__ == "__main__":
    sys.exit(main())
