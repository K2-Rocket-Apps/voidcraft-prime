# ADR-0145: One Valkyrien Skies identity per player across respawns

- Status: Proposed; implemented and qualified live on a dedicated server with two real clients, pending owner review.
- Date: 2026-10-31.
- Owning issue: none yet. The owner reported the defect from the 2026-10-30 two-player playtest and asked for an
  investigation, a fix and a pull request against `develop`; the pull request is the record until an issue is opened.
- Amends ADR-0001/ADR-0002 only for the two adapter-scoped Valkyrien Skies names below.

## Context

In the playtest the remote client (`ClassicRockMan__`) logged, after every death in `voidcraft:space` followed by a
respawn in the overworld and a `/tp` back to the host:

```
java.lang.IllegalArgumentException: Received ship create packet for already loaded ship?!
Received ship data delta for ship with unknown ID!   (hundreds of times, until they reconnected)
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

**`Removing ship id:N failed because it couldn't be found` is noise, not a desync.** The server's removal for a player
is that player's unwatched ships plus every ship deleted that tick, whether or not that player was ever sent it. VS's
client `removeShip(long)` catches the exception for an id it does not hold, prints it to stderr, and the loop goes on
to the next id. Its bytecode wraps the whole body in a `catch (Exception)`, and the baseline trace shows ids 6, 7 and
8 each failing and then the next being applied. So nothing is stranded. Voidcraft's `ship despawn all` and scenario
cleanup delete several ships at once, which is why the line is common here. (A first revision of this change also
suppressed it on the client; independent review showed it changed nothing but the log, and it was removed.)

The defect is not Voidcraft's. It is in Valkyrien Skies 2.4.11's own classes and vanilla's constructor order, and
before this change no Voidcraft source set a player's UUID, named a VS player wrapper or hooked a respawn. That
attribution comes from the pinned bytecode and from live traces taken with Voidcraft loaded. A VS-only live run was not
performed (see Limits). Voidcraft makes them frequent. Vacuum deaths in `voidcraft:space` respawn the player in another dimension,
and developer spawns and despawns create and delete many ships. The pinned version cannot be upgraded under ADR-0001
without the deliberate update flow, and no newer release was evaluated here.

## Decision

1. **Continue a respawned player's identity by construction** (`ServerPlayerVsIdentityMixin`,
   `VsPlayerContinuity.succeed`). `PlayerList.respawn` builds the new `ServerPlayer`, gives it the old one's
   connection and then calls `restoreFrom(old)`, all before the new player joins the list VS reads at the start of
   the next tick. So nothing has hashed the new wrapper yet. At `restoreFrom` the new wrapper adopts the old wrapper's
   identity, so the two are equal whatever UUID either entity held. That covers an integrated host whose save holds
   another account's UUID, and a wrapper asked for its identity while still under construction. To a VS respawn
   becomes what a dimension change already is: the same player. A `restoreFrom` between players on different
   connections is not a respawn and is left alone.
2. **Resolve every wrapper through the newest** (`MinecraftPlayerIdentityMixin`, `VsPlayerContinuity.newest`). With
   identities equal, VS keeps the first wrapper it was given as the key of its maps and in its chunk-watcher sets.
   `MixinChunkMap.getPlayers` hands those out as chunk-update recipients, so a respawned player would otherwise be
   represented there by the removed entity, or by nobody once it is collected. The old wrapper is linked to the new
   one at `restoreFrom`. `getPlayer()`, `getPlayerEntityReference()` and `getForceWatchingShips()` of any wrapper
   answer from the newest one, before the original body could dereference a removed entity. A link is never
   overwritten and never makes a cycle, and a walked chain is shortened.
