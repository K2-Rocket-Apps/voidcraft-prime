# ADR-0083: Massive main viewscreens and a bounded hull-camera pass

- **Status:** **Proposed**. D1 (the bounded pass) landed first, on its own, from live profiler data;
  D2–D8 (the massive screens) followed in the same issue.
- **Decision date:** 2026-09-29
- **Owning issue:** #290 (massive main viewscreens), under #269
- **Amends:** [ADR-0046](0046-main-viewscreen-exterior-camera-pass.md) D3's refresh cadence (every frame
  within 16 m, every third frame to 48 m), its fixed 512×288 target and Issue #215's 8×5 panel bound;
  [ADR-0065](0065-viewscreen-secondary-pass-isolation.md)'s cost: the pass is now bounded by time and by
  frame; [ADR-0066](0066-bridge-tactical-picture-on-the-main-viewscreen.md)'s display index, which now
  spreads its held tiles over a wall of any size; [ADR-0078](0078-one-click-external-views-and-lock-on-overlay-v2.md)
  D7's Endeavour screen.
- **Verification:** voidcraft-client: `ViewscreenPassSchedulerTest`, `ViewscreenRenderPlanTest`,
  `ViewscreenPassTimingsTest`, `ViewscreenPanelTest`, `ViewscreenPanelDetectorTest`, `ViewscreenImageTest`,
  `ViewscreenStripTest`. voidcraft-adapter-fabric-client: `ViewscreenPanelTileTest`,
  `ViewscreenOverlayLayoutTest`, `ViewscreenOverlayProjectionTest`. voidcraft-domain:
  `ViewscreenFeedMemoTest`, `ViewscreenDisplayIndexTest`, `ViewscreenDisplayIndexScreensTest`.
  voidcraft-bootstrap: `EndeavourViewscreenTest`, `CoscoViewscreenTest`, and the Endeavour's flight, lift,
  camera-framing and sandbox tests unchanged. Live: see *Honest gaps*.

## Context

