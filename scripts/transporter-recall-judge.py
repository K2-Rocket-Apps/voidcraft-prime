#!/usr/bin/env python3
"""Judge scripts/transporter-recall-smoke.sh (plan T9, section 9.4) from both clients' logs and the server's.

Usage: transporter-recall-judge.py <report-dir> <crew-name> <bystander-name>

Every assertion prints PASS or FAIL with what it was decided from. The exit status is 0 only when all pass. Each line
is matched whole: a line that says something did not happen never passes for one that says it did.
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


def point(text):
    try:
        return tuple(float(v) for v in text.split(","))
    except ValueError:
        return None


def segments(log, player):
    """A player's samples, split at each of that player's sample requests: one list a request, in order."""
    out = []
    pattern = re.compile(r"TSTS-REQUEST player=" + re.escape(player) + r" \d+ sample |TSTS-SAMPLE player="
                         + re.escape(player) + r" tick=(\d+) aboard=(\S+) at=(\S+) endeavour=(\S+) strake=(\S+) .*$",
                         re.M)
    for match in pattern.finditer(log):
        if match.group(1) is None:
            out.append([])
        elif out:
            out[-1].append({"aboard": match.group(2), "endeavour": match.group(4)})
    return out


def main():
    report, crew, bystander = sys.argv[1], sys.argv[2], sys.argv[3]
    server = read(os.path.join(report, "server.log"))
    client_a = read(os.path.join(report, "client-a.log"))
    client_b = read(os.path.join(report, "client-b.log"))
    summary = read(os.path.join(report, "processes.txt"))
    who = re.escape(crew)
    results = []

    def check(name, ok, detail=""):
        results.append(bool(ok))
        print(("PASS " if ok else "FAIL ") + name + (": " + detail if detail else ""))

    def comm(when):
        found = re.findall(r"TSTS-COMM player=" + who + r" when=" + when + r" home=(-?\d+) range=(-?\d+)"
                           r" padsFree=(-?\d+) verdict=(\S+) charges=(-?\d+) recalling=(\w+)$", client_a, re.M)
        return found[-1] if found else None

    def show(row):
        return (f"home={row[0]} range={row[1]} padsFree={row[2]} verdict={row[3]} charges={row[4]}"
                if row else "no status line")

    def committed(mark):
        """The server's own stage lines between this recall's mark and the next mark: did a sequence commit?"""
        at = server.find("TSTS-RECALL " + mark)
        if at < 0:
            return None
        nxt = server.find("TSTS-", at + 12)
        part = server[at:nxt if nxt > 0 else len(server)]
        stages = re.findall(r"core \d+: (\w+) -> (\w+) at tick \d+(?: \(last fault (\w+)\))?", part)
        return (any(b == "COMMIT" for a, b, f in stages), [f for a, b, f in stages if f])

    check("both players joined the dedicated server",
          f"{crew} joined the game" in server and f"{bystander} joined the game" in server)
    endeavour = re.search(r"^ENDEAVOUR=(\d+)$", summary, re.M)
    strake = re.search(r"^STRAKE=(\d+)$", summary, re.M)
    check("an Endeavour and a Strake were spawned", endeavour and strake)
    found = re.findall(r"TSTS-FIND player=" + who + r" endeavour=(-?\d+) strake=(-?\d+) ", client_a)
    ids = found[-1] if found else ("-1", "-1")
    check("the crew member's client holds both ships", "-1" not in ids, f"ids {ids[0]}, {ids[1]}")
    endeavour_id, strake_id = ids

    paired = comm("paired")
    pair = re.search(r"TSTS-PAIR player=" + who + r" core=.* result=(\w+)$", client_a, re.M)
    check("right-clicking the Endeavour's core with the communicator paired it", paired and paired[0] not in ("0", "-1")
          and pair and pair.group(1) in ("SUCCESS", "CONSUME"), (pair.group(0) if pair else "no pair line")
          + "; " + show(paired))

    eva = comm("eva")
    check("out in open space, the communicator offered a recall", eva and eva[3] == "none", show(eva))
    parts = segments(client_a, crew)
    first = parts[0] if parts else []
    path = [s["aboard"] for s in first]
    went = committed("eva")
    check("the recall brought the crew member home aboard the Endeavour from open space (the server committed it)",
          went and went[0] and bool(path) and path[0] == "none" and path[-1] == endeavour_id,
          f"server commit {went[0] if went else '-'} faults {went[1] if went else '-'}; aboard first "
          f"{path[0] if path else '-'}, last {path[-1] if path else '-'} (Endeavour {endeavour_id})")
    home = comm("home")
    check("the recall spent one of the cell's charges", eva and home and int(home[4]) == int(eva[4]) - 1,
          f"charges {eva[4] if eva else '-'} then {home[4] if home else '-'}")
    watched = segments(client_b, bystander)
    seen = [point(s["endeavour"]) for s in (watched[0] if watched else []) if point(s["endeavour"])]
    moved = math.dist(seen[0], seen[-1]) if len(seen) >= 2 else 0.0
    check("the Endeavour was flying while she took the crew member home", moved > 3.0,
          f"{moved:.1f} m over the bystander's samples")

    aboard = comm("aboard-strake")
    refused = comm("refused")
    check("aboard the Strake, the communicator named the Strake's shields as what refuses it",
          aboard and aboard[3].startswith("SHIELD_BLOCKED"), show(aboard))
    second = parts[1] if len(parts) > 1 else []
    stayed = [s["aboard"] for s in second]
    shielded = committed("shielded")
    check("the server began no sequence for the shielded recall", shielded is not None and not shielded[0],
          f"commit {shielded[0] if shielded else '-'}")
    check("the shielded recall was refused, and the crew member stayed aboard the Strake",
          bool(stayed) and all(a == strake_id for a in stayed), f"aboard {sorted(set(stayed))} (Strake {strake_id})")
    hits = re.findall(r"^HIT=(.*)$", summary, re.M)
    downed = sorted(set(re.findall(r"^.*\] \(Minecraft\) (\w+):charge=0\.0/[\d.]+:enabled=true:collapsed=true:", server,
                                   re.M)))
    collapsed = comm("collapsed")
    check("hits collapsed the Strake's faces, and her shields no longer refused the recall",
          collapsed and collapsed[3] != "SHIELD_BLOCKED_SOURCE",
          f"{len(hits)} hits, faces down {downed}; " + show(collapsed))
    third = parts[2] if len(parts) > 2 else []
    back = [s["aboard"] for s in third]
    home_again = committed("collapsed")
    check("with the face down, the recall brought the crew member home (the server committed it)",
          home_again and home_again[0] and bool(back) and back[0] == strake_id and back[-1] == endeavour_id,
          f"aboard first {back[0] if back else '-'}, last {back[-1] if back else '-'}")
    after = comm("home-again")
    check("the refused recall spent nothing; the two that went spent one each",
          eva and after and int(after[4]) == int(eva[4]) - 2,
          f"charges {eva[4] if eva else '-'} then {after[4] if after else '-'}; refused at "
          f"{refused[4] if refused else '-'}")

    block = re.findall(r"transporter ship#" + (endeavour.group(1) if endeavour else "-") + r":.*?\n((?:.*\n){1,6})",
                       server)
    counts = [int(c) for b in block for c in re.findall(r"operation core .* transports=(\d+)", b)]
    check("the Endeavour's installation counted exactly two transports", counts and counts[-1] == 2,
          f"transports={counts[-1] if counts else '-'}")
    rejected = re.findall(r"transporter command (\S+) \(sequence \d+\) from session \d+: REJECTED (\S+)", server)
    check("no transporter command was rejected", not rejected, ", ".join(f"{k} {w}" for k, w in rejected))
    errors = re.findall(r"^.*(?:Exception|ERROR).*voidcraft.*$", server, re.M)
    check("no Voidcraft exception or error on the server", not errors, errors[0][:200] if errors else "")

    print(f"{sum(results)}/{len(results)} checks passed")
    return 0 if all(results) else 1


if __name__ == "__main__":
    sys.exit(main())
