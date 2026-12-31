# ADR-0146: The appearance tool: per-cell looks stored with the chunk and drawn by the chunk mesher

- **Status:** Proposed, 2026-10-31, for the owner's review with the pull request that adds the appearance tool.
- **Decision date:** 2026-10-31
- **Issue:** none. The owner asked for the feature directly ("Block Appearance & Area Customization Tool"); there is no
  approved issue to link, and the pull request says so.
- **Builds on:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md) (module boundaries, server authority, the
  command path), [ADR-0001](0001-toolchain-vs-physics-baseline.md) (the pinned Fabric API, whose data attachment API this uses),
  [ADR-0123](0123-match-sides-crew-gated-consoles-and-side-claims.md) D5 (the match block guard, which this respects).
- **Leaves to others:** carrying looks across `ship copy`, hangar launches and Valkyrien Skies assembly (blocks that
  move to a new position lose their look); Sodium's own chunk mesher (see D4); a survival cost for a look.

## Context

The owner wants players to change how the blocks of a ship they have already built look, one block or a whole area at
a time, without changing a single block: the block underneath keeps its identity, collision, hitbox, health, components
and every system reading it. Looks must survive restarts, be the same for every player, follow a flying Valkyrien Skies
ship, cost nothing where nobody uses them, and never stall the server however large the area.

Three questions decide the design: where a look is stored, how it reaches clients, and where it is drawn.

## Decision

### D1. A look is a per-cell record, `(original block, appearance state)`, stored with the chunk

`ChunkAppearances` holds a chunk column's records keyed by `ChunkCellKey` (x and z in the low byte, the signed y above),
interned so a wall restyled as one block holds one record. It is a persistent Fabric data attachment on the
`LevelChunk` (`voidcraft:block_appearances`), so it is saved and loaded with the chunk's own NBT, costs a chunk nothing
until a player restyles a cell of it, and is removed when its last record goes. Its save format is a palette plus one
int array, decoded leniently: a record whose block no longer exists (a mod was removed) is dropped alone.

A ship's blocks live in her shipyard chunks, which are ordinary chunks of the same level, so a ship's looks are stored
the same way, with no Valkyrien Skies type and no ship identity anywhere in this feature. The shipyard position is
ship-local and does not change when she flies, so a look follows her for free.

Rejected: a block entity per restyled block (it cannot be added to vanilla or other mods' blocks, and ADR-0002 and the
owner both rule out ticking block entities for this); a world-wide `SavedData` keyed by position (it grows with the
world rather than with loaded chunks and has no natural moment to send a client what it can see); replacing the block
with a "cosmetic" block (it changes identity, which is exactly what must not change).

### D2. The original block keeps a record honest

A record is drawn only while its cell holds the block it was made for. On the server, `LevelChunk.setBlockState` drops
the record when the cell becomes a *different* block, so a new block never inherits another's look. A cell that
becomes air or fluid keeps its record, so a hull holed by damage and repaired with the same block looks as it did
(the owner: no interference with damage or repairs); a block a player breaks on purpose loses its record
(`PlayerBlockBreakEvents.AFTER`). The client applies the same test when it draws, so a record can never restyle a block
it was not made for even when a write bypasses `setBlockState`.

### D3. The server decides every change; the client only asks

The server issues a visit number on join, world change and respawn. The panel sends `voidcraft:appearance_request_v2`
with the visit from when it opened, followed by the operation, block registry id, selection, filter and limit.
`AppearanceEdit` wraps the strict, versioned `AppearanceRequestCodec` body. The server checks the visit on receipt
and again on the game thread. The server re-reads every block and, per cell, refuses what cannot be
restyled (anything not drawn as a baked model: air, fluids, chests, invisible blocks), what the filter excludes, and what
the player may not change (spawn protection, the world border, adventure mode, a match's guarded blocks). It is the only
writer of records. One player has one request at a time.

Creative players and operators (permission level 2) may restyle any block they may build on, the selection's anchor up
to 64 m away. Everyone else may restyle only ships' blocks, the clicked or anchor block within 8 m: restyling terrain
(stone worn as glass) would be x-ray for every player, and a selection anchored on a ship stays in her shipyard, which
holds only ships' blocks. Reach is measured to where a ship's block is now, through her live frame (the same locator
the orientation dialog uses). The server fires no block-break or block-use event for a restyle, so a claim mod that
works only through those events is not consulted; that is why survival is limited to ships.

A selection is an anchor plus how far it reaches along each of the six grid directions, cut to a box or an ellipsoid
(`AppearanceSelection`). Single blocks, extents, a radius limited to chosen directions, and two corners all reduce to it,
so the client's count and preview walk exactly the cells the server will, in the same nearest-first order. A selection
is at most 131,072 cells and 96 blocks from its anchor along an axis.

### D4. The chunk mesher draws the look; nothing else is told

`RenderChunkRegion.getBlockState` answers a restyled cell with the appearance (with every property the real block shares
by name copied onto it, so stairs keep their facing and doors still open). Everything the mesher reads goes through the
region, the cell's own model and its neighbours' culling and ambient occlusion alike, so a restyled block is drawn
exactly as the block it looks like. Nothing but the mesher reads a region, so collision, outlines, block entities and
every simulation keep the real block. One more mixin keeps a restyled block's own block entity on the mesh, because the
mesher decides that from the state the region hands it, and its own fluid for the same reason (a waterlogged
stair worn as a full block keeps its water).

Valkyrien Skies meshes a ship's chunks with the same vanilla dispatcher and the same region class (its
`MixinViewAreaVanilla` only creates the render chunks), so ships need nothing extra. The region captures the nine
columns' views when it is made on the main thread; a region made while the client knows of no record and shows no
preview gets no window, and the mesher pays one null check per block read. `@ModifyReturnValue` allocates nothing on
that path.

