#!/usr/bin/env python3
"""Judge for scripts/multiplayer-ship-sync-smoke.sh.

Reads the server log and both clients' logs from one run directory and prints PASS/FAIL per assertion:

* at every SHIPSYNC-CHECK marker, each connected client's Valkyrien Skies ship world holds exactly the ships the
  server believes it holds (the last witness line of each before the marker);
* no client ever logged Valkyrien Skies' duplicate-create, failed-remove or unknown-delta errors;
* the witnesses reported at all and the server stopped cleanly.

Usage: multiplayer-ship-sync-judge.py <report-dir> <name-a> <name-b>
Exit: 0 only when every assertion passes.
"""

import re
import sys
from pathlib import Path

SERVER_LINE = re.compile(r"SHIPSYNC-SERVER t=(\d+) player=(\S+) dim=(\S+) pos=\S+ key=(.+?) tracked=\[([^\]]*)\] all=\[([^\]]*)\]")
CLIENT_LINE = re.compile(r"SHIPSYNC-CLIENT t=(\d+) player=(\S+) dim=(\S+) pos=\S+ held=\[([^\]]*)\]")
CHECK = re.compile(r"SHIPSYNC-CHECK (\S+)")
ERRORS = {
    "duplicate create": "Received ship create packet for already loaded ship",
    "remove of an unknown ship": "failed because it couldn't be found",
    "delta for an unknown ship": "Received ship data delta for ship with unknown ID",
}


def ids(text):
    return frozenset(int(part) for part in text.replace(" ", "").split(",") if part)


def lines(path):
    try:
        return path.read_text(encoding="utf-8", errors="replace").splitlines()
    except FileNotFoundError:
        return []


def main():
    report, name_a, name_b = Path(sys.argv[1]), sys.argv[2], sys.argv[3]
    names = (name_a, name_b)
    results = []

    def check(ok, label, detail=""):
        results.append(ok)
        print(("PASS " if ok else "FAIL ") + label + (": " + detail if detail else ""))

    # The server's belief, per check marker.
    server = lines(report / "server.log")
    tracked = {}
    server_at_check = {}
    stale = []
    order = []
    for line in server:
        match = SERVER_LINE.search(line)
        if match:
            tracked[match.group(2)] = (match.group(3), ids(match.group(5)), match.group(4))
            if match.group(4) != "current" and match.group(4) != "absent":
                stale.append((match.group(1), match.group(2), match.group(4)))
            continue
        match = CHECK.search(line)
        if match and "[Server]" in line:
            label = match.group(1)
            if label not in server_at_check:
                order.append(label)
                server_at_check[label] = dict(tracked)

    # Each client's holding, per check marker (the marker reaches its log as a chat line).
    client_at_check = {}
    error_counts = {}
    witness_counts = {}
    for who, name in zip("ab", names):
        held = None
        per_check = {}
        counts = {key: 0 for key in ERRORS}
        witnessed = 0
        for line in lines(report / f"client-{who}.log"):
            if line.startswith("CLIENT-START"):
                held = None
            for key, needle in ERRORS.items():
                if needle in line:
                    counts[key] += 1
            match = CLIENT_LINE.search(line)
            if match and match.group(2) == name:
                witnessed += 1
                held = (match.group(3), ids(match.group(4)))
                continue
            match = CHECK.search(line)
            if match and "[CHAT]" in line:
                per_check.setdefault(match.group(1), held)
        client_at_check[name] = per_check
        error_counts[name] = counts
        witness_counts[name] = witnessed

    for name in names:
        check(witness_counts[name] > 0, f"{name}'s client witness reported", f"{witness_counts[name]} lines")
    check(any(SERVER_LINE.search(line) for line in server), "the server witness reported")
    check(bool(order), "the run reached at least one check", ", ".join(order))

    for label in order:
        for name in names:
            belief = server_at_check[label].get(name)
            holding = client_at_check[name].get(label)
            if belief is None or holding is None:
                check(False, f"{label}: {name} reported on both sides",
                      f"server={'yes' if belief else 'no'} client={'yes' if holding else 'no'}")
                continue
            dim, believed, key = belief
            client_dim, held = holding
            missing = sorted(believed - held)
            ghosts = sorted(held - believed)
            check(not missing and not ghosts,
                  f"{label}: {name}'s client holds what the server thinks it holds",
                  f"server {dim} {sorted(believed)} key={key}; client {client_dim} {sorted(held)}"
                  + (f"; missing on client {missing}" if missing else "")
                  + (f"; ghosts on client {ghosts}" if ghosts else ""))

    for name in names:
        for key, count in error_counts[name].items():
            check(count == 0, f"{name}'s client logged no {key}", f"{count} lines")

    if stale:
        first = stale[0]
        print(f"NOTE the server kept a key for a removed player entity {len(stale)} times; first t={first[0]} "
              f"player={first[1]} key={first[2]}")
    status = next((line.split("=", 1)[1] for line in lines(report / "processes.txt")
                   if line.startswith("SERVER_STATUS=")), "missing")
    check(status == "0", "the server stopped cleanly", f"status {status}")
    timeouts = [line for line in lines(report / "processes.txt") if line.startswith("WAIT-TIMEOUT")]
    check(not timeouts, "no wait timed out", "; ".join(timeouts))

    passed = sum(results)
    print(f"SUMMARY {passed}/{len(results)} passed")
    return 0 if all(results) else 1


if __name__ == "__main__":
    sys.exit(main())
