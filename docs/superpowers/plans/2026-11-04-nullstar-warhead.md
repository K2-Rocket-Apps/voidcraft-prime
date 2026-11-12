# Nullstar Warhead Implementation Plan (rev 2)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ship `WeaponKind.NULLSTAR` (light / standard / capital) — a guided warhead whose locked EU budget is spent, with strict conservation, through shield → hull polarization → crew → armour/hull-block integrity via the existing `DamageEngine` (directional punch-through + ship splash), then through a tick-budgeted radial terrain wave — with flash + shockwave FX and Endeavour light / Endeavour 2 capital loadouts.

**Architecture:** Pure model types (`NullstarTuning`, `NullstarCorridor`, `NullstarLedger`, `NullstarFrontier`) hold every number and algorithm and are unit-tested in isolation. The domain `NullstarDetonationSystem` turns a `ProjectileSystem` contact into one RAY `DamageRequest` per tick (corridor pulses) and BLAST splash pulses, and reads each `DamageOutcome`'s `EnergyAccount` into the ledger. The application `NullstarWaveScheduler` steps terrain waves under per-wave and global per-tick caps and calls new batched world/body ports implemented in Fabric. Client FX are driven by three packets.

**Tech Stack:** Java 17, Fabric 1.20.1, Valkyrien Skies 2, Gradle (Kotlin DSL) multi-module, JUnit 5.

**Spec:** `docs/superpowers/specs/2026-11-04-nullstar-warhead-design.md` (rev 2) — section refs below are to it.

## Global Constraints

