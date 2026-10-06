# Space Content Framework, Slice 1 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development
> (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use
> checkbox (`- [ ]`) syntax for tracking.

**Goal:** A world's `voidcraft:space` dimension shows a starfield, Sol and its planets by level of
detail, asteroid regions as dust, and individual asteroids as the observer nears them, all from
validated data placed deterministically under a pinned generation.

**Architecture:** Content is a built-in JSON pack plus an operator file, parsed strictly in
`voidcraft-bootstrap` and validated by pure domain code into an immutable `ContentCatalog`. A
deterministic planner turns `(space seed, generation, distribution, cell)` into objects, and a
hierarchical interest layer merges them with the celestial registry's bodies into the existing sky
projection (wire v2, one appearance byte added). A pure `SkyScene` in `voidcraft-client` turns a
projection into draw primitives, and a thin Fabric adapter registered through
`DimensionRenderingRegistry.registerSkyRenderer` emits them.

**Tech Stack:** Java 17 (JDK 17 only), Gradle 8.12 with Fabric Loom 1.10.5, JUnit 5, Gson (platform
modules only), Fabric API 0.92.6 (`fabric-rendering-v1` 3.0.9), Minecraft 1.20.1.

**Spec:** [`docs/decisions/0108-space-content-framework.md`](../../decisions/0108-space-content-framework.md),
decisions D1 to D5, D8 (schema 1), D11 (renderer), D12 and D13. Read it first.

## Global Constraints

- **JDK 17 only.** Run every Gradle command as
  `export JAVA_HOME=/home/kihi2024/.local/jdks PATH=/home/kihi2024/.local/jdks/bin:$PATH` first. The shell
  default is JDK 21, which fails `:remapJar` with a misleading lwjgl conflict.
- **No new dependency, and never pass `--write-locks`, `--refresh-dependencies` or
  `--write-verification-metadata`.** The lockfiles are strict and `verifySelectedPins` guards them.
- **Module edges (ADR-0002):** `model` uses nothing; `contract` uses `model`; `domain` uses `model`;
  `application` uses `model`, `contract`, `domain`; `persistence` and `replication` use `model`,
  `contract`, `domain`; `adapter-fabric` uses `model`, `contract`, `application` (**not** `domain`);
  `adapter-fabric-client` uses `model`, `contract`, `client`, `adapter-vs-client`, `adapter-fabric`;
  `client` uses `model`, `contract`, `adapter-vs-client`; `bootstrap` uses everything.
- **Inward modules** (`model`, `contract`, `domain`, `application`, `persistence`, `replication`,
  `diagnostics`, `adapter-fake`) name only `java.*`, `javax.*`, `org.junit` and their allowed modules.
  **No Gson, no slf4j, no `net.minecraft` there.** They compile with `-Werror -Xlint:all`, so every
  exception needs `serialVersionUID`.
- **`bootstrap` may not import `net.minecraft.network`. `net.minecraft.server` is forbidden in
  `client`, `adapter-fabric-client`, `adapter-vs-client`.**
- **Enums that are written by ordinal are append-only.** `CelestialKind` and `SpaceFaultCode` gain
  constants at the end only.
- **Format (`checkFormat`):** `.java` and `.gradle` lines at most 120 columns; no tabs; UTF-8, LF, no
  trailing whitespace, a final newline on every text file under `modules`, `scripts`, `docs`, `.github`.
- **Keys:** ASCII, at most 64 characters per part. A distribution path is at most 24 characters.
- **Tests are JUnit 5** with `@Nested` and `@DisplayName`, as `SpaceSkyServiceTest` is.
- **No client-to-server channel is added.** The server decides everything; the client sends nothing.
- **Provisional budgets** (ADR-0108 D12): defaults 100,000 addressable, 64 projected per observer,
  4,096 cells per query, 8,192 cached cells. The network limits are hard: 8 KiB/s mean, 16 KiB per tick.
  **The 32 m movement resend, the 10-tick minimum gap and the 2-second (40-tick) refresh are provisional
  implementation and test values.** Slice 4 measures them against that network budget before they become
  accepted defaults. Do not describe them as settled anywhere in code comments or docs.
- **Scope:** slice 1 only. Do not build activation, realization, chunk tickets, stations, derelicts,
  anomalies, vessels, discovery or `SpaceLod.SIMULATED`. A class, field or code path that nothing in slice 1
  produces or reads is a placeholder and AGENTS.md forbids it.
- **Branch and PR:** work on `issue-38-space-environment`; the PR targets `main`; **one Opus 5.5
  reviewer reviews the diff and its findings are fixed and re-verified before anything is pushed.**
- **Do not link new issue numbers in `VISION.md` or `docs/GITHUB_PROJECT_PLAN.md`.** CI requires exactly
  69 unique `issues/NNN` links across the two.

## Review Focus

Failure modes the spec implies that no happy-path test exercises, most likely first. Each has a test in
the task named.

1. **A density or tuning change renames or moves a surviving object.** Raising density must only add
   objects and lowering it only remove them, with every survivor's key, position, radius and seed
   unchanged. (Task 3, `densityChangeOnlyAddsOrRemoves`.)
2. **A hostile or malformed operator file.** Oversize, not JSON, an unknown key, a duplicate key, `NaN`,
   a fractional where an integer is required, nesting deeper than 16: the file is refused whole, the
   previous content stays, and the server stays up. (Task 8, `SpaceContentFilesTest.Refusals`.)
3. **An observer at a degenerate position.** Exactly on an object, exactly on a region's rim, outside
   the envelope, or at a sector boundary must produce no exception and no `NaN` direction. (Task 4,
   `ContentInterestTest.Degenerate`.)
4. **Upgrading an existing world.** A saved `space.dat` at schema 2 with Sol, Earth and a transition in
   flight, plus no `space-objects.dat`, must boot without duplicating Sol or losing a saved-only body or
   the transition. (Task 7, `SpaceSkyServiceContentTest.Upgrade`.)
5. **The wire at its worst case.** Sixty-four entries at the longest keys must fit the 16 KiB packet
   ceiling, and a version 1 payload must be refused rather than misread. (Task 5, `SkyProjectionCodecTest`.)

## File Structure

Create (`M` = `modules`):

| Path | Responsibility |
|---|---|
| `M/voidcraft-model/.../model/celestial/SkyAppearance.java` | Append-only look ids the client maps to palettes |
| `M/voidcraft-model/.../model/content/ContentClass.java` | Append-only class of a content object (`ASTEROID`) |
| `.../content/ObjectGeneration.java`, `ContentRandom.java`, `SlabBand.java` | Generation ids, the G1 hash, slab constants |
| `.../content/ContentType.java`, `DiscRegion.java`, `Distribution.java`, `CuratedObject.java` | Validated data records |
| `.../content/SpaceObject.java`, `ContentLimits.java`, `ContentTuning.java`, `ContentContents.java` | Planned instance, caps, tunables, the aggregate a pack parses to |
| `M/voidcraft-domain/.../domain/content/ContentCatalog.java` | Admission, quarantine, indexes, fingerprint |
| `.../content/ObjectPlanner.java`, `PlannedCells.java` | Deterministic per-cell planning and its bounded cache |
| `.../content/ContentInterest.java`, `AppearanceTable.java`, `RegistryMerge.java` | Per-observer content projection, the look table, pack-over-saved merge |
| `M/voidcraft-persistence/.../space/SpaceObjectsSnapshot.java`, `SpaceObjectsCodec.java`, `SpaceObjectsStore.java`, `FileSpaceObjectsStore.java` | `space-objects.dat` schema 1 |
| `M/voidcraft-bootstrap/.../bootstrap/space/SpaceContentFiles.java` | Strict streaming JSON parser, merge, default pack loader |
| `M/voidcraft-bootstrap/src/main/resources/data/voidcraft/space/default-pack.json` | The default content |
| `M/voidcraft-client/.../client/space/SkyScene.java`, `SkyDraw.java`, `Starfield.java`, `SkyPalette.java`, `SkySettings.java` | Pure sky logic |
| `M/voidcraft-adapter-fabric-client/.../client/space/SpaceSkyRenderer.java` | Fabric sky emission |
| `docs/space-content.md`, `verification/issue-38-space-content/` , `scripts/space-content-smoke.sh` | Operator doc, evidence harness |

Modify: `CelestialKind`, `CelestialProjection`, `SpaceFaultCode`, `CelestialRegistry` (add `reload`),
`SpaceInterestManager`, `SkyProjector`, `SpaceSkyService`, `SkyProjectionCodec`, `SpaceCodec` (widen
`frame` and the framed decoder to package-private only if needed), `SpaceRuntime`, `SpaceDevCommands`,
`VoidcraftBootstrap`, `VoidcraftClientBootstrap`, `docs/dev-commands.md`, `AGENTS.md`,
`scripts/dedicated-server-smoke.sh`, the ADR-0025 status note.

Commands used throughout (after exporting `JAVA_HOME`): inward module test
`./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.content.ContentRandomTest'`; platform module
test `./gradlew test --tests 'dev.voidcraft.bootstrap.space.SpaceContentFilesTest'`.

---

### Task 1: Model types, the G1 hash, and the pinned algorithm

**Files:**
- Create: the `model/content/*` and `model/celestial/SkyAppearance.java` files listed above
- Modify: `model/celestial/CelestialKind.java`, `model/celestial/CelestialProjection.java`,
  `model/space/SpaceFaultCode.java`
- Test: `M/voidcraft-model/src/test/java/dev/voidcraft/model/content/ContentRandomTest.java`,
  `ContentTypeTest.java`, `DistributionTest.java`, and `model/celestial/SkyAppearanceTest.java`

**Interfaces:**
- Produces (exact):
  - `enum CelestialKind { STAR, PLANET, MOON, FIELD, STATION, WAYPOINT, ASTEROID }`
  - `enum SkyAppearance { DEFAULT("default"), STAR_YELLOW("star_yellow"), ROCKY_GREY("rocky_grey"),
    ROCKY_RED("rocky_red"), CLOUDY_PALE("cloudy_pale"), OCEAN_BLUE("ocean_blue"), GAS_TAN("gas_tan"),
    ICE_PALE("ice_pale"), ROCK_DARK("rock_dark"), DUST_GREY("dust_grey") }` with `String id()`,
    `static Optional<SkyAppearance> fromId(String)` and `static SkyAppearance defaultFor(CelestialKind)`
    (`STAR` to `STAR_YELLOW`, `PLANET` and `MOON` to `ROCKY_GREY`, `FIELD` to `DUST_GREY`, `ASTEROID` to
    `ROCK_DARK`, otherwise `DEFAULT`).
  - `record CelestialProjection(CelestialKey key, CelestialKind kind, WorldVector direction,
    double angularRadiusRadians, SpaceLod lod, SkyAppearance appearance)` plus the old five-argument
    constructor delegating with `SkyAppearance.DEFAULT`; `appearance` must be non-null.
  - `enum ContentClass { ASTEROID }` with `boolean blockForm()` (true).
  - `final class ObjectGeneration { static final int G1 = 1; static final int LATEST = G1;
    static boolean isSupported(int generation) }`.
  - `final class SlabBand { static final int MIN_Y = -64; static final int HEIGHT = 384;
    static final int MAX_Y_EXCLUSIVE = 320; static final int CENTRE_Y = 128;
    static final int EDGE_MARGIN_METRES = 4; }`
  - `record ContentType(CelestialKey key, ContentClass contentClass, long minRadiusMetres,
    long maxRadiusMetres, SkyAppearance appearance, long individualRangeMetres)`; constants
    `MAX_RADIUS_METRES = 128`, `MIN_INDIVIDUAL_RANGE_METRES = 64`, `MAX_INDIVIDUAL_RANGE_METRES = 20_000`;
    the constructor throws `IllegalArgumentException` unless `1 <= min <= max <= 128`, the range is in
    bounds, and every field is non-null.
  - `record DiscRegion(CelestialKey key, long centreX, long centreZ, long radiusMetres)`;
    `MAX_RADIUS_METRES = 200_000`; radius at least 1.
  - `record Distribution(CelestialKey key, CelestialKey region, CelestialKey type, int densityMilli,
    int slots, long salt)`; constants `CELL_METRES = 512`, `MIN_DENSITY_MILLI = 1`,
    `MAX_DENSITY_MILLI = 4000`, `MAX_SLOTS = 8`, `MAX_PATH_CHARS = 24`; the constructor throws unless
    `key.path().length() <= 24`, `slots` in `[1, 8]`, `densityMilli` in `[1, 4000]` and
    `densityMilli <= slots * 1000`.
  - `record CuratedObject(CelestialKey key, CelestialKey type, long x, long y, long z, long radiusMetres)`.
  - `record SpaceObject(CelestialKey key, CelestialKey type, ContentClass contentClass,
    WorldPoint position, long radiusMetres, long seed, int generation)`; `generation` 0 means curated.
  - `record ContentLimits(int maxTypes, int maxRegions, int maxDistributions, int maxCurated,
    long maxAddressableObjects, int projectedPerObserver, int plannedCellCache, int cellsPerQuery)` with
    `static ContentLimits standard()` (256, 1024, 2048, 4096, 100_000, 64, 8192, 4096) and public
    `CEILING_*` constants for the ceilings of ADR-0108 D12 (addressable 250_000, projected 256, cache
    65_536, cells per query 16_384); the constructor rejects any value that is non-positive or over its
    ceiling.
  - `record ContentTuning(int densityMultiplierPermille, Set<CelestialKey> disabledTypes)` with
    `static ContentTuning none()` (1000, empty); multiplier in `[0, 4000]`.
  - `record ContentContents(List<SystemDescriptor> systems, List<CelestialBody> bodies,
    Map<CelestialKey, SkyAppearance> appearances, List<ContentType> types, List<DiscRegion> regions,
    List<Distribution> distributions, List<CuratedObject> curated, ContentTuning tuning,
    ContentLimits limits)` with defensive copies and `static ContentContents empty()`.
  - `final class ContentRandom` with `static long mix(long)`, `static long hash(long spaceSeed,
    int generation, long salt, int cx, int cz, int slot, int stream)`, `static double unit(long hash)`,
    and stream constants `EXISTS=0, X=1, Z=2, Y=3, RADIUS=4, SEED=5`.
  - `SpaceFaultCode` gains, at the end: `UNKNOWN_TYPE`, `UNKNOWN_REGION`, `ADDRESSABLE_OVER_BUDGET`,
    `NOT_IN_SLAB`, `GENERATION_UNSUPPORTED`, `CONTENT_INVALID`, all `FaultClass.DEGRADED`.

- [ ] **Step 1: Write the failing golden test that pins G1.** The algorithm below is the whole of G1. Write
  `ContentRandomTest` to assert its structure first (the golden numbers are filled in at Step 3, because
  they are produced by the algorithm and then frozen):

```java
package dev.voidcraft.model.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ContentRandomTest {

    @Test
    @DisplayName("unit() is in [0, 1) for extreme hashes")
    void unitIsHalfOpen() {
        assertEquals(0.0, ContentRandom.unit(0L));
        assertTrue(ContentRandom.unit(-1L) < 1.0);
        assertTrue(ContentRandom.unit(Long.MIN_VALUE) >= 0.0);
    }

    @Test
    @DisplayName("every input changes the hash, so no two cells, slots or generations collide trivially")
    void everyInputMatters() {
        long base = ContentRandom.hash(1L, 1, 2L, 3, 4, 5, 0);
        assertNotEquals(base, ContentRandom.hash(2L, 1, 2L, 3, 4, 5, 0));
        assertNotEquals(base, ContentRandom.hash(1L, 2, 2L, 3, 4, 5, 0));
        assertNotEquals(base, ContentRandom.hash(1L, 1, 3L, 3, 4, 5, 0));
        assertNotEquals(base, ContentRandom.hash(1L, 1, 2L, 4, 4, 5, 0));
        assertNotEquals(base, ContentRandom.hash(1L, 1, 2L, 3, 5, 5, 0));
        assertNotEquals(base, ContentRandom.hash(1L, 1, 2L, 3, 4, 6, 0));
        assertNotEquals(base, ContentRandom.hash(1L, 1, 2L, 3, 4, 5, 1));
    }

    @Test
    @DisplayName("negative cell indices hash distinctly from their positive mirror")
    void negativeCells() {
        assertNotEquals(ContentRandom.hash(1L, 1, 2L, -3, 4, 0, 0), ContentRandom.hash(1L, 1, 2L, 3, 4, 0, 0));
        assertNotEquals(ContentRandom.hash(1L, 1, 2L, 3, -4, 0, 0), ContentRandom.hash(1L, 1, 2L, 3, 4, 0, 0));
    }

    @Test
    @DisplayName("G1 is pinned: these outputs may only change by introducing a new generation")
    void g1IsPinned() {
        // Step 3 fills these from the first implementation and freezes them.
        assertEquals(GOLDEN_MIX_OF_ZERO, ContentRandom.mix(0L));
        assertEquals(GOLDEN_HASH, ContentRandom.hash(1L, ObjectGeneration.G1, 2L, 3, 4, 0, 0));
    }

    private static final long GOLDEN_MIX_OF_ZERO = 0L;
    private static final long GOLDEN_HASH = 0L;
}
```

- [ ] **Step 2: Run it to confirm it fails** (the type does not exist yet).

Run: `./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.content.ContentRandomTest'`
Expected: FAIL to compile, `ContentRandom` not found.

- [ ] **Step 3: Implement `ContentRandom` with exactly this algorithm, then freeze the golden values.**

```java
public final class ContentRandom {

    public static final int EXISTS = 0;
    public static final int X = 1;
    public static final int Z = 2;
    public static final int Y = 3;
    public static final int RADIUS = 4;
    public static final int SEED = 5;

    private ContentRandom() {
    }

    /** SplitMix64's finaliser. */
    public static long mix(long value) {
        long z = value + 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    public static long hash(long spaceSeed, int generation, long salt, int cx, int cz, int slot, int stream) {
        long h = mix(spaceSeed ^ ((long) generation << 56));
        h = mix(h ^ salt);
        h = mix(h ^ (((long) cx << 32) | (cz & 0xFFFFFFFFL)));
        return mix(h ^ (((long) slot << 8) | (stream & 0xFFL)));
    }

    /** A value in [0, 1) from the top 53 bits. */
    public static double unit(long hash) {
        return (hash >>> 11) * 0x1.0p-53;
    }
}
```

Run the test once with the placeholder zeros, read the actual values from the failure messages, paste
them into `GOLDEN_MIX_OF_ZERO` and `GOLDEN_HASH`, and rerun. A reviewer must be able to see that the
numbers came from the algorithm above and not from a later edit. Commit the frozen numbers.

- [ ] **Step 4: Write the record tests.** `ContentTypeTest`: min above max refused, radius 129 refused,
  radius 0 refused, individual range 63 and 20,001 refused, a valid type round-trips. `DistributionTest`:
  path of 25 characters refused and 24 accepted, slots 0 and 9 refused, density 0 and 4,001 refused,
  `densityMilli = 2000` with `slots = 1` refused (more than one expected object per slot), the same density
  with `slots = 2` accepted. `SkyAppearanceTest`: every `id()` is unique, lower snake case, and
  `fromId(id())` returns the constant; `fromId("nope")` is empty; `defaultFor` covers every
  `CelestialKind`. Add to `CelestialProjectionTest` (create it if absent): the five-argument constructor
  yields `SkyAppearance.DEFAULT`, and a `null` appearance is refused.

- [ ] **Step 5: Implement the records, then run every model test.**

Run: `./gradlew :voidcraft-model:test`
Expected: PASS, including the existing `CelestialGeometryTest` and `SectorLayoutTest`.

- [ ] **Step 6: Commit.**

```bash
git add modules/voidcraft-model
git commit -m "Issue #38: content data types, the pinned G1 placement hash, and SkyAppearance"
```

---

### Task 2: ContentCatalog: admission, quarantine and caps

**Files:**
- Create: `M/voidcraft-domain/src/main/java/dev/voidcraft/domain/content/ContentCatalog.java`
- Test: `M/voidcraft-domain/src/test/java/dev/voidcraft/domain/content/ContentCatalogTest.java`

**Interfaces:**
- Consumes: Task 1 types, `SectorLayout.envelopeMetres()`, `SectorLayout.sectorOf(WorldPoint)`.
- Produces (exact):

```java
public final class ContentCatalog {
    public record Refusal(String kind, CelestialKey key, SpaceFaultCode code, String detail) { }
    public record Admission(ContentCatalog catalog, List<Refusal> refusals) { }

    public static ContentCatalog empty();
    public static Admission admit(ContentContents contents, SectorLayout layout);
    public Optional<ContentType> type(CelestialKey key);
    public Optional<DiscRegion> region(CelestialKey key);
    public List<ContentType> types();
    public List<DiscRegion> regions();
    public List<Distribution> distributions();
    public List<CuratedObject> curated();
    public List<Distribution> distributionsOf(CelestialKey region);
    public List<DiscRegion> regionsAnchoredIn(SectorIndex sector);   // by the sector of the centre
    public boolean isDisabled(CelestialKey type);
    public int densityMultiplierPermille();
    public long addressableObjects();
    public long fingerprint();
    public ContentLimits limits();
}
```

`admit` rules, applied in this order, each failure producing a `Refusal` and skipping only that element:
1. Types: a key that is not replicable (`CelestialKey.isReplicable`) is `KEY_NOT_REPLICABLE`; a repeat of an
   admitted key is `DUPLICATE_KEY`; past `maxTypes` is `REGISTRY_FULL`.
2. Regions: same three checks against `maxRegions`; a region with `abs(centre) + radius` over
   `layout.envelopeMetres()` on either axis is `OUTSIDE_ENVELOPE`.
3. Distributions: same three checks against `maxDistributions`; a missing region is `UNKNOWN_REGION`; a
   missing type is `UNKNOWN_TYPE`; then the expected object count
   `cells = PI * radius^2 / 512^2`, `expected = floor(cells * densityMilli * multiplier / 1_000_000.0)`
   is added to a running total, and if the total would pass `limits.maxAddressableObjects()` the
   distribution is refused `ADDRESSABLE_OVER_BUDGET` and not counted.
4. Curated: type missing is `UNKNOWN_TYPE`; a position outside the envelope is `OUTSIDE_ENVELOPE`; a `y`
   outside `[MIN_Y + radius + margin, MAX_Y_EXCLUSIVE - radius - margin]` is `NOT_IN_SLAB`; duplicate keys as
   above; past `maxCurated` is `REGISTRY_FULL`.

`fingerprint()` folds every admitted element, in a canonical sorted order of key strings, through
`ContentRandom.mix`, so it is identical across JVMs and runs and changes when any admitted field changes.

- [ ] **Step 1: Write the failing tests.** `ContentCatalogTest` nested classes and the cases each must
  assert, using a small helper that builds a `ContentContents` with `SectorLayout.standard()`:
  - `Admission`: a valid pack admits everything with zero refusals; `addressableObjects()` equals the
    hand-computed value for one region of radius 25,000 m at density 350 and multiplier 1000 (7,490 cells,
    2,621 objects, using the formula above).
  - `Duplicates`: two types with one key admit the first and refuse the second as `DUPLICATE_KEY`; the same
    for regions, distributions and curated objects, and a type and a region sharing a key do **not**
    collide (different kinds).
  - `References`: a distribution naming an absent region is `UNKNOWN_REGION`, an absent type is
    `UNKNOWN_TYPE`, and a later valid distribution is still admitted.
  - `Bounds`: a region centred at `(6_400_000, 0)` with radius 200,000 is `OUTSIDE_ENVELOPE`; a curated
    asteroid at `y = 300` with radius 40 is `NOT_IN_SLAB`; at `y = 128` it is admitted.
  - `Caps`: a catalog built with `maxTypes = 2` admits two and refuses the third `REGISTRY_FULL`; two
    distributions that together pass `maxAddressableObjects` admit the first and refuse the second
    `ADDRESSABLE_OVER_BUDGET`, and the refused one adds nothing to `addressableObjects()`.
  - `Tuning`: a multiplier of 2000 doubles `addressableObjects()`; a disabled type stays in `types()` and
    `isDisabled` is true; a multiplier of 0 gives zero addressable objects and no refusal.
  - `Fingerprint`: identical contents give identical fingerprints, reversing the input list order gives the
    same fingerprint, and changing one radius changes it.
  - `Index`: `regionsAnchoredIn(sectorOfCentre)` contains the region and
    `regionsAnchoredIn(neighbour)` does not.
- [ ] **Step 2: Run to confirm failure.**
  Run: `./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.content.ContentCatalogTest'`
  Expected: FAIL to compile.
- [ ] **Step 3: Implement `ContentCatalog`** to satisfy the rules and tests, keeping it free of
  `net.minecraft` and of any logging.
- [ ] **Step 4: Run the domain suite.**
  Run: `./gradlew :voidcraft-domain:test`
  Expected: PASS.
- [ ] **Step 5: Commit.**

```bash
git add modules/voidcraft-domain
git commit -m "Issue #38: ContentCatalog admits, quarantines and bounds content"
```

---

### Task 3: ObjectPlanner and the planned-cell cache

**Files:**
- Create: `M/voidcraft-domain/.../domain/content/ObjectPlanner.java`, `PlannedCells.java`
- Test: `M/voidcraft-domain/src/test/java/dev/voidcraft/domain/content/ObjectPlannerTest.java`

**Interfaces:**
- Consumes: `ContentCatalog` (Task 2), `ContentRandom` and `SlabBand` (Task 1).
- Produces:

```java
public final class ObjectPlanner {
    public static SpaceResult<ObjectPlanner> create(long spaceSeed, int generation, ContentCatalog catalog);
    public List<SpaceObject> planCell(Distribution distribution, int cx, int cz);
    public List<SpaceObject> curated();
    public static int cellIndex(double coordinateMetres);
    public int generation();
    public long spaceSeed();
}

public final class PlannedCells {
    public PlannedCells(ObjectPlanner planner, int capacity);
    public List<SpaceObject> cell(Distribution distribution, int cx, int cz);
    public long hits();
    public long misses();
    public int size();
    public int capacity();
}
```

`create` returns `SpaceResult.unavailable(GENERATION_UNSUPPORTED, ...)` unless
`ObjectGeneration.isSupported(generation)`.

**G1 planning rule (this is the algorithm the golden test pins):** for each slot `s` in `[0, slots)`:
`p = clamp(densityMilli * multiplier / 1_000_000.0 / slots, 0, 1)`; the object exists iff
`unit(hash(seed, gen, salt, cx, cz, s, EXISTS)) < p`. If it exists:
`x = cx * 512 + floor(unit(hash(..., X)) * 512)`, `z` likewise with `Z`;
`radius = round(min * pow(max / min, unit(hash(..., RADIUS))))` clamped to `[min, max]`;
`lo = MIN_Y + radius + EDGE_MARGIN_METRES`, `hi = MAX_Y_EXCLUSIVE - radius - EDGE_MARGIN_METRES`,
`y = lo + floor(unit(hash(..., Y)) * (hi - lo + 1))`; `seed = hash(..., SEED)`. The position is the integer
point plus `0.5` on each axis. The object is dropped if its `(x, z)` is more than the region's radius from
the region's centre. The key is
`new CelestialKey(distribution.key().namespace(), distribution.key().path() + "/g" + generation + "/" + cx + "." + cz + "." + s)`.
A disabled type, or a multiplier of 0, plans nothing. `cellIndex(c)` is `Math.floorDiv((long) Math.floor(c), 512)`.
`planCell` always returns objects in ascending slot order, and never more than `slots` objects.

- [ ] **Step 1: Write the failing tests** in `ObjectPlannerTest`. The determinism and identity tests are
  the important ones, so they are written out:

```java
@Test
@DisplayName("densityChangeOnlyAddsOrRemoves: raising density never renames or moves a survivor")
void densityChangeOnlyAddsOrRemoves() {
    ObjectPlanner low = planner(250);
    ObjectPlanner high = planner(1000);
    int survivors = 0;
    for (int cx = -40; cx <= 40; cx++) {
        for (int cz = -40; cz <= 40; cz++) {
            Map<CelestialKey, SpaceObject> lowCell = byKey(low.planCell(DIST_LOW, cx, cz));
            Map<CelestialKey, SpaceObject> highCell = byKey(high.planCell(DIST_HIGH, cx, cz));
            for (Map.Entry<CelestialKey, SpaceObject> entry : lowCell.entrySet()) {
                SpaceObject same = highCell.get(entry.getKey());
                assertNotNull(same, "an object present at low density vanished at high density");
                assertEquals(entry.getValue(), same);
                survivors++;
            }
        }
    }
    assertTrue(survivors > 0);
}
```

  `planner(densityMilli)` builds a catalog with one disc region of radius 25,000 at the origin, one type
  with radius 6 to 40 and slots 4, and a distribution `DIST_*` of the given density (the two
  distributions share the same key and salt so their objects are comparable). The remaining cases:
  - `Determinism`: two planners with the same seed, generation and catalog give equal `planCell` results for
    every cell in a 41 by 41 block, and a different seed gives a different result for at least one cell.
  - `Statistics`: over 200 by 200 cells at density 500 with 4 slots, the object count is within 5 percent of
    `40,000 * 0.5`; the count per slot is roughly even.
  - `Bounds`: every object's `y` is inside the slab with its radius and margin; its radius is in the type's
    range; its position is inside its cell's footprint; an object outside the region's disc is never
    returned.
  - `Keys`: every key matches `<path>/g1/<cx>.<cz>.<s>`, is replicable (at most 64 characters), and is
    unique across a 41 by 41 block.
  - `Generations`: `create(seed, 99, catalog)` is unavailable with `GENERATION_UNSUPPORTED`; `create(seed, 1, ...)`
    is available.
  - `Disabled`: a disabled type and a multiplier of 0 plan nothing.
  - `Curated`: `curated()` returns one `SpaceObject` per curated entry with `generation() == 0`, the
    position as given plus 0.5 on each axis, and the author's key.
  - `Cache`: `PlannedCells` returns an equal list on the second call and counts one hit; asking for
    `capacity + 1` distinct cells evicts the least recently used, `size()` never exceeds `capacity()`, and
    the evicted cell, asked again, is recomputed equal to its first answer.
- [ ] **Step 2: Run to confirm failure.**
  Run: `./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.content.ObjectPlannerTest'`
  Expected: FAIL to compile.
- [ ] **Step 3: Implement `ObjectPlanner` and `PlannedCells`** (`PlannedCells` wraps a
  `LinkedHashMap` with `accessOrder = true` and `removeEldestEntry`, keyed by a record of distribution key,
  `cx`, `cz`).
- [ ] **Step 4: Run to confirm they pass.**
  Run: `./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.content.*'`
  Expected: PASS.
- [ ] **Step 5: Add the golden planned-object assertion.** Plan cell `(3, -4)` of a fixed catalog and seed,
  print the resulting keys, positions, radii and seeds once, paste them as literals into a
  `g1PlansThese` test, and rerun. This pins G1 end to end, as `g1IsPinned` pins the hash.
- [ ] **Step 6: Commit.**

```bash
git add modules/voidcraft-domain
git commit -m "Issue #38: deterministic G1 planner whose density changes never rename survivors"
```

---

### Task 4: ContentInterest, the merge into the sky, and registry reload

**Files:**
- Create: `M/voidcraft-domain/.../domain/content/ContentInterest.java`, `AppearanceTable.java`,
  `RegistryMerge.java`
- Modify: `domain/space/SpaceInterestManager.java`, `domain/space/CelestialRegistry.java`
- Test: `ContentInterestTest.java`, `RegistryMergeTest.java`, additions to `SpaceInterestManagerTest.java`
  and `CelestialRegistryTest.java`

**Interfaces:**
- Consumes: `ContentCatalog`, `PlannedCells`, `LodPolicy`, `SectorLayout`, Task 1 types.
- Produces:

```java
public final class ContentInterest {
    public record Result(List<CelestialProjection> entries) { }
    public ContentInterest(SectorLayout layout, LodPolicy lod);
    public void install(ContentCatalog catalog, Optional<PlannedCells> cells);   // swapped whole
    public Result project(WorldPoint observer, int radiusSectors);
    public long revision();            // increments on every install
    public long cellCapHits();         // times a query stopped at cellsPerQuery
    public int lastCellsVisited();
}

public final class AppearanceTable {
    public AppearanceTable();
    public void replace(Map<CelestialKey, SkyAppearance> byKey);
    public SkyAppearance of(CelestialKey key, CelestialKind kind);   // table entry, else defaultFor(kind)
}

public final class RegistryMerge {
    public record Merged(List<SystemDescriptor> systems, List<CelestialBody> bodies) { }
    public static Merged merge(List<SystemDescriptor> savedSystems, List<CelestialBody> savedBodies,
            List<SystemDescriptor> packSystems, List<CelestialBody> packBodies);
}

// CelestialRegistry
public RegistryLoadReport reload(Iterable<SystemDescriptor> systems, Iterable<CelestialBody> bodies);

// SpaceInterestManager: new constructor, the old one delegates with empty content and a default table
public SpaceInterestManager(CelestialRegistry registry, SectorLayout layout, LodPolicy lod,
        ContentInterest content, AppearanceTable appearances);
```

**Rules.**
- `RegistryMerge.merge`: the result holds every pack system and body (the pack wins by key), followed by every
  saved system and body whose key the pack does not declare, preserving the saved order. A saved body whose
  system the pack replaced keeps pointing at it.
- `CelestialRegistry.reload` clears systems, bodies, indexes, quarantine and refused systems and the
  memo, then runs `load`; `revision` keeps increasing, never resetting, so a coalescing key built before the
  reload cannot equal one built after.
- `ContentInterest.project` returns entries in no particular order (the manager sorts), and never throws:
  1. It finds regions through `catalog.regionsAnchoredIn` over `layout.neighbourhood(sectorOf(observer), radius)`.
  2. **Aggregate entry** for a region with `s` the horizontal distance from the observer to the region centre
     and `h` the vertical distance from the observer to `SlabBand.CENTRE_Y`: the observer is *inside* when
     `s <= radius && abs(h) <= SlabBand.HEIGHT / 2`, and then no aggregate is returned. Otherwise
     `d = distance to (centreX, CENTRE_Y, centreZ)`, `a = atan2(radius, d)`, kind `FIELD`, direction the unit
     vector towards that centre, appearance `DUST_GREY`, lod `lod.lodFor(a)`, dropped when empty. Its key is
     the region's key. It is also dropped when `d == 0`.
  3. **Individual entries** for each distribution of each such region: enumerate cells in the square of
     half-side `individualRange` around the observer, clipped to the region's bounding box, planning each with
     `PlannedCells.cell`; keep objects with `distance <= type.individualRangeMetres()` that give a non-empty
     `lod.lodFor(atan2(radius, distance))`; curated objects are included the same way. Kind `ASTEROID`,
     appearance from the type. A distance of 0 is dropped.
  4. The number of cells visited in one `project` call never exceeds `limits.cellsPerQuery()`; on reaching it
     the enumeration stops, `cellCapHits` increments and the entries gathered so far are returned.
- `SpaceInterestManager.project` merges content entries with the celestial entries (the celestial ones now
  carrying `appearances.of(key, kind)`), sorts by descending angular radius then key string, and truncates to
  `lod.maxProjectedBodies()` exactly as before, with `visible` counting both.

- [ ] **Step 1: Write the failing tests.**
  - `RegistryMergeTest`: pack wins on a shared key; a saved-only body and a saved-only system survive after the
    pack's entries and in saved order; merging with an empty pack returns the saved content unchanged;
    merging an empty save returns the pack.
  - `CelestialRegistryTest` additions: `reload` replaces content and leaves `revision` strictly greater than
    before; positions after a reload match a fresh registry; bodies quarantined before are not carried over.
  - `ContentInterestTest`, nested:
    - `Aggregate`: an observer 100 km from a 25 km region sees one `FIELD` entry whose direction is the unit
      vector to the region centre and whose `angularRadiusRadians` equals `atan2(25_000, d)` to 1e-12; the
      same observer inside the region sees none; an observer 1 km above the slab centre inside the disc's
      footprint sees one.
    - `DustGeometry` (the property the renderer relies on): for the aggregate above and a few `(r, theta)`
      samples, `normalize(u + tan(a) * r * (cos t, 0, sin t))` scaled to distance `d` lands on the plane
      `y == SlabBand.CENTRE_Y` and within the disc, to 1e-6.
    - `Individuals`: an observer inside a region with a type range of 4,000 sees only objects within 4,000 m,
      each `ASTEROID`, none twice, and an object at 4,001 m is absent.
    - `Curated`: a curated asteroid within its range appears with its author's key.
    - `Bounded`: a catalog with a very dense region and `cellsPerQuery = 50` visits at most 50 cells, increments
      `cellCapHits`, and still returns a non-empty result.
    - `Degenerate` (**Review Focus 3**): an observer exactly at an object's position yields no entry for it and
      no exception; exactly on a region's rim yields a finite direction; at `(7_500_000, 128, 0)` (outside the
      envelope) the caller's `layout.sectorOf` is unavailable and `project` returns an empty result without
      throwing; every returned direction has length within 1e-9 of 1 and every angular radius is finite and
      positive.
    - `Install`: `revision()` increases on each `install`; installing an empty catalog yields empty results.
  - `SpaceInterestManagerTest` additions: with content installed, celestial and content entries are merged,
    sorted by apparent size then key, truncated at 64 with `truncated` counting the rest; with no content the
    result equals the previous behavior exactly.
