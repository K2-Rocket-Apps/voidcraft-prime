package dev.voidcraft.adapter.fake.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.lock.DefaultLockQualityProvider;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.projectile.ProjectileSystem;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectilePhase;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Non-reference-VM sanity benchmark for {@link ProjectileSystem#tick} under a large-fleet-engagement
 * density, mirroring {@code IncrementalDiscoveryBenchmarkTest}'s convention in this exact module (a
 * generous wall-clock ceiling assertion, not {@code DamagePipelineBenchmarkTest}'s percentile-report
 * style in {@code voidcraft-domain} — {@link ProjectileSystem} has no {@code DamageWorkBudget}-style
 * bounded-unit concept to assert on instead, since guidance/motion is O(live count) with no
 * truncation notion).
 *
 * <p><b>Density number, chosen and justified rather than guessed:</b> 256 simultaneous live guided
 * rounds across 8 ship pairs (32 rounds per pair) — the brief's own suggested order of magnitude for
 * "a plausible large-fleet engagement size," comfortably under {@link
 * ProjectileRegistry#DEFAULT_CAPACITY} (2048) so the registry's own capacity gate is never the
 * limiting factor being measured, and an order of magnitude above {@code
 * PointDefenseSystem.MAX_THREAT_CANDIDATES} (8) so a single {@code nearWorldPoint} scan elsewhere in
 * this plan would itself saturate against this many threats. Every round uses {@link
 * ProjectileTuning#torpedoDefaults()} (a {@code CONTACT} fuse) against ships with no hull blocks at
 * all, so nothing can ever detonate — this benchmark measures {@code tick}'s guidance/motion cost
 * under load, not damage-pipeline cost (already benchmarked separately by {@code
 * DamagePipelineBenchmarkTest}), and a zero-detonation run keeps every live round contributing the
 * same per-tick cost for the whole measured window rather than the population shrinking over time.
 */
class ProjectileDensityBenchmarkTest {

    private static final int SHIP_PAIRS = 8;
    private static final int PROJECTILES_PER_PAIR = 32;
    private static final int TOTAL_PROJECTILES = SHIP_PAIRS * PROJECTILES_PER_PAIR;
    private static final long MEASURED_TICKS = 30;
    private static final long CEILING_NS = TimeUnit.SECONDS.toNanos(5);

    @Test
    void tickStaysWithinAGenerousWallClockCeilingUnderALargeFleetEngagementDensity() {
        FakeShipWorld world = new FakeShipWorld();
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        ComponentRegistry registry = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        ShieldSystem shields = new ShieldSystem(registry, Optional.empty());
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, topology, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());
        DamageEngine damage = new DamageEngine(
                world.directory(), world.state(), world.blocks(), registry, shields, shieldPower,
                new MaterialCatalog(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()), new BoundedInvalidationQueue(64), Optional.empty());
        ProjectileRegistry projectiles = new ProjectileRegistry(ProjectileRegistry.DEFAULT_CAPACITY);
        ProjectileSystem system = new ProjectileSystem(
                projectiles, new DefaultLockQualityProvider(world.state(), world.directory(), 5000),
                world.state(), world.locator(), world.blocks(), damage, world.directory());

        // Ships spread widely apart (10 km stride) so no pair's claim/proximity math interacts with
        // another pair's, keeping every pair's per-tick cost independent and comparable.
        long keyValue = 1L;
        for (int pair = 0; pair < SHIP_PAIRS; pair++) {
            double baseX = pair * 10_000.0;
            ShipKey owner = world.addShip(
                    new ShipFrame(FakeShipWorld.OVERWORLD, ModelPoint.ORIGIN,
                            new WorldPoint(baseX, 0, 0), Rotation.IDENTITY, 1.0),
                    new MassProperties(1000.0, ModelPoint.ORIGIN), Map.of());
            ShipKey target = world.addShip(
                    new ShipFrame(FakeShipWorld.OVERWORLD, ModelPoint.ORIGIN,
                            new WorldPoint(baseX + 300, 0, 0), Rotation.IDENTITY, 1.0),
                    new MassProperties(1000.0, ModelPoint.ORIGIN), Map.of());
            TargetRef targetRef = new TargetRef(target);
            for (int round = 0; round < PROJECTILES_PER_PAIR; round++) {
                ProjectileState state = new ProjectileState(
                        new ProjectileKey(keyValue++), owner, new ComponentKey(1L),
                        ProjectileTuning.torpedoDefaults(), Optional.of(targetRef),
                        new WorldPoint(baseX, round, 0), WorldVector.ZERO, 0, LockQuality.NONE,
                        ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L);
                projectiles.spawn(FakeShipWorld.OVERWORLD, state).orElseThrow();
            }
        }
        assertEquals(TOTAL_PROJECTILES, projectiles.size(), "the density fixture must actually spawn what it claims");

        List<DamageResult<QueuedDamage>> submitted = new ArrayList<>();
        long[] tickNanos = new long[(int) MEASURED_TICKS];
        long start = System.nanoTime();
        for (long tick = 1; tick <= MEASURED_TICKS; tick++) {
            long tickStart = System.nanoTime();
            shields.bindActiveFrames(world.directory(), world.state(), new TickStamp(tick));
            damage.beginTick(new TickStamp(tick));
            submitted.addAll(system.tick(FakeShipWorld.OVERWORLD, new TickStamp(tick)));
            damage.resolveQueued();
            damage.commitResolved();
            tickNanos[(int) (tick - 1)] = System.nanoTime() - tickStart;
        }
        long totalNs = System.nanoTime() - start;

        assertTrue(submitted.isEmpty(),
                "a CONTACT-fused round against a blockless ship must never detonate in this fixture");
        assertEquals(TOTAL_PROJECTILES, projectiles.size(),
                "every live round must still be live and simulated after " + MEASURED_TICKS + " ticks");
        assertTrue(totalNs < CEILING_NS,
                MEASURED_TICKS + " ticks over " + TOTAL_PROJECTILES + " live rounds took " + totalNs + " ns");

        long[] sorted = tickNanos.clone();
        java.util.Arrays.sort(sorted);
        System.out.println("issue-26-projectile-density liveRounds=" + TOTAL_PROJECTILES
                + " ticks=" + MEASURED_TICKS
                + " totalNs=" + totalNs
                + " perTickMinNs=" + sorted[0]
                + " perTickP50Ns=" + sorted[sorted.length / 2]
                + " perTickMaxNs=" + sorted[sorted.length - 1]);
    }
}
