# Multiplayer ship synchronization: live evidence

The live check for [ADR-0145](../../docs/decisions/0145-one-valkyrien-skies-identity-per-player-across-respawns.md):
**two real development clients** under Xvfb, replaying the 2026-10-30 playtest. That playtest left the remote client
with duplicate ship creates, ghost ships and unknown-ship deltas ([`docs/multiplayer-ship-sync.md`](../../docs/multiplayer-ship-sync.md)).
The check runs either on a dedicated server, or the way the playtest was hosted: client A opens its own world and
publishes it to LAN, and client B joins it.

```bash
scripts/multiplayer-ship-sync-smoke.sh
```

```bash
SHIP_SYNC_HOST=integrated scripts/multiplayer-ship-sync-smoke.sh
```

```bash
SHIP_SYNC_TAG=before SHIP_SYNC_WITHOUT_FIX=1 scripts/multiplayer-ship-sync-smoke.sh
```

Reports go to `build/reports/runtime/ship-sync-<tag>/` and the judge's verdict to `judge.txt` there. A run needs about
6 GB of free memory and roughly 15 minutes. Do not run other Gradle work meanwhile, and do not edit the script while it
runs (bash reads it as it goes): the harness compiles its witnesses into the build outputs the server and clients run
from.

## What the harness installs and removes

The `.java.txt` files here are copied into the source tree for a run, with one line in each bootstrap and one entry in
each Valkyrien Skies mixin config. All of it is removed on exit, and the configs are restored byte for byte from copies
taken first. None of it is ever part of the mod. If a run is killed with `SIGKILL` (or its machine restarts), the
cleanup does not run: `git status` then shows the bootstrap and mixin-config lines and the copied witnesses, and
`git checkout --` of those four files plus deleting the copies restores the tree.

| File | Side | Logs or does |
|---|---|---|
| `ShipSyncSendWitnessMixin.java.txt` | server | `SHIPSYNC-SEND CREATE/REMOVE [ids] to=<uuid> wrapper=<identity> entity=<identity>`: every ship create and remove VS's server sends, through which player wrapper and entity |
| `ShipSyncServerWitness.java.txt` | server | `SHIPSYNC-SERVER`: each player's dimension, position, entity, wrapper and real UUID, once a second and on any tick one changes |
| `ShipSyncReceiveWitnessMixin.java.txt` | client | `SHIPSYNC-APPLY ADD/REMOVE id held=<bool>`: every add and remove the client's ship world is asked for |
| `ShipSyncClientWitness.java.txt` | client | `SHIPSYNC-CLIENT ... held=[ids]`: what the client's ship world holds, once a second |
| `ShipSyncHostWitness.java.txt` | host client (`SHIP_SYNC_HOST=integrated`) | clicks through 1.20.1's experimental-settings prompt for a world with a datapack dimension, publishes the world to LAN (in offline mode, because development clients carry no Mojang session; the playtest's players had real accounts), and runs the scenario's console lines on the integrated server |

Valkyrien Skies 2.4.11's own `playersToTrackedShips` stays empty, so the server's belief cannot be read from it. The
judge instead rebuilds, for each player, what the server has sent that client, from the `SHIPSYNC-SEND` lines. Each
packet is attributed by the entity it went through: before the fix, VS addressed players by random UUIDs.

## Phases

Players `ShipSyncA` and `ShipSyncB` start in creative at the same spot in `voidcraft:space`.
`gamerule doImmediateRespawn true` does the respawn click; the server path is the same `PlayerList.respawn`. In
integrated mode the world is a fresh flat world made by a dedicated server that is stopped at once, then opened by A.

| Phase | What happens |
|---|---|
| `spawn` | An Endeavour and a Halcyon are spawned beside A |
| `vacuum` | Twice: B in survival with no helmet suffocates (`death.attack.voidcraft.vacuum`), respawns in the overworld, and is `/tp`'d back to A |
| `kill` | B is `/kill`ed in space, respawns in the overworld, and is `/tp`'d back |
| `despawn` | Three Endeavours spawned in the overworld, 600 m from everyone, then `ship despawn all`; a Halcyon and an Endeavour spawned beside A again |
| `travel` | B to the overworld by `/execute in ... tp` (no death), and back |
| `reconnect` | B's client stopped and started again, then the vacuum death and return once more |

## Assertions

At each of 13 checks, for both players:
- the client holds exactly what the server has sent it;
- the client holds no ship of a dimension it is not in.

Over the whole run:
- both clients held the spawned ships at the spawn check, so a run without ships cannot pass;
- neither client logged a duplicate create or a delta for an unknown ship;
- every `Removing ship ... couldn't be found` a client printed named a ship the server had already deleted (VS
  announces deletions to every player; that is expected);
- the server addressed every ship packet to the player's own UUID;
- the server never sent a client a create for a ship it had already sent it;
- every removal of a ship a client was never sent named a deleted ship;
- the server or host stopped cleanly, and no wait timed out.

## Results (2026-10-31, this container: 4 cores, 15 GB, OpenJDK 17.0.20.1, Mesa software rendering)

| Run | Verdict | Evidence |
|---|---|---|
| Dedicated server, without the fix (`SHIP_SYNC_WITHOUT_FIX=1`) | **62/69**, 7 FAIL | [`evidence/judge-before.txt`](evidence/judge-before.txt) |
| Dedicated server, with the fix | **69/69** | [`evidence/judge-fixed.txt`](evidence/judge-fixed.txt) |
| Integrated host opened to LAN, without the fix | **62/69**, 7 FAIL | [`evidence/judge-integrated-before.txt`](evidence/judge-integrated-before.txt) |
| Integrated host opened to LAN, with the fix | **69/69** | [`evidence/judge-integrated-fixed.txt`](evidence/judge-integrated-fixed.txt) |

The same seven FAILs occur without the fix on both hosts, and they are the playtest's symptoms:
- After each of the four respawns, B's client still held the space ships in the overworld.
- B received a create for those ships on each return, and logged `Received ship create packet for already loaded
  ship?!` four times (each logs two lines, so the judge counts 8).
- The server addressed B by a different random UUID after each respawn.
- The dimension round trip without a death was correct in every run: only a respawn broke it.

With the fix, at each respawn B's client received `REMOVE` for the space ships (`held=true`), and on each return an
`ADD` (`held=false`). Every packet went to B's own UUID, and neither client logged a duplicate create or an
unknown-ship delta.

In every run, with and without the fix, each client printed `Removing ship id:N failed because it couldn't be found`
three times. That happened when the three overworld ships neither had been sent were despawned. It is VS announcing a
deletion to every player, the client carries on, and the judge checks that each such line names a deleted ship.

`evidence/` keeps, per run, the server trace (`SHIPSYNC-SEND`, changes, phases, deaths, joins, deletions) and each
client's trace (`SHIPSYNC-APPLY`, holdings, checks, errors), cut from the full logs. The without-fix dedicated run was
taken with the harness before two later fixes: the wait for each client's first report, and developer commands for a
host's client. Neither affects a dedicated run's ships or packets. Earlier runs during the investigation used previous
witness revisions and are not kept.

## What it does not show

- A real network between the clients: both connect over loopback to one machine. The playtest's remote player came in
  through a tunnel with real latency.
- Online-mode authentication. The integrated host publishes in offline mode, and the dedicated server runs with
  `online-mode=false`.
- Valkyrien Skies alone: the upstream attribution is from the pinned bytecode (ADR-0145, Limits).
- Frame times or hardware rendering: Xvfb with software OpenGL.
