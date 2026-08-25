package dev.voidcraft.adapter.fake.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.pointdefense.PointDefenseEngagementOutcome;
import dev.voidcraft.domain.pointdefense.PointDefenseSystem;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.pointdefense.InterceptOutcome;
import dev.voidcraft.model.pointdefense.PointDefenseEngagementMath;
import dev.voidcraft.model.pointdefense.PointDefenseExtension;
import dev.voidcraft.model.pointdefense.PointDefenseState;
import dev.voidcraft.model.pointdefense.PointDefenseTuning;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectilePhase;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Production composition against the real Ship API fake: proves {@link PointDefenseSystem#engage}
 * connects a real {@link ProjectileRegistry}, a real {@link ComponentRegistry}, and the real power
 * topology/allocation path a mount's engagement is gated on, sourced from a real {@link
 * FakeShipWorld} ship rather than {@code PointDefenseSystemTest}'s minimal single-method {@code
 * ShipStatePort}.
 *
 * <p>{@code PointDefenseSystemTest} (Task 11's own unit test) already proves acquire/HIT-removal,
 * MISS-still-costs, saturate-one-per-tick, and power-starve-costs-nothing against a real {@code
 * ComponentRegistry}/{@code PowerAllocationSystem}/{@code ProjectileRegistry} — this file does not
 * re-derive that math. It swaps that unit test's hand-rolled single-ship {@code ShipStatePort} and
 * hand-driven {@code onLifecycleTransition} calls for a real {@link FakeShipWorld} taken through its
 * own real {@code suspend}/{@code reload} lifecycle, so the same four outcomes are proven to survive
 * the real Ship API contract, not just a minimal stand-in for it. The forced-HIT/forced-MISS tick
 * search below is the exact technique {@code PointDefenseSystemTest} already uses (search real
 * candidate ticks against the real, pure {@code PointDefenseEngagementMath.resolveIntercept} with the
 * production seed formula), reused rather than reinvented.
 */
class PointDefenseIntegrationTest {

    private static final ModelVector FORWARD = new ModelVector(0, 0, 1);
    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final ShipKey THREAT_OWNER = new ShipKey(999L);
    private static final PointDefenseTuning TUNING = PointDefenseTuning.defaults();

    @Test
    @DisplayName("acquire/engage/intercept: a forced HIT actually removes the projectile from the real registry")
    void acquireEngagesAndRemovesOnForcedHitThroughTheRealFixture() {
        Fixture fixture = fixture();
        ComponentRecord mount = fixture.registerMount(PointDefenseState.initial());
        fixture.registerGenerator(1000);
        fixture.drainAndTick();
        ProjectileState threat = fixture.spawnThreat(1L, new WorldPoint(0, 0, 10));
        long forcedHitTick = forcedHitTick(fixture.ship.value(), mount.key().value());

        List<PointDefenseEngagementOutcome> outcomes =
                fixture.pointDefense.engage(fixture.handle(), new TickStamp(forcedHitTick));

        assertEquals(1, outcomes.size());
        PointDefenseEngagementOutcome outcome = outcomes.get(0);
        assertEquals(mount.key(), outcome.mount());
        assertEquals(Optional.of(threat.key()), outcome.engaged());
        assertEquals(Optional.of(InterceptOutcome.HIT), outcome.outcome());
        assertFalse(fixture.projectiles.get(threat.key()).isAvailable(),
                "a HIT through the real fixture must remove the intercepted projectile from the real registry");
        PointDefenseExtension after = fixture.mountExtension(mount.key());
        assertEquals(TUNING.heatPerEngagement(), after.state().heat());
        assertEquals(TUNING.cooldownTicks(), after.state().cooldownRemainingTicks());
    }

    @Test
    @DisplayName("engaged-but-missed still costs heat and cooldown; the opposite of a power-starved non-attempt")
    void engagedButMissedStillCostsHeatAndCooldownProjectileSurvives() {
        Fixture fixture = fixture();
        ComponentRecord mount = fixture.registerMount(PointDefenseState.initial());
        fixture.registerGenerator(1000);
        fixture.drainAndTick();
        ProjectileState threat = fixture.spawnThreat(1L, new WorldPoint(0, 0, 10));
        long forcedMissTick = forcedMissTick(fixture.ship.value(), mount.key().value());

        List<PointDefenseEngagementOutcome> outcomes =
                fixture.pointDefense.engage(fixture.handle(), new TickStamp(forcedMissTick));

        assertEquals(1, outcomes.size());
        PointDefenseEngagementOutcome outcome = outcomes.get(0);
        assertEquals(Optional.of(threat.key()), outcome.engaged());
        assertEquals(Optional.of(InterceptOutcome.MISS), outcome.outcome());
        assertTrue(fixture.projectiles.get(threat.key()).isAvailable(),
                "a MISS through the real fixture must not remove the projectile");
        PointDefenseExtension after = fixture.mountExtension(mount.key());
        assertEquals(TUNING.heatPerEngagement(), after.state().heat(),
                "a fired-and-missed shot must still cost heat, unlike a never-attempted one");
        assertEquals(TUNING.cooldownTicks(), after.state().cooldownRemainingTicks(),
                "a fired-and-missed shot must still cost cooldown, unlike a never-attempted one");
    }

    @Test
    @DisplayName("saturate: with more in-range threats than one mount's per-tick capacity, only one is engaged")
    void saturateEngagesOnlyOneOfManyThreatsThroughTheRealFixture() {
        Fixture fixture = fixture();
        fixture.registerMount(PointDefenseState.initial());
        fixture.registerGenerator(1000);
        fixture.drainAndTick();
        fixture.spawnThreat(1L, new WorldPoint(0, 0, 10));
        fixture.spawnThreat(2L, new WorldPoint(0, 0, 15));
        fixture.spawnThreat(3L, new WorldPoint(0, 0, 20));

        List<PointDefenseEngagementOutcome> outcomes = fixture.pointDefense.engage(fixture.handle(), fixture.tick());

        assertEquals(1, outcomes.size(), "the sole mount produces exactly one outcome");
        assertTrue(outcomes.get(0).engaged().isPresent(), "the sole mount must engage exactly one threat");
        int remaining = fixture.projectiles.size();
        assertTrue(remaining == 2 || remaining == 3,
                "at most the one engaged threat may be removed this tick, got " + remaining + " remaining");
    }

    @Test
    @DisplayName("power-starved: a mount with no delivered power never attempts, spending nothing at all")
    void powerStarvedMountNeverAttemptsAndSpendsNothingThroughTheRealFixture() {
        Fixture fixture = fixture();
        ComponentRecord mount = fixture.registerMount(PointDefenseState.initial());
        // Deliberately no generator and no declareDemand/solve pass at all: allocation.last(ship)
        // stays empty, so PointDefenseSystem.engage reads delivered power as zero, exactly as a real
        // ship whose reactor cannot reach this mount would.
        ProjectileState threat = fixture.spawnThreat(1L, new WorldPoint(0, 0, 10));

        List<PointDefenseEngagementOutcome> outcomes = fixture.pointDefense.engage(fixture.handle(), fixture.tick());

        assertEquals(1, outcomes.size());
        PointDefenseEngagementOutcome outcome = outcomes.get(0);
        assertEquals(mount.key(), outcome.mount());
        assertEquals(Optional.empty(), outcome.engaged(), "a power-starved mount must never select a target");
        assertEquals(Optional.empty(), outcome.outcome());
        PointDefenseExtension after = fixture.mountExtension(mount.key());
        assertEquals(0, after.state().heat(), "a never-attempted engagement must not cost heat");
        assertEquals(0, after.state().cooldownRemainingTicks(), "a never-attempted engagement must not cost cooldown");
        assertTrue(fixture.projectiles.get(threat.key()).isAvailable(), "an unengaged threat must not be removed");
    }

    /**
     * Mirrors {@code PointDefenseSystemTest.forcedHitTick} exactly: searches real candidate ticks
     * against the real, pure {@link PointDefenseEngagementMath#resolveIntercept} using the same
     * seed-mixing formula {@link PointDefenseSystem} uses internally, to force a deterministic HIT
     * without exposing the production seed formula as public API just for this test.
     */
    private static long forcedHitTick(long shipValue, long mountValue) {
        for (long tick = 1; tick < 5000; tick++) {
            long seed = seedFor(shipValue, tick, mountValue);
            if (PointDefenseEngagementMath.resolveIntercept(TUNING, LockQuality.FULL, seed) == InterceptOutcome.HIT) {
                return tick;
            }
        }
        throw new IllegalStateException(
                "no forced HIT tick found in range for ship=" + shipValue + " mount=" + mountValue);
    }

    /** The {@code MISS} counterpart of {@link #forcedHitTick}. */
    private static long forcedMissTick(long shipValue, long mountValue) {
        for (long tick = 1; tick < 5000; tick++) {
            long seed = seedFor(shipValue, tick, mountValue);
            if (PointDefenseEngagementMath.resolveIntercept(TUNING, LockQuality.FULL, seed) == InterceptOutcome.MISS) {
                return tick;
            }
        }
        throw new IllegalStateException(
                "no forced MISS tick found in range for ship=" + shipValue + " mount=" + mountValue);
    }

    /** Mirrors {@link PointDefenseSystem}'s private {@code deterministicSeed} formula exactly. */
    private static long seedFor(long shipValue, long tickValue, long mountValue) {
        long seed = 0x9E3779B97F4A7C15L;
        seed = 31L * seed + shipValue;
        seed = 31L * seed + tickValue;
        seed = 31L * seed + mountValue;
        return seed;
    }

    private static Fixture fixture() {
        // A plain identity-frame ship at the world origin, not FakeShipWorld.withOnePlateShip():
        // PointDefenseSystem.engageMount converts both the mount's placement and its forward axis to
        // WORLD space (record.placement().toWorld(frame)/forwardInWorld(frame)) and compares them
        // against real WorldPoint threat positions, unlike LauncherSystem's arc check (pure
        // ship-local ModelVector comparison, frame-independent). The plate ship's rotated, far-off
        // frame would make this file's hand-picked mount cell and threat WorldPoint values (mirrored
        // from PointDefenseSystemTest's own identity-frame fixture) geometrically meaningless.
        FakeShipWorld world = new FakeShipWorld();
        ShipKey ship = world.addShip(
                new ShipFrame(FakeShipWorld.OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0),
                new MassProperties(1000.0, ModelPoint.ORIGIN),
                Map.of());
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        PointDefenseTypes.registerInto(catalog);
        ComponentRegistry registry = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        ProjectileRegistry projectiles = new ProjectileRegistry();
        PointDefenseSystem pointDefense = new PointDefenseSystem(registry, allocation, projectiles, world.state());
        registry.addListener(topology);
        registry.addListener(allocation);
        world.lifecycle().addLifecycleListener(topology);
        world.lifecycle().addLifecycleListener(allocation);
        world.suspend(ship);
        world.reload(ship);
        return new Fixture(world, ship, registry, topology, allocation, projectiles, pointDefense);
    }

    private record Fixture(
            FakeShipWorld world,
            ShipKey ship,
            ComponentRegistry registry,
            PowerNetworkSystem topology,
            PowerAllocationSystem allocation,
            ProjectileRegistry projectiles,
            PointDefenseSystem pointDefense) {

        ShipHandle handle() {
            return world.handleOf(ship);
        }

        TickStamp tick() {
            return world.tick();
        }

        ComponentRecord registerGenerator(int declaredWatts) {
            // Directly adjacent to the mount's own cell (1,0,0), mirroring
            // WeaponFireIntegrationTest's registerPower(mount.offset(0, 1, 0), ...): the topology's
            // spanning-forest connectivity is derived from adjacency between power-carrying blocks,
            // not merely both existing on the same ship, so a generator elsewhere on the hull would
            // never join this mount's network at all (an earlier draft of this fixture placed the
            // generator at an unrelated cell and every mount read ISOLATED/served=0 as a result).
            return registry.register(
                    ship, PowerTypes.GENERATOR,
                    new ComponentPlacement(new BlockCell(1, 1, 0), UP),
                    new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                    Optional.of(new PowerLinkExtension(PowerTypes.GENERATOR, declaredWatts, 16, true)),
                    ComponentCause.FIXTURE, world.tick()).orElseThrow();
        }

        ComponentRecord registerMount(PointDefenseState state) {
            // Cell (1,0,0): the exact placement PointDefenseSystemTest's own fixture uses, so the
            // threat WorldPoint values below (also mirrored from that test) land inside both the
            // mount's engagement range and its field of fire against an identity-frame ship.
            PointDefenseExtension extension = new PointDefenseExtension(PointDefenseTypes.MOUNT, state);
            return registry.register(
                    ship, PointDefenseTypes.MOUNT,
                    new ComponentPlacement(new BlockCell(1, 0, 0), FORWARD),
                    new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                    Optional.of(extension), ComponentCause.FIXTURE, world.tick()).orElseThrow();
        }

        PointDefenseExtension mountExtension(ComponentKey key) {
            return (PointDefenseExtension) registry.get(key, ship).orElseThrow().extension().orElseThrow();
        }

        ProjectileState spawnThreat(long keyValue, WorldPoint position) {
            ProjectileState state = new ProjectileState(
                    new ProjectileKey(keyValue), THREAT_OWNER, new ComponentKey(900_000L + keyValue),
                    ProjectileTuning.missileDefaults(), Optional.empty(), position, WorldVector.ZERO, 0,
                    LockQuality.NONE, ProjectilePhase.IN_FLIGHT, world.tick(), 1L);
            projectiles.spawn(FakeShipWorld.OVERWORLD, state).orElseThrow();
            return state;
        }

        /** One P3 -> P4 -> P6 tick, settling topology first: mirrors {@code PointDefenseSystemTest.tickShip}. */
        void drainAndTick() {
            for (int attempt = 0; attempt < 1_000; attempt++) {
                var view = topology.published(ship).orElse(null);
                if (view != null && !view.dirty() && !topology.dirty(ship)) {
                    break;
                }
                topology.pumpTopology();
            }
            TickStamp stamp = world.tick();
            pointDefense.declareDemand(handle(), stamp);
            topology.pumpTopology();
            allocation.solve(handle(), stamp);
            pointDefense.solve(handle(), stamp);
        }
    }
}
