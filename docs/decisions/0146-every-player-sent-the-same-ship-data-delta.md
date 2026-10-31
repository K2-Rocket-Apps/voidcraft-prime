# ADR-0146: Every player tracking a ship is sent the same ship-data delta

- Status: Proposed; implemented, reviewed by one independent agent (its findings fixed and re-verified by execution);
  live qualification is recorded in the verification README; pending owner review.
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

The server ship world's network pass, `Et.i()`, runs every tick. (The same logic exists un-inlined in `ER.h()` and
`Fs.a()`, but nothing calls them, in the mod jar and in the standalone core artifact alike.)

```
for each player:
    buffer = new
    for each ship the player tracks (not one whose create went this tick):
        buffer.writeLong(ship.id)
        tree = deltaMapper.valueToTree(ship.data)
        codec.diff(ship.encoder.memory, tree, buffer)     # Fq.a(Fs.b, tree, buffer)
        ship.encoder.memory = tree                        # Fs.b = tree
    send(buffer, player)
for each player with ships it newly tracks:
    send(create(ship.asShipDataCommon() for each), player)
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

**The encoder's memory can also be stale for everyone.** It moves only when the ship is diffed for some player, and a
create does not reset it. A ship that changed while nobody tracked her (a match ship staged in an arena nobody is near,
any ship left alone and then built on, damaged or rebuilt) keeps an old tree while her create carries the current one.
The next pass then diffs her arrivals from the old tree onto the current one. Growth alone hides this (a client's
columns are a set, so duplicated adds collapse); a positional remove, whose value the codec omits, takes out the wrong
column. This one affects even a single player returning to such a ship.

How it was found: the in-process ADR-0127 qualification paired one sender with one receiver, so it could not see an
encoder shared by two. A first witness on `ER.h()` never fired, because that method is dead; the live pass is the
inlined `Et.i()`. The stale-memory case was found by the independent review of the first revision, which applied the
fan-out to every arrival of a tick and so made it worse there.

## Decision

1. **Diff every player of a ship from the tree her encoder held when the pass began, once per ship**
   (`VsShipDeltaFanOutMixin` on `Et.i()`, `ShipDeltaFanOut`). The mixin wraps the pass's one codec call. The codec is
   one object shared by every ship (`Eq$a.a()`), and the call site does not see which encoder its old tree came from,
   so `ShipDeltaFanOut` matches trees by identity within the pass: an old tree that an earlier encode in this pass
   produced resolves to the baseline that encode started from. The first player's diff of a ship is made by the
   engine's own codec, and its bytes are written for every later player of her in the pass; within a pass every
   player's tree of a ship is built from the same, unchanged ship data, so their diffs are equal. The engine's store
   of the new tree runs unchanged.
2. **Reset a ship's encoder whenever she is sent whole.** The mixin wraps the create path's one
   `ServerShipInternal.asShipDataCommon()` call in `Et.i()` and sets her encoder's memory to
   `deltaMapper.valueToTree(ship.b)`, exactly as `Es.<init>` builds it when she loads. Creates are sent after the delta
   loop with nothing changing the ship in between, so the reset holds what every client of hers now holds: those just
   sent her create, and those just sent the delta to the same state. The other create the pass builds, the empty one
   that greets a joining player, carries no ship.
3. The pass's bookkeeping is cleared when the pass begins and ends, and holds only that pass's trees and bytes. It runs
   on the server thread, inside the pass.
4. Valkyrien Skies names permitted in production, in `voidcraft-adapter-vs` only: the codec interface `Fq`, the encoder
   `Fs`, the server ship `Es`, `ServerShipInternal`, `ShipDataCommon` and `ShipData`, each named by a wrapped call or
   by the reset, and the pass's own class `Et`, the mixin's target, which its `@Mixin` string names (the source gate
   counts string literals). The injections are required, so a Valkyrien Skies pin
   that moves a call fails startup rather than quietly returning the defect; `VsShipDeltaFanOutContractTest` fails the
   build first, against the mod jar's own classes.

No packet, tick loop or timer is added. Per pass and tracked ship, the engine made one diff per player; this makes one
diff per ship and copies its bytes to the other players, plus an identity-map lookup and insert per encode. Before,
players after the first were usually diffed between equal trees, which the codec short-circuits; now they are not
diffed at all. A create now also builds one tree of the ship, as loading her does. The trees and bytes of a pass are
held until it ends. None of this was measured separately.

## Qualification

- `ShipDeltaFanOutTest` (6) runs `ShipDeltaFanOut.diff` itself with the pinned codec, encoder memory and client
  receiver, driven the way `Et.i()` drives them, with one codec shared by two ships growing from the real assembly
  plate into the Strake's measured 42 columns: without the fan-out the second player never holds the whole hull; with
  it three players hold both ships exactly as the server does and are sent identical bytes every tick; one player is
  sent byte-for-byte what the engine sends alone; a player created mid-growth is updated from its create on; a ship
  that grew while nobody tracked her and then lost columns is held whole by two players who arrived in one tick (and
  is not, without the reset); and each pass diffs each ship once, from where her encoder stood.
- Two seeded defects were each caught: diffing from the encoder's own memory (4 of 6 tests fail) and skipping the
  reset (the stale-memory test fails).
- `VsShipDeltaFanOutContractTest` (5) reads `Et.class` and `Es.class` from the Valkyrien Skies mod jar: `Et.i()` has
  one codec diff, whose old tree is the ship's own encoder's memory, one store of the new tree and one send per player,
  repeated per player; after the sends, one `asShipDataCommon()` call feeds the only create that carries ships, and
  nothing moves an encoder afterwards; `Es.<init>` builds her encoder from `deltaMapper.valueToTree(Es.b)`; every encoder
  shares one codec; the encoder's memory is a public, writable `Object`.
- `scripts/multiplayer-ship-columns-smoke.sh` is the live check: two real clients under Xvfb, on a dedicated server or
  with client A hosting its own world opened to LAN (the default, as the owner hosted), judged by
  `scripts/multiplayer-ship-columns-judge.py`. Both players stand on fresh ground for each spawn; B spawns an Endeavour,
  A a Strake and B a second Strake, as in the report. Each ship is checked fifteen seconds after she is built, with
  both players beside her: each client's census of her (active columns, solid columns not drawn, shipyard box) must
  equal the server's; each client's first create of her must have carried fewer columns than she ended with, so the
  run cannot pass without exercising the defect; and a witness on `Et.i()` must show players diffed for the same ships
  sent the same bytes (length and CRC32). Each client then photographs her from about 80 m, still in range.
  `SHIP_COLUMNS_WITHOUT_FIX=1` takes the mixin out for the run. The results are in
  [`verification/multiplayer-ship-columns/README.md`](../../verification/multiplayer-ship-columns/README.md).

## Limits

- Qualified on the pinned Valkyrien Skies 2.4.11 (mod jar build of core `1.1.0+cf208d8b56`) only, under Xvfb with
  software rendering, on one machine over loopback, with two players.
- A client that already holds a ship drawn without columns is not repaired by this change until it is sent her whole:
  ships spawned before the fix was installed need a re-create (leave her range and return, or reconnect).
- In every live run, with and without the fix, both clients held the same blocks of a Strake as each other and a few
  fewer than the server at her check. That is not a per-player difference and is not this defect; it is left for its
  own investigation.
- The upstream attribution was not reproduced on a Valkyrien Skies-only instance. The mechanism is in VS's own
  `Et.i()` and `ShipObjectServer`, and any VS ship whose `ShipData` changes after two players received her create is
  affected; reporting it to Valkyrien Skies is the way to have it fixed at the source.
- There is no owning GitHub issue yet (AGENTS.md asks for one); the owner's request in the session is the mandate,
  and the pull request is the record.
