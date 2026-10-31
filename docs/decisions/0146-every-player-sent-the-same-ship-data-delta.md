# ADR-0146: Every player tracking a ship is sent the same ship-data delta

- Status: Proposed; implemented and qualified live on a dedicated server and on a LAN-hosted world with two real
  clients, pending owner review.
- Date: 2026-10-31.
- Owning issue: none yet. The owner reported the defect from a 2026-10-31 two-player session and asked for a
  reproduction in Minecraft, the root cause, a fix and a pull request against `develop`; the pull request is the
  record until an issue is opened.
- Amends ADR-0001/ADR-0002 only for the one adapter-scoped Valkyrien Skies name below.

## Context

The owner hosted from their own game (a singleplayer world opened to LAN, the guest joining through a tunnel). The
guest spawned an Endeavour and each of them a USS Strake beside the players. On the host's screen most of the ships
had chunk-sized pieces missing (whole 16×16 columns of the hull, from deck to roof); the guest saw them whole. It had
happened several times, and only with two players. The host's log held nothing but Valkyrien Skies' harmless
`Removing ship id:5 failed` (ADR-0145).

## Root cause

**Valkyrien Skies 2.4.11 sends a ship's data changes correctly only to the first player its network pass reaches.**

A client draws a ship by walking her *active chunk columns* (`ShipData.activeChunksSet`), and frustum-culls her by her
boxes; columns outside that list are not drawn even when the client holds their blocks (VS's
`MixinLevelRendererVanilla.vs$addShipVisibleChunks`; ADR-0127 met the same rule). A client gets a ship's `ShipData`
whole in her create packet, and every later change as a positional JSON patch.

The server ship world's network pass, as the mod jar ships it (`Et.i()`; the standalone core artifact on the build
classpath has the same logic un-inlined in `ER.h()` and `Fs.a()`, which a live server never enters), runs every
tick:

```
for each player:
    buffer = new
    for each ship the player tracks (not one whose create went this tick):
        buffer.writeLong(ship.id)
        tree = deltaMapper.valueToTree(ship.data)
        codec.diff(ship.encoder.memory, tree, buffer)     # Fq.a(Fs.b, tree, buffer)
        ship.encoder.memory = tree                        # Fs.b = tree
    send(buffer, player)
```

`ship.encoder` (`ShipObjectServer.d`) is **one per ship**, shared by every player. The first player in the pass is
diffed from the tree the encoder held, which is what their client holds, and the encoder's memory moves to the new
tree. Every later player is diffed from *that* tree, which their client never received: they are sent nothing when
nothing else changed, and when the order of players changes between ticks, a patch made against a state they do not
hold. Positional patches on a list applied to the wrong list add and remove the wrong entries.

A Voidcraft spawn makes this visible every time. The supported assembler builds a 7×7 plate first (twelve columns),
both players are sent her create while she is that plate, and the hull's blocks are committed over the next ticks:
the Endeavour grows to 20 columns and a Strake to 42. That growth reaches a client only as deltas. The first player in
the pass draws her whole; the other keeps the plate's twelve columns (in the live run below, once 18 and then twelve
again) and draws only the blocks that stand in them. Leaving the ship's range and coming back, or reconnecting, sends
a fresh create and hides the defect until the next spawn or rebuild.

The defect is Valkyrien Skies', in its pinned core; Voidcraft only makes it common. Which player is first depends on
VS's player set; in the owner's session it was the guest, so the host saw the holes. **It happens on a dedicated
server as well**: a LAN host is not involved.

How it was found: the in-process ADR-0127 qualification paired one sender with one receiver, so it could not see an
encoder shared by two. A first fix hooked `ER.h()` from the core artifact; witnesses showed that method never runs
in a live server and that `Et.i()` holds the inlined pass. The live record below is from the real call site.

## Decision

