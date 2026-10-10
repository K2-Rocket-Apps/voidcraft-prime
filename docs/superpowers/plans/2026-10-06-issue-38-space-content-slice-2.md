# Space Content Framework, Slice 2 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development
> (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use
> checkbox (`- [ ]`) syntax for tracking.

**Goal:** Content near a player becomes real. An object is activated when a player or hull nears it, held by
timed chunk tickets, built from blocks through a budgeted air-only placer, remembered across restarts in
`space-objects.dat` schema 2, and shown to clients as `SIMULATED` so they stop drawing its sky glyph. Stations and
derelicts join asteroids as block-built classes.

**Architecture:** Pure domain code decides everything (`ActivationManager`: states, causes, protection, cap,
eviction, tickets; `BudgetedPlacer`: the per-tick bound, residency and air-only rules; `StructureBlueprint`: what
an object is made of). The platform only supplies a `RealizationWorld` port (a model-level interface, because
`adapter-fabric` may not see the domain), a debounced off-thread writer persists an immutable snapshot, and the
sky projector tells each observer `SIMULATED` for an object that is realized, held and within its activation range.

**Tech Stack:** Java 17 (JDK 17 only), Gradle 8.12 with Fabric Loom 1.10.5, JUnit 5, Gson (platform modules only),
Fabric API 0.92.6, Minecraft 1.20.1.

**Spec:** [`docs/decisions/0109-space-content-framework.md`](../../decisions/0109-space-content-framework.md),
decisions D1 (slice 2 row), D6, D7, D8 (schema 2), D12 (the new caps). Slice 1's plan
(`2026-10-06-issue-38-space-content-slice-1.md`) and its ledger hold every convention inherited here.

## Global Constraints

- **JDK 17 only.** `export JAVA_HOME=/home/kihi2024/.local/jdks PATH=/home/kihi2024/.local/jdks/bin:$PATH` before
  every Gradle command. Inward modules are subprojects (`./gradlew :voidcraft-domain:test --tests '...'`); the six
  platform modules are source roots of the root project (`./gradlew :test --tests '...'`, never bare `test`).
  **Quote every `--tests` pattern** (zsh).
- **No new dependency, never `--write-locks`, `--refresh-dependencies` or `--write-verification-metadata`.**
- **Module edges (ADR-0002):** `model` uses nothing; `contract` uses `model`; `domain` uses `model`; `application`
  uses `model`, `contract`, `domain`; `persistence` and `replication` use `model`, `contract`, `domain`;
  `adapter-fabric` uses `model`, `contract`, `application` (**not** `domain`); `bootstrap` uses everything.
  So a port that `adapter-fabric` implements and the domain calls lives in `model` (`RealizationWorld`).
- **Inward modules name only `java.*`** and their allowed modules (no Gson, slf4j, `net.minecraft`), and compile
  with `-Werror -Xlint:all`. `bootstrap` may not touch `net.minecraft.network`.
- **Format (`checkFormat`):** 120 columns, no tabs, UTF-8, LF, no trailing whitespace, final newline. Run it often.
- **Enums written by ordinal are append-only** (`SpaceLod`, `CelestialKind`, `SkyAppearance`, `ContentClass`).
- **No placeholder constants, fields, causes or config keys.** Each `ActivationCause`, `ContentClass`,
  `CelestialKind`, `SkyAppearance`, `SpaceLod` and limit lands in the task whose code produces it.
- **Approved values (provisional until slice 4 measures them, and every doc says so):** player trigger 192 m of the
  object's edge, release 256 m then a 10 s (200 tick) grace, hull trigger 320 m, a type's override up to 512 m,
  32 active (ceiling 64), 2,048 blocks a tick (ceiling 4,096), 65,536 durable records (ceiling 262,144), 512
  ticketed chunks (ceiling 2,048). A value past its ceiling falls back to its default with a warning, never
  clamped.
- **Server authority is the long-term invariant.** No client-to-server space channel is added;
  `SpaceChannelsAreClientboundOnlyTest` stays green. A client never supplies a position.
- **Block-built content is confined to the 384 m slab;** every class in this slice is block-built, and
  `ContentType`'s radius bound already keeps any object inside it.
- **Vessels are not in this slice. No garbage collection.** Do not edit `VISION.md` or
  `docs/GITHUB_PROJECT_PLAN.md`, and add no issue link to them.
- **Never push, open a PR or file an issue.** Commit locally; every commit message ends with
  `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>` and
  `Claude-Session: https://claude.ai/code/session_01Ujz9iwAjhrdDDcd1owo1aC` (pass the message with `git commit -F -`).
- **Gameplay values are rulings.** Anything the ADR does not rule on goes in the ADR and the guide and in the
  ledger as `Ruling: GAMEPLAY-VALUE ...`.

## Review Focus

Failure modes the spec implies that a happy path would not catch, most likely first. The task named owns the test.

1. **A protected object evicted at the cap.** Never: with the cap full of objects a player is inside the range of, a
   new demand is `DEFERRED` with `CAP_DEFERRED`, nearest first then by key; only an object held by hysteresis or
   grace is evicted, longest unprotected first then by key, and only if that actually makes room. (Task 5,
   `ActivationManagerTest.Cap`.)
2. **A restart in the middle of a realization erasing what a player did.** The placer only ever writes into air:
   a block a player placed before the resume survives, and a resume builds from the radius, seed and centre
   recorded when the work began, not from a type edited since. A mined-out cell of an *unfinished* object is
   refilled (air-only protects what stands, not what is absent) and a test says so, so it is a stated behaviour.
   (Task 3 `BudgetedPlacerTest.AirOnly`, Task 5 `ActivationManagerTest.Resume`.)
3. **Two players near one object.** One entry, one placer job, one ticket renewal set per period, one realization.
   (Task 5, `ActivationManagerTest.TwoObservers`.)
4. **A hull and a player on the same object.** The player is the cause shown; when the player leaves the hull alone
   keeps it protected (`HULL_RANGE`), with no flapping through `RELEASING`. (Task 5, `ActivationManagerTest.Hull`.)
5. **The placer under a backlog and a chunk that is not resident.** At most `blocksPerTick` writes and
   `8 x blocksPerTick` examined cells a tick however many jobs are queued; a section whose chunk is not resident is
   never written to, never loaded synchronously, and does not stop another job's progress; the job reports
   `CHUNKS_NOT_RESIDENT` and resumes when the chunk arrives. (Task 3, `BudgetedPlacerTest.Bounds`.)
6. **The durable-state cap.** At the cap an object with no record defers with `STATE_CAP` and says so once; objects
   that already have a record still activate; nothing realized is lost. (Task 5, `ActivationManagerTest.StateCap`.)
7. **Schema 1 migrating, a corrupt or newer file left alone.** A schema 1 file decodes to the same pin and no
   states, and the next write is schema 2. A corrupt or newer file is never overwritten, by the store or by the
   writer, and procedural content is off. (Task 4, `SpaceObjectsPersistenceTest.Migration`,
   `ObjectsPersistenceTest.NeverOverwritten`.)
8. **A type's radius range edited after an object was realized.** It keeps the radius, seed and centre it was
   realized with, in the world, in activation and in the sky glyph. (Task 5/6, `...RecordedGeometry`.)
9. **Identity through approach, retreat and restart.** The same key throughout; a restart neither duplicates nor
   loses a realized object, and the verification pass of an intact unmodified object writes zero blocks. (Task 5.)
10. **`SIMULATED` reaching a client wrongly.** Never for an object that is not realized, never for an observer
    beyond its activation range, and a client draws nothing for it. (Task 6.)
11. **Persistence on the tick.** Writes are debounced, atomic, off the server thread from an immutable snapshot, and a
    failed write is retried, not lost; shutdown flushes synchronously. (Task 4, `DebouncedWriterTest`.)
12. **The `modified` bit.** Set by a player's change inside the footprint (with a one block margin) and not outside,
    idempotent, persisted, and it stops the loot being refilled. (Task 5, `ActivationManagerTest.Touch`.)
13. **A crash that lost chunks the file says were realized.** An unmodified realized object is verified, air-only,
    the first time it activates after a boot; a modified one is left exactly as the world has it. (Task 5.)

## File Structure

Create (`M` = `modules`):

| Path | Responsibility |
|---|---|
| `M/voidcraft-model/.../model/content/ActivationPolicy.java` | The approved ranges, grace and the pass interval, as arithmetic |
| `.../content/ObjectState.java`, `SpaceMaterial.java`, `LootStack.java`, `RealizationWorld.java` | Durable record, abstract palette, a loot stack, the world port |
| `.../content/ActivationState.java`, `ActivationCause.java` | The state machine's vocabulary (Task 5) |
| `M/voidcraft-domain/.../content/structure/StructureBlueprint.java`, `Blueprints.java`, `RockBlueprint.java`, `StationBlueprint.java`, `DerelictBlueprint.java`, `LootTable.java`, `BlockBox.java` | What an object is made of: a deterministic function of `(class, key, seed, radius)` |
| `.../content/BudgetedPlacer.java`, `PlacementJob.java`, `StructureAudit.java` | The per-tick bounded air-only writer and the read-only comparison |
| `.../content/ObjectStateTable.java`, `ObjectIndex.java`, `RealizationView.java`, `ActivationManager.java`, `ActivationSnapshot.java` | Durable table with its cap; candidate lookup; what interest asks; activation |
| `M/voidcraft-persistence/.../space/DebouncedWriter.java` | Off-thread debounced atomic saves of an immutable snapshot |
| `M/voidcraft-bootstrap/.../space/ObjectsPersistence.java` | Load once, never overwrite what could not be read, hand snapshots to the writer |
| `M/voidcraft-adapter-fabric/.../space/SpaceRealizationWorld.java`, `SpaceMaterials.java`, `SpaceFootprintWatch.java` | `RealizationWorld` over a `ServerLevel`, the material mapping, the player change hooks |
| `scripts/space-realization-smoke.sh`, `verification/issue-38-space-content/SpaceRealizationWitness.java.txt` | The live decision |

Modify: `ContentClass`, `ContentType`, `ContentLimits`, `CelestialKind`, `SkyAppearance`, `SpaceLod`,
`SpaceObjectsSnapshot`, `SpaceObjectsCodec`, `ContentInterest`, `SpaceSkyService`, `SkyProjectionCodec`, `SkyScene`,
`SkyPalette`, `SpaceContentFiles`, `SpaceRuntime`, `SpaceDevCommands`, `SpaceDiagnostics`, `VoidcraftBootstrap`,
`default-pack.json`, `docs/space-content.md`, `docs/dev-commands.md`, `AGENTS.md`, ADR-0109, `scripts/space-content-smoke.sh`.

---

### Task 1: Caps, the activation range, and the arithmetic of the ranges

**Files:**
- Create: `M/voidcraft-model/src/main/java/dev/voidcraft/model/content/ActivationPolicy.java`
- Modify: `ContentLimits.java`, `ContentType.java`, `SpaceContentFiles.java` (`limits`, `type`)
- Test: `ContentRecordsTest`, `ContentTypeTest`, new `ActivationPolicyTest` (model), `SpaceContentFilesTest` (bootstrap)

**Interfaces:**
- Produces:
  - `ContentLimits` gains, after `cellsPerQuery`: `int maxActiveObjects` (32, ceiling 64), `int realizationBlocksPerTick`
    (2,048 / 4,096), `int activationRangeMetres` (192 / 512), `int ticketedChunks` (512 / 2,048), `int durableStateRecords`
    (65,536 / 262,144); public `CEILING_*` constants; the 8-argument constructor stays and delegates with the new
    defaults, because fourteen call sites build limits from the slice-1 eight.
  - `ContentType` gains `OptionalLong activationRangeMetres` (1 to `ContentType.MAX_ACTIVATION_RANGE_METRES` = 512); the
    six-argument constructor delegates with `OptionalLong.empty()`.
  - `final class ActivationPolicy`: `HYSTERESIS_METRES = 64`, `HULL_MARGIN_METRES = 128`, `GRACE_TICKS = 200`,
    `PASS_INTERVAL_TICKS = 5`, `TICKET_RENEW_TICKS = 20`, `TICKET_LIFESPAN_TICKS = 60`, `EXAMINE_FACTOR = 8`;
    `static long playerRange(ContentType, ContentLimits)` (the type's override, else the limit),
    `releaseRange(...)` (= player + 64), `hullRange(...)` (= player + 128, so 320 by default), `hullReleaseRange(...)`
    (= hull + 64).
  - Limit keys in the file: `max_active_objects`, `realization_blocks_per_tick`, `activation_range_m`,
    `ticketed_chunks`, `durable_state_records`; type key `activation_range_m`.

- [ ] **Step 1: Write the failing tests.** `ActivationPolicyTest`: defaults give player 192, release 256, hull 320, hull
  release 384; an override of 400 gives 400/464/528/592; `ContentLimits.standard()` carries 32, 2,048, 192, 512, 65,536;
  each new cap rejects 0 and ceiling + 1 and accepts the ceiling; `ContentType` rejects an override of 0 and 513,
  accepts 1 and 512. `SpaceContentFilesTest.newLimits`: a file with every new key at its ceiling parses clean; each key at
  ceiling + 1 is a **warning** naming the key and falls back to its default (not clamped, not refused); a type with
  `"activation_range_m": 513` is dropped by name; one with `300` carries `OptionalLong.of(300)`.
- [ ] **Step 2: Run them to confirm they fail** (do not compile yet).
  Run: `./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.content.*'` Expected: compile failure, `ActivationPolicy` missing.
- [ ] **Step 3: Implement.** Records, `requireWithin` for the five caps, the parser keys through the existing `limit(...)` helper
  and `optInteger` for the type override, `ActivationPolicy`.
- [ ] **Step 4: Run** `./gradlew :voidcraft-model:test :voidcraft-domain:test classes testClasses checkFormat --console=plain`,
  then `./gradlew :test --tests 'dev.voidcraft.bootstrap.space.SpaceContentFilesTest'`. Expected: PASS.
- [ ] **Step 5: Mutation-check:** change `HULL_MARGIN_METRES` to 100 (fails the 320 case); make `limit()` clamp instead of default
  (fails the fallback test); drop the ceiling check on `durableStateRecords` (fails the ceiling test). Restore.
- [ ] **Step 6: Commit** `Issue #38 slice 2: the activation caps, a type's activation range, and the arithmetic of the ranges`.

---

### Task 2: Structures: the palette, three blueprints, and the new classes

**Files:**
- Create: `model/content/SpaceMaterial.java`, `LootStack.java`; `domain/content/structure/*` (see File Structure)
- Modify: `ContentClass` (`STATION`, `DERELICT`, `celestialKind()`), `CelestialKind` (`DERELICT`), `SkyAppearance`
  (`STATION_STEEL`, `DERELICT_RUST`; `defaultFor`), `ContentInterest.kindOf`, `SkyPalette`, `SpaceContentFiles.contentClass`
  and the default appearance of a type
- Test: `RockBlueprintTest`, `StationBlueprintTest`, `DerelictBlueprintTest`, `BlueprintsTest`, `LootTableTest` (domain),
  `ContentRecordsTest`, `SkyAppearanceTest`, `SkyPaletteTest`, `SpaceContentFilesTest`

**Interfaces:**
- Produces:
  - `enum SpaceMaterial { ROCK_STONE, ROCK_DEEP, ROCK_TUFF, ORE_IRON, ORE_COPPER, HULL_PLATE, HULL_RIB, HULL_PANEL,
    HULL_WINDOW, HULL_LIGHT, WALKWAY, GRATING, SLAG, LOOT_CHEST }`: abstract, the adapter maps each to a block (Task 7).
  - `record LootStack(String itemId, int count)` (`itemId` is `namespace:path`, count 1 to 64).
  - `record BlockBox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ)` with `contains`, `volume()` (long).
  - `interface StructureBlueprint { BlockBox bounds(); Optional<SpaceMaterial> materialAt(int dx, int dy, int dz);
    Optional<List<LootStack>> lootAt(int dx, int dy, int dz); }` in cell offsets from the object's centre block. `bounds()` lies
    inside `[-radius, radius]` on every axis.
  - `final class Blueprints { static StructureBlueprint of(ContentClass, CelestialKey key, long seed, long radiusMetres) }`.
  - `ContentClass.celestialKind()` (`ASTEROID` to `ASTEROID`, `STATION` to `STATION`, `DERELICT` to `DERELICT`).
  - Parser: `class` accepts `station` and `derelict`; a type with no `appearance` gets the default for its class's kind.
- **Design (the blueprint's whole contract):** every blueprint is a pure function of its four arguments, using integer
  arithmetic and `StrictMath` only, so it is identical on every JVM; it never reads the world.
  - *Rock:* a lumpy ellipsoid. Axis factors in `[0.75, 1]` and a three-octave value noise (lattice scale `max(3, r / 4)`)
    set a threshold `r * (0.78 + 0.22 * lump)`, so no cell is farther than `r`. Material by a second noise: mostly
    `ROCK_DEEP`, patches of `ROCK_TUFF`, a rim of `ROCK_STONE`; interior cells at least 3 cells below the surface are `ORE_IRON`
    with probability 1.4% and `ORE_COPPER` 0.8% by a per-cell hash.
  - *Station:* a hub (a hollow `HULL_PLATE` sphere of radius `max(5, r / 6)` with a lit interior), a ring in the horizontal
    plane (tube 7 wide and 7 tall, hollow 5 by 5 inside, centreline radius `0.78 r`, `WALKWAY` floor, `HULL_LIGHT` every 4th
    cell of the ceiling, `HULL_WINDOW` every 6th cell of the outer wall), 3 to 6 spokes by the seed (tubes 5 by 5 outside,
    3 by 3 inside) joining hub and ring, and a vertical mast of `HULL_RIB` through the hub ending in a docking ring.
  - *Derelict:* the station, damaged by the seed: an arc of the ring removed (25 to 60 degrees), one spoke removed, 3 to 5
    breach spheres (radius 2 to 5) carved out of the hull, 7% of remaining wall cells dropped, 20% of plates become `SLAG`,
    lights kept at 15%, windows gone, and `LOOT_CHEST` on the walkway of 1 to 3 surviving rooms.
- **Loot (a GAMEPLAY-VALUE ruling):** each chest holds 2 to 4 stacks drawn by the object's seed from: `voidcraft:component_parts`
  1 to 4, `voidcraft:console_parts` 1 to 2, `voidcraft:fire_suppressant` 1 to 3, `voidcraft:hull_plating` 4 to 16,
  `voidcraft:power_conduit` 4 to 16, `voidcraft:emergency_cable` 2 to 8, `minecraft:iron_ingot` 2 to 8. Repair salvage, no space-suit
  piece, so no progression is skipped.

- [ ] **Step 1: Write the failing tests.** For each blueprint: *determinism* (the same four arguments give cell for cell the same
  materials over the whole box, and a different seed or key gives a different set); *bounds* (every present cell is within
  `radius` of the centre and inside `bounds()`, for radii 6, 24, 40 and 128, where only `bounds()` and a sampled slice are
  walked for 128); *golden* (a pinned `(seed 12345, key voidcraft:t, radius 24)` rock has a fixed block count and a fixed
  per-material count, and a station and a derelict the same, so a change to the algorithm is a visible decision); *shape*
  (the rock has no cell in its outermost 0 to 1 layer that is ore; the station's hub interior is air and its ring tube is
  hollow, so at least one 5 by 5 cross-section of the ring has 24 wall cells and 25 empty; the derelict has fewer cells than the
  station of the same seed and radius, and at least one `LOOT_CHEST`, and every chest has `lootAt` non-empty); *loot* (every
  stack is from the table, counts in range, and two seeds can differ). `BlueprintsTest`: the dispatch by class. Model tests:
  `ContentClass.celestialKind`, `SkyAppearance.fromId("station_steel")`, `defaultFor(STATION)` is `STATION_STEEL`,
  `defaultFor(DERELICT)` is `DERELICT_RUST`, every appearance has a palette entry that is not 0 in both palettes
  (`SkyPaletteTest`). Parser: `class: "station"` and `"derelict"` parse; `"habitat"` drops the element.
- [ ] **Step 2: Run them to confirm they fail** (`./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.content.structure.*'`).
- [ ] **Step 3: Implement** the model constants, the blueprints (cell predicates, no allocation per absent cell) and `Blueprints.of`.
- [ ] **Step 4: Run** `./gradlew :voidcraft-model:test :voidcraft-domain:test :voidcraft-client:test classes testClasses checkFormat --console=plain`
  and `./gradlew :test --tests 'dev.voidcraft.client.space.*' --tests 'dev.voidcraft.bootstrap.space.SpaceContentFilesTest'`.
- [ ] **Step 5: Mutation-check:** make the rock threshold `r * 1.05` (bounds test fails); use `Math.sin` in place of `StrictMath` is
  not checkable, so instead change one seed mix constant (the golden fails); remove the `SLAG` rule (the derelict-differs test
  fails); remove the key from the mix (different-key test fails).
- [ ] **Step 6: Commit** `Issue #38 slice 2: station and derelict classes and the blueprints that build them`.

---

### Task 3: The budgeted air-only placer

**Files:**
- Create: `model/content/RealizationWorld.java`; `domain/content/BudgetedPlacer.java`, `PlacementJob.java`, `StructureAudit.java`
- Test: `BudgetedPlacerTest` (with a `FakeRealizationWorld` in the test sources), `StructureAuditTest`

**Interfaces:**
- Consumes: `StructureBlueprint`, `BlockBox`, `SpaceMaterial`, `LootStack` (Task 2).
- Produces:
  - `interface RealizationWorld { boolean isResident(int chunkX, int chunkZ); boolean placeIfAir(int x, int y, int z,
    SpaceMaterial material); void fillLoot(int x, int y, int z, List<LootStack> stacks); boolean isMaterial(int x, int y, int z,
    SpaceMaterial material); void keepResident(int chunkX, int chunkZ); }` (`placeIfAir` returns false and writes nothing when
    the cell is not air; nothing may load a chunk synchronously).
  - `record PlacementJob(CelestialKey key, int centreX, int centreY, int centreZ, StructureBlueprint blueprint,
    boolean fillLoot)`.
  - `BudgetedPlacer(int blocksPerTick)`: `enqueue(PlacementJob)` (a second job for a key already queued is ignored),
    `cancel(CelestialKey)`, `TickReport run(RealizationWorld world)`, `backlog()`, `maxPlacedInOneTick()`, `totalPlaced()`,
    `totalExamined()`. `record TickReport(int placed, int examined, List<CelestialKey> completed,
    Map<CelestialKey, JobStatus> statuses)`; `enum JobStatus { RUNNING, WAITING_BUDGET, BLOCKED_CHUNKS }`.
  - `StructureAudit.audit(StructureBlueprint, int cx, int cy, int cz, RealizationWorld, long maxCells)` returns
    `record Audit(long expected, long present, long missing, boolean refused)`; it refuses (reports `refused`) when the
    blueprint box has more than `maxCells` cells, and counts a cell present when `isMaterial` says so.
- **Rules (the contract the tests pin):** sections are the world's 16-cube sections (so each lies in one chunk), visited in a
  fixed order (x, then z, then y ascending, clipped to the slab); inside a section cells go y, then z, then x. A tick writes at
  most `blocksPerTick` blocks and examines at most `EXAMINE_FACTOR * blocksPerTick` cells; jobs run in enqueue order and a
  blocked or starved job never stops the next. Before examining any cell of a section the chunk is checked with `isResident`
  (once per chunk per tick); a non-resident section sets `BLOCKED_CHUNKS` and is retried next tick. A job completes when its
  cursor passes the last section. With `fillLoot` false a `LOOT_CHEST` cell is skipped entirely (no chest, no loot), because a
  player who touched the object owns its loot and a chest they broke must not come back.

- [ ] **Step 1: Write the failing tests.** `Bounds`: a 100,000-block job under a backlog of three jobs never writes more than 2,048
  in one tick and never examines more than 16,384, over 200 ticks, and `maxPlacedInOneTick` is exactly 2,048; with a budget of 7
  no tick writes 8. A non-resident chunk is never written to or examined (the fake records every call and fails a call into a
  non-resident chunk), the second job completes while the first is blocked, and the first resumes when the chunk becomes
  resident, ending with exactly its blueprint. `AirOnly`: a pre-existing block in the footprint is never overwritten and the job
  still completes; running a completed job again writes zero blocks; a mined-out cell of a finished object is refilled by a second run
  (the stated behaviour). `Order`: two runs on identical worlds produce identical write sequences. `Loot`: a chest placed gets its
  stacks; with `fillLoot` false no chest cell is written. `Slab`: cells above y 319 or below -64 are never touched.
  `StructureAudit`: an intact world audits `missing` 0, a world missing 10 cells says 10, a box over `maxCells` is refused.
- [ ] **Step 2: Run to confirm the failures** (`./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.content.BudgetedPlacerTest'`).
- [ ] **Step 3: Implement** the placer with a per-job cursor (section ordinal, cell ordinal) and a reusable section list.
- [ ] **Step 4: Run** `./gradlew :voidcraft-model:test :voidcraft-domain:test classes testClasses checkFormat --console=plain`.
- [ ] **Step 5: Mutation-check:** use `>` for the write budget (Bounds fails); skip the residency check (fake fails the call);
  overwrite a non-air cell (AirOnly fails); let a blocked job stop the loop (the second-job test fails).
- [ ] **Step 6: Commit** `Issue #38 slice 2: the budgeted air-only placer`.

---

### Task 4: Schema 2, the debounced writer, and the keeper that never overwrites

**Files:**
- Create: `model/content/ObjectState.java`, `persistence/space/DebouncedWriter.java`, `bootstrap/space/ObjectsPersistence.java`
- Modify: `SpaceObjectsSnapshot`, `SpaceObjectsCodec`
- Test: `SpaceObjectsPersistenceTest` (extend), `DebouncedWriterTest`, bootstrap `ObjectsPersistenceTest`

**Interfaces:**
- Produces:
  - `record ObjectState(CelestialKey key, boolean realized, boolean modified, long radiusMetres, long seed, int centreX,
    int centreY, int centreZ)` (radius 1 to 128; the key replicable).
  - `SpaceObjectsSnapshot(layoutSpanMetres, layoutMaxIndexMagnitude, spaceSeed, generation, List<ObjectState> states)`, the
    four-argument form kept (no states), `of(layout, seed, generation)` kept, `withStates(List<ObjectState>)`.
  - Codec `CURRENT_VERSION = 2`: schema 2 appends `int count` and per record the key's two ASCII strings (u16 length), a flags
    byte (bit 0 realized, bit 1 modified), `long radius`, `long seed`, three ints. Records are written **sorted by key** so a
    snapshot's bytes are a function of its content. The decoder reads 1 and 2, refuses 3 and up with
    `UnsupportedSpaceSchemaException`, rejects a count over `ContentLimits.CEILING_DURABLE_STATE_RECORDS`, duplicate keys,
    a radius out of range, and trailing bytes with `CorruptSpaceDataException`.
  - `DebouncedWriter(Consumer<SpaceObjectsSnapshot> sink, long quietMillis, long maxDelayMillis, Consumer<RuntimeException>
    onFailure)`: `submit(snapshot)` never blocks on the sink and replaces the pending one; one daemon thread writes the latest
    after `quietMillis` of quiet or `maxDelayMillis` after the first pending, whichever first; a failing sink calls `onFailure`
    and the snapshot stays pending for the next attempt (with the same delays); `flush()` writes the pending one on the caller's
    thread and returns; `close()` flushes then stops the thread. Defaults used by the runtime: 2,000 and 10,000 ms.
  - `ObjectsPersistence`: `static Loaded load(SpaceObjectsStore, SectorLayout)` returning `Loaded(usable, pin, states, reason)`;
    when `usable` is false (corrupt, newer, other lattice) nothing is ever written; `submit(snapshot)` is a no-op then.
- [ ] **Step 1: Write the failing tests.** Codec: a snapshot with 1,000 states round-trips; encoding is independent of the order the
  states were supplied in; a hand-built **schema 1** payload (the slice-1 bytes, built in the test with `SpaceCodec.frame(1, ...)`)
  decodes to the same pin with no states and is then written as schema 2 (the migration test); schema 3 is refused with the
  newer-build message; truncated, trailing-byte, duplicate-key and over-count payloads are `CorruptSpaceDataException`; the store
  leaves a corrupt file and a schema-3 file byte for byte unchanged after a failed `load`. `DebouncedWriter`: 50 submits inside
  the quiet window produce 1 write and it is the last snapshot; the write happens on a thread that is not the caller's; a sink that
  throws twice then succeeds ends with the last snapshot written and `onFailure` called twice; `flush()` writes a pending
  snapshot synchronously and a second `flush()` writes nothing; `close()` after a submit leaves the file at the last snapshot.
  `ObjectsPersistence`: a corrupt file, a schema-3 file and a file under another lattice are `usable` false, `submit` leaves their
  bytes exactly as they were (compare a SHA-256 before and after), `Loaded.reason` is non-empty; a missing file is usable with no
  pin so the runtime creates it; a schema-1 file loads usable with its pin.
- [ ] **Step 2: Run to confirm the failures** (`./gradlew :voidcraft-persistence:test --tests 'dev.voidcraft.persistence.space.*'`).
- [ ] **Step 3: Implement.** Keep the existing frame, the atomic temp-then-move save (and `fsync` of the temp file before the move,
  which the slice-1 store skipped).
- [ ] **Step 4: Run** `./gradlew :voidcraft-persistence:test classes testClasses checkFormat --console=plain` and
  `./gradlew :test --tests 'dev.voidcraft.bootstrap.space.ObjectsPersistenceTest'`.
- [ ] **Step 5: Mutation-check:** write records unsorted (byte-independence fails); decode accepts version 3 (newer test fails);
  `ObjectsPersistence.submit` writes when unusable (the SHA test fails); the writer writes on every submit (coalescing fails);
  the writer drops a failed snapshot (retry test fails).
- [ ] **Step 6: Commit** `Issue #38 slice 2: space-objects.dat schema 2, a debounced writer, and a keeper that never overwrites`.

---

### Task 5: Activation

**Files:**
- Create: `model/content/ActivationState.java`, `ActivationCause.java`; `domain/content/ObjectStateTable.java`, `ObjectIndex.java`,
  `RealizationView.java`, `ActivationManager.java`, `ActivationSnapshot.java`
- Modify: `ContentInterest` (implements `ObjectIndex`: `List<SpaceObject> near(WorldPoint at, long radiusMetres)` through the
  counted cache, curated included, disabled types excluded)
- Test: `ObjectStateTableTest`, `ActivationManagerTest` (nested: `States`, `Cap`, `Hull`, `TwoObservers`, `StateCap`, `Resume`,
  `RecordedGeometry`, `Touch`, `Tickets`, `Verify`, `Events`), `ContentInterestTest.near`

**Interfaces:**
- Consumes: Tasks 1 to 4.
- Produces:
  - `enum ActivationState { DISTANT, ACTIVATING, ACTIVE, RELEASING, DEFERRED }` (a tracked entry is never `DISTANT`; it is the
    state of everything else and what an evicted or released object returns to).
  - `enum ActivationCause { PLAYER_RANGE, HULL_RANGE, GRACE, HYSTERESIS, CAP_DEFERRED, CAP_EVICTED, BUDGET_BACKLOG,
    CHUNKS_NOT_RESIDENT, STATE_CAP, RESTORED_FROM_SAVE }`. What emits each: `PLAYER_RANGE`/`HULL_RANGE` a trigger holding an
    object; `HYSTERESIS` a held object between its range and its release range; `GRACE` an object beyond release range in its 200
    ticks; `CAP_DEFERRED` a demand that could not be admitted at the active or ticket cap; `CAP_EVICTED` the release of an unprotected
    object to make room; `BUDGET_BACKLOG` a job the placer has not reached this tick; `CHUNKS_NOT_RESIDENT` a job blocked on
    residency; `STATE_CAP` a demand for an object with no record at the record cap; `RESTORED_FROM_SAVE` an object activated from a
    saved realized record (the verification pass, or none for a modified one).
  - `ObjectStateTable(int capacity)`: `restore(List<ObjectState>)` (keeps every record, even past the capacity and even one of a
    generation this build lacks), `get(key)`, `canCreate()`, `begin(SpaceObject)` (an unrealized record with the object's geometry),
    `complete(key)`, `touch(key)` (returns whether it changed), `effective(SpaceObject planned)` (the record's centre, radius and
    seed when a record exists), `snapshot()` (immutable, sorted), `version()` (grows on every change), `size()`, `realized()`,
    `unappliedGenerations()` (records whose key's generation is not supported, reported never applied).
  - `interface ObjectIndex { List<SpaceObject> near(WorldPoint at, long radiusMetres); }`.
  - `interface RealizationView { SpaceObject effective(SpaceObject planned); boolean simulated(CelestialKey key); long version(); }`
    implemented by the manager; `ContentInterest` consumes it in Task 6.
  - `ActivationManager(ObjectIndex index, ObjectStateTable table, ContentLimits limits)` with `install(ContentLimits)` (a reload
    changes caps live), `update(long tick, List<WorldPoint> players, List<WorldPoint> hulls)` (one activation pass),
    `advance(long tick, RealizationWorld world)` (every tick: renew tickets by phase, run the placer, complete jobs),
    `touch(int x, int y, int z, long tick)`, `snapshot()` returning `ActivationSnapshot` (entries with key, state, cause, since,
    chunks, job progress; counters per cause; placer maximum; tickets held; recent events), `drainEvents()`.
    `ActivationEvent(long tick, CelestialKey key, ActivationState from, ActivationState to, ActivationCause cause, String detail)`.
- **The algorithm (the contract the tests pin).** An observer is "in range" of an object when its distance to the object's centre
  minus its radius is at most the range (the player range for a player, the hull range for a hull anchor) and "holding" when at
  most the release range. Each pass: (1) for every tracked entry and every candidate from `index.near` around every observer
  (radius = largest hull release range + 128): compute the strongest cause, a player before a hull; (2) a held entry in range
  stays or returns to `ACTIVE` (cause the trigger, its unprotected clock cleared); holding but not in range stays `ACTIVE` with
  cause `HYSTERESIS` and its clock set once; neither goes `RELEASING` with cause `GRACE` for 200 ticks, and a `RELEASING` entry that
  becomes holding again returns to `ACTIVE`; when the grace ends the entry is dropped, its job cancelled and its tickets no longer
  renewed (they lapse in 60 ticks); (3) the demands, objects in range and not held, sorted by distance to the nearest observer and
  then key: no record and `!table.canCreate()` is `DEFERRED` with `STATE_CAP`; otherwise admit when held entries are under
  `maxActiveObjects` and the tickets (the sum of footprint chunks) stay within `ticketedChunks`; otherwise plan eviction of
  unprotected held entries, longest unprotected first then key, and only if evicting all of them makes room, commit it (each
  `CAP_EVICTED`), else `DEFERRED` with `CAP_DEFERRED`; a `DEFERRED` entry out of range is dropped. A deferral is one event when
  the entry enters `DEFERRED` or its cause changes, never one a pass. Admission: a record that is realized and modified goes
  straight to `ACTIVE` (cause `RESTORED_FROM_SAVE` in the event); realized and unmodified, the first activation this run enqueues a
  verification job (fills loot) and the entry is `ACTIVATING` with cause `RESTORED_FROM_SAVE`; an unrealized record (interrupted)
  enqueues a job from the record's geometry with `fillLoot = !modified`; no record creates one from the planned geometry first
  (an event), then enqueues. Footprint chunks come from the effective geometry (centre block, radius). `advance` marks a
  completed job: `table.complete(key)` for a first realization, entry `ACTIVE`, an event. An `ACTIVATING` entry's cause reads
  `CHUNKS_NOT_RESIDENT` or `BUDGET_BACKLOG` from the placer's status, else the trigger.
- [ ] **Step 1: Write the failing tests.** Each Review Focus line 1, 3, 4, 6, 8, 9, 12, 13 has a named test; also: *States* a player
  approaching goes `ACTIVATING` then `ACTIVE`, retreating to 230 m (inside release) shows `HYSTERESIS`, to 300 m shows `GRACE` and the
  entry is gone after exactly 200 ticks from the pass that first saw it out of range (and not 199); coming back at tick 150 returns it to
  `ACTIVE` without a second realization. *Cap* (cap 2, objects A B C D): a protected A and B stay and C is `DEFERRED(CAP_DEFERRED)` once
  across 100 passes (one event); when the player leaves B for 300 m and stays, C is admitted after B's eviction is not needed (B is
  in grace, evictable) and `CAP_EVICTED` is recorded for B with the demand's key in the detail; with A and B both unprotected and C, D
  demanding, the one unprotected the longest is evicted first, a tie by key, and nearest demand first; evicting would not make room
  (ticket cap smaller than one footprint) means nothing is evicted. *Hull*: hull in range alone holds with `HULL_RANGE`; a player and
  a hull give `PLAYER_RANGE`; after the player leaves the cause is `HULL_RANGE` and the state never leaves `ACTIVE`; a hull at 330 m is
  not in range but at 380 m is holding. *TwoObservers*: two players on one object give one entry, one job, and over 100 ticks the
  object's `keepResident` set is called `ceil(100 / 20)` times. *StateCap* (capacity 3 records, all used): a fourth object is
  `DEFERRED(STATE_CAP)` with one event and the three recorded objects still activate. *Resume*: an interrupted record (not
  realized) with an edited type radius range resumes with the recorded radius, seed and centre, a player-placed block in the footprint
  survives, the job fills loot only when not modified. *Touch*: a block inside the footprint plus one marks `modified`, a block two
  outside does not, a second touch is no change, `table.version()` moves exactly once, and the flag is in `snapshot()`. *Verify*: a
  restored unmodified realized object enqueues a verification job once per run and writes zero blocks on an intact world, and
  rebuilds missing cells on a world that lost them; a modified one enqueues nothing. *Tickets*: held chunk counts sum over entries,
  a released entry stops renewing at once, and no chunk of an unheld entry is ever passed to `keepResident` after its grace.
  *Identity*: the same key and the same realized radius after approach, retreat, a table `restore` of the snapshot, and approach.
- [ ] **Step 2: Run to confirm the failures** (`./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.content.*'`).
- [ ] **Step 3: Implement** the table, the manager and `ContentInterest.near`.
- [ ] **Step 4: Run** `./gradlew :voidcraft-model:test :voidcraft-domain:test classes testClasses checkFormat --console=plain`.
- [ ] **Step 5: Mutation-check** (each must fail a named test, then restore): evict a protected entry; sort demands by key only;
  start the grace clock from the wrong tick; renew every tick; skip the `canCreate` test; use the planned radius when a record exists;
  let `touch` mark outside the margin; enqueue verification for a modified object; let the hull cause win over the player.
- [ ] **Step 6: Commit** `Issue #38 slice 2: activation with protection, a cap, eviction, grace and chunk tickets`.

---

### Task 6: `SIMULATED`, wire version 3, and the service that composes it

**Files:**
- Modify: `SpaceLod` (`SIMULATED`), `SkyProjectionCodec` (`VERSION = 3`), `SkyScene`, `ContentInterest` (`attach(RealizationView)`,
  effective geometry, `SIMULATED`, `coalescingRevision()`), `SpaceSkyService`, `ContentInspector`
- Test: `SkyProjectionCodecTest`, `SkySceneTest`, `ContentInterestTest`, `SpaceSkyServiceContentTest`, `SpaceContentIntegrationTest`,
  `SpaceChannelsAreClientboundOnlyTest` (unchanged, must stay green)

**Interfaces:**
- Produces:
  - `SpaceLod.SIMULATED` (ordinal 3). An observer is told `SIMULATED` for an object only when `view.simulated(key)` (realized and held)
    **and** the observer is within the object's player range of its edge; otherwise the ordinary level. The glyph direction and size use
    `view.effective(object)`.
  - `SkyProjectionCodec.VERSION = 3`, reading only 3 (a 2 is refused as an unsupported version).
  - `SkyScene.build` draws nothing for a `SIMULATED` entry and counts it in no draw total.
  - `SpaceSkyService`: `applyContent(contents, pin, List<ObjectState> states, tick)`; `contentTick(TickStamp, RealizationWorld)` every
    tick (the pass every `PASS_INTERVAL_TICKS`); `touchBlock(int x, int y, int z, TickStamp)`; `stateSnapshot()` and `stateVersion()`;
    `activity()`; `audit(CelestialKey, RealizationWorld)`; observer and hull positions are kept from `observe` and `trackShip` and removed
    by `leave`, `depart` and `retainShips`; `reloadContent` re-installs the manager's limits.
- **Ruling (wire 2 to 3), recorded in the ledger and the ADR:** `SpaceLod.SIMULATED`, `CelestialKind.DERELICT` and two appearances
  are new ordinals. A version 2 decoder refuses an unknown ordinal, which would drop a whole sky mid-session with a misleading message
  only when an object is realized nearby. A version bump makes every mismatch an explicit, once-logged "unsupported sky version".
  Cost: a slice-1 build (or a server on it) and a slice-2 build draw only their own stars for each other from the first packet. Slice 1 has
  not shipped in a release (its PR was open when this was written), so no deployed pair is stranded.
- [ ] **Step 1: Write the failing tests.** Codec: a v3 sky with `SIMULATED`, `DERELICT` and the new appearances round-trips; a v2 payload
  is refused; every `SpaceLod` and `CelestialKind` ordinal decodes. Scene: a `SIMULATED` entry adds no draw and `bodyCount` ignores it, a
  neighbouring `NEAR_FIELD` entry still draws. Interest: an object that is realized and held reads `SIMULATED` at 100 m and `NEAR_FIELD`
  at 400 m for the same observer; an object that is held but whose record is unrealized never reads `SIMULATED`; an object in the
  catalog that is realized but no longer held (a retreat) never does; with a record whose radius differs from the planned one the entry's
  angular radius is the recorded one's; `coalescingRevision` moves when `simulated` changes. Service (the hostile, whole-chain
  tests): two observers, one near, one far, only the near one is sent `SIMULATED`; approach, retreat past the grace, return: the key is
  the same throughout and the sky tells `SIMULATED`, then the glyph, then `SIMULATED` again with exactly one realization (the fake world's
  total writes equal the blueprint's cell count); a reload with a tiny `max_active_objects` evicts an unprotected object and defers a new
  one; `SpaceContentIntegrationTest` runs the Cradle default pack with a fake world to completion of an object and asserts the wire
  never carries `SIMULATED` before that.
- [ ] **Step 2: Run to confirm the failures.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./gradlew :voidcraft-contract:test :voidcraft-domain:test :voidcraft-replication:test :voidcraft-client:test
  classes testClasses checkFormat --console=plain`, then `./gradlew :test --tests 'dev.voidcraft.adapter.fabric.client.space.*'`.
- [ ] **Step 5: Mutation-check:** make `SIMULATED` ignore the range; assign it before `table.complete`; leave `VERSION` at 2 (the codec test
  fails); draw `SIMULATED` entries in `SkyScene`; drop the `coalescingRevision` term (the resend test fails).
- [ ] **Step 6: Commit** `Issue #38 slice 2: SIMULATED, sky wire version 3, and the service that composes activation`.

---

### Task 7: The Fabric adapter, the runtime, and the dev commands

**Files:**
- Create: `adapter-fabric/.../space/SpaceRealizationWorld.java`, `SpaceMaterials.java`, `SpaceFootprintWatch.java`
- Modify: `SpaceRuntime`, `SpaceDevCommands`, `SpaceDiagnostics`, `VoidcraftBootstrap` (the diagnostics anonymous class and
  the shutdown flush), `voidcraft.space.mixins.json` is **not** touched (no mixin)
- Test: `SpaceMaterialsTest` (adapter-fabric tests run in the root `:test`; the mapping is total and every id is `namespace:path`),
  `SpaceActivityReportTest` (bootstrap, the report lines), the live proof in Task 9

**Interfaces:**
- `SpaceRealizationWorld(ServerLevel)` implements `RealizationWorld`: `isResident` is `getChunkSource().getChunkNow(x, z) != null`;
  `placeIfAir` checks residency again, checks `isAir` on the chunk and writes with `Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE`,
  no neighbour updates; `fillLoot` fills the chest's container from `BuiltInRegistries.ITEM.getOptional` and ignores (with one warning
  per id) an item that is not registered; `keepResident` is `addRegionTicket(TICKET, pos, 0, pos)` on a timed ticket type
  `voidcraft_space_content` of lifespan `TICKET_LIFESPAN_TICKS` with the VS adapter's comparator, **never `TicketType.FORCED`**; nothing
  is persisted. `SpaceMaterials.blockFor(SpaceMaterial)` is a total switch (rock to `stone`, `deepslate`, `tuff`,
  `deepslate_iron_ore`, `deepslate_copper_ore`; hull to `voidcraft:hull_plate`, `structural_rib`, `wall_panel`, `viewport_panel`,
  `light_strip`, `catwalk`, `grate`, `slag`; `minecraft:chest`).
- `SpaceFootprintWatch.register(Consumer<BlockPos>)`: `PlayerBlockBreakEvents.AFTER` and `UseBlockCallback` (the clicked position and the
  one a placement would use), only for `voidcraft:space`; calls `SpaceRuntime.onBlockTouched`, which asks `service.touchBlock`.
- `SpaceRuntime`: loads states through `ObjectsPersistence`, passes them to `applyContent`, calls `contentTick` every tick inside its own
  guard (a failure is logged once and does not stop the sky), logs each deferral and eviction event once at `WARN`/`INFO`, checks
  `stateVersion()` every 20 ticks and submits a snapshot to a `DebouncedWriter` (2,000 ms quiet, 10,000 ms maximum), and flushes
  synchronously on shutdown (`saveIfChanged` is the existing hook). When `ObjectsPersistence` is unusable it logs once that realized state
  is memory-only this run.
- Dev commands (same flag and permission as the suite): `space activity` prints one summary line (active, deferred, tickets held against
  the cap, placer backlog, maximum placed in one tick against the budget, total placed, records and the cap, unapplied generations),
  one line per cause counter, one line per entry (`key state cause since chunks job`), and the last 20 events; `space objects verify <key>`
  prints `expected`, `present`, `missing` for the key's blueprint against the world, or says why not (unknown key, not realized, box too
  large).
- [ ] **Step 1: Write the failing tests.** `SpaceMaterialsTest`: every `SpaceMaterial` maps to a distinct registry id (the test reads the
  ids from a plain table so it needs no game); `SpaceActivityReportTest` pins the line formats the smoke script parses (a sample snapshot in,
  exact lines out, including a deferral with its cause and an eviction with the demand's key).
- [ ] **Step 2: Run to confirm the failures.**
- [ ] **Step 3: Implement** the adapter, the runtime wiring, the commands and the diagnostics interface.
- [ ] **Step 4: Run** `./gradlew :test --tests 'dev.voidcraft.bootstrap.space.*' --tests 'dev.voidcraft.adapter.fabric.space.*'
  classes testClasses checkFormat --console=plain`, `./gradlew checkArchitectureSources`, and `scripts/dedicated-server-smoke.sh`.
- [ ] **Step 5: Commit** `Issue #38 slice 2: the Fabric world adapter, runtime wiring and the activity and verify commands`.

---

### Task 8: The default pack, the docs and the ADR

**Files:** `default-pack.json`, `docs/space-content.md`, `docs/dev-commands.md`, `AGENTS.md`, ADR-0109, `scripts/space-content-smoke.sh`
(its pack-count assertion), `verification/issue-38-space-content/README.md`.

- The pack gains types `voidcraft:waystation` (class station, radius 28 to 44, range 8,000, appearance `station_steel`) and
  `voidcraft:wreck` (class derelict, radius 14 to 26, range 6,000, `derelict_rust`); one distribution `voidcraft:cradle_wrecks` (density
  20, 2 slots, salt 31, about 2 to 3 per world); curated `voidcraft:cradle_station` at `[150700, 140, 150]` radius 40 and
  `voidcraft:cradle_wreck` at `[149600, 150, 250]` radius 22. These are examples of the five classes, not a claim about the game's
  eventual density. **A nearer test field is not added:** the Cradle is reached by dev teleport as in slice 1, and a player could not
  reach any default object on foot in any case.
- ADR-0109: mark D6, D7, D8 built in slice 2, record every Ruling and honest gap (wire 3, the centre block in the record, the hull range
  rule, per-observer `SIMULATED`, the tickets, the verification pass, the modified scope, the refill of a mined cell of an unfinished object,
  overlapping objects, view distance), the limits table gains its five keys, and the Verification list gains this slice's suites.
  The Status line stays `Proposed` (slices 3 and 4 remain).
- [ ] **Step 1:** edit the pack, then run `./gradlew :test --tests 'dev.voidcraft.bootstrap.space.*'` (the pack-shape test counts types,
  regions, distributions and curated: update it to 3, 9, 10 and 3 and make it fail before the pack is edited).
- [ ] **Step 2:** write the docs from the code as it is (every number in them is checked against the constants in Step 3).
- [ ] **Step 3:** a throwaway grep for each documented number in the docs against the source constants; fix any mismatch.
- [ ] **Step 4: Run** `./gradlew checkFormat --console=plain`. **Commit** `Issue #38 slice 2: default station and derelict, the guide, the dev-command rows and ADR-0109`.

---

### Task 9: The live proof

**Files:** `scripts/space-realization-smoke.sh`, `verification/issue-38-space-content/SpaceRealizationWitness.java.txt`,
`verification/issue-38-space-content/pr2/*`.

The script is modelled on `scripts/space-content-smoke.sh` (server on a fresh flat world, an Xvfb client on **`:98`**, the witness
copied into the client source and restored on exit, a Python oracle printing `PASS`/`FAIL` per assertion and exiting non-zero on any
failure). Scene: the client is a spectator (space is weightless; nothing falls), teleported with `execute in voidcraft:space run tp`.

Boots and what each decides:
1. **Boot one, the client present.** Approach `voidcraft:cradle_station`: it reaches `ACTIVE` with cause `PLAYER_RANGE`; `space objects verify`
   says `missing=0` and `expected` equals the blueprint's count; the client's sky tells the key `SIMULATED` and the scene builder draws
   no glyph for it (the witness logs `SkyScene.build`'s body count against the non-`SIMULATED` entries); a screenshot of the real blocks.
   Do the same for a rock. Retreat 2 km: `RELEASING`/`GRACE`, then gone after the grace, `keepResident` no longer renewing, and
   `execute if loaded` on a chunk of the object that no player is near turns false within the lifespan plus unload time; the client's sky
   tells the glyph again. Across the whole boot `space activity` shows the placer's maximum placed in one tick at most 2,048 and above 0.
   Then an operator file with `max_active_objects: 1` and a `content reload`, and a place between two objects: the nearer protected one is
   `ACTIVE`, the other `DEFERRED(CAP_DEFERRED)`; moving until the first is held only by hysteresis while the second is in range evicts the
   first with `CAP_EVICTED` and admits the second.
2. **Boot two, same world, no client.** The realized objects are still realized (`verify missing=0`), `space activity` shows no duplicate
   entry or realization, `space-objects.dat` is byte-identical to its state before the stop (only if nothing changed), and the
   modified/realized counts are what boot one reported.
3. **Boot three, a corrupt `space-objects.dat`** (garbage bytes, copied aside first): the file is byte-identical afterwards,
   `procedural=OFF`, the curated objects are still projected, and the log says why. A schema-3 file does the same.
4. **A block placed by a real client** in a realized object's footprint (creative, the witness's `place` verb) sets `modified` (read
   from `space activity`), and survives boot two.
- [ ] **Step 1:** write the witness and the script, run it, read every screenshot, and describe what a player sees in the evidence
  README. If the scene is not convincing (a black silhouette, no light, a hub too small to read) change the blueprint or the lighting
  and re-run; do not edit the oracle to match.
- [ ] **Step 2:** `SPACE_REALIZATION_EVIDENCE=1 scripts/space-realization-smoke.sh` until every assertion passes, commit the evidence.

---

### Task 10: Self-review, the whole build, and the report

- [ ] Re-read the whole diff adversarially against the Review Focus list; list every mutation checked.
- [ ] `./gradlew build --console=plain` green after the last code change; record the test count.
- [ ] `git status` clean; the ledger holds every `Ruling:`; write the final report in the protocol's format.

---

## Addendum: what the independent review changed

An independent review of the finished slice found five Important and twelve Minor defects, all fixed in later commits
(see ADR-0109, "Slice 2 as built"). Where this plan above differs from the code, the code and the ADR win: the palette has
no `HULL_PANEL` or `GRATING` (nothing placed them); a touched object is checked for chunks a crash lost instead of being
"taken as it stands"; the placer serves jobs by priority, skips cells a player or hull occupies, and an object that cannot
be built is refused with `ADMISSION_REFUSED` instead of stopping activation; the state snapshot is a linear copy; ore is
buried at least four blocks from open space; `PlacementJob` has a `Mode` and not a `fillLoot` flag; and
`ObjectsPin` says whether the state is durable.


Two further review rounds changed the occupancy wait and the failure paths further: the placer remembers the cells it
passed over (a bit each, by section) and waits for those cells and not their bounding box, re-sweeping only the sections
that hold them; the keep-out is built once a tick from every player in the dimension and handed to `advance()`; a ticket
renewal that throws stops nothing and is reported once until it works; a failed job's exception travels to the log with its
stack; and a parked hull's 129-block cube is documented as able to hold an object with cells left to write.
