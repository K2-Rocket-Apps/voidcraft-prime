# The appearance tool

Build a ship with the blocks that do the work, then change how she looks. The **Appearance Tool**
(`voidcraft:appearance_tool`, in the Voidcraft and Tools creative tabs) makes placed blocks *look like* other blocks
and changes nothing else: the block underneath keeps its identity, collision, hitbox, health, components, power,
atmosphere, damage and repair behaviour, and every Voidcraft system keeps reading it. Looks are saved with the world,
the same for every player, and fly with a Valkyrien Skies ship. The design is
[ADR-0146](decisions/0146-block-appearance-tool.md).

There is no cosmetic block and no way to place a look on empty space: a block has to be placed first.

## Using it

| Action, holding the tool | What it does |
|---|---|
| Right-click a block | Opens the panel for that block. |
| Right-click a block with a block in your off hand | That block looks like the off-hand block at once. |
| Sneak + right-click a block | Gives that block its own look back. |
| Left-click a block | Marks corner **A** (cyan outline). The tool never breaks a block. |
| Sneak + left-click a block | Marks corner **B** (amber outline). |
| Right-click the air | Opens the panel on the box between A and B. |

The tool takes priority over a block's own right-click, so a door, a console or a chest can be restyled without
opening it.

## The panel

The panel never pauses the game and keeps the middle of the screen clear, so the selection's outline and the preview
can be watched in the world while it is open.

**Looks like** (left): every block that can be worn, from Minecraft, Voidcraft and any other mod, shown as an
inventory grid of item icons. Tabs narrow it to *Voidcraft*, *Vanilla*, *Mods* or *Carried* (the blocks in your
inventory); the search field matches a block's name or id. Click a block to choose it; the chosen block is shown at
the bottom.

**Which blocks** (right): the block the selection is measured from, and how far it reaches.

- **Block**: only the clicked block.
- **Box**: how many blocks to reach in each direction, set independently. On the ground the directions are Up, Down,
  North, South, East and West; aboard a ship they are her own sides: Dorsal, Ventral, Bow, Stern, Port and Stbd
  (starboard), the same sides the orientation dialog and the Helm use, so "up" is her deck's up however she is turned.
- **Radius**: one distance, in the directions switched on (any combination of the six), so a selection can grow up
  only, sideways only, or down and to port.
- **Corners**: the box between corner A and corner B. *Set A* and *Set B* make the clicked block a corner.

Box and Radius can be a **Box** or an **Ellipsoid** (only the blocks inside the rounded shape that fits the box).

- **Every block / Only <block>**: restyle everything in the selection, or only blocks of the same kind as the one the
  selection is measured from, so a hull's plating changes and her consoles do not.
- **Limit**: change at most this many blocks, nearest the measured block first (*All* changes everything selected).
  The steppers take a click for one, Shift-click for ten, or the mouse wheel.

The panel counts the cells selected and the blocks that will change, from the blocks your client holds.
**Preview** draws the result in the world behind the panel; only you see it and nothing changes until **Apply**.
**Restore** gives every selected block its own look back. Closing the panel clears the preview.

A selection is at most 131,072 blocks and 96 blocks from its measured block along an axis. The panel says so when a
selection is too large.

**Who may restyle what.** In Creative, or as an operator (permission level 2), you may restyle any block you may
build on, with the measured block up to 64 m away. Everyone else may restyle **ships' blocks only**, with the clicked or
measured block within 8 m, as for building: restyling the ground (stone worn as glass) would show every player the ores
and caves beneath it. A selection measured from a ship's block stays inside her shipyard, which holds nothing but
ships' blocks.

## What the server decides

The panel only asks. The server re-reads every block and changes only blocks that:

- are drawn as a block model (not air, fluids, invisible blocks, or blocks drawn entirely by their block entity, such as
  chests);
- you may change: not under spawn protection, inside the world border, not in Adventure mode, not held by a live
  match ([ADR-0123](decisions/0123-match-sides-crew-gated-consoles-and-side-claims.md) D5), and (outside Creative)
  aboard a ship;
