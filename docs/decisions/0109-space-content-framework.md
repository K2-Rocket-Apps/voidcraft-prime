# ADR-0109: A data-driven space content framework: versioned placement, interest, staged activation, and one sky renderer

- **Status:** **Accepted.** Written before slice 1 of Issue #38 was built, and updated as each of the
  four slices landed. **All four slices are built** (D6, D7 and D8's schema 2 landed with slice 2; D9, D10, D11 and
  D8's schema 3 landed with slice 3; D12's measured budgets and D14's renderer matrix with slice 4; the
  [slice 2](#slice-2-as-built-rulings-and-gaps), [slice 3](#slice-3-as-built-rulings-and-gaps) and
  [slice 4](#slice-4-as-built-measured-budgets-rulings-and-gaps) sections list every ruling each made). Issue #415 ([ADR-0113](0113-a-taller-space-dimension.md)) made the slab a
  per-generation band: where this record says "the slab" for a generation 2 world, read its 1,024 m band (y -384 to 639).
- **Decision date:** 2026-10-06
- **Owner:** [Issue #38](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/38)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md),
  [ADR-0025](0025-space-dimension-sectors-celestial-registry-and-transitions.md),
  [ADR-0060](0060-client-presentation-pipeline.md) (D3, D9, D10),
  [ADR-0107](0107-crew-in-space-weightlessness-vacuum-and-the-space-suit.md)
- **Owner rulings this record encodes:** the delivery shape (four vertical slices), block-built stations
  and derelicts with tracked vessels, activation and range defaults, the ion-current strength, the
  sibling persistence file, the content source, and the live-proof scope. They were given in the
  design review on 2026-10-06 and are marked **(ruled)** below. Everything not marked is this record's
  proposal and is open to the same review.

## Context

ADR-0025 chose where things are in space and what it costs to know that, and Issue #37 bound that
architecture to a running server: one `voidcraft:space` dimension, a registry of a few celestial
bodies, a sky wire format, and a client state holder. It left three things deliberately unbuilt, and
Issue #38 is the consumer of all three.

1. **Nothing draws the sky.** `SkyProjectionClientState` has a writer and no reader, so a player in
   `voidcraft:space` sees the End's uniform violet skybox.
2. **Nothing is nearby.** The registry holds Sol and Earth, seeded once and never again. The dimension is
   an empty void with no asteroid, station, derelict, anomaly or vessel to meet.
3. **Nothing about content is data.** `SolSeed` is Java, a world with saved space data is never
   reseeded, and the registry has no way to add a body after boot.

The issue asks for one scalable data, LOD and interest framework rather than code per category, with
server authority throughout, and for evidence at stated object counts.

Four facts about this repository shape the answer more than the issue text does.

- **The dimension was 384 m tall** (`min_y` -64, `height` 384) although the sector lattice is three
  dimensional. Block-built content can only exist in that slab. Since Issue #415 it is 1,024 m (ADR-0113), and a world
  created before keeps the 384 m band as generation 1.
- **No streamed world-block placer exists.** The only bulk placer for non-ship blocks fills at most
  16,384 cells in a single tick and does not check chunk residency.
- **Vanilla forced chunks are persisted and unreferenced**, so a missed release leaks them across
  restarts. The Valkyrien Skies adapter's timed, renewed region tickets cannot leak.
- **No production code can spawn a ship in the void.** Only a 7x7 plate can be created, and the
  machinery that builds hulls on it exists only behind `-Dvoidcraft.devCommands=true`.

## Scope

In: the content data format and its validation, deterministic versioned placement, the interest
protocol, activation and realization of nearby content, five example classes, discovery and
per-player visibility, the sky renderer, diagnostics, persistence, and the measurements that decide
the budgets.

Out, per the issue: detailed planet rendering (#40), procedural civilizations or factions, warp,
every possible anomaly, and placeholder objects that do nothing. Also out here: spawning vessels in
production, and any change to the dimension's height. Each has a follow-up issue.

## Decision D1 (ruled): One pipeline, delivered as four vertical slices

```
content data --> deterministic --> interest (far) --> activity (near) --> client
(JSON, checked)  placement (seed)   direction+size     realize + simulate  draws it
```

Each slice is independently functional, CI-green, reviewed by one Opus 5.5 reviewer before it is
pushed, and merged to `main`. Issue #38 closes only after the last. Slices 1 and 2 are built.

| Slice | Delivers |
|---|---|
| 1 | Content data and validation, versioned deterministic placement, the sibling persistence file, wire v2, the **asteroid** in its projected form, the sky renderer, diagnostics |
| 2 | Activation and deactivation, chunk tickets, block realization, **station** and **derelict**, restart persistence of realized state |
| 3 | **Ion-current anomaly**, **vessel** tracking, discovery and per-player filtering, LOD transitions, reconnect and two-client behavior |
| 4 | Benchmarks and budget validation, live proof on the reference server, documentation, final acceptance evidence |

## Decision D2: Identity carries a generation, and durable state is keyed by the whole identity

A procedural object's key is `<distribution>/g<generation>/<cx>.<cz>.<slot>`, in the distribution's
namespace, for example `voidcraft:belt_rocks/g1/-312.88.2`. The generation is the version of the
placement algorithm that produced it. `ObjectGeneration.G1` is the first.

- **The world pins its generation.** `space-objects.dat` records the generation and the space seed the
  world was created with. A newer build keeps generating with the pinned generation. Adopting a later
  one is a deliberate act that this record does not build, because no second generation exists.
- **Durable state is keyed by the full key.** A `g2` algorithm yields `g2` keys, so state saved against
  a `g1` object cannot attach to a different object. State for a generation the build does not
  implement is kept in the file, never applied, and reported in diagnostics. It is not deleted.
- **A golden test pins the algorithm.** `ContentRandomTest` asserts specific hash outputs and specific
  planned objects. Changing the algorithm fails it, and the only way to make it pass legitimately is a
  new generation.
- **Raising density only adds objects, and lowering it only removes them.** Existence is a threshold
  on a per-slot hash, and every other property (position, radius, seed) comes from independent hash
  streams, so a density change never moves or renames a surviving object.
- **Curated objects are author-keyed** and independent of the generation.

Keys stay inside `CelestialKey.MAX_REPLICABLE_PART_CHARS` (64) by construction: a distribution path is
capped at 24 characters, so the longest generated path is under 48.

## Decision D3 (ruled): Content is a built-in pack plus an operator file, both strictly validated

The repository has no datapack loader, no resource-reload listener and no server config directory. Its
one precedent for operator-supplied content is `DamageClaimFile`: strict, size-capped, applied
atomically, and a failed parse keeps the previous snapshot. This record follows it.

- **A default pack ships in the jar** and declares Sol, its planets, a set of asteroid regions and one
  curated landmark rock. An operator file `<world>/voidcraft/space-content.json` adds to it, replaces
  entries by key, and carries tuning: a density multiplier, disabled types and the operational caps of
  D12.
- **The default pack's coordinates are chosen for evidence, not for reach.** The Sun's projected disc has a
  world radius of 6,960 m at the origin, so content near the origin lies inside or against it. The Cradle
  Field sits 150 km out, the same geometry as the #37 live run's "near Sol" rung. That is a ship-scale
  distance: a player drifting at 3 m/s would need about 13.9 hours, so slice 1's live proof uses a dev
  teleport. Slice 2 added no nearer test field: nothing in the pack is reachable on foot, so one would test
  nothing the teleport does not.
- **The parser lives in `voidcraft-bootstrap`**, because the inward modules may not name Gson and
  `adapter-fabric` cannot see domain types. **Validation is pure domain code.**
- **A file is refused whole** when it is not valid JSON, is over 1 MiB, or has an unknown key,
  because a typo that silently does nothing is worse than a refusal. **An element is quarantined**
  when it is well formed but inadmissible: a duplicate or missing reference, a region outside the
  envelope, a type too large for the slab, or a distribution that would exceed the addressable cap.
  Quarantine is reported, never fatal, and the rest of the file applies.
- **A bad limit falls back to its default** with a warning, rather than refusing the file.
- **The pack is applied on every boot**, so a world with saved space data gains new content. Keys the
  pack declares win. Systems and bodies that exist only in the saved `space.dat` are retained and
  written back, so no operator-added content is deleted by an upgrade.
- **Reload is `/voidcraftdev space content reload`**, atomic, and it keeps the previous content when
  the new content is refused. The registry gains a `reload` so a reload revises it rather than
  duplicating it.

## Decision D4: Placement is deterministic per cell, inside discs, inside the slab

Procedural content is never stored. It is a pure function of `(space seed, generation, distribution,
cell, slot)`.

- A **region** is a horizontal disc: centre `(x, z)` in world metres and a radius up to 200 km. A
  block-form class lives in the build slab, so every such region is a flat disc in that plane.
- A **cell** is a 512 m column across the slab. A **distribution** places one content type in one
  region at a density of between 0.001 and 4.0 expected objects per cell, over 1 to 8 slots.
- An object's centre is `cellMin + floor(u * 512)` in `x` and `z` and uniform in the slab minus its
  own radius and a 4 m margin in `y`. Its radius is log-uniform between its type's bounds. Each of
  these draws is its own hash stream.
- **Addressable objects** is the expected total over all distributions, `area / cellArea * density`.
  A distribution that would take the total past `maxAddressableObjects` is quarantined.
- A **hierarchical index** keeps per-observer work independent of total content: regions are indexed
  by the sector of their centre and found through the same bounded sector neighbourhood the celestial
  registry uses, planned cells live in a bounded least-recently-used cache, and one query enumerates at
  most `cellsPerQuery` cells.
- **Curated objects** are explicit `(key, type, x, y, z, radius)` entries and are the hook for
  hand-placed landmarks.

## Decision D5: Interest is directions and sizes, hierarchical, and wire v2 carries appearance

A client is told, per object, a unit direction, an angular radius, a level of detail, a kind and an
appearance. It is never told a position, and it has no way to ask for one.

- **A region is one aggregate entry** (`CelestialKind.FIELD`) while the observer is outside it. Its
  direction and angular radius `a = atan(R / d)` are enough to draw it exactly: a point `(r, theta)` in
  the disc is the direction `normalize(u + tan(a) * r * (cos theta, 0, sin theta))`. The client draws
  dust from the key as a seed, so a region of thousands of rocks costs one entry.
- **Individual objects are projected within their type's range** (`individualRangeMetres`, 4,000 m for
  an asteroid), sorted with the celestial bodies by apparent size and cut to the per-observer cap of
  64, with the count dropped disclosed as `truncated`.
- **A resend is triggered by movement as well as by the clock.** An observer who has moved 32 m since
  their last sky is sent a new one, subject to the existing 10-tick minimum gap, because a rock a
  kilometre away changes direction visibly while the 2-second refresh is still counting. **The 32 m
  threshold, the 10-tick gap and the 2-second refresh were provisional implementation and test values; slice 4
  measured them against ADR-0003's network budget ("Slice 4 as built") and they stand.**
- **A per-observer byte budget enforces the hard limit.** The 10-tick gap alone lets a moving observer be
  sent a sky every half second, which for 64 bodies at the longest keys (9,680 bytes) is 19,360 B/s: 2.4
  times ADR-0003 D5's 8 KiB/s mean, because movement, not the refresh interval, is what sends. The test
  that flies a synthetic crowded belt at 100 m/s for two minutes measured 6,748 B/s before the budget
  existed (`SpaceSkyServiceContentTest.MovingBandwidth`). So `SkyProjector` gives each observer a token
  bucket that refills at 245.76 bytes a tick (60% of 8 KiB/s, divided over 20 ticks), holds at most one
  worst-case sky, and defers a resend it cannot pay for, retrying every tick against the size of the last
  send before anything is built. Over any window of `t` ticks the bytes sent are at most two worst-case
  skies plus 245.76 times `t`: one burst to start with and one more because a sky may be bigger than the
  one before it, which is what the gate is judged against. The bucket is the observer's, not the
  coalescing key's: stepping out of the dimension and back forgets what was sent, so the next sky is a
  full one, but not the budget; a disconnect releases both. So the bound holds however the observer
  moves, for as long as they stay connected. A small sky, the usual case, never notices. A very large one
  under fast movement is refreshed less often than every 10 ticks, and the longest wait is after a sky
  grows while the bucket has been drained by medium ones: about 3.5 seconds. A sky that has just shrunk
  also waits for the bucket to cover the size of the one before it. The 60% share and the burst are
  provisional like the other values, and slice 4 measured them ("Slice 4 as built"); the 8 KiB/s they are a share of is not
  provisional.
- **Wire v2** appended one `SkyAppearance` byte per entry and the new kinds. **Wire v3** (slice 2) keeps that
  layout and adds ordinals: the `SIMULATED` level of detail, the `DERELICT` kind and the station and derelict
  appearances. **Wire v4** (slice 3) keeps it again and adds the `ANOMALY` and `VESSEL` kinds and the `ion_current` and
  `vessel_hull` appearances. The codec reads only version 4, as it read only 3 before it, and tests assert that 1, 2 and
  3 are refused as versions and not misread; the bump is explained in the slice 2 and slice 3 rulings. Appearance is chosen by the content pack and looked up on the server, so persisted bodies
  need no new field.
- **A content revision joins the projector's coalescing key**, so a reload is sent promptly: on the next
  tick, subject to the byte budget. Slice 3 adds two more inputs, both per observer: a **visibility version**
  (it moves when the observer discovers something) and **the ship the observer is aboard**. A change of the first is
  *urgent*: it is sent at once, bypassing the 10-tick gap and the byte bucket's gate, and is charged to the bucket so
  the bound above still holds (it adds one burst per discovery). A change of the second is ordinary, subject to
  the gap.

## Decision D6 (ruled; built in slice 2): Activation is per object, with hysteresis, and protection beats the cap

An object is **ACTIVE** when something it could affect is near it.

- **Triggers:** a player within **192 m** of the object's edge, or a hull within **320 m** of the hull's
  anchor. The larger hull range covers hulls longer than their anchor suggests.
- **Release:** at **256 m** (64 m of hysteresis), then a **10 s** grace of 200 ticks, the same as
  sector dormancy. A type may override the activation range up to **512 m**.
- **States:** `DISTANT` (projected only), `ACTIVATING` (a ticket is held and realization is queued),
  `ACTIVE`, `RELEASING` (inside the grace), and `DEFERRED` (wanted but not admitted).
- **Protected** means a player or hull is inside the object's activation range now. **Protected objects
  are never evicted.** At the global cap a new activation is **deferred**, ordered nearest first and
  then by key. Only objects held by hysteresis or grace may be evicted, the one longest unprotected
  first and then by key, to make room for a protected demand. Every deferral and eviction is reported in
  diagnostics with its cause, and a deferral is warned about once per episode (see the as-built notes).
- **Causes** are an enumerated set: `PLAYER_RANGE`, `HULL_RANGE`, `GRACE`, `HYSTERESIS`,
  `CAP_DEFERRED`, `CAP_EVICTED`, `BUDGET_BACKLOG`, `CHUNKS_NOT_RESIDENT`, `STATE_CAP`,
  `RESTORED_FROM_SAVE`, and, added by the slice 2 review, `ADMISSION_REFUSED` and `OCCUPIED`.
- **`SpaceLod.SIMULATED`** is appended in this slice, because realization is the code that assigns it.
  It tells the client the object exists as real blocks, so it stops drawing the sky glyph. Identity is
  the same key throughout, so an approach or a retreat neither duplicates nor drops an object.

**As built.** `ActivationManager` (a pure domain class) decides; the Fabric adapter only supplies the world.

- **An object is one entry** however many players and hulls are near it: one placer job, one set of tickets, one
  realization. A pass runs every 5 ticks; the placer and the ticket renewals run every tick. A pass finds candidates
  through the same capped sector and cell index a sky is built from (`ContentInterest.near`), so activation costs the
  same whatever content exists elsewhere.
- **Range** is measured to the object's edge. A hull's range is the player's plus 128 m (so 320 m by default, and a
  type's override moves both), and the release range is the trigger range plus 64 m. The server config key
  `activation_range_m` sets the default and a type's own `activation_range_m` overrides it, both up to 512 m.
- **What emits each cause.** `PLAYER_RANGE` and `HULL_RANGE`: a trigger holding an object (a player is the one
  shown when both hold it); `HYSTERESIS`: a held object between its range and its release range; `GRACE`: an object
  beyond release range, for 200 ticks; `CAP_DEFERRED`: a demand the active-object cap or the ticketed-chunk cap could
  not admit; `CAP_EVICTED`: an unprotected object released to make room, or because a reload lowered the cap;
  `BUDGET_BACKLOG` and `CHUNKS_NOT_RESIDENT`: a job the placer did not reach this tick, or one blocked on a chunk that
  is not loaded; `STATE_CAP`: a demand for an object with no record while the file is at its cap;
  `RESTORED_FROM_SAVE`: an object realized in an earlier run, being verified (or, if a player touched it, checked for
  chunks a crash lost); `ADMISSION_REFUSED`: an object something is near that cannot be built (its recorded radius is
  below its class's minimum, say), deferred with the reason (or whose build threw: see the placer, below); `OCCUPIED`:
  a build waiting for a player or a hull to move out of cells it has still to write. The counters count decisions, and for the three stalls each tick an object spent
  stalled.
- **One object never stops the others.** Everything that can say no (the radius against the class, the record cap, the
  caps and the eviction plan) and everything that can throw (making the blueprint) is settled before a record is
  begun, an object evicted or an entry registered, so a refused admission leaves nothing behind. An object that cannot
  be admitted is `DEFERRED` with `ADMISSION_REFUSED` and its reason, once, and the pass goes on. That is the only
  failure caught per object inside the pass: anything else that throws in a pass (the index, say) ends that pass,
  which is reported by `ActivationManager.failing`, logged once until it works again, and does not stop
  `ActivationManager.tick` running the placer and the ticket renewals. Those are isolated too (review m-g): a world
  that throws while one chunk of one held object is kept resident skips neither the object's other chunks, nor any
  other object's, nor the placer; the object is tried again at the next tick (its tickets lapse after three seconds),
  and the tick throws what it caught, after everything else has run. `failing` is true while the last pass or the
  last renewal of any held object has not worked, so `RealizationFailures` says a failure once until all of it works
  and not at every renewal that throws between ticks that do not (an object let go stops counting). The placer isolates each job too: one that
  throws (a blueprint, the world, a loot fill) is dropped with its reason and the object is deferred with
  `ADMISSION_REFUSED` and not admitted again until a reload (the exception travels with the one deferral event of the
  episode, so the `WARN` carries its stack trace and says where, and the refusals that follow say only why); every
  other job carries on in the same tick, and what
  the failing one wrote before it threw is counted in the tick's write bound. (The review found one bad record,
  reachable by editing a type's class, threw out of every pass for ever; the second review found the placer had the
  same flaw.)
- **Eviction is planned before it is done.** The unprotected held objects are ordered longest unprotected first and
  then by key, as few as make room are taken, and if taking all of them would still not make room nothing is evicted
  and the demand is deferred. "Unprotected" is a span: an object that returns from its grace into the hysteresis band
  keeps the time it has already spent unprotected. A deferred object has hysteresis too: it stays `DEFERRED` until
  nothing is within its release range, so an observer at the edge of the range does not end the episode. A deferral is
  one event (and one `WARN`) per episode, when the object enters `DEFERRED` and again only if its cause changes,
  never one a pass or one per crossing of the range.
- **`SIMULATED` is per observer.** It is told for an object that is realized (its record says so) and held, to an
  observer within the object's activation range of its edge; otherwise the ordinary level. A realized object stays
  realized for ever, so telling every observer would make a rock vanish from a sky whose client cannot draw its blocks.
  An object whose blocks are still being placed, or are being verified or checked after a restart, is never
  `SIMULATED`, and an observer's sky is resent promptly (within the projector's gap) when the answer changes. A
  record begun, finished or touched changes nothing a sky shows and sends nothing (the sky coalesces on the simulated
  set and on a restore, not on every change to the state table).

## Decision D7 (built in slice 2): Realization is budgeted, fills air only, and uses tickets that lapse

- **Tickets are timed region tickets, renewed while an object is ACTIVE**, in the manner of the Valkyrien
  Skies adapter's residency tickets. Releasing one means ceasing to renew it, and it lapses within
  seconds. Nothing is persisted, so a crash cannot leak a chunk. Vanilla forced chunks are not used.
- **Blocks are placed through a new budgeted placer**, 2,048 blocks a tick by default, in deterministic
  16-cube sections. It checks that a chunk is resident before it writes, and it **fills air only and
  never overwrites a block**, so a restart in the middle of a realization cannot erase what a player
  built or mined.
- **`realized` is recorded only on completion.** A realized object is authoritative: its blocks are the
  world's, and its state record persists. A `modified` bit is recorded when a player changes a block in
  its footprint, takes its loot or discovers it, so that a later issue may de-realize untouched
  objects. Garbage collection is not built here.
- **A realized object records the radius and seed it was realized with**, so a later edit to a type's
  radius range cannot desynchronize it from its blocks.
- **Block-form classes are confined to the slab.** Anomalies, vessels and stars are not blocks and are
  not confined.

**As built.**

- **Tickets** are one timed region ticket per chunk of the object's footprint at the chunk's own position, no radius,
  so a chunk is kept loaded without being made a ticking chunk (realized blocks need to be there, not to tick). Each
  lapses 60 ticks after its renewal and is renewed every 20, on a phase chosen by the object's key. They are the
  mod's own `TicketType`, never `TicketType.FORCED`, and nothing is persisted. A released object is not renewed, and
  `scripts/space-realization-smoke.sh` shows both halves live: an object held by hysteresis 230 m out, beyond the
  client's view distance, still has its chunks loaded, and a station that was let go has none loaded some seconds later.
- **The placer** (`BudgetedPlacer`) writes at most `realization_blocks_per_tick` blocks and examines at most 8 times
  as many cells a tick, all jobs together. The second bound is there because a verification pass writes nothing, so a
  bound on writes alone would not bound its work. It walks the world's own 16-cube sections (each in one chunk) in a
  fixed order, checks the chunk is resident before it reads or writes a cell, and never loads one. A job that cannot
  proceed (no budget left, a chunk that is not loaded, or a player or hull in the way) says which and never stops
  another. **Jobs are served by priority, not in the order queued**: an object an observer is within range of before one
  held only by hysteresis or grace, then the nearer, then the lower key, so a small object a player has just come to is
  not left behind a huge one that was queued first (the bounds are exact across jobs whatever the order).
- **Nobody is built into.** `placeIfAir` sees only the block state, so a player standing in an unbuilt object, or a
  Valkyrien Skies hull (whose world cells are air), would be buried or have terrain placed through it. The placer is
  told, once per job per tick, who is near the job's box (`KeepOut` reduces the cubes to those that overlap it, so a
  job nobody is near asks about no cell, and a hundred players cost a cell only the few cubes near it): a cube of 3
  blocks round each player's position and of 64 blocks round each hull's anchor, rebuilt every tick from the positions
  that tick was given. A player's position is that tick's, and the players are every player in the dimension, not the
  sky service's observers (review m-e: a player whose sky threw is not an observer for 40 ticks, and an observer
  outside the envelope is not tracked at all, and neither is to be built into); a hull's anchor is refreshed only by
  the 20-tick ship pass,
  so it is up to a second old, which the 64 m (an assumed 40 m half-extent plus 24 m at 24 m/s) allows for. Occupancy is
  asked only about a cell that would really be written: one that already holds a block, or is an unfilled chest's,
  is passed over first, so a player standing on a built object, or a ship docked beside one, delays its verification
  by nothing. The placer passes over an occupied cell it does want to fill, remembers it (a bit a cell, by 16-cube
  section), finishes everything else, and while an occupant is still on **one of those cells** the job reports
  `BLOCKED_OCCUPIED` (the entry says `OCCUPIED`, told once per build however often it sweeps again) and is not
  finished and the object is not `SIMULATED`. Somebody who is near them but not on one (a player floating in a hollow,
  crew on a rock's bare surface after their ship has gone) holds nothing up (review I-1: the first version asked about
  the box of all the cells it had passed over, which two players on opposite walls of a station made the whole
  station). When none is left on any of them it sweeps again, **over the sections that held those cells and no
  others** (review m-c: a player in one cell of a 128 m rock costs one section of 4,096 cells, not the 17 million cells
  of the rock), and fills them. Waiting costs no budget and holds no other job up; it asks the world one question a
  tick while the cell that held it up is still taken, and at most 8,192 (`WAIT_WORK_UNITS`) while it looks for
  another, carrying on the next tick, so a ship that covered the whole rock is not a cost either. The job is finished
  only when none is left at once: cells a player left stay empty while another occupant holds the job, which is a
  stated cost of waiting for all of them. A player in a hollow of the blueprint, where it wants nothing, delays
  nothing.
- **Air only** is the port's contract (`RealizationWorld.placeIfAir`). Running a finished job again writes nothing, and
  a job resumed after a restart cannot erase what a player built. A cell a player *mined out* of an object whose
  realization was still unfinished is air again, and the resume fills it: air only protects what stands, not what is
  absent. A test says so.
- **A record is made when realization begins** and carries the centre block, radius and seed the object is built at
  (`ObjectState`), because a procedural object's height is drawn over a range that depends on its radius, so an edited
  type radius range would move it. Every later decision uses the record's geometry, in the world, in activation and in
  the sky glyph. `realized` is set when the last section is done; `modified` when a player breaks or uses a block in
  the object's cube plus one block (two Fabric events, no mixin). Explosions, pistons and commands do not set it.
- **An object built in an earlier run is verified once**, air only, the first time it is held after a boot. Vanilla's
  worldgen regenerates a chunk a crash lost; a content flag would not, so without this a crash leaves a permanent hole
  under a `realized` flag.
- **A touched object is checked chunk by chunk instead** (review I2). `modified` is set by any right-click and reaches
  the disk 2 to 10 s later, but the object's chunks reach it only at an autosave (every 5 minutes) or when they unload,
  so a crash in between left "realized, modified" over empty chunks, with nothing to rebuild a whole station. Air only
  cannot tell a block a player mined from one a crash lost, so a touched object is not verified; the placer scans
  it (inside its per-tick bounds) and refills, air only and without loot, each chunk in which the blueprint wants at
  least 32 cells and **none** of them stands, which is what a lost chunk is. A chunk with any block standing is the
  player's and is left exactly as it is, however much they mined. The object is not `SIMULATED` until the check ends.
  A repair cut short while it refills a lost chunk (the object is let go after its grace, or evicted) hands the chunks
  it had found lost and not finished to the next repair of that object, so the half-filled chunk is finished and not
  mistaken for the player's; a chunk in which cells were left for a player or a ship counts as not finished until
  they are filled (review m-d), so it is handed on while the repair waits. This is kept in memory, so it covers a
  release inside one run.
- **Blueprints** (`StructureBlueprint`) are pure functions of `(class, key, seed, radius)` in the domain, using integer
  arithmetic and `StrictMath`, and are asked for one cell at a time so a 100 m object is never held in memory. An
  abstract palette (`SpaceMaterial`) keeps the inward modules free of block names; the Fabric adapter maps it to
  vanilla rock and ore and to the mod's own plain hull blocks (`SpaceMaterialIds`). A rock is a lumpy ellipsoid with a
  mottled skin and a little iron and copper, **buried**: ore is chosen only among cells every one of whose neighbours
  within 3 blocks in every direction is rock, so the nearest open space is at least 4 blocks away (a rock of 8 m
  radius or less has none, and six of 9 m had five ore cells between them); a station is a sealed hub, ring, spokes and mast; a derelict is the same station wrecked, with
  one to three chests of repair salvage.
- **A world whose `space-objects.dat` cannot be used remembers nothing** (`ObjectsPin.durable` is false), so a curated
  object is rebuilt, air only, after every restart: a mined cell refills and a broken block returns. No chest is placed
  while that lasts, because its loot would be new every boot.

## Decision D8 (ruled; schema 2 built in slice 2): Persistence is a sibling file with its own schema, written off the tick

- **`space.dat` stays at schema 2 and is not touched.** An existing world has no new risk.
- **`<world>/voidcraft/space-objects.dat`** carries its own checksum and schema version, as every other
  Voidcraft store does. Slice 1's schema 1 holds the lattice, the space seed and the pinned generation.
  Slice 2's schema 2 appends object state. Slice 3's schema 3 appends discoveries and vessel
  bindings. Each is a real migration with a test.
- **Writes are debounced, atomic and off the server thread**, from an immutable snapshot, with a final
  synchronous flush on shutdown. `space.dat` is rewritten whole on the server thread, and object state
  grows with play, so sharing that path would put the tick at the mercy of the disk.
- **Durable-state records are capped** (`durableStateRecords`, default 65,536, ceiling 262,144). At the
  cap a new realization defers with the cause `STATE_CAP`, visibly, and nothing already realized is
  lost.
- **A corrupt or newer-schema file is never overwritten.** Procedural content is disabled for the run,
  curated content continues, and diagnostics say why.

**As built.** Schema 2 appends a count and, per record, the key (two ASCII strings), a flags byte (bit 0 realized, bit 1
modified), the radius and seed, and the centre block. Records are held and written sorted by key, so two snapshots with the
same content are the same bytes. The decoder reads schemas 1 and 2 and refuses 3 and up; schema 1 migrates by having no
state, and its next write is schema 2. `ObjectsPersistence` reads the file once and, when it cannot use it (corrupt,
newer, another lattice), never writes it: nothing is submitted and a final flush does nothing, which a test checks by the
bytes. `DebouncedWriter` takes the newest immutable snapshot, writes it on its own thread after 2 s with no change or
10 s after the first unwritten one, retries a failure rather than dropping it, never lets an old snapshot land after a
new one (even one that arrives while the failing write is still in the sink), and flushes synchronously on shutdown. A
write that keeps failing is said once with its stack trace, then once a minute with a count, and its recovery once; an
interrupted writer thread makes one last attempt and ends, and the next submit starts another. The runtime checks for a
change every 20 ticks and submits nothing for an unchanged world, so a restart that changes nothing leaves the file byte
for byte as it was. The temporary file is forced to the disk before it is moved. **The snapshot is a linear copy on the
server thread**: the state table keeps its records in key order, so taking one costs 0.35 ms at 10,000 records, 2.0 ms at
the default cap of 65,536 and 10 ms at the ceiling of 262,144 (the first version sorted twice: 7, 54 and 277 ms, measured
by a scratch benchmark on the development machine), and only in a second in which a record changed.

**As built, slice 3.** Schema 3 appends a count and the discovery pairs (player, object), then a count and the binding pairs
(vessel, ship), each sorted, after the object state. The decoder reads schemas 1 to 3 and refuses 4 and up; schema 2 migrates
by having no discoveries and no bindings (a test decodes a hand-built schema 2 file and checks that the state survives the
migration and that an unchanged world's bytes do not change). The three lists share the one record cap
(`durableStateRecords`): the file's total is checked against the ceiling on decode, a repeated pair is refused by the
snapshot's constructor so it can neither be written nor read, and a file that already holds more than the configured cap is
kept whole. A pair whose object or vessel is no longer declared is kept and written back.

## Decision D9 (ruled, built in slice 3): Discovery is per player, and hidden content is filtered before the wire

- **A `DiscoveryLedger` records `(player, object)` pairs**, persisted in schema 3. The existing
  `KnowledgeLedger` is scoped to station seats and ship contacts and cannot hold a non-ship object.
- **A hidden anomaly is discovered by entering its 96 m field**, and then stays discovered for that
  player. Another player's view is unaffected.
- **Visibility is decided on the server per player, before projection.** The coalescing key gains a
  per-player visibility version, so a discovery is sent at once and is never suppressed by the
  existing bucket. A test with two observers asserts at the wire level that the second never receives
  the hidden entry.

**As built.** `DiscoveryLedger` (domain) holds the pairs behind a `RecordCap` shared with `ObjectStateTable` and
`VesselRegistry`, keeps a visibility version per player, and answers `Visibility`, the per-observer view that
`ContentInterest` consults before it builds an entry. `SpaceSkyService.observe` records a discovery (the observer is inside an
anomaly's field) **before** it projects, so the sky built the same tick already holds it, and returns the events the runtime
logs. At the cap a discovery is not recorded and not sent, and the push still acts. The wire-level two-observer test
(`SpaceSkyServiceDiscoveryTest.Wire`) encodes every sky each observer would be sent and searches the bytes for the key.

## Decision D10 (ruled, built in slice 3): The ion current pushes weightless players and is server authoritative

- **Strength 0.3 m/s^2**, in a **96 m** field, in a direction fixed by the object's seed. It affects
  **weightless players only**. Hull effects are deferred, since hull forces go through the Ship API.
- **The push is applied as a server impulse** (`setDeltaMovement` with `hurtMarked`), after the crew
  life-support hook's drift check each tick. A velocity change without `hurtMarked` is read by the
  drift check as an unexplained deviation and rewound after three strikes in ten seconds.
- **Discovery and the effect are decided from server state** (D13).

**As built.** The push is **not** literally "a `setDeltaMovement` with `hurtMarked` every tick built from the observed
motion": that design has two defects, found while building it (see the slice 3 rulings). Every `hurtMarked` impulse reaches
the drift check as an impulse and restarts its 20-tick window, so a push each tick would blind the check for a cheating client
in the field; and an absolute velocity built from one tick's observed displacement is stopped or tripled by one stalled or
bunched movement packet. So `WeightlessDriftCheck.accelerate(perTickSquared, tick)` advances the check's own reference line by
the push, the velocity sent is that line's, and `WeightlessPush` ignores the echo of its own impulse and adds to an impulse
already pending the same tick. The step runs in `CrewLifeSupportHook.police` after the drift check, for exactly the players
the hook has just decided are weightless, so there is one rule for who is weightless. With no push the check behaves bit for
bit as before (a test asserts the equivalence). The position in the hook's sequence, after the drift check, is the
convention this record chose and **not a requirement of the as-built design**: a live run with the push moved ahead of the
check passes every assertion, because the check is told about the push through `accelerate` and not through the impulse.

## Decision D11 (ruled, built in slice 3): Vessels are tracked references to ships that already exist

- A vessel object binds to a ship that exists, by an operator- or harness-supplied reference. The
  binding is persisted. **Spawning a vessel in production is not built**, for the reasons in the
  Context, and is a follow-up issue.
- **A vessel is visible in the sky within `nakedEyeRangeMetres`, 20,000 m by default (ruled).** It is a
  configurable initial default to validate in live testing, not an architectural constant. Beyond it,
  detection belongs to the sensor system (#35).
- **Visibility is the server's decision** (D9). The client renders only what the server sent it, and it
  never enumerates ships or decides what it may see. The ship the player is aboard is never projected
  to them.

**As built.** A vessel is **declared** under `vessels` (a key and a look), **bound** by the `space vessels bind` command to a
ship that exists, and **tracked** when its ship resolves. `VesselPoses` (application) reads a ship's pose through
`ShipDirectory`, `ShipStatePort` and `ShipBlockPort` only: the centre of its block extent in world metres and half that
extent's diagonal as a radius. No VS type is used outside the adapter and no ship state is written. Every fifth tick the
runtime gives the service the poses of the bound ships that resolve in the space dimension; a ship that does not (unloaded,
destroyed, in another dimension or outside the sector envelope) is simply absent, and its binding is kept. One ship is one
vessel, so a hull is never projected twice. Within `nakedEyeRangeMetres` of the centre an observer who is not aboard is told
the vessel; within the activation range of its hull the level is `SIMULATED`. `VesselRegistry` is in `voidcraft-domain` and its
declarations are in `ContentCatalog` (and so in the fingerprint, only when there are any, so a pack without vessels keeps
its slice 2 fingerprint).

## Decision D12 (ruled): Budgets are in three tiers, and measurement decides the numbers

- **Invariants, never configurable:** work is bounded and incremental; there is no all-block-per-tick
  scan; identity is stable across restarts and generations; no coordinate reaches a client;
  protected objects are never evicted; a refused value is reported, never clamped into a wrong one.
- **Operational caps, configurable, with safe defaults and hard ceilings.** A value past its ceiling
  falls back to its default with a warning.

| Cap | Default | Hard ceiling |
|---|---|---|
| `maxAddressableObjects` | 100,000 | 250,000 |
| `projectedPerObserver` | 64 | 64 (`LodPolicy.standard()`'s cap; see the note below the table) |
| `maxActiveObjects` | 32 | 64 |
| `realizationBlocksPerTick` | 2,048 | 4,096 |
| `activationRangeMetres` | 192 | 512 |
| `ticketedChunks` | 512 | 2,048 |
| `durableStateRecords` | 65,536 | 262,144 (object state, discoveries and vessel bindings share it) |
| `plannedCellCache` | 8,192 | 65,536 |
| `cellsPerQuery` | 4,096 | 16,384 |
| `maxVessels` | 32 | 256 |
| `maxSpawnedVessels` (Issue #414, ADR-0111) | 4 | 8 (slice 4 lowered it from 8 and 32; see "Slice 4 as built") |
| `nakedEyeRangeMetres` | 20,000 | 100,000 |

- **The slice 2 caps are built** and each refuses past its ceiling by falling back to its default with a warning, never by
  clamping: `max_active_objects` (an activation past it is deferred), `realization_blocks_per_tick` (the placer's bound),
  `activation_range_m`, `ticketed_chunks` (a demand whose
  footprint does not fit is deferred, and nothing is evicted in vain) and `durable_state_records` (a new realization defers
  with `STATE_CAP`; a file already past it is kept whole). A reload applies a changed cap at once: a lowered
  `max_active_objects` evicts the objects nothing protects and never one a player or hull is at. **A type's own
  `activation_range_m` is not a limit and does not fall back**: one outside 1 to 512 m drops the whole type from the
  file with an error naming it, and every distribution or curated object that names it is then refused for naming an
  unknown type.
- **`projectedPerObserver` cannot exceed 64**, `LodPolicy.standard()`'s own cap. The interest manager
  takes the lower of the two, so a larger setting would do nothing, and 256 entries at the longest keys
  are 38,672 bytes, over the 16 KiB per-tick ceiling. A value above 64 falls back to the default with a
  warning like any other. Raising the cap means raising the policy and answering the per-tick limit
  first.
- **Provisional test budgets**, to be confirmed or revised by slice 4's measurements rather than
  forced (**slice 4 did: the defaults stand except the spawned-vessel cap, and the 2 ms is split between the step at rest, which
  holds, and the build, which is bounded by its block budget; see "Slice 4 as built"**): the defaults above and a space-system
  tick of **2 ms at p95**. ADR-0003's S-Patrol network
  limits stay hard: **8 KiB/s mean and a 16 KiB per-tick ceiling**. No figure is raised to make a
  benchmark look better. The goal is a stable 20 TPS and predictable multiplayer behavior.
- **The wire is the likeliest budget to bite.** A key travels as ASCII on every refresh. If slice 4
  measures it over budget, a per-session key table with delta sends is the measured optimization, and
  it is not built speculatively. (Slice 4 measured it at 2.05 KB/s on the reference server and at most 3.98 KB/s in the
  densest belt the format allows, against 8 KiB/s, so the table is **not built**.)

## Decision D13: The long-term invariant is server authority

The server is authoritative for discovery, object existence, coordinates, activation and every gameplay
outcome. A client may eventually *request* a scan, a navigation fix or an action, and the server decides
what follows. A client can never dictate any of them. **Issue #38 adds no client-to-server channel**, and
that is a property of this issue, not of the architecture. A test asserts that no serverbound space
content channel is registered, so adding one is a visible decision.

## Decision D14 (ruled, partly slice 4): The sky renderer is bound by ADR-0060, and its logic is pure

- **The hook is `DimensionRenderingRegistry.registerSkyRenderer`**, which ADR-0060 D3 assigns to this
  issue: the sky and space background "are not an effect pass". It is present in the pinned
  `fabric-rendering-v1` 3.0.9. Fabric cancels vanilla's sky when a renderer is registered.
- **The scene builder is independent of Fabric.** `SkyScene` lives in `voidcraft-client` with no
  `net.minecraft` import and turns a projection into draw primitives. The adapter only emits them.
- **The renderer follows ADR-0060:** camera-relative `double` arithmetic cast to `float` only at vertex
  emission; every accessibility flag mapped, with colours through one palette; and no per-camera cache,
  because a registered sky also runs inside the viewscreen's nested hull-camera pass, where a reduced
  star count is used.
- **The starfield is the client's own**, deterministic from a fixed seed, because the projection carries
  no star field and is empty past the envelope.
- **The renderer matrix for the live proof (ruled):** vanilla Fast and Fancy, Sodium, Iris with no
  pack, and Iris with a named shader pack. Sodium and Iris are run from a scratch directory, never on the
  dependency graph. ADR-0060 claims no shader-pack compatibility until #250, and this record claims
  none: the matrix records what was observed.

## Slice 2 as built: rulings and gaps

Every value below is **provisional until slice 4 measures it**. A ruling is a decision this record did not already make,
with what it costs if it is wrong.

| Ruling | Why | Cost if wrong |
|---|---|---|
| **Wire 2 becomes 3.** `SIMULATED`, `DERELICT` and two appearances are new ordinals. | A version 2 decoder refuses an unknown ordinal, dropping a whole sky with a misleading message, and only when something is realized nearby; a version makes every mismatch an explicit, once-logged refusal. Slice 1 had not shipped in a release. | A slice 1 build and a slice 2 build draw only their own stars for each other from the first packet. |
| **`ObjectState` records the centre block as well as the radius and seed.** | A procedural object's height is drawn over a range that depends on its radius, so editing a type's radius range moves it and would orphan its blocks. | 12 bytes a record. |
| **A hull's range is the player's plus 128 m, and a type's override moves both.** | Keeps the approved 192 m and 320 m as one rule. | A type with an override has a hull range an operator may not expect. |
| **`SIMULATED` is per observer** (realized, held, within the activation range of the edge). | A realized object is realized for ever; a glyph hidden for everyone would make a rock vanish from a sky whose client cannot draw its blocks. | A client whose render distance is below the activation range sees neither the glyph nor the blocks in the band between (see the gaps). |
| **Tickets are per chunk, at the chunk's own position, 60 ticks lifespan, renewed every 20.** | Blocks need residency, not ticking; a radius ticket would tick up to 289 chunks for one rock. | If a version of Minecraft stopped giving a loaded chunk to such a ticket the live proof would fail, and the radius would become 1. |
| **The placer also bounds examined cells, at 8 times the write budget.** | A verification pass writes nothing. | Verifying a very large object is slower. |
| **An activation pass every 5 ticks.** | The grace is accurate to 5 ticks and a candidate walk is not paid 20 times a second per player. | Activation is up to a quarter of a second late. |
| **An object built in an earlier run is verified once, air only, at its first activation after a boot, unless a player touched it.** | A crash can lose chunks the file says were built, and worldgen would not regenerate them. | One scan of the object's box per boot, inside the placer's bounds. |
| **A touched, realized object is checked at its first activation per boot instead: a chunk is lost if the blueprint wants at least 32 cells in it and none stands, and lost chunks are refilled, air only and without loot; every other chunk is left as it is.** (Review I2; replaces "a modified object is never verified".) | `modified` reaches disk 2 to 10 s after any right-click, the chunks only at an autosave (5 minutes), so a crash in between lost a whole unique structure while the record said "realized, modified" and players were told SIMULATED for nothing. Persisting `modified` only after a chunk save was rejected: it needs a save hook the adapter does not have, delays the bit a garbage collector must trust, and still loses the chunks. | A player who deliberately mines out every block an object has within one chunk (of 32 or more cells) gets that chunk back once per boot; a thin sliver of an object (under 32 cells in a chunk) that a crash loses stays lost. GAMEPLAY-VALUE `LOST_CHUNK_MINIMUM_CELLS` = 32. |
| **`modified` is set by a player's break or use of a block in the object's cube plus one block.** | Conservative in the direction that matters: a later issue's garbage collection must never delete what a player touched. | A block changed by an explosion, a piston or a command does not set it, so an object only they touched could be regenerated. |
| **A station or derelict needs a radius of at least 16 m.** | Its ring, spokes and hub need room. A type below it is dropped, a curated object below it is refused (`RADIUS_BELOW_CLASS_MINIMUM`). | A 14 m wreck cannot be expressed. |
| **The pack gains a station, a wreck and a wreck distribution; no nearer test field.** | The Cradle is reached by a dev teleport as in slice 1, and nothing in the pack is reachable on foot. | None. |
| **GAMEPLAY-VALUE: a derelict's chests.** One to three, each 2 to 4 stacks of different items from `voidcraft:component_parts` 1-4, `console_parts` 1-2, `fire_suppressant` 1-3, `hull_plating` 4-16, `power_conduit` 4-16, `emergency_cable` 2-8 and `minecraft:iron_ingot` 2-8. | Repair salvage is on theme and skips no progression (no space-suit piece). | A wreck is too generous or too poor; one table (`LootTable`). |
| **GAMEPLAY-VALUE: a rock's ore.** Iron is chosen for 1.4% and copper for 0.8% of the **buried** cells, those every one of whose neighbours within 3 blocks in every direction is rock (the nearest open space is at least 4 blocks away). Measured share of a rock's blocks, six seeds: iron 0.00, 0.16, 0.49, 0.80 and 1.01% and copper 0.00, 0.08, 0.27, 0.45 and 0.57% at radius 8, 12, 24, 40 and 64 m. (Review M3; the first version claimed "5 or more cells under the surface" and "1.4%", which measurement showed false: the nearest ore to open space was 2.2 cells and iron was 0.21%, 0.64% and 0.88% at radius 12, 24 and 40.) | A rock that cannot be mined for anything is dull, and slice 1's guide promised mining; digging a few blocks in must not pay. | A rock yields less ore than the 1.4% and 0.8% suggest, and one of 8 m radius or less none (six rocks of 9 m had 2 iron and 3 copper cells between them, of 8,164 blocks, and six of 10 m 6 and 2 of 10,629; review m-k); two constants and `ORE_CLEARANCE` in `RockBlueprint`. The check costs what the first version of the blueprint cost for a rock of radius 24 or more, deep inside it (about 80 ns a cell, 1.3 to 1.5 ms for the 16,384 cells a tick may examine), and up to 140 ns (2.3 ms) in a small rock; the plain 343-cell check it replaced cost 180 to 235 ns (2.9 to 3.9 ms), which the second review measured. |
| **The cause counters count decisions**, and for the three stalls each tick an object spent stalled. | A stall is a state, not an event. | Totals mean different things for different causes; the guide says which. |
| **A class edit is only caught when the recorded radius is below the new class's minimum.** The object is `DEFERRED` with `ADMISSION_REFUSED` and its reason; nothing is begun, evicted or held for it. (Review I1.) | `ObjectState` records no class, and schema 2 is shared with slice 3's stacked work, so a layout change here would collide. | A rock edited to a station at a valid radius grows station blocks into its air (air only, around what stands) and is not refused; it is documented as unsupported. |
| **Jobs are served protected first, then nearest, then by key.** (Review M12.) | A 128 m rock is about a million blocks, 25 s at the default budget, and a first-in first-out queue kept a small object a player had just come to waiting behind it. | Two huge protected objects still queue by distance, and a protected huge object nearer than a protected small one is built first. The per-tick bounds are unchanged. |
| **No block is placed in a cube of 3 blocks round a player or 64 blocks round a hull anchor** (a player's position is this tick's; a hull's anchor is up to 20 ticks old). GAMEPLAY-VALUE `PLAYER_KEEP_OUT_METRES` = 3 and `HULL_KEEP_OUT_METRES` = 64, being an assumed 40 m half-extent plus 24 m for 24 m/s over the 20 ticks. (Review I4, N1, m2.) | Nothing but the block state was checked, so a player teleported into an unbuilt object was entombed and a hull's world cells (air) could have terrain placed through them. No hull extent reaches the server through the ports, so 40 m is an assumed half-extent. Only a cell that would really be written is asked about, because asking first made a verification of a built object wait for ever for a player standing on it. | A hull longer than 80 m, or faster than 24 m/s, can still be clipped at its ends; a player who parks inside an unbuilt object's cells delays up to a 7 by 7 by 7 cube of them (343) until they move, and the object stays unrealized (not `SIMULATED`) until then. **A hull's cube is 129 by 129 by 129, 2,146,689 cells: about four times the 531,441 of the 40 m it replaced, and 6,000 times a player's.** A hull parked within 64 m of an object that has cells still to write (the build it arrived during, or blocks an explosion took, which do not set `modified`, found by the verification after a restart) holds that object `ACTIVATING` with cause `OCCUPIED`, not `SIMULATED`, for as long as it stays, so the sky glyph is still drawn beside the blocks that stand, and the cells in its cube are filled only once it has gone (review m-b: documented, not mitigated, because telling `SIMULATED` while cells wait would change what `realized` and `SIMULATED` say (M10) and the lifecycle of the job; it is the next step if a parked hull is found to hold objects in play). |
| **A deferral is one event per episode**, an episode ending when nothing is within the object's release range. (Review M2; corrects "warns about each once".) | A deferred object had no hysteresis, so an observer at 191 to 194 m made 49 deferral events in 100 passes. | A cause change inside an episode (`CAP_DEFERRED` to `STATE_CAP`) is told again. |
| **The object-state snapshot is a linear copy in key order, not a sort.** Measured: 0.35 / 2.0 / 10 ms at 10,000 / 65,536 / 262,144 records, from 7 / 54 / 277 ms. (Review I3; corrects "at most once a second", which was true but at the default cap cost more than a 50 ms tick.) | The table is a `TreeMap` in `CelestialKey.TEXT_ORDER`, the order the file already used, so the bytes for equal content are unchanged. | A lookup is O(log n) rather than O(1). |
| **A write that keeps failing is reported once, then once a minute with its count, and its recovery once.** (Review M6.) | A full disk logged a stack trace every 2 s for ever; an interrupted writer thread spun. | A disk that recovers inside a minute is told by the recovery line only. |
| **No chest is placed while `space-objects.dat` cannot be used.** (Review M8; corrects the earlier "curated objects realize in memory only" cost.) | Nothing is remembered, so each boot rebuilt a curated wreck and its chests came back with fresh loot; mined cells and broken blocks still refill, which cannot be helped without a record. | A curated wreck built during an unusable-file run has no loot until the file is fixed and it is built again. |
| **An object being verified or checked is not `SIMULATED`, and a touch, a begun record or a finished check sends no sky.** (Review M10, M5.) | The record says "realized" during a restart's check while blocks may be missing; and the table version moved on every change, resending every observer's sky. | A client waits for the check (a few ticks to a few seconds) before it stops drawing the glyph. |

**Honest gaps in slice 2.**

- **Overlapping objects.** Procedural objects are placed independently, so two can overlap; realization is air only, so
  the shape of the overlap depends on which was built first. Nothing prevents it, and nothing is wrong with it beyond that.
- **A client's render distance is not known to the sky.** `SIMULATED` hides the glyph within the activation range, so a
  client whose render distance is below it (its own and the server's view distance both count) sees neither between the two.
  The defaults (192 m against 160 m) leave a band of 32 m.
- **A realized object cannot be moved by editing a file.** Its record's geometry is authoritative. Changing a curated
  object's `at` after it was built leaves it where it was built, as blocks nothing offers any more; remove it and add a
  new key. A height change (from an edited radius range) is followed, because the index looks a slab's height beyond a touch.
- **A reload leaves a held object as it is admitted.** A type's changed `activation_range_m` applies to objects admitted
  after it. Changing a type's `class` after objects of it were built is unsupported: a record whose radius is below the
  new class's minimum is refused visibly (`ADMISSION_REFUSED`, no stall for the others), but one whose radius is still
  valid is built to the new class's blueprint, air only, around what stands, because the record holds no class.
- **A crash can still cost a touched object blocks, in three ways, and what is recovered is exactly this.** (1) A chunk
  in which the object has fewer than 32 cells is never judged lost, so a sliver a crash loses stays lost. (2) A chunk
  is judged lost only when none of the object's blocks in it stand, which is true of a chunk the crash lost whole but
  **not of one the autosave wrote half refilled**: a touched object that was still being built when an autosave ran,
  then finished and was touched, and then crashed before the next save, can have a chunk on disk that holds only part
  of it, and that part is taken for the player's. (3) A repair interrupted by a clean server stop half way through a
  lost chunk leaves it half refilled for the same reason; only a release within one run is remembered (see D7).
  Recovering (2) and (3) needs a record of "a repair of this chunk began" on disk, or a hook on the world's save, and
  schema 2 is shared with slice 3's work and the adapter has no save hook. A lost chunk that comes back is whole,
  including cells the player had mined from it, which the crash had lost anyway. Verification of an untouched object
  has none of these limits.
- **A hull's size is not known to the server**, so its keep-out is an assumed 40 m half-extent plus 24 m, and a hull's
  anchor is up to 20 ticks old (the ship pass reads hulls once a second); a player's position is the tick's, and every
  player in the dimension has one, whether or not their sky works.
- **A hull parked near an object with cells left to write holds it unfinished.** Its cube is 129 blocks across (about 2.1
  million cells, four times the 40 m cube's volume, where a player's is 343): while the hull stays within 64 m of a cell
  the object still has to write, the object is `ACTIVATING` with cause `OCCUPIED`, is not `SIMULATED` (the glyph is
  drawn beside the blocks that stand), and those cells wait for the hull to leave. A built object is not held (N1);
  the cases are a build the hull arrived during, and cells lost to an explosion (which does not set `modified`) found
  by the verification after a restart. Listed here and not fixed (review m-b), see the keep-out ruling.
- **A world with an unusable `space-objects.dat` rebuilds curated objects every boot**: mined cells refill and broken
  blocks return (no loot is placed).
- **A cell mined out of an object whose build had not finished is filled again** on resume (air only protects what
  stands).
- **Stations have no atmosphere, power or crew** (the existing gap), and a derelict's loot is a `GAMEPLAY-VALUE` that no
  playtest has judged.
- **Hull-triggered activation is proved in-process, not live.** The live proof has one client and no hull, since a hull
  cannot be spawned in production (Context).
- **Light.** The space dimension's ambient light is 0, so a realized object is lit only by its own light blocks and what
  the lightmap gives the End's effects; the live screenshots show a station, a wreck and a rock readable against the stars
  but dim.

## Slice 3 as built: rulings and gaps

Every value below is **provisional until slice 4 measures it**. A ruling is a decision this record did not already make, with
what it costs if it is wrong. `GAMEPLAY-VALUE` marks a value that changes what a player experiences and that no ruling of the
issue set; each is one constant or one line, named in the cost column.

| Ruling | Why | Cost if wrong |
|---|---|---|
| **Wire 3 becomes 4.** `ANOMALY` and `VESSEL` are new kinds and `ion_current` and `vessel_hull` new appearances. | Slice 2's reasoning again: a v3 decoder refuses an unknown ordinal with a misleading message and only when something new is near; a version makes every mismatch an explicit, once-logged refusal. | A slice 2 build and a slice 3 build draw only their own stars for each other from the first packet. |
| **The push is driven from the drift check's own line**, `WeightlessDriftCheck.accelerate`, with the echo of the push's own impulse ignored (`WeightlessPush.ownEcho`) and a pending impulse added to, never overwritten. This edits ADR-0107's code. | A `hurtMarked` impulse every tick restarts the check's 20-tick window, which would let a cheating client move freely inside a field; and an absolute velocity built from one tick's observed move is stopped or tripled by one stalled or bunched packet. With no push the check is bit for bit what it was (a test asserts the equivalence). | One method and one class. |
| **The speed the server grants buys no allowance** (review I2). `WeightlessDriftCheck` tracks the part of the line's velocity that accelerations gave (`granted`: reset to zero when the line is taken from the player after contact, and by an impulse) and makes the window's tolerance, `0.05 + 0.25 x speed`, from the line less that part. With nothing granted the check is bit for bit what it was (a random-stream equivalence test). | The allowance grew with the push for free: a cheat of 0.06 m/tick (1.2 m/s) was rewound 97 times in 2,000 ticks at rest and never inside the field, and crossing the field from rest ends near 11 m/s, which allowed about 3.7 m/s of undetected thrust and kept allowing it after the player left. Now the same cheat is rewound exactly as often inside the field as at rest, at 0.06, 0.08 and 0.2 m/tick. | An honest player carried at up to 11 m/s no longer has the relative tolerance for late packets: with each window end up to one tick late nobody is struck, up to two ticks late some are struck but none rewound, and three ticks late (a 150 ms jitter) about half of 40 simulated crossings are rewound once, onto their own line (a few tenths of a metre). Measured by `WeightlessDriftCheckTest.honestJitterAtGrantedSpeed` and a scratch run. A hit or contact makes the speed the player's own again, so the old tolerance returns. |
| **The push acts on a weightless player who is touching nothing and whose drift line is being tracked.** | A player holding a hull or standing on one is held, and pushing them off a deck that does not move with them would be wrong. | A pushable window of about a second after contact is lost. |
| **A player at rest is pushed about three seconds after they let go; a teleported player at once.** | The drift check takes a line from a window of movement; a teleport sets it directly. This is the check's own rule (ADR-0107), not new. | None; stated so a live run is not surprised. |
| **GAMEPLAY-VALUE: the push's direction is horizontal**, `(cos p, 0, sin p)` for an angle `p` fixed by the object's seed. | A vertical component would carry a drifting player, who has no thrust, out of the slab and into the void below y -128 (y -448 since ADR-0113) in tens of seconds, killing them from an effect meant to be weak. | Less variety of direction; a vertical term is one line in `IonCurrent.direction`. |
| **An anomaly's radius is the object's own** (a type's radius bounds, the default instance 96 m, the approved size); **0.3 m/s^2 is a class constant**. | Keeps the approved value fixed and lets an operator size a field without a new key. | An operator can size a field other than 96 m. |
| **Discovery and bindings share the one `durable_state_records` cap with object state.** At the cap a discovery is not recorded and not sent (reported once per pair) and **the push still acts**; a bind is refused; a new realization defers. | The brief says reuse the cap and its behaviour; a second cap is a second number to tune. The push is the server's effect and the record a convenience. | A flood of discoveries can starve realizations at the cap; one `RecordCap` to split. |
| **An anomaly is `SIMULATED` inside its field; a vessel is `SIMULATED` within the activation range of its hull.** | The glyph of a field or a hull the player is in or beside would cover the sky or ring a real ship: slice 2's reason for a realized object. | A client whose render distance is below the range sees neither the glyph nor the ship in the band. |
| **Discovery does not depend on game mode**; only the push is limited to weightless players. | Discovery is "entering the field", decided from the server's position alone; the push's exclusions are the hook's own. | An operator who flies a spectator through a field has marked it discovered for themselves. |
| **A bind is refused when the vessel is not declared, when it is bound to another ship, and when the ship is bound to another vessel; an identical bind is harmless.** | A hull stays one entry, and Issue #414's re-binding after a restart is idempotent. | An operator must unbind before rebinding. |
| **`space vessels bind` takes the key as a resource location.** | A brigadier word cannot hold a colon. | A vessel key outside that character set can be tracked but not bound by command. |
| **An anomaly can be curated only, and a vessel is declared under `vessels`, never as a type.** | A distribution of hidden fields is not asked for; and a vessel is not placed. | An operator cannot scatter fields. |
| **`VesselDeclaration` does not check replicability itself.** | The catalog refuses it with `KEY_NOT_REPLICABLE` like every other element; a constructor check would make the refusal unreachable and drop the element silently as a parser error. | None. |
| **A vessel becoming tracked or untracked moves the content revision for every observer.** | One global number is what the coalescing key already holds; the 10-tick gap and the byte bucket still bound it. A ship moving does not move it. | Each observer is sent one extra sky when a ship loads, unloads, is bound or unbound. |
| **A discovery is sent urgently, whether or not the observer has a previous sky: it bypasses the 10-tick gap and the bucket's gate, and is charged to the bucket.** (Review minor 4: a player who left the dimension and came back keeps their budget but not their last sky, and a discovery in the first sky back used to wait for the budget; the projector now remembers the visibility version of the sky it forgot.) | A discovery must not wait for the next refresh; charging it keeps the bound at two bursts plus the rate plus one burst a discovery. | A player making many discoveries inside one second can exceed the mean by one burst each. |
| **The bound ships are read every fifth tick, and an observer's aboard ship is asked only while a vessel is tracked.** | A vessel's glyph is angular (a 20 m error at 20 km is 0.06 degrees); a server with no vessels pays nothing. | A fast ship's glyph lags by up to a quarter of a second. |
| **An observer exactly on the centre of a block-built object is told it** (slice 2 told nothing there). | A one-sky gap in the object's identity, found by walking every class to its centre through the service. It is told like an anomaly or a vessel at theirs: direction straight up, `SIMULATED` if it stands. This edits slice 2's code. | One guard in `ContentInterest.individual` and one assertion in `ContentInterestTest`. |
| **A vessel adds no keep-out and no activation of its own; its ship is a hull like any other.** Every ship in the space dimension is already a hull anchor for slice 2's `HULL_RANGE` trigger and its 64 m keep-out, whether or not a vessel is bound to it, so a bound ship keeps block-built content from being placed through it exactly as an unbound one does. An anomaly is not blocks: it is never held, recorded, placed or kept out of, and it may overlap a station or a rock (the overlap is as harmless as two procedural objects overlapping, slice 2's gap). | Binding a name to a ship must not change what the world does round it, and an anomaly's field is nothing a block can collide with. | A parked bound hull holds a nearby object `ACTIVATING` with cause `OCCUPIED` as any parked hull does (slice 2's documented gap). |
| **`space activity` is unchanged: its `records=` counts object state against the cap that discoveries and bindings share** (`space discoveries` shows `durable=` for the whole of it), and `STATE_CAP` means that shared cap is full. No new `ActivationCause`: an anomaly and a vessel have no activation entry. | The activation listing describes what is made real, and neither is. | An operator reading `records=` alone cannot see discoveries filling the cap; `space discoveries` does. |
| **GAMEPLAY-VALUE: `max_vessels` 32 (ceiling 256) and `naked_eye_range_m` 20,000 (ceiling 100,000).** | A tracked reference costs one pose read every five ticks and one entry in a capped sky, so the ceiling is generous; 100 km is five times the approved range and far under where detection belongs to sensors (Issue #35). | Config only. |
| **GAMEPLAY-VALUE: the look.** A discovered anomaly is a translucent glow (alpha 0.30, corona 0.55) in `0x7C6CFF` (colour-safe `0xCC79A7`), pulsing 0.75 + 0.25 sin(0.9 t), not pulsing under reduced motion or reduced flashing; a vessel is a lit disc in `0xC9D3DE` (`0xD7E3EE`). The player gets one action-bar line, "An ion current pulls at you", when they first enter a field. | A field must be findable against black and a hull must look like a body; the pulse is slow (about seven seconds) and there is a real pulse for the accessibility setting to switch off; the message is modest because the push is what the player feels. | Two constants, a palette row and one lang key; the live screenshots are where it is judged. |

**Honest gaps in slice 3.**

- **Hulls are not pushed by the ion current.** Hull forces go through the Ship API and no issue has asked.
- **The push starts about three seconds after a player at rest lets go** (the drift check's own rule), and a player holding a hull
  or standing on one is not pushed.
- **A vessel that already exists is bound by a command or a harness**; one declared with a `spawn` is built by the server and binds
  itself (Issue #414, [ADR-0111](0111-production-vessel-spawning-from-content.md)).
- **A discovered anomaly shows as a glow, not as the real field.** Nothing is built for it, and inside it the world shows the push
  only through the player's motion.
- **Each tracked-set change resends every observer's sky once.**
- **A bound ship's pose is read every fifth tick**, so a fast ship's glyph can lag by up to a quarter of a second.
- **Discovery is entering the field, nothing more**: no scan, no map, no sharing.
- **A one-sky window remains for a player who steps aboard a ship and is told its vessel for up to the 10-tick gap** before the
  entry is dropped: an aboard change is an ordinary change, not an urgent one.

## Slice 4 as built: measured budgets, rulings and gaps

Slice 4 builds no content class. It measures the framework at the approved object counts and decides, number by number, whether
each provisional value of D12 (and of D5 and D6) stays. **It changes one number: the spawned-vessel cap of Issue #414, from 8
(ceiling 32) to 4 (ceiling 8), because a standing ship costs far more than ADR-0111 guessed** (below). Every other default and
ceiling stands. Its other code changes are diagnostics, because the measurement needed them: `space stats` gained a
**`server whole tick`** line, the wall time of the whole tick from Voidcraft's start-of-tick listener to the end of its
end-of-tick listener, and a **`server chunks loaded`** line, the chunks each dimension holds in memory. The first exists because
vanilla's own tick times (the `server:` line) are tallied *before* Fabric's end-of-tick event, so they leave out the space step
and every other end-of-tick system: a run read from them alone reports a tick shorter than the one the server ran
(`TickTimeWindow` holds both rings; its test pins the percentiles and the line). Every number below is in a file under
`verification/issue-38-space-content/pr4/`: the benchmark's in `bench/bench-*.txt`, the reference server's printed from the
committed run by `pr4/analyze-r710.py <run directory>`, the matrix's in `matrix/witness-*.txt`. None comes from an uncommitted run.

### What was measured, where, and what it cannot show

| Part | Machine and method | Shows | Does not show |
|---|---|---|---|
| `pr4/bench/` | this development machine (16 CPUs, JDK 17, a fixed 2 GiB heap, the throughput collector); the real `SpaceSkyService` over a fake world whose block writes are hash-map inserts. A timed quantity is a warm-up and then timed calls, each timed alone (20 and 51 for the table's snapshot, lookup and snapshot object; fewer for the heavier ones: every line prints its counts); the activation, interest and churn scenarios time every tick of one scenario | the framework's own cost: the state table, the activation pass, the sky projection and its bytes, approach and leave 200 times | the engine's cost of a block write or a chunk ticket; "load from disk" reads a file just written, so it is a warm read |
| `pr4/r710/`, `pr4/r710-vessels/` | the Proxmox VM ADR-0003 names (8 vCPU Xeon X5690 at 3.47 GHz, 32.5 GiB, Ubuntu 24.04, OpenJDK 17.0.20, `-Xms12G -Xmx12G`, default G1), in a directory and on a port of its own, `view-distance` 10, `simulation-distance` 8, a flat world, **sharing the VM with the owner's own test server** (a second 12 GiB JVM; load average 1.65 before and 4.79 after); one real client in an Xvfb. The framework part was run five times while the harness was being fixed (the first stood the observer inside a rock and stalled its own build); only the last is committed | the whole server: the engine's cost of a block write and a ticket, the garbage collector, bytes on a real connection | a quiet machine: every number carries the host's load. The flight is 120 jumps of 100 m, one every 1.45 s on average (the console's ssh round trip), 69 m/s over 174 s, and not 100 m/s: the benchmark's byte rates are the 100 m/s ones |
| `pr4/matrix/` | this machine's RTX 4070 Laptop GPU on a real display | frame times, GPU memory (of the whole GPU, the desktop included), pictures, in four renderer variants | a verdict on what is convincing: that is read from the screenshots, below; and no frame time is a budget: ADR-0003 sets none for the client |
| `scripts/space-discovery-smoke.sh`, phase `fly` | two real clients, software-rendered | a hull flown under its own engines across the 20,000 m naked-eye range both ways, holding a rock by its hull alone | frame time |

### The numbers, by cap

| Cap (default / ceiling) | What was measured | Verdict |
|---|---|---|
| `durableStateRecords` (65,536 / 262,144) | A record costs **64 bytes** of file and **176 bytes** of heap: 4.0 MiB and 11 MiB at the default, 16.1 MiB and 44 MiB at the ceiling (ADR-0003 D4's retained Voidcraft heap is 64 MiB at the S tier, 384 at L). The file loads at boot in 8.8 ms (36 ms at the ceiling) and is written, with its fsync, in 11.8 ms (48 ms) on the writer thread, never the tick. **What the tick pays is the snapshot it hands the writer:** a copy of the table that validates its order, **1.9 ms at the default (p95 4.6) and 21 ms at the ceiling**, taken once a second at most and only in a second where the state changed. A lookup is 34 to 66 ns | **Keep both.** A table nobody fills costs nothing. A full one costs one tick in twenty 1.9 ms more while objects are being built or entered, and `ObjectStateTableTest.snapshotAtTheCapStaysLinear` now fails a snapshot that is worse than linear (a sort by key text took 54 ms, D8's own measurement). At the ceiling that tick is 21 ms: 42% of the budget of a tick, once a second, for as long as records keep changing |
| `maxActiveObjects` (32 / 64) | On the reference server: **32 held** at the default with the tickets at their default of 512 chunks, deferring the 18 more rocks in range (`CAP_DEFERRED=18`); **50 held** at the ceiling (all that are in range of the observer), 800 of 2,048 chunks. Held and built, the space step costs **0.20 ms at p50 and 0.60 to 0.65 ms at p95 (max 2.5 and 7.2 ms)** for 32 and for 50 objects, against 0.12 ms, 0.29 ms and 1.7 ms for the same dimension with nothing held. In the benchmark the whole pass over 1, 8, 32 and 64 held, built objects costs 9, 8, 22 and 48 µs a tick on average at 2,048 blocks a tick (the pass, not a cost per object) | **Keep both.** Holding 32 or 50 built objects adds 0.3 to 0.5 ms to the space step's p95 over the same dimension with nothing held (0.09 ms before the vessel stages, 0.29 ms idle), and nothing close to the 2 ms |
| `ticketedChunks` (512 / 2,048) | A rock of radius 24 m holds **16 chunks**. 32 of them hold 512: the default chunk cap and the default object cap **coincide exactly** for the default-sized rock, and an object larger than 24 m holds more than 16 chunks, so it meets the chunk cap first. The cause named for either is `CAP_DEFERRED` | **Keep, and ask the owner** (Owner questions). Nothing is changed |
| `realizationBlocksPerTick` (2,048 / 4,096) | **The space step costs about 2.5 µs a block** (2.3 to 2.9 by budget, from each second's p50 step over the blocks a tick of it placed): **1.4 ms at p50 and 1.8 ms at p95 at 512 blocks a tick, 2.5 / 3.2 ms at 1,024, 5.1 / 6.4 ms at 2,048 and 9.6 / 12.3 ms at 4,096** (the median over the seconds the placer was working of the second's p50 and p95; 24 fresh rocks, 572,603 to 648,964 blocks in all (23.9 to 27.0 thousand each), on the warm server). **The whole tick**, vanilla's part included, was **5.0 / 9.8, 6.4 / 10.4, 9.7 / 12.9 and 14.9 / 17.2 ms**: the typical working second's p95, never near 50 ms; the worst second's p95 was 53.6, 54.2, 57.5 and 51.9 ms; and the fraction of ticks over 50 ms was **3.0%, 2.0%, 4.6% and 3.7%**, which does not follow the budget (see "What the measurements changed"). A rock builds in 0.6 s at 2,048 and in 2.4 s at 512; the 24 rocks took 15 s at 2,048 and 8 s at 4,096, and were not done after 40 s at 512 | **Keep 2,048, and revise the provisional test budget** (below). Lowering it to 512 would meet the 2 ms budget at p95 and cost four times the build time: a ship at 100 m/s crosses the 192 m activation range in 1.9 s, less than one rock's build at 512 |
| `activationRangeMetres` (192 / 512) and the pass | The pass runs every five ticks. In the benchmark, with the grace at 200 ticks, every object is released 200 to 204 ticks after the player left and the last ticket call comes 189 to 202 ticks after (`bench-activation.txt`), and after 200 cycles of approach and leave nothing is held or ticketed (`bench-churn.txt`) | **Keep** |
| `plannedCellCache` (8,192 / 65,536), `cellsPerQuery` (4,096 / 16,384) | In the flight, 288 cells cached of 8,192, hit rate 0.995, never the cap (`cellCapHits=0`); the last query visited 12 to 288 cells (`lastCellsVisited` is the last query's, in the four samples of the flight) | **Keep** |
| `maxVessels` (32 / 256), `nakedEyeRangeMetres` (20,000 / 100,000) | One hull flown 1,500 m under its own engines crosses the 20,000 m range in both directions with neither client missing a sky (`scripts/space-discovery-smoke.sh`, phase `fly`). 32 spawned vessels (bound, so tracked) stood in the sweep with the observer 298 km away, and the space step's p95 was 0.23 to 0.34 ms then, the pose pass included; **an observer within naked-eye range of them was not measured** | **Keep**, unmeasured with an observer in range |
| Network (ADR-0003: 8 KiB/s mean and 16 KiB in a tick) | On the reference server, with a real client: **1.39 KB/s** at rest, **2.05 KB/s** over the flight (69 m/s in jumps), the largest sky **2,863 bytes**. In the benchmark, for 1, 10 and 50 observers at a true 100 m/s: **3.3 KB/s** at the busiest client (2.5 times under the mean) and **3,298 bytes** at most in a tick (5.0 times under), through a belt at the densest the format allows (4,000 milli, 64 bodies): **3.98 KB/s and 3,569 bytes**. The 60% share the projector gives itself is 4,915 B/s | **Keep** `MOVE_RESEND_METRES` 32 m, the 10-tick gap and the 40-tick refresh. The "wire is the likeliest budget to bite" fear of D12 did not come true: the per-session key table is **not built** |
| Memory (ADR-0003 D4: retained Voidcraft heap 64 MiB at S; GC p99 pause 25 ms and max 150 ms; allocation 400 KiB a tick) | **Retained heap: well inside.** The table is 11 MiB at the default cap and 44 MiB at the ceiling, 64 held and built objects 7.3 MiB in the benchmark (its fake world's cells included), and 200 approach-and-leave cycles end 0.03 MiB over where cycle 20 was. On the reference server the heap after a young collection (an upper bound of the live set) was 408 MiB idle, 417 with 32 objects held and built, 432 with 50, 595 over the flight alone and 552 after leaving, the objects' share 9 to 24 MiB. **GC pauses: met in some phases and not in others, and not the framework's to meet.** The young pauses before the vessel stages were 64 ms at the median (p95 114, max 157) over the run, but by phase: 75 ms idle at the start (nothing held), **7 and 8 ms with 32 and 50 objects standing, never over 17 ms for about 3.5 minutes** (inside D4's limits), 74 ms over the flight alone and 51 ms after leaving. **Allocation** was about 1 GiB a second at rest and the same with objects held (992 idle, 961 and 960 with 32 and 50 held), higher while the server builds and sends chunks (1,365 over the flight alone), against a budget of 8 MB a second that this rate cannot resolve | **Keep.** The framework's own allocation per tick was not separated from the rest of the server's; the GC limits of ADR-0003 D4 are exceeded by the reference server's default collector in the idle, building and flying phases (an owner question) |

### What the measurements changed

1. **The provisional test budget of D12, "a space-system tick of 2 ms at p95", is split in two, and the owner is told.** It
   **holds when nothing is being built**: 0.29 ms at p95 idle, 0.65 ms with 32 objects held, 0.60 ms with 50, so it is 3 times under.
   It **does not hold while the placer is working at the default 2,048 blocks a tick**, which was measured three times: the
   space step's p95 in the typical working second was 8.1 ms in the first build after boot (`build32`: 32 rocks, cold), 7.7 ms
   for the 18 rocks added after it (`build64`) and 6.4 ms for a fresh set on the warm server (`b2048`; p50 5.1 ms; the worst single
   tick 10.2 ms), because the engine's cost of a block write (about 2.5 µs) is inside the step. For scale, ADR-0003 D3's *whole*
   Voidcraft p95 is 6 ms at the S tier and 25 ms at the M tier, so the build step alone is the S tier's total. D12 says a
   provisional budget is "confirmed or revised by slice 4's measurements rather than forced", and that no figure is raised to make
   a benchmark look better; this does neither. **The 2 ms at p95 stays the budget of the step at rest. The build step is bounded
   by `realization_blocks_per_tick` at about 2.5 µs a block: a p95 of 6.4 to 8.1 ms at the default and 12.3 ms at the ceiling,
   for as long as a build lasts (15 s for 24 rocks). The goal the 2 ms stood for, a stable 20 TPS, is measured on the whole
   tick**, and there the answer is less comfortable than the step's: **at rest** the p95 is 4.3 to 5.0 ms against ADR-0003's
   whole-server target of 50; **in a warm build set** 9.8 to 17.2 ms at every budget; **in the first builds at 2,048** 27.1 and
   27.0 ms (with 10.7% and 1.2% of the ticks over 50 ms); and **in the flight** 49.4 to 49.9 ms in each of its four windows, which
   meets the target of 50 by 0.1 to 0.6 ms, with 3.5 to 4.8% of the ticks over it and the longest at 101 to 280 ms (the stats
   print p95 and the maximum, so ADR-0003's p99 of 75 ms is not computed). **Ruling: GAMEPLAY-VALUE** (below).
2. **A tick over 50 ms is mostly not explained, and a collector pause explains few of them.** At rest 1 tick of 620 (idle) and none
   of 2,400 (32 and 50 objects held) went over 50 ms; while building, 2.0 to 4.6% did at each of the four budgets (and 10.7% and
   1.2% in the first builds); in the flight 4.1%. A stop-the-world pause of P ms makes the tick it falls in at least P ms long, and a
   pause falls in one tick; so a pause is credited to a second only when it is at least 30 ms, ended in that second, fits inside
   that second's longest tick and is credited to no other second. By that test, of the **40 seconds of the builds** (`build32`,
   `build64` and the four budget sets) in which a tick went over 50 ms, **10 can be a collector pause**, 4 coincide with chunks
   falling away by 100 or more (a finished set's tickets lapsing), 11 are in the first three seconds of a step (new chunks), and
   **15 I cannot explain** (`analyze-r710.py` prints the classes). What those ticks are made of is not shown (the stats print the whole tick's
   percentiles and not its parts); at p50 a working second of the 2,048 set is the vanilla tally (4.3 ms) plus the space step
   (5.1 ms) of a whole tick of 9.7. The young collections themselves were 64 ms at the median (p95 114, max 157) before the vessel
   stages, but by phase: 75 ms idle at the start, 7 and 8 ms while 32 and 50 objects stood, 74 ms over the flight alone; 160 of
   the 224 pauses of the whole log were 50 ms or more (`pr4/r710/gc.log`). No tick of the space step, in the four budgets'
   builds, was over 13.4 ms, and the share of ticks over 50 ms does not follow the budget.
3. **The first realization after boot costs one tick of 144 ms in the step and 653 ms in the whole tick**, in the committed run,
   with no collector pause in that second. I take it for cold code and the first chunks; it was sampled only at the default
   budget, so I do not know what it is at another. Not investigated further (Honest gaps).
4. **Reading `space stats` was wrong in one way, now fixed**: the `server:` line's tick times end before Voidcraft's end-of-tick
   work, so the 2,048 set's working seconds read 4.3 ms at p50 where the whole tick's p50 was 9.7. The `server whole tick` line is
   the one to quote. It still leaves out the work between ticks and other mods' listeners outside Voidcraft's two, so the ticks a
   second the server really keeps (21 in a 30 s window at 8 ships, 11 at 32) is the cross-check.

### What a standing vessel costs (the caps of Issue #414), and what changed

ADR-0111 D10 left `max_spawned_vessels` (8, ceiling 32) provisional for this slice, on a guess that each standing vessel keeps
"about nine world chunks and as many shipyard chunks ticking for ever" and that "32 hulls is about 580 chunks". **The measurement
says the guess was wrong by about a factor of 150, and it changes a number.** A sweep on the reference server (1, 2, 4, 8, 12, 16,
24 and 32 survey skiffs of 299 blocks standing, the player about 298 km from them, nothing else in the world; each count read over 30 s once
everything stood and had settled; `pr4/r710-vessels/`):

| Ships standing | Whole tick p50 / p95 / max (ms) | Ticks over 50 ms | Chunks loaded in `voidcraft:space` |
|---|---|---|---|
| 1 | 8.7 / 11.2 / 28.3 | 0 | 5,326 |
| 2 | 11.5 / 27.4 / 80.4 | 4 of 632 | 8,101 |
| 4 | 17.9 / 21.0 / 27.1 | 0 | 13,651 |
| **8** | **31.1 / 35.8** / 141.8 | 4 of 635 | 24,751 |
| 12 | 47.5 / 52.7 / 65.3 | **159 of 629 (25%)** | 35,851 |
| 16 | 48.9 / 61.6 / 87.0 | 210 of 633 (33%) | 46,951 |
| 24 | 63.7 / 76.8 / 125.4 | 453 of 453 | 69,151 (15 ticks a second) |
| 32 | 89.0 / 108.0 / 143.0 | 338 of 338 | 91,351 (**11 ticks a second**) |

- **Every ship adds 2,775 chunks** (exactly, at every step; the first ship's 5,326 includes about 2,550 the dimension already held)
  **and about 3 ms of every tick up to 12 ships** (3.3 ms a ship from 4 to 8, 4.1 from 8 to 12, 0.35 from 12 to 16 where the tick
  saturates near 50 ms). The vanilla part of the tick (the `server:` line) is the same number, so it is the engine ticking the
  chunks, not Voidcraft's step (0.05 to 0.13 ms in every window).
- **Hull size: a small difference, measured once.** Eight hulls of 23,040 blocks stood at 32.4 ms at p50 and 38.1
  at p95, eight skiffs of 299 at 31.1 and 35.8, in separate runs (1.3 ms, 4%, more at p50), and the big hulls (24 m by 24 m by
  40 m) hold 2,819 chunks each against 2,775. So 77 times the blocks cost about 4% more tick and 1.6% more chunks; the mechanism
  below says a larger hull holds more (templates may be 129 m across, ADR-0111), which was not measured.
- **ADR-0003's whole-server targets for every tier (p50 at most 40 ms, p95 at most 50 ms, p99 at most 75 ms)** hold at 8 ships on
  the reference server, with nothing else in the world, and not at 12; interpolating between the measured 8 and 12, p50 reaches
  40 ms at about 10 ships and p95 reaches 50 ms at about 11. **The S tier's own server p50 target, 30 ms, is already missed by 1 ms
  at 8 ships (31.1)**; at 4 ships (17.9) it holds with room, and interpolating, 30 ms is reached at about 7.7. A server also hosts
  players, ships and combat, which are the other half of the tick.
- **Why, as far as I traced it:** `VsShipAdapter.keepBlockRegionResident` renews a region ticket of the hull's chunk half-extent
  plus a nine-chunk margin (ADR-0030 D2) for every loaded ship, and the engine holds a ticket of that radius as a square of
  chunks loaded at decreasing statuses out to about 26 chunks, ticking the inner ones. I did not trace the engine's chunk
  statuses; the per-ship numbers above are the measurement and the radius is my reading of it.
- **The build of a ship stops the game thread.** The world save before `STANDING` (ADR-0111 D6) took 0.29 to 0.43 s for each of the
  first eight ships and 0.68 to 1.35 s for each of the next 24 (the world held 25,000 to 91,000 chunks by then): 21.6 s of game
  thread in all for 32, in ticks of 0.4 to 1.4 s from the third second of the build on (`pr4/r710/vessel-saves.txt`: the 8 hulls of 23,040 blocks, then
  24 skiffs). **The collector's pauses in that half of the log are the longest of the run**: mostly 46 to 190 ms and the longest 200
  to 776 ms, overlapping those saves (`pr4/r710/gc.log`), so the save is not the only cause of the long ticks.
- **Despawning many at once is dangerous.** Taking all 32 ships away, one a second for 42 seconds, ended the run: about 91,000 chunks lost their
  tickets together, the engine's unload pass saved them in **a single tick that the watchdog timed at 60 seconds**, and it stopped the server
  (`pr4/r710-vessels/crash-report-despawn-all.txt`: the stack is the chunk cache's tick, the chunk map's unload pass and the
  serialisation of a chunk; I read vanilla's unload pass as ignoring its time budget past 2,000 queued chunks, which I did not
  check in its source). **Nothing was measured with fewer ships despawned**, and one ship's 2,775 chunks already exceed that
  2,000 by my reading, so the guide's advice to take them away one at a time and watch the tick is a precaution and not a
  measured safe rate. *(2026-12-22, Issue #473: that reading of the 2,000 was right, and the tickets no longer lapse together:
  gone ships' shipyards are let go of at 40 chunks a tick, [ADR-0030](0030-ship-shipyard-chunk-residency-keep-alive.md)'s fourth
  amendment. The 32-ship run has not been repeated.)*
- **`max_vessel_blocks` and `vessel_blocks_per_tick` were not measured.** No committed file separates the spawner's per-block
  cost (P8's commit) from the rest of the tick: the space step reads 0.05 to 0.13 ms while a vessel builds and the P8 commit is in
  no line. They stay at 25,000 and 2,048, as ADR-0111 set them, **unmeasured**; 8 hulls of 23,040 blocks stood within the 60 s
  the stage sampled, and that is all this run says about them.

**The ruling: `max_spawned_vessels` is 4 by default and 8 at most** (it was 8 and 32). The ceiling is the largest count measured
that meets ADR-0003's every-tier targets (it misses the S tier's own p50 of 30 ms by 1 ms; 7 would meet it, by interpolation, and
was not measured); the default is the share of the tick a decorative, unowned, cold vessel is worth: 4 ships are 18 ms at p50
(the whole tick with no ship was 2.9 ms at p50, `vessels0`), over a third of the tick on this machine. **Ruling: GAMEPLAY-VALUE** (below).

### The renderer matrix: what the screenshots show

`scripts/space-renderer-matrix.sh` ran on this machine's real GPU (an NVIDIA GeForce RTX 4070 Laptop, OpenGL 3.2.0 NVIDIA
615.78.08, on the X display of a Wayland session) with the default pack and two curated rocks, in four variants: **vanilla**,
**Sodium 0.5.13**, **Sodium with Iris 1.7.6 with shaders off**, and **Iris with one named shader pack (Complementary Reimagined
r5.9.3, its hash and Iris's settings in `pr4/matrix/shaderpack.txt`) as an observation**: D14 rules the matrix, and ADR-0060 claims no shader pack, so the fourth is described and nothing
about it is claimed. Each variant ran on a fresh world (a different level seed, so the small procedural rocks of the sky differ
from variant to variant; the curated rocks and the station are the same), looked at the sky from the Cradle, at the rock's glyph
from 230 m, at the rock realized from 15 m, at the station, and at the ion current's glyph once discovered; changed graphics to fast
and fancy; set the render distance to 2 and to 32; reloaded the resource packs as F3+T does; resized the window to 960 x 540 and
1,600 x 900; and stood at x = 2,000,000 (a glyph at 300 m, then the realized rock at 15 m), at z = 2,000,000 (the realized rock),
and at x = 29,999,000. 60 screenshots were taken, 32 kept as JPEG in `pr4/matrix/keyframes/` (eight of each variant), and the
mod list, the GL renderer, every frame time and a pixel count and a framebuffer hash for 12 of the steps are in
`pr4/matrix/witness-<variant>.txt`.

**What I saw, looking at 17 of the 60 screenshots** (vanilla: its six key frames, render distance 2 and z = 2,000,000; Sodium and
Sodium with Iris: the sky and the rock; Iris with the pack: the sky, rock, station, ion current and far-out frames). In the frames
I looked at, vanilla, Sodium and Sodium with Iris show the same picture, which is the result; the fourth is different:

- *The sky from the Cradle* (`*-1-far-sky.jpg`, vanilla, Sodium and Iris with shaders off): a dark blue-grey sky with a
  scattering of white stars, a thin bright line of tiny dots running across the whole width at the horizon (the belt seen edge-on),
  a small pale-blue planet low at the centre, and a dozen or two grey-brown rocks of different sizes drawn as shaded
  ellipses. In a different place in each variant (the seed), the same in kind.
- *The rock realized* (`*-3-rock-near.jpg`): a 48 m block asteroid fills the middle of the frame, dark grey stone with patches of
  darker deepslate, cavities and ledges, lit from one side, with the pale-blue planet beside it and small glyph rocks around it. It
  is the same asteroid, block for block, in the three variants.
- *The station* (`*-4-station-near.jpg`): a wide thin ring with rows of lit teal window panels along its face, a tall mast above
  it ending in a small crown, and a shorter mast and a base below.
- *The ion current* (`*-5-anomaly-glyph.jpg`): a violet halo around a darker disc, with rocks scattered across it and in front,
  and the pale-blue planet and a reddish body at the edges. The glow pulses (its opacity swings between 0.5 and 1), so its
  brightness differs between frames of the same view.
- *At x = 2,000,000 and at z = 2,000,000* (`*-13-x2000000-near.jpg`, `*-14-z2000000-near.jpg`): the curated rock there, realized,
  15 m away: grey stone with deepslate in patches, with edges as clean as at the origin (no visible stepping or tearing in a still
  frame; a still frame cannot show jitter in motion, which `SpaceLargeCoordinateSkyTest` and the golden-value tests cover as
  arithmetic). At *x = 29,999,000* (`*-15-x29999000.jpg`): **stars only**, no body, no glyph: the server sends no sky outside the
  6.5 million metre sector envelope, by design, and the client draws its own starfield.
- *Render distance 2* (`vanilla-7-render-distance-2.jpg`) still draws the whole sky (the sky is not bound to it).
- **With the shader pack** (`sodium-iris-pack-*.jpg`) **the picture is different, and not what Voidcraft draws.** The pack puts its
  own sky over Voidcraft's: a hazy dark horizon with banks of clouds and a dark ground-like floor. **Voidcraft's glyphs are mostly
  washed out**: where the planet and the reddish body are in the other variants there are only faint, flat discs, the glyph
  rocks are not distinguishable, the belt's line of dots is faint at the horizon, the realized rock is a black silhouette (nothing
  lights it), the station is dark with its window grid just visible and its crown lit orange, and the ion current is a dim blue
  disc. The framebuffer is lit (28,000 pixels in the sky) mostly by the pack. This is an observation and not a defect to fix
  here: ADR-0060 claims no shader-pack compatibility until its own issue, and nothing in this record claims one.

**What the numbers say** (`pr4/matrix/witness-*.txt`; frame times are this machine's and are observations, not a budget). The
rows are what the client drew over 10 s (6 s for fast graphics, 8 s at render distance 32), with vsync off and Minecraft's "unlimited" setting (260) as the frame limit:

| Variant | Sky from the Cradle | Beside the realized rock | Fast graphics | Render distance 32 | GPU memory (MiB, before / joined / end) |
|---|---|---|---|---|---|
| vanilla | 1.15 ms mean (p95 1.5, max 5.9), 868 fps | 1.20 ms (p95 1.6, max 9.0), 834 fps | 0.79 ms, 1,263 fps | **16.96 ms (p95 21.6), 59 fps** | 1,585 / 1,675 / 1,623 |
| Sodium | 0.82 ms (p95 1.1, max 3.3), 1,224 fps | 0.89 ms (p95 1.1, max 4.8), 1,121 fps | 0.59 ms, 1,694 fps | 0.83 ms, 1,201 fps | 1,551 / 1,669 / 1,641 |
| Sodium + Iris, shaders off | 0.83 ms (p95 1.1, max 21.4), 1,203 fps | 0.89 ms (p95 1.2, max 5.5), 1,120 fps | 0.59 ms, 1,683 fps | 0.82 ms, 1,218 fps | 1,559 / 1,669 / 1,655 |
| Iris with a shader pack | 1.60 ms (p95 2.3, max 6.5), 624 fps | 1.67 ms (p95 2.3, max 9.2), 601 fps | 1.44 ms, 695 fps | 4.78 ms (p95 5.9), 209 fps | 1,570 / **1,938** / 1,836 |

- **A whole frame, sky and rock and the render-distance-12 world together, takes 0.89 to 1.20 ms** in vanilla, Sodium and Sodium
  with Iris (shaders off) beside the realized rock, and Sodium and Iris with shaders off are within noise of each other. No frame
  without the sky was measured, so the sky's own share is not separated.
- **The framebuffer changed at every one of the 12 steps that have a pixel count, in each of the three claimed variants**
  (fast, fancy, render distances 2 and 32, before and after a resource reload, both resizes, x = 2,000,000 near): the count is
  non-zero and the hash differs from every other step's. That shows a frame was drawn and changed; it does **not** show the sky is
  in it (the client's own stars and the pulsing glow also light pixels), so "the sky survives each change" rests on the
  screenshots I looked at (the sky in render distance 2; x = 2,000,000 and z = 2,000,000 near), and on the sky renderer holding no
  GPU object and no resource (it draws immediate-mode with a built-in shader), so a resource reload has nothing of it to rebuild.
  The other 43 screenshots are unexamined.
- **One thing I cannot explain:** vanilla at render distance 32 ran at 59 fps, a median of 16.6 ms, which is one refresh of a 60 Hz
  display, where Sodium and Sodium with Iris ran the same step at 1,200 fps. The run does not separate a compositor throttle from a
  rendering cost; not repeated (Honest gaps).
- The shader pack costs about twice Sodium's frame time at the sky and **270 MiB of GPU memory**, and 4.8 ms a frame at render
  distance 32; it is the only variant that shows a cost, and what it draws is mostly not Voidcraft's sky.

### Rulings I made (GAMEPLAY-VALUE), with the cost if each is wrong

- **`realization_blocks_per_tick` stays 2,048 and the 2 ms budget is split.** If the owner wants the 2 ms to hold while a rock is
  being built, the value is **512** (1.8 ms at p95 measured): a rock then takes 2.4 s to appear instead of 0.6 s, and a ship at
  100 m/s is on top of it before it is done. If 2,048 is wrong the other way, a slower machine builds in the same number of ticks
  at a larger share of each: the whole tick has about four times the headroom here (12.9 ms at p95 against 50).
- **`max_spawned_vessels` becomes 4 (ceiling 8), from 8 (ceiling 32).** If 4 is wrong (too low): a server that wants 5 vessels
  raises it in its own `limits`, up to 8, and pays about 3 ms a tick each on the reference machine; a faster machine pays less. If 8
  is wrong (too high): a server at 8 sits at 31 ms at p50 with nothing else running, which misses the S tier's own 30 ms by 1 ms,
  and leaves little for players and combat; the operator lowers it. The cost of the old 32 was 11 ticks a second and a watchdog
  kill on despawn.
- **The state table's cap stays 65,536.** If it is wrong, high: a full table costs a 1.9 ms tick once a second while records are
  changing; low: a new realization is deferred with `STATE_CAP`.

### Owner questions (nothing changed)

- **Is 512 chunks still the default ticket cap?** It is exactly 32 rocks of 24 m, and an object larger than that holds more than
  16 chunks and so meets it first. Raising it costs memory and ticking chunks; its ceiling, 2,048, was measured at 800 chunks held
  with 50 objects.
- **Should a vessel nobody is near hold 2,775 chunks?** The per-ship cost is the nine-chunk keep-alive margin of ADR-0030 D2, which
  keeps a ship resident for physics whoever is near. A smaller margin for a parked, unowned, cold hull would let a server hold more
  vessels; it is the adapter's rule and a different issue's, and slice 4 changes nothing there.
- **The world save before a vessel stands** (ADR-0111) pauses the game thread for 0.3 to 1.3 s a ship (21.6 s for 32). With the
  cap at 4 that is about 1.5 s at boot. The alternative, waiting for the engine's autosave, delays binding by up to five minutes and
  needs a mixin.
- **ADR-0003 D4's GC limits (p99 pause 25 ms, max 150 ms) are not met by the reference server's default G1** with this mod stack,
  idle, with a real client joined: the young pauses were 64 ms at the median before the vessel stages. The framework does not cause
  them (the rate of allocation is the same with and without it), but the issue asks that the memory budgets pass; tuning the
  collector (a smaller young generation, a pause target) was not tried.
- **Do you want the 2 ms to hold while building (512 blocks a tick)?** See the rulings.

### Honest gaps (slice 4)

- **The reference-server numbers are one shared VM's**: the owner's own test server runs on it (load 1.7 to 4.8), one client was
  joined, and the collector is the default G1 with a 12 GiB heap, untuned. Each number above is the committed run's, and
  `analyze-r710.py` prints it. A tick over 50 ms is explained only in part (item 2 of "What the measurements changed").
- **The first realization after boot is one tick of 144 ms** (653 ms for the whole tick). I did not find which part of it is
  cold code and which is the first chunk work, nor what it is at a block budget other than 2,048.
- **Network at 10 and 50 observers is the benchmark's, not the reference server's**: the server run had one client, and its flight
  is 69 m/s in 100 m jumps. The benchmark drives the real `SpaceSkyService` and counts the real encoded bytes, but not a connection.
- **Allocation per tick (ADR-0003 D4: 400 KiB at S) was not measured for the framework alone**; the JVM-wide rate is about 1 GiB a
  second with and without it, which cannot resolve 8 MB a second.
- **The renderer matrix is one machine's** (an NVIDIA RTX 4070 Laptop on a Wayland session) and the frame times are observations.
  Vanilla at render distance 32 ran at 59 frames a second, one refresh of a 60 Hz display, where the same step ran at 1,200 in the
  other variants; I do not know whether that is a compositor throttle or a cost. With a shader pack the sky is mostly not Voidcraft's.
  **I looked at 17 of the sixty screenshots**: vanilla's six key frames and its render-distance-2 and z = 2,000,000 frames, the sky and
  the rock of Sodium and of Sodium with Iris, and the sky, rock, station, ion current and far-out frames of Iris with the pack. The
  rest are judged by their pixel counts and hashes only, so "the same picture" for Sodium and Sodium with Iris rests on two frames
  each and on the counts. No render budget exists for the client in ADR-0003; the frame times are reported, not judged.
- **The vessel sweep ran with the ceiling of 32** that was in force; it cannot be repeated above 8 without that ceiling. Its tail is
  a watchdog crash my cleanup step caused by despawning 32 ships at once (`R710_DESPAWN_ALL=1`), kept as evidence. The committed
  `vessels` stage (8 hulls, then 8 and 24 skiffs under 32) is likewise the old shape of that stage: the script now builds 4 and 8 hulls.
- **Despawning fewer ships at once, the spawner's per-block cost and an observer within naked-eye range of 32 vessels were not measured.**
- **The 512-chunk ticket cap and the 32-object cap coincide for a rock of 24 m** (an owner question above), and the cost of a
  ticket in the engine (the chunk loading that follows it) is inside the build numbers and not separated from them.
- **The vessel smoke's 44 of 44 on the final code is not committed**: `scripts/vessel-spawn-smoke.sh` was re-run (its log is in my
  scratch directory) and the evidence of Issue #414 stands; the other three smokes' evidence was refreshed.

## Rejected options

- **Per-object Minecraft entities for far content.** Entities cost per-tick work for content nobody can
  reach; a projection costs nothing until observed.
- **A chunk generator that emits objects.** Elegant for placement, but the activation, state and
  diagnostics logic is needed anyway, and activation-driven realization is testable in pure code.
- **Vanilla forced chunks.** Persisted and unreferenced; see Context.
- **Extending `space.dat` to schema 3.** Synchronous whole-file rewrites and a shared 65,536-record cap.
- **A datapack loader.** No precedent, and reload semantics would be new.
- **Putting procedural objects in `CelestialRegistry`.** Its caps (8,192 bodies) and its persistence
  (every body saved) are right for stars and wrong for a hundred thousand rocks.

## Honest gaps

- **Block-built content exists only in the world's band** (384 m in generation 1, 1,024 m in generation 2, ADR-0113). A ship
  flying above or below it meets sky glyphs and virtual content only.
- **A spawned vessel holds 2,775 chunks and costs about 3 ms of every tick for ever**, because no ship unloads (ADR-0005 O4) and
  the adapter keeps every chunk within nine of a ship resident (ADR-0030 D2): slice 4 measured it and lowered
  `max_spawned_vessels` to 4 by default and 8 at most (Slice 4 as built; Issue #414, ADR-0111 D10).
- **A small body can be drawn over a larger one it is not in front of.** The wire carries no distance, so
  the client draws bodies largest first. Sending the order from the server would disclose a rank.
- **A client and a server on different mod versions cannot read each other's sky.** The wire is version 4
  and the client logs one line per connection and draws its own stars only.
- **Stations are block structures with no ship atmosphere or power.** Slice 2 builds them, sealed, so a later issue can
  give them air.
- **Hulls are not affected by the ion current** (the slice 3 gap above).
- **Object counts were measured by slice 4 on the reference server** (one shared VM, one client) and none was changed except the
  spawned-vessel cap; the 512-chunk ticket cap and the 32-object cap coincide for a rock of 24 m, and a larger object meets the
  chunk cap first (an owner question in "Slice 4 as built").
- **Frame times from a software rasterizer mean nothing for a player's hardware**, and are labelled
  as such wherever they appear; the renderer matrix's are from a real GPU, one machine's, and observations.

## Verification

Every suite runs in `./gradlew build`. Slice 1 adds `ContentRandomTest`, `ContentCatalogTest`,
`ObjectPlannerTest`, `ContentInterestTest`, `SpaceObjectsPersistenceTest`, `SkyProjectionCodecTest`
(v2), `SpaceSkyServiceContentTest`, `SpaceContentIntegrationTest`, `SpaceContentFilesTest`, `StrictJsonTest`,
`ReloadReportTest`, `SkySceneTest`, `SkySceneCacheTest` and `SpaceChannelsAreClientboundOnlyTest` (D13's
tripwire), plus a live single-client run recorded under
`verification/issue-38-space-content/`.

Slice 2 adds `ActivationPolicyTest`, `ContentClassTest`, `ObjectStateTest`, `RockBlueprintTest`, `StationBlueprintTest`,
`DerelictBlueprintTest`, `LootTableTest`, `BlueprintsTest`, `BlockBoxTest`, `BudgetedPlacerTest`, `StructureAuditTest`,
`ObjectStateTableTest`, `ActivationManagerTest`, the `Near` and `Simulated` groups of `ContentInterestTest`,
`SpaceSkyServiceActivationTest`, the schema 2 groups of `SpaceObjectsPersistenceTest`, `DebouncedWriterTest`,
`ObjectsPersistenceTest`, `SpaceMaterialIdsTest`, `SpaceActivityReportTest`, the wire version 3 tests of
`SkyProjectionCodecTest`, the `SIMULATED` group of `SkySceneTest`, `SkySettingsTest`, `CelestialKeyTest`, and a live
run, `scripts/space-realization-smoke.sh`, recorded under `verification/issue-38-space-content/pr2/`. The review fixes
added the `Refusal`, `TickIsolation`, `Occupied`, `Priority`, `Listing`, `Loot` and `Verify` groups of
`ActivationManagerTest`, the `Occupied`, `Priority` and `Repair` groups of `BudgetedPlacerTest`, and
`DebouncedWriterTest`'s throttling, interrupt and ordering tests. The second review's fixes added `KeepOutTest`,
`RealizationFailuresTest`, the `Failure` group of `BudgetedPlacerTest`, the `BuildFailure` group of
`ActivationManagerTest` and the clearance-shortcut pins of `RockBlueprintTest`. Later slices append their suites here.

Slice 3 adds `IonCurrentTest`, `VesselRecordsTest`, the anomaly and vessel groups of `ContentClassTest`, `ContentTypeTest`,
`ContentRecordsTest`, `SkyAppearanceTest` and `CelestialKindTest`, `RecordCapTest`, `DiscoveryLedgerTest`,
`VesselRegistryTest`, `ObjectStateTableTest` (the shared cap), `ContentInterestVisibilityTest` (anomalies, vessels and the
every-class walk), the anomaly and vessel groups of `ContentCatalogTest`, `ActivationManagerTest.NotBlocks`,
`BlueprintsTest.notMadeOfBlocks`, `SkyProjectorTest.Discovery`, the version 4 tests of `SkyProjectionCodecTest`,
`SpaceSkyServiceDiscoveryTest` (including the two-observer wire test on encoded bytes), `SpaceSkyServiceVesselTest`,
`SpaceDiscoveryIntegrationTest`, the schema 3 groups of `SpaceObjectsPersistenceTest` and `ObjectsPersistenceTest`,
`SpaceDiscoveryRestartTest`, `WeightlessDriftCheckTest.Acceleration`, `WeightlessPushTest`, `VesselPosesTest`,
`SpaceDiscoveryReportTest`, `SpaceDevCommandsTest`, `SpaceContentFilesTest` (the slice 3 pack and limits), and the anomaly and
vessel group of `SkySceneTest`, and a live run with **two real clients**, `scripts/space-discovery-smoke.sh`, recorded under
`verification/issue-38-space-content/pr3/` (88 of 88 assertions with slice 4's `fly` phase, 80 before it; its live mutations, one of
which survived and one of which shows the push's order is a convention, are in that directory's README).

Slice 4 adds `TickTimeWindowTest`, `ObjectStateTableTest.snapshotAtTheCapStaysLinear`, `SpaceSkyServiceActivationTest.Churn`,
`SpaceLargeCoordinateSkyTest`, the lowered-cap tests of `ContentRecordsTest`, `SpaceContentFilesTest` and `VesselCatalogTest`, and the
measurements: the benchmark (`pr4/bench/`), the reference-server run (`scripts/space-content-r710-run.sh`: `pr4/r710/` and
`pr4/r710-vessels/`), the renderer matrix (`scripts/space-renderer-matrix.sh`: `pr4/matrix/`), the discovery smoke's `fly` phase, and
`docs/space-content-acceptance.md`, which maps every acceptance criterion and required experiment of the issue to its evidence and
its command. The three earlier live proofs were re-run on the final code: `scripts/space-content-smoke.sh` 25 of 25,
`scripts/space-realization-smoke.sh` 73 of 73 (their evidence refreshed); `scripts/vessel-spawn-smoke.sh` 44 of 44 as well, with the
lowered cap (Issue #414's committed evidence stands).

## Amendment (ADR-0184, 2026-12-27)

Hidden anomalies are also found by a ship's space sensor within its anomaly reach; every player aboard her then discovers it as if they had flown in (rule change R6, [ADR-0184](0184-scanning-in-space-survey-instruments-and-the-long-range-array.md) D4). The operator's `sensors.anomaly_detection` switch turns it off.