The owner asked for the main viewscreen to be massive (Issue #290). Before any screen grew, a live
profile showed the pass it would feed was already too expensive. The coordinator ran the USS Cosco in a
real client under JFR (`verification/cosco-lag/`) with Mesa's software rasteriser:

- At the main bridge's Tactical console, 14% of render-thread samples were in
  `ViewscreenRenderTargets.finishFrame` → `ViewscreenWorldRenderer.render`, the nested
  `LevelRenderer.renderLevel`. That is Java time only; the GL work of drawing the ship's thousands of
  sections again is on top.
- 20 m from the screen, where a pass ran every third frame: 1.19 frames a second. At the console, inside
  16 m, where it ran every frame: 0.66.
- The owner's own laptop drops from 300 frames a second to 9 for about a second walking up to a station
  on the bridge, worse while the ship moves.

Issue #215's cadence tied the pass to the frame rate. At 300 frames a second a near screen was 300 world
renders a second, both pooled pictures could render in the same frame, and every pass left the hull
camera's frustum list in `LevelRenderer`, so the player's next frame re-applied its own
(`SecondaryPassVisibility` sets `prevCamRot` to NaN on exit) — and Valkyrien Skies rebuilds its ship
section list whenever the frustum is applied.

What the code shows about the suspects the owner's report raised:

- **Allocation on approach: no.** A slot's framebuffer is created the first time the slot is leased and
  kept until the level changes (`ViewscreenRenderTargets.Slot.ensureTarget`, `close()` only on a level
  change or disconnect). Walking up to a screen leases a slot; it does not allocate one. The harness now
  counts allocations so a live run can confirm it.
- **Re-rendering the world every frame near a screen: yes**, as above.
- **Extra chunk compilation for the camera's frustum: bounded, and independent of screen size.** The pass
  calls `LevelRenderer.compileChunks` with the hull camera, so it schedules asynchronous rebuilds of dirty
  sections in the player's visibility graph that fall in the camera's frustum — and, only under the
  "Chunk Builder: Nearby" option, rebuilds dirty sections within √768 ≈ 27.7 m of the *hull camera*
  synchronously (read from the 1.20.1 bytecode). The frustum is the camera's 70°×102° field, whatever the
  panel's size or the picture's resolution, so a bigger screen compiles nothing extra. What the pass costs
  in compilation scales with how often it runs, which D1 bounds.

Whether the viewscreen is the whole of the owner's hitch is not established by this record: the live
profile attributes 14% of render-thread samples to it on llvmpipe, and the owner's laptop has not been
profiled. D1 makes the pass bounded and measured, and gives the owner a switch to take it out of the
picture entirely.

## Decision D1 — The hull-camera pass runs at a bounded, adaptive rate, one pass a frame

> **Amended by [ADR-0092](0092-hull-camera-pass-budgets-its-share-of-the-time.md) (2026-09-30).** The
> adaptive rule below, which halved the rate while the p95 was over 4 ms, left every pass dearer than 4 ms at
> 2 pictures a second. The rate now keeps the passes' share of the time under 10%, from their mean cost.

`ViewscreenPassScheduler` (voidcraft-client, pure) decides when a leased picture is rendered:

- **A rate, not a cadence.** A picture whose panel is within 16 m refreshes at most 20 times a second; one
  beyond, at most 8, and only on every third frame as before. A new lease's first picture — a view change
  is a new lease, as is walking into range — is due at once, so the screen never shows a picture left by
  another lease.
- **One pass a frame.** Of the two pooled pictures, at most one renders in a frame: a new lease's first
  picture before anything, otherwise the more overdue (time since its last picture over its interval),
  and on a tie the one that did not render last. Two due pictures therefore alternate across frames.
- **Adaptive.** Each pass is timed with `System.nanoTime` from entering the pass to finishing its overlay
  (`ViewscreenPassTimings`, the last 512 passes). Every 20 passes, or every second once there are five,
  the scheduler takes their 95th percentile. Over 4 ms — a frame at 250 frames a second — it halves the
  rate; under 2 ms it doubles it back, to the full rate and no further. The rate never falls below 2
  pictures a second (near 20 → 10 → 5 → 2.5 → 2; distant 8 → 4 → 2). While it is halved, no two
  consecutive frames carry a pass. A pass that stays over budget takes the rate from full to the floor
  in about five seconds (`ViewscreenPassSchedulerTest.aSlowRateStillAdjusts`).
- **Logged.** On `voidcraft/viewscreen`, a change of rate and, every ten seconds while passes run, a
  summary: both rates and the last window's p50 and p95. `DEBUG`, or `INFO` with
  `-Dvoidcraft.bridgeDiagnostics=true`.
- **A switch.** `-Dvoidcraft.viewscreen.pass=off` turns the pass off at start-up: every panel shows its
  status field. It exists so a frame-time problem can be put on the viewscreen, or cleared of it, by
  comparing two runs.

The panel itself is drawn every frame at the ship's current pose; only the picture on it — and the
tactical overlay drawn into it with the picture's own pose (ADR-0066 D3) — changes at the pass rate. The
player's frustum is re-applied after a pass only: `SecondaryPassVisibility.enter`/`exit` run inside a
pass and nowhere else, so a frame without a pass leaves the player's frustum, and Valkyrien Skies' ship
section list for it, alone.

*Rejected:* restoring the player's frustum list instead of re-applying it. Valkyrien Skies keeps its own
per-ship section lists, built in the same `applyFrustum`, which a copy of vanilla's list would not restore;
reaching them would take Valkyrien Skies' implementation types, which ADR-0002 forbids.

*Rejected:* a frame-count cadence scaled by frame rate. It is the defect: the cost has to be bounded in
time, because frame rate is exactly what it takes away.

## Decision D2 — A panel may be 48×27, and a refused one says why

`ViewscreenPanel.MAX_WIDTH` and `MAX_HEIGHT` are 48 and 27: 1,296 tiles, 16:9, a whole bridge wall. The
rules are Issue #215's — one plane, one face, no hole, no tile twice — and a shape that breaks one is now
refused with the rule and the size it found (`ViewscreenPanel.Shape`, `Refusal`): no tiles, a tile twice,
not one plane, too wide, too tall, not solid, a screen facing another way touching it, or more connected
tiles than any legal panel could hold. A refused wall shows its static field, as before; the full-screen
view opened from one of its tiles now states the rule (*Panel refused: 49 screens wide; the most is 48*).
A 48×27 panel forms and a 49-wide one is refused with that reason (`ViewscreenPanelTest`).

## Decision D3 — Detection once per change of shape; one quad per panel per frame

Issue #215's renderer, for every tile drawn, flood-filled the tile's whole panel, submitted it and drew
its slice: a panel of *n* tiles cost *n²* cell reads (each a block-entity and a block-state read, and six
neighbour reads) and *n* draws with their own GL state capture, every frame. At 48×27 that is 1,679,616
reads and 1,296 draws a frame.

- **Detection is event-driven.** `ViewscreenPanelDetector` (voidcraft-client, pure) floods a panel once and
  files the answer under every tile it reached; each other tile is one map read. The answers stand until
  the client's shape-change count moves — `ViewscreenBlockEntity` counts every client tile loaded, updated
  to show another view, rotated or removed, the only events that change a panel's shape or its tiles'
  view. A flood visits at most four panels' worth of tiles; a longer connected run is refused where the
  flood reached and each unreached tile floods once. A 48×27 wall: one flood of 1,296 tiles, its ring of
  150 neighbours and six faces a tile (`ViewscreenPanelDetectorTest`). Nothing here runs per tick.
- **One draw per panel.** The first of a panel's tiles drawn in a frame submits the panel and draws its
  whole picture (or status field) as one quad from its own pose, offset by whole blocks in its own block
  space — every tile of a panel is on one ship — with exactly the UVs the per-tile faces gave each tile's
  corners (`ViewscreenPanelTileTest.thePanelQuadAgreesWithEveryTile`). Every other tile returns after two
  lookups. A panel is drawn whenever any of its tiles' sections is visible, so a wall is never cut off at a
  block entity's 64 m view distance or a section boundary. A tile in no legal panel draws its own status
  field, as before.

*Rejected:* one block entity per panel. It would take a new block and a migration of every placed screen;
the per-tile render call vanilla still makes (a light lookup and a pose push) is the remaining per-tile
cost and is O(1).

## Decision D4 — The picture: about 64 px a tile, capped at 1280×720, sized by how large the panel looks

`ViewscreenImage` (voidcraft-client, pure):

- **By panel.** About 64 pixels a tile along whichever side needs more of a 16:9 picture, never smaller
  than Issue #215's 512×288 — every panel up to eight tiles wide keeps its look — and never larger than
  1280×720. Pinned: 7×3 512×288, 8×5 768×432, 9×4 768×432, 16×9 1024×576, 20×11 1280×720, 48×27 1152×648.
- **Capped at 1280×720, not the issue's 1920×1080.** The coordinator asked for it after D1's profile: a
  bigger picture makes the nested world render dearer, and a bigger panel must not raise the pass cost. A
  48-tile wall is upscaled, about 24 pixels a tile.
- **By view.** A panel far off or small in the window renders at fewer pixels: the smallest whole-number
  scale of its overlay layout whose width covers the panel's projected size in the player's window
  (`ViewscreenImage.coverage`, from the panel's nearest-point distance, the window and the player's field of
  view), never above the panel's own.
- **Allocated once, grown rarely, never on approach.** A slot's framebuffer is created at the first panel
  it holds and grown only when a larger panel is leased; a smaller or more distant picture is rendered
  into its lower-left corner by narrowing the target's view rectangle (`RenderTarget.viewWidth` and
  `viewHeight`, which `bindWrite(true)` sets the viewport from — the level pass only ever binds the main
  target with `bindWrite(false)`, read from the 1.20.1 bytecode), and every consumer samples that corner.
  **Worst case: two 1280×720 colour and depth buffers, 14,745,600 bytes (about 14.7 MB)**, where two
  1920×1080 would have been 33 MB (`ViewscreenImageTest.worstCaseMemory`).

