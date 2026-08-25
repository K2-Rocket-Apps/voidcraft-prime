# Guided Weapons, Ammunition, Lock/Guidance, and Point Defense — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement Issue #26 — authoritative torpedo/missile launchers, magazines/ammunition, guided projectiles with an explicit lock/guidance-quality contract, and point defense — integrating with the existing #24 damage engine and #16/#25 power/heat systems.

**Architecture:** Projectiles are pure domain-simulated world-space objects (NOT Fabric `Entity`s) held in a new `ProjectileRegistry`, ticked in `voidcraft-domain` alongside a new `LauncherSystem` and `PointDefenseSystem` that mirror `WeaponSystem`'s two-phase (declare/solve/resolve) split exactly. A `LockQualityProvider` port supplies guidance input so production never reads raw enemy state directly into steering, and a scripted test-double provider lives in `voidcraft-adapter-fake`. Presentation (trajectory snapshots, launch/impact/intercept events) mirrors the shipped shield-impact pipeline: a domain hook interface → a bootstrap broadcast hook that decides what's client-safe → an `adapter-fabric` wire packet, radius-gated. Warhead detonation and point-defense interception both terminate in the same `DamageEngine.submit(DamageOrigin.SERVER, DamageRequest)` call `WeaponSystem.resolveFire` already uses — no damage-engine changes.

**Tech Stack:** Java 17+ records/sealed interfaces, Gradle multi-module (14 modules under `modules/`), JUnit 5, Fabric/Minecraft server, Valkyrien Skies (behind the adapter boundary only).

**Spec:** GitHub Issue #26 (`gh issue view 26 --json body`) — full text reproduced in the "Issue Requirements" section below. Working tree: `/home/ubuntu/claude-projects/voidcraft-prime/.worktrees/i26` (Windows mirror: `R:\claude-projects\voidcraft-prime\.worktrees\i26`). All commands and file edits happen inside this worktree, never the shared checkout root.

## Global Constraints