- pass the filter.

It reports what it did above the hotbar, including how many blocks were protected or unloaded. A large selection is
applied over several ticks within one server-wide budget (16,384 blocks visited and 2,048 changed a tick, shared by
every player), with its progress shown above the hotbar, so it never stalls the server. One player has one selection
running at a time.

A worn look follows the real block's own state where the two share a property: logs keep their axis, stairs their
facing and shape, and a door worn as another door still opens.

## When the block changes

- Replaced by a **different** block: the look is dropped, so a new block never inherits it.
- **Destroyed** by damage, an explosion or a command (it becomes air or fluid): the look is kept, and when the same block
  is placed back (a repair) it looks as it did.
- **Broken by a player**: the look goes with it.
- **Moved** to another position (Valkyrien Skies assembly, `ship copy`, a hangar launch, a piston): the block arrives
  with its own look.

## Limits and known gaps

- **Sodium.** Looks are drawn by the vanilla chunk mesher. Sodium replaces it, so with Sodium installed looks are saved
  and synchronised but not drawn. Not verified with Sodium; no Sodium code is included.
- Breaking particles, the block's item and its drops are the real block's.
- A block entity renderer of the real block (a console's screen, a viewscreen) still draws on top of the look.
- A waterlogged block keeps its water whatever it looks like.
- Claim and protection mods are honoured only as far as they act through spawn protection or the world border: the
  server never fires block-break or block-use events for a restyle. Outside Creative the tool is limited to ships
  (above) for that reason. Restyling another crew's hull as glass outside a match shows her interior, as breaking it
  would; a live match guards both sides' ships.
- Looks cost nothing in survival, and any block in the registry can be worn.
- A large restyle sends each player watching it up to 2,048 changed cells a tick, about 16 KB a tick, until it
  finishes, and every chunk a player is sent is followed by a small snapshot of its looks (an empty one, about 30
  bytes, where it has none).

## For developers

- Pure parts: `dev.voidcraft.model.appearance` (`AppearanceSelection`, `AppearanceSweep`, `AppearanceSweepScheduler`,
  `ChunkCellKey`) and `dev.voidcraft.contract.appearance` (the two wire codecs).
- Server: `dev.voidcraft.adapter.fabric.appearance` (`AppearanceService`, `ChunkAppearances`, the attachment
  `voidcraft:block_appearances`, `LevelChunkAppearanceMixin`, `ServerPlayerTrackChunkMixin`).
- Client: `dev.voidcraft.adapter.fabric.client.appearance` and the mixins `RenderChunkRegionAppearanceMixin`,
  `RebuildTaskAppearanceMixin` and `ClientPacketListenerAppearanceMixin`.
- The server sends `voidcraft:appearance_visit_v1` on join, world change and respawn. A panel echoes the visit
  it opened in on `voidcraft:appearance_request_v2`. Both ends reject stale edits, including after a trip back to
  the same world. The old request channel cannot carry the visit. Install matching versions to use the panel.
- The server still sends `voidcraft:appearance_chunk` for a chunk column. Private hull edits are unavailable.
- `voidcraft/appearance` logs each finished sweep's tally at `DEBUG`.

### Verification

`verification/appearance-tool/capture.sh` is the real-client acceptance: a development client with its integrated
server, acting only through clicks, keys and the panel's widgets. It restyles a block from the off hand and restores it,
previews and applies a box from the panel, restyles a wall from two corners, checks the block-change rules above,
restyles a block of a `ship spawn drone` and turns and moves her with `/vs teleport`, saves and reopens the world,
restyles a 32,000-block volume while timing the server's ticks, and restores the wall. Each outcome is read from the
integrated server's records and from the client's records and mesher, and frames are judged by pixel colour.
`APPEARANCE_TOUR_KEEP=1` keeps the frames in `verification/appearance-tool/captures/`. See its
[README](../verification/appearance-tool/README.md) for the last run.
