# Multiplayer ship synchronization

How Valkyrien Skies keeps each client's set of ships in step with the server, what went wrong in the 2026-10-30
two-player playtest, what Voidcraft changes, and how to check it. The decision record is
[ADR-0145](decisions/0145-one-valkyrien-skies-identity-per-player-and-idempotent-ship-removal.md).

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
| `Removing ship id:N failed because it couldn't be found` | A remove for a ship this client never held. The rest of that remove packet was dropped. |

On the host, the server logged `<player> moved while colliding with unloaded ships!` for that player, because the
client collided with ships the server believed it did not have.

The cause is upstream, in Valkyrien Skies 2.4.11. Its wrapper for a player copies the entity's UUID while the
entity is still under construction, before vanilla sets the real one. As a result each `Player` entity gets a random
identity of its own. A respawn creates a new `ServerPlayer`, so Valkyrien Skies saw the player leave (it dropped its
record without sending removes) and a stranger join (it sent everything again). Separately, Valkyrien Skies announces
every deleted ship to every player, and its client gave up a remove packet at the first ship it did not hold.
Voidcraft makes both common: vacuum deaths respawn players in the overworld, and `ship despawn all` and scenario
cleanup delete several ships at once.

## What Voidcraft changes

All three changes are mixins in the Valkyrien Skies adapters (ADR-0145):

- `MinecraftPlayerIdentityMixin`: a player wrapper answers with the player's real UUID, settled the first time it
  is asked.
- `ServerPlayerVsIdentityMixin`: at a respawn the old wrapper is linked to the new one, so everything Valkyrien Skies
  stored about the player reaches the live entity.
- `ShipObjectClientWorldRemoveMixin`: a remove of a ship the client does not hold is skipped, and the rest of the
  packet applies. The first skip logs once at INFO on `voidcraft/vs-ship-sync`; later skips log at DEBUG.

A duplicate create is still reported as Valkyrien Skies reports it. After this change it would mean a real
divergence, so it should not be hidden.

## Checking it

`scripts/multiplayer-ship-sync-smoke.sh` runs a dedicated server and two real development clients under Xvfb. It
replays the playtest: ships in space, vacuum deaths, `/kill`, a multi-ship despawn, a dimension round trip and a
reconnect. Its temporary witnesses (in `verification/multiplayer-ship-sync/`) log every create and remove the server
sends each player and what each client's ship world holds. `scripts/multiplayer-ship-sync-judge.py` prints PASS/FAIL
for each comparison and for each error kind above. `SHIP_SYNC_WITHOUT_FIX=1` takes the three mixins out for the run,
for a before-and-after. It needs about 6 GB of free memory and roughly 15 minutes, and it shares Gradle's build
outputs, so run nothing else under Gradle meanwhile. The last results are in
[`verification/multiplayer-ship-sync/README.md`](../verification/multiplayer-ship-sync/README.md).

## Diagnosing a future playtest

- Ask for **both** `latest.log` files. The server's (or the host's, for an integrated server) carries the ship
  spawns and deletions, the deaths and teleports, and `moved while colliding with unloaded ships!`. The client's
  carries Valkyrien Skies' errors.
- A skipped remove of a deleted ship, on `voidcraft/vs-ship-sync` at INFO, is expected and harmless.
- A `Received ship create packet for already loaded ship?!` after this change is a new defect. Note what the player
  did just before (death, teleport, portal, dimension change, reconnect, a ship spawned or deleted), and run the smoke
  script with a phase that does the same.
