# ADR-0145: One Valkyrien Skies identity per player, and idempotent client ship removal

- Status: Proposed; implemented and qualified live on a dedicated server with two real clients, pending owner review.
- Date: 2026-10-31.
- Owning issue: none yet. The owner reported the defect from the 2026-10-30 two-player playtest and asked for an
  investigation, a fix and a pull request against `develop`; the pull request is the record until an issue is opened.
- Amends ADR-0001/ADR-0002 only for the three adapter-scoped Valkyrien Skies names below.

## Context

In the playtest the remote client (`ClassicRockMan__`) logged, after every death in `voidcraft:space` followed by a
respawn in the overworld and a `/tp` back to the host:

```
java.lang.IllegalArgumentException: Received ship create packet for already loaded ship?!
Received ship data delta for ship with unknown ID!   (hundreds of times, until he reconnected)
```

Both clients also logged `Removing ship id:N failed because it couldn't be found`, at the moment ships were despawned
with `/voidcraftdev ship despawn` and on some teleports. The host's server log shows `moved while colliding with
unloaded ships!` for the remote player for the whole of that time.

## Root cause

**Valkyrien Skies 2.4.11 gives every `Player` entity a random identity of its own.** Its `Player` mixin builds a
`MinecraftPlayer` wrapper in a field initializer: `vsPlayer = new MinecraftPlayer(this)`. The wrapper copies
`player.getUUID()` into a final field, and `hashCode` and `equals` compare that field. Field initializers run inside
the `Player` constructor right after `super(...)`, where `Entity`'s constructor has assigned
`Mth.createInsecureUUID(random)`. Only afterwards does the `Player` constructor's body call
`setUUID(UUIDUtil.getOrCreatePlayerUUID(profile))`. Each wrapper therefore holds a UUID that belongs to nobody. The
bytecode of both classes shows the order. In the live trace below, every packet to player B went to a UUID that was
not B's, and a different one after each respawn.

The server ship world tracks which ships each client holds per wrapper. VS's `MinecraftServer` mixin hands its
`setPlayers` the wrappers of the current player list at the start of every tick, and the chunk tracker diffs that set against the previous tick's.
A respawn (`PlayerList.respawn`) replaces the `ServerPlayer`, so the old wrapper "left" and a new, unequal one "joined":

1. The tracker drops everything the old wrapper watched **without sending a removal**, because it believes that player
   disconnected. The client's ship world is not reset by a respawn (it lives from login to disconnect), so the client
   keeps every ship.
2. The new wrapper is sent the empty create that greets a joining player. Once the player is near those ships again,
   it is sent each of them: **a create for a ship the client already holds**. VS's client throws on the first such
   ship and abandons the rest of that create, so every later ship in it is never added. The server then streams
   deltas for ships the client does not have (`unknown ID`), and they stay invisible until a reconnect. The client
   collides with ships the server does not think it has, so the server rejects its movement
   (`moved while colliding with unloaded ships!`).

A dimension change without a death keeps the same entity and wrapper, so it works. The baseline run below shows both.

**A second, independent VS behaviour: deleted ships are announced to every player.** The server's removal for a
player is that player's unwatched ships plus every ship deleted that tick, whether or not that player was ever sent it.
VS's client removes the ids in order and throws on the first one it does not hold, abandoning the rest. A batch like
`[6, 7, 8, 9]`, where only 9 was ever sent, leaves 9 on the client: a ghost ship the server has forgotten. Voidcraft's
`ship despawn all` and scenario cleanup delete several ships in one tick, which is what makes this common here.

Neither defect is Voidcraft's. Both are in Valkyrien Skies 2.4.11's own classes and vanilla's constructor order, and
before this change no Voidcraft source set a player's UUID, named a VS player wrapper or hooked a respawn. That
attribution comes from the pinned bytecode and from live traces taken with Voidcraft loaded. A VS-only live run was not
performed (see Limits). Voidcraft makes them frequent. Vacuum deaths in `voidcraft:space` respawn the player in another dimension,
and developer spawns and despawns create and delete many ships. The pinned version cannot be upgraded under ADR-0001
without the deliberate update flow, and no newer release was evaluated here.

## Decision

1. **Settle a wrapper's identity on first use** (`MinecraftPlayerIdentityMixin`, `VsPlayerContinuity.settledUuid`).
   The first time anything calls `getUuid()` on a wrapper, the wrapper replaces its copied UUID with the UUID its
   entity holds by then: the profile's. In the pinned class, `hashCode` and `equals` go through `getUuid()`, and the
   constructor never calls it, so no map has hashed the wrapper before the identity settles. After that it never
   changes. Old and new wrappers of one player are therefore equal, and a respawn is no longer a leave and a join.
2. **Carry the wrapper over a respawn** (`ServerPlayerVsIdentityMixin`, `VsPlayerContinuity.succeed/newest`). With
   identities equal, VS keeps the first wrapper it was given as the key of its maps and in its chunk-watcher sets.
   `MixinChunkMap.getPlayers` hands those out as chunk-update recipients, so a respawned player would otherwise be
   represented there by the removed entity, or by nobody once it is collected. At `ServerPlayer.restoreFrom` the old
   wrapper is linked to the new one. `getPlayer()`, `getPlayerEntityReference()` and `getForceWatchingShips()` of any
   wrapper answer from the newest one. This is the state a dimension change already has: one wrapper, live entity.
3. **Make a client removal idempotent** (`ShipObjectClientWorldRemoveMixin`, `VsClientShipRemovals`). A removal of a
   ship the client does not hold is skipped, so the rest of the removal is applied. The first skip of a session is
   logged at INFO with its reason, every one at DEBUG, and they are counted. A removal means "the client must not
   hold this ship", which is already true. Duplicate creates are deliberately **not** suppressed: after (1) and (2)
   one means the server's record and the client have diverged, and VS's error stays visible as a real fault.
4. Only three Valkyrien Skies names are permitted, all in the two VS adapters: `MinecraftPlayer` and `PlayerDuck` in
   `voidcraft-adapter-vs`, and `ShipObjectClientWorld` (a mixin target string only) in `voidcraft-adapter-vs-client`.
   Every other implementation package stays prohibited, and no VS type crosses the Ship API. The mixins are
   `required`, so a pin change that removes a target fails startup rather than silently dropping the fix. The
   contract tests fail the build first if the pinned bytecode stops matching the assumptions.

No packet, tick loop, timer or per-tick scan is added. Each identity question costs one volatile read after the first.
A respawn adds one link, and resolving a wrapper follows at most one link per respawn of that player that session.

## Qualification

- `VsPlayerContinuityTest` (9) and `VsClientShipRemovalsTest` (3) cover the decisions.
  `VsPlayerWrapperContractTest` (5) and `VsClientShipRemoveContractTest` (3) read the pinned jars' bytecode. They check
  that the wrapper copies its UUID at construction without asking its own identity. They check that identity is read
  only through `getUuid()`, and the entity and force-watched ships only through the methods the mixin answers. They
  check that `removeShip(long)` removes from the same set `getAllShips()` reads, and that the class is a
  `ClientShipWorld`.
- `scripts/multiplayer-ship-sync-smoke.sh` is the live check: a dedicated server and two real clients under Xvfb,
  judged by `scripts/multiplayer-ship-sync-judge.py`. Harness-only mixins log every ship create and remove the server
  sends each player and every one each client applies. Once a second each client logs what its ship world holds. At
  each check the judge compares each client's holdings with the server's sent record. The phases replay the playtest:
  ships spawned in space beside A, B suffocated in vacuum twice and `/kill`ed once (each time respawned in the
  overworld and `/tp`'d back), three never-seen overworld ships despawned in one tick, a dimension round trip without
  a death, and B's client stopped and started again, then dying once more.
  With `SHIP_SYNC_WITHOUT_FIX=1` the three mixins are taken out for the run. The results are recorded in
  [`verification/multiplayer-ship-sync/README.md`](../../verification/multiplayer-ship-sync/README.md).

## Limits

- The fix is in the mod on both sides. A server with it fixes the identity for every client. A client without it
  still aborts a removal batch at the first unknown id. Both ship in the one jar, so a matching install has both.
- It was qualified on the pinned Valkyrien Skies 2.4.11 and its core `1.1.0+cf208d8b56` only, under Xvfb with
  software rendering, on one machine. Real network latency between the two clients was not reproduced.
- VS still sends deleted-ship removals to players who never held the ship. They are now harmless, but they are still
  sent; the judge accepts them only for ships the server no longer has.
- Other upstream causes of a duplicate create, if any exist, are not masked: the error would still appear.
- The upstream attribution was not reproduced on a Valkyrien Skies-only instance. The repository's VS-only harness
  (`verification/issue-5-vs-lifecycle`) builds ships through a client using the assembler item, and has no respawn
  scenario. The mechanism is fixed by three classes, none of them Voidcraft's: VS's `MixinPlayer` field initializer,
  `MinecraftPlayer`'s constructor and `equals`, and vanilla's `Player` constructor. A respawn scenario in that harness
  is the way to confirm it upstream and report it to Valkyrien Skies.