- Never import `org.valkyrienskies.*` outside `voidcraft-adapter-vs`/`voidcraft-adapter-vs-client`. Never let a VS type appear in any public/protected signature anywhere else (`AGENTS.md`, ADR-0002 D1).
- `domain` code must not import Minecraft/Fabric types. Wire packets and Fabric `Entity`-adjacent code live only in `adapter-fabric`/`adapter-fabric-client`.
- Every mutation of authoritative state (component register/update, damage submit) must gate on a `SERVER`-only origin enum, refused before any state is read, exactly like `WeaponCommandOrigin`/`DamageOrigin`/`WeaponFireHandler`.
- No client payload may carry a `ShipKey`, raw target ship identity, exact lock quality, or any field the shield-impact packet's own doc comment would call sensor knowledge. Only the VS engine id the client already holds, plus presentation-safe geometry.
- No per-tick scan of "every entity" or "every block." All new queries are bounded (a spatial index, a capped region, or a capped list) and refuse rather than silently truncate when the bound is exceeded, matching `ComponentRegistry.inRegion`/`ShipBlockPort`/`ShipLocatorPort.shipsIntersecting`.
- Commit messages: short imperative sentences, no conventional-commit prefixes (match `git log` style in this repo, e.g. "Implement beam/spinal weapon fire pipeline...").
- Test class naming: `XxxTest` (unit, `model`/`domain`), `XxxIntegrationTest` (full-stack, `voidcraft-adapter-fake`), `XxxThreatTest` (adversarial/origin-refusal), `XxxBenchmarkTest` (density/perf).
- Run tests with `./gradlew test` from the worktree root; module-scoped with `./gradlew :voidcraft-model:test --tests "dev.voidcraft.model.projectile.ProjectileMotionMathTest"` (standard Gradle multi-module task addressing).
- **Scope decision (record in ADR, Task 18):** "persist" in the issue's acceptance criteria means launchers/magazines/point-defense component extensions round-trip through the existing `ComponentExtensionCodec`/persistence pipeline (disk-durable, like every other component). In-flight projectiles are live simulation state cleaned up safely on ship unload/retirement, target loss, dimension change, and disconnect (a *lifecycle* property, tested per the issue's separate "Unloaded target/projectile..." required-test bullet) — they are not given new disk durability across a full server restart, since nothing in the issue's required tests asks for a projectile's exact mid-flight position to survive a JVM restart, and no existing precedent (not even `DamageEngine`'s own queued-damage durability) does that for anything this transient.

## Issue Requirements (verbatim, for coverage cross-check)

Full body already captured via `gh issue view 26 --json body,...` earlier this session: scope covers launcher/magazine/projectile/fuse-warhead/propulsion-guidance/health-power-heat-cooldown/control components; an authoritative lock/guidance-quality contract with a privileged test provider and no direct enemy truth exposure; launch validation and atomic resource/ammunition consumption; projectile lifecycle, guidance updates, collision/intercept, and physical damage resolution; point-defense components, engagement policy, and server-resolved interception; causal/presentation events and diagnostics. Non-goals: no sensor/EWAR/spoofing/mines, no client-side spawn/steer/hit/intercept/refund, no all-entity/all-block per-tick scan. Dependencies: #16 (power), #24 (damage, merged). Acceptance criteria and required tests are cross-checked task-by-task below (see "Coverage Map" at the end).

---

## Verified existing APIs this plan builds on

(Read directly from source in this session — not inferred from the architecture-survey report alone.)

- `dev.voidcraft.model.space.WorldPoint(x,y,z)`: `.minus(WorldPoint)->WorldVector`, `.plus(WorldVector)->WorldPoint`, `.distanceTo(WorldPoint)->double`.
- `dev.voidcraft.model.space.WorldVector(x,y,z)`: `.length()`, `.scaled(double)`, `.plus(WorldVector)`, `.cross(WorldVector)`. **No `.minus()` or `.dot()` today** (unlike `ModelVector`, which has both) — Task 1 adds them, mirroring `ModelVector`'s existing implementations exactly.
- `dev.voidcraft.model.ship.ShipKey(long value)`, `ComponentKey(long value)`, `TickStamp(long tick)` — positive-value records with `.next()`/`.isAfter()` where relevant.
- `dev.voidcraft.model.ship.ShipHandle(ShipKey ship, ShipEpoch epoch)`.
- `dev.voidcraft.model.ship.ShipKinematics(ShipHandle ship, ShipFrame frame, MassProperties mass, InertiaTensor momentOfInertia, WorldVector linearVelocityMetresPerSecond, WorldVector angularVelocityRadiansPerSecond, TickStamp sourceTick, long physTickIndex)`.
- `dev.voidcraft.domain.ship.ShipStatePort`: `frameOf(ShipHandle)->ShipResult<ShipFrame>`, `kinematicsOf(ShipHandle)->ShipResult<ShipKinematics>`.
- `dev.voidcraft.domain.ship.ShipLocatorPort`: `shipManagingChunkAt(DimensionKey,WorldPoint)->Optional<ShipHandle>`, `shipOwningPlacedBlock(DimensionKey,BlockCell)->Optional<ShipBlockSite>`, `shipsIntersecting(WorldAabb)->ShipResult<List<ShipHandle>>`, `maxIntersectionEdgeMetres()`.
- `dev.voidcraft.domain.ship.ShipBlockPort`: `sample(ShipHandle,BlockCell)->ShipResult<BlockSample>`, `extentOf`, `maxSampleRegionCells()`, `commit` (P8 only).
- `dev.voidcraft.model.damage.DamageRequest(ShipHandle ship, long frameVersion, WorldPoint impact, Optional<WorldVector> incoming, int energy, int attackerFrequencyDeciGhz, DamageKind kind, DamageIngress ingress, int blastRadiusCells, int maxTravelCells, String causeRef, long sequence)`. For a warhead: `kind=DamageKind.BLAST`, `ingress=DamageIngress.EXTERNAL`, `blastRadiusCells>=1`, `maxTravelCells=0` (constructor enforces this pairing), `incoming=Optional.empty()` or the closing velocity direction, `causeRef="projectile:"+key`, `attackerFrequencyDeciGhz` within `ShieldFrequencyTuning.MIN/MAX_FREQUENCY_DECI_GHZ`.
- `dev.voidcraft.domain.damage.DamageEngine`: `submit(DamageOrigin,DamageRequest)->DamageResult<QueuedDamage>`, `boundFrameVersion(ShipHandle)->Optional<Long>`, `beginTick(TickStamp)` (P2/P6), `resolveQueued()` (P7, no args — drains the whole server queue), `commitResolved()` (P8, no args).
- `dev.voidcraft.model.component.ComponentRecord(ComponentKey key, ShipKey ship, ComponentTypeId typeId, ComponentOrigin origin, ComponentPlacement placement, ComponentHealth health, ComponentOperatingState operatingState, ComponentRevision revision, Optional<ComponentExtension> extension, TickStamp changedAt, ComponentCause lastCause)`.
- `dev.voidcraft.model.component.ComponentPlacement(BlockCell cell, ModelVector forward)`: `.modelCentre()`, `.toWorld(ShipFrame)`, `.forwardInWorld(ShipFrame)`.
- `dev.voidcraft.domain.component.ComponentRegistry`: `register(ShipKey,ComponentTypeId,ComponentPlacement,ComponentHealth,ComponentOperatingState,Optional<ComponentExtension>,ComponentCause,TickStamp)->ComponentResult<ComponentRecord>`; `update(ComponentKey,ShipKey,ComponentRevision,ComponentHealth,ComponentOperatingState,Optional<ComponentExtension>,ComponentCause,TickStamp)->ComponentResult<ComponentRecord>`; `get(ComponentKey,ShipKey)->ComponentResult<ComponentRecord>`; `byCapability(ShipKey,CapabilityId)->List<ComponentRecord>`.
- `dev.voidcraft.domain.component.ComponentTypeDescriptor.withRequiredExtension(ComponentTypeId, Set<CapabilityId>, ComponentExtensionCodec)`.
- `dev.voidcraft.domain.component.ComponentExtensionCodec`: `typeId()`, `schemaVersion()`, `encode(ComponentExtension)->byte[]`, `decode(byte[],int)->ComponentExtension`. Mirror `dev.voidcraft.domain.weapon.WeaponExtensionCodec`'s fixed-width big-endian `ByteBuffer` pattern exactly.
- `dev.voidcraft.domain.weapon.WeaponSystem` full two-phase-fire pattern (declareDemand P3 / solve P6 / requestFire validates+commits+queues `PendingFire` / resolveFire P7 drains queue, raycasts, submits `DamageRequest`) — the direct template for `LauncherSystem`.
- `dev.voidcraft.domain.power.PowerAllocationSystem.attachedLoads(ShipKey, ActuatorLoads)`: a hard-coded per-capability loop (actuators, then shield emitters, then `WeaponTypes.WEAPON_MOUNT`) gated on non-zero same-tick transient demand; `isLoad`/`defaultPriority` are hard-coded `typeId().equals(...)` checks. **Task 14 adds a fourth/fifth block the same way** — no refactor to a generic registration scheme (explicit choice, not silently deferred).
- `dev.voidcraft.domain.station.StationCommandHandler`: `kind()`, `accepts(CommandPayload,CommandTarget)`, `resolveTarget(AdmittedCommand)->Optional<StationFault>` (default empty), `apply(AdmittedCommand)->Optional<StationFault>`. Mirror `WeaponFireHandler` exactly for `LauncherFireHandler`.
- Presentation pipeline (shield impact, the template for projectile presentation): `dev.voidcraft.domain.shield.ShieldFailureEffectHook` (domain interface, default no-op methods) → `dev.voidcraft.bootstrap.shield.ShieldImpactBroadcastHook` (reads committed event, converts ship-local anchor to world via live `ShipFrame`, decides exactly what rides the wire, calls the fabric broadcast) → `dev.voidcraft.adapter.fabric.shield.ShieldImpactPacket` (`CHANNEL` `ResourceLocation`, `ENCODED_BYTES` asserted constant, `write`/`read` on `FriendlyByteBuf`, `record Payload(...)`) → `dev.voidcraft.adapter.fabric.shield.ShieldImpactBroadcast.broadcast(server, dimensionNamespace, dimensionPath, worldX, worldY, worldZ, payload)` (radius-gated, `INTEREST_RADIUS_METRES = 192.0`, per-player distance-squared test, silently skips players who can't receive the channel).
- `dev.voidcraft.domain.component.ComponentSpatialIndex`: ship-local 16-cell cube hash (`CUBE_EDGE=16`), `put`/`remove`/`inRegion(BlockRegion,maxMatches)` (probes cubes when region is small, scans occupied cubes when region is large, whichever is cheaper), `Cube.of(BlockCell)` via `Math.floorDiv`. Task 3's `ProjectileSpatialIndex` mirrors this shape in world-space metres instead of ship-local cells.
- Full integration-test fixture wiring template verified in `modules/voidcraft-adapter-fake/src/test/java/dev/voidcraft/adapter/fake/WeaponFireIntegrationTest.java`: `FakeShipWorld.withOnePlateShip()`, registry/topology/allocation/shields/shieldPower/damage-engine construction order, `registry.addListener(...)`, `world.lifecycle().addLifecycleListener(...)`, `world.suspend(ship)`/`world.reload(ship)`, and the tick-loop shape (`declareDemand` → `topology.pumpTopology()` → `allocation.solve` → `weapons.solve` → ... → `resolveFire` → `engine.resolveQueued()` → `engine.commitResolved()`).
- Bootstrap tick wiring (`modules/voidcraft-bootstrap/.../VoidcraftBootstrap.java`): `startTick` calls `damageDriver.begin(tick)` then per-ship `weapons.declareDemand(ship,tick)`; `endTick` calls per-ship `weapons.solve(ship,tick)` (after power solve), then per-ship `weapons.resolveFire(ship,tick)`, then `damageDriver.resolve()`, then `damageDriver.commit()`.

---

## Task 1: World-vector symmetry + projectile/lock core value types (`voidcraft-model`)

**Files:**
- Modify: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/space/WorldVector.java`
- Test: `modules/voidcraft-model/src/test/java/dev/voidcraft/model/space/WorldVectorTest.java` (check if it exists first; add cases if so, create mirroring `ModelVectorTest` if not)
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/ProjectileKey.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/ProjectilePhase.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/FuseKind.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/GuidanceMode.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/WarheadSpec.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/PropulsionSpec.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/MunitionKind.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/ProjectileTuning.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/lock/TargetRef.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/lock/LockQuality.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/lock/LockQualityView.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/ProjectileState.java`
- Test: `modules/voidcraft-model/src/test/java/dev/voidcraft/model/projectile/ProjectileStateTest.java`
- Test: `modules/voidcraft-model/src/test/java/dev/voidcraft/model/lock/LockQualityTest.java`

**Interfaces:**
- Produces: `WorldVector.minus(WorldVector)->WorldVector`, `WorldVector.dot(WorldVector)->double`; every type below, consumed by Task 2 (`ProjectileMotionMath`) and Task 3+ (`ProjectileSpatialIndex`, `LauncherSystem`, `ProjectileSystem`).

- [ ] **Step 1: Write failing tests for the WorldVector symmetry addition**

```java
// modules/voidcraft-model/src/test/java/dev/voidcraft/model/space/WorldVectorTest.java
package dev.voidcraft.model.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;

class WorldVectorTest {
    @Test
    void minusSubtractsComponentwise() {
        WorldVector a = new WorldVector(5, 3, 1);
        WorldVector b = new WorldVector(2, 1, 1);
        assertEquals(new WorldVector(3, 2, 0), a.minus(b));
    }

    @Test
    void dotMultipliesAndSumsComponents() {
        WorldVector a = new WorldVector(1, 2, 3);
        WorldVector b = new WorldVector(4, 5, 6);
        assertEquals(32.0, a.dot(b), 1e-9);
    }
}
```

If `WorldVectorTest.java` already exists, add these two `@Test` methods to it instead of creating a new file (check with `find modules/voidcraft-model/src/test -iname WorldVectorTest.java` first).

- [ ] **Step 2: Run to verify failure**

Run: `./gradlew :voidcraft-model:test --tests "dev.voidcraft.model.space.WorldVectorTest"`
Expected: FAIL (method `minus`/`dot` not defined on `WorldVector`).

- [ ] **Step 3: Add the two methods to `WorldVector`, mirroring `ModelVector`'s existing implementation exactly**

```java
    /**
     * The difference of this vector and another on the same axes.
     *
     * @param other the vector to subtract
     * @return this minus other
     */
    public WorldVector minus(WorldVector other) {
        return new WorldVector(x - other.x, y - other.y, z - other.z);
    }

    /**
     * The dot product of this vector with another on the same axes.
     *
     * @param other the other operand
     * @return the dot product
     */
    public double dot(WorldVector other) {
        return x * other.x + y * other.y + z * other.z;
    }
```

Insert alongside the existing `plus`/`cross` methods.

- [ ] **Step 4: Run to verify pass**

Run: `./gradlew :voidcraft-model:test --tests "dev.voidcraft.model.space.WorldVectorTest"`
Expected: PASS

- [ ] **Step 5: Write failing tests for the new lock/projectile value types**

```java
// modules/voidcraft-model/src/test/java/dev/voidcraft/model/lock/LockQualityTest.java
package dev.voidcraft.model.lock;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class LockQualityTest {
    @Test
    void rejectsOutOfRangeValues() {
        assertThrows(IllegalArgumentException.class, () -> new LockQuality(-1));
        assertThrows(IllegalArgumentException.class, () -> new LockQuality(1001));
    }

    @Test
    void noneIsLostAndFullIsNot() {
        assertTrue(LockQuality.NONE.isLost());
        assertFalse(LockQuality.FULL.isLost());
    }
}
```

```java
// modules/voidcraft-model/src/test/java/dev/voidcraft/model/projectile/ProjectileStateTest.java
package dev.voidcraft.model.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ProjectileStateTest {

    private static ProjectileTuning torpedoTuning() {
        return new ProjectileTuning(
                PropulsionSpec.torpedoDefaults(),
                WarheadSpec.torpedoDefaults(),
                GuidanceMode.LOCK_FOLLOWING);
    }

    @Test
    void withMotionReplacesOnlyPositionVelocityAndTravelled() {
        ProjectileState initial = new ProjectileState(
                new ProjectileKey(1L), new ShipKey(1L), new ComponentKey(1L), torpedoTuning(),
                Optional.empty(), WorldPoint.ORIGIN, WorldVector.ZERO, 0, LockQuality.NONE,
                ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L);

        ProjectileState moved = initial.withMotion(
                new WorldPoint(10, 0, 0), new WorldVector(1, 0, 0), 10);

        assertEquals(new WorldPoint(10, 0, 0), moved.position());
        assertEquals(new WorldVector(1, 0, 0), moved.velocity());
        assertEquals(10, moved.travelledMetres());
        assertEquals(initial.key(), moved.key());
        assertEquals(initial.phase(), moved.phase());
    }
}
```

- [ ] **Step 6: Run to verify failure (classes do not exist yet)**

Run: `./gradlew :voidcraft-model:test --tests "dev.voidcraft.model.lock.LockQualityTest" --tests "dev.voidcraft.model.projectile.ProjectileStateTest"`
Expected: FAIL (compilation error, classes missing)

- [ ] **Step 7: Implement the value types**

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/lock/TargetRef.java
package dev.voidcraft.model.lock;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/** A guided weapon's designated target: a whole ship, not a component. */
public record TargetRef(ShipKey ship) {
    public TargetRef {
        Objects.requireNonNull(ship, "ship");
    }
}
```

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/lock/LockQuality.java
package dev.voidcraft.model.lock;

/**
 * How well a guided weapon currently knows where its target is, in parts per thousand.
 *
 * <p>This is the authoritative input Issue #26's guidance math consumes instead of raw target
 * state. Zero means guidance is lost this tick; production quality degrades with range/occlusion
 * today and is the seam Issue #34's real sensors/EWAR will drive without an API change.
 *
 * @param partsPerThousand quality, 0..1000
 */
public record LockQuality(int partsPerThousand) {

    public static final LockQuality NONE = new LockQuality(0);
    public static final LockQuality FULL = new LockQuality(1000);

    public LockQuality {
        if (partsPerThousand < 0 || partsPerThousand > 1000) {
            throw new IllegalArgumentException(
                    "partsPerThousand must be 0..1000, got " + partsPerThousand);
        }
    }

    /**
     * Whether guidance has nothing to steer by this tick.
     *
     * @return true when quality is zero
     */
    public boolean isLost() {
        return partsPerThousand == 0;
    }
}
```

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/lock/LockQualityView.java
package dev.voidcraft.model.lock;

import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One observer's authoritative knowledge of one target's lock quality this tick.
 *
 * @param target the designated target
 * @param quality the current lock quality
 * @param asOf the tick this view was produced for
 */
public record LockQualityView(TargetRef target, LockQuality quality, TickStamp asOf) {
    public LockQualityView {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(quality, "quality");
        Objects.requireNonNull(asOf, "asOf");
    }
}
```

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/ProjectileKey.java
package dev.voidcraft.model.projectile;

/** Voidcraft's stable identity for one live projectile. Positive; zero refused, mirroring ComponentKey/ShipKey. */
public record ProjectileKey(long value) {
    public ProjectileKey {
        if (value <= 0L) {
            throw new IllegalArgumentException("projectile key must be positive, got " + value);
        }
    }

    @Override
    public String toString() {
        return "projectile#" + value;
    }
}
```

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/ProjectilePhase.java
package dev.voidcraft.model.projectile;

/** Where a projectile is in its authoritative lifecycle. */
public enum ProjectilePhase {
    /** Travelling, guidance and collision are evaluated every tick. */
    IN_FLIGHT,
    /** Detonating this tick; the damage request has been (or is about to be) submitted. */
    DETONATING,
    /** Terminal: removed from the live registry next tick. */
    SPENT
}
```

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/FuseKind.java
package dev.voidcraft.model.projectile;

/** How a warhead decides when to detonate. */
public enum FuseKind {
    /** Detonates only on collision with a solid ship cell. */
    CONTACT,
    /** Detonates when within the warhead's proximity radius of its target, even without contact. */
    PROXIMITY,
    /** Detonates a fixed number of ticks after launch, whichever comes first with range/contact. */
    TIMED
}
```

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/GuidanceMode.java
package dev.voidcraft.model.projectile;

/** Whether a projectile steers toward a designated target or flies its launch heading unchanged. */
public enum GuidanceMode {
    UNGUIDED,
    LOCK_FOLLOWING
}
```

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/MunitionKind.java
package dev.voidcraft.model.projectile;

/** Which family of preset tuning a magazine round belongs to. */
public enum MunitionKind {
    TORPEDO,
    MISSILE
}
```

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/WarheadSpec.java
package dev.voidcraft.model.projectile;

/**
 * @param energy submitted as the DamageRequest's energy; bounded by MaterialProfile.MAX_ENERGY at
 *     the call site in ProjectileSystem, not here (this type has no dependency on the damage module)
 * @param blastRadiusCells submitted as DamageRequest.blastRadiusCells
 * @param fuseKind how detonation timing is decided
 * @param proximityRadiusMetres world-space trigger radius for a PROXIMITY fuse; unused otherwise
 * @param armDelayTicks ticks after launch before the fuse may trigger at all (prevents a
 *     just-launched torpedo detonating on its own launching ship)
 */
public record WarheadSpec(
        int energy, int blastRadiusCells, FuseKind fuseKind, int proximityRadiusMetres, int armDelayTicks) {

    public WarheadSpec {
        if (energy <= 0) {
            throw new IllegalArgumentException("energy must be positive, got " + energy);
        }
        if (blastRadiusCells < 1) {
            throw new IllegalArgumentException("blastRadiusCells must be positive, got " + blastRadiusCells);
        }
        if (fuseKind == FuseKind.PROXIMITY && proximityRadiusMetres <= 0) {
            throw new IllegalArgumentException("a proximity fuse requires a positive proximityRadiusMetres");
        }
        if (armDelayTicks < 0) {
            throw new IllegalArgumentException("armDelayTicks must not be negative, got " + armDelayTicks);
        }
    }

    /** A torpedo: large warhead, contact fuse, arms slowly (it starts very close to its launching ship). */
    public static WarheadSpec torpedoDefaults() {
        return new WarheadSpec(2000, 4, FuseKind.CONTACT, 0, 20);
    }

    /** A missile: smaller warhead, proximity fuse, arms quickly. */
    public static WarheadSpec missileDefaults() {
        return new WarheadSpec(800, 2, FuseKind.PROXIMITY, 4, 5);
    }
}
```

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/PropulsionSpec.java
package dev.voidcraft.model.projectile;

/**
 * @param maxSpeedMetresPerTick top speed
 * @param accelerationMetresPerTick2 how fast speed ramps toward maxSpeed each tick
 * @param maxTurnMilliDegreesPerTick steering authority, thousandths of a degree per tick
 * @param maxRangeMetres self-destructs (fuse aside) once travelledMetres reaches this
 */
public record PropulsionSpec(
        int maxSpeedMetresPerTick, int accelerationMetresPerTick2, int maxTurnMilliDegreesPerTick, int maxRangeMetres) {

    public PropulsionSpec {
        if (maxSpeedMetresPerTick <= 0) {
            throw new IllegalArgumentException("maxSpeedMetresPerTick must be positive");
        }
        if (accelerationMetresPerTick2 <= 0) {
            throw new IllegalArgumentException("accelerationMetresPerTick2 must be positive");
        }
        if (maxTurnMilliDegreesPerTick <= 0) {
            throw new IllegalArgumentException("maxTurnMilliDegreesPerTick must be positive");
        }
        if (maxRangeMetres <= 0) {
            throw new IllegalArgumentException("maxRangeMetres must be positive");
        }
    }

    /** A torpedo: slower, tighter turns, longer range, unlimited-feeling endurance. */
    public static PropulsionSpec torpedoDefaults() {
        return new PropulsionSpec(8, 1, 3000, 2000);
    }

    /** A missile: faster, sharper turns, shorter range. */
    public static PropulsionSpec missileDefaults() {
        return new PropulsionSpec(20, 3, 9000, 800);
    }
}
```

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/ProjectileTuning.java
package dev.voidcraft.model.projectile;

import java.util.Objects;

/** Fixed per-munition-kind balance, looked up by kind, not persisted — mirrors WeaponTuning. */
public record ProjectileTuning(PropulsionSpec propulsion, WarheadSpec warhead, GuidanceMode guidanceMode) {
    public ProjectileTuning {
        Objects.requireNonNull(propulsion, "propulsion");
        Objects.requireNonNull(warhead, "warhead");
        Objects.requireNonNull(guidanceMode, "guidanceMode");
    }

    public static ProjectileTuning torpedoDefaults() {
        return new ProjectileTuning(
                PropulsionSpec.torpedoDefaults(), WarheadSpec.torpedoDefaults(), GuidanceMode.LOCK_FOLLOWING);
    }

    public static ProjectileTuning missileDefaults() {
        return new ProjectileTuning(
                PropulsionSpec.missileDefaults(), WarheadSpec.missileDefaults(), GuidanceMode.LOCK_FOLLOWING);
    }
}
```

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/ProjectileState.java
package dev.voidcraft.model.projectile;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * One live projectile's authoritative state: world-space, not ship-local, because a flying
 * munition is not attached to any one ship's component registry.
 *
 * @param key stable identity
 * @param ownerShip the ship whose launcher fired this
 * @param sourceLauncher the launcher component that fired this, for attribution/diagnostics
 * @param tuning fixed propulsion/warhead/guidance-mode for this round
 * @param target the designated target, empty for an unguided round
 * @param position current world position
 * @param velocity current world velocity, metres/tick
 * @param travelledMetres cumulative distance travelled, for range/fuse checks
 * @param lastQuality the most recent LockQualityView's quality; NONE before the first guidance tick
 * @param phase lifecycle phase
 * @param spawnedAt the tick this projectile was created
 * @param sequence the originating launch command's sequence, carried onto the eventual DamageRequest
 */
public record ProjectileState(
        ProjectileKey key,
        ShipKey ownerShip,
        ComponentKey sourceLauncher,
        ProjectileTuning tuning,
        Optional<TargetRef> target,
        WorldPoint position,
        WorldVector velocity,
        int travelledMetres,
        LockQuality lastQuality,
        ProjectilePhase phase,
        TickStamp spawnedAt,
        long sequence) {

    public ProjectileState {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(ownerShip, "ownerShip");
        Objects.requireNonNull(sourceLauncher, "sourceLauncher");
        Objects.requireNonNull(tuning, "tuning");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(lastQuality, "lastQuality");
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(spawnedAt, "spawnedAt");
        if (travelledMetres < 0) {
            throw new IllegalArgumentException("travelledMetres must not be negative");
        }
        if (sequence <= 0L) {
            throw new IllegalArgumentException("sequence must be positive");
        }
        if (tuning.guidanceMode() == GuidanceMode.UNGUIDED && target.isPresent()) {
            throw new IllegalArgumentException("an unguided round must not carry a target");
        }
    }

    public ProjectileState withMotion(WorldPoint newPosition, WorldVector newVelocity, int newTravelledMetres) {
        return new ProjectileState(key, ownerShip, sourceLauncher, tuning, target,
                newPosition, newVelocity, newTravelledMetres, lastQuality, phase, spawnedAt, sequence);
    }

    public ProjectileState withQuality(LockQuality quality) {
        return new ProjectileState(key, ownerShip, sourceLauncher, tuning, target,
                position, velocity, travelledMetres, quality, phase, spawnedAt, sequence);
    }

    public ProjectileState withPhase(ProjectilePhase newPhase) {
        return new ProjectileState(key, ownerShip, sourceLauncher, tuning, target,
                position, velocity, travelledMetres, lastQuality, newPhase, spawnedAt, sequence);
    }
}
```

- [ ] **Step 8: Run to verify pass**

Run: `./gradlew :voidcraft-model:test --tests "dev.voidcraft.model.lock.*" --tests "dev.voidcraft.model.projectile.*"`
Expected: PASS

- [ ] **Step 9: Commit**

```bash
git add modules/voidcraft-model/src/main/java/dev/voidcraft/model/space/WorldVector.java modules/voidcraft-model/src/test/java/dev/voidcraft/model/space/WorldVectorTest.java modules/voidcraft-model/src/main/java/dev/voidcraft/model/lock modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile modules/voidcraft-model/src/test/java/dev/voidcraft/model/lock modules/voidcraft-model/src/test/java/dev/voidcraft/model/projectile
git commit -m "Add projectile and lock-quality value types, and WorldVector's missing minus/dot"
```

---

## Task 2: Projectile motion math (`voidcraft-model`)

**Files:**
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/ProjectileMotionMath.java`
- Test: `modules/voidcraft-model/src/test/java/dev/voidcraft/model/projectile/ProjectileMotionMathTest.java`

**Interfaces:**
- Consumes: `ProjectileState`, `ProjectileTuning`, `WorldVector.minus/dot/scaled/plus/length`, `WorldPoint.minus/plus/distanceTo` (Task 1).
- Produces: `ProjectileMotionMath.integrate(ProjectileState, Optional<WorldPoint> guidancePoint, int deltaTicks)->ProjectileState`, `.hasExceededRange(ProjectileState)->boolean`, `.hasLostGuidance(ProjectileState)->boolean`, `.shouldDetonateProximity(ProjectileState, WorldPoint threatPoint)->boolean`. Consumed by Task 9 (`ProjectileSystem`).

- [ ] **Step 1: Write failing tests**

```java
package dev.voidcraft.model.projectile;

import static org.junit.jupiter.api.Assertions.*;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ProjectileMotionMathTest {

    private static ProjectileState freshMissile(WorldPoint position, WorldVector velocity) {
        return new ProjectileState(
                new ProjectileKey(1L), new ShipKey(1L), new ComponentKey(1L),
                ProjectileTuning.missileDefaults(), Optional.of(new TargetRef(new ShipKey(2L))),
                position, velocity, 0, LockQuality.FULL, ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L);
    }

    @Test
    void withNoGuidancePointItContinuesStraightAndAccelerates() {
        ProjectileState state = freshMissile(WorldPoint.ORIGIN, new WorldVector(5, 0, 0));

        ProjectileState next = ProjectileMotionMath.integrate(state, Optional.empty(), 1);

        assertEquals(8.0, next.velocity().x(), 1e-9, "accelerates toward maxSpeed by accelerationMetresPerTick2");
        assertEquals(0.0, next.velocity().y(), 1e-9);
        assertEquals(0.0, next.velocity().z(), 1e-9);
        assertTrue(next.travelledMetres() > state.travelledMetres());
    }

    @Test
    void steersTowardAGuidancePointWithinTurnLimit() {
        ProjectileState state = freshMissile(WorldPoint.ORIGIN, new WorldVector(10, 0, 0));
        WorldPoint farToTheSide = new WorldPoint(1_000_000, 1_000_000, 0);

        ProjectileState next = ProjectileMotionMath.integrate(state, Optional.of(farToTheSide), 1);

        assertTrue(next.velocity().y() > 0, "turns toward the guidance point rather than continuing straight");
    }

    @Test
    void hasExceededRangeIsTrueOnlyAtOrPastMaxRange() {
        ProjectileState state = freshMissile(WorldPoint.ORIGIN, WorldVector.ZERO);
        ProjectileState underRange = state.withMotion(state.position(), state.velocity(),
                ProjectileTuning.missileDefaults().propulsion().maxRangeMetres() - 1);
        ProjectileState atRange = state.withMotion(state.position(), state.velocity(),
                ProjectileTuning.missileDefaults().propulsion().maxRangeMetres());

        assertFalse(ProjectileMotionMath.hasExceededRange(underRange));
        assertTrue(ProjectileMotionMath.hasExceededRange(atRange));
    }

    @Test
    void hasLostGuidanceIsTrueOnlyForAGuidedRoundAtZeroQuality() {
        ProjectileState guided = freshMissile(WorldPoint.ORIGIN, WorldVector.ZERO);
        ProjectileState lost = guided.withQuality(LockQuality.NONE);
        ProjectileState stillLocked = guided.withQuality(LockQuality.FULL);

        assertTrue(ProjectileMotionMath.hasLostGuidance(lost));
        assertFalse(ProjectileMotionMath.hasLostGuidance(stillLocked));
    }

    @Test
    void shouldDetonateProximityRespectsTheWarheadsRadiusAndFuseKind() {
        WarheadSpec proximity = WarheadSpec.missileDefaults();
        ProjectileTuning tuning = new ProjectileTuning(PropulsionSpec.missileDefaults(), proximity, GuidanceMode.LOCK_FOLLOWING);
        ProjectileState state = new ProjectileState(
                new ProjectileKey(1L), new ShipKey(1L), new ComponentKey(1L), tuning,
                Optional.of(new TargetRef(new ShipKey(2L))), WorldPoint.ORIGIN, WorldVector.ZERO, 0,
                LockQuality.FULL, ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L);

        assertTrue(ProjectileMotionMath.shouldDetonateProximity(
                state, new WorldPoint(proximity.proximityRadiusMetres() - 1, 0, 0)));
        assertFalse(ProjectileMotionMath.shouldDetonateProximity(
                state, new WorldPoint(proximity.proximityRadiusMetres() + 10, 0, 0)));
    }
}
```

- [ ] **Step 2: Run to verify failure**

Run: `./gradlew :voidcraft-model:test --tests "dev.voidcraft.model.projectile.ProjectileMotionMathTest"`
Expected: FAIL (class does not exist)

- [ ] **Step 3: Implement**

```java
package dev.voidcraft.model.projectile;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;

/** Pure guidance/propulsion/fuse math for one projectile. No I/O, no registry access. */
public final class ProjectileMotionMath {

    private ProjectileMotionMath() {
    }

    /**
     * Advances one projectile by {@code deltaTicks}: turns toward {@code guidancePoint} (capped by
     * the tuning's turn rate) or holds heading when absent, accelerates toward max speed, and
     * advances position and cumulative travelled distance.
     *
     * @param state the state entering this tick
     * @param guidancePoint the point to steer toward this tick, empty to fly the current heading
     * @param deltaTicks ticks to advance, positive
     * @return the next state
     */
    public static ProjectileState integrate(ProjectileState state, Optional<WorldPoint> guidancePoint, int deltaTicks) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(guidancePoint, "guidancePoint");
        if (deltaTicks <= 0) {
            throw new IllegalArgumentException("deltaTicks must be positive, got " + deltaTicks);
        }
        PropulsionSpec propulsion = state.tuning().propulsion();
        WorldVector currentVelocity = state.velocity();
        double currentSpeed = currentVelocity.length();
        WorldVector currentDirection = currentSpeed > 0.0
                ? currentVelocity.scaled(1.0 / currentSpeed)
                : new WorldVector(1, 0, 0);

        WorldVector desiredDirection = guidancePoint
                .map(point -> {
                    WorldVector toPoint = point.minus(state.position());
                    double length = toPoint.length();
                    return length > 0.0 ? toPoint.scaled(1.0 / length) : currentDirection;
                })
                .orElse(currentDirection);

        WorldVector nextDirection = rotateToward(
                currentDirection, desiredDirection, propulsion.maxTurnMilliDegreesPerTick() * (long) deltaTicks);

        double nextSpeed = Math.min(propulsion.maxSpeedMetresPerTick(),
                currentSpeed + (double) propulsion.accelerationMetresPerTick2() * deltaTicks);
        WorldVector nextVelocity = nextDirection.scaled(nextSpeed);
        WorldPoint nextPosition = state.position().plus(nextVelocity.scaled(deltaTicks));
        int nextTravelled = (int) Math.min(Integer.MAX_VALUE,
                state.travelledMetres() + Math.round(nextVelocity.length() * deltaTicks));

        return state.withMotion(nextPosition, nextVelocity, nextTravelled);
    }

    /**
     * Whether propulsion's range budget is spent.
     *
     * @param state the state to check
     * @return true when travelled distance is at or past maxRangeMetres
     */
    public static boolean hasExceededRange(ProjectileState state) {
        Objects.requireNonNull(state, "state");
        return state.travelledMetres() >= state.tuning().propulsion().maxRangeMetres();
    }

    /**
     * Whether a guided round has nothing to steer by this tick.
     *
     * @param state the state to check
     * @return true only for a round with a target whose last quality is zero
     */
    public static boolean hasLostGuidance(ProjectileState state) {
        Objects.requireNonNull(state, "state");
        return state.tuning().guidanceMode() == GuidanceMode.LOCK_FOLLOWING
                && state.target().isPresent()
                && state.lastQuality().isLost();
    }

    /**
     * Whether a proximity-fused warhead should detonate against a threat point this tick.
     *
     * @param state the projectile
     * @param threatPoint the world point to test proximity against (the target's current position)
     * @return true when the fuse is PROXIMITY and the point is within its radius
     */
    public static boolean shouldDetonateProximity(ProjectileState state, WorldPoint threatPoint) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(threatPoint, "threatPoint");
        WarheadSpec warhead = state.tuning().warhead();
        if (warhead.fuseKind() != FuseKind.PROXIMITY) {
            return false;
        }
        return state.position().distanceTo(threatPoint) <= warhead.proximityRadiusMetres();
    }

    private static WorldVector rotateToward(WorldVector from, WorldVector to, long maxMilliDegrees) {
        double cos = Math.max(-1.0, Math.min(1.0, from.dot(to)));
        double angleMilliDegrees = Math.toDegrees(Math.acos(cos)) * 1000.0;
        if (angleMilliDegrees <= maxMilliDegrees || angleMilliDegrees < 1e-6) {
            return to;
        }
        double t = maxMilliDegrees / angleMilliDegrees;
        WorldVector blended = from.scaled(1 - t).plus(to.scaled(t));
        double length = blended.length();
        return length > 0.0 ? blended.scaled(1.0 / length) : from;
    }
}
```

- [ ] **Step 4: Run to verify pass**

Run: `./gradlew :voidcraft-model:test --tests "dev.voidcraft.model.projectile.ProjectileMotionMathTest"`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add modules/voidcraft-model/src/main/java/dev/voidcraft/model/projectile/ProjectileMotionMath.java modules/voidcraft-model/src/test/java/dev/voidcraft/model/projectile/ProjectileMotionMathTest.java
git commit -m "Add pure guidance/propulsion/fuse math for projectiles"
```

