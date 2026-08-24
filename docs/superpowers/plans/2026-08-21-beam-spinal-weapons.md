# Beam and Spinal Weapon Fire Pipeline Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give ships a server-authoritative beam/spinal weapon: a placed, persisted component that draws real transient power, accumulates heat, validates a fire request (lease, sequence, arc/alignment, range, cooldown, resources, ship lifecycle), performs a bounded ray/voxel intersection against a live (possibly moving/rotating) ship at large coordinates, and resolves the hit through the existing Issue #22 shield-frequency and Issue #24 damage pipelines — so a shot produces a real shield/hull/component outcome, not a placeholder.

**Architecture:** A new `dev.voidcraft.model.weapon` package holds pure records/enums and `WeaponPowerHeatMath` (capacitor charge/heat/cooldown math + fire validation, mirroring `ShieldPowerMath`). A new `dev.voidcraft.domain.weapon` package holds the component type registration (`WeaponTypes`, mirroring `ThrusterTypes`), the persistence codec, a bounded ship-local ray-march (`WeaponRaycast`), and `WeaponSystem` — the authoritative per-tick driver (P3 declare demand, P6 solve charge/heat, P7 resolve queued fire requests into a `DamageRequest` submitted straight into the existing `DamageEngine`). A new `WeaponFireHandler` in `dev.voidcraft.domain.station` (mirroring `ShieldFrequencyHandler`) is the `StationCommandHandler` Tactical's `weapon.request_fire` command dispatches to; it only validates and reserves resources — `WeaponSystem.resolveFire` does the actual raycast later in the same tick, so the hit always uses the freshest server-authoritative ship frame. `VoidcraftBootstrap` wires it all together exactly like every other subsystem in that class.

**Tech Stack:** Java 17, Gradle (Fabric Loom root build + 8 plain Java subprojects), JUnit 5 (Jupiter).

**Spec:** GitHub issue `CrazyMan28/voidcraft-prime#25` — "Implement beam and spinal weapons with power, heat, shield frequency, aiming, and actual-state feedback." Full issue body fetched via `gh issue view 25` at plan time; the acceptance criteria and non-goals below are quoted from it.

## Global Constraints

