#!/usr/bin/env python3
"""Judge scripts/multiplayer-ship-columns-smoke.sh from its logs: PASS/FAIL per assertion.

For every ship the server held at the CHECK marker, and for each of the two clients, the client's own census of the
ship at that marker must match the server's: the same active chunk columns (the list Valkyrien Skies' renderer draws),
the same blocks (count and digest), no solid column left out of the active set, and the same shipyard box. Over the
whole run the server must have sent both players the same number of ship-data delta bytes on every tick, every
requested screenshot must exist, the host must have stopped cleanly and no wait may have timed out.

Usage: multiplayer-ship-columns-judge.py <report-dir> <host-name> <guest-name>
"""

import os
import re
import sys

CENSUS = re.compile(r"ship=(\d+) active=(\d+) blocks=(\d+) digest=(\w+) solidCols=(\d+) hidden=(\d+) shipBox=(\S+)")
SERVER = re.compile(r"SHIPCOLS-SERVER t=\d+ (ship=.*)")
CLIENT = re.compile(r"SHIPCOLS-CLIENT t=\d+ player=(\S+) (ship=.*)")
SERVER_COLUMNS = re.compile(r"SHIPCOLS-SERVER-COLUMNS t=\d+ ship=(\d+) columns=(\S*)")
CLIENT_COLUMNS = re.compile(r"SHIPCOLS-CLIENT-COLUMNS t=\d+ player=(\S+) ship=(\d+) columns=(\S*)")
CHECK = "SHIPCOLS-CHECK spawned"


def read(path):
    try:
        with open(path, encoding="utf-8", errors="replace") as handle:
            return handle.read().splitlines()
    except FileNotFoundError:
        return []


def before_check(lines):
    """The lines up to this log's CHECK marker (a chat line in every log), or all of them when it never came."""
    for index, line in enumerate(lines):
        if CHECK in line:
            return lines[:index]
    return lines


def census(match):
    ship, active, blocks, digest, solid, hidden, box = CENSUS.search(match).groups()
    return {"ship": int(ship), "active": int(active), "blocks": int(blocks), "digest": digest,
            "solidCols": int(solid), "hidden": int(hidden), "shipBox": box}


def main():
    report, host, guest = sys.argv[1:4]
    server_lines = read(os.path.join(report, "server.log"))
    logs = {host: read(os.path.join(report, "client-a.log")), guest: read(os.path.join(report, "client-b.log"))}
    results = []

    def check(ok, text):
        results.append(ok)
        print(("PASS " if ok else "FAIL ") + text)

    server = {}
    server_cols = {}
    for line in before_check(server_lines):
        found = SERVER.search(line)
        if found:
            entry = census(found.group(1))
            server[entry["ship"]] = entry
        found = SERVER_COLUMNS.search(line)
        if found:
            server_cols[int(found.group(1))] = found.group(2)
    spawned = sorted({int(n) for n in re.findall(r"test ship assembled: Valkyrien Skies ship (\d+)",
                                                  "\n".join(server_lines))})
    check(len(spawned) == 3, "three ships were spawned (VS ids %s)" % spawned)
    for player, lines in logs.items():
        client = {}
        client_cols = {}
        for line in before_check(lines):
            found = CLIENT.search(line)
            if found and found.group(1) == player:
                entry = census(found.group(2))
                client[entry["ship"]] = entry
            found = CLIENT_COLUMNS.search(line)
            if found and found.group(1) == player:
                client_cols[int(found.group(2))] = found.group(3)
        for ship in spawned:
            want = server.get(ship)
            have = client.get(ship)
            if want is None:
                check(False, "%s ship %d: the server took no census of her" % (player, ship))
                continue
            if have is None:
                check(False, "%s ship %d: the client does not hold her" % (player, ship))
                continue
            check(server_cols.get(ship) == client_cols.get(ship),
                  "%s ship %d: active columns %d on the client, %d on the server%s" % (
                      player, ship, have["active"], want["active"],
                      "" if server_cols.get(ship) == client_cols.get(ship) else " (missing on the client: %s)" % sorted(
                          set((server_cols.get(ship) or "").split(";")) - set((client_cols.get(ship) or "").split(";")))))
            check(have["blocks"] == want["blocks"] and have["digest"] == want["digest"],
                  "%s ship %d: blocks %d (%s) on the client, %d (%s) on the server" % (
                      player, ship, have["blocks"], have["digest"], want["blocks"], want["digest"]))
            check(have["hidden"] == 0,
                  "%s ship %d: %d of %d solid columns held on the client are not drawn" % (
                      player, ship, have["hidden"], have["solidCols"]))
            check(have["shipBox"] == want["shipBox"],
                  "%s ship %d: shipyard box %s on the client, %s on the server" % (
                      player, ship, have["shipBox"], want["shipBox"]))
        shots = [s for s in os.listdir(os.path.join(report, "screenshots"))
                 if s.endswith("-%s.png" % player)] if os.path.isdir(os.path.join(report, "screenshots")) else []
        check(len(shots) == len(spawned), "%s: %d of %d screenshots saved" % (player, len(shots), len(spawned)))

    # Every pass VS made that sent anything: a ship encoded for two players must carry the same delta to both.
    unequal = []
    one_player = 0
    passes = 0
    for line in server_lines:
        if "SHIPCOLS-DELTA" not in line:
            continue
        passes += 1
        per_ship = {}
        for player, body in re.findall(r"(\w+)\{([^}]*)\}", line.split(" sent=", 1)[1]):
            for ship, size in re.findall(r"(\d+):(\d+)B@", body):
                per_ship.setdefault(ship, {})[player] = int(size)
        for ship, sizes in per_ship.items():
            if len(sizes) < 2:
                one_player += 1
            elif len(set(sizes.values())) > 1:
                unequal.append("ship %s %s (%s)" % (ship, sizes, line.split("SHIPCOLS-DELTA", 1)[1].strip()[:200]))
    print("INFO %d delta passes sent anything; %d ship deltas went to one player only" % (passes, one_player))
    check(not unequal, "every ship delta VS encoded for both players was the same size for both (%d were not%s)"
          % (len(unequal), (": first " + unequal[0]) if unequal else ""))
    for line in server_lines:
        if "SHIPCOLS-CREATE" in line:
            print("INFO " + line.split("SHIPCOLS-CREATE", 1)[1].strip())

    summary = read(os.path.join(report, "processes.txt"))
    check("SERVER_STATUS=0" in summary, "the server stopped cleanly")
    timeouts = [line for line in summary if line.startswith("WAIT-TIMEOUT")]
    check(not timeouts, "no wait timed out%s" % (": " + "; ".join(timeouts) if timeouts else ""))
    for line in summary:
        if line.startswith(("WITHOUT_FIX", "FIX_INSTALLED")):
            print("INFO " + line)
    print("RESULT %d/%d" % (sum(results), len(results)))
    return 0 if all(results) else 1


if __name__ == "__main__":
    sys.exit(main())