---

## Task 3: ProjectileSpatialIndex and ProjectileRegistry (`voidcraft-domain`)

**Files:**
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/projectile/ProjectileSpatialIndex.java`
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/projectile/ProjectileRegistry.java`
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/projectile/ProjectileFault.java`
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/projectile/ProjectileFaultCode.java`
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/projectile/ProjectileRegistryResult.java`
- Test: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/projectile/ProjectileSpatialIndexTest.java`
- Test: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/projectile/ProjectileRegistryTest.java`

**Interfaces:**
- Consumes: `ProjectileState`/`ProjectileKey` (Task 1), `DimensionKey`/`WorldPoint` (verified).
- Produces: `ProjectileSpatialIndex` — a per-dimension world-space cube hash mirroring `ComponentSpatialIndex` exactly (same `put(ProjectileKey,WorldPoint)`/`remove(ProjectileKey)`/`size()` shape) but with a metre-based `CUBE_EDGE_METRES` (e.g. 32.0) instead of a 16-cell ship-local cube, and `nearWorldPoint(WorldPoint centre, double radiusMetres, int maxMatches)->List<ProjectileKey>` instead of `inRegion(BlockRegion,int)` (probes/scans cubes the same way, using integer floor-division bucketing on doubles — write this from scratch rather than reusing `ComponentSpatialIndex.Cube`, since that type is `BlockCell`/ship-local-specific). `ProjectileRegistry` — `spawn(ProjectileState)->ProjectileRegistryResult<ProjectileState>` (refuses `CAPACITY_EXCEEDED` above a configured ceiling, e.g. 2048 server-wide, mirroring the "refuse rather than truncate" convention), `get(ProjectileKey)->ProjectileRegistryResult<ProjectileState>`, `update(ProjectileState)->ProjectileRegistryResult<ProjectileState>` (keeps the spatial index in sync on every position change), `remove(ProjectileKey)`, `allInDimension(DimensionKey)->List<ProjectileState>`, `nearWorldPoint(DimensionKey, WorldPoint, double radiusMetres, int maxMatches)->ProjectileRegistryResult<List<ProjectileState>>`, `ownedByShip(ShipKey)->List<ProjectileState>` (a small per-ship secondary index, for lifecycle cleanup in Task 9). Consumed by Task 8 (spawn on launch), Task 9 (tick/remove/lifecycle cleanup), Task 11 (point-defense threat queries).

- [ ] **Step 1-2: Write and run failing tests**: `ProjectileSpatialIndexTest` mirrors `ComponentSpatialIndex`'s own test file (`find modules/voidcraft-domain/src/test -iname ComponentSpatialIndexTest.java`, read it, mirror its structure with world points instead of block cells) — insert several projectiles at known positions, assert a radius query returns exactly the ones inside, none outside, and that moving a projectile (`put` again with a new position) relocates it rather than duplicating. `ProjectileRegistryTest` — spawn returns a live record with the requested key; a second spawn with the same key is refused (`DUPLICATE_ID`-equivalent fault); spawning past the capacity ceiling is refused (`CAPACITY_EXCEEDED`) without mutating anything; `update` after a position change is reflected in a subsequent `nearWorldPoint` query; `remove` drops it from both the identity map and the spatial index; `ownedByShip` returns only that ship's projectiles.

- [ ] **Step 3: Implement.** For `ProjectileSpatialIndex`, use a `record Cube(long x, long y, long z)` bucketed by `Math.floorDiv((long) Math.floor(coordinate), (long) CUBE_EDGE_METRES)` per axis (double coordinates make exact cube-edge alignment less critical than the integer ship-local case — a generous `CUBE_EDGE_METRES` like 32.0 and a radius query that checks true Euclidean distance against `WorldPoint.distanceTo` after the coarse cube filter, exactly as `ComponentSpatialIndex.collectFromCube` re-checks `region.contains(cell)` after the coarse cube lookup). For `ProjectileRegistry`, hold `Map<ProjectileKey,ProjectileState>`, `Map<DimensionKey,ProjectileSpatialIndex>`, `Map<ShipKey,Set<ProjectileKey>>`, and a configurable `int capacity` (constructor parameter, default e.g. 2048, mirroring `ComponentRegistry.DEFAULT_REGION_LIMIT`'s "named constant, not a magic number" convention).

- [ ] **Step 4: Run to verify pass.**
- [ ] **Step 5: Commit** — `git commit -m "Add a bounded world-space projectile registry and spatial index"`

---

## Task 4: LockQualityProvider port + DefaultLockQualityProvider (`voidcraft-domain`)

**Files:**
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/lock/LockQualityProvider.java`
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/lock/DefaultLockQualityProvider.java`
- Test: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/lock/DefaultLockQualityProviderTest.java`

