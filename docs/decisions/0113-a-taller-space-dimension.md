# ADR-0113: `voidcraft:space` becomes 1,024 m tall about y = 128, block-built content gets placement generation 2, and a saved world crosses unchanged

- **Status:** **Accepted.** Phase A measured and decided; Phase B
  ([the plan](../superpowers/plans/2026-10-06-issue-415-taller-space-dimension.md)) built it on top of Issue #38's slices 2 and 3, and
  `scripts/space-taller-migration-smoke.sh` passed 34 of 34 on a world saved before the change. The gameplay-affecting values
  (the table under Rulings) stay marked **(proposed)** until the human owner rules on them.
- **Decision date:** 2026-10-06
- **Owner:** [Issue #415](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/415), filed from the Issue #38 design review
- **Prerequisites:** [ADR-0025](0025-space-dimension-sectors-celestial-registry-and-transitions.md) (the dimension),
  [ADR-0109](0109-space-content-framework.md) (D2 identity carries a generation, D4 placement, D7 realization, D8 the pin),
  [ADR-0107](0107-crew-in-space-weightlessness-vacuum-and-the-space-suit.md) (the void below `min_y`),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md) (the reference server and its 12 GB heap)
- **Evidence:** [`verification/issue-415-taller-space/`](../../verification/issue-415-taller-space/README.md). Every number below
  is in a file there, and the file is named next to it.
- **Rulings:** none were given by the owner. Every gameplay-affecting value this record chose is below with what it costs if wrong, and
  the orchestrator lists them for the human owner.

| Ruling: GAMEPLAY-VALUE | Value | Cost if wrong |
|---|---|---|
| The dimension's height (D1) | 1,024 m, `min_y` -384 | Too small: a second change of the type (D5) and a new generation to use the room. Too big: memory and CPU every day (2.4 times the heap per resident chunk) and a harder rollback. |
| Its centre (D2) | y = 128, symmetric growth | Upward only would have kept `min_y`, but a rollback then deletes ships built since (D2); a later move of the centre is a second change of the type. |
| Generation 2's object radius ceiling (D4), for every class | 320 m | A validation ceiling moves no object: raising it later needs no new generation, and lowering it would refuse operator content already admitted. |
| Where the void kills (D6) | y -448 for every world, was -128 | A player drifting below -128 no longer dies there in any existing world. Vanilla derives the line from `min_y`; keeping -128 would mean not changing `min_y`, which D2 rules out. |
| How generation 2 spreads procedural objects | uniformly over the whole 1,024 m band, and a region's disc admits objects within the band's own half-height (about 512 m, was 192) | Fields are about 2.7 times sparser per volume than in generation 1, and a viewer in the plane sees fewer objects near it. A different spread is a new generation (a deliberate act), not an edit. |

## Context

[ADR-0109](0109-space-content-framework.md) confines block-built content to a 384 m slab because that is `voidcraft:space`'s height,
and Issue #415 asks whether the dimension should be taller. Sky bodies, projected asteroids and regions have no height limit: only
what must exist as blocks does, so the question is what a taller dimension costs a server and a client, what it buys, and whether
a world saved at 384 m can cross it without losing, moving or duplicating anything.

### Where the height lives

Everything that depends on the dimension's height or `min_y`, found by reading the source and the Valkyrien Skies jars:

| Consumer | How it depends on the height |
|---|---|
| `data/voidcraft/dimension_type/space.json` | `min_y` -64, `height` 384, `logical_height` 384. The only place the number is stated. |
| `SlabBand` (`MIN_Y`, `HEIGHT`, `MAX_Y_EXCLUSIVE`, `CENTRE_Y`, `EDGE_MARGIN_METRES`) | Copies the JSON. Read by `ObjectPlanner` (an object's `y` range), `ContentCatalog` (a curated object's `y`, and the sector a region is anchored in) and `ContentInterest` (the plane a region's disc is drawn in, and whether an observer is inside it). |
| `ContentType.MAX_RADIUS_METRES` (128) | Chosen so two radii and the margins fit 384 m. Slice 2's `Blueprints`, `RockBlueprint`, `StationDesign` and `CuratedObject` refuse a radius over it. |
| Slice 2 (merged as `835e11d5`): `BudgetedPlacer` (clamps a job's box to the slab), `StructureAudit` (counts only cells inside it), `ActivationManager.touch` (a search radius of `MAX_RADIUS_METRES + 2 + HEIGHT`), `ObjectState` (a durable record **throws** for a `centreY` outside the slab, and the codec builds it on decode) | Read the five `SlabBand` constants. `SpaceRealizationWorld` skips any cell the live level calls `isOutsideBuildHeight`, so in a dimension shorter than the band it **silently drops blocks**. |
| `FabricScenarioStage.buildLimits`, then `ArenaSurveyor`, `FleetScenario`, `ScenarioBuild` | Read the live level's `getMinBuildHeight()` and `getMaxBuildHeight()`. Adjust by themselves. |
| `VsTestShipFixture`, `VsTestShipPlan.isInsideBuildHeight` (now `ShipPlatePlan`) | The same live reads, for the developer fixture ship. |
| `VsShipAdapter.readSection`, `countOccupied` | `sectionY - level.getMinSection()` with bounds checks: absolute section Y. Adjusts. |
| `ShipHologram` (client) | `chunk.getSectionIndexFromSectionY`: absolute. Adjusts. |
| `data/valkyrienskies/vs_dimension_parameters/voidcraft_space.json` | `maxYPos -1`. Valkyrien Skies' own comment says this is the top of the atmosphere and "not the same as the build height limit", and -1 means none. Not a consumer. |
| The 1,000 km sector lattice | Sector `i` on an axis covers `[i * 1,000,000 - 500,000, i * 1,000,000 + 500,000)`, so every `y` in -2032 to 2031 is in vertical sector 0. The lattice's vertical extent is not touched by any height Minecraft allows. |
| Gravity and weightlessness (`SpaceWeightless`, `CrewGravityHook`, `PlayerTravelGravityMixin`) | No `y`. |
| The void | Vanilla damages a living entity below `min_y - 64`: y -128 today ([ADR-0107](0107-crew-in-space-weightlessness-vacuum-and-the-space-suit.md) lists it as a gap). Measured below with an armor stand at y -200, which dies at 384 m. |

The live readers adjust to any height by themselves. The hard-coded ones are the JSON, `SlabBand`, the type radius ceiling, and the
default pack's curated rock at y 128 (the middle of both bands this record proposes), plus a few smoke scripts' stand heights.

### What Minecraft 1.20.1 allows

Measured by booting a world datapack that overrides `voidcraft:space`'s type at ten limits (`results/limits.json`):

| Type | Result |
|---|---|
| `min_y` -2032, `height` 4064 | accepted: the most |
| `height` 4080 at -2032, or `min_y` -64 with `height` 2112 | refused: `min_y + height cannot be higher than: 2032` |
| `min_y` -2048 | refused: `Value -2048 outside of range [-2032:2031]` |
| `height` 1000, `min_y` -60, `height` 8, `logical_height` over `height` | refused: `height has to be multiple of 16`, `min_y has to be a multiple of 16`, `height has to be at least 16`, `logical_height cannot be higher than height` |
| `min_y` -64 with `height` 2096; `min_y` -384 with `height` 1024 | accepted |

So `min_y` and `height` are multiples of 16, `min_y` is in [-2032, 2031], `height` is 16 to 4064, and `min_y + height` is at most 2032.
Keeping `min_y` at -64 allows at most 2,096 m.

### Three facts about the engine that decide the design

1. **A saved chunk is addressed by absolute section Y.** Blocks, light, entities and the saved `Voidcraft` data survive any change that keeps
   their `y` inside the new range. Measured on a world built at 384 m (`results/upgrade-summary.txt`): after the type changed, every block,
   a chest's contents, three armor stands, the block light around a glowstone at the very top and at the very bottom, a Valkyrien Skies ship
   and the 61 objects the server tells an observer at the Cradle Field were identical, and `space.dat` and `space-objects.dat` were the same bytes.
2. **A chunk's saved heightmaps are 256 values of `ceil(log2(height + 1))` bits, relative to `min_y`, none spanning a 64-bit long.** When
   the packed length differs from the new type's, the server logs `Ignoring heightmap data for chunk [x, z], size does not match` and recomputes
   (384 to 1,024: 37 longs to 52, 448 warnings, then none on the next boot). **When the length matches it reads the old bytes as the new ones
   without a word.** Heights 1,024 to 2,047 pack to 52 longs at 11 bits and 2,048 to 4,064 pack to 52 longs at 12 bits, so a second change from 1,024
   to 2,096 misread every saved height (a saved height of 952 read 444, and 318 read -17), and a change that keeps 9 bits but moves
   `min_y` (-64 to -128 at 448 m) read 320 as 256. Both are measured, with no warning logged either time.
3. **Valkyrien Skies puts a new ship's shipyard blocks at the middle of the dimension's y range.** `ChunkClaimImpl.getCenterBlockCoordinates` takes
   `LevelYRange.getCenter()`, and `ShipAssembler.assembleToShipFull` calls it with the level's range. Measured through `inspect ship`: the
   shipyard anchor is y 128.5 at -64 to 319, 448.5 at -64 to 959, 984.5 at -64 to 2031, 96.5 at -128 to 319 and 128.5 at -384 to 639. A ship that
   exists keeps the `y` it was built at, and its blocks keep working when the range grows (measured), but a ship built after an upward-only
   growth sits in sections the old dimension does not have.

## What it costs

Measured on a dedicated server (JDK 17, `-Xms4G -Xmx4G`, one boot to measure and one on the same world to reload), by overriding the type with a
datapack. The world was empty void; 8,463 chunks are 4,096 forced columns and the ring of lower-status chunks the engine loads round them. Three
runs per height, medians; ranges and every raw record are in `results/cost.json` and `results/cost-summary.txt`.

| | 384 m (today) | 1,024 m | 2,096 m | 4,064 m (the most) |
|---|---|---|---|---|
| sections per column | 24 | 64 | 131 | 254 |
| heap per loaded chunk (fit: 4,939 B + 890 B per section, R² 0.986) | 26 KB | 62 KB | 122 KB | 231 KB |
| generate and light, CPU per chunk | 0.98 ms | 1.23 ms | 1.61 ms | 3.46 ms |
| reload from disk, CPU per chunk | 1.56 ms | 1.78 ms | 2.19 ms | 2.52 ms |
| save of a fresh chunk, server-thread CPU (`results/save-summary.txt`) | 0.12 ms | 0.23 ms | 0.45 ms | 0.98 ms |
| save of a fresh chunk, whole-process CPU | 1.0 ms | 1.5 ms | 3.0 ms | 7.2 ms |
| a void chunk in the region file | 1 sector | 1 sector | 1 sector | 1 sector |
| compressed chunk payload / NBT bytes before compression | 419 B / 3,954 B | 545 B / 8,726 B | 721 B / 16,073 B | 1,095 B / 29,561 B |
| the chunk-with-light packet, raw / deflated | 1,111 B / 84 B | 2,111 B / 90 B | 3,384 B / 100 B | 5,721 B / 105 B |
| 32 built sections at the two extremes add to the region files | 4.2 KB | 4.2 KB | 4.2 KB | 4.2 KB |
| every thread's CPU per 50 ms tick, 12,064 chunks resident, 12 GB heap (`results/ticks-12g-summary.txt`) | 24.0 ms | 24.0 ms | 24.2 ms | 27.0 ms |
| the same on a 4 GB heap (`results/ticks-summary.txt`) | 26.4 ms | 28.2 ms | 45.9 ms (25 to 63) | 127 ms |
| heap taken by 24,335 resident chunks, 4 GB heap (`results/heap-128grid.json`) | 0.87 GB | 1.97 GB | 3.63 GB | not run |

What each row says:

- **Memory is linear in sections, and an empty section is not free.** A `LevelChunkSection` of nothing but air is a section object and two
  `PalettedContainer`s, each with its own lock and semaphore, palette and storage: the heap histogram at 384 m counts 957,024 containers for
  478,512 sections. Valkyrien Skies' own 32-byte `Io` records in the histogram grow from 264,256 to 530,157 to 1,284,224 at 1,024, 2,096 and 4,064 m (8 to 41 MB). At 1,024 m a resident chunk costs
  about 36 KB more than today on the fit and 45 KB more in the largest block measured; the 2,048 chunks a ticket ceiling allows (ADR-0109 D12) cost about
  0.1 GB more, under 1% of the reference server's 12 GB heap. At 2,096 m a chunk costs 4.6 times and at 4,064 m 8.8 times today's. A block of 24,335 resident chunks
  (a 128 by 128 block of forced columns and its ring) takes 0.87 GB of heap at 384 m, 1.97 GB at 1,024 m and 3.63 GB of a 4 GB heap at 2,096 m
  (`results/heap-128grid.json`: 36, 81 and 149 KB a chunk, more than the small-block fit because the larger Valkyrien Skies maps cost more per entry).
- **CPU to make, save and read a void chunk grows with height but stays within 2.0 times at 1,024 m** (1.25 to make, 1.14 to read, 2.0 server-thread to save). The Java Flight Recording of six
  64-by-64 loads and saves (`results/profile-load.json`, attributed in `results/profile-callers.txt`) took 2,824 CPU samples at 384 m and 8,348 at 2,096 m; **the Valkyrien Skies physics thread
  went from 244 samples to 2,765**, and 2,505 samples (30.0% of everything) were in `BlockPos2ObjectOpenHashMap.find` on that thread, called from
  `getOrPut` and `put`, against 4 (0.1%) at 384 m. VS core is shaded and unnamed, so the cause is inferred from its stack, not read: it keeps a
  per-section entry in a map keyed by three coordinates for every loaded chunk's sections, empty ones included. The cost is measured; the reason is reasoned.
- **Disk does not grow.** A void chunk is one 4 KiB sector at every height: at 4,064 m it compresses to 1,095 B. A chunk whose compressed payload passes
  4,091 B takes a second sector, which no height here reaches. What is built costs what it costs and not more for the height: 32 sections of eight
  blocks each added 4.2 KB at every height. The region files for 7,605 chunks are 31.25 MB at all four, within 14 KB.
- **The wire does not grow after compression.** A raw packet doubles at 1,024 m and is 5 times at 4,064 m, but Minecraft deflates anything over 256 B
  and the result is 84, 90, 100 and 105 B. The cost is CPU building and deflating it, in the generate and save rows.
- **Light is correct at both extremes at every height**, including 4,064 m (y -2032 and 2031): a glowstone gives 15, 14 and 6 at the same cells at every
  height and after a restart (`light` in `results/cost-summary.txt`). The world has no skylight, so only block light exists.
- **At the reference heap the steady-state tick does not grow with height; on a small heap it grows a great deal.** With 12,064 chunks resident (5,120 forced columns and their ring)
  and a 12 GB heap, the server used 24.0, 24.0, 24.2 and 27.0 ms of CPU per 50 ms tick at the four heights, every thread counted (`results/ticks-12g-summary.txt`). The
  Valkyrien Skies physics thread's share is 3.2 ms at every height, so its per-section cost is paid when a chunk loads (above) and not each tick. On a 4 GB heap the same measurement is
  26.4, 28.2, 45.9 (range 25 to 63) and 127 ms: the difference is the collector, because 12,064 chunks at 4,064 m need 2.8 GB of the 4. A server that gives the dimension the heap its chunks
  need is not slowed by the height; one that does not pays in garbage collection. Server-thread CPU alone was 8.8, 8.7, 8.5 and 12.3 ms at 12 GB (`results/ticks-12g.json`).
- **A vanilla client allocates its section grid for every section, whether or not anything is in it.** At render distance 16 (33 by 33 columns) one client joined
  `voidcraft:space`, and its heap after a forced collection was 349 MB at 384 m, 416 MB at 1,024 m (+67 MB) and 531 MB at 2,096 m (+182 MB). `ChunkRenderDispatcher$RenderChunk`
  instances were 26,136, 69,696 and 142,659 (exactly 1,089 columns times 24, 64 and 131 sections) and `VertexBuffer` instances 130,689, 348,489 and 713,304 (five each).
  That is about 1.5 KB of Java heap per added section per view column; render distance 32 (4,225 columns) is 3.9 times that. It leaves out the GPU objects those
  vertex buffers own (713,304 at 2,096 m) and the per-frame walk of the grid, which a software rasteriser cannot measure (`results/client-view.json`).
- **A Valkyrien Skies ship assembles and flies at both extremes of the new range, and past them.** Valkyrien Skies integrates nothing on a server nobody is connected to
  (`scripts/helm-flight-smoke.sh` records it), so one real client was connected under Xvfb. A fixture ship was assembled with its plate 40 m under the top of the dimension, 12 m
  over its bottom and at y 100, and flown with `helm up`, `down` and `forward` for 14 s each (`results/ship-flight.json`, read from the server's own `inspect flight` and
  `inspect ship`). On the 1,024 m type the top ship went from y 599.5 to 733.1, 94 m above the highest block (639), and the bottom ship from -371.5 to -506.0, 122 m below
  the lowest (-384); on today's 384 m type from 279.5 to 417.2 and from -51.5 to -189.7. Every ship's shipyard anchor was y 128.5 on both types. The physics does not depend
  on the build height; what the height decides is where a new ship's blocks are put (fact 3) and how tall it can be.

## What it buys

Arithmetic over the framework's own constants (`results/capacity.txt`; nothing in it is measured):

| | 384 m | 768 m | 1,024 m | 2,096 m |
|---|---|---|---|---|
| largest object radius the band holds (margin 4 m) | 188 m | 380 m | 508 m | 1,044 m |
| vertical window left for an object of radius 128 / 256 | 120 m / does not fit | 504 m / 248 m | 760 m / 504 m | 1,832 m / 1,576 m |

- **The slice-1 ceiling of 128 m is not the band's limit; the largest object that can be kept resident is.** An object's footprint is
  `(ceil(2R / 16) + 1)^2` chunk columns: 289 at R = 128, 1,089 at R = 256, 2,025 at R = 352 and 4,225 at R = 508. ADR-0109 D12 caps ticketed columns at
  512 by default and 2,048 at most, which holds an object of R = 168 m and R = 352 m. Beyond 352 m no band helps, so **a height above about 712 m (two radii of
  352 and the margins) buys nothing for a sphere**, and 2,096 m and 4,064 m pay for it in memory, in the CPU to make and save every chunk, and in a heap that fills.
- **The repository's own largest hull needs more than 384 m as a sphere.** The USS Cosco is 266 x 156 x 523 blocks (`docs/uss-cosco.md`). Her bounding sphere has
  a radius of 304 m (half the diagonal), so as a derelict she needs a band of 616 m with margins. She is only 156 m tall, so a ship does not need the height; a
  content object that has only a radius does. Today her radius (304) is over the ceiling (128), so she cannot be content at all.
- **The squeeze is real today.** With types of radius 100 to 128 every object placed in the 384 m band has its centre between y 40.5 and 216.5, a window
  of 176 m of the 384 (`results/g1-digest.txt`). Generation 2 gives the same objects 760 m.
- **A ship's height is capped by the dimension's** (its blocks must be set in the range), but the tallest ship in the repository, the Cosco, is 156 m, 41% of 384, so ships alone do not need the height.

## Decision

### D1 (proposed): the dimension is 1,024 m tall: `min_y` -384, `height` 1024, `logical_height` 1024, y -384 to 639

- 1,024 is the smallest power of two over 712 m, the height at which the largest object the ticket ceiling can keep resident (R = 352) fits with its margins,
  and it leaves 312 m of window for that object and 504 m for R = 256. It holds the Cosco-scale derelict (616 m) with a 408 m window.
- It costs 36 KB more heap per resident chunk (2.4 times), 25% more CPU to make a void chunk, about twice the server-thread CPU to save one,
  nothing measurable per tick with the heap to hold it, and nothing on disk or on the wire. 768 m would hold the Cosco derelict with a 152 m window for 14 KB less per chunk; it
  was not chosen because the largest ticketable object would then have a 56 m window.
- **Cost if wrong:** too small is the expensive way to be wrong, because a later growth is a second change of the type, which is only safe if it crosses a
  packed heightmap length (D5) and needs a new generation to use the room. Too big costs memory, CPU and a harder rollback every day. This record
  chooses the cheaper error.
- **2,096 m and 4,064 m are rejected** (below): they pay 4.6 and 8.8 times the memory per chunk, and the engine's own ticket ceiling gives them nothing to hold.

### D2 (proposed): grow symmetrically about y = 128, the middle of today's range, not upward only

`min_y` -384 with `height` 1024 keeps the centre of the range at 128, so Valkyrien Skies' shipyard centre for a new ship does not move (fact 3), the plane a
region's disc is drawn in does not move, and the default pack's curated rock at y 128 stays at the centre of both bands. Measured side by side
(`results/upgrade-summary.txt`, from `upgrade-up-1024.json`, `upgrade-sym-1024.json` and `upgrade-rollback-*.json`):

| | upward only (-64 to 959) | symmetric (-384 to 639) |
|---|---|---|
| blocks, light, entities, ship, `space.dat`, `space-objects.dat` of a world saved at 384 m | unchanged | unchanged (only an empty column's height reads -384, which is correct) |
| a ship assembled after the change: its shipyard anchor y | 448.5 (section 28) | 128.5 (section 8) |
| the dimension rolled back to 384 m: that ship's 16 blocks | **lost**: `[28:16]` becomes `[]`, and Valkyrien Skies still lists the ship with its mass | **kept**: `[8:16]` |
| the dimension rolled back: blocks outside y -64 to 319 | lost | lost |
| the void line (an armor stand placed at y -200) | kills it (-128 is unchanged) | it survives (-448) |

Upward only keeps a later growth inside the same heightmap packing, since `min_y` does not move. That is real, and it is the reason to think before choosing this, but
it protects a second change that this record asks not to make (D5), and the shipyard row decides it: after an upward-only change a rollback silently deletes
every ship built since, as ghosts the physics engine still counts. A symmetric change cannot do that.

### D3: the band is a function of the pinned generation, never of the dimension, and the server checks it fits

- `SlabBand` becomes a record per generation: **G1** is `(minY -64, height 384, margin 4, radius ceiling 128)` exactly as slice 1 shipped it, **G2** is
  `(-384, 1024, 4, 320)`. `ObjectGeneration.G2 = 2` and `LATEST = G2`. A world with no `space-objects.dat` is pinned to the latest generation, as ADR-0109 D8 already
  says; a file that says 1 stays 1 for ever.
- **The two margins are not mirror images, in either generation.** An object centred as low as the band allows has 4 clear blocks below it and one centred as
  high as allowed has 3 above, because the band's top is exclusive and generation 1 shipped that way; its formula cannot change without moving every generation 1 object, and
  generation 2 keeps it so that "the same algorithm over another band" stays true. At G2's radius ceiling the lowest block is y -380 and the highest 636.
- **Placement for G2 is G1's algorithm over G2's band.** `ContentRandom` is untouched and its pinned test stays green. Because the generation is hashed into every
  stream (`mix(spaceSeed ^ (generation << 56))`), a G2 object shares no stream, key (`.../g2/...`) or position with a G1 object: every stream changes at once, so no durable
  state can attach to a different object (ADR-0109 D2). Measured against slice 1's binary (`results/g1-digest.txt`): twelve digests over 43,200 cells reproduce through
  the new code, which Phase B asserts.
- **The catalog is admitted under the band** (`ContentCatalog.admit(contents, layout, band)`) and carries it. A curated object legal in G2 and not in G1 is refused in
  a G1 world with `NOT_IN_SLAB` and a detail naming generation 1's `y -64 to 319`; a curated object, or a type, whose radius is over the band's ceiling (G1 128, G2 320) is refused likewise, so a
  generation 1 world admits exactly what slice 1 admitted. `ObjectPlanner` and
  `ContentInterest` read the band from the catalog. The fingerprint does not include it, so G1's does not change.
- **A world whose pinned generation this build lacks** (the `0` of an unreadable pin, or a newer generation) keeps its curated objects and admits them against
  the narrowest band, G1's, which every generation's dimension contains.
- **The dimension owes the band containment, and the server says whether it has it.** At boot `SlabBand.requireContainedIn(level.getMinBuildHeight(),
  level.getMaxBuildHeight())` is checked and logged as `Voidcraft space band: generation=1 y=-64..319 (384 m) dimension y=-384..639 fits=true`; when it does not fit (a G2
  world on the old dimension, an edited datapack) the line says `fits=false` at `ERROR` and carries the `BAND_NOT_IN_DIMENSION` fault's explanation. Block realization (slice 2) asks the same
  question through `RealizationWorld.holdsBand` before it places anything, and defers the object with the activation cause `BAND_NOT_IN_DIMENSION` (a warning once per object); the
  placer still clamps a job's box to the band it works in, so a block outside the band is never written even if the check were skipped.
- The sky and projected content depend on the pinned generation's band, never on the live dimension: no coordinate or height reaches a client that did not already
  (ADR-0109 D5), and a dimension taller or shorter than the band changes nothing a client is told.

### D4 (proposed): generation 2's object radius ceiling is 320 m

A type's `max_radius_m` is validated against its world's band: G1 128 (unchanged), G2 320, so `ContentType.MAX_RADIUS_METRES` becomes 320 and the catalog
refuses a larger type, or a larger curated object, for a world whose ceiling is smaller. The ceiling applies to every class, so a generation 2 anomaly's field may also be up to 320 m. 320 is the Cosco's bounding radius (304) rounded up; its footprint is 41 x 41 = 1,681 columns, over the default
`ticketedChunks` of 512 and within the ceiling of 2,048, so an operator must raise that cap before such an object can be resident, and until then slice 2 defers
it visibly (cause `CAP_DEFERRED`) rather than failing. Slice 2's placer bounds work per tick (it examines at most 8 times `blocksPerTick` cells, 16,384 by default), so a larger object cannot stall a tick, but it takes long to finish.
Measured on slice 2's blueprints at radius 320 (`results/blueprint-ceiling.txt`, a sampled walk of each box, indicative to about a factor of two on this host): building one costs nothing
(construction under a millisecond, under 0.2 MB, because a blueprint is arithmetic on a cell and holds no blocks); a cell costs 6 to 47 ns (the rock about 44 to 47 ns), so a tick's 16,384 examined cells cost at most about 0.8 ms;
a rock's box is 191 million cells of which about 65 million are rock, which at 2,048 blocks a tick is **about 31,800 ticks (26 minutes)**, and a station's or a derelict's 119 million cells hold
about 100,000 blocks but take **about 7,200 ticks (6 minutes)** to examine. Nothing about a 320 m object stalls a tick or holds memory; what it costs is minutes before it is finished, which only matters
for content that asks for it, and the default pack's block-built types stay at 44 m or less (the waystation) and its ion current is a 96 m anomaly. **Cost if wrong:** a validation ceiling moves no object, so raising it later needs no new generation (a type
only changes its own objects' sizes) and lowering it would refuse operator content that was admitted.

### D5: the dimension type is chosen once, and a test fails when a change would silently corrupt heightmaps

A change to `min_y` or `height` is safe for saved heightmaps only if the packed length differs from the previous type's (fact 2). 1,024 differs from 384 (52 longs against 37), and
a later change that stays within 1,024 to 2,047 with `min_y` moved, or crosses 2,047 to 2,048, matches it and is misread silently. `SpaceDimensionTypeTest` holds a list
of every type the mod has shipped and fails, with this explanation, when the new type packs to the same length as any of them. The consumers of a heightmap today
are Valkyrien Skies' weather mixins and its `CompatUtil` heightmap helper, vanilla spawning and `positioned over`, and the developer scenario surveyor: none is in
space's gameplay, so a stale height changes nothing a player meets now, and it is a trap for any future consumer.

### D6: a world saved before the change loads unchanged, stays on generation 1 for ever, and is not re-pinned

- **Nothing moves.** A world saved at 384 m is on G1 and its band lies inside the new dimension. Measured: zero differences in blocks, light, entities, the chest,
  the ship and the objects around the Cradle Field; `space.dat` and `space-objects.dat` byte for byte; a reboot is a no-op
  (`results/upgrade-summary.txt`). The same holds when the type ships in the jar rather than a datapack (`results/upgrade-jar-sym-1024.json`: identical observations).
- **There is a one-time recompute.** The server logs `Ignoring heightmap data` once per chunk per heightmap (448 warnings for 112 chunks) on the first boot, then none.
- **Nothing re-pins a world.** ADR-0109 D2 says adopting a later generation is a deliberate act this record does not build, and a re-pin re-rolls every identity
  and orphans all of a world's saved object state. Deleting `space-objects.dat` does that; it is not supported.
- **What a player sees.** Above y 320 today nothing is drawn, a block cannot be placed (`That position is out of this world`), and entities there are fine (an armor stand at y 400
  persisted); the sky renders from direction data and does not depend on the height. After the change nothing visible differs for a player who is not building: the cells
  above 320 and below -64 simply accept blocks now, and light crosses the old edges correctly (a glowstone at y 319 lights 320 to 333 at 14 down to 1, and breaking it leaves no stale light
  through the new sections). **One behaviour changes for every existing world:** the void line moves from y -128 to y -448, so a player drifting below -128 no longer dies there.
- **Rolling back is not safe, and this record says so.** Taking the dimension back to 384 m drops every section outside y -64 to 319: blocks built in the new space are
  lost (measured: a built section at the top of the new range, and a block at the new bottom, went), and a G2 world's band no longer fits (D3 reports it). A ship built after the change survives because of D2.

### D7: `SlabBand`'s shape changes, and slice 2's merge is a known edit

The five constants (`MIN_Y`, `HEIGHT`, `MAX_Y_EXCLUSIVE`, `CENTRE_Y`, `EDGE_MARGIN_METRES`) are **deleted, not aliased**: an alias with G1's values would compile in slice 2's code
and silently confine a G2 world's blocks to 384 m, and with `-Werror -Xlint:all` a deprecated alias fails the build anyway. Every read becomes a read of the world's band
(`catalog.band()`, or `SlabBand.forGeneration(pin.generation())` where only the pin exists, or `SlabBand.G1`/`G2` in a test), by the table in the plan's "Slice 2 merge notes".
A curated object's generation is 0, so a realization must never find its band from `object.generation()`. Slice 2 adds three more edits that are not renames, all in the plan's
Task 7: `ObjectState` validates against the widest band (else every generation 2 object below y -64 or above 319 makes `space-objects.dat` unreadable), `PlacementJob` and
`StructureAudit` carry the band, and `RealizationWorld.holdsBand` lets `ActivationManager` refuse, with a new cause, an activation in a dimension that cannot hold its band.

## Rejected options

- **Keep 384 m.** Rejected: it leaves the repository's own largest hull unplaceable as content and squeezes every large object into a 176 m window, for a cost at 1,024 m the
  measurements put at 36 KB a chunk and a quarter more CPU.
- **Grow the dimension and keep G1's band for everyone.** Cheaper (no new generation) and it gives ships and builders room, but block-built *content* would still be confined to
  384 m, which is the issue's goal.
- **2,096 m (the most upward-only) or 4,064 m (the most).** 4.6 and 8.8 times the heap per chunk, 1.6 and 3.5 times the CPU to make one, and a collector that
  thrashes on a 4 GB heap (127 ms of CPU per 50 ms tick at 4,064 m), for room no object can use under the ticket ceiling.
- **Upward only, `min_y` kept at -64.** Keeps a later growth inside the same heightmap packing, but a ship built after it sits where a rollback deletes it (D2).
- **Read the band from the live dimension.** Placement would move silently whenever a dimension JSON changed, which ADR-0109 D2 forbids; the band is the generation's and the
  dimension is checked against it.
- **Edit G1's band.** That moves every object in every saved world.
- **A second dimension for tall content.** Valkyrien Skies ships, transitions and the registry are keyed to one dimension (ADR-0025 D1); it would add a migration of ships for no gain.
- **Re-pin old worlds to G2 on boot.** Re-rolls every key and orphans every saved record.
- **Persist the dimension's `min_y` and `height` and compare at boot.** It would catch a later accidental change, but nothing consumes it until a second change exists (AGENTS.md: no
  speculative contracts); D5's test and D3's containment check catch what can go wrong now.

## Honest gaps

- **The R710 reference server ran a reduced measurement, beside its live session.** `results/cost-r710.json` (summary `cost-r710-summary.txt`) is `measure_cost.py` at 384, 1,024 and 2,096 m,
  two repetitions each, on the R710's Xeon X5690 (8 cores, Java 17.0.20), as a separate low-priority (`nice -n 19`) server with its own directory and a loopback port, `sync-chunk-writes=false`, 4 GB heap, while
  the `voidcraft-live` server kept running at load average 2 to 6. So it is a confirmation of the shapes, not the full accepted matrix: **the 4,064 m variant, the 12 GB tick runs, the ship flights and the client runs were not repeated there.**
  What it shows agrees with the Ryzen host: heap per loaded chunk 29.8 KB at 384 m, 61.6 KB at 1,024 m (2.06 times; the Ryzen run said 2.03) and 114 KB at 2,096 m; generate and light CPU per chunk 3.13, 3.77 (1.2 times) and 4.68 ms;
  resident server-thread CPU per tick 12.3, 14.0 (+14 percent) and 15.7 ms; a save 640 to 715 ms wall and the same 7,605 stored chunks and 31.2 MB of region files at every height; compressed bytes per stored chunk 429, 550 and 724;
  the packet for an empty column 83, 90 and 100 bytes deflated; and block, light and heightmaps agreed after a restart in every run. The times are slower than the Ryzen's (an older CPU, and a live server beside it);
  the ratios are what carries over. The host-load caveat for the rest still stands: Ryzen numbers were taken at load average 5 to 25.
- **No frame time, GPU memory or Sodium.** The client numbers are Java heap objects under a software rasteriser; the per-frame cost of walking `RenderSection`s is not measured.
- **The world used for the upgrade experiments is small:** a 4 x 4 block of forced chunks with their ring, a few built sections, one chest, three stands, two ships. Chunk
  save semantics are per chunk so size does not change them, but a large played world was not run, and POI, structures and mobs were not exercised (the space has none).
- **A ship's motion was observed with one client under Xvfb**, through `inspect flight` and `inspect ship`, not by eye, for a 122 500 kg developer fixture with its own rig:
  the distances flown are not a performance claim, and a loaded server answered the first run's `inspect` late (the harness waits for the reply now).
- **VS core's behaviour is inferred**, not read: it is shaded and unnamed. The per-section map and its cost are measured; the reason is a reading of the stack.
- **Slice 3 of Issue #38 was merged into this branch late (`b6528704`), after the Phase A and slice 2 evidence was taken.** It edits `ObjectState` consumers, `SpaceObjectsSnapshot` (schema 3), `ContentLimits`, `ContentType`, `Blueprints.refusal`, `ObjectStateTable`, `ContentInterest` and the default pack (a fourth type and a fourth curated object, the ion current). Every `SlabBand` read it added was moved to the world's band in the merge, and the evidence under `phase-b/` was re-taken on the merged tree (see Verification). The ticket arithmetic (a 41 x 41 footprint against `ticketedChunks`) is not a measured realization.
- **The dust sheet gets thinner against its rocks.** A region's dust is one flat sheet at y 128 while its rocks fill the band; at 1,024 m the rocks scatter 2.7 times further above and
  below it (ADR-0109's existing gap). Fixing it needs the wire to carry a thickness, which is a disclosure decision for a later issue.
- **Rollback loses data** (D6) and a second change of the type is guarded by a test, not prevented.
- **`scripts/space-discovery-smoke.sh` was intermittently red on this branch before its last two green runs, and one run hung the server.** On a fresh generation 2 world on the taller dimension, 4 of 6 full runs
  failed where `main` passed 3 of 3 and a generation 1 world on the same dimension passed 1 of 1 (too few runs to say the dimension or the generation is the cause). Three failures were the harness's
  counter of skipped skies reading 1: the client applied the server's first two skies inside one client tick while it was still joining, so the poll saw only the later one, and every later assertion that quotes the counter
  failed with it (the join work is larger on a 1,024 m dimension under a software rasteriser: 64 sections a column to build, the client row of the cost table). The witness now counts a skipped sky only after the client
  holds its first usable one, which is a weaker guarantee at join and says so in its comment; the unit tests assert the encoded bytes of every sky, and the last full run passed 80 of 80.
  **The fourth failure was a 60 second server watchdog**: the server thread waited in `ServerChunkCache.getChunk`, from a player's pose update after a teleport, for a chunk another worker was converting
  (`protoChunkToFullChunk`), with no exception logged. It was seen once in six runs and not again, its thread dump was not kept; nothing in this change loads a chunk synchronously or loops over a chunk's height,
  and a generation 1 world on this dimension did not reproduce it, so it is recorded as unexplained, neither caused nor cleared by the dimension.
- **The blueprint ceiling was measured by sampling, not by a full pass.** `phase-b/blueprint-ceiling.txt` walks every eighth layer of each box on the merged tree (slice 3 included), with slice 2's review change to the rock's ore rule: a cell costs 6 to 47 ns (the rock about 44 to 47 ns; an earlier run on a busier host read 55 to 63 ns, so trust it to a factor of two), so a tick's 16,384 examined cells cost at most about 0.8 ms, and 320 m stands. A real 320 m object was never built in a world; the largest the live smokes built was 40 m.

## Verification

Phase A (this record), all under `verification/issue-415-taller-space/`: `results/limits.json`, `results/cost.json` and `cost-summary.txt`, `save.json`, `ticks*.json`,
`profile-load.json`, `heap-128grid.json`, `upgrade-*.json` and `upgrade-summary.txt`, `fixture-*.json` (the committed pre-change world booted on 384 m and on 1,024 m), `capacity.txt`, `g1-digest.txt`,
`ship-flight.json` and `client-view.json` (a real client, under Xvfb), and `fixture-g1-384/` (a world saved by the pre-change build, 282 KB, with `expected.json`).

The plan's Tasks 1 to 5 were also applied, as written, to a scratch copy of slice 1's head (outside the worktree): its full `./gradlew build` passed with 7,194 tests, the migration smoke passed 23 of 23 on the committed fixture and 18 of 23 with the old dimension put back, and the four mutations tried were each caught by the test the plan names (the plan's "Trial run" section). The plan was applied again to slice 2's tip (`045e7e87`) once slice 2 existed: 7,565 tests passed, the migration smoke passed 23 of 23 after recording a control on the build under test (slice 2 changed the default pack), and slice 2's own realization smoke passed 64 of 65 on the taller dimension (the plan's Trial run section says which assertion). `results/blueprint-ceiling.txt` holds the radius-320 blueprint measurement.

Phase B, on the merged tree (main `a32512b6`, slice 3 included), under `verification/issue-415-taller-space/phase-b/`, all run on one machine with nothing else
heavy running: `./gradlew build` green (7,963 tests, 0 failures; 7,903 on main); `scripts/dedicated-server-smoke.sh` PASS (its new assertion:
`Voidcraft space band: generation=2 y=-384..639 (1024 m) dimension y=-384..639 fits=true`); `scripts/space-taller-migration-smoke.sh` 34 of 34 (a G1 world saved at 384 m, crossed to
1,024 m: every object of every class the server told an observer about, all nine recorded blocks and both chests, the ship's frame, the two files byte for byte, against a control recorded on the
same build with the old dimension: `fixture-g1-384/control.json`); `scripts/space-realization-smoke.sh` 70 of 70 on a fresh generation 2 world in the 1,024 m dimension (a real client under Xvfb);
`scripts/space-content-smoke.sh` 25 of 25; `scripts/space-taller-live-smoke.sh` 33 of 33 (a real client under Xvfb: a generation 1 world on the old dimension, the same world on the new one verified
from the save with the restart writing no block, a fresh generation 2 world with curated rocks at y 500 and y -300 built in full, and a generation 2 world on the old dimension refused with
`BAND_NOT_IN_DIMENSION` and nothing written); `scripts/space-discovery-smoke.sh` 80 of 80 (two real clients).
Mutations, each caught by the test that names it: the planner, the interest, the catalog's curated bounds, the placer clamp and the audit reading G1's bounds; the realization guard disabled; the service always admitting under G1;
the dimension JSON put back to 384 m or made 2,096 m tall; `ObjectState` validating against the narrowest band; generation 2 not supported.
The tests Phase B added: `SlabBandTest`, `ObjectGenerationTest`, `ObjectPlannerTest.Bands` (`g1DigestsMatchSliceOne`, `g2UsesItsBand`,
`generationsShareNothing`), `ContentCatalogTest.Bands`, `ContentInterestTest.Bands`, `SpaceSkyServiceContentTest.Bands`, `SpaceObjectsPersistenceTest.aPreChangeFileStillReads`,
`SpaceDimensionTypeTest` (including `savedHeightmapsCannotBeMisread`), `SpaceBandReportTest`; `scripts/dedicated-server-smoke.sh` for a dedicated-server boot,
`scripts/space-taller-migration-smoke.sh` for the pre-change world, and `scripts/space-content-smoke.sh` for the sky.