3. **Settle a wrapper's UUID to its entity's on first use** (`VsPlayerContinuity.settledUuid`). The first `getUuid()`
   takes the UUID the entity holds by then (the profile's, or the one its save loaded), so packets, logs and VS's UDP
   mapping name the real player. In the pinned class `hashCode` and `equals` go through `getUuid()`, no other method
   reads the field, and the constructor asks neither. Equality across respawns does not depend on this step;
   step 1 provides it.
4. Only two Valkyrien Skies names are permitted, both in `voidcraft-adapter-vs`: `MinecraftPlayer` and `PlayerDuck`.
   Every other implementation package stays prohibited, and no VS type crosses the Ship API. The mixins are
   `required`, so a pin change that removes a target fails startup instead of silently dropping the fix.
   `VsPlayerWrapperContractTest` fails the build first if the pinned bytecode stops matching the assumptions above.
5. Duplicate creates are not suppressed. After this change one would mean a real divergence between the server's
   record and the client, and VS's error stays visible.

No packet, tick loop or timer is added. `getUuid()` is modified with `@ModifyReturnValue`: no allocation, and one
volatile read after the first call, on VS's per-tick chunk-tracking loops. `getPlayer()` and the other two entity
getters are `@Inject`s at their head. Each allocates a `CallbackInfoReturnable` per call and reads the successor
chain, which is one hop once walked. Their cost was not measured; the live runs below were not timed for it.

## Qualification

- `VsPlayerContinuityTest` (11) covers settling, adoption across respawns (including an entity UUID that differs from
  the old wrapper's), resolution through a chain, shortening, and refusing an overwrite, a back-link and a self-link.
  `VsPlayerWrapperContractTest` (5) reads the pinned jar's bytecode. It checks that the wrapper copies its UUID at
  construction without asking its own identity, and that identity is read only through `getUuid()`. It checks that
  the entity is read only through `getPlayer()` and `getPlayerEntityReference()`, and that `getDimension`,
  `getPosition`, `getPlayerState` and `isAdmin` all go through `getPlayer()`. It checks that force-watched ships are
  read only through their getter, and that `PlayerDuck` hands out the wrapper.
- `scripts/multiplayer-ship-sync-smoke.sh` is the live check: two real clients under Xvfb, either on a dedicated
  server or with client A hosting its own world opened to LAN (`SHIP_SYNC_HOST=integrated`, the playtest's setup).
  It is judged by `scripts/multiplayer-ship-sync-judge.py`. Harness-only mixins log every ship create and remove the
  server sends each player and every one each client applies. Once a second each client logs what its ship world
  holds. At each check the judge compares each client's holdings with the server's sent record, and requires that no
  client holds a ship of a dimension it is not in. The phases replay the playtest: ships spawned in space beside A,
  B suffocated in vacuum twice and `/kill`ed once (each time respawned in the overworld and `/tp`'d back), three
  never-seen overworld ships despawned in one tick, a dimension round trip without a death, and B's client stopped
  and started again, then dying once more. `SHIP_SYNC_WITHOUT_FIX=1` takes the two mixins out for the run. The
  results are in [`verification/multiplayer-ship-sync/README.md`](../../verification/multiplayer-ship-sync/README.md).

## Limits

- The fix is server-side in effect: the server's record of each client is what it corrects. Clients need the same mod
  version only because Voidcraft requires it anyway.
- It was qualified on the pinned Valkyrien Skies 2.4.11 and its core `1.1.0+cf208d8b56` only, under Xvfb with software
  rendering, on one machine over loopback. Real network latency between the two clients was not reproduced.
- VS still announces deleted ships to players who never held them, and still prints a stack trace for each. That is
  harmless, and the judge accepts it only for ships the server no longer has.
- Other upstream causes of a duplicate create, if any exist, are not masked: the error would still appear.
- The upstream attribution was not reproduced on a Valkyrien Skies-only instance. The repository's VS-only harness
  (`verification/issue-5-vs-lifecycle`) builds ships through a client using the assembler item, and has no respawn
  scenario. The mechanism is fixed by three classes, none of them Voidcraft's: VS's `MixinPlayer` field initializer,
  `MinecraftPlayer`'s constructor and `equals`, and vanilla's `Player` constructor. A respawn scenario in that harness
  is the way to confirm it upstream and report it to Valkyrien Skies.
- There is no owning GitHub issue yet (AGENTS.md asks for one); the owner's request in the session is the mandate,
  and the pull request is the record.
