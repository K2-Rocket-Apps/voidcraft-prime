# Multiplayer ship synchronization

How Valkyrien Skies keeps each client's set of ships in step with the server, what went wrong in the 2026-10-30
two-player playtest, what Voidcraft changes, and how to check it. The decision record is
[ADR-0145](decisions/0145-one-valkyrien-skies-identity-per-player-across-respawns.md).

## How a client learns about ships

Valkyrien Skies' server keeps, per player, which ships that player's client has been sent. When the player comes
within the ship load distance of a ship in their dimension, the client is sent a **create**. When they go out of
range or change dimension, it is sent a **remove**. While the ship is held, it is sent **deltas** (transforms and data
changes). The client's ship world lives from login to disconnect. A respawn or a dimension change does not reset it,
so the server's per-player record must be exact.

## The playtest failure

The remote client logged, after each death in `voidcraft:space` followed by a respawn in the overworld and a `/tp`
back to the host:

| Client log line | What it means |
|---|---|
| `Received ship create packet for already loaded ship?!` (logged as an uncaught Render-thread exception) | The server sent a ship this client already held. The rest of that create packet was dropped. |
| `Received ship data delta for ship with unknown ID!` (hundreds) | Deltas for the ships that create packet never added. They are invisible until a reconnect. |
| `Removing ship id:N failed because it couldn't be found` | Noise: Valkyrien Skies announces every deleted ship to every player, and its client prints this for one it never held, then carries on. |

On the host, the server logged `<player> moved while colliding with unloaded ships!` for that player, because the
client collided with ships the server believed it did not have.

The cause is upstream, in Valkyrien Skies 2.4.11. Its wrapper for a player copies the entity's UUID while the
entity is still under construction, before vanilla sets the real one. As a result each `Player` entity gets a random
identity of its own. A respawn creates a new `ServerPlayer`, so Valkyrien Skies saw the player leave (it dropped its
record without sending removes) and a stranger join (it sent everything again). Voidcraft makes this common: vacuum
deaths respawn players in the overworld.

## What Voidcraft changes

Two mixins in the Valkyrien Skies adapter (ADR-0145):

- `ServerPlayerVsIdentityMixin`: at a respawn (`restoreFrom` on the same connection), the new player's wrapper takes
  the old one's identity, and the old wrapper is linked to the new one.
- `MinecraftPlayerIdentityMixin`: every wrapper answers from the newest one in its chain. Everything Valkyrien Skies
  stored about the player therefore reaches the live entity. The identity settles on the player's real UUID the
  first time it is asked.

A duplicate create is still reported as Valkyrien Skies reports it. After this change it would mean a real
divergence, so it should not be hidden. The `Removing ship ... couldn't be found` stack traces still appear when
ships a player never saw are deleted; they are harmless.

## Checking it

`scripts/multiplayer-ship-sync-smoke.sh` runs a dedicated server and two real development clients under Xvfb. It
replays the playtest: ships in space, vacuum deaths, `/kill`, a multi-ship despawn, a dimension round trip and a
reconnect. Its temporary witnesses (in `verification/multiplayer-ship-sync/`) log every create and remove the server
sends each player and what each client's ship world holds. `scripts/multiplayer-ship-sync-judge.py` prints PASS/FAIL
for each comparison and for each error kind above. `SHIP_SYNC_HOST=integrated` has client A host its own world opened
to LAN, as the playtest did, instead of a dedicated server. `SHIP_SYNC_WITHOUT_FIX=1` takes the two mixins out for the run,
for a before-and-after. It needs about 6 GB of free memory and roughly 15 minutes, and it shares Gradle's build
outputs, so run nothing else under Gradle meanwhile. The last results are in
[`verification/multiplayer-ship-sync/README.md`](../verification/multiplayer-ship-sync/README.md).

## Diagnosing a future playtest

- Ask for **both** `latest.log` files. The server's (or the host's, for an integrated server) carries the ship
  spawns and deletions, the deaths and teleports, and `moved while colliding with unloaded ships!`. The client's
  carries Valkyrien Skies' errors.
- `Removing ship id:N failed because it couldn't be found` right after ships were despawned or a scenario stopped is
  expected and harmless. If it names a ship that still exists, that is a real divergence.
- A `Received ship create packet for already loaded ship?!` after this change is a new defect. Note what the player
  did just before (death, teleport, portal, dimension change, reconnect, a ship spawned or deleted), and run the smoke
  script with a phase that does the same.