1. **Diff every player of a ship from the tree her encoder held when the pass began** (`VsShipDeltaFanOutMixin` on
   `Et.i()`, `ShipDeltaFanOut`). The mixin wraps the pass's one codec call and replaces the old tree it is given. The
   codec is one object shared by every ship (`Eq$a.a()`), and the call site does not see which encoder the old tree
   came from, so `ShipDeltaFanOut` matches trees by identity within the pass: an old tree that an earlier encode in
   this pass produced is answered with the baseline that encode started from; any other old tree is its own answer.
   The engine builds a fresh tree for every player and ship, so no tree of this pass can be another ship's or another
   pass's. The engine's codec and its store of the new tree run unchanged. One player: the bytes are the engine's.
2. The pass's bookkeeping is cleared when the pass begins and ends, and holds only that pass's trees. It runs on the
   server thread, inside the pass.
3. One Valkyrien Skies name is permitted in production, in `voidcraft-adapter-vs`: the codec interface
   `org.valkyrienskies.core.impl.shadow.Fq`, the type of the wrapped call. `Et` is named only as a mixin target string.
   The mixin's injections are required, so a Valkyrien Skies pin that moves the call fails startup rather than quietly
   returning the defect. `VsShipDeltaFanOutContractTest` fails the build first, against the mod jar's own classes.

No packet, tick loop or timer is added. Each encode gains one identity-map lookup and one insert; the engine already
builds a tree and a diff per player and ship, which this does not change. Its cost was not measured separately.

## Qualification

- `ShipDeltaFanOutTest` (5) drives the pinned codec, encoder memory and client receiver the way `Et.i()` does, with one
  codec shared by two ships growing from the real assembly plate into the Strake's measured 42 columns:
  without the fan-out the second player never holds the whole hull; with it three players hold both ships exactly as
  the server does and were sent identical bytes every tick; one player is sent byte-for-byte what the engine sends
  alone; a player created mid-growth is updated from its create on; and the baselines are per ship and per pass.
- `VsShipDeltaFanOutContractTest` (3) reads `Et.class` and `Es.class` from the Valkyrien Skies mod jar: `Et.i()` has
  one codec diff, whose old tree is the ship's own encoder's memory, one store of the new tree and one send per
  player, repeated per player; every encoder shares one codec; the encoder's memory is a public, writable `Object`.
- `scripts/multiplayer-ship-columns-smoke.sh` is the live check: two real clients under Xvfb, on a dedicated server or
  with client A hosting its own world opened to LAN (the default, as the owner hosted), judged by
  `scripts/multiplayer-ship-columns-judge.py`. Both players stand on fresh ground for each spawn; B spawns an Endeavour,
  A a Strake and B a second Strake, as in the report. Each second, the server and each client take the same census of
  every ship from their own level: active columns, blocks and their digest, solid columns not drawn, shipyard box. At
  the check every client must match the server ship by ship; a witness on `Et.i()` logs, per pass, each player's
  diffed ships and bytes. Each client then photographs each ship from one vantage point. `SHIP_COLUMNS_WITHOUT_FIX=1`
  takes the mixin out for the run. The results are in
  [`verification/multiplayer-ship-columns/README.md`](../../verification/multiplayer-ship-columns/README.md).

## Limits

- Qualified on the pinned Valkyrien Skies 2.4.11 (mod jar build of core `1.1.0+cf208d8b56`) only, under Xvfb with
  software rendering, on one machine over loopback, with two players.
- A client that already holds a ship drawn without columns is not repaired by this change until it receives a delta:
  ships spawned before the fix was installed need a re-create (leave her range and return, or reconnect).
- The upstream attribution was not reproduced on a Valkyrien Skies-only instance. The mechanism is in VS's own
  `Et.i()` and `ShipObjectServer`, and any VS ship whose `ShipData` changes after two players received her create is
  affected; reporting it to Valkyrien Skies is the way to have it fixed at the source.
- There is no owning GitHub issue yet (AGENTS.md asks for one); the owner's request in the session is the mandate,
  and the pull request is the record.
