# Taller `voidcraft:space` (Issue #415), Phase B Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development
> (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use
> checkbox (`- [ ]`) syntax for tracking.

**Goal:** `voidcraft:space` becomes 1,024 m tall (y -384 to 639, centred on y = 128), new worlds place block-built
content in that whole height under a new placement generation G2, and every world saved before the change loads
unchanged on generation G1 with its original 384 m band, which lies inside the taller dimension.

**Architecture:** `SlabBand` stops being a bag of constants and becomes an immutable record per placement
generation. The band is a pure function of the generation a world is pinned to, never read from the live
dimension, so a placement can never move because a dimension JSON changed. `ContentCatalog` is admitted under a
band and carries it; `ObjectPlanner` and `ContentInterest` read it from the catalog. The dimension type JSON
changes, a boot-time check proves the pinned band fits the dimension the server actually has, and a unit test
pins the one trap the measurements found (a second change to the dimension type can silently misread saved
heightmaps).

**Tech Stack:** Java 17 (JDK 17 only), Gradle 8.12 with Fabric Loom 1.10.5, JUnit 5, Gson (platform modules only),
Minecraft 1.20.1, Valkyrien Skies 2.4.11.

**Spec:** [`docs/decisions/0113-a-taller-space-dimension.md`](../../decisions/0113-a-taller-space-dimension.md)
(the decision and its evidence), [`docs/decisions/0109-space-content-framework.md`](../../decisions/0109-space-content-framework.md)
D2, D4, D7, D8 (identity, placement, the slab, the pin). Read both first. The evidence is
[`verification/issue-415-taller-space/`](../../../verification/issue-415-taller-space/README.md).

## Global Constraints

- **JDK 17 only.** `export JAVA_HOME=/home/kihi2024/.local/jdks PATH=/home/kihi2024/.local/jdks/bin:$PATH` before every
  Gradle command. The shell default is JDK 21, which fails `:remapJar` with a misleading lwjgl conflict.
- **No new dependency, no `--write-locks`, no change to `gradle/verification-metadata.xml`.**
- **Never push, open or edit a PR, merge, or file or edit a GitHub issue.** Commit locally. End every commit message
  (after a blank line) with `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>` and
  `Claude-Session: https://claude.ai/code/session_01Ujz9iwAjhrdDDcd1owo1aC`, passed with `git commit -F -`.
- **Never add a link to a new issue number to `VISION.md` or `docs/GITHUB_PROJECT_PLAN.md`** (CI requires exactly 69
  `issues/NNN` links across them) and do not edit those files for status.
- **Module edges (ADR-0002):** `model` uses nothing; `domain` uses `model`; `replication` and `persistence` use `model`,
  `contract`, `domain`; `bootstrap` uses everything. Inward modules (`model`, `contract`, `domain`, `application`,
  `persistence`, `replication`, `diagnostics`, `adapter-fake`) name no Gson, no slf4j and no `net.minecraft`, and compile
  with `-Werror -Xlint:all`. `voidcraft-bootstrap` may not import `net.minecraft.network`.
- **Format (`checkFormat`):** Java and Gradle lines at most 120 columns, no tabs, UTF-8, LF, no trailing whitespace, a
  final newline on every text file under `modules`, `scripts`, `docs`.
- **`SpaceFaultCode` is append-only and written by ordinal.** A new constant needs a producer and a line in
  `SectorLayoutTest`'s pinned list.
- **No placeholder classes, enum constants, fields or config keys that nothing produces or reads.**
- **Test commands.** Inward module: `./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.content.*'`.
  Platform modules are source roots of the root project: `./gradlew :test --tests 'dev.voidcraft.bootstrap.space.*'`.
  Always `:test`, never bare `test`. Always quote `--tests`. Redirect long output to a file and read its tail.
- **G1 does not change.** `ContentRandom`, `ObjectPlanner`'s arithmetic for generation 1 and
  `ObjectPlannerTest.Pinned.g1PlansThese` are frozen. If any G1 test needs its expected value edited, stop: the
  change is wrong.
- **Rulings to record in the ledger** (`Ruling: GAMEPLAY-VALUE <what> = <value> because <why>, cost if wrong <...>`):
  the dimension's height 1,024 m and its centre y = 128 (ADR-0113 D1), generation 2's object radius ceiling of 320 m
  (D4). Both are the ADR's values; the ledger records them for the orchestrator's list.
- **The sky and projected content never depend on the live dimension's height.** They depend on the pinned
  generation's band. No coordinate or height is added to any packet.

## Review Focus

Failure modes the spec implies that no happy-path test exercises, most likely first. Each has a test in the task
named.

1. **A saved G1 world's objects move.** Slice 1's classes printed twelve digests over 3,600 cells each
   (`verification/issue-415-taller-space/results/g1-digest.txt`); the new code must print the same twelve through
   `ObjectPlanner`, and the committed pre-change world must report the same objects near the Cradle Field.
   (Task 2, `ObjectPlannerTest.Bands.g1DigestsMatchSliceOne`; Task 5, `space-taller-migration-smoke.sh`.)
2. **A G1 world accepts content only a taller band can hold.** A curated rock legal in G2 and not in G1 is refused in
   a G1 world with the reason naming generation 1's band; a type with a radius over G1's ceiling likewise.
   (Task 2, `ContentCatalogTest.Bands`.)
3. **A later change to the dimension type silently corrupts heightmaps.** Heights 1,024 to 2,047 pack to 52 longs at 11
   bits and 2,048 to 4,064 pack to 52 longs at 12 bits: the length matches, the width does not, and the stored
   heights are misread without a warning (measured: a column that is truly 952 reads 444). A test fails when a new
   type packs to the same length as any earlier one. (Task 4, `SpaceDimensionTypeTest.savedHeightmapsCannotBeMisread`.)
4. **The pinned band does not fit the dimension the server has** (a rollback, an edited datapack, a hand-built
   world). The server says so at boot and refuses, by a named fault, rather than clamping or placing blocks where none
   can exist. (Task 1, `SlabBandTest.Fit`; Task 4, `SpaceBandReportTest`.)
5. **An observer at the old limits.** At y = 319, 320, 321 and -64, -65 a G1 world answers exactly as slice 1 did and a
   G2 world answers for its own band. (Task 2, `ContentInterestTest.Bands`.)
6. **The pin.** A world with no `space-objects.dat` is pinned to the latest generation (2); a file that says 1 stays 1;
   one that says a generation this build lacks turns procedural placement off, keeps curated objects, and admits
   them against the narrowest band. (Task 3, `SpaceSkyServiceContentTest.Bands`.)
7. **Slice 2's merge.** Slice 2 reads `SlabBand.MIN_Y`, `HEIGHT`, `MAX_Y_EXCLUSIVE`, `CENTRE_Y` and
   `EDGE_MARGIN_METRES`. Phase B removes them on purpose so every such read fails to compile and is edited to read the
   world's band. (Task 7.)

## Trial run of this plan (Phase A, in a scratch copy)

Tasks 1 to 5 were applied exactly as written to a scratch copy of slice 1's head `a99b2040` (a `git archive` extracted outside the worktree, so nothing under `modules/`
changed here), to find what in the plan was wrong before anyone relied on it. What it found, all fixed in this text: `ContentRandomTest.generations` asserts that only generation 1
exists and had to be deleted; the planner's new band check makes a G2 planner over a G1 catalog an error, so `ObjectPlannerTest.generations` needs a G2 catalog; `ObjectGeneration`'s
old `isSupported` had to be replaced, not added beside; fifteen lines in the plan's own snippets were over 120 columns; the smoke's log parser had to accept the development
environment's `[time] [thread/LEVEL] (logger) text` lines as well as the packaged server's `: text`; and `SpaceSkyService` needs its import. With those fixed:

| Check | Result on the scratch copy |
|---|---|
| `./gradlew build --console=plain` (every gate: format, both architecture checks, pins, all tests) | `BUILD SUCCESSFUL`, 7,194 tests, 0 failures |
| `ObjectPlannerTest.Bands.g1DigestsMatchSliceOne` | passes: slice 1's twelve digests reproduce through the new code |
| mutation: `planCell` reads `SlabBand.G1`; `ContentInterest.aggregate` reads `SlabBand.G1`; the type-ceiling check removed; the planner's band check removed | each fails the new test the plan names (`g2UsesItsBand`, `g2AtTheOldLimits`, `typeCeilingIsPerBand`, `bandMustMatchTheGeneration`) |
| `scripts/dedicated-server-smoke.sh` with the plan's two assertions | PASS; the log shows `generation=2 fingerprint=67a1638ec04c4a2b` (the same fingerprint as generation 1) and `Voidcraft space band: generation=2 y=-384..639 (1024 m) dimension y=-384..639 fits=true` |
| `scripts/space-taller-migration-smoke.sh` on the committed fixture | **23 of 23** |
| the same smoke with the dimension JSON put back to 384 m (mutation) | 18 of 23: the band-fits line, the two new-space placements, the heightmap line and the restart check fail |

Not run in either trial, and so still to be proved in Phase B: Task 6 (the documents), `./gradlew build` and `scripts/dedicated-server-smoke.sh` on slice 2's tree, `scripts/space-content-smoke.sh` (needs a real client; slice 2's
realization smoke, below, is the live client run that was made), and the review.

### Second trial: Tasks 1 to 5 and 7 on slice 2's tip

Slice 2 had moved, so the same exercise was repeated on `git archive 045e7e87` of `issue-38-slice-2` (the tip when it was done; the sites were re-checked unchanged at `69ec9c05`). Tasks 1, 3 (production and the
persistence tests), 4, 5 and 7 were applied as written; Task 2's production edits and every migration command were applied; Task 2's and Task 3's *new* test classes were proved on slice 1's head in the first trial
and not re-typed here. It found, all fixed above: `ObjectState` is in the model module and does not compile without Task 1's edit; `PlacementJob` ends with a `Mode`; `ActivationManager.update` has two direct test callers; the
cause report names every cause so `SpaceActivityReportTest` needs one more `=0`; the object-state codec writes schema 2 on the merged tree; the default pack is different (so the smoke needs a recorded control);
`ContentType` has a seventh component; and ten lines went past 120 columns.