- **Preserved owner locks:** shot EU light **20_000** / standard **60_000** / capital **250_000**; capacitor = shot EU; cooldown **120 / 200 / 350** ticks; one shot heat NOMINAL; light on Endeavour, capital on Endeavour 2; flash + expanding ring (2 / 3 / 4 s visual).
- `WeaponKind` and `MunitionKind`: **append only** (`NULLSTAR` after `PHASER_ARRAY` / `MISSILE`).
- No Nullstar bypass: shield and field are applied **only** by `DamageEngine` for PRIMARY requests. Nullstar never subtracts them itself.
- Split `PUNCH_PERMILLE = 400`; corridor K = 5 / 9 / 25; depth 24 / 48 / 96; splash pulse 3_000 / 6_000 / 10_000 EU, max 4 / 6 / 15; safety radius 48 / 96 / 160; breaks/tick 512 / 1_024 / 2_048; pops/tick 4×; max wave ticks 60 / 100 / 160; global 4_096 breaks & 16_384 pops/tick; adaptive halve > 40 ms, restore < 30 ms; `AIR_RUN_CELLS = 3`; body sweep every 4 ticks, ≤16 bodies.
- Ledger invariant `sum == budget` must hold after every mutation; production violation = counted fault + log, never an exception on the tick loop.
- Terrain break flags `2 | 16 | 32` (= 50); block entities held; unloaded chunks skipped.
- Ids: block `voidcraft:nullstar_launcher` (+`_standard`, `_capital` per existing grade suffix convention), component `voidcraft:weapon/nullstar_mount`, damage type `voidcraft:nullstar`, cause ref `nullstar:<projectileKey>`.
- Work on a branch cut from `origin/develop` on the full checkout (`C:\Users\kihi2024\mc_mod\voidcraft-prime` on PC "yourmom", or a full box clone). The box copy at `/workspace/voidcraft-prime` is docs-only.
- Run `./gradlew spotlessApply checkFormat` (or the repo's `checkFormat`) before every commit; line length per repo rules.

---

## File map

| Path (under `modules/`) | Task | Role |
|---|---|---|
| `voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponKind.java` | 1 | append `NULLSTAR` |
| `voidcraft-model/.../model/weapon/WeaponTuning.java` | 1 | three tunings + `forKind` |
| `voidcraft-model/.../model/weapon/NullstarTuning.java` | 1 | every §8–§12 constant by grade |
| `voidcraft-model/.../model/weapon/NullstarCorridor.java` | 2 | split, pulse offsets, pulse energy |
| `voidcraft-model/.../model/weapon/NullstarLedger.java` | 2 | conservation ledger |
| `voidcraft-model/.../model/weapon/NullstarFrontier.java`, `TerrainProbe.java` | 3 | pure wave planner |
| `voidcraft-model/.../model/weapon/WorldBlockImpactPort.java`, `EntityImpactPort.java` | 3, 6 | new default methods |
| `voidcraft-model/.../model/projectile/MunitionKind.java`, `ProjectileTuning.java` | 4 | `NULLSTAR`, `nullstar(grade)` |
| `voidcraft-domain/.../domain/weapon/WeaponTypes.java`, `WeaponExtensionCodec.java` | 4 | mount type |
| `voidcraft-domain/.../domain/weapon/WeaponSystem.java` | 4 | fire → launch |
| `voidcraft-domain/.../domain/projectile/ProjectileSystem.java` | 4 | Nullstar contact → detonation hook |
| `voidcraft-domain/.../domain/weapon/NullstarDetonationSystem.java` | 5 | punch + splash + ledger |
| `voidcraft-application/.../application/weapon/NullstarWaveScheduler.java`, `TickHealthPort.java` | 6 | terrain waves, caps |
| `voidcraft-adapter-fabric/.../weapon/FabricWorldBlockImpact.java`, `FabricEntityImpact*.java`, registrations, packets | 7 | adapters |
| `voidcraft-adapter-fabric-client/.../projectile/Nullstar*.java` | 8 | FX |
| `voidcraft-bootstrap/.../scenario/EndeavourHull.java`, `EndeavourTwoHull.java`, `devcommand/DevNullstar.java` | 8 | loadouts, ledger dev command |
| `verification/nullstar-warhead/`, `docs/decisions/0151-nullstar-warhead.md` | 9 | evidence, ADR |

---

### Task 1: Model — kind, weapon tunings, `NullstarTuning`

**Files:**
- Modify: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponKind.java`
- Modify: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponTuning.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/NullstarTuning.java`
- Test: `modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/NullstarTuningTest.java`

**Interfaces:**
- Produces: `WeaponKind.NULLSTAR`; `WeaponTuning.lightNullstar()`, `nullstarDefaults()`, `capitalNullstar()`; `forKind(NULLSTAR[, grade])`; `record NullstarTuning(int budget, int punchPulses, int corridorHalfWidth, int punchDepthCells, int splashPulseEnergy, int[] splashRadii, int maxSplashPulses, int safetyRadius, int breaksPerTick, int popsPerTick, int maxWaveTicks, int ringVisualTicks)` with `static NullstarTuning of(ComponentGrade)`, constants `PUNCH_PERMILLE=400`, `AIR_RUN_CELLS=3`, `EXPIRY_FUSE_CELLS=4`, `GLOBAL_BREAKS_PER_TICK=4096`, `GLOBAL_POPS_PER_TICK=16384`, `BODY_SWEEP_INTERVAL_TICKS=4`, `ADAPTIVE_HALVE_MS=40`, `ADAPTIVE_RESTORE_MS=30`, `MIN_BREAKS_PER_TICK=128`.

- [ ] **Step 1: Write the failing test**

```java
package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.*;
import dev.voidcraft.model.component.ComponentGrade;
import org.junit.jupiter.api.Test;

class NullstarTuningTest {
    @Test
    void weaponTuningsMatchOwnerLocks() {
        assertEquals(20_000, WeaponTuning.forKind(WeaponKind.NULLSTAR, ComponentGrade.LIGHT).shotEnergyCost());
        assertEquals(60_000, WeaponTuning.forKind(WeaponKind.NULLSTAR, ComponentGrade.STANDARD).shotEnergyCost());
        WeaponTuning cap = WeaponTuning.forKind(WeaponKind.NULLSTAR, ComponentGrade.CAPITAL);
        assertEquals(250_000, cap.shotEnergyCost());
        assertEquals(250_000, cap.capacitorCapacity());
        assertEquals(120, WeaponTuning.lightNullstar().cooldownTicks());
        assertEquals(200, WeaponTuning.nullstarDefaults().cooldownTicks());
        assertEquals(350, cap.cooldownTicks());
        assertTrue(cap.heatPerShot() < cap.warningThreshold(), "one shot stays NOMINAL");
        assertEquals(WeaponKind.PHASER_ARRAY.ordinal() + 1, WeaponKind.NULLSTAR.ordinal());
        assertEquals(12_000, WeaponTuning.forKind(WeaponKind.SPINAL, ComponentGrade.CAPITAL).shotEnergyCost());
    }

    @Test
    void nullstarTuningTablesMatchSpec() {
        NullstarTuning l = NullstarTuning.of(ComponentGrade.LIGHT);
        NullstarTuning s = NullstarTuning.of(ComponentGrade.STANDARD);
        NullstarTuning c = NullstarTuning.of(ComponentGrade.CAPITAL);
        assertArrayEquals(new int[] {5, 9, 25}, new int[] {l.punchPulses(), s.punchPulses(), c.punchPulses()});
        assertArrayEquals(new int[] {24, 48, 96}, new int[] {l.punchDepthCells(), s.punchDepthCells(), c.punchDepthCells()});
        assertArrayEquals(new int[] {48, 96, 160}, new int[] {l.safetyRadius(), s.safetyRadius(), c.safetyRadius()});
        assertArrayEquals(new int[] {512, 1024, 2048}, new int[] {l.breaksPerTick(), s.breaksPerTick(), c.breaksPerTick()});
        assertEquals(4 * c.breaksPerTick(), c.popsPerTick());
        assertArrayEquals(new int[] {60, 100, 160}, new int[] {l.maxWaveTicks(), s.maxWaveTicks(), c.maxWaveTicks()});
        assertArrayEquals(new int[] {3_000, 6_000, 10_000},
                new int[] {l.splashPulseEnergy(), s.splashPulseEnergy(), c.splashPulseEnergy()});
        assertArrayEquals(new int[] {4, 6, 15}, new int[] {l.maxSplashPulses(), s.maxSplashPulses(), c.maxSplashPulses()});
        assertArrayEquals(new int[] {8, 12, 16}, c.splashRadii());
        assertArrayEquals(new int[] {40, 60, 80}, new int[] {l.ringVisualTicks(), s.ringVisualTicks(), c.ringVisualTicks()});
        assertEquals(c.budget(), WeaponTuning.capitalNullstar().shotEnergyCost());
    }
}
```

- [ ] **Step 2: Run — expect compile failure**

Run: `./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.weapon.NullstarTuningTest'` (project path is the bare module id; `settings.gradle.kts` uses `include(moduleId)`).

- [ ] **Step 3: Implement**

```java
// WeaponKind.java
public enum WeaponKind { BEAM, SPINAL, PHASER_ARRAY, NULLSTAR }

// WeaponTuning.java — arg order matches spinalDefaults():
// kind, capacitorCapacity, chargePerTick, shotEnergyCost, cooldownTicks, heatPerShot, coolingPerTick,
// warning, trip, damage, maxRangeCells, arcToleranceMilliDegrees, <last arg as spinalDefaults>
public static WeaponTuning lightNullstar() {
    return new WeaponTuning(WeaponKind.NULLSTAR, 20_000, 400, 20_000, 120, 200, 4, 300, 500, 700, 256, 5000, 4);
}
public static WeaponTuning nullstarDefaults() {
    return new WeaponTuning(WeaponKind.NULLSTAR, 60_000, 750, 60_000, 200, 250, 4, 400, 650, 900, 384, 3000, 4);
}
public static WeaponTuning capitalNullstar() {
    return new WeaponTuning(WeaponKind.NULLSTAR, 250_000, 2_500, 250_000, 350, 400, 8, 500, 800, 1100, 576, 2000, 4);
}
// forKind(kind): case NULLSTAR -> nullstarDefaults();
// forKind(kind, grade): case NULLSTAR -> switch (grade) { LIGHT -> lightNullstar(); STANDARD -> nullstarDefaults(); CAPITAL -> capitalNullstar(); };
// supports(NULLSTAR, any grade) -> true
```

```java
// NullstarTuning.java
package dev.voidcraft.model.weapon;

import dev.voidcraft.model.component.ComponentGrade;

public record NullstarTuning(int budget, int punchPulses, int corridorHalfWidth, int punchDepthCells,
        int splashPulseEnergy, int[] splashRadii, int maxSplashPulses, int safetyRadius,
        int breaksPerTick, int popsPerTick, int maxWaveTicks, int ringVisualTicks) {
    public static final int PUNCH_PERMILLE = 400;
    public static final int AIR_RUN_CELLS = 3;
    public static final int EXPIRY_FUSE_CELLS = 4;
    public static final int GLOBAL_BREAKS_PER_TICK = 4_096;
    public static final int GLOBAL_POPS_PER_TICK = 16_384;
    public static final int BODY_SWEEP_INTERVAL_TICKS = 4;
    public static final int MAX_SHIPS_SPLASHED_BY_WAVE = 4;
    public static final int ADAPTIVE_HALVE_MS = 40;
    public static final int ADAPTIVE_RESTORE_MS = 30;
    public static final int MIN_BREAKS_PER_TICK = 128;
    public static final int SPLASH_STALL_PERMILLE = 50;
    public static final int LEDGER_CLOSE_GRACE_TICKS = 40;

    public static NullstarTuning of(ComponentGrade grade) {
        return switch (grade) {
            case LIGHT -> new NullstarTuning(20_000, 5, 1, 24, 3_000, new int[] {4, 6, 8}, 4, 48, 512, 2_048, 60, 40);
            case STANDARD -> new NullstarTuning(60_000, 9, 1, 48, 6_000, new int[] {6, 9, 12}, 6, 96, 1_024, 4_096, 100, 60);
            case CAPITAL -> new NullstarTuning(250_000, 25, 2, 96, 10_000, new int[] {8, 12, 16}, 15, 160, 2_048, 8_192, 160, 80);
        };
    }

    public int splashRadius(int pulseIndex) {
        return splashRadii[Math.min(pulseIndex, splashRadii.length - 1)];
    }
}
```

(If `ComponentGrade` has more constants than three, add `default -> throw new IllegalArgumentException`.) Check the real `WeaponTuning` constructor/accessor names (`heatPerShot`, `warningThreshold`) and adapt the test names to them — do not rename existing accessors.

- [ ] **Step 4: Run — PASS**, plus `./gradlew :voidcraft-model:test` (no regressions in beam/spinal/phaser tests).

- [ ] **Step 5: Commit**

```bash
git add modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/{WeaponKind,WeaponTuning,NullstarTuning}.java \
  modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/NullstarTuningTest.java
git commit -m "feat(model): Nullstar weapon kind, grade tunings and NullstarTuning"
```

---

### Task 2: Model — split, corridor pulses, conservation ledger

**Files:**
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/NullstarCorridor.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/NullstarLedger.java`
- Test: `modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/NullstarCorridorTest.java`, `NullstarLedgerTest.java`

**Interfaces:**
- Produces: `NullstarCorridor.punchShare(int budget)`, `radialShare(int budget)`, `pulseEnergy(NullstarTuning, int punch, int i)`, `List<int[]> lateralOffsets(NullstarTuning)` (centre-out spiral, `{u, v}` lattice coords), `WorldVector[] basis(WorldVector forward)` (two unit vectors ⟂ forward, deterministic).
- Produces: `final class NullstarLedger` with `enum Bucket { SHIELD, FIELD, ARMOR, INTEGRITY, INTEGRITY_STOPPED, PERSONNEL_PATH, PERSONNEL_RADIAL, TERRAIN, DISSIPATED_VACUUM, DISSIPATED_HELD, DISSIPATED_RADIUS, DISSIPATED_TICK_CAP, DISSIPATED_UNLOADED, DISSIPATED_REFUSED, DISSIPATED_LATE }`; methods `open(long budget)`, `long pool()`, `long inFlight()`, `submit(long eu)` (pool→inFlight), `settle(EnergyAccount acct, boolean volume)` (inFlight→buckets; `leftoverExit` → pool), `refuse(long eu)`, `spendFromPool(Bucket, long)`, `refundToPool(Bucket, long)`, `closeRemainder(Bucket)` (pool→bucket), `close()` (inFlight→LATE), `long get(Bucket)`, `boolean balanced()`.

- [ ] **Step 1: Failing tests**

```java
class NullstarCorridorTest {
    @Test
    void splitIsExactForEveryGrade() {
        for (int b : new int[] {20_000, 60_000, 250_000}) {
            assertEquals(b, NullstarCorridor.punchShare(b) + NullstarCorridor.radialShare(b));
        }
        assertEquals(8_000, NullstarCorridor.punchShare(20_000));
        assertEquals(24_000, NullstarCorridor.punchShare(60_000));
        assertEquals(100_000, NullstarCorridor.punchShare(250_000));
    }

    @Test
    void pulsesSumToPunchAndSpiralFromCentre() {
        for (ComponentGrade g : ComponentGrade.values()) {
            NullstarTuning t = NullstarTuning.of(g);
            int punch = NullstarCorridor.punchShare(t.budget());
            int sum = 0;
            for (int i = 0; i < t.punchPulses(); i++) sum += NullstarCorridor.pulseEnergy(t, punch, i);
            assertEquals(punch, sum);
            List<int[]> offsets = NullstarCorridor.lateralOffsets(t);
            assertEquals(t.punchPulses(), offsets.size());
            assertArrayEquals(new int[] {0, 0}, offsets.get(0));
            assertEquals(offsets.size(), offsets.stream().map(Arrays::toString).distinct().count());
        }
        assertEquals(2_672, NullstarCorridor.pulseEnergy(NullstarTuning.of(ComponentGrade.STANDARD), 24_000, 0));
        assertEquals(2_666, NullstarCorridor.pulseEnergy(NullstarTuning.of(ComponentGrade.STANDARD), 24_000, 1));
        assertEquals(4_000, NullstarCorridor.pulseEnergy(NullstarTuning.of(ComponentGrade.CAPITAL), 100_000, 24));
    }

    @Test
    void lightCorridorIsAPlus() {
        Set<String> got = NullstarCorridor.lateralOffsets(NullstarTuning.of(ComponentGrade.LIGHT)).stream()
                .map(Arrays::toString).collect(Collectors.toSet());
        assertEquals(Set.of("[0, 0]", "[0, 1]", "[1, 0]", "[0, -1]", "[-1, 0]"), got);
    }
}

class NullstarLedgerTest {
    @Test
    void shipHitCascadeBalancesExactly() {
        NullstarLedger l = NullstarLedger.open(250_000);
        l.submit(4_000);
        // shield 3000, field 500, armour 64, toughness 288, stopped 0, personnel 48, leftover 100
        l.settle(new EnergyAccount(4_000, 3_000, 0, 500, 64, 288, 100, 0, 500, 48), false);
        assertEquals(3_000, l.get(NullstarLedger.Bucket.SHIELD));
        assertEquals(500, l.get(NullstarLedger.Bucket.FIELD));
        assertEquals(48, l.get(NullstarLedger.Bucket.PERSONNEL_PATH));
        assertEquals(246_100, l.pool());
        assertEquals(0, l.inFlight());
        assertTrue(l.balanced());
    }

    @Test
    void randomSequencesNeverCreateOrLoseEnergy() {
        for (long seed = 0; seed < 1_000; seed++) {
            Random r = new Random(seed);
            NullstarLedger l = NullstarLedger.open(250_000);
            for (int step = 0; step < 200 && l.pool() > 0; step++) {
                long eu = 1 + r.nextInt((int) Math.min(l.pool(), 10_000));
                switch (r.nextInt(4)) {
                    case 0 -> l.spendFromPool(NullstarLedger.Bucket.TERRAIN, eu);
                    case 1 -> l.spendFromPool(NullstarLedger.Bucket.PERSONNEL_RADIAL, eu);
                    case 2 -> { l.submit(eu); l.refuse(eu); }
                    default -> { l.submit(eu); int e = (int) eu;
                        l.settle(new EnergyAccount(e, e / 2, 0, e - e / 2, 0, 0, e - e / 2, 0), true); }
                }
                assertTrue(l.balanced(), "seed " + seed);
            }
            l.closeRemainder(NullstarLedger.Bucket.DISSIPATED_HELD);
            l.close();
            assertEquals(0, l.pool());
            assertTrue(l.balanced());
        }
    }

    @Test
    void lateOutcomeAfterCloseIsDissipatedLate() {
        NullstarLedger l = NullstarLedger.open(1_000);
        l.submit(400);
        l.closeRemainder(NullstarLedger.Bucket.DISSIPATED_VACUUM);
        l.close();
        assertEquals(400, l.get(NullstarLedger.Bucket.DISSIPATED_LATE));
        assertTrue(l.balanced());
    }
}
```

Note: check `EnergyAccount`'s 10-arg canonical order in `origin/develop` — `(incoming, shieldAbsorbed, bypassed, residual, armorSpent, toughnessSpent, leftoverExit, stopped, fieldAbsorbed, personnelAbsorbed)` — and adjust literals if it differs.

- [ ] **Step 2: Run — FAIL** `./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.weapon.Nullstar*'`

- [ ] **Step 3: Implement**

```java
public final class NullstarCorridor {
    private NullstarCorridor() {}
    public static int punchShare(int budget) { return (int) ((long) budget * NullstarTuning.PUNCH_PERMILLE / 1000L); }
    public static int radialShare(int budget) { return budget - punchShare(budget); }
    public static int pulseEnergy(NullstarTuning t, int punch, int i) {
        return punch / t.punchPulses() + (i == 0 ? punch % t.punchPulses() : 0);
    }
    /** Centre-out: ring 0, then each Chebyshev ring in N,E,S,W,NE,SE,SW,NW then remaining cells by (|u|+|v|, u, v). Light keeps only |u|+|v|<=1. */
    public static List<int[]> lateralOffsets(NullstarTuning t) {
        int h = t.corridorHalfWidth();
        List<int[]> all = new ArrayList<>();
        for (int u = -h; u <= h; u++) for (int v = -h; v <= h; v++) all.add(new int[] {u, v});
        if (t.punchPulses() == 5) all.removeIf(o -> Math.abs(o[0]) + Math.abs(o[1]) > 1);
        all.sort(Comparator.<int[]>comparingInt(o -> Math.max(Math.abs(o[0]), Math.abs(o[1])))
                .thenComparingInt(o -> Math.abs(o[0]) + Math.abs(o[1]))
                .thenComparingInt(o -> o[0]).thenComparingInt(o -> o[1]));
        return List.copyOf(all);
    }
    // basis(forward): u = normalize(forward × UP) (or × EAST if |forward·UP| > 0.99), v = u × forward
}
```

`NullstarLedger`: `long[] buckets`, `long budget, pool, inFlight`; `balanced()` = `pool + inFlight + Σbuckets == budget`. `settle(acct, volume)`: `inFlight -= acct.incoming()`; add `shieldAbsorbed, fieldAbsorbed, armorSpent, toughnessSpent→INTEGRITY, stopped→INTEGRITY_STOPPED, personnelAbsorbed→PERSONNEL_PATH`; `pool += leftoverExit`; any remainder `incoming − (sum of those + leftoverExit)` (a plan clipped by `maxSinglePlan`/scan cap leaves energy unaccounted in `EnergyAccount`) goes back to `pool` so nothing is lost. Every mutating method throws `IllegalArgumentException` on negative/over-draw (tests) — the domain catches and counts.

- [ ] **Step 4: PASS**

- [ ] **Step 5: Commit** `git commit -m "feat(model): Nullstar split, corridor pulses and EU conservation ledger"`

---

### Task 3: Model — `NullstarFrontier` terrain wave planner

**Files:**
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/NullstarFrontier.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/TerrainProbe.java`
- Test: `modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/NullstarFrontierTest.java`

**Interfaces:**
- Consumes: `MaterialCatalog.profileOf/passesThrough`, `MaterialProfile.destroyCost()`, `BlockCell`, `NullstarTuning`.
- Produces:
  - `interface TerrainProbe { enum Kind { AIR, PASS, SOLID, UNBREAKABLE, BLOCK_ENTITY, SHIP, UNLOADED } record Cell(Kind kind, BlockTypeId type, Optional<ShipId> ship) {} Cell probe(BlockCell cell); }`
  - `final class NullstarFrontier` — `static NullstarFrontier start(BlockCell origin, NullstarTuning t, MaterialCatalog catalog)`; `Step step(TerrainProbe probe, long pool, int breakCap, int popCap)`; `record Step(List<BlockCell> breaks, long cost, List<ShipTouch> shipTouches, int heldCount, int unloadedCount, int radiusReached, boolean exhausted, EndReason reason)`; `enum EndReason { RUNNING, POOL_EMPTY, FRONTIER_EMPTY, RADIUS }`; `int ticks()`; `long cheapestHeldCost()`.
  - The frontier does **not** mutate the world: the scheduler applies breaks through the port and calls `confirm(List<BlockCell> broken, List<BlockCell> failed)`; failed cells are returned as held and their cost refunded by the caller.

- [ ] **Step 1: Failing tests** (fake probe = `Map<BlockCell, Cell>` + default)

```java
class NullstarFrontierTest {
    static final MaterialCatalog CAT = ProductionMaterialCatalogFixture.create(); // copy of domain ProductionMaterialCatalog soil/masonry/hull rows for the model test
    static TerrainProbe groundAtY0(Kind below) { return c -> c.y() < 0
            ? new TerrainProbe.Cell(below, new BlockTypeId("minecraft", below == Kind.SOLID ? "dirt" : "bedrock"), Optional.empty())
            : new TerrainProbe.Cell(Kind.AIR, BlockTypeId.AIR, Optional.empty()); }

    long runToEnd(NullstarFrontier f, TerrainProbe p, long pool, NullstarTuning t, int[] ticks, int[] maxBreaks) {
        long spent = 0;
        while (true) {
            var s = f.step(p, pool - spent, t.breaksPerTick(), t.popsPerTick());
            assertTrue(s.breaks().size() <= t.breaksPerTick());
            maxBreaks[0] = Math.max(maxBreaks[0], s.breaks().size());
            f.confirm(s.breaks(), List.of());
            spent += s.cost(); ticks[0]++;
            if (s.exhausted() || ticks[0] >= t.maxWaveTicks()) return spent;
        }
    }

    @Test
    void capitalGroundFireOnDirtClearsTensOfThousandsWithinCaps() {
        NullstarTuning t = NullstarTuning.of(ComponentGrade.CAPITAL);
        var f = NullstarFrontier.start(new BlockCell(0, -1, 0), t, CAT);
        int[] ticks = {0}; int[] max = {0};
        long spent = runToEnd(f, groundAtY0(Kind.SOLID), 250_000, t, ticks, max);
        assertTrue(spent / 2 >= 1_000);
        assertTrue(spent >= 249_000, "budget is the limit on open dirt, not the radius");
        assertTrue(ticks[0] <= 70, "≈62 ticks expected, got " + ticks[0]);
        assertEquals(2_048, max[0]);
    }

    @Test
    void doesNotTunnelThroughUnaffordableShell() {
        // dirt everywhere except a capital_armor shell at Chebyshev radius 3; pool can't pay 2368
        TerrainProbe p = c -> Math.max(Math.abs(c.x()), Math.max(Math.abs(c.y()), Math.abs(c.z()))) == 3
                ? solid("voidcraft", "capital_armor") : solid("minecraft", "dirt");
        var f = NullstarFrontier.start(BlockCell.ORIGIN, NullstarTuning.of(ComponentGrade.LIGHT), CAT);
        var s = f.step(p, 2_000, 512, 2_048);
        assertTrue(s.breaks().stream().allMatch(c -> Math.max(Math.abs(c.x()), Math.max(Math.abs(c.y()), Math.abs(c.z()))) < 3));
        assertTrue(s.heldCount() > 0);
    }

    @Test
    void airRunCapStopsSkyFlood() {
        TerrainProbe sky = c -> air();
        var f = NullstarFrontier.start(BlockCell.ORIGIN, NullstarTuning.of(ComponentGrade.CAPITAL), CAT);
        var s = f.step(sky, 250_000, 2_048, 8_192);
        assertTrue(s.exhausted());
        assertEquals(NullstarFrontier.EndReason.FRONTIER_EMPTY, s.reason());
        assertTrue(s.radiusReached() <= NullstarTuning.AIR_RUN_CELLS + 1);
        assertEquals(0, s.cost());
    }

    @Test
    void unbreakableBlockEntitiesAndShipsCostNothingAndShipsAreReported() { /* bedrock/BLOCK_ENTITY held, SHIP → shipTouches once per ship */ }

    @Test
    void unloadedCellsAreSkippedNotCharged() { /* x>2 UNLOADED → unloadedCount>0, cost only for x<=2 */ }

    @Test
    void popCapBoundsWorkPerStep() { /* popCap 100 → at most 100 probe calls per step (counting probe) */ }

    @Test
    void radiusCapEndsWithRadiusReason() { /* pool huge, light radius 48 on dirt → reason RADIUS, radiusReached==48 */ }

    @Test
    void deterministicOrder() { /* two runs → identical break lists */ }
}
```

(Fill the four stubbed tests with the assertions in their comments before Step 2; helpers `solid(ns, path)`, `air()` build `TerrainProbe.Cell`.)

- [ ] **Step 2: Run — FAIL** `./gradlew :voidcraft-model:test --tests '*.NullstarFrontierTest'`

- [ ] **Step 3: Implement** — `PriorityQueue<Node(long distSq, int x, int y, int z, byte airRun)>` with `ExplosionVolume`'s rank; `LongOpenHashSet`-style visited (`HashSet<Long>` packing `BlockCell` into a long is fine); per `step` pop until `popCap` or `breakCap` reached; rules exactly spec §10.2 steps 2–7; `cheapestHeldCost` tracks min destroyCost of held SOLID cells; `exhausted` when queue empty, `pool < 1`, or (`pool < cheapestPendingCost` and no AIR/PASS nodes queued). Report `radiusReached = floor(sqrt(maxDistSqPopped))`.

- [ ] **Step 4: PASS**

- [ ] **Step 5: Commit** `git commit -m "feat(model): Nullstar occluded, tick-budgeted terrain frontier"`

---

### Task 4: Domain — mount type, fire → launch, guidance, detonation hook

**Files:**
- Modify: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/MunitionKind.java` (append `NULLSTAR`)
- Modify: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/ProjectileTuning.java` (`nullstar(ComponentGrade)`)
- Modify: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/WeaponTypes.java`, `WeaponExtensionCodec.java`, `WeaponSystem.java`
- Modify: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/projectile/ProjectileSystem.java`
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/projectile/NullstarContactHook.java`
- Tests: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/NullstarFireTest.java`, `.../projectile/NullstarProjectileTest.java`

**Interfaces:**
- Produces: `WeaponTypes.NULLSTAR_MOUNT` (`voidcraft:weapon/nullstar_mount`, grades `ComponentGrade.all()`), `typeOf(NULLSTAR)`/`kindOf` round-trip; `ProjectileTuning.nullstar(grade)` = `PropulsionSpec` per spec §6.5 + `WarheadSpec(budget, 1, CONTACT, 0, 20)` + `LOCK_FOLLOWING` (lock) — `UNGUIDED` chosen at launch for ground fire.
- Produces: `interface NullstarContactHook { void onContact(ProjectileKey key, ComponentGrade grade, int budget, DimensionKey dim, WorldPoint impact, WorldVector velocity, Optional<ShipHandle> struck, Optional<DamageProvenance> provenance, TickStamp tick); }`. `ProjectileSystem` calls it **instead of** submitting its BLAST `DamageRequest` when `munition == NULLSTAR` (for ship contact, world contact, and expiry within `EXPIRY_FUSE_CELLS` of a solid via `WorldBlockImpactPort.firstHit` on a short segment).

- [ ] **Step 1: Failing tests**

```java
@Test void capitalFireSpawnsOneGuidedNullstarAndEmptiesCapacitor() {
    // fixture as WeaponSystemFireTest: one capital NULLSTAR mount, charged, locked on hostile ship
    var result = fireOnce(fixture);
    assertEquals(0, fixture.capacitor(mount));
    assertEquals(350, fixture.cooldown(mount));
    ProjectileState p = fixture.projectiles().single();
    assertEquals(MunitionKind.NULLSTAR, p.munition());
    assertEquals(250_000, p.tuning().warhead().energy());
    assertEquals(GuidanceMode.LOCK_FOLLOWING, p.tuning().guidanceMode());
    assertTrue(fixture.damageSubmissions().isEmpty(), "no instant ray");
}
@Test void groundFireWithoutLockIsUnguidedTowardAimPoint() { /* no lock → UNGUIDED, heading = aim */ }
@Test void refusesWhenNotChargedCoolingOrCritical() { /* existing FireGate fault codes */ }
@Test void ownHullInterlockRefusesSelfLock() { /* OwnHullInterlock */ }
@Test void secondFireWhileInFlightIsRefused() { /* one per launcher */ }
@Test void contactCallsHookNotBlastSubmit() {
    // NullstarProjectileTest: fly into fake ship cell → hook called once with struck=Some, budget 250_000;
    // ProjectileSystem damage.submit never called for NULLSTAR
}
@Test void groundContactCallsHookWithNoShip() {}
@Test void expiryNearSolidDetonatesElseDud() { /* 3 cells from dirt → hook; 10 cells → ProjectileDudEvent */ }
@Test void homingTurnRateIsCapped() { /* capital ≤ 2.5°/tick */ }
```

- [ ] **Step 2: Run — FAIL** `./gradlew :voidcraft-domain:test --tests '*Nullstar*'`

- [ ] **Step 3: Implement** — register like `PHASER_ARRAY` in `WeaponTypes`; in `WeaponSystem.resolveFire` branch `kind == NULLSTAR` after the existing gates: consume capacitor, start cooldown, add heat, call `ProjectileSystem.launch(..., ProjectileTuning.nullstar(grade), lockOrAimPoint, provenance)`; `MaterialProfile.MAX_ENERGY` clamp is unnecessary (250k ≪ 16.7M) but keep `Math.min` for symmetry. In `ProjectileSystem` impact branch: `if (state.munition() == MunitionKind.NULLSTAR) { nullstarHook.onContact(...); projectiles.remove(key); notifyImpact(...); return true; }` — default hook `NullstarContactHook.NONE` logs and drops (tests inject a recorder).

- [ ] **Step 4: PASS**, then `./gradlew :voidcraft-domain:test` (torpedo/missile tests unchanged).

- [ ] **Step 5: Commit** `git commit -m "feat(domain): Nullstar mount, guided launch and contact hook"`

---

### Task 5: Domain — `NullstarDetonationSystem` (punch-through + ship splash + ledger)

**Files:**
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/NullstarDetonationSystem.java`
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/NullstarDetonation.java` (per-detonation state)
- Test: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/NullstarDetonationSystemTest.java`

**Interfaces:**
- Consumes: `DamageEngine.submit(DamageOrigin.SERVER, DamageRequest)`, `boundFrameVersion(ship)`, `mintRequestSequence(ship)`, `addOutcomeObserver(DamageOutcomeObserver)` (`DamageOutcome.plan().energy()` = `EnergyAccount`; `fault()` = refused), `NullstarCorridor`, `NullstarLedger`, `NullstarTuning`.
- Produces: implements `NullstarContactHook`; `void tick(TickStamp)` (P7, before `DamageEngine` drain); `Optional<NullstarLedger> ledger(ProjectileKey)`; emits `NullstarWaveRequest(key, grade, dim, BlockCell origin, long pool, ledger)` to the scheduler (Task 6) when the splash phase ends or immediately for ground contact; `NullstarDetonateEvent(key, grade, point, forward)` for packets.

- [ ] **Step 1: Failing tests** (fake `DamageEngine` port recording requests; tests feed `DamageOutcome`s)

```java
@Test void capitalShipContactSubmitsTwentyFiveRayPulsesOnePerTick() {
    sys.onContact(key, CAPITAL, 250_000, dim, impact, vel, Optional.of(ship), prov, t0);
    for (int i = 0; i < 25; i++) { sys.tick(t(i)); }
    List<DamageRequest> rays = engine.requests();
    assertEquals(25, rays.size());
    assertTrue(rays.stream().allMatch(r -> r.kind() == DamageKind.RAY && r.ingress() == DamageIngress.PRIMARY
            && r.maxTravelCells() == 96 && r.energy() == 4_000 && r.causeRef().equals("nullstar:" + key)));
    assertEquals(1, engine.requestsAtTick(t(3)).size());
}
@Test void shieldThenFieldThenHullIsTheEnginesOrderAndLedgerMirrorsIt() {
    // outcomes: pulse0 acct(4000, shield 4000), pulse1 (4000, shield 2000, field 2000),
    // pulse2 (4000, field 1000, armor 64, toughness 2304, personnel 0, leftover 632)
    // → ledger SHIELD 6000, FIELD 3000, ARMOR 64, INTEGRITY 2304, pool grows by 632
    assertTrue(ledger.balanced());
}
@Test void refusedPulseIsDissipatedRefusedAndCorridorContinues() {}
@Test void leftoverExitFeedsSplashWhichFeedsTerrainWave() {
    // all pulses exit with leftover → splash pool = 150_000 + Σleftover; splash pulses 10_000 each, radii 8,12,16,16…
    // after 15 splash pulses (or stall rule) a NullstarWaveRequest with the remaining pool is emitted
}
@Test void splashStallRuleStopsAfterTwoLowSpendPulses() { /* two outcomes spending <5% → wave request next tick */ }
@Test void groundContactSkipsPunchAndSplash() { /* struck empty → immediate wave request pool 250_000, no engine requests */ }
@Test void lightAndStandardUseTheirTables() { /* 5×1600 depth 24; 9 pulses 2672+8×2666 depth 48 */ }
@Test void ledgerBalancesAtEveryTickAndInFlightZeroAfterClose() {}
@Test void struckShipGoneMidCorridorMovesRemainingPulsesToRadialPool() {}
```

- [ ] **Step 2: Run — FAIL**

- [ ] **Step 3: Implement** — per detonation: `ledger = NullstarLedger.open(budget)`; `punch = punchShare`; corridor basis from `velocity` (fallback launch→impact); each tick build pulse `i`'s `DamageRequest` exactly like `WeaponSystem`'s ray request (impact = contact + u·o[0] + v·o[1] − 0.5·forward; origin = impact − 2·forward; `incoming = Optional.of(forward)`; `blastRadiusCells 0`; `blastCentre Optional.empty()`), `ledger.submit(e)`; on `DamageResult.unavailable` → `ledger.refuse(e)`. Outcome observer filters `causeRef` prefix `nullstar:` and calls `ledger.settle(plan.energy(), kind==BLAST)` or `refuse` on fault. Splash: `DamageKind.BLAST`, `blastRadiusCells = min(tuning.splashRadius(j), damageConfig.maxBlastRadiusCells())`, `blastCentre = Optional.of(centreExitOrDeepest)`, energy `min(pool, splashPulseEnergy)`. Wrap every ledger call in try/catch → `faults.increment(NULLSTAR_LEDGER)`. Register as the `ProjectileSystem` hook in the domain wiring (where `ProjectileSystem` is constructed).

- [ ] **Step 4: PASS** + `./gradlew :voidcraft-domain:test`

- [ ] **Step 5: Commit** `git commit -m "feat(domain): Nullstar punch-through corridor, ship splash and EU ledger"`

---

### Task 6: Application — `NullstarWaveScheduler`, ports, caps, crew sweep

**Files:**
- Modify: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WorldBlockImpactPort.java` — add `default TerrainProbe probe(DimensionKey d)` (returns UNLOADED for all) and `default BreakResult breakCells(DimensionKey d, List<BlockCell> cells, Optional<DamageProvenance> p)` (`record BreakResult(List<BlockCell> broken, List<BlockCell> failed, List<BlockCell> unloaded)`), `NoWorldBlocks` keeps defaults.
- Modify: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/EntityImpactPort.java` — add `default List<BodyHit> bodiesWithin(DimensionKey d, WorldPoint centre, double radiusMetres, PersonnelEffect e, Optional<DamageProvenance> p) { return List.of(); }`
- Create: `modules/voidcraft-application/src/main/java/dev/voidcraft/application/weapon/NullstarWaveScheduler.java`, `TickHealthPort.java`
- Test: `modules/voidcraft-application/src/test/java/dev/voidcraft/application/weapon/NullstarWaveSchedulerTest.java`

**Interfaces:**
- Consumes: `NullstarWaveRequest` (Task 5), `NullstarFrontier`, `WorldBlockImpactPort`, `EntityImpactPort`, `MaterialCatalog` (`ProductionMaterialCatalog.create()`), `NullstarDetonationSystem.submitSplash(key, ship, cell, eu)` for wave-touched ships, `TickHealthPort.averageTickMillis()`.
- Produces: `void accept(NullstarWaveRequest)`, `void tick(TickStamp)`; events `NullstarWaveProgress(key, radius, brokenSinceLast, List<BlockCell> sampled≤64)` every 2 ticks and `NullstarWaveEnd(key, finalRadius, NullstarLedger snapshot)`.

- [ ] **Step 1: Failing tests**

```java
@Test void twoCapitalWavesNeverExceedGlobalBreakCap() {
    sched.accept(wave(CAPITAL, 250_000)); sched.accept(wave(CAPITAL, 250_000));
    for (int i = 0; i < 200; i++) { sched.tick(t(i)); assertTrue(world.breaksThisTick() <= 4_096); assertTrue(world.probesThisTick() <= 16_384); }
}
@Test void singleCapitalGroundWaveFinishesInAbout62TicksOnDirt() {}
@Test void adaptiveHalvesAbove40msAndRestoresBelow30ms() {
    health.set(41); sched.tick(t(0)); assertEquals(1_024, world.breaksThisTick());
    health.set(29); sched.tick(t(1)); assertEquals(2_048, world.breaksThisTick());
}
@Test void failedBreaksAreRefundedAndUnloadedAreSkipped() {}
@Test void tickCapDissipatesRemainderAsTickCap() { /* adaptive floor 128 + huge pool → DISSIPATED_TICK_CAP at tick 160 */ }
@Test void crewSweepEveryFourTicksSpendsCapacityFromPool() {
    entities.add(body(20.0 /*hp*/)); // capacity energyFor(20)=34 EU
    run(8); assertEquals(34, ledger.get(PERSONNEL_RADIAL)); assertEquals(1, entities.strikes());
}
@Test void waveTouchingAShipSubmitsOneSplashPerTickFromPool() {}
@Test void endEventCarriesBalancedLedgerAndCloseMovesInFlightToLate() {}
@Test void progressEventEveryTwoTicksWithAtMost64Samples() {}
```

- [ ] **Step 2: Run — FAIL** `./gradlew :voidcraft-application:test --tests '*NullstarWaveSchedulerTest'`

- [ ] **Step 3: Implement** — round-robin waves oldest-first; per wave `breakCap = adaptive(tuning.breaksPerTick())` limited by remaining global; `step = frontier.step(port.probe(dim), ledger.pool(), breakCap, popCap)`; `res = port.breakCells(dim, step.breaks(), prov)`; `ledger.spendFromPool(TERRAIN, cost(res.broken()))`; `frontier.confirm(res.broken(), res.failed())`; ships in `step.shipTouches()` → splash (≤4 ships/wave, ≤1 pulse/ship/tick); every 4 ticks `bodiesWithin(centre, radiusReached)` minus struck set, ≤16, `spendFromPool(PERSONNEL_RADIAL, min(pool, capacity))` then `strike`; end → `closeRemainder(reasonBucket)`; ledger `close()` after `LEDGER_CLOSE_GRACE_TICKS`. Wire into the server tick where `ProjectileSystem` ticks (P7) and the commit phase for `breakCells`.

- [ ] **Step 4: PASS** + `./gradlew :voidcraft-application:test`

- [ ] **Step 5: Commit** `git commit -m "feat(app): Nullstar terrain wave scheduler with global and adaptive tick caps"`

---

### Task 7: Fabric server adapters — registration, batch break, body sphere, packets

**Files:**
- Modify: `modules/voidcraft-adapter-fabric/src/main/java/dev/voidcraft/adapter/fabric/weapon/FabricWorldBlockImpact.java` (`probe`, `breakCells`)
- Modify: the Fabric `EntityImpactPort` implementation (find with `rg -l "implements EntityImpactPort" modules/voidcraft-adapter-fabric`) — `bodiesWithin` via `level.getEntitiesOfClass(LivingEntity.class, AABB)` + sphere filter + `PersonnelHarmPolicy`
- Create: `.../adapter/fabric/projectile/NullstarDetonatePacket.java`, `NullstarWaveProgressPacket.java`, `NullstarWaveEndPacket.java`, `NullstarBroadcast.java`
- Modify: weapon block/item registration (follow `beam_mount`/`phaser_array` pattern), `data/voidcraft/damage_type/nullstar.json`, lang, blockstates, models, `FabricTickHealth implements TickHealthPort`
- Tests: `modules/voidcraft-adapter-fabric/src/test/java/.../weapon/FabricWorldBlockImpactNullstarTest.java`, packet codec round-trip tests, existing registry/asset completeness tests

- [ ] **Step 1: Failing tests** — packet encode/decode round trip for all three; `breakCells` uses flags `50` (assert via a `LevelWriter` seam or a constant `NULLSTAR_BREAK_FLAGS == (Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS)`); block-entity cells reported `failed`; unloaded chunk cells reported `unloaded` (`level.hasChunkAt(pos) == false`); asset completeness expects `nullstar_launcher`, `nullstar_launcher_standard`, `nullstar_launcher_capital`, entity `nullstar`.
- [ ] **Step 2: Run — FAIL** `./gradlew :voidcraft-adapter-fabric:test`
- [ ] **Step 3: Implement** — `probe` reads `level.getBlockState` only when `hasChunkAt`; maps `isAir`/fluid→AIR/PASS, `getDestroySpeed < 0`→UNBREAKABLE, `hasBlockEntity`→BLOCK_ENTITY, VS ship chunk→SHIP; `breakCells` sorts by chunk section then `level.setBlock(pos, Blocks.AIR.defaultBlockState(), NULLSTAR_BREAK_FLAGS)`; protection: reuse `DamageProtectionPolicies` / spawn protection check used by `explode`. Broadcast packets to players within 512 blocks.
- [ ] **Step 4: PASS**
- [ ] **Step 5: Commit** `git commit -m "feat(fabric): Nullstar blocks, batched terrain break, body sphere query and packets"`

---

### Task 8: Client FX + ship loadouts + dev ledger command

**Files:**
- Create: `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/projectile/NullstarRenderer.java`, `NullstarFxState.java`, `NullstarRingMath.java`, `NullstarClientNetworking.java`
- Modify: sounds (`nullstar_launch`, `nullstar_flight_loop`, `nullstar_impact_flash`, `nullstar_shockwave`; synthesize with the repo's existing `scripts/render-*-sounds.py` pattern)
- Modify: `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/scenario/EndeavourHull.java` (light), `EndeavourTwoHull.java` (capital)
- Create: `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/devcommand/DevNullstar.java` (`/voidcraft dev nullstar ledger <key>|last`)
- Tests: `.../client/projectile/NullstarRingMathTest.java`, `EndeavourHullTest` / `EndeavourTwoHullTest` additions

- [ ] **Step 1: Failing tests**

```java
@Test void ringFollowsVisualScheduleAndNeverLagsServer() {
    assertEquals(0.0, NullstarRingMath.radius(CAPITAL, 0, 0, false, 160), 1e-9);
    double vis = NullstarRingMath.radius(CAPITAL, 40, 10, false, 160);
    assertTrue(vis >= 10);
    assertTrue(NullstarRingMath.alpha(CAPITAL, 80, false) > 0, "holds until WaveEnd if server still running");
    assertEquals(0.0, NullstarRingMath.alpha(CAPITAL, 90, true), 1e-9, "fades 10 ticks after end/deadline");
}
@Test void lightRingVisualIs40Ticks() { assertEquals(40, NullstarRingMath.visualTicks(LIGHT)); }

// EndeavourHullTest
@Test void endeavourCarriesOneLightNullstarAndKeepsHerOtherWeapons() {
    assertEquals(1, EndeavourHull.count("nullstar_launcher"));
    assertEquals(previousWeaponCounts(), weaponCountsExcludingNullstar());
}
// EndeavourTwoHullTest
@Test void endeavourTwoCarriesOneCapitalNullstar() { assertEquals(1, EndeavourTwoHull.count("nullstar_launcher_capital")); }
```

- [ ] **Step 2: Run — FAIL** `./gradlew :voidcraft-adapter-fabric-client:test :voidcraft-bootstrap:test`
- [ ] **Step 3: Implement** — flash sprite 6 ticks + bloom; ring mesh radius `eased(max(visual(t), serverRadius))`, visual `finalRadius×1.15` once server ended; break particles only at sampled cells (≤64 per packet); shake/boom scaled by grade; launcher placement on the bow/cheek with a clear forward arc (no own-hull line — verify with `OwnHullLine` test helper).
- [ ] **Step 4: PASS**
- [ ] **Step 5: Commit** `git commit -m "feat(client,ships): Nullstar FX, Endeavour light and Endeavour 2 capital launchers"`

---

### Task 9: Full test suite, real client/server verification, ADR, PR prep

**Files:**
- Create: `verification/nullstar-warhead/README.md`, `verification/nullstar-warhead/evidence/2026-11-XX-<run>/` (screens, logs, MSPT CSV)
- Create: `docs/decisions/0151-nullstar-warhead.md` (next free number after 0150 on develop; confirm with `ls docs/decisions | tail`)

- [ ] **Step 1: Automated** — `./gradlew checkFormat test` green across all modules; paste summary into README.
- [ ] **Step 2: Dedicated server + real client** (`./gradlew :voidcraft-bootstrap:runServer` and `runClient`, or the repo's existing launch scripts used by `verification/hull-defense`), Sodium + vanilla renderer runs as in hull-defense evidence:
  1. Endeavour light Nullstar → dirt pad: crater, ~1 s wave, 6 s cooldown; `/voidcraft dev nullstar ledger last` balanced, TERRAIN ≈ 20,000.
  2. Endeavour 2 capital → open dirt/grass: ≥1000 blocks (expect ~125,000 EU/2), wave ≈ 3.1 s, `/debug` or `spark` MSPT log < 50 ms throughout; capture CSV.
  3. Endeavour 2 capital → shielded, polarized target drone (sandbox): shield collapses first (ShieldImpactHud), polarization band drops, then hull section gutted, crew dummy (armour stand / villager in corridor) killed; ledger shows SHIELD, FIELD, ARMOR, INTEGRITY, PERSONNEL_PATH > 0 and sums to 250,000.
  4. Capital → capital_armor test wall: ~105 armour cells max, epicentre gone.
  5. Two simultaneous capital waves: global cap holds; MSPT log.
  6. Multiplayer second client sees flash/ring/breaks in sync; no client-side block prediction.
- [ ] **Step 3: ADR** — Approach A, cascade table, punch/radial split, tick caps, new ports, conservation rule, block-entity hold.
- [ ] **Step 4: Commit** `git commit -m "docs: Nullstar ADR and live verification evidence"`
- [ ] **Step 5: PR prep (parent/owner opens it)** — branch pushed; PR body links spec, plan, ADR, evidence; checklist: ordinals append-only, beam/spinal/phaser/torpedo tunings unchanged, full suite green, live evidence attached. Opening the PR is a separate owner-approved step.

---

## Spec coverage check

| Spec § | Requirement | Task |
|---|---|---|
| 6.1 | EU / capacitor / cooldown / heat locks | 1 |
| 6.2 | real material costs; ≥1000 soft | 3, 9 |
| 6.5, 13 | flight, lock vs ground, expiry fuse | 4 |
| 8 | split 40/60; cascade order; no bypass | 2, 5 |
| 9 | corridor lattice, depth, pulse energy, 1 pulse/tick, leftover | 2, 5 |
| 10.1 | ship splash sizes/radii/stall | 1, 5 |
| 10.2 | occluded flood, air-run cap, held cells, ship touches | 3, 6 |
| 10.3 | per-wave + global caps, adaptive, durations | 1, 3, 6, 9 |
| 10.4 | flags 50, block entities held, unloaded skip | 7 |
| 10.5 | exhaustion / interruption buckets | 2, 3, 6 |
| 10.6 | radial crew sweep (new port) | 6, 7 |
| 11 | ledger buckets + invariant | 2, 5, 6, 8 (dev command), 9 |
| 12 | packets, visual 2/3/4 s, FX may finish before clearing | 7, 8 |
| 16 | Endeavour light, Endeavour 2 capital | 8 |
| 18, 20 | tests + live verification | all, 9 |

## Placeholder scan
No TBD/TODO. Stubbed test bodies in Tasks 3–6 carry their exact assertions in comments and must be filled before Step 2. ADR number is "next free after 0150", resolved by a command in Task 9.
