# ADR-0109: A data-driven space content framework: versioned placement, interest, staged activation, and one sky renderer

- **Status:** **Proposed.** Written before slice 1 of Issue #38 was built, and updated as each of the
  four slices lands. Each slice's section says which decisions it implements.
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

- **The dimension is 384 m tall** (`min_y` -64, `height` 384) although the sector lattice is three
  dimensional. Block-built content can only exist in that slab.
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
pushed, and merged to `main`. Issue #38 closes only after the last.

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
  teleport, and whether slice 2 needs a nearer test field is decided in slice 2.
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
  threshold, the 10-tick gap and the 2-second refresh are provisional implementation and test values.**
  Slice 4 measures them against ADR-0003's network budget before they become accepted defaults.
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
  provisional like the other values, and slice 4 measures them; the 8 KiB/s they are a share of is not
  provisional.
- **Wire v2** appends one `SkyAppearance` byte per entry and the new kinds. The codec reads only
  version 2, as version 1 was the only one it read before. Appearance is chosen by the content pack and
  looked up on the server, so persisted bodies need no new field.
- **A content revision joins the projector's coalescing key**, so a reload is sent promptly: on the next
  tick, subject to the byte budget.

## Decision D6 (ruled, slice 2): Activation is per object, with hysteresis, and protection beats the cap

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
  diagnostics with its cause, and a deferral is warned about once.
- **Causes** are an enumerated set: `PLAYER_RANGE`, `HULL_RANGE`, `GRACE`, `HYSTERESIS`,
  `CAP_DEFERRED`, `CAP_EVICTED`, `BUDGET_BACKLOG`, `CHUNKS_NOT_RESIDENT`, `STATE_CAP`,
  `RESTORED_FROM_SAVE`.
- **`SpaceLod.SIMULATED`** is appended in this slice, because realization is the code that assigns it.
  It tells the client the object exists as real blocks, so it stops drawing the sky glyph. Identity is
  the same key throughout, so an approach or a retreat neither duplicates nor drops an object.

## Decision D7 (slice 2): Realization is budgeted, fills air only, and uses tickets that lapse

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

## Decision D8 (ruled): Persistence is a sibling file with its own schema, written off the tick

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

## Decision D9 (slice 3): Discovery is per player, and hidden content is filtered before the wire

- **A `DiscoveryLedger` records `(player, object)` pairs**, persisted in schema 3. The existing
  `KnowledgeLedger` is scoped to station seats and ship contacts and cannot hold a non-ship object.
- **A hidden anomaly is discovered by entering its 96 m field**, and then stays discovered for that
  player. Another player's view is unaffected.
- **Visibility is decided on the server per player, before projection.** The coalescing key gains a
  per-player visibility version, so a discovery is sent at once and is never suppressed by the
  existing bucket. A test with two observers asserts at the wire level that the second never receives
  the hidden entry.

## Decision D10 (ruled, slice 3): The ion current pushes weightless players and is server authoritative

- **Strength 0.3 m/s^2**, in a **96 m** field, in a direction fixed by the object's seed. It affects
  **weightless players only**. Hull effects are deferred, since hull forces go through the Ship API.
- **The push is applied as a server impulse** (`setDeltaMovement` with `hurtMarked`), after the crew
  life-support hook's drift check each tick. A velocity change without `hurtMarked` is read by the
  drift check as an unexplained deviation and rewound after three strikes in ten seconds.
- **Discovery and the effect are decided from server state** (D13).

## Decision D11 (ruled, slice 3): Vessels are tracked references to ships that already exist

- A vessel object binds to a ship that exists, by an operator- or harness-supplied reference. The
  binding is persisted. **Spawning a vessel in production is not built**, for the reasons in the
  Context, and is a follow-up issue.
- **A vessel is visible in the sky within `nakedEyeRangeMetres`, 20,000 m by default (ruled).** It is a
  configurable initial default to validate in live testing, not an architectural constant. Beyond it,
  detection belongs to the sensor system (#35).
- **Visibility is the server's decision** (D9). The client renders only what the server sent it, and it
  never enumerates ships or decides what it may see. The ship the player is aboard is never projected
  to them.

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
| `durableStateRecords` | 65,536 | 262,144 |
| `plannedCellCache` | 8,192 | 65,536 |
| `cellsPerQuery` | 4,096 | 16,384 |

- **`projectedPerObserver` cannot exceed 64**, `LodPolicy.standard()`'s own cap. The interest manager
  takes the lower of the two, so a larger setting would do nothing, and 256 entries at the longest keys
  are 38,672 bytes, over the 16 KiB per-tick ceiling. A value above 64 falls back to the default with a
  warning like any other. Raising the cap means raising the policy and answering the per-tick limit
  first.
- **Provisional test budgets**, to be confirmed or revised by slice 4's measurements rather than
  forced: the defaults above and a space-system tick of **2 ms at p95**. ADR-0003's S-Patrol network
  limits stay hard: **8 KiB/s mean and a 16 KiB per-tick ceiling**. No figure is raised to make a
  benchmark look better. The goal is a stable 20 TPS and predictable multiplayer behavior.
- **The wire is the likeliest budget to bite.** A key travels as ASCII on every refresh. If slice 4
  measures it over budget, a per-session key table with delta sends is the measured optimization, and
  it is not built speculatively.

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

- **Block-built content exists only in the 384 m slab.** A ship flying above or below it meets sky
  glyphs and virtual content only. A taller dimension is a follow-up that affects saved worlds.
- **Vessels cannot be spawned in production.** A follow-up issue covers a no-player stage and its chunk
  cost.
- **A small body can be drawn over a larger one it is not in front of.** The wire carries no distance, so
  the client draws bodies largest first. Sending the order from the server would disclose a rank.
- **A client and a server on different mod versions cannot read each other's sky.** The wire is version 2
  and the client logs one line per connection and draws its own stars only.
- **Stations are block structures with no ship atmosphere or power.**
- **Hulls are not affected by the ion current.**
- **Object counts are proposals** until slice 4 measures them on the reference server.
- **Frame times from a software rasterizer mean nothing for a player's hardware**, and are labelled
  as such wherever they appear.

## Verification

Every suite runs in `./gradlew build`. Slice 1 adds `ContentRandomTest`, `ContentCatalogTest`,
`ObjectPlannerTest`, `ContentInterestTest`, `SpaceObjectsPersistenceTest`, `SkyProjectionCodecTest`
(v2), `SpaceSkyServiceContentTest`, `SpaceContentIntegrationTest`, `SpaceContentFilesTest`, `StrictJsonTest`,
`ReloadReportTest`, `SkySceneTest`, `SkySceneCacheTest` and `SpaceChannelsAreClientboundOnlyTest` (D13's
tripwire), plus a live single-client run recorded under
`verification/issue-38-space-content/`. Later slices append their suites here.
