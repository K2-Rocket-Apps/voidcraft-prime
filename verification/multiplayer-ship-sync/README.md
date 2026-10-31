# Multiplayer ship synchronization: live evidence

The live check for [ADR-0145](../../docs/decisions/0145-one-valkyrien-skies-identity-per-player-and-idempotent-ship-removal.md):
a dedicated server and **two real development clients** under Xvfb, replaying the 2026-10-30 playtest that left the
remote client with duplicate ship creates, failed removals and unknown-ship deltas
([`docs/multiplayer-ship-sync.md`](../../docs/multiplayer-ship-sync.md)).

```bash
scripts/multiplayer-ship-sync-smoke.sh
```

```bash
SHIP_SYNC_TAG=before SHIP_SYNC_WITHOUT_FIX=1 scripts/multiplayer-ship-sync-smoke.sh
```

Reports go to `build/reports/runtime/ship-sync-<tag>/` and the judge's verdict to `judge.txt` there. The run needs about
6 GB of free memory and roughly 15 minutes. Do not run other Gradle work meanwhile: the harness compiles its witnesses
into the build outputs the server and clients run from.

## What the harness installs and removes

Four `.java.txt` files here are copied into the source tree for a run, with one line in each bootstrap and one entry
in each Valkyrien Skies mixin config. All of it is removed on exit (the configs are restored byte for byte from copies
taken first). None of it is ever part of the mod.

| File | Side | Logs |
|---|---|---|
| `ShipSyncSendWitnessMixin.java.txt` | server | `SHIPSYNC-SEND CREATE/REMOVE [ids] to=<uuid> wrapper=<identity> entity=<identity>`: every ship create and remove VS's server sends, through which player wrapper and entity |
| `ShipSyncServerWitness.java.txt` | server | `SHIPSYNC-SERVER`: each player's dimension, position, entity, wrapper and real UUID, once a second and on any tick one changes |
| `ShipSyncReceiveWitnessMixin.java.txt` | client | `SHIPSYNC-APPLY ADD/REMOVE id held=<bool>`: every add and remove the client's ship world is asked for |
| `ShipSyncClientWitness.java.txt` | client | `SHIPSYNC-CLIENT ... held=[ids]`: what the client's ship world holds, once a second |

Valkyrien Skies 2.4.11's own `playersToTrackedShips` stays empty, so the server's belief cannot be read from it. The
judge instead rebuilds, for each player, what the server has sent that client from the `SHIPSYNC-SEND` lines,
attributing each packet by the entity it went through (before the fix VS addressed players by random UUIDs).

## Phases

Players `ShipSyncA` and `ShipSyncB` start in creative at the same spot in `voidcraft:space`.
`gamerule doImmediateRespawn true` does the respawn click. The server path is the same `PlayerList.respawn`.

| Phase | What happens |
|---|---|
| `spawn` | An Endeavour and a Halcyon are spawned beside A |
| `vacuum` | Twice: B in survival with no helmet suffocates (`death.attack.voidcraft.vacuum`), respawns in the overworld, and is `/tp`'d back to A |
| `kill` | B is `/kill`ed in space, respawns in the overworld, and is `/tp`'d back |
| `despawn` | Three Endeavours spawned in the overworld, 600 m from everyone, then `ship despawn all`; a Halcyon and an Endeavour spawned beside A again |
| `travel` | B to the overworld by `/execute in ... tp` (no death), and back |
| `reconnect` | B's client stopped and started again, then the vacuum death and return once more |

## Assertions

At each of 13 checks, for both players: the client holds exactly what the server has sent it, and holds no ship of
a dimension it is not in. Over the whole run: neither client logged a duplicate create, a removal of an unknown ship,
or a delta for an unknown ship. The server addressed every ship packet to the player's own UUID, and never sent a
client a create for a ship it had already sent it. Every removal of a ship a client was never sent named a deleted
ship. The server stopped cleanly, and no wait timed out.

## Results (2026-10-31, this container: 4 cores, 15 GB, OpenJDK 17.0.20.1, Mesa software rendering)

| Run | Verdict | Evidence |
|---|---|---|
| Without the fix (`SHIP_SYNC_WITHOUT_FIX=1`) | **58/67**, 9 FAIL | [`evidence/judge-before.txt`](evidence/judge-before.txt) |
| With the fix | **67/67** | [`evidence/judge-fixed.txt`](evidence/judge-fixed.txt) |

Without the fix, B's client still held the space ships 4 and 5 (later 9 and 10) in the overworld after each of the four
respawns. It received a create for them on each return, and the Render thread logged `Received ship create packet for
already loaded ship?!`, the playtest's error, four times (each logs two lines, so the judge counts 8). Both clients logged
`Removing ship id:6/7/8 failed` when three ships neither had been sent were despawned. The server sent B's packets to a
different random UUID after each respawn. The dimension round trip without a death was correct in both runs: only a
respawn broke it.

With the fix, B's client received `REMOVE 4, 5` (`held=true`) at each respawn and `ADD 4, 5` (`held=false`) on each
return. Every packet went to B's own UUID. The despawn's `REMOVE [4, 5, 6, 7, 8]` was applied in full: 6, 7 and 8 were
skipped with one INFO line on each client. No client logged any of the three errors.

`evidence/` keeps, per run, the server trace (`SHIPSYNC-SEND`, changes, phases, deaths, joins, deletions) and each
client's trace (`SHIPSYNC-APPLY`, holdings, checks, errors), cut from the full logs. Earlier runs during the
investigation used previous witness revisions and are not kept.

## What it does not show

- A real network between the clients: both connect over loopback to one machine. The playtest's remote player was on a
  tunnel with real latency.
- An integrated server with a LAN guest, which is what the playtest used. The dedicated server takes the same
  `PlayerList.respawn` and Valkyrien Skies server paths, but the host's own client was not part of this run.
- Valkyrien Skies alone: the upstream attribution is from the pinned bytecode (ADR-0145, Limits).
- Frame times or hardware rendering: Xvfb with software OpenGL.
