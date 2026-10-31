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

SERVER_LINE = re.compile(r"SHIPSYNC-SERVER t=(\d+) player=(\S+) uuid=(\S+) dim=(\S+) pos=\S+ .* all=\[([^\]]*)\]")
SEND_LINE = re.compile(r"SHIPSYNC-SEND (CREATE|REMOVE) \[([^\]]*)\] to=(\S+) wrapper=(\d+) entity=(\S+)")
ENTITY = re.compile(r" entity=(\d+) ")
JOINED = re.compile(r"(\S+) joined the game")
CLIENT_LINE = re.compile(r"SHIPSYNC-CLIENT t=(\d+) player=(\S+) dim=(\S+) pos=\S+ held=\[([^\]]*)\]")
CHECK = re.compile(r"SHIPSYNC-CHECK (\S+)")
ERRORS = {
    "duplicate create": "Received ship create packet for already loaded ship",
    "delta for an unknown ship": "Received ship data delta for ship with unknown ID",
}
# Valkyrien Skies announces every deleted ship to every player, and its client prints this (and carries on) for one
# it never held. That is expected; it is a fault only when the ship still exists on the server (ADR-0145).
FAILED_REMOVE = re.compile(r"^\[(\d\d:\d\d:\d\d)\].*Removing ship id:(\d+) failed because it couldn't be found")
STAMP = re.compile(r"^\[(\d\d:\d\d:\d\d)\]")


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

    # The server's belief of what each client holds, rebuilt from every create and remove it sent that client: what
    # Valkyrien Skies 2.4.11 would itself have to know to stay in step with it.
    server = lines(report / "server.log")
    names_by_uuid = {}
    names_by_entity = {}
    ship_dims = {}
    foreign = set()
    dims = {}
    sent = {}
    tracked = {}
    server_at_check = {}
    stale = []
    order = []
    redundant = []
    unsent = []
    existing = []
    existing_at = []
    for line in server:
        match = SERVER_LINE.search(line)
        if match:
            existing.append(ids(match.group(5)))
            stamp = STAMP.search(line)
            if stamp:
                existing_at.append((stamp.group(1), existing[-1]))
            names_by_uuid[match.group(3)] = match.group(2)
            entity = ENTITY.search(line)
            if entity:
                names_by_entity[entity.group(1)] = match.group(2)
            dims[match.group(2)] = match.group(4)
            if match.group(2) in sent:
                tracked[match.group(2)] = (match.group(4), frozenset(sent[match.group(2)]), "packets")
            continue
        # Only the server thread's own lines: on an integrated host the same log also carries the host client's chat.
        match = JOINED.search(line)
        if match and "Server thread" in line and "[Server]" not in line and "SHIPSYNC" not in line:
            sent[match.group(1)] = set()
            tracked[match.group(1)] = (dims.get(match.group(1), "?"), frozenset(), "packets")
            continue
        match = SEND_LINE.search(line)
        if match:
            # By the entity the packet went through: before ADR-0145 Valkyrien Skies addressed a player by a random
            # per-entity UUID, so the UUID alone would not say who received it.
            name = names_by_entity.get(match.group(5).split("(")[0]) or names_by_uuid.get(match.group(3), match.group(3))
            if match.group(3) not in names_by_uuid:
                foreign.add((name, match.group(3)))
            belief = sent.setdefault(name, set())
            shipped = ids(match.group(2))
            if match.group(1) == "CREATE":
                # Valkyrien Skies only creates a ship for a player in that ship's dimension.
                for ship in shipped:
                    ship_dims.setdefault(ship, dims.get(name, "?"))
                if belief & shipped:
                    redundant.append(f"create {sorted(belief & shipped)} to {name}")
                belief |= shipped
            else:
                if shipped - belief:
                    # Valkyrien Skies announces a deleted ship to every player, including ones never sent it
                    # (ADR-0145); that is allowed only for a ship the server no longer has, which is checked below.
                    unsent.append((name, frozenset(shipped - belief), len(existing)))
                belief -= shipped
            if "(removed)" in match.group(5) or match.group(5) == "collected":
                stale.append((name, match.group(1), match.group(5)))
            tracked[name] = (dims.get(name, "?"), frozenset(belief), "packets")
            continue
        match = CHECK.search(line)
        if match and "[Server]" in line and "Server thread" in line:
            label = match.group(1)
            if label not in server_at_check:
                order.append(label)
                server_at_check[label] = dict(tracked)

    # Each client's holding, per check marker (the marker reaches its log as a chat line).
    client_at_check = {}
    failed_removes = {}
    error_counts = {}
    witness_counts = {}
    for who, name in zip("ab", names):
        held = None
        per_check = {}
        counts = {key: 0 for key in ERRORS}
        witnessed = 0
        removes = []
        for line in lines(report / f"client-{who}.log"):
            if line.startswith("CLIENT-START"):
                held = None
            for key, needle in ERRORS.items():
                if needle in line:
                    counts[key] += 1
            failed = FAILED_REMOVE.search(line)
            if failed:
                removes.append((failed.group(1), int(failed.group(2))))
            match = CLIENT_LINE.search(line)
            if match and match.group(2) == name:
                witnessed += 1
                held = (match.group(3), ids(match.group(4)))
                continue
            match = CHECK.search(line)
            if match and "[CHAT]" in line:
                per_check.setdefault(match.group(1), held)
        client_at_check[name] = per_check
        failed_removes[name] = removes
        error_counts[name] = counts
        witness_counts[name] = witnessed

    for name in names:
        check(witness_counts[name] > 0, f"{name}'s client witness reported", f"{witness_counts[name]} lines")
    check(any(SERVER_LINE.search(line) for line in server), "the server witness reported")
    check(bool(order), "the run reached at least one check", ", ".join(order))
    # A run with no ships proves nothing: every comparison would hold trivially.
    for name in names:
        spawned = client_at_check[name].get("spawn")
        check(spawned is not None and len(spawned[1]) >= 2, f"{name}'s client held the spawned ships at the spawn check",
              f"{sorted(spawned[1]) if spawned else 'no report'}")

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

    # Whatever the server believes, a client must not keep a ship of a dimension it has left: that is the ghost a
    # silently dropped record leaves behind (it collides with it, and is later sent it again).
    for label in order:
        for name in names:
            holding = client_at_check[name].get(label)
            if holding is None:
                continue
            client_dim, held = holding
            elsewhere = sorted(ship for ship in held if ship_dims.get(ship, client_dim) != client_dim)
            check(not elsewhere, f"{label}: {name}'s client holds no ship of another dimension",
                  f"in {client_dim}, holds {[f'{ship}@{ship_dims[ship]}' for ship in elsewhere]}" if elsewhere else "")

    for name in names:
        for key, count in error_counts[name].items():
            check(count == 0, f"{name}'s client logged no {key}", f"{count} lines")
        # The ship a failed remove names must already be gone from the server: the first server witness line at or
        # after the failure (same machine, same clock) no longer lists it.
        live = []
        for stamp, ship in failed_removes[name]:
            after = next((ships for at, ships in existing_at if at >= stamp), frozenset())
            if ship in after:
                live.append(f"{ship} at {stamp}")
        check(not live, f"{name}'s client failed to remove only ships the server had deleted",
              "; ".join(live) if live else f"{len(failed_removes[name])} announcements of deleted ships")

    check(not foreign, "the server addressed every ship packet to the player's own UUID",
          "; ".join(f"{name} as {uuid}" for name, uuid in sorted(foreign)[:6]))
    check(not redundant, "the server sent no create for a ship it had already sent that client",
          "; ".join(redundant[:6]) + (f" (+{len(redundant) - 6} more)" if len(redundant) > 6 else ""))
    # A remove of a ship a client was never sent must name ships the server deleted: the next witness line after it
    # no longer lists them. Anything else would be the server forgetting what it told that client.
    live = []
    for name, shipped, at in unsent:
        after = existing[at] if at < len(existing) else frozenset()
        if shipped & after:
            live.append(f"{sorted(shipped & after)} to {name}")
    check(not live, "every remove of a ship a client was never sent named a deleted ship",
          "; ".join(live) if live else f"{len(unsent)} deletion announcements to players who never held the ship")
    if stale:
        print(f"NOTE {len(stale)} ship packets went out through the wrapper of a removed player entity; first: "
              f"{stale[0]}")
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
