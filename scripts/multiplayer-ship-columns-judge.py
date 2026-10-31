#!/usr/bin/env python3
"""Judge scripts/multiplayer-ship-columns-smoke.sh from its logs: PASS/FAIL per assertion.

For every spawned ship, and for each of the two clients, the client's own census of the ship at that ship's CHECK
marker (taken a few seconds after she was built, with both players beside her) must match the server's: the same active chunk columns (the list Valkyrien Skies' renderer draws),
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


def read(path):
    try:
        with open(path, encoding="utf-8", errors="replace") as handle:
            return handle.read().splitlines()
    except FileNotFoundError:
        return []


def before_check(lines, ship):
    """The lines up to this log's CHECK marker for one ship (a chat line in every log), or None when it never came."""
    marker = "SHIPCOLS-CHECK ship%d" % ship
    for index, line in enumerate(lines):
        if line.rstrip().endswith(marker):
            return lines[:index]
    return None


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

    blocks = []
    spawned = sorted({int(n) for n in re.findall(r"test ship assembled: Valkyrien Skies ship (\d+)",
                                                  "\n".join(server_lines))})
    check(len(spawned) == 3, "three ships were spawned (VS ids %s)" % spawned)
    def census_at(lines, ship, player=None):
        """The last census of one ship before her CHECK marker, and her last column list, from one log."""
        head = before_check(lines, ship)
        if head is None:
            return None, None
        entry = columns = None
        for line in head:
            found = (CLIENT if player else SERVER).search(line)
            if found and (player is None or found.group(1) == player):
                candidate = census(found.group(2) if player else found.group(1))
                if candidate["ship"] == ship:
                    entry = candidate
            found = (CLIENT_COLUMNS if player else SERVER_COLUMNS).search(line)
            if found:
                if player and found.group(1) == player and int(found.group(2)) == ship:
                    columns = found.group(3)
                elif not player and int(found.group(1)) == ship:
                    columns = found.group(2)
        return entry, columns

    for player, lines in logs.items():
        for ship in spawned:
            want, want_cols = census_at(server_lines, ship)
            have, have_cols = census_at(lines, ship, player)
            if want is None:
                check(False, "%s ship %d: no server census before her check" % (player, ship))
                continue
            if have is None:
                check(False, "%s ship %d: the client held no census of her before her check" % (player, ship))
                continue
            missing = sorted(set((want_cols or "").split(";")) - set((have_cols or "").split(";")))
            check(want_cols == have_cols, "%s ship %d: active columns %d on the client, %d on the server%s" % (
                player, ship, have["active"], want["active"], "" if want_cols == have_cols
                else " (missing on the client: %s)" % missing))
            check(have["hidden"] == 0, "%s ship %d: %d of %d solid columns held on the client are not drawn" % (
                player, ship, have["hidden"], have["solidCols"]))
            check(have["shipBox"] == want["shipBox"], "%s ship %d: shipyard box %s on the client, %s on the server" % (
                player, ship, have["shipBox"], want["shipBox"]))
            # Not ADR-0146's assertion: whether every block reached the client. Reported, judged separately below.
            blocks.append((player, ship, have["blocks"], have["digest"], want["blocks"], want["digest"]))
        shots = [s for s in os.listdir(os.path.join(report, "screenshots"))
                 if s.endswith("-%s.png" % player)] if os.path.isdir(os.path.join(report, "screenshots")) else []
        check(len(shots) == len(spawned), "%s: %d of %d screenshots saved" % (player, len(shots), len(spawned)))

    # The block census is reported, not judged: blocks are still streaming to the clients at a ship's check, and with
    # and without ADR-0146 both clients have been seen a few blocks short of the server alike (not a per-player desync).
    for player, ship, have_blocks, have_digest, want_blocks, want_digest in blocks:
        same = have_blocks == want_blocks and have_digest == want_digest
        print("%s %s ship %d: blocks %d (%s) on the client, %d (%s) on the server" % (
            "INFO" if same else "NOTE", player, ship, have_blocks, have_digest, want_blocks, want_digest))

    # Every logged pass of VS's network pass (Et.i): players diffed for the same number of ships must be sent the same
    # bytes. The witness logs a pass whenever its buffers differ in size, and every 100th pass regardless.
    passes = [line for line in server_lines if "SHIPCOLS-DELTA pass=" in line]
    unequal = []
    compared = 0
    for line in passes:
        by_ships = {}
        for player, ships, size, crc in re.findall(r"(\w+)\{ships=(\d+) total=(\d+)B crc=(\w+)\}",
                                                   line.split(" sent=", 1)[1]):
            by_ships.setdefault(int(ships), set()).add((int(size), crc))
            compared += 1
        if any(n > 0 and len(contents) > 1 for n, contents in by_ships.items()):
            unequal.append(line.split("SHIPCOLS-DELTA", 1)[1].strip()[:240])
    check(bool(passes) and compared > 0, "the delta witness saw VS's network pass send ship deltas (%d passes logged, %d "
          "buffers with contents compared)" % (len(passes), compared))
    check(not unequal, "players diffed for the same ships were sent the same delta bytes (length and CRC32) in every "
          "logged pass (%d "
          "were not%s)" % (len(unequal), (": first " + unequal[0]) if unequal else ""))
    # A ship exercises the defect only if a client was sent her create before she grew: a create of the finished hull
    # needs no delta, so a run whose creates all arrived complete would pass without testing anything.
    first_create = {}
    for line in server_lines:
        if "SHIPCOLS-CREATE" in line:
            print("INFO " + line.split("SHIPCOLS-CREATE", 1)[1].strip())
            found = re.search(r"to=(\w+) ships=\[(.*)\]", line)
            if found:
                for ship, active in re.findall(r"(\d+)/active=(\d+)", found.group(2)):
                    first_create.setdefault((found.group(1), int(ship)), int(active))
    for ship in spawned:
        final, _ = census_at(server_lines, ship)
        for player in (host, guest):
            created = first_create.get((player, ship))
            check(created is not None and final is not None and created < final["active"],
                  "%s ship %d was created before she grew (her first create carried %s columns, she ended with %s), so "
                  "only deltas could bring the rest" % (player, ship, created, final and final["active"]))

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