## Decision D5 — The overlay scales with the panel

The tactical overlay drawn into the picture is laid out in one of three 16:9 layouts by the panel's height —
256×144 up to nine tiles, 320×180 up to eighteen, 384×216 above — at a whole number of picture pixels per
overlay pixel, so the vanilla font stays crisp. A nine-pixel line of text is a sixteenth of the picture on a
small panel (0.19 m on a three-tile screen, as before) and a twenty-fourth on the tallest (1.1 m on a
27-tile wall). A fixed 2× overlay on a 1280×720 picture would have been a fortieth: the tiny text the issue
names. The status badge, the header's two lines and the lock-on marks all use the layout; the header's
lines are fitted to each layout's strip (`ViewscreenStripTest` audits every layout with the vanilla font's
widths, and a wider layout keeps at least as much of every line), the compact overlay's words stay inside
the picture and below the header with no two tags overlapping in any layout
(`ViewscreenOverlayLayoutTest`), and the overlay projects onto the world pass at every picture size
(`ViewscreenOverlayProjectionTest`). The capture harness records the real strip widths (`AUDIT strip`).

## Decision D6 — Distance from the panel's nearest point; 48 m kept

The render distance was measured from the tile being drawn. A wall is measured from its nearest point
(`ViewscreenRenderer.distanceToPanel`), so from anywhere on a bridge the size of its wall the screen is as
near as the wall is; the 48 m maximum is kept, as is the 16 m near-rate distance. *Revisited, not raised:*
a screen that spans a bridge is read from inside that bridge, and the Cosco's bridges are each about 16 m deep.