| Check | Result on slice 2's tip with the edits |
|---|---|
| `./gradlew test --rerun-tasks` | `BUILD SUCCESSFUL`, **7,565 tests, 0 failures** (root 2,602; domain 1,976; model 1,423; replication 417; adapter-fake 353; build-tools 245; persistence 223; application 139; contract 124; diagnostics 63) |
| mutation: the guard's `if (!bandHeld)` disabled | `a generation 2 object is deferred ...` fails |
| mutation: `BudgetedPlacer.Job` and `StructureAudit` read `SlabBand.G1`'s bounds | the generation 2 placer test and the generation 2 audit test both fail |
| `./gradlew checkFormat` | ten over-length lines (listed in Task 2), none in main |
| `H415_CONTROL=1 scripts/space-taller-migration-smoke.sh`, then `scripts/space-taller-migration-smoke.sh` | control recorded (`types=3 ... fingerprint=706fe679eb99de9d`, 61 objects); the migration smoke **23 of 23** (21 of 23 without the control: slice 2's pack, not the dimension) |
| `SPACE_REALIZATION_DISPLAY=:99 scripts/space-realization-smoke.sh` (slice 2's own, real client) | 64 of 65; the one failure is the smoke at that commit predating slice 2's own review fix I4 (see Task 7) |

The trial ran `test`, `checkFormat` and the two smokes above; it did not run `./gradlew build` (the architecture and pin gates are proved by the first trial only) or
`scripts/dedicated-server-smoke.sh` (its edit was made and its pattern read, but it was not run on slice 2's tree).

## Slice 2 merge notes (read this before Task 0)


> **Phase B ran on the merged tree (`835e11d5`, PR #453), after slice 2's three review rounds.** What the merge changed in this plan's sites, all verified by compiling: the same 14 production reads of
> the removed constants, at `ActivationManager.java:484` (`touch`), `BudgetedPlacer.java:237-238`, `StructureAudit.java:70`, `ObjectState.java:46-48`, `ContentCatalog.java:192, 242-243`,
> `ContentInterest.java:343, 345`, `ObjectPlanner.java:112-113`; `ActivationManager.tick(tick, players, hulls, everyone, world)` calls `update` inside a `try` (so `update` gains the `RealizationWorld` and asks
> `holdsBand` once per pass, line 288); the job is built at line 708; `SpaceSkyService` admits at 379 and audits at 765; `RealizationWorld.isAir` is new, and the test fake's hard-coded `y >= -64 && y <= 319`
> there becomes `minY`/`maxYExclusive`; `ObjectsPin` has a `durable` flag (`new ObjectsPin(42L, 2, true)`); `ActivationCause` ends with more constants than `OCCUPIED`, and `BAND_NOT_IN_DIMENSION` is appended after
> the last; the default pack is slice 2's (`types=3 ... curated=3`), so the migration smoke records its own control. Slice 3 (in review, not merged) also edits `ObjectState` consumers,
> `SpaceObjectsSnapshot` (schema 3), `ContentLimits`, `ContentType`, `Blueprints.refusal`, `ObjectStateTable`, `ContentInterest`, docs and scripts, so every edit here is the smallest mechanical one in those files.

Phase B starts after Issue #38's slice 2 has merged, because both touch `SlabBand`. **What slice 2 actually built**, read from
branch `issue-38-slice-2` at `045e7e87`, and the same sites and signatures re-checked unchanged at `69ec9c05` apart from line numbers (read-only; re-run the `git grep` in Task 0 on the merged tree, because slice 2 was still
under review when this was written). It reads the five constants at these sites, and nowhere else outside tests:

| Slice 2 site | What it does with the slab | Phase B edit |
|---|---|---|
| `ContentCatalog.java:192, 242-243` (slice 1's sites, moved) | Region sector lookup; a curated object's `y` range | `band.centreY()`, `band.lowestCentreY(r)`, `band.highestCentreY(r)` (Task 2) |
| `ObjectPlanner.java:112-113`, `ContentInterest.java:343-345` | An object's `y` range; the plane and thickness of a region's disc | the same, from `catalog.band()` (Task 2) |
| `domain/content/BudgetedPlacer.java:185-186` (`Job` constructor) | Clamps a job's box to `[MIN_Y, MAX_Y_EXCLUSIVE - 1]`: a safety net that never places outside the slab | `PlacementJob` gains a `SlabBand band` component, which `ActivationManager` fills from `catalog.band()`; the clamp reads `spec.band().minY()` and `spec.band().maxYExclusive() - 1` (Task 7) |
| `domain/content/StructureAudit.java:70` | An audit counts only cells inside the slab | the audit takes the band (`ActivationManager` passes `catalog.band()`) (Task 7) |
| `domain/content/ActivationManager.java:417` (`touch`) | A search radius `MAX_RADIUS_METRES + 2 + SlabBand.HEIGHT` for planned objects near a changed block | `catalog.band().height()`; the manager already holds `catalog` from `install(ContentCatalog)` (Task 7) |
| `model/content/ObjectState.java:46-48` | **A durable record refuses a `centreY` outside `[MIN_Y, MAX_Y_EXCLUSIVE)` by throwing**, and `SpaceObjectsCodec` builds it on decode | validate against the widest band: `SlabBand.widest()` (G2), so a G2 world's record is not read as corrupt; the world's own band is enforced where the state is applied (Task 7). Without this edit every G2 object below y -64 or above 319 makes the file unreadable |
| `ContentTypeTest`, `ContentInterestTest`, `ObjectPlannerTest` (slice 1's sites plus slice 2's, about 25 reads) | Tests | `SlabBand.G1.<accessor>()` (generation 1 is what each was written against) |

Not a `SlabBand` read but the same dependency, and **new in slice 2**:

- `RealizationWorld` (model) has no height in it, and `SpaceRealizationWorld` (adapter-fabric) skips any cell for which
  `level.isOutsideBuildHeight(pos)` is true: **in a dimension shorter than the band it silently drops blocks**, which is exactly the failure
  `BAND_NOT_IN_DIMENSION` exists to make loud. Phase B adds `boolean holdsBand(SlabBand band)` to `RealizationWorld`, implemented in
  `SpaceRealizationWorld` as `band.containedIn(level.getMinBuildHeight(), level.getMaxBuildHeight())`, and `ActivationManager` asks it
  before it admits an activation and defers with a new `ActivationCause.BAND_NOT_IN_DIMENSION` (it needs a producer, and this is it) when it is false (Task 7).
- `Blueprints.of`, `RockBlueprint`, `StationDesign` and `CuratedObject` refuse a radius over `ContentType.MAX_RADIUS_METRES`. The constant becomes 320 (D4), so
  they accept radii slice 2 never built. Phase A measured them (`verification/issue-415-taller-space/results/blueprint-ceiling.txt`): a blueprint is arithmetic on a cell, so
construction is under a millisecond and under 0.2 MB at 320 m, and a cell costs 6 to 27 ns; a radius-320 rock is a 191 million cell box holding about 65 million blocks (**about 31,800 ticks, 26 minutes, at
2,048 blocks a tick**), and a radius-320 station or derelict is a 119 million cell box holding about 100,000 blocks but taking **about 7,200 ticks (6 minutes) to examine** at 16,384 cells a tick. The placer
bounds work per tick, so nothing stalls a tick; what grows is the time to finish. Task 7 re-runs the measurement on the merged tree (the rock blueprint changed after the measurement: slice 2's review
replaced its ore depth test by a 7 by 7 by 7 clearance test, `RockBlueprint.buried`) before the ceiling is accepted.
- **Differences from slice 1's head that change the plan's snippets** (found by applying Task 1 to slice 2's tip): `ContentType` has a seventh component, `OptionalLong
  activationRangeMetres`, so the two `new ContentType(...)` calls in the plan's Task 2 tests carry `, OptionalLong.empty()` (written below for slice 2's tree; drop it on slice 1's, and import `java.util.OptionalLong`); `SpaceFaultCode` ends with `RADIUS_BELOW_CLASS_MINIMUM`;
  `ObjectGeneration` has `generationOf` and a `GENERATED` pattern; `ObjectState` is in the model module (Task 1); `PlacementJob` ends with a `Mode mode`, not a `fillLoot` flag;
  `StructureAudit.audit` is called from `SpaceSkyService.java:752`.
- `ObjectGeneration.generationOf(key)` and `ObjectStateTable` (slice 2) keep a state keyed by a generation the build does not implement. Generation 2 becomes
  implemented, so G2 states apply; the existing "unsupported generation is kept, not applied" test must move to generation 3.

**Phase B deletes the five constants** and does not keep aliases: an alias with G1's values would compile in slice 2's code and silently confine a G2 world's blocks to
384 m, which is the exact failure this issue exists to prevent, and with `-Werror -Xlint:all` a `@Deprecated` alias would fail the build anyway. Every use is rewritten by this
table, where `band` is the world's band:

| Old | New | Where `band` comes from |
|---|---|---|
| `SlabBand.MIN_Y` | `band.minY()` | code holding a `ContentCatalog`: `catalog.band()`; code holding a `PlacementJob`: `job.band()`; code holding only the pin: `SlabBand.forGeneration(pin.generation()).orElseGet(SlabBand::narrowest)`; a test of generation 1: `SlabBand.G1`; a record that cannot know its world (`ObjectState`): `SlabBand.widest()` |
| `SlabBand.HEIGHT` | `band.height()` | same |
| `SlabBand.MAX_Y_EXCLUSIVE` | `band.maxYExclusive()` | same |
| `SlabBand.CENTRE_Y` | `band.centreY()` | same |
| `SlabBand.EDGE_MARGIN_METRES` | `band.edgeMarginMetres()` | same |
| `MIN_Y + radius + EDGE_MARGIN_METRES` and `MAX_Y_EXCLUSIVE - radius - EDGE_MARGIN_METRES` | `band.lowestCentreY(radius)` and `band.highestCentreY(radius)` | same |

A **curated object has generation 0**, so a realization must take its band from the world's catalog, never from `object.generation()`.

## File Structure

Create (`M` = `modules`):

| Path | Responsibility |
|---|---|
| `M/voidcraft-model/src/test/java/dev/voidcraft/model/content/SlabBandTest.java` | The two bands' values, containment, the generation lookup |
| `M/voidcraft-model/src/test/java/dev/voidcraft/model/content/ObjectGenerationTest.java` | Which generations a build implements |
| `M/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/space/SpaceBandReport.java` | The one-line boot report of band against dimension |
| `M/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/space/SpaceBandReportTest.java` | Its text, fitting and not |
| `M/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/space/SpaceDimensionTypeTest.java` | The shipped JSON agrees with the latest band, obeys 1.20.1's rules, and cannot misread saved heightmaps |
| `M/voidcraft-persistence/src/test/resources/space/pre-change-world/space-objects.dat` | The 36 bytes a pre-change world wrote |
| `scripts/space-taller-migration-smoke.sh` | A pre-change world on the new dimension, live, on a dedicated server |

Modify: `ObjectGeneration`, `SlabBand` (rewritten), `ContentType`, `SpaceFaultCode`, `ContentCatalog`,
`ObjectPlanner`, `ContentInterest`, `SpaceSkyService`, `SpaceRuntime`, `data/voidcraft/dimension_type/space.json`,
`SectorLayoutTest`, `ContentTypeTest`, `ObjectPlannerTest`, `ContentCatalogTest`, `ContentInterestTest`,
`SpaceInterestManagerTest`, `SpaceSkyServiceContentTest`, `SpaceObjectsPersistenceTest`, `scripts/dedicated-server-smoke.sh`,
`scripts/space-content-smoke.sh`, `docs/space-content.md`, `docs/decisions/0109-space-content-framework.md`,
`docs/decisions/0107-crew-in-space-weightlessness-vacuum-and-the-space-suit.md` (one line), `docs/dev-commands.md`,
`AGENTS.md`.

The exact edits Phase B makes, as a list the orchestrator can check the diff against:

1. `data/voidcraft/dimension_type/space.json`: `min_y` -64 to -384, `height` 384 to 1024, `logical_height` 384 to 1024.
2. `ObjectGeneration`: add `G2 = 2`, `LATEST = G2`, `isSupported` accepts 1 and 2.
3. `SlabBand`: constants removed; record `SlabBand(generation, minY, height, edgeMarginMetres, maxObjectRadiusMetres)`
   with `G1`, `G2`, `forGeneration`, `narrowest`, `widest`, `maxYExclusive`, `centreY`, `lowestCentreY`, `highestCentreY`,
   `containedIn`, `requireContainedIn`, `describe`.
4. `ContentType.MAX_RADIUS_METRES`: 128 to `SlabBand.G2.maxObjectRadiusMetres()` (320).
5. `SpaceFaultCode`: append `BAND_NOT_IN_DIMENSION`; reword `NOT_IN_SLAB`'s doc.
6. `ContentCatalog`: `admit(contents, layout, band)` and `admit(contents, layout, registryBodyKeys, band)` replace the two
   old overloads; `band()`; `empty()` uses `SlabBand.narrowest()`; a type over the band's ceiling and a curated object
   outside the band are refused `NOT_IN_SLAB` with the band described; the region sector lookup uses `band.centreY()`.
7. `ObjectPlanner`: `create` refuses a catalog admitted under another generation's band; `planCell` reads the band from
   the catalog; the unsupported-generation detail names both generations.
8. `ContentInterest.aggregate`: the plane and the thickness come from `catalog.band()`.
9. `SpaceSkyService.install`: admit under `SlabBand.forGeneration(pin.generation()).orElseGet(SlabBand::narrowest)`.
10. `SpaceRuntime`: boot check, `SpaceBandReport` log line, `bandFits()`, a `band:` line in `content status`.
11. Slice 2's sites (Tasks 1 and 7), each a read of a removed constant or a signature that gains the band:
    - `ObjectState` validates `centreY` against `SlabBand.widest()` (Task 1);
    - `RealizationWorld.holdsBand(SlabBand)`, implemented by `SpaceRealizationWorld` as `band.containedIn(level.getMinBuildHeight(), level.getMaxBuildHeight())`;
    - `ActivationCause.BAND_NOT_IN_DIMENSION` (last), produced by `ActivationManager.admit` when `world.holdsBand(catalog.band())` is false; `ActivationManager.update` takes the `RealizationWorld`;
      `touch` reads `catalog.band().height()`;
    - `PlacementJob` gains a final `SlabBand band`, set from `catalog.band()` where `ActivationManager` builds it; `BudgetedPlacer.Job` clamps to `spec.band()`;
    - `StructureAudit.audit(..., long maxCells, SlabBand band)`, called from `SpaceSkyService` with `catalog.get().band()`;
    - `Blueprints.refusal`'s message and Javadoc name `ContentType.MAX_RADIUS_METRES`, not 128.
12. Tests, scripts and docs as listed per task, including `scripts/space-taller-migration-smoke.sh` and the control it records on the merged tree
    (`H415_CONTROL=1 scripts/space-taller-migration-smoke.sh`, committed as `fixture-g1-384/control.json`).

---

### Task 0: Baseline, reconciliation with slice 2, and the three pins

**Files:**
- Read: `verification/issue-415-taller-space/results/g1-digest.txt`, `verification/issue-415-taller-space/fixture-g1-384/`

**Interfaces:**
- Produces: a recorded list of every `SlabBand` use in the merged tree (Step 2), and proof that the baseline is green
  and that the pre-change digest still reproduces from the merged slice-2 classes before any code changes.

- [ ] **Step 1: Rebase onto the merge of slice 2 and take the baseline**

```bash
cd /home/kihi2024/void/voidcraft-prime-issue-415
git fetch origin main
git rebase origin/main
export JAVA_HOME=/home/kihi2024/.local/jdks PATH=/home/kihi2024/.local/jdks/bin:$PATH
./gradlew build --console=plain > /tmp/issue415-baseline.log 2>&1; grep -E '^BUILD|Test.* > .*FAILED' /tmp/issue415-baseline.log
```

Expected: `BUILD SUCCESSFUL`. Record the test count (`grep -E 'tests completed' /tmp/issue415-baseline.log`).

- [ ] **Step 2: List every use of the constants that Phase B will remove**

```bash
git grep -n 'SlabBand\.' -- modules > /tmp/issue415-slabband-uses.txt; wc -l /tmp/issue415-slabband-uses.txt
git grep -n -E 'SlabBand\.(MIN_Y|HEIGHT|MAX_Y_EXCLUSIVE|CENTRE_Y|EDGE_MARGIN_METRES)' -- modules | cut -d: -f1 | sort | uniq -c
```

Keep the list. Slice 1 alone has uses in `ContentInterest`, `ObjectPlanner`, `ContentCatalog`, `ContentInterestTest`,
`ObjectPlannerTest` and `ContentTypeTest`; every file slice 2 adds to it is a file Task 7 edits. Also find the place
slice 2 starts realizing blocks (`git grep -n -i 'realiz' -- modules/*/src/main | head -30`) and note its name for Task 7.

- [ ] **Step 3: Reproduce the pre-change digest from the merged classes**

```bash
./gradlew compileJava --console=plain -q
verification/issue-415-taller-space/g1-digest.sh | tail -n +2 > /tmp/issue415-digest-now.txt
tail -n +2 verification/issue-415-taller-space/results/g1-digest.txt | diff - /tmp/issue415-digest-now.txt && echo DIGEST-SAME
```

Expected: `DIGEST-SAME`. If it differs, slice 2 changed generation 1's placement, which ADR-0109 D2 forbids: stop and
report.

- [ ] **Step 4: Run the fixture on the unchanged tree**

Run `scripts/dedicated-server-smoke.sh` (the baseline of the server boot), then record in the ledger that
`verification/issue-415-taller-space/fixture-g1-384/expected.json` exists. Nothing is committed in this task.

---

### Task 1: Model: generation 2, the band record, the ceiling and the fault

**Files:**
- Modify: `M/voidcraft-model/src/main/java/dev/voidcraft/model/content/ObjectGeneration.java`
- Rewrite: `M/voidcraft-model/src/main/java/dev/voidcraft/model/content/SlabBand.java`
- Modify: `M/voidcraft-model/src/main/java/dev/voidcraft/model/content/ContentType.java:28-33`
- Modify: `M/voidcraft-model/src/main/java/dev/voidcraft/model/space/SpaceFaultCode.java:178-194`
- Test: `SlabBandTest.java` (create), `ObjectGenerationTest.java` (create), `ContentRandomTest.java:82-90` (delete `generations`), `ContentTypeTest.java:46-53`,
  `M/voidcraft-model/src/test/java/dev/voidcraft/model/space/SectorLayoutTest.java:262-275`

**Interfaces:**
- Produces (exact):
  - `ObjectGeneration.G1 = 1`, `G2 = 2`, `LATEST = G2`, `static boolean isSupported(int)` (true for 1 and 2).
  - `public record SlabBand(int generation, int minY, int height, int edgeMarginMetres, long maxObjectRadiusMetres)`
    - `static final SlabBand G1` = `(1, -64, 384, 4, 128)`, `static final SlabBand G2` = `(2, -384, 1024, 4, 320)`
    - `static Optional<SlabBand> forGeneration(int)`, `static SlabBand narrowest()` (G1), `static SlabBand widest()` (G2)
    - `int maxYExclusive()`, `int centreY()` (`minY + height / 2`), `long lowestCentreY(long radius)`,
      `long highestCentreY(long radius)`, `boolean containedIn(int minBuildHeight, int maxBuildHeightExclusive)`,
      `SpaceResult<SlabBand> requireContainedIn(int, int)`, `String describe()`
  - `SpaceFaultCode.BAND_NOT_IN_DIMENSION(FaultClass.DEGRADED)`, last constant.
  - `ContentType.MAX_RADIUS_METRES = SlabBand.G2.maxObjectRadiusMetres()` (320).

- [ ] **Step 1: Write the failing tests**

`SlabBandTest.java`:

```java
package dev.voidcraft.model.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.SpaceResult;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** ADR-0113 D2, D3: a band belongs to a placement generation, and a generation's band never changes. */
class SlabBandTest {

    @Test
    @DisplayName("G1 is exactly what slice 1 shipped: y -64 to 319, 384 m, centre 128, margin 4, radius ceiling 128")
    void g1IsWhatSliceOneShipped() {
        SlabBand band = SlabBand.G1;
        assertEquals(ObjectGeneration.G1, band.generation());
        assertEquals(-64, band.minY());
        assertEquals(384, band.height());
        assertEquals(320, band.maxYExclusive());
        assertEquals(128, band.centreY());
        assertEquals(4, band.edgeMarginMetres());
        assertEquals(128L, band.maxObjectRadiusMetres());
        assertEquals(68L, band.lowestCentreY(128));
        assertEquals(188L, band.highestCentreY(128));
    }

    @Test
    @DisplayName("G2 is 1,024 m about the same centre: y -384 to 639, centre 128, margin 4, radius ceiling 320")
    void g2() {
        SlabBand band = SlabBand.G2;
        assertEquals(ObjectGeneration.G2, band.generation());
        assertEquals(-384, band.minY());
        assertEquals(1_024, band.height());
        assertEquals(640, band.maxYExclusive());
        assertEquals(128, band.centreY());
        assertEquals(320L, band.maxObjectRadiusMetres());
        assertEquals(-60L, band.lowestCentreY(320));
        assertEquals(316L, band.highestCentreY(320));
    }

    @Test
    @DisplayName("the two bands share a centre and G1 lies inside G2, so a G1 world fits a G2 dimension")
    void g1LiesInsideG2() {
        assertEquals(SlabBand.G1.centreY(), SlabBand.G2.centreY());
        assertTrue(SlabBand.G1.minY() >= SlabBand.G2.minY());
        assertTrue(SlabBand.G1.maxYExclusive() <= SlabBand.G2.maxYExclusive());
        assertTrue(SlabBand.G1.containedIn(SlabBand.G2.minY(), SlabBand.G2.maxYExclusive()));
    }

    @Test
    @DisplayName("every band holds an object of its own ceiling radius with its margins")
    void everyBandHoldsItsCeiling() {
        for (SlabBand band : List.of(SlabBand.G1, SlabBand.G2)) {
            assertTrue(2 * band.maxObjectRadiusMetres() + 2L * band.edgeMarginMetres() <= band.height(),
                    band.describe());
            assertTrue(band.lowestCentreY(band.maxObjectRadiusMetres())
                    <= band.highestCentreY(band.maxObjectRadiusMetres()), band.describe());
        }
    }

    @Nested
    @DisplayName("generation lookup")
    class Lookup {

        @Test
        @DisplayName("forGeneration answers for exactly the generations ObjectGeneration supports")
        void agreesWithObjectGeneration() {
            for (int generation = -2; generation <= 5; generation++) {
                assertEquals(ObjectGeneration.isSupported(generation), SlabBand.forGeneration(generation).isPresent(),
                        "generation " + generation);
            }
            assertEquals(Optional.of(SlabBand.G1), SlabBand.forGeneration(1));
            assertEquals(Optional.of(SlabBand.G2), SlabBand.forGeneration(2));
            assertEquals(SlabBand.forGeneration(ObjectGeneration.LATEST).orElseThrow(), SlabBand.G2);
        }

        @Test
        @DisplayName("the narrowest band is G1 and the widest is G2, and every band lies between them")
        void narrowestAndWidest() {
            assertEquals(SlabBand.G1, SlabBand.narrowest());
            assertEquals(SlabBand.G2, SlabBand.widest());
            for (int generation = 1; generation <= ObjectGeneration.LATEST; generation++) {
                SlabBand band = SlabBand.forGeneration(generation).orElseThrow();
                assertTrue(band.containedIn(SlabBand.widest().minY(), SlabBand.widest().maxYExclusive()));
                assertTrue(SlabBand.narrowest().containedIn(band.minY(), band.maxYExclusive()));
            }
        }
    }

    @Nested
    @DisplayName("fit against a dimension")
    class Fit {

        @Test
        @DisplayName("containedIn is exact at both ends")
        void exact() {
            assertTrue(SlabBand.G1.containedIn(-64, 320));
            assertFalse(SlabBand.G1.containedIn(-64, 319));
            assertFalse(SlabBand.G1.containedIn(-63, 320));
            assertTrue(SlabBand.G2.containedIn(-384, 640));
            assertFalse(SlabBand.G2.containedIn(-383, 640));
            assertFalse(SlabBand.G2.containedIn(-384, 639));
        }

        @Test
        @DisplayName("a G2 world on the old 384 m dimension is refused BAND_NOT_IN_DIMENSION, naming both ranges")
        void g2OnTheOldDimension() {
            SpaceResult<SlabBand> result = SlabBand.G2.requireContainedIn(-64, 320);
            assertFalse(result.isAvailable());
            assertEquals(SpaceFaultCode.BAND_NOT_IN_DIMENSION, result.fault().orElseThrow().code());
            String detail = result.fault().orElseThrow().detail().orElse("");
            assertTrue(detail.contains("generation 2") && detail.contains("-384") && detail.contains("639")
                    && detail.contains("-64") && detail.contains("319"), detail);
        }

        @Test
        @DisplayName("a G1 world fits the new dimension and the old one")
        void g1FitsBoth() {
            assertTrue(SlabBand.G1.requireContainedIn(-384, 640).isAvailable());
            assertTrue(SlabBand.G1.requireContainedIn(-64, 320).isAvailable());
        }
    }

    @Test
    @DisplayName("a band must be a dimension type Minecraft 1.20.1 accepts, and must hold its own ceiling")
    void invalidBandsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new SlabBand(3, -64, 1_000, 4, 100));
        assertThrows(IllegalArgumentException.class, () -> new SlabBand(3, -60, 384, 4, 100));
        assertThrows(IllegalArgumentException.class, () -> new SlabBand(3, -64, 2_112, 4, 100));
        assertThrows(IllegalArgumentException.class, () -> new SlabBand(3, -2_048, 1_024, 4, 100));
        assertThrows(IllegalArgumentException.class, () -> new SlabBand(3, -64, 384, 4, 190));
        assertThrows(IllegalArgumentException.class, () -> new SlabBand(0, -64, 384, 4, 100));
    }
}
```

`ObjectGenerationTest.java`:

```java
package dev.voidcraft.model.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ObjectGenerationTest {

    @Test
    @DisplayName("generations 1 and 2 are implemented, the newest is 2, and nothing else is")
    void supported() {
        assertTrue(ObjectGeneration.isSupported(ObjectGeneration.G1));
        assertTrue(ObjectGeneration.isSupported(ObjectGeneration.G2));
        assertEquals(ObjectGeneration.G2, ObjectGeneration.LATEST);
        for (int unsupported : new int[] {0, 3, 99, -1, Integer.MAX_VALUE}) {
            assertFalse(ObjectGeneration.isSupported(unsupported), "generation " + unsupported);
        }
    }
}
```

Delete `ContentRandomTest.generations` (its `@Test`, `@DisplayName` and method, lines 82-90): it asserts that only generation 1 exists, and `ObjectGenerationTest` replaces it.

Edit `ContentTypeTest.radiusCeiling` to:

```java
    @Test
    @DisplayName("the radius ceiling is the largest any band allows, and every band holds an object of its own ceiling")
    void radiusCeiling() {
        assertEquals(Math.max(SlabBand.G1.maxObjectRadiusMetres(), SlabBand.G2.maxObjectRadiusMetres()),
                ContentType.MAX_RADIUS_METRES);
        assertThrows(IllegalArgumentException.class, () -> type(6, ContentType.MAX_RADIUS_METRES + 1, 4_000));
        assertDoesNotThrow(() -> type(6, ContentType.MAX_RADIUS_METRES, 4_000));
        for (SlabBand band : new SlabBand[] {SlabBand.G1, SlabBand.G2}) {
            long diameterWithMargins = 2 * band.maxObjectRadiusMetres() + 2L * band.edgeMarginMetres();
            assertTrue(diameterWithMargins <= band.height(), band.describe());
        }
    }
```

(add `import static org.junit.jupiter.api.Assertions.assertTrue;` if absent).

In `SectorLayoutTest` append after the list's last entry (`"GENERATION_UNSUPPORTED"` on slice 1's head; slice 2 adds `"RADIUS_BELOW_CLASS_MINIMUM"` after it):

```java
                            "GENERATION_UNSUPPORTED",
                            // Issue #415: produced by SlabBand.requireContainedIn (ADR-0113 D3).
                            "BAND_NOT_IN_DIMENSION"),
```

- [ ] **Step 2: Run the new tests to verify they fail**

```bash
export JAVA_HOME=/home/kihi2024/.local/jdks PATH=/home/kihi2024/.local/jdks/bin:$PATH
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.content.*' --console=plain > /tmp/t1.log 2>&1; grep -E 'error:|^BUILD' /tmp/t1.log | head
```

Expected: `BUILD FAILED` with compile errors naming `SlabBand.G1`, `ObjectGeneration.G2`, `BAND_NOT_IN_DIMENSION`.
A test that cannot compile is not yet a RED run; Step 4 makes it one by mutation.

- [ ] **Step 3: Write the implementation**

`ObjectGeneration.java`: edit in place, leaving anything else in the class alone (slice 2 adds `generationOf` and a `GENERATED` pattern, which stay). Replace the `G1` doc comment and
the `LATEST` line with the three constants below, and `isSupported`'s body with the one below it:

```java
    /** The first placement algorithm: {@link ContentRandom}'s hash and the rules in ADR-0109 D4 over a 384 m band. */
    public static final int G1 = 1;

    /**
     * The same algorithm over the 1,024 m band of the taller dimension (ADR-0113). Its hash input carries the
     * generation, so every stream differs from G1's and a G2 key can never name a G1 object.
     */
    public static final int G2 = 2;

    /** The newest generation this build implements, and the one a new world is pinned to. */
    public static final int LATEST = G2;
```

```java
        return generation == G1 || generation == G2;
```

`SlabBand.java` (replace the whole file):

```java
package dev.voidcraft.model.content;

import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.SpaceResult;
import java.util.Optional;

/**
 * The vertical extent in which one placement generation puts block-built content (ADR-0109 D4, D7; ADR-0113).
 *
 * <p>A band belongs to a generation and never changes, because a generation's placement must be a pure function
 * of its inputs: the band is never read from the live dimension, so editing a dimension type cannot move an
 * object. What the dimension owes a band is containment, which {@link #requireContainedIn} checks at boot.
 *
 * <p>Both bands are centred on y = 128 (the middle of the 384 m range slice 1 shipped), so the plane a region's
 * disc is drawn in and the height Valkyrien Skies keeps a ship's shipyard blocks at do not move between them.
 *
 * @param generation the placement generation this band belongs to
 * @param minY the lowest block {@code y}
 * @param height the band's height in blocks
 * @param edgeMarginMetres the clear metres kept between an object's surface and the band's top and bottom
 * @param maxObjectRadiusMetres the largest radius an object placed in this band may have
 */
public record SlabBand(int generation, int minY, int height, int edgeMarginMetres, long maxObjectRadiusMetres) {

    /** Generation 1's band, as slice 1 shipped it: y -64 to 319. */
    public static final SlabBand G1 = new SlabBand(ObjectGeneration.G1, -64, 384, 4, 128);

    /** Generation 2's band: y -384 to 639, the dimension of ADR-0113. */
    public static final SlabBand G2 = new SlabBand(ObjectGeneration.G2, -384, 1_024, 4, 320);

    public SlabBand {
        if (generation < 1) {
            throw new IllegalArgumentException("a band belongs to a generation of at least 1, got " + generation);
        }
        // Minecraft 1.20.1's own limits for a dimension type, verified by booting each case (ADR-0113).
        if (height < 16 || height % 16 != 0 || minY % 16 != 0 || minY < -2_032 || (long) minY + height > 2_032) {
            throw new IllegalArgumentException("y " + minY + " with height " + height
                    + " is not a dimension type Minecraft 1.20.1 accepts");
        }
        if (edgeMarginMetres < 0 || maxObjectRadiusMetres < 1
                || 2L * maxObjectRadiusMetres + 2L * edgeMarginMetres > height) {
            throw new IllegalArgumentException("a band " + height + " m tall cannot hold an object of radius "
                    + maxObjectRadiusMetres + " m with " + edgeMarginMetres + " m margins");
        }
    }

    /**
     * @param generation a generation read from a save or a command
     * @return its band, or empty for a generation this build does not implement (and for 0, a curated object's)
     */
    public static Optional<SlabBand> forGeneration(int generation) {
        return switch (generation) {
            case ObjectGeneration.G1 -> Optional.of(G1);
            case ObjectGeneration.G2 -> Optional.of(G2);
            default -> Optional.empty();
        };
    }

    /**
     * The band every implemented generation contains: what a curated object is admitted against when the world's
     * generation is one this build lacks, so nothing is placed where no generation could hold it.
     *
     * @return generation 1's band
     */
    public static SlabBand narrowest() {
        return G1;
    }

    /**
     * The band that contains every implemented generation's: the bound a record that cannot know its world checks
     * against, such as a durable object state read from a file. The world's own band is enforced where the state
     * is applied.
     *
     * @return the newest generation's band
     */
    public static SlabBand widest() {
        return G2;
    }

    /** @return one past the highest block {@code y} */
    public int maxYExclusive() {
        return minY + height;
    }

    /** @return the band's middle: the plane every region's disc is drawn in */
    public int centreY() {
        return minY + height / 2;
    }

    /**
     * @param radiusMetres an object's radius
     * @return the lowest {@code y} its centre may have, keeping its surface and margin inside the band
     */
    public long lowestCentreY(long radiusMetres) {
        return (long) minY + radiusMetres + edgeMarginMetres;
    }

    /**
     * @param radiusMetres an object's radius
     * @return the highest {@code y} its centre may have
     */
    public long highestCentreY(long radiusMetres) {
        return (long) maxYExclusive() - radiusMetres - edgeMarginMetres;
    }

    /**
     * @param minBuildHeight the dimension's lowest buildable {@code y}, as Minecraft reports it
     * @param maxBuildHeightExclusive the dimension's build limit, exclusive, as Minecraft reports it
     * @return whether every block of this band can exist in that dimension
     */
    public boolean containedIn(int minBuildHeight, int maxBuildHeightExclusive) {
        return minBuildHeight <= minY && maxBuildHeightExclusive >= maxYExclusive();
    }

    /**
     * @param minBuildHeight the dimension's lowest buildable {@code y}
     * @param maxBuildHeightExclusive the dimension's build limit, exclusive
     * @return this band, or {@link SpaceFaultCode#BAND_NOT_IN_DIMENSION} naming both ranges
     */
    public SpaceResult<SlabBand> requireContainedIn(int minBuildHeight, int maxBuildHeightExclusive) {
        if (containedIn(minBuildHeight, maxBuildHeightExclusive)) {
            return SpaceResult.of(this);
        }
        return SpaceResult.unavailable(SpaceFaultCode.BAND_NOT_IN_DIMENSION,
                describe() + " does not fit a dimension of y " + minBuildHeight + " to "
                        + (maxBuildHeightExclusive - 1));
    }

    /** @return {@code generation 2: y -384 to 639 (1024 m)}, for logs, refusals and diagnostics */
    public String describe() {
        return "generation " + generation + ": y " + minY + " to " + (maxYExclusive() - 1) + " (" + height + " m)";
    }
}
```

`ContentType`: replace the constant and its doc (lines 28-33):

```java
    /**
     * The largest radius a type may name in any generation's band: the largest band's ceiling. A world's own band
     * may allow less (generation 1: 128), which {@code ContentCatalog} enforces at admission, because a type that
     * fits one band is not thereby legal in another.
     */
    public static final long MAX_RADIUS_METRES = SlabBand.G2.maxObjectRadiusMetres();
```

`SpaceFaultCode`: change the last constant (`GENERATION_UNSUPPORTED` on slice 1's head, `RADIUS_BELOW_CLASS_MINIMUM` on slice 2's) to end with a comma and append:

```java
    GENERATION_UNSUPPORTED(FaultClass.DEGRADED),

    /**
     * A world's pinned band does not lie inside the dimension the server actually has, so a block cannot exist
     * where an object of that generation may be placed.
     *
     * <p>Produced by {@code SlabBand.requireContainedIn} (Issue #415, ADR-0113 D3), which the space runtime
     * calls at boot and block realization calls before it places anything.
     */
    BAND_NOT_IN_DIMENSION(FaultClass.DEGRADED);
```

and reword `NOT_IN_SLAB`'s doc: "A curated object's height, or a type's radius, would put part of an object outside
the world's band, where no block can exist. The detail names the band."

**On the merged tree, one more model file reads the constants.** Slice 2's `ObjectState` (a durable record, built by `SpaceObjectsCodec` on decode) throws for a `centreY` outside
`[MIN_Y, MAX_Y_EXCLUSIVE)`, so the model module does not compile without this edit, and without the right edit every generation 2 object below y -64 or above 319 would make
`space-objects.dat` unreadable. It validates against the widest band, test first. Replace `ObjectStateTest.bounds`'s last four lines with:

```java
        assertThrows(IllegalArgumentException.class, () -> new ObjectState(KEY, false, false, 5, 1L, 0, 640, 0));
        assertThrows(IllegalArgumentException.class, () -> new ObjectState(KEY, false, false, 5, 1L, 0, -385, 0));
        assertEquals(-384, new ObjectState(KEY, false, false, 5, 1L, 0, -384, 0).centreY());
        assertEquals(639, new ObjectState(KEY, false, false, 5, 1L, 0, 639, 0).centreY());
```

(and its radius bound, `new ObjectState(KEY, false, false, 129, 1L, 0, 0, 0)`, becomes
`long over = ContentType.MAX_RADIUS_METRES + 1;` on the line before and `() -> new ObjectState(KEY, false, false, over, 1L, 0, 0, 0)`, to stay inside 120 columns), then in `ObjectState`:

```java
        SlabBand widest = SlabBand.widest();
        if (centreY < widest.minY() || centreY >= widest.maxYExclusive()) {
            throw new IllegalArgumentException("centreY must be inside the widest band [" + widest.minY() + ", "
                    + (widest.maxYExclusive() - 1) + "], got " + centreY);
        }
```

The model tests that read the constants (`ContentTypeTest`, handled above) are the only others in the module.

- [ ] **Step 4: Run the tests, then mutation-check them**

```bash
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.*' --console=plain > /tmp/t1.log 2>&1; grep -E 'Test.* > .*FAILED|error:|^BUILD' /tmp/t1.log
```

Expected: `BUILD SUCCESSFUL`. Mutations (each must fail a named test, then be reverted): change G1's `minY` to `-65`
(`g1IsWhatSliceOneShipped`); change `containedIn`'s `<=` to `<` (`exact`); make `forGeneration(2)` return empty
(`agreesWithObjectGeneration`); change `G2`'s centre to 127 by `minY = -400` (`g1LiesInsideG2`).

- [ ] **Step 5: Commit**

```bash
./gradlew checkFormat --console=plain -q && git add -A modules && git commit -F - <<'EOF'
Issue #415: SlabBand becomes a per-generation record, and generation 2 exists

The band is a pure function of the pinned generation, never read from the live
dimension. G1 keeps slice 1's values; G2 is y -384 to 639 about the same centre.

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01Ujz9iwAjhrdDDcd1owo1aC
EOF
```

(The tree does not compile between Task 1 and Task 2: the domain still names the removed constants. Commit Tasks 1
and 2 together if the repository's hooks require a compiling commit, and say so in the ledger.)

---

### Task 2: Domain: the catalog carries the band, the planner and the interest read it

**Files:**
- Modify: `M/voidcraft-domain/src/main/java/dev/voidcraft/domain/content/ContentCatalog.java` (admit overloads at 131-146,
  types loop 156-168, region sector 191-193, curated loop 238-268, fields and constructor 78-122)
- Modify: `.../ObjectPlanner.java:55-62` and `:112-115`; `.../ContentInterest.java:264-270`
- Test: `ContentCatalogTest.java`, `ObjectPlannerTest.java`, `ContentInterestTest.java`,
  `M/voidcraft-domain/src/test/java/dev/voidcraft/domain/space/SpaceInterestManagerTest.java`

**Interfaces:**
- Consumes (Task 1): `SlabBand` as specified, `ObjectGeneration.G2`.
- Produces (exact):
  - `static ContentCatalog.Admission ContentCatalog.admit(ContentContents contents, SectorLayout layout, SlabBand band)`
  - `static ContentCatalog.Admission ContentCatalog.admit(ContentContents contents, SectorLayout layout,
    Set<CelestialKey> registryBodyKeys, SlabBand band)` (the two old overloads are deleted)
  - `SlabBand ContentCatalog.band()`; `ContentCatalog.empty()` carries `SlabBand.narrowest()`
  - `ObjectPlanner.create(long, int, ContentCatalog)` throws `IllegalArgumentException` when
    `!catalog.band().equals(SlabBand.forGeneration(generation).orElseThrow())`

- [ ] **Step 1: Migrate the existing tests mechanically, and write the new failing tests**

Migrate the existing tests mechanically; none of these edits changes an expected value. This was run once on slice 1's head in a scratch copy, and
it compiled and passed with exactly the edits below.

```bash
# 1. SlabBand.G1 becomes the last argument of every ContentCatalog.admit( call (and the import is added): about 40 calls in 5 files
python3 -I verification/issue-415-taller-space/migrate_args.py 'ContentCatalog.admit(' 'SlabBand.G1' $(git grep -l 'ContentCatalog.admit(' -- 'modules/*/src/test')

# 2. every read of a removed constant in a test becomes generation 1's accessor (generation 1 is what each test was written against)
for f in $(git grep -l -E 'SlabBand\.(MIN_Y|HEIGHT|MAX_Y_EXCLUSIVE|CENTRE_Y|EDGE_MARGIN_METRES)' -- 'modules/*/src/test'); do
  sed -i -e 's/SlabBand\.MIN_Y\b/SlabBand.G1.minY()/g' -e 's/SlabBand\.HEIGHT\b/SlabBand.G1.height()/g' \
      -e 's/SlabBand\.MAX_Y_EXCLUSIVE\b/SlabBand.G1.maxYExclusive()/g' -e 's/SlabBand\.CENTRE_Y\b/SlabBand.G1.centreY()/g' \
      -e 's/SlabBand\.EDGE_MARGIN_METRES\b/SlabBand.G1.edgeMarginMetres()/g' "$f"
done
```

The appended argument and the longer accessor names push lines past 120 columns: **ten on slice 2's tree** (four in `ContentCatalogTest`, one each in `SpaceContentFilesTest`,
`BudgetedPlacerTest`, `ObjectPlannerTest` and `StructureAuditTest`, and the two this plan writes itself in `ObjectStateTest` and `BlueprintsTest`, which this plan's own text already wraps).
`./gradlew checkFormat` names them; wrap each. Then three helper edits, which the new tests below need:

- `ObjectPlannerTest.fixture(regionRadius, densityMilli, slots, tuning, seed)` becomes a one-line delegation to a new six-argument overload with `SlabBand.G1`;
  the six-argument one admits under `band` and builds its planner with `band.generation()` instead of `ObjectGeneration.G1`. `generations()`'s unsupported list becomes
  `{0, 3, 99, -1}`, and it also asserts that `ObjectPlanner.create(SEED, ObjectGeneration.G2, fixture(25_000, 500, 2, ContentTuning.none(), SEED, SlabBand.G2).catalog())`
  is available (a G2 planner needs a G2 catalog, which `create` now insists on).
- `ContentInterestTest`: `catalog(contents)` delegates to a new `catalog(contents, band)`; `beltCatalog(density, range, limits)` delegates to a new four-argument overload
  that passes `band` through; `interestOver(catalog)` builds its planner with `catalog.band().generation()`.
- `SpaceSkyServiceContentTest` (Task 3) gets the one helper given there.

Run `./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.*' --console=plain` after the main edits of Step 3; before them it cannot compile, which is expected.

New tests, `ObjectPlannerTest` (add a nested class; `fixture(...)` gains a `SlabBand band` parameter, with `SlabBand.G1`
passed by the existing callers and the planner built with `band.generation()`):

```java
    @Nested
    @DisplayName("bands")
    class Bands {

        /** Slice 1's classes printed these over cells -30..29 on both axes, from commit a99b2040. */
        private static final Map<String, String> SLICE_ONE_DIGESTS = Map.ofEntries(
                Map.entry("42|6|40", "5471|-52.5|310.5|c69bfc30ffa26016"),
                Map.entry("42|20|80", "5471|-37.5|295.5|cbdc5e5b15e3a2d8"),
                Map.entry("42|100|128", "5471|41.5|216.5|71e49f82e489cfeb"),
                Map.entry("7|6|40", "5387|-52.5|310.5|bd26eea787771873"),
                Map.entry("7|20|80", "5387|-38.5|296.5|9b686de542173217"),
                Map.entry("7|100|128", "5387|40.5|216.5|56424fb0ae02b91"),
                Map.entry("-9000000000|6|40", "5427|-53.5|309.5|e4f6f506e9ddb100"),
                Map.entry("-9000000000|20|80", "5427|-39.5|293.5|ea3759cc97ec4f8c"),
                Map.entry("-9000000000|100|128", "5427|40.5|215.5|769863e88e62dc9b"),
                Map.entry("24301|6|40", "5358|-52.5|310.5|3764b3cf5838da4"),
                Map.entry("24301|20|80", "5358|-37.5|295.5|63ca28c6ffda405e"),
                Map.entry("24301|100|128", "5358|41.5|215.5|34e722c818efb3dc"));

        private String digestOf(long seed, long minRadius, long maxRadius, SlabBand band) {
            ContentType type = new ContentType(ROCK, ContentClass.ASTEROID, minRadius, maxRadius,
                    SkyAppearance.ROCK_DARK, 4_000, OptionalLong.empty());
            Distribution distribution = new Distribution(DIST, BELT, ROCK, 1_500, 2, 11L);
            ContentContents contents = new ContentContents(List.of(), List.of(), Map.of(), List.of(type),
                    List.of(new DiscRegion(BELT, 0, 0, 25_000)), List.of(distribution), List.of(),
                    ContentTuning.none(), ContentLimits.standard());
            ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, band);
            assertEquals(List.of(), admission.refusals());
            ObjectPlanner planner = ObjectPlanner.create(seed, band.generation(), admission.catalog()).orElseThrow();
            long digest = 0x6731D16E57L;
            long count = 0;
            double lowest = Double.MAX_VALUE;
            double highest = -Double.MAX_VALUE;
            for (int cx = -30; cx < 30; cx++) {
                for (int cz = -30; cz < 30; cz++) {
                    for (SpaceObject object : planner.planCell(distribution, cx, cz)) {
                        digest = ContentRandom.mix(digest ^ ContentRandom.fnv1a(object.key().toString()));
                        digest = ContentRandom.mix(digest ^ Double.doubleToLongBits(object.position().x()));
                        digest = ContentRandom.mix(digest ^ Double.doubleToLongBits(object.position().y()));
                        digest = ContentRandom.mix(digest ^ Double.doubleToLongBits(object.position().z()));
                        digest = ContentRandom.mix(digest ^ object.radiusMetres());
                        digest = ContentRandom.mix(digest ^ object.seed());
                        count++;
                        lowest = Math.min(lowest, object.position().y());
                        highest = Math.max(highest, object.position().y());
                    }
                }
            }
            return count + "|" + lowest + "|" + highest + "|" + Long.toHexString(digest);
        }

        @Test
        @DisplayName("g1DigestsMatchSliceOne: generation 1 through the new code places what slice 1's binary placed")
        void g1DigestsMatchSliceOne() {
            for (long seed : new long[] {42L, 7L, -9_000_000_000L, 0x5EEDL}) {
                for (long[] radii : new long[][] {{6, 40}, {20, 80}, {100, 128}}) {
                    assertEquals(SLICE_ONE_DIGESTS.get(seed + "|" + radii[0] + "|" + radii[1]),
                            digestOf(seed, radii[0], radii[1], SlabBand.G1), "seed " + seed + " radii " + radii[0]);
                }
            }
        }

        @Test
        @DisplayName("generation 2 uses its whole band: keys say g2, every object fits, and some sit outside G1's band")
        void g2UsesItsBand() {
            Fixture fixture = fixture(25_000, 1_500, 2, ContentTuning.none(), SEED, SlabBand.G2);
            int outsideG1 = 0;
            int checked = 0;
            for (int cx = -30; cx < 30; cx++) {
                for (int cz = -30; cz < 30; cz++) {
                    for (SpaceObject object : fixture.planner().planCell(fixture.distribution(), cx, cz)) {
                        assertTrue(object.key().path().contains("/g2/"), object.key().toString());
                        assertEquals(ObjectGeneration.G2, object.generation());
                        long y = (long) Math.floor(object.position().y());
                        assertTrue(y >= SlabBand.G2.lowestCentreY(object.radiusMetres()), object.key().toString());
                        assertTrue(y <= SlabBand.G2.highestCentreY(object.radiusMetres()), object.key().toString());
                        if (y > SlabBand.G1.highestCentreY(object.radiusMetres())
                                || y < SlabBand.G1.lowestCentreY(object.radiusMetres())) {
                            outsideG1++;
                        }
                        checked++;
                    }
                }
            }
            assertTrue(checked > 1_000, "only " + checked);
            assertTrue(outsideG1 > checked / 2, "only " + outsideG1 + " of " + checked + " lie outside G1's band");
        }

        @Test
        @DisplayName("a generation change moves and renames everything: no G2 key or position is a G1 one")
        void generationsShareNothing() {
            Fixture one = fixture(25_000, 1_500, 2, ContentTuning.none(), SEED, SlabBand.G1);
            Fixture two = fixture(25_000, 1_500, 2, ContentTuning.none(), SEED, SlabBand.G2);
            Set<CelestialKey> keysOfOne = new HashSet<>();
            Set<WorldPoint> positionsOfOne = new HashSet<>();
            for (int cx = -8; cx < 8; cx++) {
                for (int cz = -8; cz < 8; cz++) {
                    one.planner().planCell(one.distribution(), cx, cz).forEach(object -> {
                        keysOfOne.add(object.key());
                        positionsOfOne.add(object.position());
                    });
                }
            }
            int compared = 0;
            for (int cx = -8; cx < 8; cx++) {
                for (int cz = -8; cz < 8; cz++) {
                    for (SpaceObject object : two.planner().planCell(two.distribution(), cx, cz)) {
                        assertTrue(!keysOfOne.contains(object.key()), object.key().toString());
                        assertTrue(!positionsOfOne.contains(object.position()), object.position().toString());
                        compared++;
                    }
                }
            }
            assertTrue(compared > 50);
        }

        @Test
        @DisplayName("a planner refuses a catalog admitted under another generation's band")
        void bandMustMatchTheGeneration() {
            ContentCatalog g1 = fixture(25_000, 500, 2, ContentTuning.none(), SEED, SlabBand.G1).catalog();
            ContentCatalog g2 = fixture(25_000, 500, 2, ContentTuning.none(), SEED, SlabBand.G2).catalog();
            assertThrows(IllegalArgumentException.class, () -> ObjectPlanner.create(SEED, ObjectGeneration.G2, g1));
            assertThrows(IllegalArgumentException.class, () -> ObjectPlanner.create(SEED, ObjectGeneration.G1, g2));
        }
    }
```

(add imports `java.util.Set`, `assertThrows`, `ContentRandom`, `WorldPoint`, `SpaceObject` as needed). After the first
green run of `g2UsesItsBand`, add a `g2PlansThese` golden beside `g1PlansThese` in the `Pinned` class, taking
the three cells `(3,-4)`, `(-12,7)`, `(0,0)` of `fixture(25_000, 1_500, 2, ContentTuning.none(), SEED, SlabBand.G2)`,
rendered exactly as `g1PlansThese` renders them. Look at the six lines for plausibility (every key `belt_rocks/g2/...`, every
`y` inside `[-384 + r + 4, 640 - r - 4]`), paste them as `G2_PLANS_THESE`, and from then on changing G2 is a new generation.

`ContentCatalogTest` (new nested class):

```java
    @Nested
    @DisplayName("bands")
    class Bands {

        private ContentContents legalOnlyInG2() {
            return contents(List.of(rock("rock")), List.of(), List.of(),
                    List.of(curated("high_rock", "rock", 0, 500, 0, 24), curated("ok", "rock", 0, 128, 0, 24)));
        }

        @Test
        @DisplayName("a curated rock at y 500 is admitted in a G2 world and refused in a G1 world, naming G1's band")
        void curatedLegalInG2RefusedInG1() {
            ContentCatalog.Admission g2 = ContentCatalog.admit(legalOnlyInG2(), LAYOUT, SlabBand.G2);
            assertEquals(List.of(), g2.refusals());
            assertEquals(2, g2.catalog().curated().size());

            ContentCatalog.Admission g1 = ContentCatalog.admit(legalOnlyInG2(), LAYOUT, SlabBand.G1);
            assertTrue(refused(g1, "curated", "high_rock", SpaceFaultCode.NOT_IN_SLAB));
            String detail = g1.refusals().get(0).detail();
            assertTrue(detail.contains("generation 1") && detail.contains("-64") && detail.contains("319")
                    && detail.contains("500"), detail);
            assertEquals(List.of(key("ok")), g1.catalog().curated().stream().map(CuratedObject::key).toList());
        }

        @Test
        @DisplayName("a type over the band's radius ceiling is refused with it named, and legal in the taller band")
        void typeCeilingIsPerBand() {
            ContentType big = new ContentType(key("big"), ContentClass.ASTEROID, 6, 200, SkyAppearance.ROCK_DARK,
                    4_000, OptionalLong.empty());
            ContentContents contents = contents(List.of(big), List.of(), List.of(), List.of());
            ContentCatalog.Admission g1 = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1);
            assertTrue(refused(g1, "type", "big", SpaceFaultCode.NOT_IN_SLAB));
            assertTrue(g1.refusals().get(0).detail().contains("128"), g1.refusals().get(0).detail());
            assertTrue(g1.catalog().type(key("big")).isEmpty());
            assertEquals(List.of(), ContentCatalog.admit(contents, LAYOUT, SlabBand.G2).refusals());
        }

        @Test
        @DisplayName("the catalog reports the band it was admitted under, and an empty one the narrowest")
        void reportsItsBand() {
            assertEquals(SlabBand.G2, ContentCatalog.admit(valid(), LAYOUT, SlabBand.G2).catalog().band());
            assertEquals(SlabBand.G1, ContentCatalog.admit(valid(), LAYOUT, SlabBand.G1).catalog().band());
            assertEquals(SlabBand.narrowest(), ContentCatalog.empty().band());
        }

        @Test
        @DisplayName("the band changes neither the fingerprint nor which sector a region is anchored in")
        void bandIsNotContent() {
            ContentCatalog g1 = ContentCatalog.admit(valid(), LAYOUT, SlabBand.G1).catalog();
            ContentCatalog g2 = ContentCatalog.admit(valid(), LAYOUT, SlabBand.G2).catalog();
            assertEquals(g1.fingerprint(), g2.fingerprint());
            SectorIndex home = LAYOUT.sectorOf(new WorldPoint(3_600_000, 128, 0)).orElseThrow();
            assertEquals(g1.regionsAnchoredIn(home), g2.regionsAnchoredIn(home));
        }
    }
```

`ContentInterestTest`: give `catalog(contents)` and `beltCatalog(...)` a `SlabBand band` overload (existing callers pass
`SlabBand.G1`) and `interestOver` build its planner with `catalog.band().generation()`; then:

```java
    @Nested
    @DisplayName("bands")
    class Bands {

        private ContentInterest over(SlabBand band) {
            return interestOver(beltCatalog(350, 4_000, ContentLimits.standard(), band));
        }

        @Test
        @DisplayName("near the old limits a G1 world answers as slice 1 did: 320 is inside, 321 is not")
        void g1AtTheOldLimits() {
            ContentInterest interest = over(SlabBand.G1);
            for (double y : new double[] {SlabBand.G1.centreY() + 192.0, SlabBand.G1.centreY() - 192.0}) {
                assertEquals(0, kind(interest.project(new WorldPoint(BELT_X, y, 0), 2).entries(),
                        CelestialKind.FIELD).size(), "y " + y);
            }
            for (double y : new double[] {321.0, -65.0}) {
                assertEquals(1, kind(interest.project(new WorldPoint(BELT_X, y, 0), 2).entries(),
                        CelestialKind.FIELD).size(), "y " + y);
            }
        }

        @Test
        @DisplayName("the same observers in a G2 world are inside its taller band: 321 and -65 see no dust sheet")
        void g2AtTheOldLimits() {
            ContentInterest interest = over(SlabBand.G2);
            for (double y : new double[] {319.0, 320.0, 321.0, 400.0, -64.0, -65.0, -200.0}) {
                assertEquals(0, kind(interest.project(new WorldPoint(BELT_X, y, 0), 2).entries(),
                        CelestialKind.FIELD).size(), "y " + y);
            }
            assertEquals(1, kind(interest.project(new WorldPoint(BELT_X, 128 + 513.0, 0), 2).entries(),
                    CelestialKind.FIELD).size());
        }

        @Test
        @DisplayName("a region's dust is drawn in the band's plane: y 128 in both, so G1 and G2 look alike from afar")
        void theSheetIsInTheSamePlane() {
            for (SlabBand band : new SlabBand[] {SlabBand.G1, SlabBand.G2}) {
                List<CelestialProjection> fields = kind(over(band).project(
                        new WorldPoint(BELT_X - 100_000, band.centreY(), 0), 2).entries(), CelestialKind.FIELD);
                assertEquals(1, fields.size());
                assertEquals(0.0, fields.get(0).direction().y(), 1.0e-12, band.describe());
            }
        }
    }
```

- [ ] **Step 2: Run to see them fail**

```bash
export JAVA_HOME=/home/kihi2024/.local/jdks PATH=/home/kihi2024/.local/jdks/bin:$PATH
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.*' --console=plain > /tmp/t2.log 2>&1; grep -E 'error:|^BUILD' /tmp/t2.log | head
```

Expected: compile errors for `admit(..., SlabBand)` and `catalog.band()`.

- [ ] **Step 3: Write the implementation**

`ContentCatalog`:

1. Field and constructor: add `private final SlabBand band;` as the first constructor parameter and assign it.
2. `empty()`: `new ContentCatalog(SlabBand.narrowest(), ContentLimits.standard(), 1_000, Set.of(), Map.of(), Map.of(), List.of(), List.of(), Map.of(), 0L)`.
3. Replace the two `admit` overloads with:

```java
    public static Admission admit(ContentContents contents, SectorLayout layout, SlabBand band) {
        Objects.requireNonNull(contents, "contents");
        return admit(contents, layout, Set.of(), band);
    }

    public static Admission admit(ContentContents contents, SectorLayout layout, Set<CelestialKey> registryBodyKeys,
            SlabBand band) {
        Objects.requireNonNull(contents, "contents");
        Objects.requireNonNull(layout, "layout");
        Objects.requireNonNull(registryBodyKeys, "registryBodyKeys");
        Objects.requireNonNull(band, "band");
        // ... the existing body, with the three changes below ...
```

4. In the types loop, between the duplicate check and the `maxTypes` check, add:

```java
            } else if (type.maxRadiusMetres() > band.maxObjectRadiusMetres()) {
                refuse(refusals, "type", type.key(), SpaceFaultCode.NOT_IN_SLAB,
                        "radius up to " + type.maxRadiusMetres() + " m is over the " + band.maxObjectRadiusMetres()
                                + " m this world's band allows (" + band.describe() + ")");
```

5. Region sector: `new WorldPoint(region.centreX(), band.centreY(), region.centreZ())`.
6. Curated loop: `long lowestY = band.lowestCentreY(object.radiusMetres()); long highestY = band.highestCentreY(object.radiusMetres());`
   and the refusal detail `"y " + object.y() + " is outside [" + lowestY + ", " + highestY + "] for radius " + object.radiusMetres() + " in " + band.describe()`.
7. Pass `band` to the constructor call at the end, and add:

```java
    /** @return the band this catalog was admitted under: the pinned generation's, which placement and interest read */
    public SlabBand band() {
        return band;
    }
```

Do not fold the band into `computeFingerprint`: the fingerprint is the content's digest, and G1's must not change.

`ObjectPlanner.create`:

```java
        if (!ObjectGeneration.isSupported(generation)) {
            return SpaceResult.unavailable(SpaceFaultCode.GENERATION_UNSUPPORTED,
                    "generation " + generation + ", this build implements " + ObjectGeneration.G1 + " and "
                            + ObjectGeneration.G2);
        }
        SlabBand expected = SlabBand.forGeneration(generation).orElseThrow();
        if (!catalog.band().equals(expected)) {
            throw new IllegalArgumentException("the catalog was admitted under " + catalog.band().describe()
                    + ", but generation " + generation + " places in " + expected.describe());
        }
```

and in `planCell` replace lines 112-113 with `SlabBand band = catalog.band();` before the loop and
`long lowestY = band.lowestCentreY(radius); long highestY = band.highestCentreY(radius);`. The arithmetic is identical for G1.
Update the class doc: "Placement generations G1 and G2: one algorithm over each generation's band (ADR-0113)".

`ContentInterest.aggregate`:

```java
        SlabBand band = catalog.band();
        double dy = observer.y() - band.centreY();
        boolean inside = Math.sqrt(dx * dx + dz * dz) <= region.radiusMetres()
                && Math.abs(dy) <= band.height() / 2.0;
```

- [ ] **Step 4: Run the tests and mutation-check them**

```bash
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.*' --console=plain > /tmp/t2.log 2>&1; grep -E 'Test.* > .*FAILED|error:|^BUILD' /tmp/t2.log
```

Expected: `BUILD SUCCESSFUL`, `g1PlansThese` unmodified and green. Mutations (revert each): in `ObjectPlanner.planCell` use
`SlabBand.G1` instead of `catalog.band()` (`g2UsesItsBand` and `g2PlansThese` fail); in `ContentInterest.aggregate` use
`SlabBand.G1` (`g2AtTheOldLimits` fails); fold `band.height()` into the fingerprint (`bandIsNotContent` and the
existing `EXPECTED_VALID_FINGERPRINT` test fail); drop the type check (`typeCeilingIsPerBand` fails).

- [ ] **Step 5: Commit**

```bash
./gradlew checkFormat --console=plain -q && git add -A modules && git commit -F - <<'EOF'
Issue #415: the catalog carries the world's band; placement and interest read it

G1's digests, goldens and fingerprint are unchanged; generation 2 places across
the taller band; a curated object or type only a taller band can hold is refused
for a G1 world with the band named.

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01Ujz9iwAjhrdDDcd1owo1aC
EOF
```

---

### Task 3: Replication and persistence: the pin picks the band, and a pre-change file still reads

**Files:**
- Modify: `M/voidcraft-replication/src/main/java/dev/voidcraft/replication/space/SpaceSkyService.java:350-353` (379 on slice 2)
- Test: `M/voidcraft-replication/src/test/java/dev/voidcraft/replication/space/SpaceSkyServiceContentTest.java`,
  `M/voidcraft-persistence/src/test/java/dev/voidcraft/persistence/space/SpaceObjectsPersistenceTest.java`
- Create: `M/voidcraft-persistence/src/test/resources/space/pre-change-world/space-objects.dat` (36 bytes, copied from
  `verification/issue-415-taller-space/fixture-g1-384/world/voidcraft/space-objects.dat`)

**Interfaces:**
- Consumes (Task 2): `ContentCatalog.admit(..., SlabBand)`, `ContentCatalog.band()`.
- Produces: `SpaceSkyService.install` admits under `SlabBand.forGeneration(pin.generation()).orElseGet(SlabBand::narrowest)`.

- [ ] **Step 1: Write the failing tests**

`SpaceSkyServiceContentTest`, new nested class beside `Generations`/`Upgrade` (use the file's own `fullPack()`, `service`, `at(...)`, `PIN`; add the helper below beside `fullPack()`):

```java
    private static ContentContents packWithCuratedAt(long y) {
        return pack(List.of(SolSeed.SUN, SolSeed.EARTH, mars()), List.of(firstRock(),
                new CuratedObject(new CelestialKey("voidcraft", "high_rock"), ROCK, 150_300, y, -200, 24)));
    }
```


```java
    @Nested
    @DisplayName("bands")
    class Bands {

        @BeforeEach
        void boot() {
            service.boot(Optional.empty(), at(0));
        }

        @Test
        @DisplayName("a world pinned to generation 1 admits against 384 m: a rock at y 500 is refused, with a reason")
        void g1Refuses() {
            SpaceSkyService.ContentReport report =
                    service.applyContent(packWithCuratedAt(500), new SpaceSkyService.ObjectsPin(42L, 1), at(0));
            assertEquals(SlabBand.G1, service.catalog().orElseThrow().band());
            assertTrue(report.refusals().stream().anyMatch(r -> r.code() == SpaceFaultCode.NOT_IN_SLAB
                    && r.detail().contains("generation 1")));
        }

        @Test
        @DisplayName("a world pinned to generation 2 admits the same rock")
        void g2Admits() {
            SpaceSkyService.ContentReport report =
                    service.applyContent(packWithCuratedAt(500), new SpaceSkyService.ObjectsPin(42L, 2), at(0));
            assertEquals(SlabBand.G2, service.catalog().orElseThrow().band());
            assertTrue(report.proceduralEnabled());
            assertTrue(report.refusals().stream().noneMatch(r -> r.code() == SpaceFaultCode.NOT_IN_SLAB));
        }

        @Test
        @DisplayName("a generation this build lacks turns procedural placement off and uses the narrowest band")
        void unknownGenerationUsesTheNarrowestBand() {
            SpaceSkyService.ContentReport report =
                    service.applyContent(packWithCuratedAt(500), new SpaceSkyService.ObjectsPin(42L, 99), at(0));
            assertFalse(report.proceduralEnabled());
            assertEquals(SlabBand.narrowest(), service.catalog().orElseThrow().band());
            assertTrue(report.refusals().stream().anyMatch(r -> r.code() == SpaceFaultCode.NOT_IN_SLAB));
        }
    }
```

`SpaceObjectsPersistenceTest` (add to the codec's nested class):

```java
        @Test
        @DisplayName("the 36 bytes a pre-change world wrote decode to generation 1 and the pinned seed")
        void aPreChangeFileStillReads() throws IOException {
            byte[] written;
            try (InputStream in = getClass().getResourceAsStream("/space/pre-change-world/space-objects.dat")) {
                written = in.readAllBytes();
            }
            assertEquals(36, written.length);
            assertEquals("00000000ecf2f7f70000000100000000000f424000000006375d04ebac33887700000001",
                    HexFormat.of().formatHex(written));
            SpaceObjectsSnapshot snapshot = codec.decode(written);
            assertEquals(new SpaceObjectsSnapshot(1_000_000L, 6, 0x375d04ebac338877L, ObjectGeneration.G1), snapshot);
            assertEquals(snapshot, codec.decode(codec.encode(snapshot)), "re-encoding is faithful");
        }

        @Test
        @DisplayName("generation 2 is a faithful record too")
        void generationTwo() {
            assertEquals(ObjectGeneration.G2,
                    codec.decode(codec.encode(SpaceObjectsSnapshot.of(LAYOUT, 5L, ObjectGeneration.G2))).generation());
        }
```

(imports: `java.io.IOException`, `java.io.InputStream`, `java.util.HexFormat`, `ObjectGeneration`.) **On slice 1's head the codec writes schema 1, so `assertArrayEquals(written, codec.encode(snapshot))`
would also hold; on the merged tree it writes schema 2 (slice 2's states), so the re-encoded bytes differ from the schema 1 file and only the decoded equality is asserted.** What must not change is that a
schema 1 file is *read* as generation 1 with no states; the smoke checks separately that a booted server leaves the file alone until something is realized (Task 5).

- [ ] **Step 2: Run to see them fail**

```bash
cp verification/issue-415-taller-space/fixture-g1-384/world/voidcraft/space-objects.dat /tmp/pin.dat
mkdir -p modules/voidcraft-persistence/src/test/resources/space/pre-change-world
cp /tmp/pin.dat modules/voidcraft-persistence/src/test/resources/space/pre-change-world/space-objects.dat
export JAVA_HOME=/home/kihi2024/.local/jdks PATH=/home/kihi2024/.local/jdks/bin:$PATH
./gradlew :voidcraft-persistence:test --tests 'dev.voidcraft.persistence.space.*' --console=plain > /tmp/t3.log 2>&1; grep -E 'Test.* > .*FAILED|error:|^BUILD' /tmp/t3.log
./gradlew :voidcraft-replication:test --tests 'dev.voidcraft.replication.space.*' --console=plain > /tmp/t3b.log 2>&1; grep -E 'Test.* > .*FAILED|error:|^BUILD' /tmp/t3b.log
```

Expected: the persistence tests pass (the format did not change: that is the point), and the replication `Bands` tests fail
(`g2Admits` and the band assertions) until Step 3.

- [ ] **Step 3: Write the implementation**

In `SpaceSkyService.install`, add `import dev.voidcraft.model.content.SlabBand;` and replace the `ContentCatalog.admit(contents, layout, bodyKeys)` call (line 350 on slice 1's
head, 379 on slice 2's) with:

```java
        SlabBand band = SlabBand.forGeneration(pin.generation()).orElseGet(SlabBand::narrowest);
        ContentCatalog.Admission admission = ContentCatalog.admit(contents, layout, bodyKeys, band);
```

- [ ] **Step 4: Run, mutation-check, and commit**

```bash
./gradlew :voidcraft-persistence:test :voidcraft-replication:test --console=plain > /tmp/t3.log 2>&1; grep -E 'Test.* > .*FAILED|error:|^BUILD' /tmp/t3.log
```

Expected: `BUILD SUCCESSFUL`. Mutation: make `install` always admit under `SlabBand.G1` (`g2Admits` fails); under `SlabBand.G2`
(`g1Refuses` fails). Commit with the Task 2 trailer, message `Issue #415: the pinned generation chooses the band the content is admitted under`.

---

### Task 4: Bootstrap: the dimension type, the boot check, and the test that guards the one trap

**Files:**
- Modify: `M/voidcraft-bootstrap/src/main/resources/data/voidcraft/dimension_type/space.json`
- Create: `.../bootstrap/space/SpaceBandReport.java`, tests `SpaceBandReportTest.java`, `SpaceDimensionTypeTest.java`
- Modify: `M/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/space/SpaceRuntime.java` (`startContent` at 166-184,
  `contentStatus` at 266-278)

**Interfaces:**
- Consumes: `SlabBand.requireContainedIn`, `SlabBand.forGeneration`, `SpaceFaultCode.BAND_NOT_IN_DIMENSION`.
- Produces (exact): `final class SpaceBandReport` with `static String line(SlabBand band, int minBuildHeight, int maxBuildHeightExclusive)`;
  `SpaceRuntime.bandFits()` returning `boolean`.

- [ ] **Step 1: Write the failing tests**

`SpaceBandReportTest.java`:

```java
package dev.voidcraft.bootstrap.space;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.content.SlabBand;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SpaceBandReportTest {

    @Test
    @DisplayName("a G2 world on the taller dimension reports that it fits")
    void fits() {
        assertEquals("Voidcraft space band: generation=2 y=-384..639 (1024 m) dimension y=-384..639 fits=true",
                SpaceBandReport.line(SlabBand.G2, -384, 640));
    }

    @Test
    @DisplayName("a G1 world on the taller dimension fits, and says its own band")
    void g1OnTheTallerDimension() {
        assertEquals("Voidcraft space band: generation=1 y=-64..319 (384 m) dimension y=-384..639 fits=true",
                SpaceBandReport.line(SlabBand.G1, -384, 640));
    }

    @Test
    @DisplayName("a G2 world on the old dimension reports that it does not")
    void doesNotFit() {
        assertEquals("Voidcraft space band: generation=2 y=-384..639 (1024 m) dimension y=-64..319 fits=false",
                SpaceBandReport.line(SlabBand.G2, -64, 320));
    }
}
```

`SpaceDimensionTypeTest.java` (package `dev.voidcraft.bootstrap.space`; Gson is available to the platform modules):

```java
package dev.voidcraft.bootstrap.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.content.SlabBand;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0113: the dimension the mod ships agrees with the newest band, and cannot silently corrupt a saved world. */
class SpaceDimensionTypeTest {

    /** Every dimension type {@code voidcraft:space} has shipped, as {minY, height}. Append when it changes. */
    private static final List<int[]> EARLIER_TYPES = List.of(new int[] {-64, 384});

    private static JsonObject shipped() throws IOException {
        try (InputStream in = SpaceDimensionTypeTest.class
                .getResourceAsStream("/data/voidcraft/dimension_type/space.json")) {
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    /** The longs one chunk's heightmap packs into: 256 values of ceil(log2(height + 1)) bits, none spanning a long. */
    private static int packedLongs(int height) {
        int bits = 32 - Integer.numberOfLeadingZeros(height);
        return (256 + (64 / bits) - 1) / (64 / bits);
    }

    @Test
    @DisplayName("the shipped type is exactly the newest band: min_y, height and logical_height")
    void agreesWithTheNewestBand() throws IOException {
        SlabBand latest = SlabBand.forGeneration(ObjectGeneration.LATEST).orElseThrow();
        JsonObject type = shipped();
        assertEquals(latest.minY(), type.get("min_y").getAsInt());
        assertEquals(latest.height(), type.get("height").getAsInt());
        assertEquals(latest.height(), type.get("logical_height").getAsInt());
    }

    @Test
    @DisplayName("every implemented generation's band lies inside the shipped dimension, so no saved world is cut")
    void everyBandFits() throws IOException {
        JsonObject type = shipped();
        int minY = type.get("min_y").getAsInt();
        int top = minY + type.get("height").getAsInt();
        for (int generation = 1; generation <= ObjectGeneration.LATEST; generation++) {
            SlabBand band = SlabBand.forGeneration(generation).orElseThrow();
            assertTrue(band.containedIn(minY, top), band.describe() + " is not inside y " + minY + " to " + (top - 1));
        }
        for (int[] earlier : EARLIER_TYPES) {
            assertTrue(earlier[0] >= minY && earlier[0] + earlier[1] <= top,
                    "an earlier dimension type (y " + earlier[0] + ", height " + earlier[1]
                            + ") is not inside this one");
        }
    }

    @Test
    @DisplayName("Minecraft 1.20.1's rules for a dimension type hold, as booted: multiples of 16, ranges, sum")
    void minecraftAcceptsIt() throws IOException {
        JsonObject type = shipped();
        int minY = type.get("min_y").getAsInt();
        int height = type.get("height").getAsInt();
        assertEquals(0, minY % 16);
        assertEquals(0, height % 16);
        assertTrue(height >= 16 && height <= 4_064);
        assertTrue(minY >= -2_032 && minY <= 2_031);
        assertTrue(minY + height <= 2_032);
        assertTrue(type.get("logical_height").getAsInt() <= height);
    }

    @Test
    @DisplayName("savedHeightmapsCannotBeMisread: the packed length differs from every earlier type's")
    void savedHeightmapsCannotBeMisread() throws IOException {
        int height = shipped().get("height").getAsInt();
        for (int[] earlier : EARLIER_TYPES) {
            assertNotEquals(packedLongs(earlier[1]), packedLongs(height),
                    "height " + height + " packs a chunk's heightmap into the same " + packedLongs(height)
                            + " longs as height " + earlier[1] + ". Minecraft then reads the old bytes as if they were"
                            + " the new ones, without a warning, and every saved height is wrong (ADR-0113 D5:"
                            + " 1,024 to 2,047 and 2,048 to 4,064 both pack to 52 longs at different widths). Choose a"
                            + " height with another length, or ship a heightmap re-prime with the change.");
        }
    }

    @Test
    @DisplayName("the packing formula agrees with what the server measured: 37 longs at 384 and 52 at 1,024")
    void formulaMatchesTheMeasurement() {
        assertEquals(37, packedLongs(384));
        assertEquals(52, packedLongs(1_024));
        assertEquals(52, packedLongs(2_096));
    }
}
```

- [ ] **Step 2: Run to see them fail**

```bash
export JAVA_HOME=/home/kihi2024/.local/jdks PATH=/home/kihi2024/.local/jdks/bin:$PATH
./gradlew :test --tests 'dev.voidcraft.bootstrap.space.SpaceDimensionTypeTest' --tests 'dev.voidcraft.bootstrap.space.SpaceBandReportTest' --console=plain > /tmp/t4.log 2>&1; grep -E 'Test.* > .*FAILED|error:|^BUILD' /tmp/t4.log | head
```

Expected: `SpaceBandReportTest` does not compile; `agreesWithTheNewestBand` fails against the old JSON.

- [ ] **Step 3: Write the implementation**

`space.json`: set `"min_y": -384`, `"height": 1024`, `"logical_height": 1024`; leave every other field.

`SpaceBandReport.java`:

```java
package dev.voidcraft.bootstrap.space;

import dev.voidcraft.model.content.SlabBand;
import java.util.Locale;

/** The one line the space runtime logs at boot about a world's band and the dimension it has (ADR-0113 D3). */
final class SpaceBandReport {

    private SpaceBandReport() {
    }

    static String line(SlabBand band, int minBuildHeight, int maxBuildHeightExclusive) {
        return String.format(Locale.ROOT,
                "Voidcraft space band: generation=%d y=%d..%d (%d m) dimension y=%d..%d fits=%s",
                band.generation(), band.minY(), band.maxYExclusive() - 1, band.height(), minBuildHeight,
                maxBuildHeightExclusive - 1, band.containedIn(minBuildHeight, maxBuildHeightExclusive));
    }
}
```

`SpaceRuntime`: add fields `private volatile boolean bandFits = true;` and `private volatile String bandLine = "";`, and in
`startContent()`, after `logContent(report)`:

```java
            reportBand(pin);
```

```java
    /**
     * The world's band is the pinned generation's, and the dimension owes it containment. A band the dimension does
     * not hold is reported loudly and never clamped: block realization must refuse (ADR-0113 D3).
     */
    private void reportBand(SpaceSkyService.ObjectsPin pin) {
        SlabBand band = SlabBand.forGeneration(pin.generation()).orElseGet(SlabBand::narrowest);
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        if (level == null) {
            bandFits = false;
            bandLine = "band: voidcraft:space is not loaded; " + band.describe() + " cannot be checked";
            LOGGER.error("Voidcraft space band: {}", bandLine);
            return;
        }
        SpaceResult<SlabBand> fit = band.requireContainedIn(level.getMinBuildHeight(), level.getMaxBuildHeight());
        bandFits = fit.isAvailable();
        bandLine = SpaceBandReport.line(band, level.getMinBuildHeight(), level.getMaxBuildHeight());
        if (bandFits) {
            LOGGER.info(bandLine);
        } else {
            LOGGER.error("{}: {}", bandLine, fit.fault().orElseThrow().detail().orElse(""));
        }
    }

    /** @return whether the pinned band lies inside the dimension this server has; block realization asks first */
    public boolean bandFits() {
        return bandFits;
    }
```

and in `contentStatus()` after the `statusLine` line: `if (!bandLine.isEmpty()) { lines.add(bandLine); }`. Add the imports `SlabBand`, `SpaceResult`, `ServerLevel`.

- [ ] **Step 4: Run, mutation-check, commit**

```bash
./gradlew :test --tests 'dev.voidcraft.bootstrap.space.*' --console=plain > /tmp/t4.log 2>&1; grep -E 'Test.* > .*FAILED|error:|^BUILD' /tmp/t4.log
```

Expected: `BUILD SUCCESSFUL`. Mutations (revert each): set `height` to `2096` in the JSON, which packs to 52 longs like 1,024 but not like
384, so it passes `savedHeightmapsCannotBeMisread` and fails `agreesWithTheNewestBand`; add `{-384, 1024}` to
`EARLIER_TYPES` (a second change to 1,024..2,047) and see `savedHeightmapsCannotBeMisread` fail with its message;
change `containedIn` in `SpaceBandReport` to `>`. Commit: `Issue #415: voidcraft:space is 1,024 m tall about y 128, and the boot checks the band fits`.

---

### Task 5: Live scripts: the server boots, the smoke follows the new generation, and a pre-change world crosses

**Files:**
- Modify: `scripts/dedicated-server-smoke.sh` (the space-content assertion, about line 160)
- Modify: `scripts/space-content-smoke.sh` (the Python judge: `generation=1` in the last check)
- Create: `scripts/space-taller-migration-smoke.sh`

**Interfaces:**
- Consumes: the log lines `Voidcraft space content: ... generation=N ...` and `Voidcraft space band: ...` (Task 4), the committed
  fixture world, `expected.json` from `verification/issue-415-taller-space/fixture-g1-384/`.

- [ ] **Step 1: Make the existing smokes follow the new generation**

In `scripts/dedicated-server-smoke.sh` change only `generation=1` to `generation=2` in the existing pattern (slice 2 widened the counts to `types=3 regions=9 distributions=10 curated=3`; slice 1's
head says `types=1 ... distributions=9 curated=1`: keep whichever the tree has) and add the band assertion after it:

```bash
require_pattern "space content booted from the default pack with nothing refused" \
    "Voidcraft space content: types=3 regions=9 distributions=10 curated=3 addressable=[0-9]+ generation=2 fingerprint=[0-9a-f]{16} refused=0"
require_pattern "a fresh world is pinned to generation 2 and its band fits the dimension" \
    "Voidcraft space band: generation=2 y=-384\\.\\.639 \\(1024 m\\) dimension y=-384\\.\\.639 fits=true"
```

In `scripts/space-content-smoke.sh` change the final check to `"procedural=on" in status_after and "generation=2" in status_after`.
A fresh world pins `ObjectGeneration.LATEST`, which is now 2; the stand height 128.5 is the middle of both bands.

- [ ] **Step 2: Write the migration smoke**

`scripts/space-taller-migration-smoke.sh`:

```bash
#!/usr/bin/env bash
#
# Issue #415, live: a world saved before voidcraft:space became 1,024 m tall (generation 1, a 384 m band, built
# at the old top and bottom, with a Valkyrien Skies ship) is booted on a dedicated server with the new dimension.
# It must load without losing or moving anything, stay on generation 1, report that its band fits, accept blocks
# in the new space, and survive a second boot.
#
# The fixture is verification/issue-415-taller-space/fixture-g1-384/, written by the shipped build before the
# change, and expected.json is what that world reported then: the objects near the Cradle Field, the chest, the
# entities, the ship's frame and the hashes of space.dat and space-objects.dat.
#
# What it does NOT show: block light after the change (a vanilla command cannot read it; the probe-based experiment
# in verification/issue-415-taller-space/ did) and Valkyrien Skies physics motion (needs a client).
#
# The fixture's expected.json was recorded against the pack of the build that wrote the world. When a later build
# changes the default pack (as Issue #38 slice 2 did), the content line and the objects near the Cradle Field differ
# for a reason that has nothing to do with the dimension, so the control is re-recorded on the build under test: the
# same fixture is booted on the OLD 384 m dimension (the shipped file, as a world datapack) and what it reports is
# written to fixture-g1-384/control.json. The assertions then compare the tall dimension with that control.
#
# Usage: scripts/space-taller-migration-smoke.sh              the migration, judged against control.json if there is
#                                                              one and expected.json otherwise
#        H415_CONTROL=1 scripts/space-taller-migration-smoke.sh   record control.json on the old dimension and stop
# Exit:  0 only when every assertion holds.
set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
first_log="${report_dir}/space-taller-migration-first.log"
second_log="${report_dir}/space-taller-migration-second.log"
summary_file="${report_dir}/space-taller-migration.txt"
run_dir="run"
level_name="voidcraft-migration"
fixture="verification/issue-415-taller-space/fixture-g1-384/world"
expected="verification/issue-415-taller-space/fixture-g1-384/expected.json"
control="verification/issue-415-taller-space/fixture-g1-384/control.json"
control_mode="${H415_CONTROL:-0}"
shipped_dimension="verification/issue-415-taller-space/shipped-dimension-type.json"

mkdir -p "${report_dir}" "${run_dir}"
rm -rf "${run_dir}/${level_name}" "${run_dir}/crash-reports"
cp -r "${fixture}" "${run_dir}/${level_name}"
printf 'eula=true\n' > "${run_dir}/eula.txt"
if [ "${control_mode}" = "1" ]; then
    pack="${run_dir}/${level_name}/datapacks/h415-control"
    mkdir -p "${pack}/data/voidcraft/dimension_type"
    printf '{"pack":{"pack_format":15,"description":"Issue 415 control: the old 384 m dimension"}}' > "${pack}/pack.mcmeta"
    cp "${shipped_dimension}" "${pack}/data/voidcraft/dimension_type/space.json"
fi
: > "${first_log}"; : > "${second_log}"; : > "${summary_file}"

server_port="$(python3 -I - <<'PY'
import socket
with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    print(probe.getsockname()[1])
PY
)"
cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level_name}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=4
simulation-distance=4
max-players=1
online-mode=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

current_log="${first_log}"
wait_for_line() {
    local pattern="$1" timeout_seconds="$2" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        grep -qE -- "${pattern}" "${current_log}" && return 0
        sleep 1; waited=$((waited + 1))
    done
    return 1
}
ask() { # label command...
    local label="$1"; shift
    echo "say MIGRATION-BEGIN-${label}"; echo "$*"; echo "say MIGRATION-END-${label}"
    wait_for_line "MIGRATION-END-${label}" 60 || true
}

drive() { # pass: first or second
    wait_for_line 'For help, type' 420 || { echo "stop"; return 0; }
    wait_for_line 'Voidcraft space content: types=' 90 || { echo "stop"; return 0; }
    sleep 8   # the fixture's forced chunks load just after the server reports it is done
    ask blocks_top "execute in voidcraft:space if block 8 319 8 minecraft:glowstone"
    ask blocks_bottom "execute in voidcraft:space if block 8 -64 8 minecraft:glowstone"
    ask chest "execute in voidcraft:space run data get block 20 317 22 Items"
    ask stand_top "execute in voidcraft:space if entity @e[tag=h415top]"
    ask stand_bottom "execute in voidcraft:space if entity @e[tag=h415bottom]"
    ask stand_sky "execute in voidcraft:space if entity @e[tag=h415sky]"
    ask ships "voidcraftdev ship list"
    ask ship "voidcraftdev inspect ship 1"
    ask objects "execute positioned 150000.5 128.5 0.5 run voidcraftdev space objects near 4000 500"
    ask status "voidcraftdev space content status"
    if [ "$1" = "first" ]; then
        ask new_top "execute in voidcraft:space run setblock 0 639 0 minecraft:stone"
        ask above_top "execute in voidcraft:space run setblock 0 640 0 minecraft:stone"
        ask high "execute in voidcraft:space run setblock 1 600 1 minecraft:stone"
        ask new_bottom "execute in voidcraft:space run setblock 41 -384 41 minecraft:stone"
        ask below_bottom "execute in voidcraft:space run setblock 41 -385 41 minecraft:stone"
    else
        ask high_kept "execute in voidcraft:space if block 1 600 1 minecraft:stone"
        ask new_bottom_kept "execute in voidcraft:space if block 41 -384 41 minecraft:stone"
    fi
    echo "stop"
}

echo "==> first boot: the pre-change world on the $([ "${control_mode}" = "1" ] && echo "OLD (control)" || echo "new") dimension" >&2
set +e
current_log="${first_log}"
drive first | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true 2>&1 | tee -a "${first_log}"
first_status="${PIPESTATUS[1]}"
sha256sum "${run_dir}/${level_name}/voidcraft/space-objects.dat" "${run_dir}/${level_name}/voidcraft/space.dat" \
    > "${report_dir}/space-taller-migration.first.sha"
second_status=0
if [ "${control_mode}" != "1" ]; then
    echo "==> second boot: the same world again" >&2
    current_log="${second_log}"
    drive second | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true 2>&1 | tee -a "${second_log}"
    second_status="${PIPESTATUS[1]}"
fi
sha256sum "${run_dir}/${level_name}/voidcraft/space-objects.dat" "${run_dir}/${level_name}/voidcraft/space.dat" \
    > "${report_dir}/space-taller-migration.second.sha"
set -e

python3 -I - "${first_log}" "${second_log}" "${expected}" "${report_dir}/space-taller-migration.first.sha" \
    "${report_dir}/space-taller-migration.second.sha" "${first_status}" "${second_status}" "${summary_file}" \
    "${control}" "${control_mode}" <<'PY'
import json, os, re, sys

first_log, second_log, expected_path, first_sha, second_sha, first_exit, second_exit, summary, control_path, control_mode = sys.argv[1:11]
expected = json.load(open(expected_path))["observation"]
files = json.load(open(expected_path))["files"]
read = lambda path: open(path, encoding="utf-8", errors="replace").read()
first, second = read(first_log), read(second_log)
results = []


def check(description, passed, detail=""):
    results.append(passed)
    line = ("PASS " if passed else "FAIL ") + description + ((" -- " + detail) if detail else "")
    print(line)
    open(summary, "a").write(line + "\n")


def block(log, label):
    lines, inside = [], False
    for line in log.splitlines():
        if "MIGRATION-BEGIN-" + label in line:
            lines, inside = [], True
        elif "MIGRATION-END-" + label in line:
            inside = False
        elif inside:
            # a dev-environment log line is "[time] [thread/LEVEL] (logger) text", a packaged one "[time] [thread/LEVEL]: text"
            lines.append(re.sub(r"^\[[^\]]*\] \[[^\]]*\](?::| \([^)]*\)) ?", "", line))
    return "\n".join(lines)


def hashes(path):
    return {line.split()[1].rsplit("/", 1)[-1]: line.split()[0] for line in read(path).splitlines() if line.strip()}


boot = re.search(r"Voidcraft space content: types=\S+ regions=\S+ distributions=\S+ curated=\S+ addressable=\d+ "
                 r"generation=\d+ fingerprint=[0-9a-f]{16} refused=\d+", first)
near = [l for l in block(first, "objects").splitlines() if re.search(r"voidcraft:\S+ asteroid", l)]
if control_mode == "1":
    json.dump({"contentBoot": boot.group(0) if boot else None, "objectsNear": near}, open(control_path, "w"), indent=1)
    print("recorded %s: %s, %d objects" % (control_path, boot.group(0) if boot else None, len(near)))
    sys.exit(0 if boot and len(near) >= 60 else 1)
reference = json.load(open(control_path)) if os.path.exists(control_path) else {
    "contentBoot": json.load(open(expected_path))["contentBoot"], "objectsNear": expected["objectsNear"]}
check("both boots exited cleanly", first_exit == "0" and second_exit == "0", first_exit + " " + second_exit)
check("the content booted on generation 1 with nothing refused, exactly as it did on the old dimension",
      boot is not None and boot.group(0) == reference["contentBoot"], boot.group(0) if boot else "no content line")
check("the world's band is generation 1's 384 m and it fits the new 1,024 m dimension",
      "Voidcraft space band: generation=1 y=-64..319 (384 m) dimension y=-384..639 fits=true" in first)
check("the server did not repin the world", "pinned this world to placement generation" not in first)
for label, pattern in (("blocks_top", "Test passed"), ("blocks_bottom", "Test passed"), ("stand_top", "Test passed"),
                       ("stand_bottom", "Test passed"), ("stand_sky", "Test passed")):
    check("pre-change %s survives" % label, pattern in block(first, label), block(first, label)[:80])
check("the chest at the old top still holds its diamonds", "minecraft:diamond" in block(first, "chest")
      and "Count: 5b" in block(first, "chest"), block(first, "chest")[:120])
check("the ship is still an ACTIVE ship", "active ships: ship#1" in block(first, "ships"), block(first, "ships")[:80])
ship = re.sub(r", sourceTick=TickStamp\[tick=\d+\], physTickIndex=\d+", "", block(first, "ship"))
check("the ship's frame is exactly what it was, shipyard y 128.5 included",
      expected["ships"]["1"]["text"].split("\n")[0] in ship, ship[:160])
check("every object near the Cradle Field is the same, at the same distance and level of detail",
      near[:len(reference["objectsNear"])] == reference["objectsNear"][:len(near)] and len(near) >= 60,
      "%d objects" % len(near))
check("the content status says generation 1 with procedural placement on",
      "generation=1 procedural=on" in block(first, "status"))
check("the new space accepts blocks: y 639 and y 600 placed",
      "Changed the block" in block(first, "new_top") and "Changed the block" in block(first, "high"))
check("the new bottom accepts a block at y -384", "Changed the block" in block(first, "new_bottom"))
check("one above the new top and one below the new bottom are refused",
      "out of this world" in block(first, "above_top") and "out of this world" in block(first, "below_bottom"))
check("the old heightmaps were recomputed, not misread: the server said so and nothing else is wrong",
      "Ignoring heightmap data" in first and "wrong location" not in first and "Tried to load a block entity" not in first)
errors = [l for l in first.splitlines() if "/ERROR]" in l and "No data fixer registered for valkyrienskies" not in l]
check("no error is logged (Valkyrien Skies' two data-fixer lines excepted, as before the change)", not errors,
      "; ".join(errors[:2]))
before, after = hashes(first_sha), hashes(second_sha)
check("space-objects.dat is byte for byte what the pre-change world wrote",
      before.get("space-objects.dat") == files["space-objects.dat"] == after.get("space-objects.dat"))
check("space.dat is byte for byte what the pre-change world wrote",
      before.get("space.dat") == files["space.dat"] == after.get("space.dat"))
check("after a restart the blocks placed in the new space are still there",
      "Test passed" in block(second, "high_kept") and "Test passed" in block(second, "new_bottom_kept"))
check("after a restart the same objects, the same ship and no new heightmap warning",
      [l for l in block(second, "objects").splitlines() if "asteroid" in l] == near
      and "active ships: ship#1" in block(second, "ships") and "Ignoring heightmap data" not in second)
failed = results.count(False)
line = ("PASS" if not failed else "FAIL") + ": %d of %d assertions" % (len(results) - failed, len(results))
print(line)
open(summary, "a").write(line + "\n")
sys.exit(1 if failed else 0)
PY
```

Make it executable: `chmod +x scripts/space-taller-migration-smoke.sh`. `verification/issue-415-taller-space/fixture-g1-384/expected.json` is Phase A's artefact and is already committed.

**Record the control first, on any tree whose default pack is not the one that wrote the fixture** (slice 2 changed it, so this is the merged tree): `H415_CONTROL=1 scripts/space-taller-migration-smoke.sh`
boots the fixture on the OLD 384 m dimension (the shipped file, as a world datapack) and writes `fixture-g1-384/control.json` with what that build reports; commit it. Without it the smoke
judges against `expected.json`, which names slice 1's pack, and on slice 2's tip two assertions then fail for a reason that has nothing to do with the dimension: the content line
(`types=3 regions=9 distributions=10 curated=3 ... fingerprint=706fe679eb99de9d`, where `expected.json` says `types=1 ... distributions=9 curated=1 ... 67a1638ec04c4a2b`) and the object list (61 near the Cradle
Field, where `expected.json` has 59). With the control recorded on slice 2's tip the smoke ended `PASS: 23 of 23 assertions`.

- [ ] **Step 3: Run the three live checks**

```bash
export JAVA_HOME=/home/kihi2024/.local/jdks PATH=/home/kihi2024/.local/jdks/bin:$PATH
scripts/dedicated-server-smoke.sh 2>&1 | tail -4
scripts/space-taller-migration-smoke.sh 2>&1 | tail -25
SPACE_CONTENT_DISPLAY=:99 SPACE_CONTENT_EVIDENCE=1 scripts/space-content-smoke.sh 2>&1 | tail -8
```

Expected: `PASS: dedicated server booted and shut down cleanly`; the migration smoke ends `PASS: 23 of 23 assertions`;
the content smoke ends with every assertion passing (`PASS: 25 of 25` on slice 1's head; take the count from the baseline run of Task 0). Look at each screenshot the content smoke keeps under
`verification/issue-38-space-content/pr1/` and say in the ledger what it shows.

- [ ] **Step 4: Mutation-check and commit**

Mutation: in the migration smoke's fixture copy, delete one pre-change block with `setblock` before the check (or change the
expected hash by one hex digit) and see the matching assertion fail; restore. Commit:
`Issue #415: live checks for the taller dimension, and a pre-change world that crosses it`.

---

### Task 6: Documentation and the records that say what is true now

**Files:**
- Modify: `docs/space-content.md` (lines 69, 76, the `generation=1` status example, "How placement works", "The generation pin",
  "Honest gaps"), `docs/decisions/0109-space-content-framework.md` (Context bullet 1, Scope, D4, D7 last bullet, Honest gaps,
  Rejected options), `docs/decisions/0107-...md:227`, `docs/dev-commands.md` (the `space content status` example),
  `AGENTS.md` (one pointer after the `/voidcraftdev space content` bullet), `verification/issue-415-taller-space/README.md`
- Modify: `docs/decisions/0113-a-taller-space-dimension.md` (Status to Accepted, with the Verification section filled)

- [ ] **Step 1: Edit the operator guide**

In `docs/space-content.md`:

- the type row: `1 to 128` becomes `1 to 320 in a generation 2 world, 1 to 128 in a generation 1 world (a world that was
  created before the dimension grew); the server refuses a type over its world's ceiling and names it`;
- the curated row: `y from -64 + radius + 4 to 320 - radius - 4` becomes `y from band minimum + radius + 4 to band maximum
  - radius - 4: generation 2 is y -384 to 639, generation 1 is y -64 to 319; the refusal names the band`;
- "A cell is a 512 m column across the whole 384 m slab" becomes "across the whole of the world's band";
- "Everything block-built lives in the slab. `voidcraft:space` is 384 m tall (y -64 to 319)..." becomes: "`voidcraft:space` is
  1,024 m tall (y -384 to 639). A world created after Issue #415 is pinned to generation 2 and places across all of it. A
  world created before it stays on generation 1 for ever: its objects keep their keys and positions, in the old 384 m
  band, which lies inside the taller dimension";
- "The generation pin": add that a world with no `space-objects.dat` is pinned to generation 2, that nothing re-pins a
  world, and that deleting the file re-rolls the seed and abandons every object's identity (not supported);
- the `content status` example gains the `band:` line and `generation=2`;
- "Honest gaps": replace "Block-built content can only exist in the 384 m build slab" with ADR-0113's gaps (the dust sheet
  is thin against a thicker rock spread; rollback loses blocks outside y -64 to 319; one change only).

- [ ] **Step 2: Amend the records**

ADR-0109: Context bullet 1 and Scope say what is now true and point to ADR-0113; D4 "inside the slab" becomes "inside the
world's band"; D7's last bullet likewise; the first Honest gap is replaced by a pointer; add `ADR-0113` to Prerequisites of
nothing, but under **Status** add one sentence: "Issue #415 (ADR-0113) made the slab a per-generation band." ADR-0107 line
227: "(below y -128)" becomes "(below min_y - 64: y -448 since ADR-0113, -128 in a world that has not changed)".
`docs/dev-commands.md`: the example of `space content status`. `AGENTS.md`: after the `/voidcraftdev space content` bullet, add
one bullet that names `scripts/space-taller-migration-smoke.sh` and `verification/issue-415-taller-space/` and says the
measurement harness there is how the dimension's height was decided, with the one-line command to re-run it on another host.

- [ ] **Step 3: Check every number against the code and the evidence**

```bash
grep -rn -E '384|1,024|1024|-384|320' docs/space-content.md docs/decisions/0113-a-taller-space-dimension.md | head -60
```

Every height, radius and range in the guide and the ADRs must equal `SlabBand.G1`/`G2`, `ContentType.MAX_RADIUS_METRES` and the
dimension JSON. Fix any that does not.

- [ ] **Step 4: Format gate and commit**

```bash
./gradlew checkFormat --console=plain -q && git add -A docs AGENTS.md verification && git commit -F - <<'EOF'
Issue #415: the guide and the records say what the dimension and the bands are now

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01Ujz9iwAjhrdDDcd1owo1aC
EOF
```

---

### Task 7: Slice 2's reads, the realization guard, the blueprint ceiling, the full gate and the review

Everything here is written against `issue-38-slice-2` at `045e7e87`, which was under review; confirm each signature on the merged tree first (Task 0, Step 2) and adapt
names only, not the behaviour.

**Files:**
- Modify (model): `content/RealizationWorld.java`, `content/ActivationCause.java` (`ObjectState` is Task 1's)
- Modify (domain): `content/PlacementJob.java`, `content/BudgetedPlacer.java:185-186` (the `Job` constructor's clamp),
  `content/StructureAudit.java:70`, `content/ActivationManager.java` (`update` at 254 and its caller at 240, the `admit`, `touch` at 417, the `new PlacementJob(` at 634)
- Modify (replication): `space/SpaceSkyService.java:752` (the `StructureAudit.audit` call passes `catalog.get().band()`)
- Modify (adapter-fabric): `space/SpaceRealizationWorld.java` (add `holdsBand`)
- Modify (bootstrap): nothing in main; `SpaceActivityReportTest` names every cause, so its expected line gains one
- Test: `BudgetedPlacerTest.java` (`job(...)` helper at line 27, `slab` at 687), `StructureAuditTest.java` (`realized` at 15, `slab` at 74),
  `ActivationManagerTest.java` (`Rig`, `catalog(...)`, the two direct `update` callers at 144 and 1404), `FakeRealizationWorld.java:56`,
  `replication/.../RecordingRealizationWorld.java`, `ObjectPlannerTest.generations`, `BlueprintsTest.radii`, `SpaceActivityReportTest.summaryLines`

**Interfaces:**
- Consumes (Tasks 1 to 4): `SlabBand` (`widest()`, `containedIn`, accessors), `ContentCatalog.band()`.
- Produces (exact):
  - `PlacementJob(CelestialKey key, int centreX, int centreY, int centreZ, StructureBlueprint blueprint, Mode mode, SlabBand band)`
  - `StructureAudit.audit(StructureBlueprint blueprint, int centreX, int centreY, int centreZ, RealizationWorld world, long maxCells, SlabBand band)`, called from `SpaceSkyService.java:752`, which passes the catalog's band
  - `boolean RealizationWorld.holdsBand(SlabBand band)`
  - `ActivationCause.BAND_NOT_IN_DIMENSION`, appended last, produced by `ActivationManager.admit`

- [ ] **Step 1: Make slice 2 compile under the new API**

```bash
export JAVA_HOME=/home/kihi2024/.local/jdks PATH=/home/kihi2024/.local/jdks/bin:$PATH
./gradlew compileJava compileTestJava --console=plain > /tmp/t7.log 2>&1; grep -E 'error:' /tmp/t7.log | sort | uniq | head -40
python3 -I verification/issue-415-taller-space/migrate_args.py 'new PlacementJob(' 'SlabBand.G1' $(git grep -l 'new PlacementJob(' -- 'modules/*/src/test')
python3 -I verification/issue-415-taller-space/migrate_args.py 'StructureAudit.audit(' 'SlabBand.G1' $(git grep -l 'StructureAudit.audit(' -- 'modules/*/src/test')
```

Every compile error is a read of a removed constant or a call to a changed signature. The reads are rewritten by the table in "Slice 2 merge notes"; the two migrations above
add generation 1's band to every test's `PlacementJob` and `StructureAudit.audit` call (production sites get the catalog's, below). The numbers the compiler **cannot** see are in the
tests as literals: find them with `git grep -n -E '(-64\b|\b319\b|\b320\b|-65\b)' -- 'modules/*/src/test'`. On the slice 2 branch they are
`FakeRealizationWorld.java:56` (a violation for any write outside y -64 to 319), `BudgetedPlacerTest.slab` (an expectation that nothing is placed above 319 or below -64),
`StructureAuditTest.slab` (`y 312..319`) and `ObjectStateTest.bounds` (-64, 319, 320, -65). Each is a generation-1 fact and stays one, and each gets a generation-2 twin below.

Production edits, in the order the compiler finds them:

- **Found by applying this task to `045e7e87`**: `ActivationManager.update` takes the world (below), so its two direct callers in `ActivationManagerTest`
  change by one argument (`manager.update(now, players, hulls, world)` in `Rig.step()`, and `reborn.update(rig.now, rig.players, rig.hulls, rig.world)` at line 1404);
  `SpaceActivityReportTest.summaryLines` expects the cause line to end `... OCCUPIED=0 BAND_NOT_IN_DIMENSION=0` (the report prints every cause, so no main change);
  `ObjectPlannerTest.generations`' unsupported list `{0, 2, 99, -1}` becomes `{0, 3, 99, -1}` and its display name says "generations 1 and 2";
  `BlueprintsTest.radii` throws at `long over = ContentType.MAX_RADIUS_METRES + 1;` (a line above) where it had `129`, passed as `Blueprints.of(ContentClass.ASTEROID, KEY, 5L, over)` (add the `ContentType` import); `RecordingRealizationWorld.holdsBand` returns `true`
  (it has no height); `FakeRealizationWorld.key` packs `y` in 12 bits, which is distinct for every `y` in -2048..2047, so the taller band collides with nothing.
- `PlacementJob` gains a final `SlabBand band` component (compact constructor: `Objects.requireNonNull(band, "band")`). `ActivationManager` passes `catalog.band()` where it builds the job (line 634).
- `BudgetedPlacer.Job`: `this.minY = Math.max(spec.band().minY(), spec.centreY() + box.minY());` and
  `this.maxY = Math.min(spec.band().maxYExclusive() - 1, spec.centreY() + box.maxY());`.
- `StructureAudit.audit` takes the band and compares `y < band.minY() || y >= band.maxYExclusive()`; its production caller (`SpaceSkyService.java:752`) passes `catalog.get().band()`, and the migration command above adds `SlabBand.G1` to the tests'.
- `ActivationManager.touch`: `index.near(at, ContentType.MAX_RADIUS_METRES + 2 + catalog.band().height())`.
- `ObjectState` already validates against the widest band: that edit is Task 1's, because `ObjectState` is in the model module and the module does not compile without it.
- `FakeRealizationWorld` stops hard-coding the slab: add `int minY = -64;`, `int maxYExclusive = 320;`, `void setRange(int minY, int maxYExclusive)`, change line 56 to
  `if (y < minY || y >= maxYExclusive) {`, and add

```java
    @Override
    public boolean holdsBand(SlabBand band) {
        return band.containedIn(minY, maxYExclusive);
    }
```

  `RecordingRealizationWorld` (replication tests) and `SpaceRealizationWorld` implement `holdsBand` as `band.containedIn(<its range>)`; the latter with
  `band.containedIn(level.getMinBuildHeight(), level.getMaxBuildHeight())`.

- [ ] **Step 2: The realization guard, test first**

`ActivationManager.update` gains the world (`update(long tick, List<WorldPoint> players, List<WorldPoint> hulls, RealizationWorld world)`; `tick(...)` already holds it, and
`Rig.step()` passes `world`), computes `boolean bandHeld = world.holdsBand(catalog.band());` once per pass and hands it to `admit`. `ActivationCause` gains, last,
`BAND_NOT_IN_DIMENSION` with the doc "The dimension the world runs in does not contain the band the object was placed in, so a block could not be written where it belongs." The
`Rig` in `ActivationManagerTest` gains a band. In the test file (names are slice 2's own): the three-argument `catalog(limits, rockClass, rockMinimumRadius)` becomes a delegation
`return catalog(limits, rockClass, rockMinimumRadius, SlabBand.G1);` to a new four-argument overload whose last parameter is `SlabBand band` and whose `ContentCatalog.admit(contents, LAYOUT, SlabBand.G1)`
becomes `ContentCatalog.admit(contents, LAYOUT, band)`; and `Rig` gains, beside its other constructors and `rock`,

```java
        /** A rig whose catalog was admitted under another generation's band. */
        Rig(ContentLimits limits, SlabBand band) {
            this.table = new ObjectStateTable(limits.durableStateRecords());
            this.manager = newManager(catalog(limits, ContentClass.ASTEROID, 1, band));
        }

        /** A rock whose centre is at the given height rather than the usual 100. */
        SpaceObject rockAt(String path, double x, double y, double z, long radius) {
            SpaceObject object = new SpaceObject(key(path), ROCK, ContentClass.ASTEROID,
                    new WorldPoint(x + 0.5, y + 0.5, z + 0.5), radius, 1_000L + path.hashCode(), 0);
            objects.add(object);
            return object;
        }
```

Then, as a new nested class at the end of `ActivationManagerTest` (this text compiled and passed on `045e7e87`), written first:

```java
    @Nested
    @DisplayName("the band and the dimension")
    class BandAndDimension {

        @Test
        @DisplayName("a generation 2 object is deferred, and nothing is written, in a dimension that does not hold "
                + "its band")
        void aBandTheDimensionDoesNotHoldIsDeferred() {
            Rig rig = new Rig(ContentLimits.standard(), SlabBand.G2);
            rig.world.setRange(-64, 320);
            rig.rock("a", 0, 0, 20);
            rig.players.add(at(150));
            rig.steps(5);
            assertEquals(ActivationState.DEFERRED, rig.state("a"));
            assertEquals(ActivationCause.BAND_NOT_IN_DIMENSION, rig.cause("a"));
            assertEquals(0, rig.world.blocks.size());
            assertEquals(List.of(), rig.world.violations);
        }

        @Test
        @DisplayName("the same object is built where the dimension holds the band, including above y 319")
        void aBandTheDimensionHoldsIsBuilt() {
            Rig rig = new Rig(ContentLimits.standard(), SlabBand.G2);
            rig.world.setRange(-384, 640);
            rig.rockAt("high", 0, 500, 0, 20);
            rig.players.add(new WorldPoint(150.5, 500.5, 0.5));
            rig.steps(30);
            assertEquals(ActivationState.ACTIVE, rig.state("high"));
            assertTrue(rig.world.blocks.size() > 0);
            assertTrue(rig.world.writes.stream().anyMatch(write -> yOf(write) > 319), "blocks above the old top");
            assertEquals(List.of(), rig.world.violations);
        }

        @Test
        @DisplayName("a generation 1 object keeps working on the taller dimension, and stays inside its own band")
        void generationOneOnTheTallerDimension() {
            Rig rig = new Rig(ContentLimits.standard(), SlabBand.G1);
            rig.world.setRange(-384, 640);
            rig.rock("a", 0, 0, 20);
            rig.players.add(at(150));
            rig.steps(30);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertTrue(rig.world.writes.stream().allMatch(write -> yOf(write) >= -64 && yOf(write) <= 319));
        }

        private int yOf(long[] write) {
            return (int) write[1];
        }
    }
```

Watch them fail (the first on `BAND_NOT_IN_DIMENSION` not existing, then on the missing guard), then write the guard. `ActivationManager.update` gains the world:
`void update(long tick, List<WorldPoint> players, List<WorldPoint> hulls, RealizationWorld world)` (with `Objects.requireNonNull(world, "world")`), its caller in `tick` passes the `world` it holds, and `update`
computes `boolean bandHeld = world.holdsBand(catalog.band());` once per pass, after `ContentLimits limits = catalog.limits();`, and passes it to `admit(demand, tick, limits, bandHeld)`. `ActivationCause` gains, **after its
last constant** (`OCCUPIED` on `045e7e87`), `BAND_NOT_IN_DIMENSION` with the doc "The dimension the world runs in does not contain the band the object was placed in, so a block could not be written where it belongs."
`admit` begins with:

```java
        if (!bandHeld) {
            defer(demand, ActivationCause.BAND_NOT_IN_DIMENSION,
                    catalog.band().describe() + " is not inside the dimension this server runs", tick);
            return;
        }
```

Mutation (done on `045e7e87`): change that `if` to `if (false && !bandHeld)` and `aBandTheDimensionDoesNotHoldIsDeferred` fails; make `FakeRealizationWorld.holdsBand` always true and it fails too.

- [ ] **Step 3: The placer and the audit read the job's band**

Beside `BudgetedPlacerTest.slab` (in `SlabAndQueue`) and `StructureAuditTest.slab`, written first (both compiled and passed on `045e7e87`):

```java
        @Test
        @DisplayName("a blueprint that reaches past generation 2's band is clipped to it: nothing above 639 or "
                + "below -384")
        void slabGenerationTwo() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            world.setRange(-384, 640);
            BudgetedPlacer placer = new BudgetedPlacer(2_048);
            placer.enqueue(new PlacementJob(A, 0, 635, 0, BoxBlueprint.cube(10, SpaceMaterial.ROCK_DEEP),
                    PlacementJob.Mode.BUILD, SlabBand.G2));
            placer.enqueue(new PlacementJob(B, 100, -380, 0, BoxBlueprint.cube(10, SpaceMaterial.ROCK_DEEP),
                    PlacementJob.Mode.BUILD, SlabBand.G2));
            drain(placer, world, 20);
            assertEquals(List.of(), world.violations);
            assertEquals(21 * 21 * 15 * 2, world.blocks.size(), "y 625..639 and y -384..-370");
        }
```

A cube of radius 10 centred at 635 spans 625 to 645, so 15 layers are inside; centred at -380 it spans -390 to -370, so 15 are inside: the generation 1 test's count, at the other edges.
`StructureAuditTest.realized(blueprint, x, y, z)` delegates to a new `realized(blueprint, x, y, z, SlabBand band)`, which calls `world.setRange(band.minY(), band.maxYExclusive())` and builds with `band`; then

```java
    @Test
    @DisplayName("generation 2's band holds cells up to y 639, and the audit expects them")
    void slabGenerationTwo() {
        BoxBlueprint blueprint = BoxBlueprint.cube(5, SpaceMaterial.ROCK_DEEP);
        FakeRealizationWorld world = realized(blueprint, 0, 637, 0, SlabBand.G2);
        StructureAudit.Audit audit =
                StructureAudit.audit(blueprint, 0, 637, 0, world, 1_000_000, SlabBand.G2);
        assertEquals(11L * 11 * 8, audit.expected(), "y 632..639");
        assertEquals(0, audit.missing());
    }
```

Mutation (done): make `BudgetedPlacer.Job` and `StructureAudit` read `SlabBand.G1`'s bounds instead of the band they were given, and both tests fail.

- [ ] **Step 4: The blueprint ceiling is measured before it is accepted**

`ContentType.MAX_RADIUS_METRES` is now 320, and `Blueprints.of`, `RockBlueprint`, `StationDesign` and `CuratedObject` accept up to it (and `Blueprints.refusal`'s message and Javadoc say "past the
slab's 128 m": make them say the constant). Phase A measured the blueprints on `045e7e87` (`verification/issue-415-taller-space/results/blueprint-ceiling.txt`), but **slice 2's review then changed
`RockBlueprint`'s ore rule to a 7 by 7 by 7 clearance test (`buried`, 343 `depthOf` calls for a candidate cell), which that measurement does not include**. So, on the merged tree:

```bash
export JAVA_HOME=/home/kihi2024/.local/jdks PATH=/home/kihi2024/.local/jdks/bin:$PATH
./gradlew compileJava --console=plain
verification/issue-415-taller-space/blueprint-ceiling.sh . | tee verification/issue-415-taller-space/phase-b/blueprint-ceiling.txt
```

Accept 320 if every class builds in under a millisecond, holds under 1 MB, and a cell costs under 1 microsecond (so a tick's 16,384 examined cells cost under 16 ms, a third of a 50 ms tick; Phase A saw 6 to 27 ns).
If the rock's per-cell cost has grown past that, lower `SlabBand.G2`'s `maxObjectRadiusMetres` to the largest radius that passes, re-run Task 1's `SlabBandTest`, and record
`Ruling: GAMEPLAY-VALUE generation 2 radius ceiling = <value> because <measured>, cost if wrong <...>`. The minutes to finish a 320 m object (26 for a rock, 6 for a station) are not a reason to lower
it: the ceiling is a limit and the default pack's types are at most 40 m; they are a fact the guide records (Task 6). `BlueprintsTest`'s "a radius over the ceiling" case moves to `MAX_RADIUS_METRES + 1`.

- [ ] **Step 5: Full gate**

```bash
./gradlew build --console=plain > /tmp/issue415-final.log 2>&1; grep -E '^BUILD|Test.* > .*FAILED|tests completed' /tmp/issue415-final.log
```

Expected: `BUILD SUCCESSFUL`. State the test count (7,565 on the trial below, before Task 2's and Task 3's new test classes, which add to it). Then the live checks, each with `DISPLAY` on `:99`:

```bash
scripts/dedicated-server-smoke.sh 2>&1 | tail -4
scripts/space-taller-migration-smoke.sh 2>&1 | tail -8
SPACE_CONTENT_DISPLAY=:99 SPACE_CONTENT_EVIDENCE=1 scripts/space-content-smoke.sh 2>&1 | tail -8
SPACE_REALIZATION_DISPLAY=:99 scripts/space-realization-smoke.sh 2>&1 | grep -E '^(PASS|FAIL)' | tail -8
```

`scripts/space-realization-smoke.sh` is slice 2's own live proof (a real server and a real client under Xvfb, 68 assertions on `69ec9c05`); **it is the check that a build into a taller
dimension is the same build**, and it needs no edit for this issue: a fresh world now pins generation 2, so every object it builds is a G2 object (`cradle_rocks/g2/...`) in a dimension that holds its band.
Commit the summaries under `verification/issue-415-taller-space/phase-b/`.

**Recorded on the trial (`045e7e87` with this plan's edits, a fresh G2 world on the 1,024 m dimension): 64 of 65 assertions.** Every activation, build, verification, release,
ticket-lapse, restart, corrupt-file and newer-schema assertion passed: the station (9,016 blocks), the rock (23,520) and the wreck (2,871 and two chests with loot) were built in full and every block reached the client's level;
the placer wrote its full 2,048 a tick and never more; `space-objects.dat` was schema 2 with a record for every object built and byte for byte unchanged by a restart that changed nothing; a corrupt file and a newer-schema
file were left alone with procedural placement off. The one failure, "the first is evicted with CAP_EVICTED and the second is ACTIVE", is **not this issue's**: the smoke at `045e7e87` teleports the player to the
centre of the second object, and slice 2's own review fix I4 (a build never places a block where a player stands) makes the second say `ACTIVATING OCCUPIED`; slice 2 updated the smoke for it in `a9af4656`, after the
tree that was archived. Re-run on the merged tree, where the smoke and the fix agree, and expect all of them to pass.

- [ ] **Step 6: Review and ledger**

One Opus 5.5 reviewer reads the whole diff with the brief "find a way a saved world loses, moves or duplicates an object, a G2 world places a block where none can exist, or a durable
record of a G2 object is read as corrupt". Its findings are fixed and re-verified by execution. The ledger records both `Ruling: GAMEPLAY-VALUE` lines of the Global Constraints, and
`git status` is clean. Commit: `Issue #415: slice 2 reads the world's band, and a realization checks the dimension holds it`.