**Interfaces:**
- Consumes: `ShipStatePort.kinematicsOf(ShipHandle)->ShipResult<ShipKinematics>` (verified above), `TargetRef`/`LockQualityView`/`LockQuality` (Task 1).
- Produces: `LockQualityProvider.query(ShipHandle observer, TargetRef target, TickStamp tick)->LockQualityView`. Consumed by Task 9 (`ProjectileSystem`) and Task 5 (test double implements the same interface).

- [ ] **Step 1: Write failing test**

```java
package dev.voidcraft.domain.lock;

import static org.junit.jupiter.api.Assertions.*;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.*;
import dev.voidcraft.model.space.*;
import dev.voidcraft.model.time.TickStamp;
import org.junit.jupiter.api.Test;

class DefaultLockQualityProviderTest {

    @Test
    void closeTargetHasHigherQualityThanFarTarget() {
        ShipStatePort state = ship -> ShipResult.of(kinematicsAt(ship, new WorldPoint(0, 0, distanceFor(ship))));
        DefaultLockQualityProvider provider = new DefaultLockQualityProvider(state, 500);
        ShipHandle observer = handle(1L);
        TickStamp tick = new TickStamp(1L);

        var near = provider.query(observer, new TargetRef(new ShipKey(2L)), tick);
        var far = provider.query(observer, new TargetRef(new ShipKey(3L)), tick);

        assertTrue(near.quality().partsPerThousand() > far.quality().partsPerThousand());
    }

    @Test
    void beyondMaxRangeQualityIsZero() {
        ShipStatePort state = ship -> ShipResult.of(kinematicsAt(ship, new WorldPoint(0, 0, 10_000)));
        DefaultLockQualityProvider provider = new DefaultLockQualityProvider(state, 500);

        var view = provider.query(handle(1L), new TargetRef(new ShipKey(2L)), new TickStamp(1L));

        assertTrue(view.quality().isLost());
    }

    private static long distanceFor(ShipHandle ship) {
        return ship.ship().value() == 2L ? 50L : 490L;
    }

    private static ShipKinematics kinematicsAt(ShipHandle ship, WorldPoint point) {
        ShipFrame frame = new ShipFrame(new DimensionKey("minecraft", "overworld"), ModelPoint.ORIGIN, point, Rotation.IDENTITY, 1.0);
        return new ShipKinematics(ship, frame, MassProperties.uniform(1000, ModelPoint.ORIGIN),
                InertiaTensor.identity(1000), WorldVector.ZERO, WorldVector.ZERO, new TickStamp(1L), 1L);
    }

    private static ShipHandle handle(long value) {
        return new ShipHandle(new ShipKey(value), ShipEpoch.INITIAL);
    }
}
```

Before writing this test, `find modules/voidcraft-model/src/main/java -iname "Rotation.java" -o -iname "MassProperties.java" -o -iname "InertiaTensor.java"` and read their static factories — `Rotation.IDENTITY`, `MassProperties.uniform(...)`, `InertiaTensor.identity(...)` are plausible names inferred from this codebase's other static-factory conventions (`WorldVector.ZERO`, `WeaponTuning.beamDefaults()`) but were **not** individually verified this session; adjust the test to whatever the real factories are named. The behavior under test (closer target ⇒ higher quality; beyond a configured max range ⇒ zero) is what matters, not these exact three helper calls.

- [ ] **Step 2: Run to verify failure** — `./gradlew :voidcraft-domain:test --tests "dev.voidcraft.domain.lock.DefaultLockQualityProviderTest"`, expect compilation failure (classes absent).

- [ ] **Step 3: Implement**

```java
// LockQualityProvider.java
package dev.voidcraft.domain.lock;

import dev.voidcraft.model.lock.LockQualityView;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.time.TickStamp;

/**
 * The authoritative lock/guidance-quality input contract. Guidance consumes this, never raw
 * target state, so a later real sensor/EWAR implementation (Issue #34) drops in without an API
 * change, and a test can inject a scripted implementation for deterministic scenarios.
 */
public interface LockQualityProvider {

    /**
     * @param observer the ship whose launcher/projectile is asking
     * @param target the designated target
     * @param tick the asking tick
     * @return this tick's authoritative quality view for that target
     */
    LockQualityView query(ShipHandle observer, TargetRef target, TickStamp tick);
}
```

```java
// DefaultLockQualityProvider.java
package dev.voidcraft.domain.lock;

import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.LockQualityView;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * Production lock quality: a bounded range-based falloff between two observed ships' kinematics.
 * This is deliberately not omniscient — quality reaches zero at {@code maxRangeMetres} — but it is
 * also deliberately not real sensors: no line-of-sight, occlusion, or EWAR term exists yet. Issue
 * #34 replaces or wraps this; nothing here assumes it is the final word.
 */
public final class DefaultLockQualityProvider implements LockQualityProvider {

    private final ShipStatePort shipState;
    private final int maxRangeMetres;

    public DefaultLockQualityProvider(ShipStatePort shipState, int maxRangeMetres) {
        this.shipState = Objects.requireNonNull(shipState, "shipState");
        if (maxRangeMetres <= 0) {
            throw new IllegalArgumentException("maxRangeMetres must be positive");
        }
        this.maxRangeMetres = maxRangeMetres;
    }

    @Override
    public LockQualityView query(ShipHandle observer, TargetRef target, TickStamp tick) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(tick, "tick");
        ShipHandle targetHandle = new ShipHandle(target.ship(), ShipEpoch.INITIAL);
        ShipResult<ShipKinematics> observerView = shipState.kinematicsOf(observer);
        ShipResult<ShipKinematics> targetView = shipState.kinematicsOf(targetHandle);
        if (!observerView.isAvailable() || !targetView.isAvailable()) {
            return new LockQualityView(target, LockQuality.NONE, tick);
        }
        WorldPoint observerPosition = observerView.orElseThrow().frame().worldAnchor();
        WorldPoint targetPosition = targetView.orElseThrow().frame().worldAnchor();
        double distance = observerPosition.distanceTo(targetPosition);
        if (distance >= maxRangeMetres) {
            return new LockQualityView(target, LockQuality.NONE, tick);
        }
        int quality = (int) Math.round(1000.0 * (1.0 - distance / maxRangeMetres));
        return new LockQualityView(target, new LockQuality(Math.max(0, Math.min(1000, quality))), tick);
    }
}
```