On the server, `ViewscreenDisplayIndex` — the tiles the bridge tactical picture is disclosed through —
held the first 16 tiles a ship reported and then tiles more than eight blocks from every held one, up to
32: a 1,296-tile wall's first rows filled it, and a player at the far end, over 48 m from any held tile,
was never sent the picture. It now holds the first 16 and then one tile per aligned eight-block cube no held
tile is in, up to 128 per ship — enough for two 48×27 walls — so every tile that reported is within seven
blocks, on each axis, of a held one; one set lookup a tile. The disclosure radius is unchanged (48 m);
at its edge a player may see the picture a few metres before its marks arrive.

## Decision D7 — One feed per ship per tick on the server

Every screen tile still resolves its ship's viewer on its own server tick. `ViewscreenFeedMemo` resolves
the feed — the ship's camera index, each camera's served power, the sector states — once per ship per
server tick and hands the same feed to her other tiles (`BridgeStatusSource.viewscreenFeed(…, tick)`,
`ViewscreenFeedMemoTest`: 1,296 asks, one resolution). A tile that restores a saved selection first (a
restart) changes the selection and is resolved again.

## Decision D8 — The ships' screens

- **The Endeavour: 9×4, her whole front wall.** The nose narrows her hull to eleven cells at the bridge's
  last row, so the air that meets the front wall is nine wide and four high, deck to deckhead. The screen
  is set *into* the wall (`SCREEN_Z = FRONT`), with the nose's plating behind it: set in front of it, the
  fifteen added tiles moved her block centroid 0.27 m forward of her lift engines' centre, past the
  0.25 m `EndeavourAirlockAndLiftTest` pins; set into it, it adds no block ahead of her centre of mass
  and gives the bridge its last row back. The nose spine's conduit, which climbed the front wall, now
  climbs inside the nose. The two windows either side of the old screen are the screen now.
  768×432 (`EndeavourViewscreenTest`).
- **The Cosco's main bridge: 16×8.** `BridgeDeck` finds, from the hull's own shape, the largest rectangle
  standing on the deck in the front wall whose every cell is wall the bridge paints and faces the bridge's
  air. The dome curves down to the wall, so it is 24 wide for four levels and narrows above (22, 20, 18,
  16, 14, 6): sixteen by eight is the largest, 128 tiles, 2:1. 1024×576 (`CoscoViewscreenTest`).
- **The Cosco's battle bridge: 12×4.** It is one deck under the secondary hull's top skin, so four levels
  is as tall as a screen can stand; twelve is its front wall between the two doorways that keep the deck
  walkable fore and aft past it. 768×432.

## Consequences

- A near picture is up to 50 ms old at the full rate, and up to 500 ms at the floor. A ship turning at
  speed shows its view update in steps at the floor rate; the panel itself moves smoothly with the ship.
