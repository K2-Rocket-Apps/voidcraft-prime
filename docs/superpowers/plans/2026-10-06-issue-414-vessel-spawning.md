# Production Vessel Spawning from Content, Phase B Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development
> (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use
> checkbox (`- [ ]`) syntax for tracking.
>
> **Phase A wrote this plan and ADR-0111 and built nothing under `modules/`. Task 0 is the gate: do not start Task 1
> until slice 3 of Issue #38 has merged and Task 0 has reconciled this plan with it.**

**Goal:** An operator or a distribution declares a vessel in content (`space-content.json`), and a ship with a stable
`ShipKey` appears at the declared place in `voidcraft:space`, is found again (never duplicated, never rebuilt) after a
restart or a hard stop, keeps every change a player makes, and is tracked by slice 3's vessel binding.

**Architecture:** A vessel is a ship built once from a strict, versioned JSON **template** (blocks relative to the
assembled plate), at a declared place and bow direction, under a declared `revision`. A small **ledger**
(`space-vessels.dat`, written ahead of the world change) says what was decided; a **label** (the ship's slug) finds the
ship again; the `ShipKey` follows from the label and is never stored. One new port, `ShipConstructionPort`, holds the
engine-specific part (the assembler item) and sits beside the Ship API, not in it. A spawner builds one vessel at a time,
in P3 and P8, within a per-tick mutation budget. Nothing is ever respawned, repaired or moved by content.

**Tech Stack:** Java 17 (JDK 17 only), Gradle 8.12 with Fabric Loom 1.10.5, JUnit 5, Gson (platform modules only),
Minecraft 1.20.1, Valkyrien Skies 2.4.11.

**Spec:** [`docs/decisions/0111-production-vessel-spawning-from-content.md`](../../decisions/0111-production-vessel-spawning-from-content.md)
(D1 to D12) and [`docs/decisions/0109-space-content-framework.md`](../../decisions/0109-space-content-framework.md)
(D2, D6, D7, D11, D12, D13). Read both first. The slice-1 plan,
[`2026-10-06-issue-38-space-content-slice-1.md`](2026-10-06-issue-38-space-content-slice-1.md), is the model for how a
refusal, a fault code and a limit are done here.

## Global Constraints

- **JDK 17 only.** `export JAVA_HOME=/home/kihi2024/.local/jdks PATH=/home/kihi2024/.local/jdks/bin:$PATH` before every
  Gradle command; the shell's JDK 21 fails `:remapJar` with a misleading lwjgl conflict. Use `--offline` when the
  network is unavailable.
- **No new dependency, and never `--write-locks`, `--refresh-dependencies` or `--write-verification-metadata`.**
- **Module edges (ADR-0002).** `model` uses nothing; `contract` uses `model`; `domain` uses `model`; `application`,
  `persistence` and `replication` use `model`, `contract` and `domain`; `adapter-fake` uses `model`, `contract`, `domain`;
  `adapter-vs` uses those and `persistence`; `adapter-fabric` uses `model`, `contract`, `application` (**not** `domain`);
  `bootstrap` uses everything. New homes: ports and `VesselLedger` in `dev.voidcraft.domain.vessel` (so the fake adapter
  and the persistence module can implement them), `VesselSpawner` in `dev.voidcraft.application.vessel`, the ledger codec
  in `dev.voidcraft.persistence.space`, templates and declarations in `dev.voidcraft.model.content`.
- **Inward modules** (`model`, `contract`, `domain`, `application`, `persistence`, `replication`, `diagnostics`,
  `adapter-fake`) name only `java.*`, `javax.*`, `org.junit` and their allowed modules: no Gson, no slf4j, no
  `net.minecraft`. They compile with `-Werror -Xlint:all`, so every exception needs `serialVersionUID`.
- **Valkyrien Skies stays behind the adapter.** `org.valkyrienskies` is named only in `adapter-vs`, only through
  `core.api` and `mod.api`, and no VS type appears in a public signature. `checkArchitectureSources` and
  `checkArchitectureBytecode` decide.
- **The Ship API is not changed.** `ShipApiSurfaceTest` must pass untouched: the new port lives in
  `dev.voidcraft.domain.vessel`, not `dev.voidcraft.domain.ship`.
- **Enums written by ordinal are append-only:** `VesselRecordState` and `SpaceFaultCode`.
- **Fault codes land with the code that emits them**, and `SectorLayoutTest.codeSetIsPinned` is edited in the same
  commit. No code is added that nothing produces (there is no `UNKNOWN_TEMPLATE`: an unreadable template is a parser drop).
- **No client-to-server channel.** `SpaceChannelsAreClientboundOnlyTest` must still pass; a vessel is decided from the
  ledger and the catalog alone.
- **Commits go in P8.** `ShipBlockPort.commit` is `@CalledIn(P8_COMMIT)`: the spawner's block commits run where
  `repairDriver().commit` runs in `endTick`, and everything else in P3 where `ShipSpawnService.tick` runs in `startTick`.
- **Persistence is never inline on the tick** (ADR-0003 D7): the ledger is written by one daemon writer thread, and the
  spawner waits for the completion callback on the game thread.
- **Format (`checkFormat`):** `.java` and `.gradle` lines at most 120 columns; no tabs; UTF-8, LF, no trailing
  whitespace, a final newline on every text file under `modules`, `scripts`, `docs`, `.github`.
- **Tests are JUnit 5** with `@Nested` and `@DisplayName` where a class has several concerns.
- **Provisional budgets** (ADR-0111 D10): `max_vessels` 8 (ceiling 32), `max_vessel_blocks` 25,000 (ceiling 25,000),
  `vessel_blocks_per_tick` 2,048 (ceiling 4,096). Fixed: one build at a time, attempts at least 20 ticks apart, a 200-tick
  startup grace, three attempts per vessel per run, a 600-tick stall watchdog, template half-extent 64 and `y` -32 to 127,
  4,096 operations, 1,024 ledger records. Do not call any of them measured.
- **Do not link new issue numbers in `VISION.md` or `docs/GITHUB_PROJECT_PLAN.md`.** CI requires exactly 69 unique
  `issues/NNN` links across the two, and the final slice of #38 edits them.
- **No placeholder.** A class, field, enum constant, code or config key that nothing produces or reads is forbidden
  (AGENTS.md, ADR-0025).
- **Review:** one Opus 5.5 reviewer reads the diff before anything is pushed, and its findings are fixed and re-verified
  by execution. The orchestrator pushes; the implementer never does.

## Review Focus

The failure modes the design implies that a happy-path test would not catch, most likely first. Each has a test in the
task named.

1. **A crash at any step duplicates a vessel, loses one, or leaves a half-built hull standing for good.** The ledger is
   written ahead, the label is set in the assembling call, and recovery adopts by label. `VesselSpawnerCrashTest` (Task 6)
   stops the spawner before every observable effect of a whole build, with the engine keeping or losing its unsaved ships
   and keeping or re-minting every key, restarts it, and requires at most one labelled ship, a ledger that has
   progressed, and a second restart that changes nothing.
2. **An edited, re-declared or removed declaration rebuilds, moves or replaces a standing vessel.** It must be `DRIFTED` or
   `UNDECLARED` and change nothing, and a raised revision must build a second ship and leave the first alone.
   (`VesselSpawnerTest.Generations`, Task 6.)
3. **A hostile or malformed template or operator file.** A fill of millions of cells, a block id the game does not have
   (built as air, ADR-0111 fact 10), a key that climbs out of the template directory, a duplicate key, a fraction, a
   template over the cap: each refused by name, the rest of the file applying, the server up. (`VesselTemplateFilesTest`,
   Task 3, and `VesselCatalogTest`, Task 2.)
4. **A player, a parked ship or a block in the way.** The spawner waits and names why; it never builds into them, never
   adopts a ship it did not label, and never deletes a ship with crew aboard, even its own, even on an abort.
   (`VesselSpawnerTest.Sites`, Task 6.)
5. **Despawn deleting the wrong ship.** A re-minted key or an ambiguous label must refuse, and only a ship carrying the
   vessel's label is ever deleted. (`VesselSpawnerTest.Despawn`, Task 6, and the live proof, Task 10.)
6. **An unreadable ledger.** Spawning stops for the run, nothing is overwritten, space and the standing vessels carry on.
   (`VesselLedgerStoreTest`, Task 4, and `VesselSpawnerTest.Ledger`, Task 6.)

## What Phase B consumes from slices 2 and 3, and where this plan assumes

Neither slice had merged when this plan was written (the slice-2 worktree stood at slice 1's head). **Task 0 replaces the
"assumed" column with what they built**, and adjusts every later task that names an assumed shape. The design does not
depend on the exact names: the spawner talks to three small interfaces of its own (`VesselBindings`, `SiteTickets` and
`ArrivalHold`), and Task 8 is the only place that adapts them to the slices' real code.

| # | Needed | Assumed shape, and why | Used by |
|---|---|---|---|
| S3-1 | A vessel content class that is not block-built, and a pack array of vessel entries keyed by `CelestialKey` | `ContentClass.VESSEL`, pack array `vessels` (ADR-0109 D1 slice 3: "vessel tracking"; no schema is given). This plan adds a `spawn` object to that entry. | Tasks 1, 3 |
| S3-2 | The tracked-vessel reference: a vessel key resolved to a live ship each pass through `ShipDirectory` and `ShipStatePort`, whose position is the ship's, not the spawn place | `TrackedVessel(CelestialKey key, ShipKey ship)` (ADR-0109 D11: "a tracked reference to an existing ship") | Task 8 |
| S3-3 | A persisted binding, vessel key to `ShipKey`, in `space-objects.dat` schema 3 | `bind(CelestialKey, ShipKey)`, `unbind(CelestialKey)`, `boundTo(CelestialKey) -> Optional<ShipKey>` (ADR-0109 D8 schema 3 "vessel bindings", D11 "the binding is persisted") | Tasks 6, 8 |
| S3-4 | An operator or harness verb that binds a vessel to an existing ship | `/voidcraftdev space vessels bind <key> <ship>`; this plan refuses it for a vessel that has a `spawn` | Task 8 |
| S3-5 | `space objects inspect <key>` answering for a vessel key | extended here through `SpaceDiagnostics.inspect` | Task 8 |
| S2-1 | A timed region ticket, renewed while wanted, never persisted (ADR-0109 D7) | `renew(dimension, region)`; releasing is ceasing to renew | Tasks 6, 8 |
| S2-2 | `ContentLimits` widened for `realizationBlocksPerTick` and the rest | mine are three more components after theirs, with the old constructor delegating | Task 1 |
| S2-3 | `ContentContents` widened for station and derelict structures | if slice 2 defined a block-structure template format, **reuse it** and keep only the vessel header; do not carry two formats | Tasks 1, 3 |
| S2-4 | A realizer refusal for a footprint any ship's bounds reach | assumed **absent**; Task 0 checks and Task 2 adds the check if it is | Task 2 |
| S2-5 | `ContentCatalog.admit` and `SpaceSkyService.applyContent` signatures | whatever they are now; this plan adds a `BlockVocabulary` parameter and a `catalog()` accessor | Tasks 2, 8 |
| #415 | `SlabBand` constants if the dimension is taller | read, never copied | Task 2 |

## File Structure

Create (`M` = `modules`):

| Path | Responsibility |
|---|---|
| `M/voidcraft-model/.../model/content/VesselTemplate.java` | The template: canonical blocks and plate removals, bounds, fingerprint, bow turn |
| `.../content/VesselDeclaration.java`, `VesselLabel.java`, `VesselSpec.java` | A declaration, the label it gives its ship, the fingerprint of what it asked for |
| `.../content/VesselRecordState.java`, `VesselLedgerRecord.java`, `VesselLedgerSnapshot.java` | The ledger's types (append-only state enum) |
| `.../content/BlockVocabulary.java` | `boolean knows(BlockTypeId)`, so the catalog can refuse a block the game does not have |
| `M/voidcraft-domain/.../domain/content/VesselVolume.java` | A declaration's turned world box, for the slab, envelope and overlap checks |
| `.../domain/vessel/ShipConstructionPort.java`, `ShipConstructionException.java`, `AssembledPlate.java`, `SiteReport.java`, `Labelled.java` | The engine-specific port and its value types |
| `.../domain/vessel/VesselLedger.java`, `VesselBindings.java`, `SiteTickets.java`, `ArrivalHold.java` | The spawner's other collaborators, each one method or two |
| `.../domain/vessel/VesselReconciler.java`, `VesselBuildPlan.java` | The pure recovery table of ADR-0111 D6, and the section-by-section plans of a build |
| `M/voidcraft-application/.../application/vessel/VesselSpawner.java`, `VesselCause.java` | The one-at-a-time build pipeline, despawn and status |
| `M/voidcraft-persistence/.../persistence/space/VesselLedgerCodec.java`, `VesselLedgerStore.java`, `FileVesselLedgerStore.java`, `AsyncVesselLedger.java` | `space-vessels.dat` schema 1 and its single writer |
| `M/voidcraft-adapter-fake/.../adapter/fake/FakeVesselYard.java` | The fake `ShipConstructionPort`, with `crash(...)` |
| `M/voidcraft-adapter-vs/.../adapter/vs/VsShipConstruction.java` | The live port over `VsTestShipFixture`'s unchanged route |
| `M/voidcraft-bootstrap/.../bootstrap/space/VesselTemplateFiles.java` | Strict template reading from the operator directory and the jar |
| `M/voidcraft-bootstrap/.../bootstrap/vessel/VesselRuntime.java`, `PersistentVesselBindings.java` and the adapters | Wires the spawner to the server, the ledger file and slices 2 and 3 |
| `M/voidcraft-bootstrap/src/main/resources/data/voidcraft/space/vessels/survey_skiff.json` | The built-in worked example: `verification/issue-414-vessel-spawning/survey_skiff.json`, byte for byte |
| `scripts/vessel-spawn-smoke.sh`, `verification/issue-414-vessel-spawning/VesselWitness.java.txt`, `vessel-oracle.py` | The live proof |

Modify: `ContentLimits`, `ContentContents`, `SpaceFaultCode`, `ContentCatalog`, `SpaceContentFiles`, `ReloadReport` (if it
lists element kinds), `SpaceSkyService` (a `catalog()` accessor), `SpaceRuntime`, `SpaceDiagnostics`, `SpaceDevCommands`,
`VsTestShipFixture` (`shipsNamed`), `VoidcraftBootstrap`, `docs/space-content.md`,
`docs/dev-commands.md`, `AGENTS.md`, ADR-0109 (two gap lines), ADR-0024 (an amendment), ADR-0111 (status and measured
numbers), `SectorLayoutTest`.

Commands used throughout (after exporting `JAVA_HOME`): inward test
`./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.content.VesselTemplateTest'`; platform test
`./gradlew :test --tests 'dev.voidcraft.bootstrap.space.VesselTemplateFilesTest'`. Always `:test` for platform modules,
never bare `test`, and always quote `--tests`. Redirect long output to a file and read its tail:
`./gradlew ... --console=plain > /tmp/x.log 2>&1; grep -E 'Test.* > .*FAILED|AssertionFailedError|error:|^BUILD' /tmp/x.log`.

---

### Task 0: Reconcile with what slices 2 and 3 (and Issue #415) built

**Files:** none under `modules/`. Edit this plan's table above, and ADR-0111 where it names an assumed shape.

**Interfaces:** produces the real names and shapes for the rows of the table above. Every later task's "Consumes" block
is read against it.

- [ ] **Step 1: Bring the branch up to date.** `git fetch origin && git merge origin/main` (local merge only; never push).
  Resolve conflicts in `ContentLimits`, `ContentContents`, `ContentCatalog`, `SpaceFaultCode`, `SpaceContentFiles`,
  `SpaceRuntime` and `docs/space-content.md` by keeping both sides. Run
  `./gradlew build --console=plain > /tmp/t0-build.log 2>&1; grep -E '^BUILD' /tmp/t0-build.log` and record the test count:
  it is the baseline every later task is compared with.
- [ ] **Step 2: Answer these questions from the merged code, one line each, in the ledger.**
  1. What is slice 3's vessel entry: class constant, pack array name, fields, and where the catalog admits it?
  2. What is its persisted binding: type, file and schema, and the operations that bind and unbind?
  3. What resolves a binding to a live ship each pass, and does it handle a ship whose `ShipKey` changed?
  4. Does slice 3's bind verb exist, and what does it check?
  5. What is slice 2's region ticket: type, method, who renews it, how long it lives?
  6. Does slice 2's realizer refuse a footprint that a ship's bounds reach (`ShipLocatorPort.shipsIntersecting`)? If not,
     Task 2 adds the check to the admission of a vessel *and* a one-line guard in the realizer, with a test.
  7. Did slice 2 define a block-structure template format for stations or derelicts? If so, what is it, and can a
     vessel template be that format plus a vessel header? (Decide and write it down: two formats is not an option.)
  8. How are `ContentLimits` and `ContentContents` widened now, and what is `ContentCatalog.admit`'s signature?
  9. Is `space-objects.dat` still the only space file, and where does slice 2 write `space-objects.dat` (thread, debounce)?
  10. Did Issue #415 land a taller dimension, and if so what are `SlabBand`'s constants now?
- [ ] **Step 3: Update the plan.** Replace the "Assumed shape" column with the real one and the *Consumes* blocks that
  name `VesselBindings`, `SiteTickets` and `ArrivalHold` adapters. If slice 3 persisted bindings with a state field that
  could carry "building", say so in ADR-0111 D6 (the ledger would still stay, because it is written ahead and the
  binding is not). Record every deviation as a `Ruling:` in the ledger.
- [ ] **Step 4: Check `survey_skiff.json` against the merged block ids.** Every `block` in
  `verification/issue-414-vessel-spawning/survey_skiff.json` must be a registered block (`grep -rn 'new BlockTypeId' modules`
  and `modules/*/src/main/resources/data/voidcraft/blockstates/`). The experiment only checked that it parses.
- [ ] **Step 5: Commit** the edited plan and ADR only: `git commit -F -` with a message ending in the two attribution lines.

---

### Task 1: The template, the declaration, the label and the ledger's types

**Files:**
- Create: `VesselTemplate`, `VesselDeclaration`, `VesselLabel`, `VesselSpec`, `VesselRecordState`, `VesselLedgerRecord`,
  `VesselLedgerSnapshot`, `BlockVocabulary` under `M/voidcraft-model/src/main/java/dev/voidcraft/model/content/`
- Modify: `ContentLimits` (three components), `ContentContents` (`templates`, `vessels`)
- Test: `M/voidcraft-model/src/test/java/dev/voidcraft/model/content/VesselTemplateTest.java`, `VesselLabelTest.java`,
  `VesselLedgerTypesTest.java`; edit `ContentRecordsTest`

**Interfaces:**
- Produces (exact; the code below was compiled with `-Xlint:all` against the repository's classes and run against its real
  hulls in Phase A, and its fingerprints match the experiment's):
  - `final class VesselTemplate` with `record Block(BlockCell cell, BlockTypeId type, Optional<BlockFacing> facing)`,
    constants `HALF_EXTENT = 64`, `MIN_Y = -32`, `MAX_Y = 127`, `PLATE_RADIUS = 3`, `MAX_TITLE_CHARS = 64`,
    `Comparator<BlockCell> CELL_ORDER` (y, z, x), a constructor
    `(CelestialKey key, String title, Collection<Block> blocks, Collection<BlockCell> plateRemovals)`, `static boolean
    isPlateCell(BlockCell)`, `key()`, `title()`, `blocks()`, `plateRemovals()`, `blockCount()`, `BlockRegion bounds()`,
    `long fingerprint()`, `VesselTemplate turnedBowToward(BlockFacing bow)`, and value `equals`/`hashCode`.
  - `record VesselDeclaration(CelestialKey key, int revision, CelestialKey template, long x, long y, long z,
    BlockFacing bow)` with `MIN_REVISION = 1`, `MAX_REVISION = 9_999`.
  - `final class VesselLabel { static String of(CelestialKey, int revision); MAX_PATH_CHARS = 36 }`.
  - `final class VesselSpec { static long fingerprint(VesselTemplate, VesselDeclaration) }`.
  - `enum VesselRecordState { SPAWNING, STANDING, REMOVED }` (written by ordinal, append-only).
  - `record VesselLedgerRecord(CelestialKey key, int revision, VesselRecordState state, long specFingerprint, long
    stateTick)` with `moved(VesselRecordState, long)`; `record VesselLedgerSnapshot(List<VesselLedgerRecord> records)`
    with `MAX_RECORDS = 1_024`, `empty()`, `with(VesselLedgerRecord)`.
  - `@FunctionalInterface interface BlockVocabulary { boolean knows(BlockTypeId type); }`.
  - `ContentLimits` gains `int maxVessels`, `int maxVesselBlocks`, `int vesselBlocksPerTick` (after slice 2's components)
    with `CEILING_VESSELS = 32`, `CEILING_VESSEL_BLOCKS = 25_000`, `CEILING_VESSEL_BLOCKS_PER_TICK = 4_096` and defaults
    8, 25,000, 2,048. **The existing constructor stays and delegates with the defaults**, as `CelestialProjection`'s
    five-argument one does, so the ten call sites in tests keep compiling.
  - `ContentContents` gains `List<VesselTemplate> templates` and `List<VesselDeclaration> vessels`, with the same
    delegating constructor and `empty()` extended.

- [ ] **Step 1: Write the failing template tests.** `VesselTemplateTest`:

```java
package dev.voidcraft.model.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class VesselTemplateTest {

    private static final CelestialKey KEY = new CelestialKey("test", "tug");
    private static final BlockTypeId HULL = new BlockTypeId("voidcraft", "hull_plating");
    private static final BlockTypeId CONSOLE = new BlockTypeId("voidcraft", "helm_console");

    private static VesselTemplate.Block block(int x, int y, int z, BlockTypeId type, BlockFacing facing) {
        return new VesselTemplate.Block(new BlockCell(x, y, z), type, Optional.ofNullable(facing));
    }

    private static VesselTemplate tug() {
        return new VesselTemplate(KEY, "Tug", List.of(
                block(0, 1, 0, HULL, null), block(1, 1, 0, HULL, null), block(0, 2, 5, CONSOLE, BlockFacing.NORTH),
                block(-3, 4, -7, HULL, null)), List.of());
    }

    @Test
    @DisplayName("blocks are held in canonical order, and so two orderings of one template are equal")
    void canonical() {
        List<VesselTemplate.Block> blocks = new ArrayList<>(tug().blocks());
        Collections.reverse(blocks);
        VesselTemplate reversed = new VesselTemplate(KEY, "Tug", blocks, List.of());
        assertEquals(tug(), reversed);
        assertEquals(tug().fingerprint(), reversed.fingerprint());
        BlockCell first = tug().blocks().get(0).cell();
        assertEquals(new BlockCell(0, 1, 0), first, "bottom up, then z, then x");
    }

    @Test
    @DisplayName("any change to a block, a facing or a plate removal changes the fingerprint")
    void fingerprintSeesEverything() {
        long base = tug().fingerprint();
        assertNotEquals(base, new VesselTemplate(KEY, "Tug", List.of(
                block(0, 1, 0, HULL, null), block(1, 1, 0, HULL, null), block(0, 2, 5, CONSOLE, BlockFacing.SOUTH),
                block(-3, 4, -7, HULL, null)), List.of()).fingerprint());
        assertNotEquals(base, new VesselTemplate(KEY, "Tug", tug().blocks(), List.of(new BlockCell(3, 0, 3)))
                .fingerprint());
        assertEquals(base, new VesselTemplate(KEY, "A different title", tug().blocks(), List.of()).fingerprint(),
                "a title is for diagnostics and is not part of what a ship is");
    }

    @Test
    @DisplayName("four quarter turns come home, and a turn keeps every block")
    void turns() {
        VesselTemplate west = tug().turnedBowToward(BlockFacing.WEST);
        assertEquals(tug().blockCount(), west.blockCount());
        assertEquals(tug(), west.turnedBowToward(BlockFacing.WEST).turnedBowToward(BlockFacing.WEST)
                .turnedBowToward(BlockFacing.WEST));
        assertEquals(tug(), tug().turnedBowToward(BlockFacing.SOUTH), "south is the template's own bow");
        // The console at z = 5 faces north. With the bow turned to the west, +Z points to -X, so it is at x = -5,
        // and a north facing turns with it.
        VesselTemplate.Block console = west.blocks().stream().filter(b -> b.type().equals(CONSOLE)).findFirst()
                .orElseThrow();
        assertEquals(new BlockCell(-5, 2, 0), console.cell());
        assertEquals(Optional.of(BlockFacing.EAST), console.facing());
        assertThrows(IllegalArgumentException.class, () -> tug().turnedBowToward(BlockFacing.UP));
    }

    @Test
    @DisplayName("bounds always include the whole 7x7 plate")
    void bounds() {
        BlockRegion bounds = tug().bounds();
        assertEquals(new BlockCell(-3, 0, -7), bounds.min());
        assertEquals(new BlockCell(3, 4, 5), bounds.max());
        // A template that sits wholly off one side of the plate still has the plate inside its bounds, and one that
        // reaches below the plate layer has that depth: neither is visible in the tug, whose blocks straddle both.
        VesselTemplate off = new VesselTemplate(KEY, "", List.of(block(10, 5, 10, HULL, null),
                block(10, -4, 10, HULL, null)), List.of());
        assertEquals(new BlockCell(-3, -4, -3), off.bounds().min());
        assertEquals(new BlockCell(10, 5, 10), off.bounds().max());
        VesselTemplate below = new VesselTemplate(KEY, "", List.of(block(0, -4, 0, HULL, null)), List.of());
        assertEquals(new BlockCell(3, 0, 3), below.bounds().max(), "the plate layer tops a hull hung below it");
    }

    @Test
    @DisplayName("what a template may not be")
    void refusals() {
        assertThrows(IllegalArgumentException.class, () -> new VesselTemplate(KEY, "", List.of(), List.of()), "empty");
        assertThrows(IllegalArgumentException.class, () -> block(65, 1, 0, HULL, null), "outside x");
        assertThrows(IllegalArgumentException.class, () -> block(0, 128, 0, HULL, null), "above y 127");
        assertThrows(IllegalArgumentException.class, () -> block(0, -33, 0, HULL, null), "below y -32");
        assertThrows(IllegalArgumentException.class, () -> block(0, 1, 0, BlockTypeId.AIR, null), "air");
        assertThrows(IllegalArgumentException.class, () -> new VesselTemplate(KEY, "", List.of(
                block(0, 1, 0, HULL, null), block(0, 1, 0, CONSOLE, null)), List.of()), "two blocks at one cell");
        assertThrows(IllegalArgumentException.class, () -> new VesselTemplate(KEY, "", tug().blocks(),
                List.of(new BlockCell(4, 0, 0))), "a removal outside the plate");
        assertThrows(IllegalArgumentException.class, () -> new VesselTemplate(KEY, "", List.of(
                block(0, 0, 0, HULL, null)), List.of(new BlockCell(0, 0, 0))), "a removal of a cell that is set");
        assertThrows(IllegalArgumentException.class, () -> new VesselTemplate(KEY, "x".repeat(65), tug().blocks(),
                List.of()), "title");
        assertTrue(VesselTemplate.isPlateCell(new BlockCell(3, 0, -3)));
        assertTrue(!VesselTemplate.isPlateCell(new BlockCell(3, 1, -3)));
    }
}
```

- [ ] **Step 2: Run it and see it fail for the right reason.**
  `./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.content.VesselTemplateTest'` expects a compile failure,
  `VesselTemplate` not found. (That is not yet a RED run; Step 4's mutations are what prove the tests bite.)
- [ ] **Step 3: Write the types.** Create the files with exactly the code below. `VesselTemplate` first.

```java
package dev.voidcraft.model.content;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * A ship as data: the blocks a content vessel is built from, relative to the centre of the assembled plate
 * (ADR-0111 D2).
 *
 * <p>Cell {@code (0, 0, 0)} is the middle block of the 7x7 stone plate the assembler item turns into a ship,
 * {@code +Z} is the bow, {@code +X} is port and {@code +Y} is up (ADR-0062). The plate is part of every ship, so the
 * blocks here are what is committed on top of it, plus {@linkplain #plateRemovals() the plate cells the template
 * empties}. A template holds blocks and nothing else: no block entity, no inventory, no power.
 *
 * <p>Immutable, and canonical: blocks are held in the order {@code y}, {@code z}, {@code x} with one per cell, so two
 * templates that place the same blocks are equal however their file was written, and share a
 * {@link #fingerprint()}.
 */
public final class VesselTemplate {

    /** The most cells either side of the plate centre, on x and on z. */
    public static final int HALF_EXTENT = 64;

    /** The lowest {@code y} relative to the plate layer. */
    public static final int MIN_Y = -32;

    /** The highest {@code y} relative to the plate layer. */
    public static final int MAX_Y = 127;

    /** The plate reaches this far from its centre block on x and z. */
    public static final int PLATE_RADIUS = 3;

    /** The longest title. */
    public static final int MAX_TITLE_CHARS = 64;

    /**
     * One block of a template.
     *
     * @param cell where, relative to the plate centre
     * @param type what
     * @param facing which way it points, when it has a front
     */
    public record Block(BlockCell cell, BlockTypeId type, Optional<BlockFacing> facing) {

        public Block {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(facing, "facing");
            if (type.equals(BlockTypeId.AIR)) {
                throw new IllegalArgumentException("air is not a block of a template; empty a cell with remove");
            }
            if (Math.abs(cell.x()) > HALF_EXTENT || Math.abs(cell.z()) > HALF_EXTENT
                    || cell.y() < MIN_Y || cell.y() > MAX_Y) {
                throw new IllegalArgumentException(cell + " is outside x and z within " + HALF_EXTENT + " and y "
                        + MIN_Y + ".." + MAX_Y + " of the plate centre");
            }
        }
    }

    /** The canonical order: bottom up, then along the keel, then across (the order a build commits in). */
    public static final Comparator<BlockCell> CELL_ORDER = Comparator.comparingInt(BlockCell::y)
            .thenComparingInt(BlockCell::z).thenComparingInt(BlockCell::x);

    private final CelestialKey key;
    private final String title;
    private final List<Block> blocks;
    private final List<BlockCell> plateRemovals;
    private final long fingerprint;

    /**
     * @param key the template's key
     * @param title a name for diagnostics, possibly empty
     * @param blocks the blocks, one per cell, at least one, at most {@link ContentLimits#CEILING_VESSEL_BLOCKS}
     * @param plateRemovals plate cells the build empties; none may also hold a block
     * @throws IllegalArgumentException when any of that is not so
     */
    public VesselTemplate(
            CelestialKey key, String title, Collection<Block> blocks, Collection<BlockCell> plateRemovals) {
        this.key = Objects.requireNonNull(key, "key");
        this.title = Objects.requireNonNull(title, "title");
        if (title.length() > MAX_TITLE_CHARS) {
            throw new IllegalArgumentException("a title is at most " + MAX_TITLE_CHARS + " characters");
        }
        List<Block> sorted = new ArrayList<>(Objects.requireNonNull(blocks, "blocks"));
        sorted.sort(Comparator.comparing(Block::cell, CELL_ORDER));
        if (sorted.isEmpty()) {
            throw new IllegalArgumentException("a template places at least one block");
        }
        if (sorted.size() > ContentLimits.CEILING_VESSEL_BLOCKS) {
            throw new IllegalArgumentException("a template places at most " + ContentLimits.CEILING_VESSEL_BLOCKS
                    + " blocks, got " + sorted.size());
        }
        Set<BlockCell> cells = new HashSet<>();
        for (Block block : sorted) {
            if (!cells.add(block.cell())) {
                throw new IllegalArgumentException("two blocks at " + block.cell());
            }
        }
        List<BlockCell> removals = new ArrayList<>(Objects.requireNonNull(plateRemovals, "plateRemovals"));
        removals.sort(CELL_ORDER);
        Set<BlockCell> seen = new HashSet<>();
        for (BlockCell cell : removals) {
            if (!isPlateCell(cell)) {
                throw new IllegalArgumentException(cell + " is not a plate cell, so there is nothing to remove");
            }
            if (cells.contains(cell) || !seen.add(cell)) {
                throw new IllegalArgumentException(cell + " is both removed and set, or removed twice");
            }
        }
        this.blocks = List.copyOf(sorted);
        this.plateRemovals = List.copyOf(removals);
        this.fingerprint = computeFingerprint(this.blocks, this.plateRemovals);
    }

    /**
     * @param cell a cell relative to the plate centre
     * @return whether the assembled plate has a block there: the 7x7 square on the plate layer
     */
    public static boolean isPlateCell(BlockCell cell) {
        return cell.y() == 0 && Math.abs(cell.x()) <= PLATE_RADIUS && Math.abs(cell.z()) <= PLATE_RADIUS;
    }

    /** @return the template's key */
    public CelestialKey key() {
        return key;
    }

    /** @return its title, possibly empty */
    public String title() {
        return title;
    }

    /** @return the blocks in canonical order */
    public List<Block> blocks() {
        return blocks;
    }

    /** @return the plate cells the build empties, in canonical order */
    public List<BlockCell> plateRemovals() {
        return plateRemovals;
    }

    /** @return how many blocks it places, not counting the plate */
    public int blockCount() {
        return blocks.size();
    }

    /**
     * @return the box holding every block and the whole plate: what the ship occupies, relative to the plate centre
     */
    public BlockRegion bounds() {
        int minX = -PLATE_RADIUS;
        int maxX = PLATE_RADIUS;
        int minY = 0;
        int maxY = 0;
        int minZ = -PLATE_RADIUS;
        int maxZ = PLATE_RADIUS;
        for (Block block : blocks) {
            BlockCell c = block.cell();
            minX = Math.min(minX, c.x());
            maxX = Math.max(maxX, c.x());
            minY = Math.min(minY, c.y());
            maxY = Math.max(maxY, c.y());
            minZ = Math.min(minZ, c.z());
            maxZ = Math.max(maxZ, c.z());
        }
        return BlockRegion.between(new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ));
    }

    /**
     * The first 64 bits of the SHA-256 of the template's canonical text, so that reformatting a file never reads as
     * a change. The text is one line per block, {@code y,z,x,type,FACING-or--}, and one per plate removal,
     * {@code R,y,z,x}, all sorted as strings and joined by newlines. A title is not part of it.
     *
     * @return the fingerprint
     */
    public long fingerprint() {
        return fingerprint;
    }

    /**
     * This template turned about the vertical so that what faced {@code +Z} faces {@code bow}.
     *
     * <p>A quarter turn takes {@code (x, z)} to {@code (x fx - z fz, x fz + z fx)} for the direction {@code (fx, fz)}
     * that {@code +X} is turned to, which for a bow {@code (bx, bz)} is {@code (bz, -bx)}. {@code UP} and {@code DOWN}
     * facings are unchanged. The plate is square, so its removals map onto plate cells.
     *
     * @param bow a horizontal facing
     * @return the turned template, with the same key and title
     * @throws IllegalArgumentException when {@code bow} is {@code UP} or {@code DOWN}
     */
    public VesselTemplate turnedBowToward(BlockFacing bow) {
        Objects.requireNonNull(bow, "bow");
        if (bow == BlockFacing.UP || bow == BlockFacing.DOWN) {
            throw new IllegalArgumentException("a vessel turns about the vertical only, not to face " + bow);
        }
        int fx = bow.stepZ();
        int fz = -bow.stepX();
        List<Block> turned = new ArrayList<>(blocks.size());
        for (Block block : blocks) {
            turned.add(new Block(turn(block.cell(), fx, fz), block.type(), block.facing().map(f -> turn(f, fx, fz))));
        }
        List<BlockCell> removals = new ArrayList<>(plateRemovals.size());
        for (BlockCell cell : plateRemovals) {
            removals.add(turn(cell, fx, fz));
        }
        return new VesselTemplate(key, title, turned, removals);
    }

    private static BlockCell turn(BlockCell c, int fx, int fz) {
        return new BlockCell(c.x() * fx - c.z() * fz, c.y(), c.x() * fz + c.z() * fx);
    }

    private static BlockFacing turn(BlockFacing f, int fx, int fz) {
        if (f == BlockFacing.UP || f == BlockFacing.DOWN) {
            return f;
        }
        int nx = f.stepX() * fx - f.stepZ() * fz;
        int nz = f.stepX() * fz + f.stepZ() * fx;
        for (BlockFacing candidate : BlockFacing.values()) {
            if (candidate.stepY() == 0 && candidate.stepX() == nx && candidate.stepZ() == nz) {
                return candidate;
            }
        }
        throw new IllegalStateException("no horizontal facing steps (" + nx + ", " + nz + ")");
    }

    private static long computeFingerprint(List<Block> blocks, List<BlockCell> removals) {
        List<String> lines = new ArrayList<>(blocks.size() + removals.size());
        for (Block block : blocks) {
            BlockCell c = block.cell();
            lines.add(String.format(Locale.ROOT, "%d,%d,%d,%s,%s", c.y(), c.z(), c.x(), block.type(),
                    block.facing().map(Enum::name).orElse("-")));
        }
        for (BlockCell c : removals) {
            lines.add(String.format(Locale.ROOT, "R,%d,%d,%d", c.y(), c.z(), c.x()));
        }
        lines.sort(Comparator.naturalOrder());
        try {
            byte[] sum = MessageDigest.getInstance("SHA-256")
                    .digest(String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
            long value = 0;
            for (int i = 0; i < 8; i++) {
                value = (value << 8) | (sum[i] & 0xffL);
            }
            return value;
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError("every JDK has SHA-256", impossible);
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof VesselTemplate that && key.equals(that.key) && title.equals(that.title)
                && blocks.equals(that.blocks) && plateRemovals.equals(that.plateRemovals);
    }

    @Override
    public int hashCode() {
        return Objects.hash(key, title, blocks, plateRemovals);
    }

    @Override
    public String toString() {
        return "VesselTemplate[" + key + ", " + blocks.size() + " blocks, fingerprint "
                + String.format(Locale.ROOT, "%016x", fingerprint) + "]";
    }
}
```

  The other seven files are in the "Validated code" appendix at the end of this plan: `VesselDeclaration`, `VesselLabel`,
  `VesselSpec`, `VesselRecordState`, `VesselLedgerRecord`, `VesselLedgerSnapshot`, `BlockVocabulary`. Write them exactly.
  Then widen `ContentLimits` and `ContentContents` with the delegating constructors described above, and add
  `CEILING_VESSELS`, `CEILING_VESSEL_BLOCKS` and `CEILING_VESSEL_BLOCKS_PER_TICK` to `ContentLimits`'s `requireWithin` list.
- [ ] **Step 4: Run the tests, then mutation-check them.**
  `./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.content.*' --console=plain` must pass. Then, one at a time,
  break the code and watch the named test fail, and restore it: (a) `turn(BlockCell,...)` returns `new BlockCell(c.x() * fx -
  c.z() * fz, c.y(), c.x() * fz - c.z() * fx)` and `turns` fails; (b) drop `block.facing()` from the fingerprint line and
  `fingerprintSeesEverything` fails; (c) skip the plate in `bounds()` and `bounds` fails; (d) skip the `AIR` check and
  `refusals` fails; (e) delete `removals` from the fingerprint and `fingerprintSeesEverything` fails. List them in the ledger.
- [ ] **Step 5: Write `VesselLabelTest`, `VesselLedgerTypesTest` and the `ContentRecordsTest` ceilings.** `VesselLabelTest`:
  the label matches `[a-z0-9-]{1,64}`, is at most 58 characters for a 64-character path and revision 9,999, starts
  `vessel-<path>-r<revision>-`, differs between two namespaces and between two revisions, and is stable (a golden:
  `VesselLabel.of(new CelestialKey("voidcraft", "Cradle_Skiff/Alpha"), 1)` is `vessel-cradle-skiff-alpha-r1-1e64c3e9`).
  `VesselLedgerTypesTest`: `with` adds, replaces by `(key, revision)` and keeps order; 1,025 records are refused; a duplicate
  is refused. `ContentRecordsTest`: each new limit refuses a value over its ceiling and `standard()` is 8, 25,000, 2,048.
- [ ] **Step 6: Compile every module and run the formatter.**
  `./gradlew :voidcraft-model:test :voidcraft-domain:test :voidcraft-persistence:test :voidcraft-replication:test
  classes testClasses checkFormat --console=plain` (the delegating constructors keep the old call sites compiling).
- [ ] **Step 7: Commit** `Issue #414: the vessel template, declaration, label and ledger types` with the attribution lines.

---

### Task 2: Admit a vessel: the catalog, its refusals and their fault codes

**Files:**
- Create: `M/voidcraft-domain/src/main/java/dev/voidcraft/domain/content/VesselVolume.java`
- Modify: `ContentCatalog` (admit vessels; `vessels()`, `template(key)`, `vesselVolume(key)`, a `BlockVocabulary` parameter),
  `SpaceFaultCode` (append `VESSEL_TOO_LARGE`, `UNKNOWN_BLOCK`, `SITE_OVERLAPS_CONTENT`), `SectorLayoutTest`
- Test: `M/voidcraft-domain/src/test/java/dev/voidcraft/domain/content/VesselCatalogTest.java`

**Interfaces:**
- Consumes: `VesselDeclaration`, `VesselTemplate`, `BlockVocabulary`, `ContentLimits.maxVessels/maxVesselBlocks`,
  `SlabBand`, `SectorLayout.envelopeMetres()`, `ObjectPlanner` (for planned objects near a volume).
- Produces: `ContentCatalog.admit(ContentContents, SectorLayout, Set<CelestialKey>, BlockVocabulary)`;
  `List<VesselDeclaration> vessels()`; `Optional<VesselTemplate> template(CelestialKey)`;
  `record VesselVolume(WorldAabb box)` with `static VesselVolume of(DimensionKey, VesselDeclaration, VesselTemplate)` (the
  template turned to the bow, placed at `at`, plus 8 m; `WorldAabb` is the existing `dev.voidcraft.model.space` record); a `Refusal` of kind `vessel` for each reason below. The old three-argument `admit`
  stays and passes a vocabulary that knows every block, which only tests use.

Refusals, each with its code (`SpaceFaultCode`), emitted here and pinned in `SectorLayoutTest.codeSetIsPinned`:

| Reason | Code |
|---|---|
| key not replicable, or the same key as a body, region, curated object, or generated shape | `KEY_NOT_REPLICABLE`, `DUPLICATE_KEY` (reuse) |
| the same vessel id declared twice | `DUPLICATE_KEY`; the first is kept |
| more than `max_vessels` | `REGISTRY_FULL` (reuse) |
| `at` or the volume leaves the envelope | `OUTSIDE_ENVELOPE` (reuse) |
| the turned template at `at` leaves the slab, with `SlabBand.EDGE_MARGIN_METRES` | `NOT_IN_SLAB` (reuse; extend its Javadoc to say "or a vessel's hull") |
| `template.blockCount() > maxVesselBlocks` | `VESSEL_TOO_LARGE` (new) |
| a block `BlockVocabulary` does not know | `UNKNOWN_BLOCK` (new), the detail names the first three |
| the volume plus 8 m meets a curated object, a planned object, or another vessel's volume | `SITE_OVERLAPS_CONTENT` (new) |

- [ ] **Step 1: Write the failing tests.** `VesselCatalogTest` has one `@Nested` class per row. Each builds a
  `ContentContents` with one good vessel (the `tug` template of Task 1, at `(150000, 128, 0)`), asserts the good vessel is
  admitted and appears in `vessels()`, then breaks one thing and asserts the vessel is **not** admitted, the refusal's code
  and that its detail names the cause, and that **the rest of the contents are still admitted** (a distribution beside
  it). Specific cases that must exist: a curated object whose centre is 5 m from the volume; a planned object found by
  planning the one cell the volume touches; two vessels 20 m apart whose volumes overlap; a template turned `WEST` whose
  turned `x` extent leaves the slab in `y`; `at.y = 319` with a hull 5 high; a template naming `nonexistent:block`
  (vocabulary refuses it) and one naming `minecraft:stone` (accepted); 9 vessels with `max_vessels` 8; a template of 26
  blocks with `max_vessel_blocks` 25; and a vessel whose `at` is at `x = 6,499,990`, which leaves the envelope once the
  volume is counted. And a **golden**: `fingerprint()` of the catalog changes when a vessel is added (so a reload notices).
- [ ] **Step 2: Run it, see it fail.** Expect compile failures for the new accessors, then, once stubs exist, assertion
  failures. Do not skip the failing run.
- [ ] **Step 3: Implement admission** in `ContentCatalog.admit`, element by element in declaration order, exactly as
  distributions are: each refusal appended to `refusals`, nothing thrown. Compute the volume once per vessel. For planned
  objects, ask the planner for the cells the volume touches (a volume is at most 129 x 129 m, so at most 4 cells of 512 m)
  and compare their objects' spheres with the volume plus 8 m. If Task 0 found the realizer lacks the ship-bounds guard, add
  it there now with its own test (`shipsIntersecting` through the existing `ShipLocatorPort`), because a density raise can
  put an asteroid into a hull that stands.
- [ ] **Step 4: Run the domain tests and mutation-check.** `./gradlew :voidcraft-domain:test :voidcraft-model:test
  --tests 'dev.voidcraft.*.content.*' --console=plain`. Mutations: drop the `+ 8` margin and the overlap test fails; compare
  the *unturned* extent and the turned-slab test fails; drop the vocabulary check and the unknown-block test fails; return
  from admission on the first refusal and the "rest still admitted" assertions fail.
- [ ] **Step 5: Commit** `Issue #414: admit a vessel, with its refusals and three fault codes`.

---

### Task 3: Read a template and a declaration: strict files, jar and operator directory

**Files:**
- Create: `M/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/space/VesselTemplateFiles.java`,
  `M/voidcraft-bootstrap/src/main/resources/data/voidcraft/space/vessels/survey_skiff.json`
- Modify: `SpaceContentFiles` (`vessels` root key; `max_vessels`, `max_vessel_blocks`, `vessel_blocks_per_tick` limit keys;
  `overlay` replaces vessels by key; templates resolved for every declaration), `ReloadReport` if it lists element kinds
- Test: `M/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/space/VesselTemplateFilesTest.java`; edit
  `SpaceContentFilesTest`, `ReloadReportTest`

**Interfaces:**
- Consumes: `StrictJson` (package-private, same package), `VesselTemplate`, `VesselDeclaration`, `LogText`.
- Produces: `VesselTemplateFiles.read(CelestialKey key, Path worldDirectory) -> TemplateResult` where
  `TemplateResult(Optional<VesselTemplate> template, List<String> errors)`, looking for
  `<worldDirectory>/vessels/<namespace>/<path>.json` first and the jar resource
  `/data/<namespace>/space/vessels/<path>.json` second; `static VesselTemplate parse(String json, CelestialKey key) throws
  TemplateRefusal`, a package-private checked exception (with `serialVersionUID`) whose message is the one-line reason. `SpaceContentFiles.parse` returns the declarations in
  `ParseResult.contents().vessels()` and the loaded templates in `.templates()`, and counts every dropped declaration in
  `droppedElements`.

- [ ] **Step 1: Write the failing tests.** `VesselTemplateFilesTest` has, for the format of ADR-0111 D2:
  - **the worked example**: `survey_skiff.json` (copied byte for byte from `verification/issue-414-vessel-spawning/`) loads
    from the jar; `blockCount()` is 299; `fingerprint()` is `0x1ab308639c5b9cd1` (the experiment's value); its bounds are
    x -3..3, y 0..5, z -7..6; and it contains exactly one `voidcraft:helm_console`, one `voidcraft:main_engine`, two
    `voidcraft:pressure_door`.
  - **a golden round trip** against two real hulls: `EndeavourHull.targetDrone()` and `EscapePodHull.blueprint()` are
    written by a helper in the test (greedy boxes, as `VesselTemplateExperiment.encode` does: copy that method into the test)
    and read back through `parse`; the template equals one built straight from the blueprint, and the fingerprints are
    `5dca7731fc6e1b74` and `49a3f897165f8785`.
  - **the thirteen refusals** the experiment printed, each with its exact one-line reason: copy the thirteen strings from
    `verification/issue-414-vessel-spawning/experiment-output.txt`, and add: a `remove` of a plate cell is kept as a plate
    removal while a `remove` of any other cell only undoes an earlier operation; a `fill` whose box is given with its corners
    swapped covers the same cells; a later operation replaces an earlier at one cell; a file over 1 MiB; a template filed under
    one key and named another inside; a key that is not `[a-z0-9_]+(/[a-z0-9_]+)*` in its path (`../x`, `a//b`, `A`, `a.b`,
    a leading slash) is refused **before any file is opened**, proved by a test that makes the operator directory a path
    whose parent holds a decoy file the traversal would reach.
  - **precedence**: an operator file with the same key wins over the jar's, and a missing file falls to the jar.
  `SpaceContentFilesTest` adds: `vessels` is an allowed root key; a declaration with a revision of 0 or 10,000, a bow of `up`,
  a key with no colon, a non-integer `at`, a missing `template`, an unknown key inside `spawn` is dropped and named while the
  rest applies; a repeated vessel id keeps the first and names the later; the three limit keys fall back with a warning past
  their ceiling; a declaration whose template cannot be read is dropped and named with the template's reason, counted in
  `droppedElements`, so a reload that drops everything changes nothing (the slice-1 guard).
- [ ] **Step 2: Run, see them fail** (`./gradlew :test --tests 'dev.voidcraft.bootstrap.space.VesselTemplateFilesTest'`).
- [ ] **Step 3: Implement.** The decoder is the experiment's `decode`, hardened as a class: read with `StrictJson.parse`,
  allow exactly the keys of D2, apply operations in order into a `LinkedHashMap<BlockCell, Placement>` and a
  `Set<BlockCell> removedPlateCells` (a `remove` that covers a plate cell and is not set again afterwards becomes a plate
  removal), and build the `VesselTemplate`. Check the operation volume before expanding it. Resolve a template only for a
  declaration that names it. Strip nothing silently: every refusal is one line naming the key and the reason, passed through
  `LogText.safe` before it reaches a log.
- [ ] **Step 4: Run the bootstrap space tests** (`./gradlew :test --tests 'dev.voidcraft.bootstrap.space.*'`) and
  mutation-check: skip the traversal check and the decoy test fails; expand the fill before checking its volume and the
  too-many-cells test fails by running out of time, so give that test a timeout of 5 seconds; allow `minecraft:air` and the
  air test fails; stop recording plate removals and the plate-removal test fails; read the jar before the operator file and
  the precedence test fails.
- [ ] **Step 5: Commit** `Issue #414: read vessel templates and declarations strictly`.

---

### Task 4: The ledger on disk

**Files:**
- Create: `VesselLedgerCodec`, `VesselLedgerStore`, `FileVesselLedgerStore`, `AsyncVesselLedger` in
  `M/voidcraft-persistence/src/main/java/dev/voidcraft/persistence/space/`, and `VesselLedger` in
  `M/voidcraft-domain/src/main/java/dev/voidcraft/domain/vessel/`
- Test: `M/voidcraft-persistence/src/test/java/dev/voidcraft/persistence/space/VesselLedgerCodecTest.java`,
  `FileVesselLedgerStoreTest.java`, `AsyncVesselLedgerTest.java`

**Interfaces:**
- Consumes: `VesselLedgerSnapshot`, `SpaceCodec.frame` and `decodeFramed` (package-private, same package),
  `CorruptSpaceDataException`, `UnsupportedSpaceSchemaException`.
- Produces: `dev.voidcraft.domain.vessel.VesselLedger`:

```java
public interface VesselLedger {
    /** @return false when the file could not be read or is newer than this build: nothing may be spawned */
    boolean usable();
    /** @return why it is not usable, or an empty string */
    String unusableReason();
    List<VesselLedgerRecord> records();
    Optional<VesselLedgerRecord> record(CelestialKey key, int revision);
    /** Adds or replaces a record, writes the whole ledger, and calls {@code onDurable} on the game thread, from
     *  {@link #drain()}, once the write has finished. If the write fails, {@code onFailed} runs there instead. */
    void put(VesselLedgerRecord record, Runnable onDurable, Runnable onFailed);
    /** Runs the callbacks of finished writes. Game thread, once a tick. */
    void drain();
}
```

  `VesselLedgerStore { Optional<VesselLedgerSnapshot> load(); void save(VesselLedgerSnapshot); }` and
  `FileVesselLedgerStore(Path directory, VesselLedgerCodec)` writing `space-vessels.dat` through a temporary sibling and an
  atomic move, never deleting a file it cannot read. `AsyncVesselLedger(VesselLedgerStore)` implements `VesselLedger` over
  one daemon thread named `voidcraft-vessel-ledger-writer` and a `ConcurrentLinkedQueue<Runnable>` of completions; `put`
  updates the in-memory snapshot first and writes a copy; `flushForShutdown()` waits up to 30 s for the writer.

- [ ] **Step 1: Write the failing tests.** The codec (the shape is validated; Phase A ran it): round trip of two records
  (101 bytes); empty is 16 bytes; a flipped last byte is `CorruptSpaceDataException` ("checksum mismatch"); a frame of
  version 2 is `UnsupportedSpaceSchemaException`; a truncated body; a declared count of `0x7f000000`; trailing bytes; a
  state ordinal of 3; a duplicate `(key, revision)`; a **golden**: the bytes of a fixed two-record ledger are pinned as a hex
  string, so a reordered field fails. The store: a missing file loads `Optional.empty()`; a save leaves no `.tmp`; a corrupt
  file throws on load **and is still byte-identical afterwards**; a save over an unwritable directory throws
  `UncheckedIOException`. The async ledger: `put` then `drain()` runs `onDurable` once and the file holds the record; a
  store that throws runs `onFailed`, not `onDurable`; callbacks run only from `drain()`, never on the writer thread (assert
  `Thread.currentThread()` is the test thread); two `put`s in a row both land, in order; a ledger over a corrupt file is
  `usable() == false` with a reason, **spawns nothing, and `put` is refused** (a named `IllegalStateException`) so nothing can
  overwrite the file.
- [ ] **Step 2: Run, see them fail.** `./gradlew :voidcraft-persistence:test --tests 'dev.voidcraft.persistence.space.*Vessel*'`.
- [ ] **Step 3: Implement.** The codec is in the Phase A validated appendix. `AsyncVesselLedger` mirrors
  `AsyncComponentPersistence`'s drain pattern.
- [ ] **Step 4: Run and mutation-check.** Swap the order of `revision` and `state` in `encode` only and the golden fails; make
  `drain` run callbacks on the writer thread and the thread assertion fails; delete the atomic move and the "no `.tmp`" test
  fails; make `put` write before updating memory and the "two puts" test fails.
- [ ] **Step 5: Commit** `Issue #414: the vessel ledger, written by one writer, never over a file it cannot read`.

---

### Task 5: The construction port and its fake

**Files:**
- Create: `ShipConstructionPort`, `ShipConstructionException`, `AssembledPlate`, `SiteReport`, `Labelled`,
  `VesselBindings`, `SiteTickets`, `ArrivalHold` in `M/voidcraft-domain/.../domain/vessel/`;
  `FakeVesselYard` in `M/voidcraft-adapter-fake/.../adapter/fake/`
- Test: `M/voidcraft-adapter-fake/src/test/java/dev/voidcraft/adapter/fake/ShipConstructionPortContractTest.java`

**Interfaces (exact):**

```java
package dev.voidcraft.domain.vessel;

public interface ShipConstructionPort {

    /** Whether a hull volume is fit to build into. Never loads a chunk. */
    SiteReport inspectSite(DimensionKey dimension, BlockRegion hullVolume, BlockRegion plateFootprint);

    /**
     * Builds the 7x7 plate at {@code plateCentre}, assembles it and sets {@code label} on the ship in the same call.
     * At most one ship is created; on a refusal the world is put back where it can be.
     */
    AssembledPlate assemble(DimensionKey dimension, BlockCell plateCentre, String label)
            throws ShipConstructionException;

    /** The ship's key once Voidcraft has discovered it. */
    Optional<ShipKey> shipOf(AssembledPlate plate);

    /** Every ship carrying {@code label}, by current key, and how many carry it that Voidcraft has not discovered. */
    Labelled shipsLabelled(String label);

    /** Whether any player is aboard, by the rule station proximity uses. */
    boolean crewAboard(ShipKey ship);

    /** Deletes the ship through the engine's own command. @return whether it is gone */
    boolean delete(ShipKey ship);
}

public record AssembledPlate(long engineShipId, BlockCell plateCentre) { }
public record Labelled(List<ShipKey> ships, int undiscovered) { }
public record SiteReport(Kind kind, String detail) {
    public enum Kind { CLEAR, NOT_RESIDENT, BLOCKS_IN_VOLUME, SHIP_IN_VOLUME, ENTITY_IN_VOLUME }
}
public final class ShipConstructionException extends Exception { /* serialVersionUID; the reason is the message */ }
public interface VesselBindings {
    void bind(CelestialKey vessel, ShipKey ship);
    void unbind(CelestialKey vessel);
    Optional<ShipKey> boundTo(CelestialKey vessel);
}
public interface SiteTickets { void renew(DimensionKey dimension, BlockRegion worldBox); }
public interface ArrivalHold { void hold(ShipKey ship); void arrived(ShipKey ship); }
```

The fake's contract (what `FakeVesselYard` must do; the contract test pins each line):

- `assemble` adds a plate ship through `FakeShipWorld.addShip` with its own far model region (as
  `FakeScenarioStage.spawnPlate` does), records the label, refuses with a `ShipConstructionException` when the plate site
  holds a world block it was told about (`placeWorldBlock`) or when told to (`refuseNext(reason)`), and creates **at most one
  ship** per call. The ship is *undiscovered* until the next `world.reconcileLifecycle()`.
- `shipOf` is empty while undiscovered and the ship's key after; `shipsLabelled` counts an undiscovered ship in
  `undiscovered()` and a discovered one in `ships()`, and finds a ship **only by the exact label** (not a prefix, not a
  case change).
- `inspectSite` answers `NOT_RESIDENT` for a region the test marked unloaded, `BLOCKS_IN_VOLUME` when a world block was
  placed in it, `SHIP_IN_VOLUME` when any ship's claim overlaps it (a ship the test parked there, or an earlier plate),
  `ENTITY_IN_VOLUME` when the test put a player there, else `CLEAR`.
- `crewAboard` reflects `FakeShipWorld.placeActor`. `delete` removes the ship and returns `true`; deleting a ship that is not
  there returns `true`, as `VsTestShipFixture.delete` does.
- **`crash(boolean keepUnsavedShips, boolean remintKeys)`** models a hard stop: ships assembled since the last `save()`
  vanish unless `keepUnsavedShips`; with `remintKeys` every surviving ship comes back under a freshly minted key (the
  next counter value, so no ship keeps the key it had); labels survive with their ship; the world blocks of a surviving
  ship are as they were. `save()` marks every ship so far as saved.

- [ ] **Step 1: Write the failing contract test**, one `@Test` per line of the contract above, and one that is the
  *definition* of the crash model: assemble A, `reconcile`, `save()`, assemble B, `reconcile`, then `crash(true, true)`
  leaves both ships alive under keys that are not their old ones; `crash(false, false)` leaves A alone under its old key and
  B gone. The class is written so the same assertions can later run against `VsShipConstruction` in a live harness.
- [ ] **Step 2: Run it, see it fail.** `./gradlew :voidcraft-adapter-fake:test --tests '*ShipConstructionPortContractTest'`.
- [ ] **Step 3: Implement the types and `FakeVesselYard`.**
- [ ] **Step 4: Run, then mutation-check:** match a label by prefix and the exact-label test fails; create two ships on one
  call and the at-most-one test fails; let `crash(false, ...)` keep unsaved ships and the crash-model test fails.
- [ ] **Step 5: Run the architecture gates** (`./gradlew checkArchitectureSources checkArchitectureBytecode
  --console=plain`) and `ShipApiSurfaceTest`: the new package must not appear in the Ship API's surface.
- [ ] **Step 6: Commit** `Issue #414: the ship construction port, and a fake that can crash`.

---

### Task 6: The spawner, its recovery table and the crash harness

**Files:**
- Create: `VesselReconciler`, `VesselBuildPlan` in `M/voidcraft-domain/.../domain/vessel/`; `VesselSpawner`, `VesselCause` in
  `M/voidcraft-application/src/main/java/dev/voidcraft/application/vessel/`
- Test: `M/voidcraft-domain/src/test/java/dev/voidcraft/domain/vessel/VesselReconcilerTest.java`, `VesselBuildPlanTest.java`;
  `M/voidcraft-application/src/test/java/dev/voidcraft/application/vessel/VesselSpawnerTest.java`,
  `VesselSpawnerCrashTest.java`

**Interfaces:**
- Consumes: everything in Tasks 1, 2, 4 and 5; `ShipDirectory`, `ShipStatePort`, `ShipBlockPort` (the Ship API);
  `BlockMutationPlan`, `PlanId`, `BlockMutation.SetBlock`/`RemoveBlock`; `FakeShipWorld` and `FakeVesselYard` in tests.
- Produces:
  - `VesselBuildPlan.of(VesselTemplate turned, BlockCell plateCentre) -> List<List<BlockMutation>>`: whole 16-cell sections
    (cells floor-divided by 16 from the template origin), bottom up then along z then x, grouped into plans of at most
    4,096 mutations; plate removals as `RemoveBlock` in the first plan; every cell appears once; deterministic.
  - `VesselReconciler.decide(...)`: the recovery table of ADR-0111 D6 as a pure function.
  - `VesselSpawner(Deps)` with `Deps(ShipDirectory directory, ShipStatePort state, ShipBlockPort blocks,
    ShipConstructionPort yard, VesselLedger ledger, VesselBindings bindings, SiteTickets tickets,
    ArrivalHold arrival, LongSupplier gameTime)`; `catalogChanged(ContentCatalog)`,
    `tick(long serverTick)` (P3), `commit(long serverTick)` (P8), `List<String> status()`, `List<String> despawn(CelestialKey)`
    (refuses with a named `VesselRefusal` message), `Optional<VesselView> view(CelestialKey)`. Constants
    `STARTUP_GRACE_TICKS = 200`, `ATTEMPT_GAP_TICKS = 20`, `MAX_ATTEMPTS_PER_RUN = 3`, `STALL_TICKS = 600`,
    `RECONCILE_PERIOD_TICKS = 200`, `MAX_PLAN_MUTATIONS = 4_096`, `PLAN_ID_BASE = Long.MAX_VALUE - 414_000_000L`
    (far from the scenario framework's `Long.MAX_VALUE - 171_000L - run` ranges and from damage's and repair's).
  - `record VesselView(CelestialKey key, int revision, String state, Optional<VesselCause> cause, Optional<ShipKey> ship,
    boolean drifted)` and `final class VesselRefusal extends RuntimeException` (with `serialVersionUID`; its message begins
    with the reason, `VESSEL_UNKNOWN`, `VESSEL_OCCUPIED` or `VESSEL_NOT_RESOLVED`), which is what `despawn` throws and the
    command prints.
  - `enum VesselCause { STARTUP_GRACE, SITE_OCCUPIED, CHUNKS_NOT_RESIDENT, BUDGET_BACKLOG, ENGINE_REFUSED, BUILD_STALLED,
    LEDGER_UNAVAILABLE, OTHER_VESSEL_BUILDING, LABEL_AMBIGUOUS, STUCK, GAVE_UP, NO_SHIP_WITH_LABEL }`: every constant is
    produced by a branch below, and `VesselCauseTest` asserts each one is reachable by name (a constant nothing produces
    is deleted).

**The pipeline.** One vessel builds at a time; its phase is in memory only.

| Phase | Waits for | Runs in | Leaves by |
|---|---|---|---|
| `WRITING_INTENT` | `ledger.put(SPAWNING)` to report durable | P3 | `SITE`; a failed write retries after the attempt gap |
| `SITE` | tickets renewed each tick; `inspectSite` answers `CLEAR` | P3 | `ASSEMBLED`; otherwise a named deferral (`CHUNKS_NOT_RESIDENT`, `SITE_OCCUPIED`) and a retry |
| `ASSEMBLED` | (the same tick) `yard.assemble(label)` returned | P3 | `DISCOVERING`; a `ShipConstructionException` is `ENGINE_REFUSED` |
| `DISCOVERING` | `yard.shipOf(plate)` and `directory.resolve` available and `extentOf` readable | P3 | `CHECKING_PLACE` |
| `CHECKING_PLACE` | `frameOf` puts the plate centre within 1.5 m of the declared block's centre | P3 | `BUILDING`; else abort (delete unless crew aboard) |
| `BUILDING` | `arrival.hold`, then every plan committed | **P8** | `SETTLING`; a plan that is `REGION_NOT_RESIDENT` waits; 600 ticks without progress is `BUILD_STALLED` |
| `SETTLING` | `arrival.arrived` called | P3 | `WRITING_STANDING` |
| `WRITING_STANDING` | `ledger.put(STANDING)` durable | P3 | `STANDING`: `bindings.bind(key, ship)`, tickets stop being renewed |

An abort before `ASSEMBLED` builds nothing. An abort after it deletes the ship **unless `yard.crewAboard(ship)`**, in which
case the phase becomes `STUCK` and the build keeps waiting. Three aborts in one run is `GAVE_UP` until the next boot or reload.

**Recovery** (ADR-0111 D6), decided by `VesselReconciler.decide(declaration, template, record, evidence)` once the grace is
over and `shipsLabelled` reports no undiscovered ship. `Decision` is sealed: `Build`, `Adopt(ship)`, `Bind(ship, drifted)`,
`Unresolved(cause)`, `Undeclared`, `Nothing`.

| Declared | Ledger | Evidence | Decision |
|---|---|---|---|
| yes | none | (any) | `Build` |
| yes | `SPAWNING` | no labelled ship | `Build` (the intent is durable; resume at `SITE`) |
| yes | `SPAWNING` | one | `Adopt(ship)`: re-commit the whole template, then `SETTLING` onward |
| yes | `SPAWNING` | several | `Unresolved(LABEL_AMBIGUOUS)` |
| yes | `STANDING` | one | `Bind(ship, drifted = record.specFingerprint != current spec)` |
| yes | `STANDING` | none | `Unresolved(NO_SHIP_WITH_LABEL)` |
| yes | `STANDING` | several | `Unresolved(LABEL_AMBIGUOUS)` |
| yes | `REMOVED` | (any) | `Nothing` |
| no | `STANDING` | one | `Undeclared` (the ship stays, still bound or not as slice 3 decides, never touched) |
| no | none, `SPAWNING`, `REMOVED` | | `Nothing` |

- [ ] **Step 1: Write `VesselReconcilerTest`** as a table: one `@ParameterizedTest` row per line above, plus the
  during-grace rows (`undiscovered > 0` or grace not over: `Nothing`, cause `STARTUP_GRACE`), a drift row (a changed `at`, a
  changed facing, a changed template each flip `drifted`), and a revision row (a record at revision 1 and a declaration at
  revision 2 is `Build`, and the old record is `Nothing`). Write `VesselBuildPlanTest`: the skiff-sized template makes one
  plan; 9,000 blocks make three plans, each at most 4,096; the union of the plans' cells equals the template's blocks plus its
  plate removals exactly; plans are in keel-up order (no plan's lowest `y` is below an earlier plan's lowest `y`); two
  calls give equal lists; a template turned `EAST` gives plans with the cells of `turnedBowToward(EAST)`.
- [ ] **Step 2: Run, see them fail** (`./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.vessel.*'`), implement
  `VesselReconciler` and `VesselBuildPlan`, run green, mutation-check (merge the `SPAWNING`-one-ship row into `Build` and the
  adopt row fails; drop the revision from the key and the revision row fails; sort plans by `x` first and the keel-up test
  fails), commit `Issue #414: the recovery table and the build plans`.
- [ ] **Step 3: Write `VesselSpawnerTest`** over a `FakeShipWorld`, a `FakeVesselYard`, an in-memory ledger that keeps its
  durable content and delivers callbacks on `drain()`, a recording `VesselBindings`, a recording `ArrivalHold` and a
  `SiteTickets` that records renewals. Each test names the review-focus line it guards. The classes and cases:
  - `Build`: *a declared vessel is built once at its place*: after enough ticks there is exactly one ship carrying
    `VesselLabel.of(key, 1)`; the plate centre is within 1 m of the declared block's centre; its blocks are the template's
    blocks plus the 49 plate cells minus the removals; the ledger says `STANDING`; the binding names that ship; the
    effect log shows `ledger SPAWNING durable` **before** `assemble`, `arrival hold` before the first plan and `arrived`
    after the last, and `bind` after `ledger STANDING` is durable. *Nothing is built during the grace or with an unusable
    ledger.* *One at a time and paced*: three
    declarations never have two `SPAWNING`, and consecutive `assemble` calls are at least 20 ticks apart. *The budget*: a
    template of 9,000 blocks commits at most `vessel_blocks_per_tick` mutations in one `commit()` call, plus at most one whole
    plan, and `tick()` commits nothing. *Idle cost*: with every vessel standing, 1,000 ticks make zero yard calls and zero
    ledger writes.
  - `Sites`: *a player in the hull volume, a ship parked there, a block there, or an unloaded chunk* each defers with its
    cause and builds nothing; when it clears, the build proceeds; **a ship parked on the site is never adopted and never
    deleted**; a ship carrying a *different* vessel's label is never adopted.
  - `Restart`: *a second spawner over the same ledger and world never builds, never commits, and leaves a world a player
    changed (a removed block, an added block) exactly as it is.*
  - `Lost`: *a destroyed vessel (the fake retires the ship) reads `NO_SHIP_WITH_LABEL`, and 3,000 ticks later there has been
    no `assemble`.* *A renamed ship (the fake relabels it) is the same.* *Two ships with the label read `LABEL_AMBIGUOUS` and
    nothing is deleted.*
  - `Generations`: *an edited `at`, facing or template is `DRIFTED` and commits nothing; a removed declaration is
    `UNDECLARED` and the ship stays; putting it back, at the same revision, binds the ship again; raising the revision builds a
    second ship and the first is untouched.*
  - `Aborts`: *an abort after assembly deletes the ship*; *an abort with crew aboard (`FakeShipWorld.placeActor`) deletes
    nothing and the phase is `STUCK`*; *three aborts is `GAVE_UP` with its cause, and a catalog change starts a fresh count.*
  - `Despawn`: *refused with crew aboard (`VESSEL_OCCUPIED`)*; *refused when the label finds none or several
    (`VESSEL_NOT_RESOLVED`)*; *deletes only the labelled ship (park a second, unlabelled ship beside it and check it
    stands)*; *writes `REMOVED` after the delete, unbinds, and a restart builds nothing*; *a re-minted key is harmless*: after
    `yard.crash(true, false)` the despawn still finds the right ship by label.
  - `Ledger`: *an unreadable ledger stops spawning and names the cause; `put` is never called; standing vessels that were
    already bound stay bound.* *A failed write at `SPAWNING` builds nothing and retries.*
  - `Reload`: *a `catalogChanged` during a build does not interrupt it, even when it removes the declaration.*
- [ ] **Step 4: Write `VesselSpawnerCrashTest`**, the proof of Review Focus 1.

```java
package dev.voidcraft.application.vessel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class VesselSpawnerCrashTest {

    /** What the engine does to a world when the process is killed. */
    private record Kill(boolean engineKeepsUnsavedShips, boolean keysSurvive, boolean worldSavedEveryTick) {
    }

    private static final List<Kill> KILLS = List.of(
            new Kill(true, true, true), new Kill(true, false, true), new Kill(false, true, false),
            new Kill(false, false, false), new Kill(false, true, true));

    /** Thrown before the n-th observable effect, so that effect and everything after it never happens. */
    private static final class Crash extends Error {
        private static final long serialVersionUID = 1L;
        Crash(String where) {
            super(where);
        }
    }

    private static final class Fuse {
        private final int blowAt;
        private int effects;
        private final List<String> log = new ArrayList<>();
        Fuse(int blowAt) {
            this.blowAt = blowAt;
        }
        void effect(String what) {
            if (effects++ == blowAt) {
                throw new Crash(what + " (effect " + (effects - 1) + ")");
            }
            log.add(what);
        }
    }

    @Test
    @DisplayName("a kill before every effect of a whole build leaves at most one ship, a ledger that progresses, and a "
            + "second restart that changes nothing")
    void killAnywhere() {
        int total = runToTheEnd(new Fuse(Integer.MAX_VALUE)).effects;
        assertTrue(total >= 9, "a 9,000-block build has at least: intent, assemble, hold, three plans, standing, bind");
        for (Kill kill : KILLS) {
            for (int blowAt = 0; blowAt <= total; blowAt++) {
                Run run = new Run(kill);
                run.bootWithFuse(blowAt);          // runs until Crash or quiescence
                run.crash();                       // yard.crash(...), ledger loses undelivered callbacks
                String after = run.describe();
                run.bootClean();                   // a new spawner over the same world and durable ledger
                run.runTicks(3_000);
                String context = kill + " blowAt=" + blowAt + " " + run.fuseLog();
                assertTrue(run.shipsEverCarryingTheLabel() <= 1, "never two at once: " + context);
                assertTrue(run.assemblies() <= 2, "at most one rebuild after a lost ship: " + context);
                // STANDING with one ship, the template's blocks and the binding; or STANDING with no ship when the
                // engine lost it (UNRESOLVED); never SPAWNING
                run.assertEnd(kill, context);
                String settled = run.describe();
                run.crash();
                run.bootClean();
                run.runTicks(1_000);
                assertEquals(settled, run.describe(), "a second restart changes nothing: " + context);
            }
        }
    }
}
```

  `Run` builds a `FakeShipWorld`, a `FakeVesselYard`, an in-memory ledger store that keeps durable content across
  `crash()`, a template of 9,000 blocks at a declared place, and a spawner whose collaborators are the fused wrappers: each
  call that changes the world (`ledger.put`, `yard.assemble`, `yard.delete`, `blocks.commit`,
  `bindings.bind`, `arrival.hold`, `arrival.arrived`) calls `fuse.effect(name)` first. `describe()` is the sorted list of ships with label, key
  and block count, the ledger records and the binding. `FakeVesselYard.crash(kill.engineKeepsUnsavedShips(),
  !kill.keysSurvive())` and, when `kill.worldSavedEveryTick()` is false, no `save()` was ever called.
- [ ] **Step 5: Run everything, see it fail, implement `VesselSpawner`** (Review Focus 1 to 5 are what it must satisfy),
  run green: `./gradlew :voidcraft-application:test --tests 'dev.voidcraft.application.vessel.*' --console=plain`.
- [ ] **Step 6: Mutation-check every claim, and record each in the ledger.** (a) Call `assemble` before the `SPAWNING` write
  is durable: the crash test fails at the effect between them. (b) Set the label in a second call after `assemble`: the crash
  test fails. (c) On `STANDING` and no labelled ship, build again: `Lost` and the crash test fail. (d) Skip
  `arrival.hold` and the effect-order test fails. (e) Ignore `crewAboard` in an abort: `Aborts` fails. (f) Adopt a ship found at
  the site without the label: `Sites` fails. (g) Remove the one-at-a-time guard: `Build` fails. (h) Commit in `tick()`: the P8
  test fails. (i) Delete by key without checking the label: `Despawn` fails. (j) Ignore the startup grace: the grace test fails.
  A mutation that survives means the test is vacuous: fix the test first.
- [ ] **Step 7: Commit** `Issue #414: the vessel spawner, with a crash at every step`.

---

### Task 7: The live adapter: assembly, labels and the site check

**Files:**
- Create: `M/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/VsShipConstruction.java`
- Modify: `VsTestShipFixture` (add `shipsNamed(String)`), `ADR-0024` (the amendment paragraph below)
- Test: `M/voidcraft-adapter-vs/src/test/java/dev/voidcraft/adapter/vs/VsShipConstructionSectionsTest.java` (the pure
  arithmetic only: `adapter-vs` has no engine in a unit test, as ADR-0008 says)

**Interfaces:**
- Consumes: `ShipConstructionPort` and friends (Task 5), `VsTestShipFixture` (unchanged route), `VsShipAdapter`
  (`handleForEngineId`, `engineIdFor`, `shipCarrying`, `directory()`).
- Produces: `VsShipConstruction(MinecraftServer, VsTestShipFixture, VsShipAdapter) implements ShipConstructionPort`;
  `VsTestShipFixture.shipsNamed(String slug) -> List<Long>` (engine ids, from `getAllShips()` and `ServerShip.getSlug()`);
  `VsShipAdapter` is **not** changed: ADR-0111 D6 explains why the identity flush is not built, and Task 10's assertion 6
  is what would bring it back.

- [ ] **Step 1: Write the failing arithmetic test.** `VsShipConstruction.sectionRanges(BlockRegion volume)` returns the chunk
  columns a box touches (floor division by 16 on x and z) and the section indices on y for a level whose `minY` is -64: a box
  `x -3..3, z -7..6, y 124..133` at the plate centre `(150000, 128, 400)` touches chunk columns 9374..9375 by 24..25 and
  sections 11..12; a negative coordinate floors toward minus infinity, not toward zero (`x = -1` is chunk `-1`).
  `labelIsASlug`: `VesselLabel.of` output for twenty awkward keys always satisfies `[a-z0-9-]{1,64}`.
- [ ] **Step 2: Implement `VsShipConstruction`.**
  - `assemble`: `fixture.spawn(dimension, new VsTestShipPlan(x, y, z))`, then `fixture.name(engineId, label)`; if the name
    is refused the ship is deleted and the call throws (a ship without its label must never be left standing). A
    `VsTestShipSpawnException` becomes a `ShipConstructionException` with its message.
  - `shipsLabelled`: `fixture.shipsNamed(label)`, each id through `adapter.handleForEngineId`, empty ones counted as
    undiscovered.
  - `inspectSite`: chunk columns of `hullVolume` plus 8 m not loaded is `NOT_RESIDENT` (**no chunk is ever loaded by the
    check**, `level.hasChunk`); any loaded `LevelChunkSection` that is not `hasOnlyAir()` inside the volume is
    `BLOCKS_IN_VOLUME`; `fixture.shipIntersecting` is `SHIP_IN_VOLUME`; `level.getEntities(null, box, e -> true)` non-empty is
    `ENTITY_IN_VOLUME`. First hit wins in that order.
  - `crewAboard`: any `ServerPlayer` for whom `adapter.shipCarrying(player)` is that ship.
  - `delete`: `adapter.engineIdFor(ship).map(fixture::delete).orElse(true)`.
- [ ] **Step 3: Check the label round trip by reading, not trusting.** `shipsNamed` must compare `ServerShip.getSlug()` with
  `equals`, never a prefix, and `assemble` must read the slug back after setting it and refuse (deleting the ship) when it
  does not read as set.
- [ ] **Step 4: Amend ADR-0024** with a short section "Amendment (Issue #414)": production now takes D2's dependency on
  the assembler item; D3's footprint check and D5's refusals are unchanged; the first caller outside the developer suite is
  `VsShipConstruction`. Do not change its status.
- [ ] **Step 5: Run** `./gradlew :test --tests 'dev.voidcraft.adapter.vs.*' checkArchitectureSources checkArchitectureBytecode
  checkFormat --console=plain`. The live behaviour of this task is judged by Task 10, not a unit test: say so in the commit.
- [ ] **Step 6: Commit** `Issue #414: the live construction port`.

---

### Task 8: Wire it: the runtime, the slices' adapters, the diagnostics and the commands

**Files:**
- Create: `M/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/vessel/VesselRuntime.java`,
  `PersistentVesselBindings.java` (an adapter to slice 3's binding), `RegionSiteTickets.java` (an adapter to slice 2's ticket),
  `AtmosphereArrivalHold.java`
- Modify: `SpaceSkyService` (a `catalog()` accessor if Task 0 found none, and a `BlockVocabulary` parameter on
  `applyContent` and `reloadContent` so the catalog's `UNKNOWN_BLOCK` check has something to ask; both are inward code and
  name no Minecraft type), `SpaceRuntime` (supply the vocabulary, `type -> BuiltInRegistries.BLOCK.containsKey(new
  ResourceLocation(type.namespace(), type.path()))`, and hand the catalog to `VesselRuntime` after boot and after a reload), `SpaceDiagnostics` (`vesselStatus()`, `vesselDespawn(String)`),
  `SpaceDevCommands` (`space vessels status`, `space vessels despawn <key>`), `VoidcraftBootstrap` (construct the runtime
  unconditionally, tick it in `startTick` beside `spawns.tick` and commit it in `endTick` beside `repairDriver().commit`, shut
  it down in the stop path), `ContentInspector`/`inspect` (a vessel key answers with its record)
- Test: `M/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/vessel/VesselRuntimeIntegrationTest.java`,
  `SpaceDevCommandsVesselTest.java`

**Interfaces:**
- Consumes: Tasks 1 to 7; slice 3's binding and slice 2's ticket as Task 0 recorded them; the atmosphere system's
  `holdArrival` and `arrived`.
- Produces: `VesselRuntime.start(MinecraftServer, ...)`, `onCatalog(ContentCatalog)`, `tick()`, `commit()`, `shutdown()`,
  `status()`, `despawn(String)`. **Nothing here is gated by the developer-commands flag**: spawning is production; only the
  two commands are behind the flag and permission level 4, as ADR-0109 D3 put reload.

- [ ] **Step 1: Write the failing integration test.** `VesselRuntimeIntegrationTest` boots a `VesselRuntime` over a
  `FakeShipWorld`, a `FakeVesselYard` and a real `FileVesselLedgerStore` in a temp directory (so the ledger really is a
  file), with a catalog declaring the `survey_skiff` loaded from the jar: build, restart (a new runtime over the same
  directory and the same world), reload with a second vessel added, reload with the first removed, reload with an unusable
  declaration, despawn. Assert: one ship after the first boot; the file's bytes are identical after a restart; one more ship
  after the reload and **not** a rebuild of the first; `UNDECLARED` after the removal and the ship stands; the bad
  declaration is refused by name and the others carry on; a despawn with crew aboard says `VESSEL_OCCUPIED` and without
  crew deletes the labelled ship, and the file then holds `REMOVED`.
  `SpaceDevCommandsVesselTest`: `space vessels status` prints the per-vessel lines of ADR-0111 D11 in a fixed order, with the
  world position and block count of a standing vessel; `despawn` prints each refusal's name; both are refused without
  permission level 4 (the existing command tests show how).
- [ ] **Step 2: Run, see it fail; implement; run green:** `./gradlew :test --tests 'dev.voidcraft.bootstrap.vessel.*'
  --tests 'dev.voidcraft.adapter.fabric.space.*' --console=plain`.
- [ ] **Step 3: The log lines.** Every state change logs one `INFO` line, `vessel <key> r<n> SPAWNING|STANDING|REMOVED
  ship#<k>`, and a deferral logs one `WARN` per change of cause, with `LogText.safe` on every key. Test with a
  capturing appender in the integration test.
- [ ] **Step 4: Check the architecture gates and the format**, then the existing space suites for regressions:
  `./gradlew :voidcraft-replication:test :test --tests 'dev.voidcraft.bootstrap.space.*' checkArchitectureSources
  checkArchitectureBytecode checkFormat --console=plain`.
- [ ] **Step 5: Mutation-check:** construct the runtime only under the dev flag and the integration test (which does not set
  it) fails; tick the spawner but never commit it and the build never finishes; drop `onCatalog` after a reload and the
  reload step fails.
- [ ] **Step 6: Commit** `Issue #414: wire the vessel runtime, and the status and despawn commands`.

---

### Task 9: Documentation

**Files:** `docs/space-content.md`, `docs/dev-commands.md`, `AGENTS.md`, ADR-0109, ADR-0111, ADR-0024 (done in Task 7).

- [ ] **Step 1: The operator guide.** Add to `docs/space-content.md`: a section "Vessels" with the declaration, the template
  format (the table of D2 and the thirteen refusals with their reasons), the three limits in the caps table, the rules of
  ADR-0111 D7 in plain words (what a player can do, what content refrains from, what `revision` is for), what `status` shows
  and what each state and cause means, and a **worked example** that is the real `survey_skiff.json` and a real declaration,
  with `space vessels status` output **pasted from the live run of Task 10**, not written by hand. Update the "Honest gaps"
  and the first paragraph, which say vessels cannot be spawned.
- [ ] **Step 2: `docs/dev-commands.md`**: two rows (`space vessels status`, `space vessels despawn <key>`) and a line in
  the `space objects inspect` row. **`AGENTS.md`**: one bullet beside the `space content` one, naming the commands, the ADR,
  `scripts/vessel-spawn-smoke.sh` and what it decides.
- [ ] **Step 3: ADR-0109**: the Context bullet "No production code can spawn a ship in the void", D11's "Spawning a vessel
  in production is not built" and the Honest-gaps line "Vessels cannot be spawned in production" each gain "(Issue #414,
  ADR-0111)". Do not rewrite them. **ADR-0111**: status line to what is true, the Measured section to the live numbers, every
  Ruling table row to what was built.
- [ ] **Step 4: Check every number, default, bound and command in the three documents against the code**, with `grep` over
  `modules/`: `max_vessels`, `max_vessel_blocks`, `vessel_blocks_per_tick`, 64, -32, 127, 4,096, 1,024, 200, 20, 600, 3, the
  label shape, the file names. Fix the documents, not the code, unless the code is wrong.
- [ ] **Step 5: `./gradlew checkFormat`**, then commit `Issue #414: document vessel spawning`.

---

### Task 10: The live proof

**Files:**
- Create: `scripts/vessel-spawn-smoke.sh`, `verification/issue-414-vessel-spawning/VesselWitness.java.txt`,
  `verification/issue-414-vessel-spawning/vessel-oracle.py`, `verification/issue-414-vessel-spawning/pr/` (evidence)
- Modify: `AGENTS.md`'s table row for the script

It is modelled on `scripts/space-content-smoke.sh`: a dedicated server on a fresh flat world with
`-Dvoidcraft.devCommands=true`, one real client under Xvfb on **display `:100`** (`VESSEL_SMOKE_DISPLAY`), a temporary
client harness copied into the source tree and restored on exit, an operator `space-content.json` the script writes, and a
Python oracle that prints PASS or FAIL per assertion and exits non-zero on any failure. Software rendering: no frame time is
recorded. Every screenshot is looked at and described in the README.

The assertions, in order (each is one oracle line):

1. **Baseline.** Boot with no vessel declared; the client at the vessel's place, 40 m off its stern, facing it, takes a
   framebuffer (an empty sky and stars). `space vessels status` reports no vessels.
2. **It appears.** Stop; write the operator file declaring `voidcraft:cradle_skiff` from `voidcraft:survey_skiff` at
   `[150000, 128, 400]` bow `west`, revision 1; boot. Within 60 s the log has `vessel voidcraft:cradle_skiff r1 STANDING
   ship#N`; `ship list` shows one more ship; `inspect flight` puts its plate centre within 1 m of `(150000.5, 128.5, 400.5)`;
   `status` reports 348 blocks (299 and the plate's 49); the ledger file exists and its first record is `STANDING`.
3. **It is a ship the client can see.** The client at the same pose as the baseline: the framebuffer differs from the baseline
   over the hull's bounding rectangle by more than a threshold the oracle derives from the baseline's own noise (the harness
   takes two baseline frames and uses their difference as the floor), and the hull colours (the plating's) appear. The
   server's `inspect` of the ship and the client's own ship count agree.
4. **A graceful restart changes nothing.** Stop, start again: the same `ship#N` (the key is stable), exactly one ship carries
   the label (`vs rename` by slug, as in the Phase A experiment, answers once), the log has **no** `assembled` line in this
   boot, and `space-vessels.dat` is byte-identical.
5. **A modification stays.** `damage inject` (or the equivalent block removal) takes one block out of the hull; restart; the
   block count is one lower and nothing was rebuilt.
6. **A kill mid-spawn, and a kill after.** Declare a second vessel, `voidcraft:cradle_skiff_b`, and `kill -KILL` the process
   group the moment its `SPAWNING` line is in the log; restart. Exactly one ship carries `cradle_skiff_b`'s label, the ledger
   says `STANDING`, and the first vessel is untouched. (If the engine lost the ship the run still shows one ship after the
   rebuild; the oracle accepts either and prints which happened.) Then `save-all flush`, `kill -KILL` again, restart: **both
   vessels' `ShipKey`s are the same as before the kill**. This is the measurement ADR-0111 D6 leaves open; if a key differs,
   build the identity flush described in Rejected options before anything else.
7. **A malformed entry is refused whole and by name.** The same file gains a declaration of an unknown template, one of a
   template naming `nonexistent:block`, one outside the slab, one overlapping the first vessel, and a template file with a
   duplicate key. `space content reload` prints each by name; the server is up; the good vessels are untouched.
8. **A despawn is refused with a player aboard and works after.** The client is put on the deck; `despawn` says
   `VESSEL_OCCUPIED`; the client leaves; `despawn` succeeds; the ledger says `REMOVED`; restart builds nothing.
9. **Slice 3's tracking** (when Task 0 shows it exists): `objects near` from 5 km reports the vessel told to the observer, from
   a position that is not in the vessel's ship.

- [ ] **Step 1: Write the harness and the oracle** (the harness reads the client's framebuffer and ship count and writes
  `VESSEL_WITNESS` lines; the oracle reads the server log, the ledger and those lines).
- [ ] **Step 2: Run it** with `VESSEL_SMOKE_EVIDENCE=1`, repeat until it passes twice in a row, and read every screenshot
  yourself. The first live look is where the unknowns resolve: a slug that does not survive (switch to the
  `ShipMarkerAttachment` fallback of ADR-0111 Rejected options and amend D6), a commit refused from P8, a hull that does not
  discover, a site check that never finds the chunks resident. Record each in the ledger and the ADR's Honest gaps.
- [ ] **Step 3: Commit the evidence** and the README with each screenshot described (what a player sees), then
  `Issue #414: the live proof of vessel spawning`.

---

### Task 11: The full gate, the self-review and the fixes

- [ ] **Step 1:** `./gradlew build --console=plain > /tmp/final-build.log 2>&1; grep -E '^BUILD|tests completed' /tmp/final-build.log`
  green after the last code change. State the test count against Task 0's baseline.
- [ ] **Step 2:** `./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins`
  and `scripts/dedicated-server-smoke.sh` (the server must still boot, with no vessel declared, and say nothing about vessels
  but its counts).
- [ ] **Step 3: Read your own diff adversarially**, against the six lines of Review Focus and these: a `ShipKey` stored
  anywhere; a VS type in a signature; a path from the operator file to the filesystem that is not the template directory;
  an enum constant, field or fault code nothing produces; a place that deletes a ship without the label check or the crew
  check; a log line that names a key without `LogText.safe`; a sync write on the tick; a second budget counter in two
  places; every ledger transition's durable wait.
- [ ] **Step 4: One Opus 5.5 review** of `git diff <base>..HEAD`; fix every finding and re-verify each by execution, and
  record in the ledger: Critical and Important fixed with the test that went RED then GREEN; Minor fixed too.
- [ ] **Step 5:** `git status` clean; every `Ruling:` in the ledger with its cost if wrong; the final report in the
  protocol's format.

---

## Self-review

**Acceptance criteria to tasks.**

| Acceptance criterion of the issue | Where |
|---|---|
| A content entry declares a vessel and a ship with a stable Ship ID appears at the declared place | Tasks 3 (declaration), 6 (build, place check), 7 (assembly), 8 (wiring); the live proof, assertion 2. The key is ADR-0008's, stable across a graceful restart; assertions 4 and 6 compare it across a restart and a kill |
| Restart does not duplicate it, and a modified vessel keeps its modifications | Task 6 `Restart` and the crash test; the live proof, assertions 4 to 6 |
| A refused or malformed entry is refused whole with a named reason and never takes the server down | Tasks 2 and 3, with the catalog and parser refusals; Task 4 for the ledger; the live proof, assertion 7 |
| A player who boards, damages or takes a vessel changes it durably | Nothing is built to do it: ADR-0111 D7 and fact 11; Task 6 `Restart` proves content leaves it alone; the live proof, assertion 5 |
| Documented in the operator guide with a worked example | Task 9, with real output from Task 10 |
| Required tests: schema and refusals; idempotent spawn across a restart; a dedicated server test; a live check with a real client | Tasks 1 to 3; Task 6 and 8; `scripts/dedicated-server-smoke.sh` in Task 11; Task 10 |
| Invariants: Ship API only; server authority; the generation rule; budgeted | ADR-0111 D12, mapped to Tasks 5 to 7, the tripwire test, Task 6 `Generations`, Task 6's budget and idle tests |

**Placeholder scan.** The plan names every file, type and test, and gives the exact code of the pure types and the crash
harness's shape. It does not give the whole of `VesselSpawner`, `VsShipConstruction` or the live harness: those are specified by
a phase table, a decision table, a contract and a list of named tests that each fail first, which is what the executor needs and
what depends on slice 2 and 3's merged code. The one deliberate unknown is Task 0, which exists to remove it.

**Type consistency.** `VesselTemplate`, `VesselDeclaration`, `VesselLabel`, `VesselSpec`, `VesselRecordState`,
`VesselLedgerRecord`, `VesselLedgerSnapshot`, `BlockVocabulary` (Task 1) are the names Tasks 2 to 10 use.
`ShipConstructionPort`, `AssembledPlate`, `SiteReport`, `Labelled`, `VesselLedger`, `VesselBindings`,
`SiteTickets`, `ArrivalHold` (Tasks 4 and 5) are what the spawner (Task 6) takes in `Deps`. The label is
`VesselLabel.of(key, revision)` everywhere. The three limits are `maxVessels`, `maxVesselBlocks`, `vesselBlocksPerTick` in the
record and `max_vessels`, `max_vessel_blocks`, `vessel_blocks_per_tick` in the file.

---

## Appendix: validated code

These compiled with `-Xlint:all` against the repository's classes in Phase A and passed the checks in
`verification/issue-414-vessel-spawning/` (the fingerprints match `experiment-output.txt`, and the turn equals
`HangarCraft.turnedBowToward`). Write them as they are, then add the tests.

```java
package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.BlockFacing;
import java.util.Objects;

/**
 * What a pack or an operator file says about one vessel it wants built (ADR-0111 D3).
 *
 * @param key the vessel's content key, which is also the key of the tracked vessel
 * @param revision the declaration's generation, 1 to 9,999: durable state attaches to {@code (key, revision)}, so
 *     replacing a built vessel is raising this, never editing the rest
 * @param template the key of the template it is built from
 * @param x the world block coordinate of the plate's centre
 * @param y its layer
 * @param z its centre z
 * @param bow where the template's {@code +Z} points in the world; horizontal
 */
public record VesselDeclaration(
        CelestialKey key, int revision, CelestialKey template, long x, long y, long z, BlockFacing bow) {

    /** The lowest revision. */
    public static final int MIN_REVISION = 1;

    /** The highest revision. */
    public static final int MAX_REVISION = 9_999;

    public VesselDeclaration {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(template, "template");
        Objects.requireNonNull(bow, "bow");
        if (revision < MIN_REVISION || revision > MAX_REVISION) {
            throw new IllegalArgumentException("revision is " + MIN_REVISION + " to " + MAX_REVISION + ", got "
                    + revision);
        }
        if (bow == BlockFacing.UP || bow == BlockFacing.DOWN) {
            throw new IllegalArgumentException("a vessel's bow is horizontal, not " + bow);
        }
    }
}
```

```java
package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.CelestialKey;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;

/**
 * The name a content vessel's ship carries in the physics engine, which is how the ship is found again after a
 * restart (ADR-0111 D6). It is a recovery tag the engine saves with the ship, never the ship's identity: every
 * operation on the ship still goes through its {@code ShipKey}.
 *
 * <p>{@code vessel-<path>-r<revision>-<hash>}, inside the engine's slug rule {@code [a-z0-9-]{1,64}}: the path is
 * lower-cased, runs of anything else become one dash, and it is cut to {@value #MAX_PATH_CHARS} characters; the hash is
 * eight hex digits of 32-bit FNV-1a over the whole key, so two keys with the same path in different namespaces differ.
 */
public final class VesselLabel {

    /** The longest part of the key's path the label keeps. */
    public static final int MAX_PATH_CHARS = 36;

    private VesselLabel() {
    }

    /**
     * @param key the vessel's content key
     * @param revision the declaration's revision, 1 to 9,999
     * @return the label, at most 58 characters
     */
    public static String of(CelestialKey key, int revision) {
        Objects.requireNonNull(key, "key");
        if (revision < VesselDeclaration.MIN_REVISION || revision > VesselDeclaration.MAX_REVISION) {
            throw new IllegalArgumentException("revision out of range: " + revision);
        }
        String path = key.path().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (path.length() > MAX_PATH_CHARS) {
            path = path.substring(0, MAX_PATH_CHARS).replaceAll("-+$", "");
        }
        if (path.isEmpty()) {
            path = "x";
        }
        int hash = 0x811c9dc5;
        for (byte b : key.toString().getBytes(StandardCharsets.UTF_8)) {
            hash = (hash ^ (b & 0xff)) * 0x01000193;
        }
        return "vessel-" + path + "-r" + revision + "-" + String.format(Locale.ROOT, "%08x", hash);
    }
}
```

```java
package dev.voidcraft.model.content;

import dev.voidcraft.model.space.BlockFacing;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Objects;

/** What a declaration asked for, as one number, so an edit to it can be told from the ship that stands. */
public final class VesselSpec {

    private VesselSpec() {
    }

    /**
     * @param template the template the declaration names, as it reads now
     * @param declaration the declaration
     * @return the first 64 bits of the SHA-256 of the template's fingerprint, the plate centre and the bow
     */
    public static long fingerprint(VesselTemplate template, VesselDeclaration declaration) {
        Objects.requireNonNull(template, "template");
        Objects.requireNonNull(declaration, "declaration");
        BlockFacing bow = declaration.bow();
        String text = String.format(Locale.ROOT, "template=%016x;at=%d,%d,%d;bow=%s", template.fingerprint(),
                declaration.x(), declaration.y(), declaration.z(), bow.name());
        try {
            byte[] sum = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            long value = 0;
            for (int i = 0; i < 8; i++) {
                value = (value << 8) | (sum[i] & 0xffL);
            }
            return value;
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError("every JDK has SHA-256", impossible);
        }
    }
}
```

```java
package dev.voidcraft.model.content;

/**
 * Where a vessel is in its life, as the ledger records it (ADR-0111 D6).
 *
 * <p><b>Written by ordinal, so append-only.</b>
 */
public enum VesselRecordState {

    /** The build was begun: the intent is durable and a ship carrying the vessel's label may exist. */
    SPAWNING,

    /** The build finished: every plan was committed and the ship is the vessel's. */
    STANDING,

    /** An operator despawned it: its ship was deleted, and content will not build it again at this revision. */
    REMOVED
}
```

```java
package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Objects;

/**
 * One line of the vessel ledger: a decision that cannot be derived from the world (ADR-0111 D6).
 *
 * <p>It names no {@code ShipKey}: a key can be re-minted after a hard stop, and the ship is found by its
 * {@linkplain VesselLabel label} instead.
 *
 * @param key the vessel's content key
 * @param revision the declaration's revision
 * @param state where it is in its life
 * @param specFingerprint what was asked for when it was begun: {@link VesselSpec#fingerprint}
 * @param stateTick the celestial tick (the overworld's game time) the state was entered
 */
public record VesselLedgerRecord(
        CelestialKey key, int revision, VesselRecordState state, long specFingerprint, long stateTick) {

    public VesselLedgerRecord {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(state, "state");
        if (revision < VesselDeclaration.MIN_REVISION || revision > VesselDeclaration.MAX_REVISION) {
            throw new IllegalArgumentException("revision out of range: " + revision);
        }
    }

    /**
     * @param next the state it moves to
     * @param tick when
     * @return this record in that state
     */
    public VesselLedgerRecord moved(VesselRecordState next, long tick) {
        return new VesselLedgerRecord(key, revision, next, specFingerprint, tick);
    }
}
```

```java
package dev.voidcraft.model.content;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Everything the vessel ledger holds, in the order it was first written.
 *
 * @param records at most {@value #MAX_RECORDS}, one per {@code (key, revision)}
 */
public record VesselLedgerSnapshot(List<VesselLedgerRecord> records) {

    /** The most records a ledger holds. Each revision of each vessel ever begun is one. */
    public static final int MAX_RECORDS = 1_024;

    public VesselLedgerSnapshot {
        Objects.requireNonNull(records, "records");
        records = List.copyOf(records);
        if (records.size() > MAX_RECORDS) {
            throw new IllegalArgumentException("a ledger holds at most " + MAX_RECORDS + " records, got "
                    + records.size());
        }
        Set<String> seen = new HashSet<>();
        for (VesselLedgerRecord record : records) {
            if (!seen.add(record.key() + "#" + record.revision())) {
                throw new IllegalArgumentException("two records for " + record.key() + " revision "
                        + record.revision());
            }
        }
    }

    /** @return a ledger with nothing in it */
    public static VesselLedgerSnapshot empty() {
        return new VesselLedgerSnapshot(List.of());
    }

    /**
     * @param record the record to add or to put in place of the one with its key and revision
     * @return the ledger with it
     */
    public VesselLedgerSnapshot with(VesselLedgerRecord record) {
        List<VesselLedgerRecord> next = new ArrayList<>(records);
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).key().equals(record.key()) && next.get(i).revision() == record.revision()) {
                next.set(i, record);
                return new VesselLedgerSnapshot(next);
            }
        }
        next.add(record);
        return new VesselLedgerSnapshot(next);
    }
}
```

```java
package dev.voidcraft.model.content;

import dev.voidcraft.model.block.BlockTypeId;

/** Whether the game has a block, so a template that names one it lacks is refused rather than built as air. */
@FunctionalInterface
public interface BlockVocabulary {

    /**
     * @param type a block id
     * @return whether the running game has it registered
     */
    boolean knows(BlockTypeId type);
}
```

```java
package dev.voidcraft.persistence.space;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.VesselLedgerRecord;
import dev.voidcraft.model.content.VesselLedgerSnapshot;
import dev.voidcraft.model.content.VesselRecordState;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Versioned bytes for {@code space-vessels.dat} (ADR-0111 D6): the frame {@link SpaceCodec} writes, then a count and
 * one fixed-shape record per vessel revision. A newer schema is refused rather than guessed at.
 *
 * <p><b>The state is written by ordinal, so {@code VesselRecordState} is append-only.</b>
 */
public final class VesselLedgerCodec {

    /** The schema this build writes, and the newest it reads. */
    static final int CURRENT_VERSION = 1;

    /**
     * @param snapshot what to write
     * @return framed, checksummed bytes at {@link #CURRENT_VERSION}
     */
    public byte[] encode(VesselLedgerSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeInt(snapshot.records().size());
            for (VesselLedgerRecord record : snapshot.records()) {
                out.writeUTF(record.key().namespace());
                out.writeUTF(record.key().path());
                out.writeInt(record.revision());
                out.writeByte(record.state().ordinal());
                out.writeLong(record.specFingerprint());
                out.writeLong(record.stateTick());
            }
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        return SpaceCodec.frame(CURRENT_VERSION, body.toByteArray());
    }

    /**
     * @param data bytes from {@link #encode}
     * @return the snapshot
     * @throws CorruptSpaceDataException when the checksum, length or contents are wrong
     * @throws UnsupportedSpaceSchemaException when the schema is not one this build reads
     */
    public VesselLedgerSnapshot decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        SpaceCodec.DecodedBody decoded = SpaceCodec.decodeFramed(data);
        if (decoded.version() != CURRENT_VERSION) {
            throw new UnsupportedSpaceSchemaException("unsupported vessel ledger schema " + decoded.version()
                    + ", this build reads " + CURRENT_VERSION);
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(decoded.body()))) {
            int count = in.readInt();
            if (count < 0 || count > VesselLedgerSnapshot.MAX_RECORDS) {
                throw new CorruptSpaceDataException("vessel ledger declares " + count + " records");
            }
            List<VesselLedgerRecord> records = new ArrayList<>(count);
            VesselRecordState[] states = VesselRecordState.values();
            for (int i = 0; i < count; i++) {
                CelestialKey key = new CelestialKey(in.readUTF(), in.readUTF());
                int revision = in.readInt();
                int ordinal = in.readUnsignedByte();
                if (ordinal >= states.length) {
                    throw new CorruptSpaceDataException("vessel ledger has state " + ordinal);
                }
                records.add(new VesselLedgerRecord(key, revision, states[ordinal], in.readLong(), in.readLong()));
            }
            if (in.read() != -1) {
                throw new CorruptSpaceDataException("vessel ledger has trailing bytes");
            }
            return new VesselLedgerSnapshot(records);
        } catch (EOFException truncated) {
            throw new CorruptSpaceDataException("vessel ledger is truncated", truncated);
        } catch (IOException failed) {
            throw new CorruptSpaceDataException("failed to read the vessel ledger", failed);
        } catch (IllegalArgumentException malformed) {
            throw new CorruptSpaceDataException("vessel ledger is malformed", malformed);
        }
    }
}
```