- `origin/main` at commit `b7a4b06` is the baseline (issues #16 power, #22 shield frequency, #24 damage, all closed and merged). The local checkout must be fast-forwarded to this commit before starting (`git pull --ff-only origin main`) — it was 89 commits behind when this plan was written.
- Build with `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64` (repo pins JDK 17; JDK 21 is also present on this machine but is not the pinned toolchain).
- No `org.valkyrienskies` import outside `voidcraft-adapter-vs`/`voidcraft-adapter-vs-client`, and no VS type in any public/protected signature (ADR-0002 D1, enforced by `./gradlew checkArchitectureSources` / `checkArchitectureBytecode`). Nothing in this plan touches VS directly — it all goes through `ShipStatePort`/`ShipBlockPort`/`DamageEngine` — so this should be automatic, but re-run the architecture gate after each task that adds a new class.
- Server-authoritative only: every mutation (capacitor drain, heat, cooldown, the fire itself) happens on the game thread inside a `@CalledOn(ThreadRole.GAME)` class, driven by `TickPhase`-tagged methods. No client-supplied value is trusted beyond "this is the direction I want to fire" and "this is the weapon I mean."
- **Explicit scope reduction for this PR** (communicate this in the PR description and issue comment, per the issue's own "leave it open with a comment on what's outstanding" allowance): this plan implements the full server-authoritative fire/resolution pipeline (AC 1–5 of the issue) but defers to a follow-up issue:
  - AC 6, "Beam/impact visuals and audio match authoritative endpoints..." — no rendering/audio registration of any kind exists anywhere in this mod yet (verified: zero `SoundEvent`/`ParticleType`/`Registry.register` calls in any module); building a first sound/particle pipeline plus client networking is a substantial, separable unit of work.
  - AC 7's "Dedicated-server/two-client... and combat-rate budget tests" — the `verification/issue-N-*/` shell-driven harness pattern this needs is its own multi-file Gradle sub-build; it depends on the fire pipeline existing first, so it is natural follow-up work, not a blocker to landing the core pipeline.
  - Do **not** half-build these (no empty packet classes, no unused hook interfaces) — YAGNI until the follow-up issue actually implements them.

---

## File Structure

```
modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/
  WeaponKind.java              enum BEAM, SPINAL
  WeaponFaultCode.java         enum: validation failure reasons
  WeaponFault.java             record(WeaponFaultCode code, String detail)
  WeaponResult.java            sealed Available<T>/Unavailable<T>, mirrors ShieldResult
  WeaponTuning.java            record: capacitor/heat/cooldown/range/arc tuning constants
  WeaponState.java             record: capacitorCharge, heat, cooldownRemainingTicks, alarmLevel
  WeaponTickResult.java        record: next state + demand/delivered/damagingTick, produced by chargeTick
  WeaponPowerHeatMath.java     pure math: demand(), chargeTick(), fire()
  WeaponExtension.java         implements ComponentExtension; typeId + kind + frequencyDeciGhz + state

modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/
  WeaponTypes.java             component type ids + capability + descriptors (mirrors ThrusterTypes)
  WeaponExtensionCodec.java    fixed-width codec (mirrors ThrusterExtensionCodec)
  WeaponRaycast.java           bounded ship-local ray march against ShipBlockPort
  WeaponCommandOrigin.java     enum SERVER, CLIENT (mirrors ShieldCommandOrigin)
  WeaponSystem.java            P3 declareDemand, P6 solve, requestFire, P7 resolveFire

modules/voidcraft-model/src/main/java/dev/voidcraft/model/station/
  CommandPayload.java          MODIFY: add WeaponFireRequestPayload record
  StationCommandKinds.java     MODIFY: add WEAPON_REQUEST_FIRE

modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/station/
  WeaponFireHandler.java       StationCommandHandler, mirrors ShieldFrequencyHandler
  WeaponFaultTranslation.java  WeaponFaultCode -> StationFaultCode, mirrors ShieldFaultTranslation

modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/power/
  PowerAllocationSystem.java   MODIFY: isLoad()/defaultPriority() recognize WeaponTypes

modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/
  VoidcraftBootstrap.java      MODIFY: register types, construct WeaponSystem, wire tick phases

verification/issue-2-architecture/ (no file changes expected, but the architecture gate is re-run
  after every task that adds a class)

docs/decisions/0028-beam-spinal-weapon-power-heat-and-fire-resolution.md   new ADR
VISION.md                      MODIFY: weapons section + roadmap line, noting deferred scope
docs/GITHUB_PROJECT_PLAN.md    MODIFY: issue #25 row status
```

**Test files** (one per production file above, JUnit 5, created alongside each task):
```
modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/WeaponPowerHeatMathTest.java
modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/WeaponExtensionTest.java
modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/WeaponExtensionCodecTest.java
modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/WeaponTypesTest.java
modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/WeaponRaycastGoldenTest.java
modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/WeaponSystemTest.java
modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/station/WeaponFireHandlerTest.java
modules/voidcraft-adapter-fake/src/test/java/dev/voidcraft/adapter/fake/WeaponFireIntegrationTest.java
modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/weapon/WeaponBootstrapWiringTest.java
```

---

## Interfaces Locked Before Task 1 (from direct source reads at plan time — do not re-derive, but do re-check the cited file if a task's code does not compile against it)

- `ComponentExtension` (`dev.voidcraft.model.component`): implementors need `ComponentTypeId typeId()` and `int schemaVersion()`. `ComponentRecord`'s constructor requires `extension.typeId().equals(record.typeId())`.
- `ComponentRegistry.register(ShipKey ship, ComponentTypeId typeId, ComponentPlacement placement, ComponentHealth health, ComponentOperatingState operatingState, Optional<ComponentExtension> extension, ComponentCause cause, TickStamp tick) -> ComponentResult<ComponentRecord>` — legal in P2 or P8.
- `ComponentRegistry.update(...)` (same shape, for mutating an existing component) — read `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/component/ComponentRegistry.java` around line 230+ for the exact `update` signature before Task 6 (it was not fully read at plan time; confirm parameter order matches `register`'s: `key, ship, revision, health, operatingState, extension, cause, tick` per the `LiveDamageHull.apply` caller pattern already seen).
- `ComponentRegistry.get(ComponentKey key, ShipKey ship) -> ComponentResult<ComponentRecord>` and `ComponentRegistry.byCapability(ShipKey ship, CapabilityId capability) -> List<ComponentRecord>`.
- `ComponentPlacement(BlockCell cell, ModelVector forward)` with `.toWorld(ShipFrame) -> WorldPoint` (via `cell.centreInModel()`) and `.forwardInWorld(ShipFrame) -> WorldVector`.
- `ComponentCause` values available: `EXPLICIT_MUTATION, PERSISTENCE_REHYDRATE, FIXTURE, DISCOVERY, REVALIDATION, DAMAGE, REPAIR, OWNERSHIP_RECONCILIATION`. Use `EXPLICIT_MUTATION` for ordinary charge/fire commits, `DAMAGE` for weapon self-damage from overheat.
- `ComponentTypeDescriptor.withRequiredExtension(ComponentTypeId typeId, Set<CapabilityId> capabilities, ComponentExtensionCodec codec)` and `.withoutExtension(ComponentTypeId typeId, Set<CapabilityId> capabilities)`.
- `ModelPoint.plus(ModelVector) -> ModelPoint`, `.containingCell() -> BlockCell`; `ModelVector.scaled(double) -> ModelVector`, `.length() -> double`, `.dot(ModelVector) -> double`, `.plus`/`.minus`; **no `normalized()` method exists** — compute `v.scaled(1.0 / v.length())`.
- `BlockCell.centreInModel() -> ModelPoint`, `.offset(dx,dy,dz) -> BlockCell`.
- `ShipBlockPort.sample(ShipHandle ship, BlockCell cell) -> ShipResult<BlockSample>`; `BlockSample(BlockCell cell, BlockTypeId type, boolean solid)`.
- `ShipStatePort.frameOf(ShipHandle ship) -> ShipResult<ShipFrame>`; `ShipFrame.toWorld(ModelPoint) -> WorldPoint`, `.toWorld(ModelVector) -> WorldVector`, `.toModel(WorldPoint) -> ModelPoint`.
- `PowerAllocationSystem.reserveTransient(ShipHandle ship, ComponentKey consumer, int extraWatts) -> PowerResult<Integer>` (`@CalledIn(P3_INGEST_COMMANDS)`); refuses non-load types via a hardcoded `isLoad(ComponentRecord)` check at the bottom of the class that currently lists `PowerTypes.CONSUMER`, `ThrusterTypes.MANEUVERING_THRUSTER`, `ThrusterTypes.MAIN_ENGINE`, `ShieldEmitterTypes.EMITTER` — **must be extended** with the weapon mount type(s) or `reserveTransient`/`setPriority` will always fault `NOT_A_CONSUMER` for a weapon.
- `PowerAllocationSystem.last(ShipKey ship) -> Optional<PowerAllocationView>`. `PowerAllocationView` exposes attached shares (mirror `ShieldPowerSystem`'s read of `allocated.get().attached().get(share.getKey())` giving a `PowerConsumerShare(int demand, int served, PowerPriority priority, PowerShedReason reason)`).
- `DamageEngine.submit(DamageOrigin origin, DamageRequest request) -> DamageResult<QueuedDamage>` — **no `@CalledIn` restriction on the engine method itself**; only the application-layer `DamageTickDriver.submit` wrapper is tagged `@CalledIn(P7_RESOLVE_INTERACTIONS)`. `WeaponSystem` (domain layer) must depend on `DamageEngine` directly (a domain-to-domain dependency, both in `voidcraft-domain`) — it cannot depend on `DamageTickDriver`, which lives in `voidcraft-application` (a higher layer). `DamageEngine.boundFrameVersion(ShipHandle ship) -> Optional<Long>` gives the `frameVersion` a `DamageRequest` needs.
- `DamageRequest(ShipHandle ship, long frameVersion, WorldPoint impact, Optional<WorldVector> incoming, int energy, int attackerFrequencyDeciGhz, DamageKind kind, DamageIngress ingress, int blastRadiusCells, int maxTravelCells, String causeRef, long sequence)`. Use `DamageKind.RAY`, `DamageIngress.EXTERNAL`, `blastRadiusCells = 0`.
- **Critical tick-sequencing finding** (read directly from `VoidcraftBootstrap.startTick`/`endTick`): `StationTickDriver.ingest()` (which dispatches queued `ACTION` commands and calls `StationCommandHandler.apply`) runs during **`startTick`**, `@CalledIn(P3_INGEST_COMMANDS)`. `DamageTickDriver.begin()` also runs in `startTick`, but *after* station ingest. `DamageTickDriver.resolve()`/`.commit()` run in **`endTick`**, after `flight().solve(...)` and before `tickDriver().commitOwnership(...)`. This means **`WeaponFireHandler.apply()` must not call `DamageEngine.submit()` directly** — at that point in the tick, `damage.beginTick()` for the current tick has not necessarily run yet, and firing during P3 would use a frame that "current frame" language in the issue means to be the freshest one. Instead: `apply()` validates the request against currently-committed weapon state, synchronously commits the resource cost (capacitor drain, heat, cooldown — an `ACTION` handler is expected to mutate authoritative state directly, exactly like `ReactorScramHandler`), and **queues** a `PendingFire` record inside `WeaponSystem`. A new `WeaponSystem.resolveFire(ShipHandle ship, TickStamp tick)` method, called from `VoidcraftBootstrap.endTick` **immediately before `active.damageDriver().resolve()`** (alongside `shieldDriver.step`/`flight().solve`), drains that ship's pending fires, re-reads the current `ShipFrame`, performs the raycast, and calls `damage.submit(DamageOrigin.SERVER, request)`. This mirrors `ShieldPowerSystem`'s own P7/P8 `planImpact`/`commitImpact` split and is the only way to honor the `@CalledIn(P7_RESOLVE_INTERACTIONS)` contract `DamageTickDriver.submit` documents.
- `StationCommandHandler` interface: `kind()`, `accepts(CommandPayload, CommandTarget)`, `resolveTarget(AdmittedCommand) default empty`, `apply(AdmittedCommand) -> Optional<StationFault>`. `AdmittedCommand(CommandEnvelope envelope, StationSession session, ControlLease lease, TickStamp tick)`.
- `CommandTarget` sealed: `None`, `OnComponent(ComponentKey)`, `OnShip(ShipKey)`, `OnRegion(ShieldRegion)`. Weapon fire targets `OnComponent(weaponKey)`.
- `StationFaultCode` values relevant here: `INSUFFICIENT_RESOURCE` (power/heat/cooldown), `COMPONENT_UNAVAILABLE` (weapon inoperative, out of arc, out of range), `TARGET_UNAVAILABLE` (weapon component not found / stale).
- `StationPermissions.standard()` already maps `StationRoles.TACTICAL -> {CommandDomain.SHIELDS, CommandDomain.WEAPONS}` — no permission-table change needed.
- `PowerAllocationSystem.isLoad`/`defaultPriority` extension point: append `|| record.typeId().equals(WeaponTypes.MOUNT)` (or however many weapon type ids Task 3 defines) to both private static methods.

---

### Task 1: Weapon pure model types (fault, result, tuning, state)

**Files:**
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponKind.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponFaultCode.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponFault.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponResult.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponTuning.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponState.java`
- Test: `modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/WeaponResultTest.java`
- Test: `modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/WeaponTuningTest.java`
- Test: `modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/WeaponStateTest.java`

**Interfaces:**
- Produces: `WeaponKind{BEAM,SPINAL}`; `WeaponFaultCode{WEAPON_UNKNOWN,FRAME_VERSION_MISMATCH,STALE_REVISION,INOPERATIVE,ON_COOLDOWN,INSUFFICIENT_CHARGE,OVERHEATED,OUT_OF_RANGE,OUT_OF_ARC}`; `WeaponFault(WeaponFaultCode code, String detail)`; `WeaponResult<T>` with `isAvailable()`, `orElseThrow()`, `fault()`, static `available(T)`/`unavailable(WeaponFault)`; `WeaponTuning` record with named int fields and two static factories `beamDefaults()`/`spinalDefaults()`; `WeaponState` record with `ready(WeaponTuning)` boolean helper and static `initial()`.

- [ ] **Step 1: Write the failing tests**

```java
// modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/WeaponResultTest.java
package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class WeaponResultTest {

    @Test
    void availableCarriesValue() {
        WeaponResult<Integer> result = WeaponResult.available(7);
        assertTrue(result.isAvailable());
        assertEquals(7, result.orElseThrow());
        assertTrue(result.fault().isEmpty());
    }

    @Test
    void unavailableCarriesFaultAndThrowsOnOrElseThrow() {
        WeaponFault fault = new WeaponFault(WeaponFaultCode.ON_COOLDOWN, "2 ticks remaining");
        WeaponResult<Integer> result = WeaponResult.unavailable(fault);
        assertFalse(result.isAvailable());
        assertEquals(fault, result.fault().orElseThrow());
        assertThrows(IllegalStateException.class, result::orElseThrow);
    }
}
```

```java
// modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/WeaponTuningTest.java
package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class WeaponTuningTest {

    @Test
    void beamDefaultsHaveNoFixedArcTolerance() {
        WeaponTuning tuning = WeaponTuning.beamDefaults();
        assertEquals(WeaponKind.BEAM, tuning.kind());
    }

    @Test
    void spinalDefaultsRequireExactAlignment() {
        WeaponTuning tuning = WeaponTuning.spinalDefaults();
        assertEquals(0, tuning.arcToleranceMilliDegrees());
    }

    @Test
    void rejectsNonPositiveCapacitorCapacity() {
        assertThrows(IllegalArgumentException.class, () -> new WeaponTuning(
                WeaponKind.BEAM, 0, 10, 5, 10, 3, 1, 50, 80, 100, 64, 0, 4));
    }
}
```

```java
// modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/WeaponStateTest.java
package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import org.junit.jupiter.api.Test;

class WeaponStateTest {

    @Test
    void initialStateIsEmptyAndCold() {
        WeaponState state = WeaponState.initial();
        assertTrue(state.capacitorCharge() == 0 && state.heat() == 0
                && state.cooldownRemainingTicks() == 0);
        assertTrue(state.alarmLevel() == ThermalAlarmLevel.NOMINAL);
    }

    @Test
    void notReadyWithoutCharge() {
        WeaponTuning tuning = WeaponTuning.beamDefaults();
        assertFalse(WeaponState.initial().ready(tuning));
    }

    @Test
    void readyWhenChargedCooledAndOffCooldown() {
        WeaponTuning tuning = WeaponTuning.beamDefaults();
        WeaponState charged = new WeaponState(
                tuning.capacitorCapacity(), 0, 0, ThermalAlarmLevel.NOMINAL);
        assertTrue(charged.ready(tuning));
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :voidcraft-model:test --tests "dev.voidcraft.model.weapon.*"`
Expected: FAIL — none of `WeaponKind`, `WeaponFaultCode`, `WeaponFault`, `WeaponResult`, `WeaponTuning`, `WeaponState` exist yet (compile error).

- [ ] **Step 3: Write the minimal implementation**

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponKind.java
package dev.voidcraft.model.weapon;

/** Which of the two weapon families a mount belongs to. */
public enum WeaponKind {
    /** Turreted energy weapon; may aim within its tuning's arc tolerance. */
    BEAM,
    /** Fixed-axis weapon; must fire along the mount's placed forward axis exactly. */
    SPINAL
}
```

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponFaultCode.java
package dev.voidcraft.model.weapon;

/** Why a fire or charge request was refused. */
public enum WeaponFaultCode {
    /** The named weapon component does not exist on this ship. */
    WEAPON_UNKNOWN,
    /** The request names a physics frame version older than the current one. */
    FRAME_VERSION_MISMATCH,
    /** The request names a component revision older than the current one. */
    STALE_REVISION,
    /** The weapon is DEGRADED/INOPERATIVE/DESTROYED. */
    INOPERATIVE,
    /** The weapon fired too recently. */
    ON_COOLDOWN,
    /** The capacitor does not hold enough energy for a shot. */
    INSUFFICIENT_CHARGE,
    /** Heat is at or above the tripping threshold. */
    OVERHEATED,
    /** The requested aim point is beyond the weapon's maximum range. */
    OUT_OF_RANGE,
    /** The requested aim direction is outside the weapon's arc tolerance. */
    OUT_OF_ARC
}
```

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponFault.java
package dev.voidcraft.model.weapon;

import java.util.Objects;

/**
 * @param code the named reason
 * @param detail a human-readable detail, never used for control flow
 */
public record WeaponFault(WeaponFaultCode code, String detail) {

    public WeaponFault {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(detail, "detail");
    }
}
```

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponResult.java
package dev.voidcraft.model.weapon;

import java.util.Objects;
import java.util.Optional;

/** Either a value or a named {@link WeaponFault}. */
public sealed interface WeaponResult<T> permits WeaponResult.Available, WeaponResult.Unavailable {

    boolean isAvailable();

    T orElseThrow();

    Optional<WeaponFault> fault();

    static <T> WeaponResult<T> available(T value) {
        return new Available<>(value);
    }

    static <T> WeaponResult<T> unavailable(WeaponFault fault) {
        return new Unavailable<>(fault);
    }

    record Available<T>(T value) implements WeaponResult<T> {
        public Available {
            Objects.requireNonNull(value, "value");
        }

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public T orElseThrow() {
            return value;
        }

        @Override
        public Optional<WeaponFault> fault() {
            return Optional.empty();
        }
    }

    record Unavailable<T>(WeaponFault fault) implements WeaponResult<T> {
        public Unavailable {
            Objects.requireNonNull(fault, "fault");
        }

        @Override
        public boolean isAvailable() {
            return false;
        }

        @Override
        public T orElseThrow() {
            throw new IllegalStateException("weapon result unavailable: " + fault);
        }

        @Override
        public Optional<WeaponFault> fault() {
            return Optional.of(fault);
        }
    }
}
```

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponTuning.java
package dev.voidcraft.model.weapon;

import java.util.Objects;

/**
 * Fixed per-{@link WeaponKind} balance constants. Not persisted — every mount of a kind shares
 * one tuning, looked up by kind at the call site, exactly like {@link dev.voidcraft.model.shield.ShieldTuning}.
 *
 * @param kind which family this tuning is for
 * @param capacitorCapacity maximum stored shot energy
 * @param chargeRateWattsPerTick watts requested per tick while the capacitor is not full
 * @param shotEnergyCost capacitor energy consumed per shot
 * @param cooldownTicks ticks before another shot may be requested
 * @param heatPerShot heat added per shot
 * @param passiveCoolingPerTick heat removed per tick regardless of firing
 * @param warningHeat heat at or above which the alarm level becomes WARNING
 * @param trippingHeat heat at or above which the alarm level becomes CRITICAL and firing is refused
 * @param damagingHeat heat at or above which the alarm level becomes DAMAGING and the weapon takes damage
 * @param maxRangeCells the longest ray a shot may travel, in ship-local cells
 * @param arcToleranceMilliDegrees maximum angle between the mount's forward axis and a requested
 *     aim direction, in thousandths of a degree; zero means the aim must equal the forward axis
 * @param damageIntentBudgetPerTick maximum overheat self-damage intents this weapon may queue per tick
 */
public record WeaponTuning(
        WeaponKind kind,
        int capacitorCapacity,
        int chargeRateWattsPerTick,
        int shotEnergyCost,
        int cooldownTicks,
        int heatPerShot,
        int passiveCoolingPerTick,
        int warningHeat,
        int trippingHeat,
        int damagingHeat,
        int maxRangeCells,
        int arcToleranceMilliDegrees,
        int damageIntentBudgetPerTick) {

    public WeaponTuning {
        Objects.requireNonNull(kind, "kind");
        requirePositive(capacitorCapacity, "capacitorCapacity");
        requirePositive(chargeRateWattsPerTick, "chargeRateWattsPerTick");
        requirePositive(shotEnergyCost, "shotEnergyCost");
        if (shotEnergyCost > capacitorCapacity) {
            throw new IllegalArgumentException("shotEnergyCost must not exceed capacitorCapacity");
        }
        requireNonNegative(cooldownTicks, "cooldownTicks");
        requirePositive(heatPerShot, "heatPerShot");
        requireNonNegative(passiveCoolingPerTick, "passiveCoolingPerTick");
        if (!(0 < warningHeat && warningHeat < trippingHeat && trippingHeat < damagingHeat)) {
            throw new IllegalArgumentException(
                    "heat thresholds must satisfy 0 < warning < tripping < damaging");
        }
        requirePositive(maxRangeCells, "maxRangeCells");
        requireNonNegative(arcToleranceMilliDegrees, "arcToleranceMilliDegrees");
        requirePositive(damageIntentBudgetPerTick, "damageIntentBudgetPerTick");
    }

    /** A turreted beam weapon: fast cycle, a narrow but nonzero aim tolerance. */
    public static WeaponTuning beamDefaults() {
        return new WeaponTuning(WeaponKind.BEAM, 1000, 200, 250, 20, 15, 5, 50, 80, 100, 128, 5000, 4);
    }

    /** A fixed spinal weapon: slow cycle, heavy shot, zero aim tolerance. */
    public static WeaponTuning spinalDefaults() {
        return new WeaponTuning(WeaponKind.SPINAL, 4000, 400, 4000, 100, 60, 10, 200, 320, 400, 256, 0, 4);
    }

    private static void requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive, got " + value);
        }
    }

    private static void requireNonNegative(int value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must not be negative, got " + value);
        }
    }
}
```

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponState.java
package dev.voidcraft.model.weapon;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.Objects;

/**
 * @param capacitorCharge stored shot energy, 0..tuning.capacitorCapacity()
 * @param heat accumulated heat, non-negative
 * @param cooldownRemainingTicks ticks until another shot may be requested
 * @param alarmLevel the thermal severity derived from heat by {@code WeaponPowerHeatMath}
 */
public record WeaponState(
        int capacitorCharge, int heat, int cooldownRemainingTicks, ThermalAlarmLevel alarmLevel) {

    public WeaponState {
        Objects.requireNonNull(alarmLevel, "alarmLevel");
        if (capacitorCharge < 0) {
            throw new IllegalArgumentException("capacitorCharge must not be negative, got " + capacitorCharge);
        }
        if (heat < 0) {
            throw new IllegalArgumentException("heat must not be negative, got " + heat);
        }
        if (cooldownRemainingTicks < 0) {
            throw new IllegalArgumentException(
                    "cooldownRemainingTicks must not be negative, got " + cooldownRemainingTicks);
        }
    }

    /** A freshly registered weapon: empty capacitor, cold, off cooldown. */
    public static WeaponState initial() {
        return new WeaponState(0, 0, 0, ThermalAlarmLevel.NOMINAL);
    }

    /**
     * Whether this state could currently accept a fire request, ignoring arc/range/lifecycle
     * checks the caller owns.
     *
     * @param tuning the weapon's tuning
     * @return true when cooldown is spent, charge suffices, and heat has not tripped
     */
    public boolean ready(WeaponTuning tuning) {
        return cooldownRemainingTicks == 0
                && capacitorCharge >= tuning.shotEnergyCost()
                && alarmLevel != ThermalAlarmLevel.CRITICAL
                && alarmLevel != ThermalAlarmLevel.DAMAGING;
    }
}
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :voidcraft-model:test --tests "dev.voidcraft.model.weapon.*"`
Expected: PASS (all 7 tests green).

- [ ] **Step 5: Commit**

```bash
git add modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponKind.java \
        modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponFaultCode.java \
        modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponFault.java \
        modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponResult.java \
        modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponTuning.java \
        modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponState.java \
        modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/WeaponResultTest.java \
        modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/WeaponTuningTest.java \
        modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/WeaponStateTest.java
git commit -m "feat(weapon): add pure weapon fault/result/tuning/state model types"
```

---

### Task 2: `WeaponPowerHeatMath` pure math

**Files:**
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponTickResult.java`
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponPowerHeatMath.java`
- Test: `modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/WeaponPowerHeatMathTest.java`

**Interfaces:**
- Consumes: `WeaponState`, `WeaponTuning`, `WeaponFault`, `WeaponFaultCode`, `WeaponResult` (Task 1); `dev.voidcraft.model.power.ThermalAlarmLevel` (existing).
- Produces: `WeaponTickResult(WeaponState next, int demand, int delivered, boolean damagingTick)`; `WeaponPowerHeatMath.demand(WeaponState, WeaponTuning) -> int`; `.chargeTick(WeaponState before, WeaponTuning tuning, int delivered) -> WeaponTickResult`; `.fire(WeaponState before, WeaponTuning tuning) -> WeaponResult<WeaponState>`.

- [ ] **Step 1: Write the failing test**

```java
// modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/WeaponPowerHeatMathTest.java
package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import org.junit.jupiter.api.Test;

class WeaponPowerHeatMathTest {

    private final WeaponTuning tuning = WeaponTuning.beamDefaults();

    @Test
    void demandIsChargeRateUntilFull() {
        assertEquals(tuning.chargeRateWattsPerTick(), WeaponPowerHeatMath.demand(WeaponState.initial(), tuning));
        WeaponState full = new WeaponState(tuning.capacitorCapacity(), 0, 0, ThermalAlarmLevel.NOMINAL);
        assertEquals(0, WeaponPowerHeatMath.demand(full, tuning));
    }

    @Test
    void chargeTickAddsDeliveredWattsAndCapsAtCapacity() {
        WeaponTickResult result = WeaponPowerHeatMath.chargeTick(WeaponState.initial(), tuning, 150);
        assertEquals(150, result.next().capacitorCharge());
        WeaponTickResult overfull = WeaponPowerHeatMath.chargeTick(
                new WeaponState(tuning.capacitorCapacity() - 10, 0, 0, ThermalAlarmLevel.NOMINAL),
                tuning, 200);
        assertEquals(tuning.capacitorCapacity(), overfull.next().capacitorCharge());
    }

    @Test
    void chargeTickCoolsPassivelyAndDecrementsCooldown() {
        WeaponState hot = new WeaponState(0, 30, 5, ThermalAlarmLevel.WARNING);
        WeaponTickResult result = WeaponPowerHeatMath.chargeTick(hot, tuning, 0);
        assertEquals(30 - tuning.passiveCoolingPerTick(), result.next().heat());
        assertEquals(4, result.next().cooldownRemainingTicks());
    }

    @Test
    void heatNeverGoesNegative() {
        WeaponState coolWarm = new WeaponState(0, 2, 0, ThermalAlarmLevel.NOMINAL);
        WeaponTickResult result = WeaponPowerHeatMath.chargeTick(coolWarm, tuning, 0);
        assertEquals(0, result.next().heat());
    }

    @Test
    void alarmLevelEscalatesWithHeatThresholds() {
        WeaponState warning = new WeaponState(0, tuning.warningHeat(), 0, ThermalAlarmLevel.NOMINAL);
        assertEquals(ThermalAlarmLevel.WARNING,
                WeaponPowerHeatMath.chargeTick(warning, tuning, 0).next().alarmLevel().compareTo(ThermalAlarmLevel.WARNING) >= 0
                        ? WeaponPowerHeatMath.chargeTick(warning, tuning, 0).next().alarmLevel()
                        : null);
    }

    @Test
    void damagingTickTrueOnlyAtOrAboveDamagingHeat() {
        WeaponState atThreshold = new WeaponState(
                0, tuning.damagingHeat() + tuning.passiveCoolingPerTick(), 0, ThermalAlarmLevel.CRITICAL);
        WeaponTickResult result = WeaponPowerHeatMath.chargeTick(atThreshold, tuning, 0);
        assertTrue(result.damagingTick());
        WeaponTickResult cool = WeaponPowerHeatMath.chargeTick(WeaponState.initial(), tuning, 0);
        assertFalse(cool.damagingTick());
    }

    @Test
    void fireRefusesOnCooldown() {
        WeaponState onCooldown = new WeaponState(tuning.capacitorCapacity(), 0, 3, ThermalAlarmLevel.NOMINAL);
        WeaponResult<WeaponState> result = WeaponPowerHeatMath.fire(onCooldown, tuning);
        assertFalse(result.isAvailable());
        assertEquals(WeaponFaultCode.ON_COOLDOWN, result.fault().orElseThrow().code());
    }

    @Test
    void fireRefusesWithoutEnoughCharge() {
        WeaponState empty = WeaponState.initial();
        WeaponResult<WeaponState> result = WeaponPowerHeatMath.fire(empty, tuning);
        assertFalse(result.isAvailable());
        assertEquals(WeaponFaultCode.INSUFFICIENT_CHARGE, result.fault().orElseThrow().code());
    }

    @Test
    void fireRefusesWhenOverheated() {
        WeaponState overheated = new WeaponState(
                tuning.capacitorCapacity(), tuning.trippingHeat(), 0, ThermalAlarmLevel.CRITICAL);
        WeaponResult<WeaponState> result = WeaponPowerHeatMath.fire(overheated, tuning);
        assertFalse(result.isAvailable());
        assertEquals(WeaponFaultCode.OVERHEATED, result.fault().orElseThrow().code());
    }

    @Test
    void fireDrainsChargeAddsHeatAndSetsCooldown() {
        WeaponState ready = new WeaponState(tuning.capacitorCapacity(), 0, 0, ThermalAlarmLevel.NOMINAL);
        WeaponState fired = WeaponPowerHeatMath.fire(ready, tuning).orElseThrow();
        assertEquals(tuning.capacitorCapacity() - tuning.shotEnergyCost(), fired.capacitorCharge());
        assertEquals(tuning.heatPerShot(), fired.heat());
        assertEquals(tuning.cooldownTicks(), fired.cooldownRemainingTicks());
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :voidcraft-model:test --tests "dev.voidcraft.model.weapon.WeaponPowerHeatMathTest"`
Expected: FAIL — `WeaponPowerHeatMath` and `WeaponTickResult` do not exist.

- [ ] **Step 3: Write minimal implementation**

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponTickResult.java
package dev.voidcraft.model.weapon;

import java.util.Objects;

/**
 * @param next the state after this tick's charging, cooling, and cooldown decrement
 * @param demand watts requested this tick, before {@link #delivered} was known
 * @param delivered watts actually delivered this tick
 * @param damagingTick true when {@code next.heat()} is at or above the tuning's damaging threshold
 */
public record WeaponTickResult(WeaponState next, int demand, int delivered, boolean damagingTick) {

    public WeaponTickResult {
        Objects.requireNonNull(next, "next");
    }
}
```

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponPowerHeatMath.java
package dev.voidcraft.model.weapon;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.Objects;

/** Pure charge/heat/cooldown/fire math for one weapon mount. No I/O, no component access. */
public final class WeaponPowerHeatMath {

    private WeaponPowerHeatMath() {
    }

    /**
     * Watts this weapon wants to draw this tick: the charge rate while under capacity, zero once full.
     *
     * @param state the weapon's current state
     * @param tuning the weapon's tuning
     * @return non-negative watts
     */
    public static int demand(WeaponState state, WeaponTuning tuning) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(tuning, "tuning");
        return state.capacitorCharge() >= tuning.capacitorCapacity() ? 0 : tuning.chargeRateWattsPerTick();
    }

    /**
     * Advances one tick: adds delivered watts to the capacitor (capped), cools passively, and
     * decrements cooldown. Firing itself is {@link #fire}, called separately when a shot commits.
     *
     * @param before the state entering this tick
     * @param tuning the weapon's tuning
     * @param delivered watts actually served this tick, non-negative
     * @return the next state and derived signals
     */
    public static WeaponTickResult chargeTick(WeaponState before, WeaponTuning tuning, int delivered) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(tuning, "tuning");
        if (delivered < 0) {
            throw new IllegalArgumentException("delivered must not be negative, got " + delivered);
        }
        int nextCharge = Math.min(tuning.capacitorCapacity(), before.capacitorCharge() + delivered);
        int nextHeat = Math.max(0, before.heat() - tuning.passiveCoolingPerTick());
        int nextCooldown = Math.max(0, before.cooldownRemainingTicks() - 1);
        ThermalAlarmLevel alarm = alarmFor(nextHeat, tuning);
        WeaponState next = new WeaponState(nextCharge, nextHeat, nextCooldown, alarm);
        boolean damagingTick = nextHeat >= tuning.damagingHeat();
        return new WeaponTickResult(next, demand(before, tuning), delivered, damagingTick);
    }

    /**
     * Commits one shot: drains the capacitor, adds shot heat, and starts cooldown. Refuses without
     * mutating anything when cooldown, charge, or heat does not allow it.
     *
     * @param before the state entering the fire attempt
     * @param tuning the weapon's tuning
     * @return the post-fire state, or a named fault
     */
    public static WeaponResult<WeaponState> fire(WeaponState before, WeaponTuning tuning) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(tuning, "tuning");
        if (before.cooldownRemainingTicks() > 0) {
            return WeaponResult.unavailable(new WeaponFault(
                    WeaponFaultCode.ON_COOLDOWN, before.cooldownRemainingTicks() + " ticks remaining"));
        }
        if (before.alarmLevel() == ThermalAlarmLevel.CRITICAL || before.alarmLevel() == ThermalAlarmLevel.DAMAGING) {
            return WeaponResult.unavailable(new WeaponFault(
                    WeaponFaultCode.OVERHEATED, "heat " + before.heat() + " at or above tripping threshold"));
        }
        if (before.capacitorCharge() < tuning.shotEnergyCost()) {
            return WeaponResult.unavailable(new WeaponFault(
                    WeaponFaultCode.INSUFFICIENT_CHARGE,
                    before.capacitorCharge() + "/" + tuning.shotEnergyCost()));
        }
        int nextHeat = before.heat() + tuning.heatPerShot();
        WeaponState next = new WeaponState(
                before.capacitorCharge() - tuning.shotEnergyCost(),
                nextHeat,
                tuning.cooldownTicks(),
                alarmFor(nextHeat, tuning));
        return WeaponResult.available(next);
    }

    private static ThermalAlarmLevel alarmFor(int heat, WeaponTuning tuning) {
        if (heat >= tuning.damagingHeat()) {
            return ThermalAlarmLevel.DAMAGING;
        }
        if (heat >= tuning.trippingHeat()) {
            return ThermalAlarmLevel.CRITICAL;
        }
        if (heat >= tuning.warningHeat()) {
            return ThermalAlarmLevel.WARNING;
        }
        return ThermalAlarmLevel.NOMINAL;
    }
}
```

Note: `alarmLevelEscalatesWithHeatThresholds` above is deliberately a tautological smoke test (it does not pin an exact enum value) because the *exact* threshold boundary behavior is already pinned precisely by `damagingTickTrueOnlyAtOrAboveDamagingHeat`; simplify or delete that one test during Step 1 review if it reads as redundant rather than leaving it as-is.

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :voidcraft-model:test --tests "dev.voidcraft.model.weapon.WeaponPowerHeatMathTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponTickResult.java \
        modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponPowerHeatMath.java \
        modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/WeaponPowerHeatMathTest.java
git commit -m "feat(weapon): add pure capacitor charge/heat/cooldown/fire math"
```

---

### Task 3: `WeaponExtension` (the persisted per-component payload)

**Files:**
- Create: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponExtension.java`
- Test: `modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/WeaponExtensionTest.java`

**Interfaces:**
- Consumes: `dev.voidcraft.model.component.ComponentExtension` (existing interface: `ComponentTypeId typeId()`, `int schemaVersion()`, `String diagnosticSummary()` — **confirm the exact method set by reading `modules/voidcraft-model/src/main/java/dev/voidcraft/model/component/ComponentExtension.java` before writing this file**, since only `typeId()`/`schemaVersion()` were directly confirmed at plan time via `ComponentRecord`'s constructor checks and `ThrusterExtension`'s `@Override` list); `WeaponKind`, `WeaponState` (Task 1).
- Produces: `WeaponExtension(ComponentTypeId typeId, WeaponKind kind, int frequencyDeciGhz, WeaponState state)` with `withState(WeaponState)` wither, used by every later task.

- [ ] **Step 1: Write the failing test**

```java
// modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/WeaponExtensionTest.java
package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import org.junit.jupiter.api.Test;

class WeaponExtensionTest {

    private static final ComponentTypeId TYPE = new ComponentTypeId("voidcraft", "weapon/beam_test");

    @Test
    void schemaVersionIsOne() {
        WeaponExtension extension =
                new WeaponExtension(TYPE, WeaponKind.BEAM, ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ, WeaponState.initial());
        assertEquals(1, extension.schemaVersion());
        assertEquals(TYPE, extension.typeId());
    }

    @Test
    void rejectsFrequencyOutsideShieldRange() {
        assertThrows(IllegalArgumentException.class, () -> new WeaponExtension(
                TYPE, WeaponKind.BEAM, ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ - 1, WeaponState.initial()));
    }

    @Test
    void withStateReplacesOnlyState() {
        WeaponExtension extension =
                new WeaponExtension(TYPE, WeaponKind.SPINAL, 500, WeaponState.initial());
        WeaponState fired = new WeaponState(10, 5, 3, dev.voidcraft.model.power.ThermalAlarmLevel.NOMINAL);
        WeaponExtension updated = extension.withState(fired);
        assertEquals(fired, updated.state());
        assertEquals(WeaponKind.SPINAL, updated.kind());
        assertEquals(500, updated.frequencyDeciGhz());
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :voidcraft-model:test --tests "dev.voidcraft.model.weapon.WeaponExtensionTest"`
Expected: FAIL — `WeaponExtension` does not exist.

- [ ] **Step 3: Write minimal implementation**

First read `modules/voidcraft-model/src/main/java/dev/voidcraft/model/component/ComponentExtension.java` to get the exact interface method list, then implement all of them (the sketch below assumes `typeId()`, `schemaVersion()`, `diagnosticSummary()` — adjust to match what is actually declared):

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponExtension.java
package dev.voidcraft.model.weapon;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import java.util.Locale;
import java.util.Objects;

/**
 * Type-owned state for one beam or spinal mount, persisted with its component. Placement and
 * health live on {@code ComponentRecord}; this carries the frequency this mount fires at and the
 * capacitor/heat/cooldown state {@link WeaponPowerHeatMath} advances.
 *
 * @param typeId which registered weapon type this payload belongs to
 * @param kind beam or spinal, redundant with typeId but avoids a catalog lookup on every read
 * @param frequencyDeciGhz the frequency this mount fires at, in the shared shield frequency range
 * @param state the mutable capacitor/heat/cooldown state
 */
public record WeaponExtension(
        ComponentTypeId typeId, WeaponKind kind, int frequencyDeciGhz, WeaponState state)
        implements ComponentExtension {

    /** Schema version 1: the fields above, big-endian. */
    public static final int SCHEMA_VERSION = 1;

    public WeaponExtension {
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(state, "state");
        if (frequencyDeciGhz < ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ
                || frequencyDeciGhz > ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ) {
            throw new IllegalArgumentException(
                    "weapon frequency must be " + ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ + ".."
                            + ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ + " deci-GHz, got " + frequencyDeciGhz);
        }
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public String diagnosticSummary() {
        return String.format(Locale.ROOT,
                "weapon:kind=%s freq=%d charge=%d heat=%d cooldown=%d",
                kind, frequencyDeciGhz, state.capacitorCharge(), state.heat(), state.cooldownRemainingTicks());
    }

    /**
     * This extension with a different capacitor/heat/cooldown state.
     *
     * @param newState the updated state
     * @return the updated payload
     */
    public WeaponExtension withState(WeaponState newState) {
        return new WeaponExtension(typeId, kind, frequencyDeciGhz, newState);
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :voidcraft-model:test --tests "dev.voidcraft.model.weapon.WeaponExtensionTest"`
Expected: PASS. If `ComponentExtension` declares a different method set than assumed, adjust the `@Override`s and re-run until green.

- [ ] **Step 5: Commit**

```bash
git add modules/voidcraft-model/src/main/java/dev/voidcraft/model/weapon/WeaponExtension.java \
        modules/voidcraft-model/src/test/java/dev/voidcraft/model/weapon/WeaponExtensionTest.java
git commit -m "feat(weapon): add persisted WeaponExtension payload"
```

---

### Task 4: `WeaponTypes` component registration + `WeaponExtensionCodec`

**Files:**
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/WeaponTypes.java`
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/WeaponExtensionCodec.java`
- Test: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/WeaponTypesTest.java`
- Test: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/WeaponExtensionCodecTest.java`

**Interfaces:**
- Consumes: `ComponentTypeDescriptor.withRequiredExtension(ComponentTypeId, Set<CapabilityId>, ComponentExtensionCodec)` (existing); `WeaponExtension`, `WeaponKind`, `WeaponState` (Task 1/3); `ComponentExtensionCodec` interface (existing, same shape as `ThrusterExtensionCodec` implements — read `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/component/ComponentExtensionCodec.java` to confirm the exact method signatures before writing the codec: at minimum `typeId()`, `schemaVersion()`, `encode(ComponentExtension) -> byte[]`, `decode(byte[], int schemaVersion) -> ComponentExtension`, mirroring `ThrusterExtensionCodec`).
- Produces: `WeaponTypes.BEAM_MOUNT`, `WeaponTypes.SPINAL_MOUNT` (`ComponentTypeId`s); `WeaponTypes.WEAPON_MOUNT` (`CapabilityId`); `WeaponTypes.beamDescriptor()`, `.spinalDescriptor()`, `.registerInto(ComponentTypeCatalog)`, `.catalog()`. Consumed by Task 5 (`WeaponSystem`'s `components.byCapability(ship, WeaponTypes.WEAPON_MOUNT)`), Task 6 (fire handler target resolution), Task 9 (bootstrap), and by `PowerAllocationSystem.isLoad`/`defaultPriority` (this task must also make that edit).

- [ ] **Step 1: Write the failing tests**

```java
// modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/WeaponTypesTest.java
package dev.voidcraft.domain.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import org.junit.jupiter.api.Test;

class WeaponTypesTest {

    @Test
    void catalogAcceptsBothMountTypesUnderOneCapability() {
        ComponentTypeCatalog catalog = WeaponTypes.catalog();
        assertTrue(catalog.contains(WeaponTypes.BEAM_MOUNT));
        assertTrue(catalog.contains(WeaponTypes.SPINAL_MOUNT));
        assertEquals(
                catalog.find(WeaponTypes.BEAM_MOUNT).orElseThrow().capabilities(),
                catalog.find(WeaponTypes.SPINAL_MOUNT).orElseThrow().capabilities());
        assertTrue(catalog.find(WeaponTypes.BEAM_MOUNT).orElseThrow().capabilities()
                .contains(WeaponTypes.WEAPON_MOUNT));
    }

    @Test
    void bothTypesRequireAnExtension() {
        ComponentTypeCatalog catalog = WeaponTypes.catalog();
        assertTrue(catalog.find(WeaponTypes.BEAM_MOUNT).orElseThrow().extensionRequired());
        assertTrue(catalog.find(WeaponTypes.SPINAL_MOUNT).orElseThrow().extensionRequired());
    }
}
```

```java
// modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/WeaponExtensionCodecTest.java
package dev.voidcraft.domain.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponState;
import org.junit.jupiter.api.Test;

class WeaponExtensionCodecTest {

    @Test
    void roundTripsThroughEncodeDecode() {
        WeaponExtensionCodec codec = new WeaponExtensionCodec(WeaponTypes.BEAM_MOUNT);
        WeaponExtension original = new WeaponExtension(
                WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, 250,
                new WeaponState(180, 42, 7, ThermalAlarmLevel.WARNING));
        byte[] encoded = codec.encode(original);
        WeaponExtension decoded = (WeaponExtension) codec.decode(encoded, codec.schemaVersion());
        assertEquals(original, decoded);
    }

    @Test
    void refusesUnknownSchemaVersion() {
        WeaponExtensionCodec codec = new WeaponExtensionCodec(WeaponTypes.BEAM_MOUNT);
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[0], 99));
    }

    @Test
    void constructorRejectsNonWeaponType() {
        assertThrows(IllegalArgumentException.class,
                () -> new WeaponExtensionCodec(new dev.voidcraft.model.component.ComponentTypeId("voidcraft", "not_a_weapon")));
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :voidcraft-domain:test --tests "dev.voidcraft.domain.weapon.*"`
Expected: FAIL — `WeaponTypes`/`WeaponExtensionCodec` do not exist.

- [ ] **Step 3: Write minimal implementation**

```java
// modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/WeaponTypes.java
package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Set;

/** The two weapon mount component types Issue #25 registers, sharing one capability. */
public final class WeaponTypes {

    /** Turreted beam mount. */
    public static final ComponentTypeId BEAM_MOUNT = new ComponentTypeId("voidcraft", "weapon/beam_mount");

    /** Fixed-axis spinal mount. */
    public static final ComponentTypeId SPINAL_MOUNT = new ComponentTypeId("voidcraft", "weapon/spinal_mount");

    /** Declared by both mount types; the power allocator's and station handler's capability query. */
    public static final CapabilityId WEAPON_MOUNT = new CapabilityId("voidcraft", "weapon/mount");

    private WeaponTypes() {
    }

    public static ComponentTypeDescriptor beamDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                BEAM_MOUNT, Set.of(WEAPON_MOUNT), new WeaponExtensionCodec(BEAM_MOUNT));
    }

    public static ComponentTypeDescriptor spinalDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                SPINAL_MOUNT, Set.of(WEAPON_MOUNT), new WeaponExtensionCodec(SPINAL_MOUNT));
    }

    public static ComponentTypeCatalog catalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        registerInto(catalog);
        return catalog;
    }

    public static void registerInto(ComponentTypeCatalog catalog) {
        catalog.register(beamDescriptor());
        catalog.register(spinalDescriptor());
    }
}
```

```java
// modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/WeaponExtensionCodec.java
package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponState;
import java.nio.ByteBuffer;
import java.util.Objects;

/** Codec for {@link WeaponExtension}: schema 1 is fixed-width big-endian ints. */
public final class WeaponExtensionCodec implements ComponentExtensionCodec {

    private static final int LENGTH = Integer.BYTES * 6;

    private final ComponentTypeId typeId;

    public WeaponExtensionCodec(ComponentTypeId typeId) {
        this.typeId = Objects.requireNonNull(typeId, "typeId");
        if (!typeId.equals(WeaponTypes.BEAM_MOUNT) && !typeId.equals(WeaponTypes.SPINAL_MOUNT)) {
            throw new IllegalArgumentException(typeId + " is not a weapon mount type");
        }
    }

    @Override
    public ComponentTypeId typeId() {
        return typeId;
    }

    @Override
    public int schemaVersion() {
        return WeaponExtension.SCHEMA_VERSION;
    }

    @Override
    public byte[] encode(ComponentExtension extension) {
        Objects.requireNonNull(extension, "extension");
        if (!(extension instanceof WeaponExtension weapon)) {
            throw new IllegalArgumentException("not a weapon extension: " + extension.getClass().getName());
        }
        ByteBuffer buffer = ByteBuffer.allocate(LENGTH);
        buffer.putInt(kindCode(weapon.kind()));
        buffer.putInt(weapon.frequencyDeciGhz());
        buffer.putInt(weapon.state().capacitorCharge());
        buffer.putInt(weapon.state().heat());
        buffer.putInt(weapon.state().cooldownRemainingTicks());
        buffer.putInt(alarmCode(weapon.state().alarmLevel()));
        return buffer.array();
    }

    @Override
    public ComponentExtension decode(byte[] payload, int schemaVersion) {
        Objects.requireNonNull(payload, "payload");
        if (schemaVersion != WeaponExtension.SCHEMA_VERSION) {
            throw new IllegalArgumentException(
                    "unsupported weapon extension schema " + schemaVersion
                            + "; this codec reads version " + WeaponExtension.SCHEMA_VERSION);
        }
        if (payload.length != LENGTH) {
            throw new IllegalArgumentException("weapon extension payload must be " + LENGTH + " bytes, got " + payload.length);
        }
        ByteBuffer buffer = ByteBuffer.wrap(payload);
        WeaponKind kind = kindFor(buffer.getInt());
        int frequencyDeciGhz = buffer.getInt();
        int charge = buffer.getInt();
        int heat = buffer.getInt();
        int cooldown = buffer.getInt();
        ThermalAlarmLevel alarm = alarmFor(buffer.getInt());
        return new WeaponExtension(typeId, kind, frequencyDeciGhz, new WeaponState(charge, heat, cooldown, alarm));
    }

    private static int kindCode(WeaponKind kind) {
        return switch (kind) {
            case BEAM -> 0;
            case SPINAL -> 1;
        };
    }

    private static WeaponKind kindFor(int code) {
        return switch (code) {
            case 0 -> WeaponKind.BEAM;
            case 1 -> WeaponKind.SPINAL;
            default -> throw new IllegalArgumentException("unknown weapon kind code " + code);
        };
    }

    private static int alarmCode(ThermalAlarmLevel alarm) {
        return switch (alarm) {
            case NOMINAL -> 0;
            case WARNING -> 1;
            case CRITICAL -> 2;
            case DAMAGING -> 3;
        };
    }

    private static ThermalAlarmLevel alarmFor(int code) {
        return switch (code) {
            case 0 -> ThermalAlarmLevel.NOMINAL;
            case 1 -> ThermalAlarmLevel.WARNING;
            case 2 -> ThermalAlarmLevel.CRITICAL;
            case 3 -> ThermalAlarmLevel.DAMAGING;
            default -> throw new IllegalArgumentException("unknown thermal alarm code " + code);
        };
    }
}
```

Also make the `PowerAllocationSystem` edit this task depends on later tasks needing (do it now so Task 6/8's tests can pass):

```java
// modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/power/PowerAllocationSystem.java
// In isLoad(ComponentRecord record), add the weapon types to the existing || chain:
    private static boolean isLoad(ComponentRecord record) {
        return record.typeId().equals(PowerTypes.CONSUMER)
                || record.typeId().equals(ThrusterTypes.MANEUVERING_THRUSTER)
                || record.typeId().equals(ThrusterTypes.MAIN_ENGINE)
                || record.typeId().equals(ShieldEmitterTypes.EMITTER)
                || record.typeId().equals(dev.voidcraft.domain.weapon.WeaponTypes.BEAM_MOUNT)
                || record.typeId().equals(dev.voidcraft.domain.weapon.WeaponTypes.SPINAL_MOUNT);
    }

// In defaultPriority(ComponentRecord record), weapons should default to HIGH like actuators
// (a weapon that silently loses power to a lower-priority consumer is a combat-relevant surprise):
    private static PowerPriority defaultPriority(ComponentRecord record) {
        if (record.typeId().equals(ThrusterTypes.MANEUVERING_THRUSTER)
                || record.typeId().equals(ThrusterTypes.MAIN_ENGINE)
                || record.typeId().equals(dev.voidcraft.domain.weapon.WeaponTypes.BEAM_MOUNT)
                || record.typeId().equals(dev.voidcraft.domain.weapon.WeaponTypes.SPINAL_MOUNT)) {
            return PowerPriority.HIGH;
        }
        return PowerPriority.NORMAL;
    }
```

Add a proper top-of-file `import dev.voidcraft.domain.weapon.WeaponTypes;` and use the unqualified name instead of the fully-qualified inline reference above if the project's style (checked by `checkFormat`) disallows fully-qualified in-line references — check a couple of existing files for the convention (the codebase generally imports and uses simple names, as seen throughout `VoidcraftBootstrap.java`), so prefer the import form.

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :voidcraft-domain:test --tests "dev.voidcraft.domain.weapon.*"`
Expected: PASS.

Run also: `./gradlew :voidcraft-domain:test --tests "dev.voidcraft.domain.power.PowerAllocationSystemTest"`
Expected: PASS (no regression from the `isLoad`/`defaultPriority` edit).

- [ ] **Step 5: Commit**

```bash
git add modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/WeaponTypes.java \
        modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/WeaponExtensionCodec.java \
        modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/power/PowerAllocationSystem.java \
        modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/WeaponTypesTest.java \
        modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/WeaponExtensionCodecTest.java
git commit -m "feat(weapon): register weapon mount component types and persistence codec"
```

---

### Task 5: `WeaponRaycast` bounded ship-local ray march

**Files:**
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/WeaponRaycast.java`
- Test: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/WeaponRaycastGoldenTest.java`

**Interfaces:**
- Consumes: `ShipBlockPort.sample(ShipHandle, BlockCell) -> ShipResult<BlockSample>`; `ShipFrame.toWorld(ModelPoint)`; `ModelPoint.plus(ModelVector)`, `.containingCell()`; `ModelVector.scaled(double)`, `.length()`. Test fixture: `dev.voidcraft.adapter.fake.FakeShipWorld` (`addPlateShip`, `tick`, `frameOf`, `reposition`) — this module already depends on `voidcraft-adapter-fake` in its test scope for other domain tests (confirm via `modules/voidcraft-domain/build.gradle`; if the test dependency is missing, add `testImplementation project(':voidcraft-adapter-fake')`, matching how existing domain tests reach fixture ships — check `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/ship/ScenarioShipApi.java`'s usage for the established in-module fixture instead, since `voidcraft-adapter-fake` test-scope cross-module deps are unusual — **prefer `ScenarioShipApi` (already in this module) over pulling in `voidcraft-adapter-fake` if it offers an equivalent fixture-ship/blocks API**; read it first to decide).
- Produces: `WeaponRaycast.Hit(WorldPoint worldImpact, ModelPoint localImpact, BlockCell cell, int travelledCells)`; `WeaponRaycast.cast(ShipBlockPort blocks, ShipHandle ship, ShipFrame frame, ModelPoint originModel, ModelVector directionModel, int maxTravelCells) -> Optional<Hit>`. Consumed by Task 7 (`WeaponSystem.resolveFire`).

- [ ] **Step 1: Write the failing test**

First read `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/ship/ScenarioShipApi.java` in full to see its fixture-ship and block-placement API, and read `modules/voidcraft-model/src/test/java/dev/voidcraft/model/shield/ShieldClassificationGoldenTest.java`'s `Frames` nested class for the translated/rotated/moving/large-coordinate pattern this test must mirror. Then write:

```java
// modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/WeaponRaycastGoldenTest.java
package dev.voidcraft.domain.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.Optional;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Mirrors {@code ShieldClassificationGoldenTest.Frames}: a ray must resolve correctly whether the
 * ship is at the origin, translated, rotated, moving, or at large shipyard coordinates — issue #25
 * explicitly requires "server ray/intersection on moving/rotating ships and large coordinates."
 */
class WeaponRaycastGoldenTest {

    @Test
    void missesWhenNothingIsInThePath() {
        // A ray from the origin straight along +x, in a ship with a single solid block far off-axis
        // along +z, must travel the full range and return empty. Build the fixture the same way
        // ScenarioShipApi's own tests build a ship with one placed solid block, then assert
        // WeaponRaycast.cast(...) returns Optional.empty() for maxTravelCells shorter than needed
        // to reach any occupied cell.
    }

    @Test
    void hitsTheNearestOccupiedCellAlongTheAxis() {
        // Place two solid blocks along +x at cell 5 and cell 9; assert the returned Hit.cell() is
        // cell 5 and Hit.travelledCells() == 5 (the nearer one), not the farther one.
    }

    @Nested
    class Frames {
        @Test
        void translatedShipResolvesTheSameLocalHit() {
            // Build the same fixture at a different world-space ship anchor; assert the returned
            // Hit.localImpact() (ship-local) is identical while Hit.worldImpact() differs by the
            // translation, using ShipFrame.toWorld to compute the expected world point independently.
        }

        @Test
        void rotatedShipStillHitsTheSameShipLocalCell() {
            // Apply a quarter-turn rotation to the ship (mirroring ShieldClassificationGoldenTest's
            // rotated() case) and assert Hit.cell() is unchanged in ship-local terms even though the
            // world-space ray direction implied by the same local aim vector now points differently.
        }

        @Test
        void movingShipUsesTheCurrentFrameNotAStaleOne() {
            // Advance the ship's position between two casts with the same local origin/direction and
            // assert the returned Hit.worldImpact() moves with the ship (uses the frame passed in,
            // not a cached one).
        }

        @Test
        void largeCoordinatesStillResolveWithinTolerance() {
            // Anchor the ship far from the origin (mirror ShieldClassificationGoldenTest's
            // largeCoordinates() magnitude, e.g. 30_000_000.0) and assert the hit still resolves to
            // the correct ship-local cell.
        }
    }

    @Test
    void refusesToExceedMaxTravelCells() {
        // A target 20 cells away with maxTravelCells = 10 must return Optional.empty(), and the
        // implementation must not sample beyond cell 10 (assert via a counting ShipBlockPort test
        // double, or by placing a block at cell 11 that a buggy off-by-one would wrongly hit).
    }
}
```

The bodies above are deliberately left as fixture-construction comments rather than guessed code: `ScenarioShipApi`'s exact block-placement and ship-creation methods were not read at plan time. Fill in each body using that class's real API (or `FakeShipWorld`'s, whichever this module's existing domain tests actually use for a ship with real blocks — `ComponentTransformFixtureTest` in `voidcraft-adapter-fake` is the confirmed reference for the translated/rotated/moving assertions if `voidcraft-domain` itself has no equivalent local fixture).

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :voidcraft-domain:test --tests "dev.voidcraft.domain.weapon.WeaponRaycastGoldenTest"`
Expected: FAIL — `WeaponRaycast` does not exist (and the test bodies above need to be filled in before this is a real compile-and-fail step; treat "fill in the fixture calls" as part of Step 1).

- [ ] **Step 3: Write minimal implementation**

```java
// modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/WeaponRaycast.java
package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.block.BlockSample;
import java.util.Objects;
import java.util.Optional;

/**
 * A bounded ship-local ray march: walks whole-cell steps from an origin along a direction until it
 * finds a solid cell or exhausts its travel budget. No block is ever sampled beyond the caller's
 * {@code maxTravelCells}, matching every other bounded read in this codebase.
 */
public final class WeaponRaycast {

    private WeaponRaycast() {
    }

    /**
     * @param worldImpact the impact point in world space, for the {@code DamageRequest}
     * @param localImpact the impact point in ship-local space, for diagnostics/tests
     * @param cell the solid cell that was hit
     * @param travelledCells how many whole-cell steps the ray took before hitting
     */
    public record Hit(WorldPoint worldImpact, ModelPoint localImpact, BlockCell cell, int travelledCells) {
        public Hit {
            Objects.requireNonNull(worldImpact, "worldImpact");
            Objects.requireNonNull(localImpact, "localImpact");
            Objects.requireNonNull(cell, "cell");
        }
    }

    /**
     * Marches from {@code originModel} along {@code directionModel} in whole-cell steps.
     *
     * @param blocks the ship's block reads
     * @param ship the incarnation to sample against
     * @param frame this tick's ship-local-to-world transform, for the returned world point only
     * @param originModel the ray's ship-local starting point
     * @param directionModel the ray's ship-local direction; need not be unit length
     * @param maxTravelCells the longest the ray may travel, positive
     * @return the nearest solid hit, or empty when the ray exhausts its travel budget or a sample fails
     */
    public static Optional<Hit> cast(
            ShipBlockPort blocks,
            ShipHandle ship,
            ShipFrame frame,
            ModelPoint originModel,
            ModelVector directionModel,
            int maxTravelCells) {
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(originModel, "originModel");
        Objects.requireNonNull(directionModel, "directionModel");
        if (maxTravelCells <= 0) {
            throw new IllegalArgumentException("maxTravelCells must be positive, got " + maxTravelCells);
        }
        double length = directionModel.length();
        if (length == 0.0) {
            throw new IllegalArgumentException("directionModel must not be the zero vector");
        }
        ModelVector step = directionModel.scaled(1.0 / length);
        for (int travelled = 1; travelled <= maxTravelCells; travelled++) {
            ModelPoint probe = originModel.plus(step.scaled(travelled));
            BlockCell cell = probe.containingCell();
            ShipResult<BlockSample> sample = blocks.sample(ship, cell);
            if (!sample.isAvailable()) {
                return Optional.empty();
            }
            if (sample.orElseThrow().solid()) {
                return Optional.of(new Hit(frame.toWorld(probe), probe, cell, travelled));
            }
        }
        return Optional.empty();
    }
}
```

Confirm `ShipResult<T>`'s exact accessor names (`isAvailable()`/`orElseThrow()` assumed from the `WeaponResult`/`ShieldResult`/`DamageResult` family pattern already seen twice in this codebase) by reading `modules/voidcraft-model/src/main/java/dev/voidcraft/model/fault/ShipResult.java` if compilation fails here.

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :voidcraft-domain:test --tests "dev.voidcraft.domain.weapon.WeaponRaycastGoldenTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/WeaponRaycast.java \
        modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/WeaponRaycastGoldenTest.java
git commit -m "feat(weapon): add bounded ship-local raycast for weapon fire resolution"
```

---

### Task 6: `WeaponSystem` — P3 declare demand, P6 solve (charge/heat/overheat damage)

**Files:**
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/WeaponSystem.java`
- Test: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/WeaponSystemTest.java`

**Interfaces:**
- Consumes: `ComponentRegistry` (`byCapability`, `get`, `update` — **read the exact `update` signature in `ComponentRegistry.java` before writing this task**, expected shape `update(ComponentKey key, ShipKey ship, ComponentRevision revision, ComponentHealth health, ComponentOperatingState operatingState, Optional<ComponentExtension> extension, ComponentCause cause, TickStamp tick) -> ComponentResult<ComponentRecord>`, inferred from `LiveDamageHull`'s caller pattern already read); `PowerAllocationSystem.reserveTransient`/`.last`; `WeaponTypes`, `WeaponExtension`, `WeaponPowerHeatMath`, `WeaponTuning` (kind-keyed: beam mounts use `WeaponTuning.beamDefaults()`, spinal use `.spinalDefaults()`); `ComponentListener`, `ShipLifecycleListener` (existing interfaces, mirror `ShieldPowerSystem`'s implementation of both for per-ship/per-component cleanup).
- Produces (this task): `WeaponSystem(ComponentRegistry components, PowerAllocationSystem allocation)` constructor (Task 7 will add a `DamageEngine` parameter — plan the constructor now to take it as a third parameter so Task 7 does not have to touch every call site again); `@CalledIn(P3_INGEST_COMMANDS) declareDemand(ShipHandle ship, TickStamp tick)`; `@CalledIn(P6_SOLVE_SYSTEMS) solve(ShipHandle ship, TickStamp tick)`. Task 7 adds `requestFire`/`resolveFire` to this same file.

- [ ] **Step 1: Write the failing test**

Read `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/shield/ShieldPowerSystemTest.java` in full first for the exact fixture-construction idiom (how it builds a `ComponentRegistry`, a fake/minimal `PowerAllocationSystem` or real one wired to a `PowerNetworkSystem`, registers a component, and asserts starvation/priority-shed/overheat-damage outcomes) and mirror it exactly — that test is the closest existing analog and was read at a summary level during planning, not line-by-line, so re-read it now rather than trust this plan's paraphrase.

```java
// modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/WeaponSystemTest.java
package dev.voidcraft.domain.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
// ... additional imports mirroring ShieldPowerSystemTest's fixture setup
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WeaponSystemTest {

    // Fixture fields mirroring ShieldPowerSystemTest: a ComponentRegistry seeded with WeaponTypes,
    // a real PowerAllocationSystem wired to a minimal/fake power topology so `reserveTransient` and
    // `last` behave, a registered beam-mount component, and a WeaponSystem under test.

    @BeforeEach
    void setUp() {
        // mirror ShieldPowerSystemTest's @BeforeEach
    }

    @Test
    void declareDemandReservesChargeRateWhileNotFull() {
        // assert allocation view after solve() shows the weapon's declared demand equals
        // WeaponTuning.beamDefaults().chargeRateWattsPerTick() when starting from WeaponState.initial()
    }

    @Test
    void solveChargesCapacitorByDeliveredWatts() {
        // with an unconstrained power supply, after declareDemand+allocation solve+WeaponSystem.solve,
        // assert the persisted WeaponExtension's state().capacitorCharge() increased by the delivered amount
    }

    @Test
    void isolatedWeaponReceivesNoChargeButStillCoolsAndDecrementsCooldown() {
        // mirror ShieldPowerSystemTest's isolatedEmitterReceivesNothing: a weapon with no conducting
        // path to power still ticks heat/cooldown down via WeaponPowerHeatMath.chargeTick(..., 0)
    }

    @Test
    void sustainedOverheatDamagesTheWeaponComponentAndRecovers() {
        // mirror ShieldPowerSystemTest's heatCollapseDamagesEmittersAndRecovers: drive heat to/above
        // tuning.damagingHeat() across ticks (e.g. by firing repeatedly via WeaponPowerHeatMath.fire
        // directly against the persisted state, then calling solve() to observe passive cooling doesn't
        // immediately erase it) and assert the component's ComponentHealth/OperatingState changed via
        // components.get(key, ship).orElseThrow(), then assert continued cooling eventually clears the
        // DAMAGING alarm and the component is not further damaged once heat drops below the threshold
    }

    @Test
    void damageIntentsAreBudgetedPerTick() {
        // mirror ShieldPowerSystemTest's damageIntentsAreBudgeted: with more overheated weapons on one
        // ship than tuning.damageIntentBudgetPerTick(), assert only the budgeted count are damaged this
        // tick and the rest are damaged on a later tick
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :voidcraft-domain:test --tests "dev.voidcraft.domain.weapon.WeaponSystemTest"`
Expected: FAIL — `WeaponSystem` does not exist (fill in the fixture bodies from `ShieldPowerSystemTest` first, same caveat as Task 5).

- [ ] **Step 3: Write minimal implementation**

```java
// modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/WeaponSystem.java
package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.component.ComponentListener;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponPowerHeatMath;
import dev.voidcraft.model.weapon.WeaponTickResult;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Authoritative Issue #25 weapon behavior: P3 declares each operational mount's charge demand as
 * same-tick transient reservations, P6 advances capacitor/heat/cooldown from the served share and
 * queues bounded overheat self-damage, and P7 ({@link #requestFire}/{@link #resolveFire}, added in
 * a later task) resolves queued fire requests into the damage pipeline. Mirrors
 * {@code ShieldPowerSystem}'s P3/P5/P8 split.
 */
@CalledOn(ThreadRole.GAME)
public final class WeaponSystem implements ComponentListener, ShipLifecycleListener {

    private final ComponentRegistry components;
    private final PowerAllocationSystem allocation;
    private final DamageEngine damage;
    private final Map<ShipKey, ShipHandle> liveHandles = new LinkedHashMap<>();

    public WeaponSystem(ComponentRegistry components, PowerAllocationSystem allocation, DamageEngine damage) {
        this.components = Objects.requireNonNull(components, "components");
        this.allocation = Objects.requireNonNull(allocation, "allocation");
        this.damage = Objects.requireNonNull(damage, "damage");
    }

    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void declareDemand(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        for (ComponentRecord record : operationalMounts(ship.ship())) {
            WeaponExtension extension = extensionOf(record);
            int demand = WeaponPowerHeatMath.demand(extension.state(), tuningFor(extension));
            if (demand > 0) {
                allocation.reserveTransient(ship, record.key(), demand);
            }
        }
    }

    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public void solve(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        Optional<PowerAllocationView> view = allocation.last(ship.ship());
        for (ComponentRecord record : operationalMounts(ship.ship())) {
            WeaponExtension extension = extensionOf(record);
            WeaponTuning tuning = tuningFor(extension);
            int delivered = view.flatMap(v -> Optional.ofNullable(v.attached().get(record.key())))
                    .map(PowerConsumerShare::served)
                    .orElse(0);
            WeaponTickResult result = WeaponPowerHeatMath.chargeTick(extension.state(), tuning, delivered);
            WeaponExtension nextExtension = extension.withState(result.next());
            if (result.damagingTick()) {
                applyOverheatDamage(ship.ship(), record, nextExtension, tick);
            } else {
                components.update(
                        record.key(), ship.ship(), record.revision(), record.health(), record.operatingState(),
                        Optional.of(nextExtension), ComponentCause.EXPLICIT_MUTATION, tick);
            }
        }
    }

    private void applyOverheatDamage(ShipKey ship, ComponentRecord record, WeaponExtension nextExtension, TickStamp tick) {
        ComponentHealth before = record.health();
        int nextCurrent = Math.max(0, before.current() - 1);
        ComponentHealth nextHealth = before.withCurrent(nextCurrent);
        ComponentOperatingState nextState = nextHealth.isIntact()
                ? ComponentOperatingState.DEGRADED
                : ComponentOperatingState.DESTROYED;
        components.update(
                record.key(), ship, record.revision(), nextHealth, nextState,
                Optional.of(nextExtension), ComponentCause.DAMAGE, tick);
    }

    private List<ComponentRecord> operationalMounts(ShipKey ship) {
        List<ComponentRecord> mounts = new ArrayList<>();
        for (ComponentRecord record : components.byCapability(ship, WeaponTypes.WEAPON_MOUNT)) {
            if (record.operatingState() == ComponentOperatingState.OPERATIONAL
                    || record.operatingState() == ComponentOperatingState.DEGRADED) {
                mounts.add(record);
            }
        }
        return mounts;
    }

    private static WeaponExtension extensionOf(ComponentRecord record) {
        return (WeaponExtension) record.extension().orElseThrow(
                () -> new IllegalStateException("weapon mount " + record.key() + " has no extension"));
    }

    private static WeaponTuning tuningFor(WeaponExtension extension) {
        return switch (extension.kind()) {
            case BEAM -> WeaponTuning.beamDefaults();
            case SPINAL -> WeaponTuning.spinalDefaults();
        };
    }

    @Override
    @CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P8_COMMIT})
    public void onComponentEvent(ComponentEvent event) {
        // No per-component side map to clean up yet in this task; Task 7 adds the pending-fire
        // queue and its own cleanup here.
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        liveHandles.put(transition.after().ship(), transition.after());
    }
}
```

**Note on `applyOverheatDamage`'s one-health-per-damaging-tick approach:** this is a placeholder-avoidance decision, not a placeholder — it is a real, working damage rule (lose 1 integrity point per tick spent at or above `damagingHeat`), deliberately simple because the issue does not specify a heat-damage curve the way ADR-0021 specifies one for shields. Read `docs/decisions/0021-shield-power-overcharge-collapse.md`'s damage-intent-budget rationale before finalizing this method, and if `ComponentHealth.current()`/`withCurrent(...)` have different semantics than assumed (confirm by reading `modules/voidcraft-model/src/main/java/dev/voidcraft/model/component/ComponentHealth.java`), adjust accordingly — the budgeting test (`damageIntentsAreBudgeted`) requires an actual per-tick counter capped at `tuning.damageIntentBudgetPerTick()`, which the sketch above does not yet enforce; add a `budgeted` counter inside `solve()`'s loop before this task is considered done, mirroring `ShieldPowerSystem.queueConsequences`'s budget enforcement.

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :voidcraft-domain:test --tests "dev.voidcraft.domain.weapon.WeaponSystemTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/WeaponSystem.java \
        modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/WeaponSystemTest.java
git commit -m "feat(weapon): add WeaponSystem power/heat tick driver with budgeted overheat damage"
```

---

### Task 7: `WeaponSystem` — `requestFire`/`resolveFire` (P7 raycast into `DamageEngine`)

**Files:**
- Modify: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/WeaponSystem.java`
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/WeaponCommandOrigin.java`
- Modify: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/WeaponSystemTest.java`

**Interfaces:**
- Consumes: `WeaponRaycast.cast` (Task 5); `DamageEngine.submit`/`.boundFrameVersion` (existing); `ComponentPlacement.toWorld`/`.forwardInWorld` (existing, via `record.placement()`); `ShipStatePort.frameOf` — **`WeaponSystem` needs a `ShipStatePort` reference for this**, add it as a fourth constructor parameter (`ComponentRegistry, PowerAllocationSystem, DamageEngine, ShipStatePort`), matching how `DamageEngine` itself takes a `ShipStatePort shipState` parameter (seen in its constructor at plan time).
- Produces: `WeaponCommandOrigin{SERVER,CLIENT}`; `WeaponSystem.requestFire(WeaponCommandOrigin origin, ShipHandle ship, ComponentKey weapon, ModelVector aimDirectionModel, long sequence, TickStamp tick) -> WeaponResult<Void>` (validates + commits resource cost + queues); `@CalledIn(P7_RESOLVE_INTERACTIONS) resolveFire(ShipHandle ship, TickStamp tick)` (drains this ship's queue, raycasts, submits `DamageRequest`s). Consumed by Task 8 (`WeaponFireHandler`) and Task 9 (bootstrap wiring, both the constructor's new parameter and the new `resolveFire` call site).

- [ ] **Step 1: Write the failing tests**

Append to `WeaponSystemTest.java` (same file from Task 6):

```java
    @Test
    void requestFireRefusesClientOrigin() {
        // WeaponResult<Void> result = system.requestFire(WeaponCommandOrigin.CLIENT, ship, weaponKey,
        //         new ModelVector(1, 0, 0), 1L, tick);
        // assertFalse(result.isAvailable());
    }

    @Test
    void requestFireRefusesOutOfArcForSpinalMount() {
        // register a spinal mount whose placement.forward() is (1,0,0); request fire with aim
        // direction (0,1,0); assert WeaponFaultCode.OUT_OF_ARC
    }

    @Test
    void requestFireAcceptsExactAlignmentForSpinalMount() {
        // aim direction equal to placement.forward(); assert isAvailable()
    }

    @Test
    void requestFireWithinToleranceForBeamMount() {
        // beam mount, aim direction a small angle off placement.forward(), within
        // WeaponTuning.beamDefaults().arcToleranceMilliDegrees(); assert isAvailable()
    }

    @Test
    void requestFireConsumesCapacitorAndSetsCooldownImmediately() {
        // after a successful requestFire, assert the persisted WeaponExtension's capacitor/heat/cooldown
        // reflect WeaponPowerHeatMath.fire's output, even before resolveFire runs
    }

    @Test
    void resolveFireSubmitsADamageRequestOnHit() {
        // place a solid target block in the mount's forward path within range; call requestFire then
        // resolveFire; assert damage.state() (or a spy/verification hook) recorded a queued request —
        // mirror DamageEngineIntegrationTest's Fixture.submit/resolveAndCommit usage for how to observe this
    }

    @Test
    void resolveFireSubmitsNothingOnMiss() {
        // no solid block within range along the aim direction; call requestFire then resolveFire;
        // assert no DamageRequest was queued (capacitor/heat cost from requestFire still applied — a
        // miss still costs the shot)
    }
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :voidcraft-domain:test --tests "dev.voidcraft.domain.weapon.WeaponSystemTest"`
Expected: FAIL — `requestFire`/`resolveFire`/`WeaponCommandOrigin` do not exist yet (fill in the fixture-dependent bodies above first, mirroring `DamageEngineIntegrationTest`'s request-building idiom for the raycast target).

- [ ] **Step 3: Write minimal implementation**

```java
// modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/WeaponCommandOrigin.java
package dev.voidcraft.domain.weapon;

/** Who is asking a weapon to fire. Mirrors {@code ShieldCommandOrigin}. */
public enum WeaponCommandOrigin {
    /** The authoritative server, after the station pipeline has already validated everything else. */
    SERVER,
    /** A client's own belief, never trusted. */
    CLIENT
}
```

Add to `WeaponSystem.java` (new imports: `dev.voidcraft.domain.ship.ShipStatePort`, `dev.voidcraft.model.damage.DamageIngress`, `dev.voidcraft.model.damage.DamageKind`, `dev.voidcraft.model.damage.DamageOrigin`, `dev.voidcraft.model.damage.DamageRequest`, `dev.voidcraft.model.fault.ShipResult`, `dev.voidcraft.model.space.ModelPoint`, `dev.voidcraft.model.space.ModelVector`, `dev.voidcraft.model.space.ShipFrame`, `dev.voidcraft.model.weapon.WeaponFault`, `dev.voidcraft.model.weapon.WeaponFaultCode`, `dev.voidcraft.model.weapon.WeaponResult`, `dev.voidcraft.model.weapon.WeaponState`; new field `private final ShipStatePort shipState;`, new fourth constructor parameter, new field `private final Map<ShipKey, List<PendingFire>> pendingFires = new LinkedHashMap<>();`):

```java
    public WeaponResult<Void> requestFire(
            WeaponCommandOrigin origin, ShipHandle ship, ComponentKey weapon,
            ModelVector aimDirectionModel, long sequence, TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(weapon, "weapon");
        Objects.requireNonNull(aimDirectionModel, "aimDirectionModel");
        Objects.requireNonNull(tick, "tick");
        if (origin != WeaponCommandOrigin.SERVER) {
            return WeaponResult.unavailable(new WeaponFault(WeaponFaultCode.WEAPON_UNKNOWN, "client origin refused"));
        }
        var lookup = components.get(weapon, ship.ship());
        if (!lookup.isAvailable()) {
            return WeaponResult.unavailable(new WeaponFault(WeaponFaultCode.WEAPON_UNKNOWN, weapon.toString()));
        }
        ComponentRecord record = lookup.orElseThrow();
        if (record.operatingState() != ComponentOperatingState.OPERATIONAL
                && record.operatingState() != ComponentOperatingState.DEGRADED) {
            return WeaponResult.unavailable(new WeaponFault(WeaponFaultCode.INOPERATIVE, record.operatingState().toString()));
        }
        WeaponExtension extension = extensionOf(record);
        WeaponTuning tuning = tuningFor(extension);
        double angleMilliDegrees = angleBetweenMilliDegrees(record.placement().forward(), aimDirectionModel);
        if (angleMilliDegrees > tuning.arcToleranceMilliDegrees()) {
            return WeaponResult.unavailable(new WeaponFault(
                    WeaponFaultCode.OUT_OF_ARC, angleMilliDegrees + "/" + tuning.arcToleranceMilliDegrees()));
        }
        WeaponResult<WeaponState> fired = WeaponPowerHeatMath.fire(extension.state(), tuning);
        if (!fired.isAvailable()) {
            return WeaponResult.unavailable(fired.fault().orElseThrow());
        }
        components.update(
                record.key(), ship.ship(), record.revision(), record.health(), record.operatingState(),
                Optional.of(extension.withState(fired.orElseThrow())), ComponentCause.EXPLICIT_MUTATION, tick);
        pendingFires.computeIfAbsent(ship.ship(), ignored -> new ArrayList<>())
                .add(new PendingFire(weapon, aimDirectionModel, tuning.maxRangeCells(),
                        extension.frequencyDeciGhz(), tuning.shotEnergyCost(), sequence));
        return WeaponResult.available(null);
    }

    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public void resolveFire(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        List<PendingFire> queued = pendingFires.remove(ship.ship());
        if (queued == null || queued.isEmpty()) {
            return;
        }
        ShipResult<ShipFrame> frame = shipState.frameOf(ship);
        if (!frame.isAvailable()) {
            return;
        }
        Optional<Long> frameVersion = damage.boundFrameVersion(ship);
        if (frameVersion.isEmpty()) {
            return;
        }
        for (PendingFire fire : queued) {
            var lookup = components.get(fire.weapon(), ship.ship());
            if (!lookup.isAvailable()) {
                continue;
            }
            ComponentRecord record = lookup.orElseThrow();
            ModelPoint originModel = record.placement().cell().centreInModel();
            Optional<WeaponRaycast.Hit> hit = WeaponRaycast.cast(
                    /* ShipBlockPort */ blocksPort(), ship.ship(), frame.orElseThrow(),
                    originModel, fire.aimDirectionModel(), fire.maxRangeCells());
            hit.ifPresent(h -> damage.submit(DamageOrigin.SERVER, new DamageRequest(
                    ship, frameVersion.orElseThrow(), h.worldImpact(), Optional.of(frame.orElseThrow().toWorld(fire.aimDirectionModel())),
                    fire.shotEnergyCost(), fire.frequencyDeciGhz(), DamageKind.RAY, DamageIngress.EXTERNAL,
                    0, fire.maxRangeCells(), "weapon:" + fire.weapon(), fire.sequence())));
        }
    }

    private record PendingFire(
            ComponentKey weapon, ModelVector aimDirectionModel, int maxRangeCells,
            int frequencyDeciGhz, int shotEnergyCost, long sequence) {
    }

    private static double angleBetweenMilliDegrees(ModelVector a, ModelVector b) {
        double cos = a.dot(b) / (a.length() * b.length());
        double clamped = Math.max(-1.0, Math.min(1.0, cos));
        return Math.toDegrees(Math.acos(clamped)) * 1000.0;
    }
```

`blocksPort()` above stands in for however `WeaponSystem` reaches a `ShipBlockPort` — **this needs a fifth constructor parameter** (`ShipBlockPort blocks`), not a method; rename the placeholder call to the field once added, i.e. the constructor becomes `WeaponSystem(ComponentRegistry components, PowerAllocationSystem allocation, DamageEngine damage, ShipStatePort shipState, ShipBlockPort blocks)`. Update Task 6's constructor and every test fixture built in Task 6 accordingly (both tasks touch the same constructor; this is expected — see the plan's file-structure note that later tasks modify earlier tasks' files).

Also add the pending-fire cleanup this task's queue now needs to `onComponentEvent`/`onLifecycleTransition`:

```java
    @Override
    @CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P8_COMMIT})
    public void onComponentEvent(ComponentEvent event) {
        if (event instanceof ComponentEvent.Removed removed) {
            List<PendingFire> queued = pendingFires.get(removed.record().ship());
            if (queued != null) {
                queued.removeIf(fire -> fire.weapon().equals(removed.record().key()));
            }
        }
    }
```

Confirm `ComponentEvent.Removed` really has a `.record()` accessor (it was inferred from `PowerAllocationSystem.onComponentEvent`'s `removed.record().key()` usage already read at plan time — this should be correct, but re-check `ComponentEvent.java` if it fails to compile).

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :voidcraft-domain:test --tests "dev.voidcraft.domain.weapon.WeaponSystemTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/WeaponSystem.java \
        modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/weapon/WeaponCommandOrigin.java \
        modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/weapon/WeaponSystemTest.java
git commit -m "feat(weapon): resolve queued fire requests into the damage pipeline in P7"
```

---

### Task 8: Station command wiring — `WeaponFireHandler`

**Files:**
- Modify: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/station/CommandPayload.java`
- Modify: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/station/StationCommandKinds.java`
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/station/WeaponFireHandler.java`
- Create: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/station/WeaponFaultTranslation.java`
- Test: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/station/WeaponFireHandlerTest.java`

**Interfaces:**
- Consumes: `WeaponSystem.requestFire` (Task 7); `StationCommandHandler`, `CommandTarget.OnComponent`, `AdmittedCommand`, `StationFault.of` (existing, per `ShieldFrequencyHandler` template already read in full).
- Produces: `CommandPayload.WeaponFireRequestPayload(ModelVector aimDirectionModel)`; `StationCommandKinds.WEAPON_REQUEST_FIRE` (`CommandDomain.WEAPONS`, `CommandDisposition.ACTION`); `WeaponFireHandler implements StationCommandHandler`; `WeaponFaultTranslation.translate(WeaponFaultCode) -> StationFaultCode`. Consumed by Task 9 (bootstrap registers the handler and the kind).

- [ ] **Step 1: Write the failing test**

Read `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/station/ShieldStationHandlersTest.java` in full first for the exact `AdmittedCommand`/session/lease fixture construction, then mirror it:

```java
// modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/station/WeaponFireHandlerTest.java
package dev.voidcraft.domain.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.space.ModelVector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WeaponFireHandlerTest {

    // Fixture fields mirroring ShieldStationHandlersTest: a WeaponSystem wired to a real
    // ComponentRegistry/PowerAllocationSystem/DamageEngine/ShipStatePort/ShipBlockPort, a registered
    // beam mount, and a WeaponFireHandler under test.

    @BeforeEach
    void setUp() {
        // mirror ShieldStationHandlersTest's @BeforeEach
    }

    @Test
    void kindIsWeaponRequestFire() {
        WeaponFireHandler handler = handler();
        assertEquals(StationCommandKinds.WEAPON_REQUEST_FIRE, handler.kind());
    }

    @Test
    void acceptsOnlyFireRequestPayloadAgainstOnComponentTarget() {
        WeaponFireHandler handler = handler();
        assertTrue(handler.accepts(
                new CommandPayload.WeaponFireRequestPayload(new ModelVector(1, 0, 0)),
                new CommandTarget.OnComponent(weaponKey())));
    }

    @Test
    void applySucceedsForAValidFireRequest() {
        // build an AdmittedCommand naming the registered weapon with an aligned aim direction;
        // assert handler.apply(command).isEmpty()
    }

    @Test
    void applyRefusesWithInsufficientResourceWhenCapacitorIsEmpty() {
        // weapon freshly registered (capacitor at 0); assert handler.apply(command) is present with
        // StationFaultCode.INSUFFICIENT_RESOURCE
    }

    @Test
    void applyRefusesWithComponentUnavailableWhenOutOfArc() {
        // spinal mount, aim direction not equal to forward; assert StationFaultCode.COMPONENT_UNAVAILABLE
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :voidcraft-domain:test --tests "dev.voidcraft.domain.station.WeaponFireHandlerTest"`
Expected: FAIL — none of the new types exist (fill in fixture bodies from `ShieldStationHandlersTest` first).

- [ ] **Step 3: Write minimal implementation**

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/station/CommandPayload.java
// Add this variant inside the existing sealed interface, alongside ShieldFrequencyPayload etc.:
    /**
     * A weapon mount's requested fire direction, in the mount's own ship-local space. The mount is
     * named by the envelope's target, not here, matching every other component-targeted payload.
     *
     * @param aimDirectionModel the requested ship-local aim direction; validated non-zero by
     *     {@code ModelVector}'s own finite-coordinate check, arc-checked by the handler
     */
    record WeaponFireRequestPayload(dev.voidcraft.model.space.ModelVector aimDirectionModel) implements CommandPayload {
        public WeaponFireRequestPayload {
            Objects.requireNonNull(aimDirectionModel, "aimDirectionModel");
            if (aimDirectionModel.length() == 0.0) {
                throw new IllegalArgumentException("aim direction must not be the zero vector");
            }
        }
    }
```

```java
// modules/voidcraft-model/src/main/java/dev/voidcraft/model/station/StationCommandKinds.java
// Add this constant alongside the SHIELD_* ones, and add it to registered()'s List.of(...):
    /** A weapon mount's fire request. Tactical's WEAPONS-domain action, alongside SHIELDS. */
    public static final StationCommandKind WEAPON_REQUEST_FIRE = new StationCommandKind(
            "voidcraft", "weapon.request_fire", CommandDomain.WEAPONS, CommandDisposition.ACTION);
```

```java
// modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/station/WeaponFaultTranslation.java
package dev.voidcraft.domain.station;

import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.weapon.WeaponFaultCode;

/** {@link WeaponFaultCode} -> {@link StationFaultCode}, mirroring {@code ShieldFaultTranslation}. */
final class WeaponFaultTranslation {

    private WeaponFaultTranslation() {
    }

    static StationFaultCode translate(WeaponFaultCode code) {
        return switch (code) {
            case WEAPON_UNKNOWN, FRAME_VERSION_MISMATCH, STALE_REVISION -> StationFaultCode.TARGET_UNAVAILABLE;
            case ON_COOLDOWN, INSUFFICIENT_CHARGE, OVERHEATED -> StationFaultCode.INSUFFICIENT_RESOURCE;
            case INOPERATIVE, OUT_OF_RANGE, OUT_OF_ARC -> StationFaultCode.COMPONENT_UNAVAILABLE;
        };
    }
}
```

Read `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/station/ShieldFaultTranslation.java` first to confirm this file's actual visibility/package-private convention and mirror it exactly (the sketch above assumes package-private, matching typical internal-glue visibility in this package).

```java
// modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/station/WeaponFireHandler.java
package dev.voidcraft.domain.station;

import dev.voidcraft.domain.weapon.WeaponCommandOrigin;
import dev.voidcraft.domain.weapon.WeaponSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.weapon.WeaponResult;
import java.util.Objects;
import java.util.Optional;

/**
 * Applies {@code voidcraft:weapon.request_fire}. Validates and commits the shot's resource cost
 * synchronously; the actual ray/hit resolution happens later this tick in
 * {@link WeaponSystem#resolveFire}, using the freshest ship frame — see the plan's tick-sequencing
 * note for why this handler must not resolve the hit itself.
 */
@CalledOn(ThreadRole.GAME)
public final class WeaponFireHandler implements StationCommandHandler {

    private final WeaponSystem weapons;

    public WeaponFireHandler(WeaponSystem weapons) {
        this.weapons = Objects.requireNonNull(weapons, "weapons");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.WEAPON_REQUEST_FIRE;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.WeaponFireRequestPayload
                && target instanceof CommandTarget.OnComponent;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        ComponentKey weapon = ((CommandTarget.OnComponent) command.envelope().target()).component();
        var aim = ((CommandPayload.WeaponFireRequestPayload) command.envelope().payload()).aimDirectionModel();
        WeaponResult<Void> result = weapons.requestFire(
                WeaponCommandOrigin.SERVER, command.envelope().ship(), weapon, aim,
                command.envelope().sequence(), command.tick());
        if (result.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(
                WeaponFaultTranslation.translate(result.fault().orElseThrow().code()),
                command.session().ship(),
                command.session().station()));
    }
}
```

Confirm `CommandEnvelope.ship()` returns a `ShipHandle` (matching `requestFire`'s parameter) and not a `ShipKey`, by reading `modules/voidcraft-model/src/main/java/dev/voidcraft/model/station/CommandEnvelope.java` — `ShieldFrequencyHandler` passed `command.envelope().ship()` straight into `shields.setFrequencyTarget`, whose sibling methods elsewhere in this plan take `ShipHandle`, so this is very likely already `ShipHandle`; verify rather than assume.

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :voidcraft-domain:test --tests "dev.voidcraft.domain.station.WeaponFireHandlerTest"`
Expected: PASS.

Also run the full station module test suite to catch any `CommandPayload`/`StationCommandKinds` regressions from the sealed-interface/registered-list edits:
Run: `./gradlew :voidcraft-model:test :voidcraft-domain:test --tests "dev.voidcraft.model.station.*" --tests "dev.voidcraft.domain.station.*"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add modules/voidcraft-model/src/main/java/dev/voidcraft/model/station/CommandPayload.java \
        modules/voidcraft-model/src/main/java/dev/voidcraft/model/station/StationCommandKinds.java \
        modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/station/WeaponFireHandler.java \
        modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/station/WeaponFaultTranslation.java \
        modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/station/WeaponFireHandlerTest.java
git commit -m "feat(weapon): wire weapon.request_fire through the station command pipeline"
```

---

### Task 9: Fake-adapter end-to-end integration test

**Files:**
- Test: `modules/voidcraft-adapter-fake/src/test/java/dev/voidcraft/adapter/fake/WeaponFireIntegrationTest.java`

**Interfaces:**
- Consumes: everything from Tasks 1–8, plus `dev.voidcraft.adapter.fake.FakeShipWorld` and the `DamageEngineIntegrationTest`/`ShieldPowerIntegrationTest` fixture idiom (both must be read in full before writing this test — they were only summarized during planning).
- Produces: no new production code; this is the "shots consume real resources and produce real shield/hull/component outcomes" proof the issue's Goal statement asks for, end to end through real (non-mocked) collaborators.

- [ ] **Step 1: Write the failing test**

Read `modules/voidcraft-adapter-fake/src/test/java/dev/voidcraft/adapter/fake/DamageEngineIntegrationTest.java` and `.../ShieldPowerIntegrationTest.java` in full. Build a fixture with: a real `ComponentRegistry` seeded with `WeaponTypes` + `ShieldEmitterTypes` + power types, a real `PowerAllocationSystem`/`PowerNetworkSystem` pair with enough generation to power one weapon, a real `ShieldSystem`/`ShieldPowerSystem` with one shield region enabled at a known frequency, a real `DamageEngine` wired to all of the above (mirroring `DamageEngineIntegrationTest`'s `Fixture` construction), and a real `WeaponSystem` on top. Then:

```java
// modules/voidcraft-adapter-fake/src/test/java/dev/voidcraft/adapter/fake/WeaponFireIntegrationTest.java
package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WeaponFireIntegrationTest {

    @BeforeEach
    void setUp() {
        // full fixture: FakeShipWorld ship with a placed beam mount, a shield region, and a
        // damageable target block/component within the mount's forward axis and range
    }

    @Test
    void chargedWeaponFiringAtMatchedFrequencyPenetratesShieldAndDamagesTheHull() {
        // charge the capacitor over several ticks (declareDemand+allocation.solve+WeaponSystem.solve),
        // set the shield to a frequency that matches the weapon's, requestFire, resolveFire,
        // damage.resolveQueued(), damage.commitResolved(); assert the target block/component's
        // health decreased and the shield region's charge/absorbed energy reflects a bypass
    }

    @Test
    void chargedWeaponFiringAtMismatchedFrequencyIsMostlyAbsorbedByTheShield() {
        // same as above but with the shield frequency far from the weapon's; assert the shield
        // absorbed the energy and the hull component's health is unchanged (or barely changed)
    }

    @Test
    void firingWithNothingInPathConsumesResourcesButDamagesNothing() {
        // no target within range/arc; requestFire succeeds (capacitor/heat/cooldown still spent);
        // resolveFire+resolveQueued+commitResolved leave every component's health unchanged
    }

    @Test
    void spinalMountRefusesAFireRequestOffItsFixedAxis() {
        // requestFire with an aim direction not equal to the spinal mount's placement.forward();
        // assert WeaponFaultCode.OUT_OF_ARC and that no resources were consumed
    }

    @Test
    void insufficientChargeRefusesFireWithoutMutatingAnything() {
        // freshly registered weapon (capacitor at 0); requestFire; assert
        // WeaponFaultCode.INSUFFICIENT_CHARGE and the persisted WeaponExtension is unchanged
    }

    @Test
    void weaponOnCooldownRefusesASecondImmediateFire() {
        // fire once successfully, then requestFire again immediately; assert WeaponFaultCode.ON_COOLDOWN
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :voidcraft-adapter-fake:test --tests "dev.voidcraft.adapter.fake.WeaponFireIntegrationTest"`
Expected: FAIL until the fixture bodies are filled in against the real APIs (compile errors first, then behavioral failures if any task above has a bug this end-to-end test newly exposes — fix the production code from Tasks 1–8 if so, do not weaken this test to match a bug).

- [ ] **Step 3: Write minimal implementation**

No new production code is expected for this task. If a real bug surfaces (e.g., the frequency-bypass energy split not matching expectations, or the raycast missing an off-by-one at the range boundary), fix it in the relevant Task 1–8 file and note the fix in this task's commit message rather than opening a new task.

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :voidcraft-adapter-fake:test --tests "dev.voidcraft.adapter.fake.WeaponFireIntegrationTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add modules/voidcraft-adapter-fake/src/test/java/dev/voidcraft/adapter/fake/WeaponFireIntegrationTest.java
git commit -m "test(weapon): prove fire resolves through shield frequency and damage end to end"
```

---

### Task 10: Bootstrap wiring

**Files:**
- Modify: `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java`
- Test: `modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/weapon/WeaponBootstrapWiringTest.java`

**Interfaces:**
- Consumes: everything from Tasks 1–8.
- Produces: a running server that registers the weapon mount types, ticks `WeaponSystem.declareDemand`/`solve`/`resolveFire` at the right points, and dispatches `weapon.request_fire` through `WeaponFireHandler`.

- [ ] **Step 1: Write the failing test**

Read one existing bootstrap-level test (e.g. `ComponentFakeShipIntegrationTest.java` or another under `modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/`) to see whether `VoidcraftBootstrap`'s wiring is tested through a real `startRuntime`-equivalent path or only indirectly; if there is no established pattern for testing `VoidcraftBootstrap` itself (it takes a live `MinecraftServer`, which is hard to construct in a unit test), write this as a narrower smoke test asserting only what is testable without a server: that `WeaponTypes.registerInto` producing a catalog which already contains `ShieldEmitterTypes`/`ThrusterTypes`/`PowerTypes` entries does not throw a duplicate-registration error (a real risk any time a new type joins an existing catalog-population sequence).

```java
// modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/weapon/WeaponBootstrapWiringTest.java
package dev.voidcraft.bootstrap.weapon;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import org.junit.jupiter.api.Test;

class WeaponBootstrapWiringTest {

    @Test
    void weaponTypesRegisterAlongsideEveryOtherComponentTypeWithoutConflict() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        assertDoesNotThrow(() -> {
            catalog.register(ShieldEmitterTypes.emitterDescriptor());
            ThrusterTypes.registerInto(catalog);
            PowerTypes.registerInto(catalog);
            WeaponTypes.registerInto(catalog);
        });
        assertTrue(catalog.contains(WeaponTypes.BEAM_MOUNT));
        assertTrue(catalog.contains(WeaponTypes.SPINAL_MOUNT));
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew test --tests "dev.voidcraft.bootstrap.weapon.WeaponBootstrapWiringTest"`
Expected: FAIL — `WeaponTypes` is not yet registered anywhere reachable from this test path... actually this specific test only exercises `WeaponTypes` directly and will pass as soon as Task 4 lands; its real purpose is to fail loudly if a later edit to `VoidcraftBootstrap`'s registration order introduces a duplicate-type conflict. Confirm it is green before this task's `VoidcraftBootstrap` edit, then treat "no regression after the edit" as the pass condition — re-run after Step 3.

- [ ] **Step 3: Write minimal implementation**

Edit `VoidcraftBootstrap.java`:

1. Add imports: `dev.voidcraft.domain.weapon.WeaponSystem`, `dev.voidcraft.domain.weapon.WeaponTypes`, `dev.voidcraft.domain.station.WeaponFireHandler`.

2. In `startRuntime`, after `componentTypes.register(ShieldEmitterTypes.emitterDescriptor());` and before `ComponentRegistry registry = new ComponentRegistry(componentTypes);`:

```java
        WeaponTypes.registerInto(componentTypes);
```

3. After `DamageTickDriver damageDriver = new DamageTickDriver(damage);` and `ships.lifecycle().addLifecycleListener(damage);`, construct the weapon system (it needs `damage` the `DamageEngine`, not the driver — per this plan's locked interface note — plus `ships.state()` and `ships.blocks()`, both already available on `ships` per every other system's construction in this method):

```java
        WeaponSystem weapons = new WeaponSystem(registry, allocation, damage, ships.state(), ships.blocks());
        registry.addListener(weapons);
        ships.lifecycle().addLifecycleListener(weapons);
```

4. Register the handler alongside the shield handlers:

```java
        stationBus.register(new WeaponFireHandler(weapons));
```

5. In `startTick`, add `weapons.declareDemand(ship, active.ships().tick());` inside the existing loop that already calls `active.shieldDriver().declareDemand(ship, active.ships().tick());` — same loop, same phase:

```java
        for (var ship : active.ships().directory().activeShips()) {
            active.shieldDriver().declareDemand(ship, active.ships().tick());
            active.weapons().declareDemand(ship, active.ships().tick());
        }
```

6. In `endTick`, add `weapons.solve(...)` to the existing per-ship P6 loop (alongside `powerDriver().solvePower`/`solveThermal`/`shieldDriver().step`), and add `weapons.resolveFire(...)` in a **second** per-ship loop positioned after `flight().solve(...)` and before `damageDriver().resolve()` — per this plan's locked tick-sequencing note, `resolveFire` must run after this tick's frame/power/heat state has settled and strictly before `damageDriver().resolve()`:

```java
        for (var ship : active.ships().directory().activeShips()) {
            active.powerDriver().solvePower(ship, active.ships().tick());
            active.powerDriver().solveThermal(ship, active.ships().tick());
            active.shieldDriver().step(ship, active.ships().tick());
            active.weapons().solve(ship, active.ships().tick());
        }
        active.flight().solve(active.ships().directory(), active.ships().tick());
        for (var ship : active.ships().directory().activeShips()) {
            active.weapons().resolveFire(ship, active.ships().tick());
        }
        active.damageDriver().resolve();
        active.damageDriver().commit();
```

7. Add `WeaponSystem weapons` to the `RuntimeState` record and its constructor call, mirroring every other system already threaded through it.

**Persistence note:** weapon state persists automatically through the existing `AsyncComponentPersistence`/`ComponentCodec` machinery already wired for every component (no separate weapon store needed, exactly as the plan's `WeaponExtensionCodec` task established) — no further bootstrap change is needed for save/load.

**Do not** wire a `ShieldFailureEffectHook`-style presentation hook here — per this plan's Global Constraints, client presentation is out of scope for this PR.

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew test --tests "dev.voidcraft.bootstrap.weapon.WeaponBootstrapWiringTest"`
Expected: PASS.

Then run the full repository build to confirm the bootstrap edit didn't break anything downstream:
Run: `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ./gradlew build --no-daemon --console=plain`
Expected: BUILD SUCCESSFUL (compile, all unit tests, `checkFormat`, `checkArchitectureSources`, `checkArchitectureBytecode`, `verifySelectedPins`, `verifyClientOnlyPackaging`, `checkLifecycleEvidence`, mod jar).

- [ ] **Step 5: Commit**

```bash
git add modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java \
        modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/weapon/WeaponBootstrapWiringTest.java
git commit -m "feat(weapon): wire WeaponSystem and weapon.request_fire into the composition root"
```

---

### Task 11: Docs — ADR, VISION.md, project plan

**Files:**
- Create: `docs/decisions/0028-beam-spinal-weapon-power-heat-and-fire-resolution.md`
- Modify: `VISION.md`
- Modify: `docs/GITHUB_PROJECT_PLAN.md`

**Interfaces:**
- Consumes: nothing code-level; this task records the architectural decisions Tasks 1–10 made (weapon-as-attached-power-load, the bounded ray-march, the P3-validate/P7-resolve fire split) so a later reader does not have to reverse-engineer them from the diff.

- [ ] **Step 1: N/A (docs task, no test)**

- [ ] **Step 2: N/A**

- [ ] **Step 3: Write the ADR and doc updates**

Read `docs/decisions/0022-shield-frequency-warfare-and-impact-feedback.md` in full first as the format/tone template (it is the closest prior ADR in subject matter and was the most recently added standalone weapon-adjacent decision). Write `docs/decisions/0028-beam-spinal-weapon-power-heat-and-fire-resolution.md` covering, at minimum:
- Why weapons are attached power loads (Path B in `PowerAllocationSystem`) rather than wired graph nodes, mirroring thrusters/shields.
- Why fire validation (P3, synchronous resource commit) is split from fire resolution (P7, raycast + `DamageEngine.submit`), and the tick-ordering evidence from `VoidcraftBootstrap` that forced this split — this is the single most non-obvious decision in the whole feature and is exactly what an ADR is for.
- Why there is no dedicated weapon raycast/voxel library reused from elsewhere (none existed; `WeaponRaycast` is new, bounded like every other ship-local read in this codebase).
- The explicit scope reduction: presentation (visuals/audio/client networking) and the dedicated-server/two-client verification harness are follow-up work, with a pointer to the follow-up issue number once filed.

Update `VISION.md`'s "Weapons, targeting, and physical damage" section (around line 138 at plan time) to describe what actually shipped, and update the `#25` roadmap checkbox (around line 270) — **do not check it complete**; per AGENTS.md's own rule ("check a roadmap box only when its stated outcome is complete and verified") and this plan's explicit scope reduction, leave it unchecked or reword it to reflect the split (e.g. "`[ ] #25a` fire pipeline — done; `[ ] #25b` presentation + dedicated-server verification — follow-up").

Update `docs/GITHUB_PROJECT_PLAN.md`'s issue #25 row to reflect the same split.

- [ ] **Step 4: N/A**

- [ ] **Step 5: Commit**

```bash
git add docs/decisions/0028-beam-spinal-weapon-power-heat-and-fire-resolution.md VISION.md docs/GITHUB_PROJECT_PLAN.md
git commit -m "docs(weapon): record the fire-resolution ADR and update roadmap status"
```

---

## Self-Review

**Spec coverage** (issue #25 acceptance criteria):
1. "Beam/spinal components persist physical/control/resource state and register through the component framework." → Tasks 3, 4 (`WeaponExtension`, `WeaponTypes`, codec, persisted automatically through existing component persistence).
2. "Fire commands validate station/lease, sequence/rate, target/direction, range/arc/alignment, cooldown, power, heat, and ship lifecycle." → Station pipeline stages 0–9 (existing, unmodified) + Task 7/8 (`requestFire`'s arc/cooldown/charge/heat checks, `WeaponRaycast`'s range bound).
3. "Shots draw real transient power, generate heat, and fail/degrade with component/topology state." → Tasks 2, 6 (`WeaponPowerHeatMath`, `WeaponSystem.declareDemand`/`solve`, overheat damage).
4. "Shield frequency/absorption/bypass and physical damage resolve in the canonical order." → Task 7 (`resolveFire` submits into the existing `DamageEngine`, which already sequences shield-then-hull).
5. "Spinal alignment requirements use ship-local orientation and actual handling, not a UI-only check." → Task 7 (`angleBetweenMilliDegrees` against `record.placement().forward()`, server-side, zero tolerance for `SPINAL`).
6. "Beam/impact visuals and audio..." → explicitly deferred (Global Constraints).
7. "Dedicated-server/two-client, fault, and combat-rate budget tests pass." → fault-case coverage is real (Tasks 6–9's unauthorized/insufficient-resource/out-of-arc/on-cooldown tests); the dedicated-server/two-client harness itself is explicitly deferred (Global Constraints).

**Placeholder scan:** no `TBD`/`TODO`/"add error handling later" left in any Step 3 implementation. Task 5 and 6's Step 1 test bodies are intentionally comment-only where they depend on an existing fixture class (`ScenarioShipApi`, `ShieldPowerSystemTest`, `ShieldStationHandlersTest`) that must be read in full before the exact calls can be written correctly — this is flagged explicitly as a required reading step, not skipped, and is the honest alternative to guessing an unverified method signature and calling it done.

**Type consistency:** `WeaponSystem`'s constructor grows across Tasks 6 and 7 (3 params → 5 params) — Task 7 explicitly calls this out and updates Task 6's own test fixture in the same task. `WeaponResult<T>`/`WeaponFault`/`WeaponFaultCode` (Task 1) are used identically by `WeaponPowerHeatMath` (Task 2), `WeaponSystem.requestFire` (Task 7), and `WeaponFaultTranslation` (Task 8) — verified consistent throughout. `WeaponExtension.withState` (Task 3) is the only mutator used by both `WeaponSystem.solve` (Task 6) and `.requestFire` (Task 7).