- [ ] **Step 2: Run to confirm failure.**
  Run: `./gradlew :voidcraft-domain:test`
  Expected: FAIL to compile.
- [ ] **Step 3: Implement** `RegistryMerge`, `CelestialRegistry.reload`, `AppearanceTable`, `ContentInterest`
  and the manager changes.
- [ ] **Step 4: Run the domain suite and the replication suite** (the manager's old constructor is used there).
  Run: `./gradlew :voidcraft-domain:test :voidcraft-replication:test`
  Expected: PASS.
- [ ] **Step 5: Commit.**

```bash
git add modules/voidcraft-domain modules/voidcraft-replication
git commit -m "Issue #38: hierarchical content interest merged into the sky, and registry reload"
```

---

### Task 5: Wire v2

**Files:**
- Modify: `M/voidcraft-contract/.../space/SkyProjectionCodec.java`
- Test: `M/voidcraft-contract/src/test/java/dev/voidcraft/contract/space/SkyProjectionCodecTest.java`

**Interfaces:**
- Consumes: `CelestialProjection.appearance()` (Task 1).
- Produces: `SkyProjectionCodec.VERSION == 2`. Each body is written as before with **one appearance byte after the
  level-of-detail byte**; `MAX_BODY_BYTES` grows by 1; decoding validates the ordinal against
  `SkyAppearance.values().length`; a version other than 2 is refused with `MalformedSkyProjectionException`.

- [ ] **Step 1: Write the failing tests** in `SkyProjectionCodecTest`:
  - A round trip preserves every field including `appearance` for each `SkyAppearance`.
  - **Review Focus 5:** a payload whose first byte is 1 (a version 1 sky) is refused; a version 3 is refused.
  - **Review Focus 5:** 64 entries at 64-character namespace and path parts encode to at most
    `SkyProjectionPacket.MAX_SEND_BYTES` (16 KiB) and the figure is asserted as an exact number
    (`HEADER_BYTES + 64 * MAX_BODY_BYTES`).
  - An unknown appearance ordinal is refused; truncation by one byte and one trailing byte are refused; an
    over-cap body count is refused; `CelestialKind.ASTEROID` round-trips.
  - A source scan (read `SkyProjection.java` and `CelestialProjection.java` as text) asserts neither declares a
    field named like a coordinate (`position`, `x`, `y`, `z`, `distance`), keeping ADR-0025's no-position rule
    machine-checked.
- [ ] **Step 2: Run to confirm failure.**
  Run: `./gradlew :voidcraft-contract:test --tests 'dev.voidcraft.contract.space.SkyProjectionCodecTest'`
  Expected: FAIL.
- [ ] **Step 3: Implement the codec change**, and update `bodyBytes` to add the byte.
- [ ] **Step 4: Run the contract suite and the platform module that consumes the packet.**
  Run: `./gradlew :voidcraft-contract:test && ./gradlew test --tests 'dev.voidcraft.adapter.fabric.space.*'`
  Expected: PASS (or no tests found for the second pattern, which is acceptable).
- [ ] **Step 5: Commit.**

```bash
git add modules/voidcraft-contract
git commit -m "Issue #38: sky wire v2 carries one appearance byte per body"
```

---

### Task 6: `space-objects.dat` schema 1

**Files:**
- Create: `M/voidcraft-persistence/.../space/SpaceObjectsSnapshot.java`, `SpaceObjectsCodec.java`,
  `SpaceObjectsStore.java`, `FileSpaceObjectsStore.java`
- Modify: `SpaceCodec.java` (visibility of `frame` and the framed decoder only)
- Test: `M/voidcraft-persistence/src/test/java/dev/voidcraft/persistence/space/SpaceObjectsPersistenceTest.java`

**Interfaces:**
- Consumes: `SectorLayout`; the existing `CorruptSpaceDataException`, `UnsupportedSpaceSchemaException`.
- Produces:

```java
public record SpaceObjectsSnapshot(long layoutSpanMetres, int layoutMaxIndexMagnitude,
        long spaceSeed, int generation) {
    public static SpaceObjectsSnapshot of(SectorLayout layout, long spaceSeed, int generation);
    public void requireLayout(SectorLayout layout);   // UnsupportedSpaceSchemaException on mismatch
}
public final class SpaceObjectsCodec {
    static final int CURRENT_VERSION = 1;
    public byte[] encode(SpaceObjectsSnapshot snapshot);
    public SpaceObjectsSnapshot decode(byte[] data);
}
public interface SpaceObjectsStore {
    Optional<SpaceObjectsSnapshot> load();
    void save(SpaceObjectsSnapshot snapshot);
}
public final class FileSpaceObjectsStore implements SpaceObjectsStore { /* <dir>/space-objects.dat */ }
```

The frame is the existing one (8-byte CRC-32, 4-byte version, body). Reuse `SpaceCodec.frame` and its framed
decoder instead of writing a sixth copy. The body is `long span, int maxIndexMagnitude, long spaceSeed,
int generation`. `decode` refuses a version above 1, a bad checksum, truncation and trailing bytes.
`FileSpaceObjectsStore` writes `space-objects.dat.tmp` and moves it with `ATOMIC_MOVE` and
`REPLACE_EXISTING`, and never deletes a corrupt file (mirror `FileSpaceStore`).

- [ ] **Step 1: Write the failing tests.** Round trip equality and deterministic bytes; checksum flip,
  truncation, one trailing byte and a too-short input are `CorruptSpaceDataException`; version 2 is
  `UnsupportedSpaceSchemaException`; `requireLayout` refuses a different span; the store returns empty for a
  missing file, saves and loads, overwrites without leaving a `.tmp`, and keeps a corrupt file on disk after a
  failed load. Add a **migration scaffold** the next slice needs: a helper `encodeVersion(int version, byte[] body)`
  mirroring how `SpacePersistenceTest.Migration` builds old bytes, and one test asserting a hand-built version 1
  file loads. Also assert that **loading `space.dat` and `space-objects.dat` are independent**: a corrupt objects
  file does not stop a valid `space.dat` from loading, and the reverse.
- [ ] **Step 2: Run to confirm failure.**
  Run: `./gradlew :voidcraft-persistence:test --tests 'dev.voidcraft.persistence.space.SpaceObjectsPersistenceTest'`
  Expected: FAIL to compile.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run the persistence suite.**
  Run: `./gradlew :voidcraft-persistence:test`
  Expected: PASS, with `SpacePersistenceTest` unchanged.
- [ ] **Step 5: Commit.**

```bash
git add modules/voidcraft-persistence
git commit -m "Issue #38: space-objects.dat pins the seed and generation, separate from space.dat"
```

---

### Task 7: SpaceSkyService integration: apply, reload, upgrade

**Files:**
- Modify: `M/voidcraft-replication/.../space/SpaceSkyService.java`, `SkyProjector.java`
- Test: `M/voidcraft-replication/src/test/.../SpaceSkyServiceContentTest.java`,
  `M/voidcraft-adapter-fake/src/test/.../SpaceContentIntegrationTest.java`, additions to `SkyProjectorTest.java`

**Interfaces:**
- Consumes: Tasks 2 to 4.
- Produces, on `SpaceSkyService`:

```java
public record ObjectsPin(long spaceSeed, int generation) { }
public record ContentReport(boolean applied, List<ContentCatalog.Refusal> refusals,
        RegistryLoadReport registry, long addressableObjects, long fingerprint,
        boolean proceduralEnabled, int generation) { }

public ContentReport applyContent(ContentContents contents, ObjectsPin pin, TickStamp tick);
public ContentReport reloadContent(ContentContents contents, TickStamp tick);   // atomic
public Optional<ContentCatalog> catalog();
public long contentRevision();
```

and on `SkyProjector`: a new constructor taking a `LongSupplier contentRevision`; `Sent` gains the
`contentRevision` and the `WorldPoint` of the last send; a resend is also triggered when the observer has moved
at least `MOVE_RESEND_METRES = 32.0` since the last send, subject to the existing `MIN_RESEND_GAP_TICKS`.

**Rules.**
- `applyContent` runs after `boot`. It merges pack and saved registry content with `RegistryMerge`, where "saved"
  is exactly what `contents()` returns (admitted systems and bodies **plus** the registry's refused systems and
  quarantined bodies, so nothing an earlier boot could not admit is dropped by the merge), reloads the
  registry, replaces the appearance table, admits the catalog against the layout, builds an `ObjectPlanner`
  with the pin (when the pin's generation is unsupported, `proceduralEnabled` is false, curated objects still
  plan, and a refusal `GENERATION_UNSUPPORTED` is reported), installs it into the `ContentInterest`, and bumps
  `contentRevision`.
- `reloadContent` validates first. If `admit` leaves the catalog unusable (a refused whole file never reaches
  here; this covers the case where **nothing** is admitted from a non-empty pack) it returns
  `applied == false` and changes nothing. Otherwise it applies atomically.
- `contents()` is unchanged: the registry, now holding the pack's bodies, is what `space.dat` saves.
- Refusals are returned to the caller. The service logs nothing.

- [ ] **Step 1: Write the failing tests.**
  - `SpaceSkyServiceContentTest.Upgrade` (**Review Focus 4**): boot a service from a saved
    `SpaceContents` holding Sol, Earth, a saved-only body `voidcraft:sol/legacy` and one in-flight transition;
    `applyContent` with a pack that also declares Sol and Earth. Assert Sol and Earth each appear **once**, the
    saved-only body survives, `contents().transitions()` is unchanged, the pack's Mars is added, and
    `registryRevision()` increased.
  - `Pack wins`: a pack Earth with a different radius replaces the saved Earth.
  - `Pin`: with `ObjectsPin(seed, 1)` `proceduralEnabled` is true; with `ObjectsPin(seed, 99)` it is false, the
    curated object still projects, and a `GENERATION_UNSUPPORTED` refusal is reported.
  - `Reload`: a valid reload changes `contentRevision()` and the next `observe` for an already-up-to-date
    observer returns a fresh sky (the projector's coalescing key changed); a reload from a catalog where every
    element is refused returns `applied == false` and leaves `catalog()` and `contentRevision()` unchanged.
  - `SkyProjectorTest` additions: an observer who has moved 31 m is not resent and one who has moved 33 m is;
    the minimum gap still holds; a changed content revision forces a resend.
  - `SpaceContentIntegrationTest` (in `adapter-fake`, in-process, two observers): a moving observer flies
    across a sector boundary and the individual and aggregate entries it is sent contain no duplicate key at
    any step; **restart identity**: a second service built from `contents()` plus the same pin returns, for the
    same observer position, entries with identical keys and directions; **reconnect**: `leave` then `observe`
    returns the same entries; **origin and region change**: moving between two regions swaps their aggregates
    for individuals without losing identity; the planned-cell cache `size()` never exceeds its capacity over a
    1,000-step flight; and a second observer far away is sent neither region's rocks.
- [ ] **Step 2: Run to confirm failure.**
  Run: `./gradlew :voidcraft-replication:test :voidcraft-adapter-fake:test`
  Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run both suites and the whole inward build.**
  Run: `./gradlew :voidcraft-replication:test :voidcraft-adapter-fake:test :voidcraft-domain:test`
  Expected: PASS.
- [ ] **Step 5: Commit.**

```bash
git add modules/voidcraft-replication modules/voidcraft-adapter-fake
git commit -m "Issue #38: SpaceSkyService applies, reloads and upgrades content atomically"
```

---

### Task 8: Strict content files, the default pack and the runtime wiring

**Files:**
- Create: `M/voidcraft-bootstrap/.../space/SpaceContentFiles.java`,
  `M/voidcraft-bootstrap/src/main/resources/data/voidcraft/space/default-pack.json`
- Modify: `SpaceRuntime.java`, `VoidcraftBootstrap.java`, `adapter-fabric/.../space/SpaceDevCommands.java`,
  `gradle/runtime-checks.gradle` only if a new `-D` flag is introduced (none is planned)
- Test: `M/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/space/SpaceContentFilesTest.java`

**Interfaces:**
- Produces:

```java
public final class SpaceContentFiles {
    public static final int MAX_FILE_BYTES = 1 << 20;
    public record ParseResult(Optional<ContentContents> contents, List<String> errors) { }
    public static ParseResult parse(String json, String origin);
    public static ContentContents overlay(ContentContents base, ContentContents overlay);  // by key
    public static ContentContents defaultPack();                                           // jar resource
    public static ParseResult readOperatorFile(Path file);   // missing file: empty contents, no errors
}
```

**File format (schema 1).** Top-level keys: `schema` (must be 1), `systems`, `bodies`, `appearances`, `types`,
`regions`, `distributions`, `curated`, `tuning`, `limits`; all optional but `schema`. An unknown key anywhere,
a duplicate key anywhere, a non-integral number where an integer is required, `NaN`, `Infinity`, a string for
a number, depth over 16 or size over `MAX_FILE_BYTES` refuses the **whole file** with every error listed.
An element that parses but is inadmissible is left to `ContentCatalog.admit`. An element whose record
constructor throws `IllegalArgumentException` is dropped with an error naming it, and the rest still load.
A `limits` value that is non-positive or over its ceiling is replaced by the default and reported as a
warning, never an error. Use `com.google.gson.stream.JsonReader` with `setLenient(false)` and a hand-written
recursive reader, because `JsonParser` silently keeps the last of two duplicate keys.

Element shapes:

```json
{"schema": 1,
 "systems": [{"id": "voidcraft:sol", "origin": [0, 0, 0], "anchor_sector": [0, 0, 0],
              "metres_per_world_metre": 100000}],
 "bodies": [{"id": "voidcraft:sol", "kind": "star", "system": "voidcraft:sol",
             "position": [0, 0, 0], "radius_m": 696000000, "appearance": "star_yellow"},
            {"id": "voidcraft:sol/earth", "kind": "planet", "system": "voidcraft:sol",
             "orbit": {"parent": "voidcraft:sol", "radius_m": 149597870700, "period_ticks": 24000,
                       "phase_ticks": 0, "inclination_mrad": 0, "node_mrad": 0},
             "radius_m": 6371000, "appearance": "ocean_blue"}],
 "types": [{"id": "voidcraft:rock", "class": "asteroid", "min_radius_m": 6, "max_radius_m": 40,
            "appearance": "rock_dark", "individual_range_m": 4000}],
 "regions": [{"id": "voidcraft:cradle", "centre": [150000, 0], "radius_m": 3000}],
 "distributions": [{"id": "voidcraft:cradle_rocks", "region": "voidcraft:cradle",
                    "type": "voidcraft:rock", "density_milli": 500, "slots": 2, "salt": 11}],
 "curated": [{"id": "voidcraft:first_rock", "type": "voidcraft:rock", "at": [150300, 128, -200],
              "radius_m": 24}],
 "tuning": {"density_multiplier_permille": 1000, "disabled_types": []},
 "limits": {"max_addressable_objects": 100000, "projected_per_observer": 64,
            "planned_cell_cache": 8192, "cells_per_query": 4096}}
```

**Default pack contents** (the sky a fresh world has; this is a visible content decision, so review it):
- System `voidcraft:sol` as today (`SolSeed.SYSTEM`); bodies `voidcraft:sol` (star, `star_yellow`), and
  planets with circular orbits at the real semi-major axes, real radii and Kepler-scaled periods against
  Earth's 24,000 ticks: `voidcraft:sol/mercury` (57,909,050,000 m, radius 2,439,700, period 5,779, phase 1,500,
  `rocky_grey`), `voidcraft:sol/venus` (108,208,000,000, 6,051,800, 14,756, 9,000, `cloudy_pale`),
  `voidcraft:sol/earth` (149,597,870,700, 6,371,000, 24,000, 0, `ocean_blue`), `voidcraft:sol/mars`
  (227,939,200,000, 3,389,500, 45,000, 20,000, `rocky_red`). Jupiter and beyond lie outside the 6,500 km
  envelope at the 1:100,000 scale and are omitted.
- Type `voidcraft:rock`: asteroid, radius 6 to 40, `rock_dark`, individual range 4,000.
- Region `voidcraft:cradle` centred `(150000, 0)` radius 3,000, distribution `voidcraft:cradle_rocks` density
  500 over 2 slots, salt 11 (about 54 rocks). **Why 150 km, stated plainly:** the Sun's projected disc has a
  world radius of 6,960 m at the origin, so a field near the origin lies inside or against it; the #37 live
  run's "near Sol" rung used 100 to 200 km, so this keeps the same geometry as that evidence. It is a
  **ship-scale** distance and is **not reachable by a player drifting at 3 m/s** (that would take about 13.9
  hours). An Endeavour's main engines give about 4 m/s^2 (`docs/helm-console.md`), which makes it minutes of
  flight in principle, but no cruise speed over that distance has been measured here, so none is claimed.
  Slice 1's live proof reaches it by a dev teleport. Whether slice 2, where a player first wants to touch a
  rock, needs a nearer test field is decided in slice 2's design check, not here.
- Eight regions `voidcraft:belt_a` to `voidcraft:belt_h` of radius 25,000 centred 3,600,000 m from the origin at
  angles 0, 45, 90, 135, 180, 225, 270, 315 degrees, each with a distribution `voidcraft:belt_a_rocks` and so
  on at density 350 over 4 slots, salts 21 to 28 (about 21,000 rocks in all).
- Curated `voidcraft:first_rock`: type `voidcraft:rock`, at `(150300, 128, -200)`, radius 24.
- Tuning and limits: the defaults.

- [ ] **Step 1: Write the failing tests** in `SpaceContentFilesTest`:
  - `Default`: `defaultPack()` parses, `ContentCatalog.admit` against `SectorLayout.standard()` gives **zero
    refusals**, `addressableObjects()` is within 5 percent of 21,100, the system and four planets admit and
    project (use a `CelestialRegistry` to check each planet's `worldPositionOf` is available), and the
    fingerprint is asserted as a literal frozen at this task so an accidental pack edit is visible.
  - `Refusals` (**Review Focus 2**), one case each, asserting `contents()` is empty and `errors()` is non-empty:
    not JSON, an empty string, a file of `MAX_FILE_BYTES + 1` bytes, an unknown top-level key, an unknown key
    inside an element, a duplicate key in an object, `"schema": 2`, a missing `schema`, `NaN`, a fractional
    `radius_m`, a string where a number belongs, nesting 17 deep, a trailing comma, and a truncated document.
  - `Elements`: a region with radius 0 is dropped with an error naming it while its siblings load; a body of
    kind `"nonsense"` is dropped, and so is a body of kind `"asteroid"` (content objects are never registry
    bodies, whose caps and persistence are wrong for them); a distribution with a 25-character id is dropped; an element with a key that
    is not ASCII is admitted by the parser and refused by the catalog.
  - `Limits`: `"max_addressable_objects": 99999999` falls back to the default with a warning and the content
    still loads; `-1` likewise.
  - `Overlay`: an overlay entry with a base key replaces it; a new key is added; the overlay's tuning wins; an
    empty overlay returns the base.
  - `OperatorFile`: a missing file is `Optional.of(empty)` with no errors; an unreadable path reports an error.
- [ ] **Step 2: Run to confirm failure.**
  Run: `./gradlew test --tests 'dev.voidcraft.bootstrap.space.SpaceContentFilesTest'`
  Expected: FAIL to compile.
- [ ] **Step 3: Implement `SpaceContentFiles` and the default pack.** Fix the fingerprint literal from the
  first clean run.
- [ ] **Step 4: Wire `SpaceRuntime`.**
  1. `SpaceRuntime.start` builds a `FileSpaceObjectsStore` in `<world>/voidcraft`, loads the pin, and when absent
     creates `SpaceObjectsSnapshot.of(layout, ContentRandom.mix(server.overworld().getSeed()), ObjectGeneration.LATEST)`
     and saves it at once. A corrupt or newer-schema objects file is **not overwritten**: it is logged at ERROR,
     procedural content is disabled for the run by passing an `ObjectsPin` with generation 0, and curated content
     still loads.
  2. It reads the default pack and the operator file `<world>/voidcraft/space-content.json`, overlays, calls
     `service.applyContent`, and logs one INFO line:
     `Voidcraft space content: types=%d regions=%d distributions=%d curated=%d addressable=%d generation=%d fingerprint=%016x refused=%d`.
     Every refusal and every parse error is logged at WARN, once.
  3. A failure anywhere in content setup logs and leaves the space runtime running with the registry only.
  4. `stats()` gains `space content:` lines: catalog counts, `cellsVisited` of the last projection,
     `cellCapHits`, and the planned-cell cache `size/capacity` with hit rate.
  5. `SpaceRuntime.reloadContent()` re-reads the operator file, overlays, and calls `service.reloadContent`,
     returning report lines; a refused file returns a line saying the previous content stays.
  6. `SpaceDevCommands.register` is extended with a `Function<CommandSourceStack, List<String>>` for each of
     `space content status`, `space content reload`, `space objects near [radius]` (default 500, at most 4,000;
     lists the planned objects around the executing player with key, class, distance and whether it is currently
     projected and at which LOD) and `space objects inspect <namespace:path>` (everything the catalog and planner
     know about one key, including the pinned generation and that object's cell). `VoidcraftBootstrap` supplies
     them. All four sit behind the existing flag and permission level 4.
- [ ] **Step 5: Run the bootstrap tests and the whole build.**
  Run: `./gradlew build`
  Expected: BUILD SUCCESSFUL, including `checkFormat`, `checkArchitectureSources`, `checkArchitectureBytecode`.
- [ ] **Step 6: Commit.**

```bash
git add modules/voidcraft-bootstrap modules/voidcraft-adapter-fabric
git commit -m "Issue #38: strict content files, the default pack, and the runtime wiring"
```

---

### Task 9: The pure sky scene

**Files:**
- Create: `M/voidcraft-client/.../client/space/SkyScene.java`, `SkyDraw.java`, `Starfield.java`,
  `SkyPalette.java`, `SkySettings.java`
- Test: `M/voidcraft-client/src/test/java/dev/voidcraft/client/space/SkySceneTest.java`, `StarfieldTest.java`,
  `SkyPaletteTest.java`

**Interfaces:**
- Consumes: `SkyProjection`, `CelestialProjection`, `AccessibilityConfig` (existing, in
  `voidcraft-client`), `ContentRandom.mix`.
- Produces:

```java
public record SkySettings(boolean fancy, boolean secondaryPass, double pixelAngleRadians,
        boolean motionReduced, boolean flashReduced, boolean colorSafePalette) {
    public static SkySettings from(AccessibilityConfig accessibility, boolean fancy,
            boolean secondaryPass, double verticalFovRadians, int viewportHeightPixels);
}
public sealed interface SkyDraw {
    record Point(WorldVector direction, double radiusRadians, int rgb, float alpha, boolean twinkle) implements SkyDraw { }
    record Disc(WorldVector direction, double radiusRadians, int rgb, float alpha, boolean glow,
            Optional<WorldVector> lightDirection) implements SkyDraw { }
}
public final class SkyScene {
    public record Frame(List<SkyDraw> draws, int starCount, int dustCount, int bodyCount) { }
    public static Frame build(SkyProjection sky, SkySettings settings, long clientTick);
}
public final class Starfield {
    public static final long SEED = 0x5EED_0F_5BACEL;
    public static List<SkyDraw.Point> generate(int count);   // deterministic, unit directions
}
public final class SkyPalette {
    public static int rgbOf(SkyAppearance appearance, boolean colorSafe);
}
```

**Rules.** Star count: 2,400 fancy, 800 fast or secondary pass. Dust points per `FIELD` entry:
`clamp(round(angularRadius / 0.0004), 24, fancy ? 600 : 200)`, never more than 600 in total per frame, the
directions `normalize(u + tan(a) * r * (cos t, 0, sin t))` with `r = sqrt(unit)` and `t = 2 * pi * unit` drawn
from `ContentRandom.mix` seeded by the entry's key string hash. An `IMPOSTOR` becomes a `Point` of radius
`max(angular, 0.75 * pixelAngleRadians)`. A `SHELL` or `NEAR_FIELD` becomes a `Disc` of radius
`max(angular, 0.75 * pixelAngleRadians)`, with `glow` true for `STAR`, and `lightDirection` the direction of the
nearest `STAR` entry when the entry is not itself a star. An omitted projection yields only stars. Twinkle
is off when `motionReduced` or `flashReduced`. A frame never exceeds 3,200 draws in total. The output
for a given input is identical on every call, and large-coordinate safety is by construction: only unit
directions and angles exist.

- [ ] **Step 1: Write the failing tests.**
  - `SkySceneTest`: an omitted sky builds only stars; one entry per LOD builds a `Point`, a `Disc`, a `Disc`;
    a tiny angular radius is raised to `0.75 * pixelAngleRadians`; a `STAR` disc has `glow`, and a `PLANET`
    disc's `lightDirection` equals the star's direction; a sky with no star gives an empty `lightDirection`;
    `FIELD` entries add dust `Point`s whose count follows the formula and whose directions, scaled to a
    distance and tested against the plane `y = CENTRE_Y`, lie within 1e-6 of the horizontal disc (reuse the
    construction in `ContentInterestTest.DustGeometry`); the total never exceeds 3,200; `build` twice gives equal
    frames; `fancy` gives more stars than fast and `secondaryPass` gives the fast count; reduced motion or
    reduced flash turns every twinkle off; a `colorSafePalette` setting changes the colours; an
    entry at `1e-9` radians is not drawn (the server already omits it, and the scene must not resurrect it).
  - `StarfieldTest`: `generate(n)` returns exactly `n` unit directions, is deterministic, is roughly uniform
    (the mean of each axis is within 0.05 of zero over 2,400 points and each octant holds between 10 and 15
    percent), and brightness values are in `(0, 1]`.
  - `SkyPaletteTest`: every `SkyAppearance` has a colour, no two appearances share a colour, and the
    colour-safe palette differs from the default for the appearances that depend on red against green.
- [ ] **Step 2: Run to confirm failure.**
  Run: `./gradlew test --tests 'dev.voidcraft.client.space.*'`
  Expected: FAIL to compile.
- [ ] **Step 3: Implement**, with no `net.minecraft`, `com.mojang`, `net.fabricmc` or lwjgl import in
  `voidcraft-client`.
- [ ] **Step 4: Run.**
  Run: `./gradlew test --tests 'dev.voidcraft.client.space.*' && ./gradlew checkArchitectureSources`
  Expected: PASS.
- [ ] **Step 5: Commit.**

```bash
git add modules/voidcraft-client
git commit -m "Issue #38: pure SkyScene turns a projection into draw primitives"
```

---

### Task 10: The Fabric sky renderer

**Files:**
- Create: `M/voidcraft-adapter-fabric-client/.../client/space/SpaceSkyRenderer.java`
- Modify: `VoidcraftClientBootstrap.java` (one `SpaceSkyRenderer.registerAll()` line, before the log string at
  lines 220 to 224, which `scripts/client-smoke.sh` asserts and which must not change)
- Test: none that runs a game; the pure logic is Task 9's, and class loading is checked by
  `scripts/client-smoke.sh`.

**Interfaces:**
- Consumes: `SkyScene.build`, `SkyProjectionClientState.current()`, `AccessibilityHolder.get()`,
  `RenderPass.secondary()`, `SpaceDimension.LEVEL`.
- Produces: `SpaceSkyRenderer.registerAll()`, which calls
  `DimensionRenderingRegistry.registerSkyRenderer(SpaceDimension.LEVEL, SpaceSkyRenderer::render)`.

**Rules (ADR-0060 D3, D8, D10).**
- `render(WorldRenderContext)` returns at once when `context.world()`, `context.matrixStack()` or
  `context.camera()` is null.
- It reads the projection from `SkyProjectionClientState.current()`, builds a frame, and emits each draw as
  vertices whose positions are the unit direction times `SKY_RADIUS = 100.0` **in `double`, cast to `float` only
  at emission**, with no `PoseStack.translate`. The camera position is never added: the sky is at infinity.
- `Point` is a small camera-facing quad, `Disc` a 24-segment triangle fan, both in a plane tangent to the sphere
  built from the direction and a stable up vector (use world up unless the direction is within 1e-3 of it, then
  use +x).
- State: `RenderSystem.enableBlend()`, additive `blendFunc(SRC_ALPHA, ONE)`, `depthMask(false)`,
  `disableCull()`, `setShader(GameRenderer::getPositionColorShader)`; every change is restored in a `finally`.
- It keeps **no per-camera cache**: a registered sky also runs inside the viewscreen's nested hull-camera pass.
  When `RenderPass.secondary()` is true it uses the reduced star count.
- `fancy` is `Minecraft.getInstance().options.graphicsMode().get() != GraphicsStatus.FAST`.
- A twinkle, when allowed, is `0.85 + 0.15 * sin(clientTick * 0.07 + index)` applied to alpha.
- A throw inside `render` is caught, counted, logged once at WARN and skipped, so a bad frame cannot take the
  client down.
- It returns without drawing when the projection is omitted **and** the player's level is not
  `SpaceDimension.LEVEL`; the hook is registered for that dimension only, so this is a guard, not the mechanism.

- [ ] **Step 1: Implement `SpaceSkyRenderer`** to the rules above, following `ShieldFieldRenderer`'s structure
  (geometry first, then one `Tesselator` begin and end per primitive family, teardown in `finally`).
- [ ] **Step 2: Register it** in `VoidcraftClientBootstrap`.
- [ ] **Step 3: Compile and run the architecture gates.**
  Run: `./gradlew classes clientClasses checkArchitectureSources checkArchitectureBytecode verifyClientOnlyPackaging`
  Expected: BUILD SUCCESSFUL.
- [ ] **Step 4: Run the client smoke**, which must still print its three required log strings and reject any
  class-loading failure.
  Run: `bash scripts/client-smoke.sh`
  Expected: exit 0.
- [ ] **Step 5: Commit.**

```bash
git add modules/voidcraft-adapter-fabric-client
git commit -m "Issue #38: Fabric sky renderer registered through DimensionRenderingRegistry"
```

---

### Task 11: Documentation and the dedicated-server assertion

**Files:**
- Create: `docs/space-content.md`
- Modify: `docs/dev-commands.md`, `AGENTS.md`, `docs/decisions/0025-...md` (one status line),
  `scripts/dedicated-server-smoke.sh`

- [ ] **Step 1: Write `docs/space-content.md`.** Sections: what a content pack is; the file format with the
  example above and every field's bounds; **why the default pack's coordinates are where they are** (the
  Cradle Field's rationale exactly as stated in Task 8, including that it is ship-scale and not reachable by a
  player on foot); the operational caps and their ceilings (ADR-0108 D12); how the
  default pack and the operator file combine and that saved-only registry entries are retained (so a body
  removed from a pack stays in existing worlds, and why); the generation pin and what an unsupported generation
  does; reload; every diagnostic command with sample output; the slab limit; and the honest gaps.
- [ ] **Step 2: Add the commands to `docs/dev-commands.md`** and a short pointer to `AGENTS.md` under
  "Developer tooling", as that file requires.
- [ ] **Step 3: Add one line to ADR-0025's status** pointing to ADR-0108 as the consumer, and nothing else.
- [ ] **Step 4: Extend `scripts/dedicated-server-smoke.sh`** to assert the log contains the line
  `Voidcraft space content:` with `refused=0`, and to fail with a clear message when it is absent.
- [ ] **Step 5: Run the format and smoke gates.**
  Run: `./gradlew checkFormat && bash scripts/dedicated-server-smoke.sh`
  Expected: PASS.
- [ ] **Step 6: Commit.**

```bash
git add docs AGENTS.md scripts/dedicated-server-smoke.sh
git commit -m "Issue #38: space content documentation and the dedicated-server content assertion"
```

---

### Task 12: Live single-client run

**Files:**
- Create: `scripts/space-content-smoke.sh`, `verification/issue-38-space-content/README.md`,
  `verification/issue-38-space-content/SpaceContentWitness.java.txt`
- Evidence output: `verification/issue-38-space-content/pr1/` (logs, `summary.txt`, screenshots)

**Interfaces:** Follows `scripts/shield-boundary-tnt-smoke.sh` for the local pattern (own Xvfb display, a
dedicated server fed from a console pipe, one client with `--quickPlayMultiplayer 127.0.0.1:<port>`, a harness
copied into the client source tree and restored on exit by a `trap`, and a previous-harness-still-installed
guard) and `SpaceWitness.java.txt` for the verbs. The witness file is a `.java.txt`, never committed as
`.java`.

- [ ] **Step 1: Write the witness and the script.** The witness gains the verbs `sky` (prints the count of
  entries by `CelestialKind`, the `truncated` count and the revision), `starcheck` (counts non-black pixels in
  the sky region of the framebuffer), and `shot <name>`. The script, on a fresh world:
  1. boots the dedicated server with `-Dvoidcraft.devCommands=true` and asserts the
     `Voidcraft space content:` line with `refused=0`;
  2. joins one client, op's it, and teleports it with `/execute in voidcraft:space run tp <name> 150000 128 0`;
  3. waits for the first sky and **asserts**: at least one `FIELD` entry (a belt segment) or `ASTEROID`
     entry is present and `STAR` is present;
  4. teleports to `149400 128 0` (just outside the Cradle region's rim at 3,000 m from its centre at
     150,000) and asserts a `FIELD` entry whose angular radius is close to `atan(3000 / 600)`, then to
     `150000 128 0` (inside) and asserts the aggregate is gone and `ASTEROID` entries are present, each within
     4,000 m of the player by the server's `/voidcraftdev space objects near 4000`;
  5. takes screenshots at the three positions and asserts each has a pixel variance above a recorded floor and
     that the three differ from each other;
  6. asserts the client log has no `Exception in thread "Render thread"` and no `SpaceSkyRenderer` WARN;
  7. stops the server cleanly, starts it again on the same world, rejoins, and asserts the same keys appear
     in `objects near 4000` before and after the restart, and that `space-objects.dat` still pins generation 1;
  8. writes `summary.txt` with every assertion as `PASS` or `FAIL` and exits non-zero on any `FAIL`.
  State plainly in the README that the clients run under Xvfb with software GL, that frame times from it mean
  nothing for a player's hardware and are not recorded, and that the Opus-reviewed evidence for slice 4 runs on
  the R710 reference server.
- [ ] **Step 2: Run it.**
  Run: `bash scripts/space-content-smoke.sh`
  Expected: `summary.txt` all `PASS`, exit 0. Commit the screenshots and summary.
- [ ] **Step 3: Look at the screenshots yourself** and describe what a player sees. If the sky is not
  convincing (a flat disc where a sphere is expected, dust in the wrong place, a black sky), fix the scene or
  the renderer and rerun. Record the description in the README.
- [ ] **Step 4: Commit.**

```bash
git add scripts/space-content-smoke.sh verification/issue-38-space-content
git commit -m "Issue #38: a live single-client run asserts the sky, the aggregate-to-individual hand-off and restart identity"
```

---

### Task 13: Verify, review, fix, push, open the PR

**Files:** none new.

- [ ] **Step 1: Run the full verification and keep the output.**
  Run: `./gradlew build --console=plain 2>&1 | tail -40`
  Expected: BUILD SUCCESSFUL. Then, each expected to exit 0:
  `./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins checkLifecycleEvidence checkForceEvidence`,
  `bash scripts/dedicated-server-smoke.sh`, `bash scripts/client-smoke.sh`,
  `bash scripts/space-content-smoke.sh`.
  If any fails, fix the cause and rerun the whole list. Do not proceed on a partial pass.
- [ ] **Step 2: Dispatch exactly one Opus 5.5 reviewer** (Agent tool, `model: "opus"`) with the diff
  (`git diff origin/main...HEAD`), ADR-0108, `AGENTS.md`, and this plan's Review Focus. Its brief: find
  correctness, authority, boundedness, determinism and compatibility defects; verify claims by running the
  code; report each finding with a failing scenario. It must not edit files.
- [ ] **Step 3: Fix every finding**, adding a failing test first for each real defect, then rerun Step 1
  entirely. A finding that is wrong is answered in writing with the evidence, not ignored. Record each
  finding and its disposition in the PR description.
- [ ] **Step 4: Push and open the PR into `main`.**

```bash
git push -u origin issue-38-space-environment
gh pr create --base main --head issue-38-space-environment \
  --title "Issue #38 (1/4): data-driven space content, versioned placement, sky renderer" \
  --body-file /tmp/claude-1000/-home-kihi2024/3885bfed-533f-4eb7-b7cb-cbc268a7c7d8/scratchpad/pr1-body.md
```

  The body follows `.github/pull_request_template.md`, says **"Part of #38"** and not "Closes", lists the exact
  commands and results of Step 1, the reviewer's findings and dispositions, and the measurements this slice
  can honestly give (cells visited, cache hit rate, packet bytes at the worst case) while stating that the
  budget validation is slice 4's. Credit the session link as the repository's attribution reminder requires.
- [ ] **Step 5: Gate on CI, not hope.**
  Run: `gh pr checks <number> --watch`
  Expected: every job passes (`Build, checks, and unit tests`, `Headless dedicated-server smoke`,
  `Issue 134 client smoke and hull evidence`, `Issue 267 shield-boundary live TNT`, `Repository integrity`).
  Pending and failing both mean "not yet": fix, push, and re-check. Do not merge on a partial result.
- [ ] **Step 6: Comment on the issue** with the PR link, tagging `@k2-tek`, only after review and CI are
  clean. State that this is slice 1 of 4 and what remains.
- [ ] **Step 7: Merge** with `gh pr merge <number> --squash`, and **do not close #38**: its scope is not
  covered until slice 4. Comment what is outstanding.