`ShipHandle` normally needs the target's *live* epoch, not always `ShipEpoch.INITIAL` — before finalizing, read `dev.voidcraft.domain.ship.ShipDirectory` (`find modules/voidcraft-domain/src/main/java -iname ShipDirectory.java`) for how existing code (e.g. `ShieldImpactBroadcastHook`) looks up a live `ShipHandle` from a bare `ShipKey`, and use that lookup instead of fabricating an epoch — a wrong epoch means `kinematicsOf` legitimately refuses with `EPOCH_SUPERSEDED`-style behavior for every live target, which would make lock quality always zero. This is flagged explicitly rather than guessed at, since it directly affects correctness.

- [ ] **Step 4: Run to verify pass** — same command as Step 2, expect PASS.
- [ ] **Step 5: Commit** — `git add modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/lock modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/lock && git commit -m "Add the authoritative lock-quality provider contract and a range-based production implementation"`

---

## Task 5: ScriptedLockQualityProvider test double (`voidcraft-adapter-fake`)

**Files:**
- Create: `modules/voidcraft-adapter-fake/src/main/java/dev/voidcraft/adapter/fake/lock/ScriptedLockQualityProvider.java`
- Test: `modules/voidcraft-adapter-fake/src/test/java/dev/voidcraft/adapter/fake/lock/ScriptedLockQualityProviderTest.java`

**Interfaces:**
- Consumes: `LockQualityProvider` (Task 4).
- Produces: a provider whose `query` returns a value explicitly staged by the test via `stage(TargetRef, LockQuality)` / `stageForTick(TargetRef, TickStamp, LockQuality)`, defaulting to `LockQuality.FULL` when nothing is staged. Consumed by Task 17's integration tests (deterministic guidance-loss/degradation scenarios without needing a real range calculation).

- [ ] **Step 1: Write failing test**

```java
package dev.voidcraft.adapter.fake.lock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.*;
import dev.voidcraft.model.time.TickStamp;
import org.junit.jupiter.api.Test;

class ScriptedLockQualityProviderTest {
    @Test
    void returnsStagedQualityForTheStagedTickAndFullOtherwise() {
        ScriptedLockQualityProvider provider = new ScriptedLockQualityProvider();
        TargetRef target = new TargetRef(new ShipKey(2L));
        ShipHandle observer = new ShipHandle(new ShipKey(1L), ShipEpoch.INITIAL);
        provider.stageForTick(target, new TickStamp(5L), LockQuality.NONE);

        assertEquals(LockQuality.NONE, provider.query(observer, target, new TickStamp(5L)).quality());
        assertEquals(LockQuality.FULL, provider.query(observer, target, new TickStamp(6L)).quality());
    }
}
```

- [ ] **Step 2: Run to verify failure.**

- [ ] **Step 3: Implement**

```java
package dev.voidcraft.adapter.fake.lock;

import dev.voidcraft.domain.lock.LockQualityProvider;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.LockQualityView;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A deterministic, privileged lock-quality provider for tests: stage exact quality per
 * target/tick instead of computing one, so guidance-degradation/loss scenarios are reproducible
 * without depending on real kinematics or a distance formula.
 */
public final class ScriptedLockQualityProvider implements LockQualityProvider {

    private final Map<TargetRef, LockQuality> defaults = new LinkedHashMap<>();
    private final Map<StagedKey, LockQuality> staged = new LinkedHashMap<>();

    public void stage(TargetRef target, LockQuality quality) {
        defaults.put(Objects.requireNonNull(target, "target"), Objects.requireNonNull(quality, "quality"));
    }

    public void stageForTick(TargetRef target, TickStamp tick, LockQuality quality) {
        staged.put(new StagedKey(Objects.requireNonNull(target, "target"), Objects.requireNonNull(tick, "tick")),
                Objects.requireNonNull(quality, "quality"));
    }

    @Override
    public LockQualityView query(ShipHandle observer, TargetRef target, TickStamp tick) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(tick, "tick");
        LockQuality quality = staged.getOrDefault(new StagedKey(target, tick), defaults.getOrDefault(target, LockQuality.FULL));
        return new LockQualityView(target, quality, tick);
    }

    private record StagedKey(TargetRef target, TickStamp tick) {
    }
}
```

- [ ] **Step 4: Run to verify pass.**
- [ ] **Step 5: Commit** — `git commit -m "Add a scripted lock-quality test double for deterministic guidance tests"`

---

## Task 6: Launcher and magazine pure state/tuning/math (`voidcraft-model`)

**Files:**
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/launcher/LauncherState.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/launcher/LauncherTuning.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/launcher/LauncherFault.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/launcher/LauncherFaultCode.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/launcher/LauncherResult.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/launcher/LauncherPowerHeatMath.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/launcher/MagazineState.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/launcher/MagazineTuning.java`
- Test: `modules/voidcraft-model/src/test/java/dev/voidcraft/model/launcher/LauncherPowerHeatMathTest.java`
- Test: `modules/voidcraft-model/src/test/java/dev/voidcraft/model/launcher/MagazineStateTest.java`

**Interfaces:**
- Produces: `LauncherState(int heat, int cooldownRemainingTicks, ThermalAlarmLevel alarmLevel)`, `LauncherTuning(int chargeUpTicks, int cooldownTicks, int heatPerLaunch, int passiveCoolingPerTick, int warningHeat, int trippingHeat, int damagingHeat, int arcToleranceMilliDegrees, int launchPowerWatts)` with `torpedoTubeDefaults()`/`missileRackDefaults()`; `LauncherPowerHeatMath.chargeTick(before,tuning,delivered)->LauncherTickResult`, `.launch(before,tuning)->LauncherResult<LauncherState>`; `MagazineState(int roundsLoaded, int reloadTicksRemaining, MunitionKind loadedKind)`, `MagazineTuning(int capacity, int reloadTicksPerRound)` with `torpedoMagazineDefaults()`/`missileMagazineDefaults()`; `MagazineState.consumeOneRound()->MagazineResult` (returns next state or refuses `EMPTY`), `.tickReload(tuning)->MagazineState`. Consumed by Task 7 (component wiring) and Task 8 (`LauncherSystem`).

- [ ] **Step 1-2: Write and run failing tests** for: `LauncherPowerHeatMath.launch` refuses on cooldown/overheat exactly like `WeaponPowerHeatMath.fire` (mirror `WeaponPowerHeatMathTest`'s structure — locate it via `find modules/voidcraft-model/src/test -iname WeaponPowerHeatMathTest.java` and read it first so the new test follows identical assertion style); `MagazineState.consumeOneRound()` decrements `roundsLoaded` and refuses with a named fault at zero; `tickReload` only restores a round after `reloadTicksPerRound` ticks and never exceeds `capacity`.

- [ ] **Step 3: Implement**, mirroring `WeaponState`/`WeaponTuning`/`WeaponPowerHeatMath`/`WeaponResult`/`WeaponFault`/`WeaponFaultCode` (all read verbatim earlier this session — reuse their exact shape, field names, and null/range-check style) with these differences: `LauncherState` has no `capacitorCharge` (a launcher does not store shot energy across ticks the way a weapon capacitor does — it draws `launchPowerWatts` as one-tick transient demand exactly like `WeaponSystem.declareDemand` does, then `LauncherSystem.requestLaunch` additionally requires `MagazineState.roundsLoaded() > 0` before committing); `LauncherFaultCode` values: `LAUNCHER_UNKNOWN, INOPERATIVE, ON_COOLDOWN, OVERHEATED, OUT_OF_ARC, MAGAZINE_EMPTY, NO_TARGET_FOR_GUIDED_ROUND`. `MagazineTuning.torpedoMagazineDefaults()` = small capacity, long reload (e.g. capacity 4, reloadTicksPerRound 200); `missileMagazineDefaults()` = larger capacity, shorter reload (e.g. capacity 12, reloadTicksPerRound 60) — tune exact numbers to feel roughly consistent with `WeaponTuning.beamDefaults()/spinalDefaults()`'s cooldown scale (20/100 ticks) rather than treating these as load-bearing; a review pass may adjust them freely since nothing in the issue pins exact balance numbers.

- [ ] **Step 4: Run to verify pass.**
- [ ] **Step 5: Commit** — `git commit -m "Add launcher and magazine pure state, tuning, and power/heat/ammo math"`

---

## Task 7: Launcher and magazine component registration + codecs (`voidcraft-domain`)

**Files:**
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/launcher/LauncherExtension.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/launcher/MagazineExtension.java`
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/launcher/LauncherTypes.java`
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/launcher/LauncherExtensionCodec.java`
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/launcher/MagazineExtensionCodec.java`
- Test: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/launcher/LauncherExtensionCodecTest.java`
- Test: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/launcher/MagazineExtensionCodecTest.java`

**Interfaces:**
- Consumes: `LauncherState`/`MagazineState` (Task 6), `ComponentExtension`/`ComponentTypeId`/`CapabilityId` (verified), `ComponentTypeDescriptor.withRequiredExtension` (verified), `ComponentExtensionCodec` (verified).
- Produces: `LauncherTypes.LAUNCHER_MOUNT: ComponentTypeId` ("voidcraft","launcher/mount"), `LauncherTypes.MAGAZINE: ComponentTypeId` ("voidcraft","launcher/magazine"), `LauncherTypes.LAUNCHER_CAPABILITY: CapabilityId` ("voidcraft","launcher/mount"), `LauncherTypes.MAGAZINE_CAPABILITY: CapabilityId` ("voidcraft","launcher/magazine"), `LauncherTypes.launcherDescriptor()`, `.magazineDescriptor()`, `.catalog()`, `.registerInto(ComponentTypeCatalog)`. `LauncherExtension(ComponentTypeId typeId, MunitionKind chamberedKind, LauncherState state) implements ComponentExtension` with `SCHEMA_VERSION=1`, `withState(LauncherState)`. `MagazineExtension(ComponentTypeId typeId, ComponentKey feedsLauncher, MunitionKind loadedKind, MagazineState state) implements ComponentExtension` with `SCHEMA_VERSION=1`, `withState(MagazineState)` — `feedsLauncher` is the explicit reference from a magazine to the launcher it supplies, resolved by `LauncherSystem.requestLaunch` via `components.byCapability` + a match on this field (mirrors no existing precedent exactly, since weapons have no analogous "feeds" link — this is new wiring, call it out for review). Consumed by Task 8 (`LauncherSystem`), Task 14 (power attached loads), Task 15 (persistence — automatic once registered in the catalog, no extra code needed there).

- [ ] **Step 1-2: Write and run failing codec round-trip tests** mirroring `WeaponExtensionCodec`'s own test (locate via `find modules/voidcraft-domain/src/test -iname WeaponExtensionCodecTest.java`, read it, and write the launcher/magazine equivalents in the same style: encode then decode, assert equality; reject a wrong schema version; reject a payload of the wrong length).

- [ ] **Step 3: Implement** the extension records and both codecs as fixed-width big-endian `ByteBuffer` encodings, copying `WeaponExtensionCodec`'s exact structure (private `LENGTH` constant, `kindCode`/`kindFor`-style enum-to-int switch helpers for `MunitionKind`).

- [ ] **Step 4: Run to verify pass.**
- [ ] **Step 5: Commit** — `git commit -m "Register launcher and magazine component types with persistence codecs"`

---

## Task 8: LauncherSystem — two-phase launch (`voidcraft-domain`)

**Files:**
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/launcher/LauncherSystem.java`
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/launcher/LauncherCommandOrigin.java`
- Test: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/launcher/LauncherSystemTest.java`