- On a machine where one pass costs more than a frame (software rendering), the floor of 2 a second
  still means a pass on most frames at one or two frames a second; there the gain is one pass a frame
  instead of two, and every other frame without one while throttled. On a GPU at a high frame rate the
  gain is the difference between 300 passes a second and at most 20.
- The adaptive rate is per client, not per screen: two expensive screens halve each other's rate.
- **Every picture is 16:9, stretched to its panel**, as before: the Cosco's 2:1 main screen widens it by an
  eighth, the Endeavour's 9:4 by about a quarter, and the Cosco's 3:1 battle screen by two thirds. The
  follow-up that removes it — rendering at the panel's own aspect, which changes the camera's field, the
  overlay layouts and every consumer of the picture — is proposed, not done.
- **A view change is one block-entity update a tile.** Each tile syncs its own view to the clients, so
  turning the Cosco's screens is 176 updates (128 + 48) to every player tracking them, and a 48×27 wall
  would be 1,296. A per-ship viewer channel would make it one; it is proposed, not done.
- The per-tile render call vanilla makes for each block entity remains; after D3 it returns at once.
- The picture of a 48-tile wall is upscaled from 1152×648, about 24 pixels a tile.

## Honest gaps

- **No live run.** No client was launched for this decision. The frame-time and pass-time percentiles
  before and after, and photographs of both ships' screens in a real client, are to be recorded by the
  coordinator's live rig, `verification/issue-286-viewscreen/` (the Endeavour's 9×4 screen head-on, a
  `passes` line after every `frames` line, an A/B with the pass off, `AUDIT panel` lines) and
  `verification/uss-cosco/` (whose bridge and battle-bridge frames stand at each room's aft door facing the
  bow, so they photograph both screens head-on).
- **The battle bridge is not 16:9.** A 16:9 screen there needs a two-deck room, which would move the battle
  bridge down a deck and displace the deck above it; it is left for the generator's own lane.
- **No independent review.** AGENTS.md's bar — a separate agent context that found issues, fixed and
  re-verified by execution — was not met for this change; it was built and tested by one agent.
- The pass is timed on the CPU. `GL11.glFinish` before and after a pass (the harness's `syncTiming`) folds
  the GPU's work in, at the cost of stalling; it is off in play.


## Issue #626 amendment: adaptive native pictures

2026-11-15, issue #626 under #624; prerequisite #625 is merged. This amends D2/D3 picture sizing,
not ADR-0092's cadence, 10% maximum share setting or 2 Hz floor. The original 720p ceiling remains the
Medium default. Higher tiers permit actual 1920×1080, 2560×1440 and 3840×2160 when coverage needs them.

Separate `ViewscreenImage`'s logical Layout from pixel dimensions. Select the smallest preset rung
covering projected framebuffer demand, clamped to the selected cap. GUI demand uses real pixels and the
same selected coverage factor, and promotes an existing eligible panel within two slots and one pass.
Preserve the intentional 16:9 stretch of both world and overlays. A tile-density cap would prevent a
full-window 9×4 wall from reaching 4K; simply increasing MAX_WIDTH or integer overlay scale is insufficient.

Preserve target capacity while demand falls, release over-cap capacity on profile lowering even with
passes disabled, and release all targets on level/disconnect. Bounded lower-rung retries remember failed
ceilings until configuration/resource changes. Fabulous is rejected before allocation. Failed replacements
keep an untouched completed picture; failed in-place passes invalidate it. Allocation-disabled leases are
excluded from scheduling so a healthy second picture remains serviceable. GL state restoration covers
allocation and nested rendering, and secondary effects use the true viewport height.

The client resource listener names Minecraft's shared `PackType.CLIENT_RESOURCES` enum, despite its
`net.minecraft.server.packs` package. The architecture allow-list gains precisely that resource enum;
no dedicated-server state becomes available to presentation code.

[The formula, cap table and memory bounds](../viewscreen.md#render-budget) are part of this amendment.
[Evidence](../../verification/issue-626-adaptive-viewscreens/README.md) records executable checks and
unmet real-GPU acceptance separately. This amendment is implemented guidance pending the issue's real-GPU
qualification and owner acceptance, not an assertion that #298 or all #626 acceptance criteria are complete.