Sodium replaces the vanilla mesher with its own and is not on this repository's classpath, so it is not covered; under
Sodium the looks are stored and synchronised but not drawn. That is a named gap, not a silent one.

### D5. Clients are told per chunk, behind the chunk

`voidcraft:appearance_chunk` carries a column's records by network id with a palette (`AppearanceChunkCodec`, at most
16,384 cells and 4,096 palette entries a payload, so the largest is 163 KB). The server sends a column's snapshot right
behind the chunk itself, from `ServerPlayer.trackChunk` — which every chunk a player is sent passes through, a ship's
shipyard chunks included, because Valkyrien Skies' watch tasks call the same `ChunkMap.updateChunkTracking`. The first
payload of a snapshot replaces what the client held for the column, and a column with no record is sent one empty
replacement, so nothing outlives the copy it described. The client applies it as it arrives and does not forget a
column when the chunk packet is handled, because Valkyrien Skies may hold a ship's chunk packet back until the ship is
known and replay it after the snapshot; it forgets a column only on the forget packet and everything on a respawn. The
snapshot is not gated on the client having registered the channel: the mod is required on both sides, and the chunks
sent as a player joins go out before that registration arrives. A tick's changes are coalesced into one delta per chunk,
sent to `PlayerLookup.tracking`, which Valkyrien Skies extends to a ship's watchers; a delta for a column the client
was never sent is ignored.

### D6. Large selections are spread over ticks within one shared budget

`AppearanceSweep` walks one request nearest cell first, resuming where it stopped; `AppearanceSweepScheduler` runs every
player's sweep within one server-wide budget of 16,384 cells visited and 2,048 blocks changed a tick, sharing it in
turn. The cost of the feature therefore never grows with how many players use it at once, and a 131,072-cell request
takes at most about 3 seconds of changes. Each changed cell costs a watcher 8 bytes, so a sweep sends each watcher at
most about 16 KB a tick while it runs. A sweep is cancelled when its player leaves or changes dimension. Building a
request's nearest-first order sorts at most 131,072 packed offsets once, on the server thread. The client rebuilds only the sections a change touched, plus a neighbour only when the cell
is on their shared face.

### D7. Modules

The selection, sweep and scheduler are pure (`voidcraft-model`), and so are the two wire codecs (`voidcraft-contract`);
both are unit tested without a game. Records, the attachment, the service and the server mixins are in
`voidcraft-adapter-fabric`; the client store, the panel, the outline and the mesher mixins are in
`voidcraft-adapter-fabric-client`. No module names a Valkyrien Skies type for this feature except the client's outline,
which draws a selection on a ship through `VsClientShipTransforms` as other client renderers do.

## Consequences

- A look is cosmetic by construction: it is a record beside the block, read only by the mesher.
- Each restyled cell costs about 16 bytes of map and 8 bytes on the wire; a chunk with none costs nothing.
- A block moved to a new position (ship assembly, `ship copy`, a hangar launch, a piston) arrives with its own look; a
  record left at a position that becomes air stays dormant until the same block is placed there again.
- Breaking particles and the item a block drops are the real block's.
- A waterlogged block keeps its water: the mesher's fluid read for a restyled cell is the real block's.
- Survival players restyle ships only; creative players and operators restyle anything they may build on.
- Under Sodium, looks are not drawn (D4).

## Verification

- `AppearanceSelectionTest`, `AppearanceSweepTest` (model), `AppearanceCodecsTest` (contract), `AppearanceStoreTest`
  (records, merge rules, save and wire round trips against real Minecraft blocks) and `ClientAppearancesTest` (what the
  mesher is told) run on every build.
- `verification/appearance-tool/capture.sh` is the real-client acceptance described in
  [`docs/appearance-tool.md`](../appearance-tool.md).