**Interfaces:**
- Consumes: `ComponentRegistry`, `PowerAllocationSystem.reserveTransient`, `ProjectileRegistry.spawn` (Task 3), `LauncherExtension`/`MagazineExtension` (Task 7), `LauncherPowerHeatMath`/`MagazineState` (Task 6), `ShipStatePort.frameOf`, `ComponentPlacement.toWorld/forwardInWorld`.
- Produces: `LauncherCommandOrigin{SERVER,CLIENT}` (mirrors `WeaponCommandOrigin`). `LauncherSystem(ComponentRegistry, PowerAllocationSystem, ProjectileRegistry, ShipStatePort)` with `declareDemand(ShipHandle,TickStamp)` (P3, mirrors `WeaponSystem.declareDemand` exactly against `LauncherTypes.LAUNCHER_CAPABILITY`), `solve(ShipHandle,TickStamp)` (P6, advances `LauncherState` heat/cooldown via `LauncherPowerHeatMath.chargeTick`, mirrors `WeaponSystem.solve`), `requestLaunch(LauncherCommandOrigin origin, ShipHandle ship, ComponentKey launcher, Optional<TargetRef> target, ModelVector aimDirectionModel, long sequence, TickStamp tick)->LauncherResult<Void>` (validates origin/arc/cooldown/heat exactly like `WeaponSystem.requestFire`, additionally looks up the feeding `MagazineExtension` via `feedsLauncher`, refuses `MAGAZINE_EMPTY` if `roundsLoaded==0`, refuses `NO_TARGET_FOR_GUIDED_ROUND` if the chambered `MunitionKind`'s tuning is `GuidanceMode.LOCK_FOLLOWING` and `target` is empty, then commits both the launcher's heat/cooldown state *and* the magazine's `consumeOneRound()` synchronously via two `components.update` calls, and queues a `PendingLaunch` — mirrors `WeaponSystem.requestFire`'s "commit cost now, defer the physical effect" split exactly), `resolveLaunches(ShipHandle ship, TickStamp tick)->List<ProjectileRegistryResult<ProjectileState>>` (P7, drains this ship's `PendingLaunch` queue, converts each mount's `ComponentPlacement` to a world position/direction via the current `ShipFrame`, builds a fresh `ProjectileState` with `ProjectileTuning` selected from the chambered `MunitionKind`, and calls `projectiles.spawn(...)` — mirrors `WeaponSystem.resolveFire`'s "read the freshest frame, then act" shape but spawns into `ProjectileRegistry` instead of calling `DamageEngine.submit` directly). Consumed by Task 12 (`LauncherFireHandler`), Task 16 (bootstrap wiring).

- [ ] **Step 1-2: Write and run failing tests** mirroring `WeaponSystemTest`/`WeaponSystemFireTest` (`find modules/voidcraft-domain/src/test -iname "WeaponSystem*Test.java"`, read both, mirror their fake-collaborator setup style): a charged, unloaded-magazine launcher refuses `MAGAZINE_EMPTY` without touching launcher heat/cooldown; a charged, loaded launcher commits magazine+heat/cooldown synchronously in `requestLaunch` and only actually spawns a `ProjectileState` in `resolveLaunches`; a guided-munition magazine with no `target` argument refuses `NO_TARGET_FOR_GUIDED_ROUND`; `LauncherCommandOrigin.CLIENT` is refused before any state read (a `*ThreatTest`-style case, foreshadowing Task 17's dedicated threat test).

- [ ] **Step 3: Implement**, copying `WeaponSystem`'s field layout (`Map<ShipKey,List<PendingFire>> pendingFires` becomes `Map<ShipKey,List<PendingLaunch>> pendingLaunches`), its `operationalMounts`/`extensionOf`/`angleBetweenMilliDegrees` private helpers verbatim in spirit, and its javadoc explaining the P3/P7 split — adjusted for the magazine-lookup and world-space-projectile-spawn differences described above.

- [ ] **Step 4: Run to verify pass.**
- [ ] **Step 5: Commit** — `git commit -m "Implement authoritative launcher fire pipeline: charge, magazine consumption, and launch"`

---

## Task 9: ProjectileSystem — guidance, motion, collision, detonation (`voidcraft-domain`)

**Files:**
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/projectile/ProjectileSystem.java`
- Test: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/projectile/ProjectileSystemTest.java`

**Interfaces:**
- Consumes: `ProjectileRegistry` (Task 3), `ProjectileMotionMath` (Task 2), `LockQualityProvider` (Task 4), `ShipStatePort.kinematicsOf/frameOf`, `ShipLocatorPort.shipManagingChunkAt/shipsIntersecting`, `ShipBlockPort.sample`, `DamageEngine.submit/boundFrameVersion`.
- Produces: `ProjectileSystem(ProjectileRegistry, LockQualityProvider, ShipStatePort, ShipLocatorPort, ShipBlockPort, DamageEngine)` with `tick(DimensionKey dimension, TickStamp tick)->List<DamageResult<QueuedDamage>>` (P7, mirrors `WeaponSystem.resolveFire`'s position in the tick pipeline): for every `ProjectileState` in that dimension — (a) if `GuidanceMode.LOCK_FOLLOWING` and target present, query `LockQualityProvider`, `withQuality(...)`, and if not lost compute a guidance point from the target's live `ShipKinematics` (position + `linearVelocityMetresPerSecond` scaled by a small fixed lead-tick count, e.g. `distance/propulsion.maxSpeedMetresPerTick`) and call `ProjectileMotionMath.integrate(state, Optional.of(guidancePoint), 1)`; if lost, `integrate(state, Optional.empty(), 1)` (coasts on last heading); (b) check `ProjectileMotionMath.hasExceededRange` → mark `SPENT`, remove, publish a miss/self-destruct diagnostic (no damage submitted); (c) check collision: find any ship whose block volume the new position now falls inside via `ShipLocatorPort.shipManagingChunkAt(dimension, nextPosition)` then `ShipBlockPort.sample` at the mapped local cell — on a solid hit (or, for a `PROXIMITY` fuse, `ProjectileMotionMath.shouldDetonateProximity` against the target's live position) past `warhead.armDelayTicks`, build a `DamageRequest` (`DamageKind.BLAST`, `DamageIngress.EXTERNAL`, `blastRadiusCells=warhead.blastRadiusCells()`, `maxTravelCells=0`, `causeRef="projectile:"+state.key()`, `sequence=state.sequence()`) against the struck `ShipHandle`, call `damage.submit(DamageOrigin.SERVER, request)`, mark `SPENT`, remove from the registry; (d) otherwise `update` the moved state back into the registry. Also implements ship-lifecycle cleanup: a listener method `onShipRetired(ShipKey)` (wired the same way `PowerAllocationSystem`/`DamageEngine` implement `ShipLifecycleListener`) that removes every projectile `ownedByShip` that ship and clears the `target` (forces `UNGUIDED`-equivalent coast-and-expire behavior, not a crash) for every live projectile still targeting it. Consumed by Task 16 (bootstrap wiring).

- [ ] **Step 1-2: Write and run failing tests**: a static target — projectile flies straight, hits, damage submitted once; a moving target — projectile's velocity vector bends toward the lead-predicted point tick over tick (assert the angle to target position strictly decreases across several ticks versus not guiding at all); guidance loss (via `ScriptedLockQualityProvider.stageForTick` from Task 5, once wired into the test's fake `LockQualityProvider`) — after quality drops to `NONE`, the projectile's heading stops changing even though the target keeps moving; range exceeded — a projectile with a tiny `maxRangeMetres` self-destructs with no damage submitted; ship retirement — a projectile whose target ship is retired mid-flight does not throw and does not keep querying a dead ship's kinematics.

- [ ] **Step 3: Implement** per the design above. Use `DamageEngine.boundFrameVersion(ShipHandle)` exactly as `WeaponSystem.resolveFire` does (skip resolution this tick if empty — the struck ship's frame is not yet bound).

- [ ] **Step 4: Run to verify pass.**
- [ ] **Step 5: Commit** — `git commit -m "Implement projectile guidance, motion, collision, and warhead detonation"`

---

## Task 10: PointDefense model + registration (`voidcraft-model` + `voidcraft-domain`)

**Files:**
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/pointdefense/PointDefenseMode.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/pointdefense/PointDefenseState.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/pointdefense/PointDefenseTuning.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/pointdefense/PointDefenseEngagementMath.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/pointdefense/InterceptOutcome.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/pointdefense/PointDefenseExtension.java`
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/pointdefense/PointDefenseTypes.java`
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/pointdefense/PointDefenseExtensionCodec.java`
- Test: `modules/voidcraft-model/src/test/java/dev/voidcraft/model/pointdefense/PointDefenseEngagementMathTest.java`
- Test: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/pointdefense/PointDefenseExtensionCodecTest.java`

**Interfaces:**
- Produces: `PointDefenseMode{OFF,AUTO,MANUAL}`. `PointDefenseState(int heat, int cooldownRemainingTicks, ThermalAlarmLevel alarmLevel, PointDefenseMode mode)`. `PointDefenseTuning(int engagementRangeMetres, int arcToleranceMilliDegrees, int cooldownTicks, int heatPerEngagement, int passiveCoolingPerTick, int warningHeat, int trippingHeat, int damagingHeat, int engagementPowerWatts, int baseInterceptChancePermille)` with `defaults()`. `PointDefenseEngagementMath.selectTarget(List<ProjectileThreatView> candidates, WorldPoint mountPosition, ModelVector mountForwardWorld, PointDefenseTuning tuning)->Optional<ProjectileKey>` (nearest in-range, in-arc threat) — where `ProjectileThreatView(ProjectileKey key, WorldPoint position)` is a small new record in `dev.voidcraft.model.pointdefense` carrying only what PD needs, not a full `ProjectileState` (deliberately not leaking a full projectile record — a PD mount does not need the attacker's launcher/owner/tuning). `.resolveIntercept(PointDefenseTuning tuning, LockQuality quality, long seed)->InterceptOutcome{HIT,MISS}` — a deterministic function of `(tuning.baseInterceptChancePermille() * quality.partsPerThousand() / 1000)` compared against a seeded pseudo-random draw (seed derived from `(shipKey,tick,sequence)` at the call site so outcomes are reproducible in tests and replay-safe, not `Math.random()`). `PointDefenseExtension`/`PointDefenseTypes`/`PointDefenseExtensionCodec` mirror `WeaponExtension`/`WeaponTypes`/`WeaponExtensionCodec` exactly (`ComponentTypeId` "voidcraft","pointdefense/mount"; `CapabilityId` "voidcraft","pointdefense/mount"). Consumed by Task 11 (`PointDefenseSystem`), Task 14 (power attached loads).

- [ ] **Step 1-2: Write and run failing tests**: `selectTarget` picks the nearest of several in-range candidates and ignores out-of-range/out-of-arc ones; `resolveIntercept` is deterministic for a fixed seed (same inputs ⇒ same outcome, called twice) and its hit rate over many distinct seeds at `quality=FULL` roughly matches `baseInterceptChancePermille` (a statistical assertion with a generous tolerance, e.g. within 5 percentage points over 2000 draws) while `quality=NONE` never hits.

- [ ] **Step 3: Implement.**

- [ ] **Step 4: Run to verify pass.**
- [ ] **Step 5: Commit** — `git commit -m "Add point-defense engagement math and component registration"`

---

## Task 11: PointDefenseSystem (`voidcraft-domain`)

**Files:**
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/pointdefense/PointDefenseSystem.java`
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/pointdefense/PointDefenseCommandOrigin.java`
- Test: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/pointdefense/PointDefenseSystemTest.java`

**Interfaces:**
- Consumes: `ComponentRegistry`, `PowerAllocationSystem`, `ProjectileRegistry.nearWorldPoint/get/remove` (Task 3), `PointDefenseEngagementMath` (Task 10), `ShipStatePort.frameOf`.
- Produces: `PointDefenseSystem(ComponentRegistry, PowerAllocationSystem, ProjectileRegistry, ShipStatePort)` with `declareDemand(ShipHandle,TickStamp)` (P3, same shape as `WeaponSystem.declareDemand`/`LauncherSystem.declareDemand` against `PointDefenseTypes.CAPABILITY`, only for mounts whose `mode != OFF`), `solve(ShipHandle,TickStamp)` (P6, heat/cooldown advance), `engage(ShipHandle ship, TickStamp tick)->List<PointDefenseEngagementOutcome>` (P7-ish, runs **after** `ProjectileSystem.tick` this same tick so projectile positions are current: for every `AUTO`-mode operational mount, query `projectiles.nearWorldPoint(dimension, mountWorldPosition, tuning.engagementRangeMetres(), boundedMax)`, call `PointDefenseEngagementMath.selectTarget` then `.resolveIntercept`, on `HIT` remove the projectile from `ProjectileRegistry` and commit heat/cooldown via `components.update`, on `MISS` still commit heat/cooldown/power cost — mirrors "a miss still costs the shot" from `WeaponFireIntegrationTest`), plus `setMode(PointDefenseCommandOrigin, ShipHandle, ComponentKey, PointDefenseMode, TickStamp)->LauncherResult<Void>`-shaped setter for the command handler in Task 12. `PointDefenseEngagementOutcome(ComponentKey mount, Optional<ProjectileKey> engaged, InterceptOutcome outcome)` for the caller (bootstrap) to translate into a causal event in Task 16. Consumed by Task 16 (bootstrap wiring).

- [ ] **Step 1-2: Write and run failing tests**: acquire — a threat within range/arc is selected and engaged; saturate — with more in-range threats than one mount can handle per tick, exactly one is engaged per mount per tick (not all of them); power-starved — a mount with insufficient allocated power this tick does not engage (mirrors `WeaponSystemTest`'s insufficient-charge case); a destroyed/`OFF`-mode mount never engages.

- [ ] **Step 3: Implement.**

- [ ] **Step 4: Run to verify pass.**
- [ ] **Step 5: Commit** — `git commit -m "Implement authoritative point-defense acquisition, engagement, and interception"`

---

## Task 12: LauncherFireHandler + PointDefenseModeHandler (`voidcraft-domain.station`)

**Files:**
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/station/LauncherFireHandler.java`
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/station/PointDefenseModeHandler.java`
- Test: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/station/LauncherFireHandlerTest.java`
- Test: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/station/PointDefenseModeHandlerTest.java`

**Interfaces:**
- Consumes: `StationCommandHandler`, `CommandPayload`/`CommandTarget`/`StationCommandKind`/`StationCommandKinds`/`StationFault`/`AdmittedCommand` (verified shape via `WeaponFireHandler`), `LauncherSystem.requestLaunch` (Task 8), `PointDefenseSystem.setMode` (Task 11).
- Produces: two `StationCommandHandler` implementations mirroring `WeaponFireHandler` exactly. **Before implementing, read** `modules/voidcraft-model/src/main/java/dev/voidcraft/model/station/CommandPayload.java` and `StationCommandKinds.java` (`find modules/voidcraft-model/src/main/java -iname CommandPayload.java -o -iname StationCommandKinds.java`) to add a new `CommandPayload.LauncherFireRequestPayload(Optional<TargetRef> target, ModelVector aimDirectionModel)` variant and `CommandPayload.PointDefenseModeRequestPayload(PointDefenseMode mode)` variant, plus matching `StationCommandKinds.LAUNCHER_REQUEST_LAUNCH` / `POINT_DEFENSE_SET_MODE` constants, following whatever sealed-interface-variant or record-family shape `CommandPayload` already uses for `WeaponFireRequestPayload` (that exact mechanism was not read this session — verify it directly rather than guessing, since getting a sealed-interface variant addition wrong is a compile error, not a subtle bug, so the TDD loop will catch it immediately). Consumed by Task 16 (bootstrap `stationBus.register(...)`).

- [ ] **Step 1-2: Write and run failing tests** mirroring the existing `WeaponFireHandler`'s own test if one exists (`find modules/voidcraft-domain/src/test -iname WeaponFireHandlerTest.java`), else mirror `WeaponFireHandler`'s doc-comment-described stage-9/stage-10 contract directly: `accepts` matches only the new payload+target shape; `resolveTarget` refuses `TARGET_UNAVAILABLE` for an unknown component; `apply` translates a `LauncherFaultCode`/fault into a `StationFault` via a new `LauncherFaultTranslation` (mirror `WeaponFaultTranslation`, `find modules/voidcraft-domain/src/main/java -iname WeaponFaultTranslation.java`).

- [ ] **Step 3: Implement.**

- [ ] **Step 4: Run to verify pass.**
- [ ] **Step 5: Commit** — `git commit -m "Wire launcher fire and point-defense mode commands into the station pipeline"`

---

## Task 13: Extend PowerAllocationSystem for launcher and point-defense loads (`voidcraft-domain`)

**Files:**
- Modify: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/power/PowerAllocationSystem.java`
- Test: extend the existing `PowerAllocationSystemTest` (`find modules/voidcraft-domain/src/test -iname PowerAllocationSystemTest.java`)

**Interfaces:**
- Consumes: `LauncherTypes.LAUNCHER_CAPABILITY`/`MAGAZINE_CAPABILITY` (Task 7), `PointDefenseTypes.CAPABILITY` (Task 10).
- Produces: two additional hard-coded blocks in `attachedLoads` (after the existing weapon-mount block), one iterating `components.byCapability(ship, LauncherTypes.LAUNCHER_CAPABILITY)` and one iterating `components.byCapability(ship, PointDefenseTypes.CAPABILITY)`, each gated on non-zero same-tick transient demand exactly like the weapon-mount block (`extra.getOrDefault(node, 0) == 0 → continue`), with `PowerPriority.HIGH` default (matching weapons). `isLoad`/`defaultPriority` gain `record.typeId().equals(LauncherTypes.LAUNCHER_MOUNT)`/`.equals(PointDefenseTypes.MOUNT)` arms. This is the explicit "no refactor to a generic registration scheme" choice recorded in the Verified APIs section — do not generalize `attachedLoads` while making this change.

- [ ] **Step 1-2: Write and run a failing test**: a launcher/PD mount with non-zero transient demand this tick appears in `PowerAllocationView.attached()` after `solve`; one with zero demand does not (mirrors the existing weapon-mount test case in `PowerAllocationSystemTest`, read it first for the exact fixture shape).

- [ ] **Step 3: Implement** the two new blocks in `attachedLoads` and the two new `isLoad`/`defaultPriority` arms, copying the existing weapon-mount block's structure exactly (same null/zero-demand skip, same `PowerAttachedLoad` construction).

- [ ] **Step 4: Run to verify pass.**
- [ ] **Step 5: Commit** — `git commit -m "Make launcher and point-defense mounts visible to power allocation"`

---

## Task 14: Verify persistence round-trip for the three new component types (`voidcraft-adapter-fake`)

**Files:**
- Create: `modules/voidcraft-adapter-fake/src/test/java/dev/voidcraft/adapter/fake/launcher/LauncherPersistenceIntegrationTest.java`
- Create: `modules/voidcraft-adapter-fake/src/test/java/dev/voidcraft/adapter/fake/pointdefense/PointDefensePersistenceIntegrationTest.java`

**Interfaces:**
- Consumes: everything from Tasks 6, 7, 10 plus the existing persistence pipeline (`find modules/voidcraft-persistence/src/main/java -iname "ComponentCodec.java" -o -iname "*ComponentPersist*.java"` to confirm how `ComponentRecord`+extension bytes reach disk — this session verified the in-memory `ComponentExtensionCodec` contract but not the on-disk writer/reader, since Task 6/7's registration in the catalog is what makes persistence "automatic," and that claim needs a real round-trip test, not just an assumption).

**No new production code is expected for this task** — its point is to prove the "persistence is automatic once registered" claim from Task 7's plan text, not to write new persistence machinery. If the round-trip test fails, that is a signal the claim was wrong and the persistence module needs a registration hook this plan did not anticipate; stop and investigate rather than special-casing the new types.

- [ ] **Step 1-2: Write and run a failing (or, if the claim holds, immediately-passing — still write it first and confirm it actually exercises a fresh registry) test**: register a launcher+magazine and a point-defense mount with non-default state, drive whatever this repo's real save/load entry point is (mirror an existing persistence round-trip test — `find modules/voidcraft-adapter-fake/src/test -iname "*Persist*Test.java" -o -iname "*Reload*Test.java"` for the pattern), reload, and assert the restored `ComponentRecord`'s extension equals the original.

- [ ] **Step 3: If it fails**, read the persistence module's component-writer to find what's missing (likely: the new `ComponentTypeDescriptor`s need to be included wherever `WeaponTypes.registerInto(...)` is called during composition/bootstrap — check `VoidcraftBootstrap.startRuntime`'s `WeaponTypes.registerInto(componentTypes)` line and add `LauncherTypes.registerInto(componentTypes)` / `PointDefenseTypes.registerInto(componentTypes)` beside it if it's not already covered by Task 16's bootstrap-wiring task). Fix and re-run.

- [ ] **Step 4: Run to verify pass.**
- [ ] **Step 5: Commit** — `git commit -m "Verify launcher, magazine, and point-defense components persist across a reload"`

---

## Task 15: Presentation contracts and wire packets (`voidcraft-contract` + `voidcraft-adapter-fabric`)

**Files:**
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/projectile/ProjectileEffectHook.java`
- Create: `modules/voidcraft-adapter-fabric/src/main/java/dev/voidcraft/adapter/fabric/projectile/ProjectileSnapshotPacket.java`
- Create: `modules/voidcraft-adapter-fabric/src/main/java/dev/voidcraft/adapter/fabric/projectile/ProjectileEventPacket.java`
- Create: `modules/voidcraft-adapter-fabric/src/main/java/dev/voidcraft/adapter/fabric/projectile/ProjectileBroadcast.java`
- Test: `modules/voidcraft-adapter-fabric/src/test/java/dev/voidcraft/adapter/fabric/projectile/ProjectileSnapshotPacketTest.java`
- Test: `modules/voidcraft-adapter-fabric/src/test/java/dev/voidcraft/adapter/fabric/projectile/ProjectileEventPacketTest.java`

**Interfaces:**
- Consumes: `ProjectileState`/`ProjectileKey`/`ProjectilePhase` (Task 1), the shield-impact pipeline pattern (verified above).
- Produces: `ProjectileEffectHook` (domain interface, default no-op methods): `onLaunch(ProjectileLaunchEvent)`, `onImpact(ProjectileImpactEvent)`, `onMiss(ProjectileMissEvent)`, `onIntercept(ProjectileInterceptEvent)`, `onSnapshot(ProjectileSnapshotEvent)` — each event record carries **only**: the projectile's own key (an opaque per-observer-safe id, not attributable to an owner ship without further lookup — decide during implementation whether to even include it, following `ShieldImpactPacket`'s "what is deliberately absent" doc-comment convention), world position/velocity, `MunitionKind`-derived visual kind, and severity/outcome enums — **never** `target`, `lastQuality`, `sourceLauncher`, or `ownerShip`. `ProjectileSnapshotPacket` (periodic trajectory, `CHANNEL="voidcraft:projectile_snapshot"`, `Payload(long projectileVisualId, byte munitionKindOrdinal, double worldX, double worldY, double worldZ, float velocityX, float velocityY, float velocityZ)`) and `ProjectileEventPacket` (one-shot, `CHANNEL="voidcraft:projectile_event"`, `Payload(long projectileVisualId, byte eventKindOrdinal, double worldX, double worldY, double worldZ)`), both mirroring `ShieldImpactPacket`'s `write`/`read`/`ENCODED_BYTES` pattern exactly. `ProjectileBroadcast.broadcastSnapshot(...)`/`.broadcastEvent(...)` mirror `ShieldImpactBroadcast.broadcast(...)` exactly (same `INTEREST_RADIUS_METRES` style constant — reuse 192.0 or a launcher-appropriate value, same per-player distance-squared loop). Consumed by Task 16 (`ProjectileBroadcastHook` in bootstrap).

- [ ] **Step 1-2: Write and run failing tests**: packet round-trip (`write` then `read` reproduces the payload, `ENCODED_BYTES` matches the actual written length — mirror `ShieldImpactPacket`'s own test, `find modules/voidcraft-adapter-fabric/src/test -iname ShieldImpactPacketTest.java`); a reflection-based `*ThreatTest`-style assertion (mirroring `DamageThreatTest`'s "no cells/mutation/component field" check) that neither `Payload` record declares a field named `target`, `ownerShip`, `sourceLauncher`, `lastQuality`, or `shipKey`.

- [ ] **Step 3: Implement.**

- [ ] **Step 4: Run to verify pass.**
- [ ] **Step 5: Commit** — `git commit -m "Add projectile trajectory and causal-event wire packets"`

---

## Task 16: Bootstrap wiring — broadcast hook and tick-phase integration (`voidcraft-bootstrap`)

**Files:**
- Create: `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/projectile/ProjectileBroadcastHook.java`
- Modify: `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java`
- Test: extend or create a `VoidcraftBootstrap`-wiring test mirroring `WeaponBootstrapWiringTest` (`find modules/voidcraft-bootstrap/src/test -iname WeaponBootstrapWiringTest.java`)

**Interfaces:**
- Consumes: everything from Tasks 3, 4, 6-13, 15.
- Produces: `ProjectileBroadcastHook implements ProjectileEffectHook` (Task 15), constructed and registered the same way `ShieldImpactBroadcastHook` is in `startRuntime`. In `startRuntime`: `LauncherTypes.registerInto(componentTypes)`, `PointDefenseTypes.registerInto(componentTypes)` beside the existing `WeaponTypes.registerInto(componentTypes)` call; construct `ProjectileRegistry`, `DefaultLockQualityProvider`, `LauncherSystem`, `ProjectileSystem`, `PointDefenseSystem` beside the existing `WeaponSystem` construction; `stationBus.register(new LauncherFireHandler(...))` and `.register(new PointDefenseModeHandler(...))` beside the existing `stationBus.register(new WeaponFireHandler(registry, weapons))`. In `startTick`: add `active.launchers().declareDemand(ship, tick)` beside `active.weapons().declareDemand(...)`. In `endTick`: add, in this order, `active.launchers().solve(ship, tick)` and `active.pointDefense().solve(ship, tick)` beside `active.weapons().solve(...)`; then `active.launchers().resolveLaunches(ship, tick)` beside `active.weapons().resolveFire(...)`; then, **once per tick, not per-ship** (since `ProjectileSystem.tick` and engagement are dimension-scoped, not ship-scoped), `active.projectiles().tick(dimension, tick)` for every loaded dimension, then a second per-ship loop calling `active.pointDefense().engage(ship, tick)` (must run after the projectile tick so positions are current, matching the design in Task 9/11); finally `active.damageDriver().resolve()` / `.commit()` as today, unchanged, since both the launcher and point-defense paths funnel into the same `DamageEngine`.

- [ ] **Step 1-2: Write and run a failing wiring test**: mirrors `WeaponBootstrapWiringTest`'s assertion style — assert the composition root actually calls `declareDemand`/`solve`/`resolveLaunches`/`tick`/`engage` in the phases described above (likely via a test double substituted for the real systems, matching however `WeaponBootstrapWiringTest` verifies `WeaponSystem` calls today — read it first).

- [ ] **Step 3: Implement** the wiring exactly as described, reading `VoidcraftBootstrap.java`'s current `startRuntime`/`startTick`/`endTick` methods in full first (this session only grepped line numbers, not full method bodies — read them before editing) so the new calls land in the correct relative order without disturbing existing ones.

- [ ] **Step 4: Run to verify pass.**
- [ ] **Step 5: Commit** — `git commit -m "Wire launchers, projectiles, and point defense into the authoritative tick pipeline"`

---

## Task 17: Full-stack integration tests, threat tests, and density benchmarks (`voidcraft-adapter-fake`)

**Files:**
- Create: `modules/voidcraft-adapter-fake/src/test/java/dev/voidcraft/adapter/fake/launcher/LauncherFireIntegrationTest.java`
- Create: `modules/voidcraft-adapter-fake/src/test/java/dev/voidcraft/adapter/fake/projectile/GuidedProjectileIntegrationTest.java`
- Create: `modules/voidcraft-adapter-fake/src/test/java/dev/voidcraft/adapter/fake/pointdefense/PointDefenseIntegrationTest.java`
- Create: `modules/voidcraft-adapter-fake/src/test/java/dev/voidcraft/adapter/fake/projectile/ProjectileLifecycleEdgeCaseTest.java`
- Create: `modules/voidcraft-adapter-fake/src/test/java/dev/voidcraft/adapter/fake/launcher/LauncherThreatTest.java`
- Create: `modules/voidcraft-adapter-fake/src/test/java/dev/voidcraft/adapter/fake/projectile/ProjectileThreatTest.java`
- Create: `modules/voidcraft-adapter-fake/src/test/java/dev/voidcraft/adapter/fake/projectile/ProjectileDensityBenchmarkTest.java`
- Create: `modules/voidcraft-adapter-fake/src/test/java/dev/voidcraft/adapter/fake/pointdefense/PointDefenseDensityBenchmarkTest.java`

**Interfaces:**
- Consumes: everything from Tasks 1-16, plus the exact `WeaponFireIntegrationTest.Fixture` construction pattern verified in this session (registry/topology/allocation/shields/shieldPower/damage-engine wiring, `world.suspend`/`world.reload`, the tick-loop shape).

This is where the issue's "Required tests or experiments" section is directly satisfied:

- [ ] **`LauncherFireIntegrationTest`**: launch/ammunition transaction through the real pipeline (magazine round count decrements, launcher heat/cooldown advance, a `ProjectileState` appears in a real `ProjectileRegistry`); duplicate/replay of the same command sequence is refused without double-consuming ammo (mirror `WeaponSystemFireTest`'s cooldown-refusal-without-double-spend pattern); a failure mid-validation (e.g. out-of-arc) rolls back nothing (magazine untouched).

- [ ] **`GuidedProjectileIntegrationTest`**: static target — launch, tick until impact, assert the real `DamageEngine`/Ship API cell mutated (mirror `WeaponFireIntegrationTest.chargedBeamHittingThePlateDamagesTheHullThroughTheRealPipeline`); moving target — target ship's kinematics change between ticks, projectile still connects; rotating target — target ship's `ShipFrame` rotation changes between ticks, projectile still connects; guidance-quality degradation/loss via `ScriptedLockQualityProvider`; miss — target moves out of range/turns away, projectile self-destructs via `hasExceededRange`; collision without a target (`UNGUIDED`/`CONTACT` fuse) against an obstacle in the flight path.

- [ ] **`PointDefenseIntegrationTest`**: acquire/engage/intercept — a live `ProjectileState` spawned near a `PointDefenseSystem`-equipped ship in `AUTO` mode is intercepted and removed from the real `ProjectileRegistry`; saturate — multiple simultaneous incoming projectiles, only as many as the mount's per-tick capacity are engaged; power-starve — insufficient allocated power this tick, no engagement, no resource spent (mirrors `WeaponFireIntegrationTest.firingWithNothingInPathConsumesResourcesButDamagesNothing`'s "a miss still costs" contrast, but here confirms the *opposite* — a power-starved mount must not spend anything since it never validated in the first place).

- [ ] **`ProjectileLifecycleEdgeCaseTest`**: unloaded target — target ship transitions to a lifecycle state where `kinematicsOf` refuses; the projectile survives but degrades to `UNGUIDED`-equivalent behavior without throwing (per Task 9's `onShipRetired`); unloaded projectile-owning ship — retiring the *launching* ship does not retroactively destroy already-launched projectiles (they are independent objects once spawned); dimension change — a ship (and its projectiles' targets) changing dimension is handled without a stale cross-dimension collision check; disconnect/reconnect and late join — a presentation-only concern, assert `ProjectileBroadcastHook`/`ProjectileBroadcast` do not throw and do not need per-player state (already true by construction, since presentation reads only committed state each broadcast — write a small test confirming no exception on a "player with no prior packets" scenario if the existing `ShieldImpactBroadcast`-style test suite has a precedent for this, otherwise a short affirmative test is enough); stale/replayed launch commands — resubmitting an already-processed launch command sequence is refused by the same station-pipeline replay defense weapons already get (confirm via `LauncherFireIntegrationTest`'s duplicate/replay case above rather than re-deriving replay logic here).

- [ ] **`LauncherThreatTest`/`ProjectileThreatTest`**: mirror `DamageThreatTest`'s two patterns — (a) `LauncherCommandOrigin.CLIENT`/an equivalent client-origin projectile command is refused before any state read; (b) reflection-based assertion that no client-visible payload type (`ProjectileSnapshotPacket.Payload`, `ProjectileEventPacket.Payload`) declares a forbidden field name, extending Task 15's inline check into a dedicated adversarial test class here for symmetry with `DamageThreatTest`'s placement.

- [ ] **`ProjectileDensityBenchmarkTest`/`PointDefenseDensityBenchmarkTest`**: mirror `DamagePipelineBenchmarkTest`'s structure (`find modules/voidcraft-domain/src/test -iname DamagePipelineBenchmarkTest.java`, read it for the timing/assertion convention used) — spawn a bounded-but-substantial number of simultaneous projectiles/PD mounts (document the exact count and the measured budget assertion; **do not silently cap coverage** — if a real density target is not specified anywhere in the issue, pick a concrete number in the test's own comment and state the reasoning, e.g. "256 simultaneous projectiles across 8 ships, matching a plausible large-fleet engagement", so a reviewer can see the number was chosen, not omitted).

- [ ] **Step: Run the full new test set**: `./gradlew :voidcraft-adapter-fake:test`, confirm all green.
- [ ] **Step: Commit** — `git commit -m "Add full-stack integration, threat, lifecycle-edge-case, and density tests for guided weapons and point defense"`

---

## Task 18: Verification harness extension, ADR-0036, and VISION.md (docs + `verification/`)

**Files:**
- Create: `verification/issue-26-guided-weapons-point-defense/README.md`
- Create: `verification/issue-26-guided-weapons-point-defense/scripts/` (smoke scripts, following the shape of `verification/issue-{5,7,8,11}-*/scripts/`)
- Create: `docs/decisions/0036-guided-weapons-lock-contract-and-point-defense.md`
- Modify: `VISION.md` (only if this merged work changes a milestone, blocker, decision, or project status — check its current content first before assuming a change is warranted)

**Interfaces:**
- Consumes: the entire feature; the existing fixture-rig/headless-server verification convention (`docs/dev-commands.md`, `verification/issue-{5,7,8,11}-*/README.md` as templates — read at least one in full before writing this one).

- [ ] **Step 1: Read one existing verification README in full** (`find verification -maxdepth 1 -type d`, pick the most structurally similar prior issue, e.g. issue-11 or issue-8, and read its `README.md` and one `scripts/*.sh` end to end) to match its exact structure: what a smoke script does, how evidence is captured under `evidence/<label>/`, and how `checkXEvidence` Gradle task wiring works.

- [ ] **Step 2: Extend the `/voidcraftdev` fixture rig** with launcher/magazine/point-defense fixture components (read `docs/dev-commands.md` and the fixture-install command implementation first, `find . -iname "*FixtureInstall*.java" -not -path "*/.worktrees/*"`) so a live dedicated server can spawn a ship carrying these new components for manual/scripted verification, mirroring how the existing 12-component rig covers reactor/conduits/thrusters/shield emitters/stations.

- [ ] **Step 3: Write `verification/issue-26-guided-weapons-point-defense/README.md` and its smoke script(s)**, including: a launch/impact scenario, a point-defense intercept scenario, and — per the issue's required-test bullet — a two-client scenario asserting a second client's captured network traffic contains no forbidden field (reuse whatever capture/inspection mechanism the issue-25 or issue-8 harnesses established, if any exist; if none does yet, a plain assertion against `ProjectileSnapshotPacket.Payload`/`ProjectileEventPacket.Payload`'s declared fields — already covered by Task 17's `ProjectileThreatTest` — may be the honest, undated scope for *this* verification tier, with a note in the README saying so rather than fabricating a capture mechanism that doesn't exist elsewhere in the repo).

- [ ] **Step 4: Wire the new evidence into the `checkXEvidence`-style Gradle task** (find the existing task definition, `grep -rn "checkXEvidence\|checkIssue.*Evidence" --include=*.gradle*`) so `./gradlew build` replays this issue's evidence like every other verified issue.

- [ ] **Step 5: Write `docs/decisions/0036-guided-weapons-lock-contract-and-point-defense.md`**, an ADR in this repo's existing ADR format (read ADR-0027 or ADR-0028 in full first for the exact section headings this repo uses), recording as **Decisions**: (a) projectiles are domain-simulated world-space objects, not vanilla Fabric `Entity`s, with presentation via periodic snapshot + one-shot event packets rather than entity tracking — and why (server-authority clarity, avoiding a fight with vanilla entity physics/tracking, consistency with the domain module's "no Minecraft types" rule); (b) the lock/guidance contract shape (`LockQualityProvider` port, `DefaultLockQualityProvider` production heuristic, `ScriptedLockQualityProvider` test double) and that it is deliberately not real sensors, reserving that for Issue #34; (c) point defense resolves interception directly against the incoming projectile rather than modeling its own interceptor projectile, and why (bounded scope, matches the issue's own non-goal against "every warhead"/"perfect homing" complexity); (d) `PowerAllocationSystem.attachedLoads` gained two more hard-coded blocks rather than a generic load-registration refactor, and that the refactor remains an open opportunity for a future issue; (e) the "persist" scope decision from this plan's Global Constraints section (components disk-durable, in-flight projectiles are not).

- [ ] **Step 6: Update `VISION.md`** only if reading its current content shows this feature changes a stated milestone, blocker, or project status; otherwise explicitly note in the PR description that no `VISION.md` change was needed and why (e.g. "guided weapons were already the next planned milestone; this PR fulfills rather than changes it").

- [ ] **Step 7: Commit** — `git commit -m "Add ADR-0036, extend the fixture rig and verification harness for guided weapons and point defense"`

---

## Coverage Map (issue acceptance criteria → task)

| Acceptance criterion | Covered by |
|---|---|
| Launchers/magazines/projectiles/point defense persist and obey placement/health/power/heat/cooldown/ammunition | Tasks 6, 7, 10, 13, 14 |
| Server validates and atomically consumes launch resources once | Task 8 (commit-then-queue split), Task 17 (`LauncherFireIntegrationTest` duplicate/replay) |
| Projectile guidance responds to explicit quality/loss updates and supports future EWAR without API replacement | Tasks 4, 5, 9 (port-based design) |
| Collision/fuse/warhead enters #24 and point-defense interception is server-resolved with causal outcome | Tasks 9, 11, 15, 16 |
| Miss, target loss, unload, cross-interest, disconnect, and stale/replayed commands clean up safely | Tasks 9, 17 (`ProjectileLifecycleEdgeCaseTest`) |
| Clients receive only relevant trajectory/effect data and not hidden target internals | Tasks 15, 17 (`*ThreatTest`); verified at the unit/reflection tier rather than a live two-client capture harness — Task 18 found no such harness exists anywhere in this repo (not even for issue #25) and scoped this criterion down accordingly, documenting the decision in the verification README rather than fabricating a capture mechanism |
| Projectile-density tick/network budgets and spatial-index behavior pass | Tasks 3, 17 (density benchmarks) |
| Architecture/technology documents updated if a contract or decision changed | Task 18 (ADR-0036, VISION.md check) |
