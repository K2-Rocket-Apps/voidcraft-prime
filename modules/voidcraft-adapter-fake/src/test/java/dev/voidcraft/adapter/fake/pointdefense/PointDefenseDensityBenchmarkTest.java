package dev.voidcraft.adapter.fake.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import dev.voidcraft.model.pointdefense.PointDefenseExtension;
import dev.voidcraft.model.pointdefense.PointDefenseState;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Non-reference-VM sanity benchmark for {@link PointDefenseSystem#engage} under a saturating threat
 * density, mirroring {@code IncrementalDiscoveryBenchmarkTest}'s convention in this exact module (a
 * generous wall-clock ceiling assertion) — see {@code ProjectileDensityBenchmarkTest}'s own javadoc
 * for why this module's benchmarks use that convention rather than {@code
 * DamagePipelineBenchmarkTest}'s bounded-unit style.
 *
 * <p><b>Density number, chosen and justified rather than guessed:</b> 8 ships, one {@code AUTO}
 * mount each, each mount facing exactly {@link PointDefenseSystem#MAX_THREAT_CANDIDATES} (8) live
 * threats simultaneously in range and arc — not an arbitrary round number, but the exact per-mount
 * candidate cap the production code itself enforces ({@code nearWorldPoint} asks for {@code
 * maxMatches + 1}; a ninth in-range threat would instead degrade the mount to {@code
 * REQUEST_TOO_LARGE} for that tick). Sitting exactly at that boundary, times 8 ships (64 live
 * threats total), exercises {@code PointDefenseEngagementMath.selectTarget}'s full O(candidates) scan
 * every tick for every mount at once, with real delivered power (a generator wired adjacent to each
 * mount) so every mount actually attempts its engagement rather than short-circuiting on a power
 * gate — the realistic worst case this system's own MAX_THREAT_CANDIDATES constant was chosen to
 * bound.
 */
class PointDefenseDensityBenchmarkTest {

    private static final ModelVector FORWARD = new ModelVector(0, 0, 1);
    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final int SHIPS = 8;
    private static final int THREATS_PER_SHIP = 8;
    private static final long MEASURED_TICKS = 10;
    private static final long CEILING_NS = TimeUnit.SECONDS.toNanos(5);

    @Test
    void engageStaysWithinAGenerousWallClockCeilingWithEveryMountSaturatedAtItsOwnCandidateCap() {
        FakeShipWorld world = new FakeShipWorld();
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        PointDefenseTypes.registerInto(catalog);
        ComponentRegistry registry = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        ProjectileRegistry projectiles = new ProjectileRegistry(ProjectileRegistry.DEFAULT_CAPACITY);
        PointDefenseSystem pointDefense = new PointDefenseSystem(registry, allocation, projectiles, world.state());
        registry.addListener(topology);
        registry.addListener(allocation);
        world.lifecycle().addLifecycleListener(topology);
        world.lifecycle().addLifecycleListener(allocation);

        List<ShipKey> ships = new ArrayList<>(SHIPS);
        List<ComponentKey> mounts = new ArrayList<>(SHIPS);
        long threatKeyValue = 1L;
        for (int shipIndex = 0; shipIndex < SHIPS; shipIndex++) {
            double baseX = shipIndex * 10_000.0;
            ShipKey ship = world.addShip(
                    new ShipFrame(FakeShipWorld.OVERWORLD, ModelPoint.ORIGIN,
                            new WorldPoint(baseX, 0, 0), Rotation.IDENTITY, 1.0),
                    new MassProperties(1000.0, ModelPoint.ORIGIN), Map.of());
            world.suspend(ship);
            world.reload(ship);
            ComponentRecord mount = registry.register(
                    ship, PointDefenseTypes.MOUNT,
                    new ComponentPlacement(new BlockCell(1, 0, 0), FORWARD),
                    new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                    Optional.of(new PointDefenseExtension(PointDefenseTypes.MOUNT, PointDefenseState.initial())),
                    ComponentCause.FIXTURE, world.tick()).orElseThrow();
            registry.register(
                    ship, PowerTypes.GENERATOR,
                    // Adjacent to the mount's own cell: see ProjectileDensityBenchmarkTest's sibling
                    // finding on why an unrelated cell would never join this mount's power network.
                    new ComponentPlacement(new BlockCell(1, 1, 0), UP),
                    new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                    Optional.of(new PowerLinkExtension(PowerTypes.GENERATOR, 1000, 16, true)),
                    ComponentCause.FIXTURE, world.tick()).orElseThrow();
            ships.add(ship);
            mounts.add(mount.key());

            drain(topology, ship);
            for (int threatIndex = 0; threatIndex < THREATS_PER_SHIP; threatIndex++) {
                WorldPoint position = new WorldPoint(baseX, 0, 10 + threatIndex * 5);
                ProjectileState threat = new ProjectileState(
                        new ProjectileKey(threatKeyValue++), new ShipKey(900_000L + shipIndex),
                        new ComponentKey(1L), ProjectileTuning.missileDefaults(), Optional.empty(), position,
                        WorldVector.ZERO, 0, LockQuality.NONE, ProjectilePhase.IN_FLIGHT, world.tick(), 1L);
                projectiles.spawn(FakeShipWorld.OVERWORLD, threat).orElseThrow();
            }
        }
        assertEquals(SHIPS * THREATS_PER_SHIP, projectiles.size());

        List<PointDefenseEngagementOutcome> allOutcomes = new ArrayList<>();
        long[] tickNanos = new long[(int) MEASURED_TICKS];
        long start = System.nanoTime();
        for (long tick = 1; tick <= MEASURED_TICKS; tick++) {
            long tickStart = System.nanoTime();
            TickStamp stamp = new TickStamp(tick);
            for (ShipKey ship : ships) {
                ShipHandle handle = world.handleOf(ship);
                pointDefense.declareDemand(handle, stamp);
                topology.pumpTopology();
                allocation.solve(handle, stamp);
                pointDefense.solve(handle, stamp);
                allOutcomes.addAll(pointDefense.engage(handle, stamp));
            }
            tickNanos[(int) (tick - 1)] = System.nanoTime() - tickStart;
        }
        long totalNs = System.nanoTime() - start;

        assertEquals(SHIPS * MEASURED_TICKS, allOutcomes.size(),
                "exactly one engagement decision per mount per tick, per Task 11's one-per-tick design");
        for (ComponentKey mount : mounts) {
            long forThisMount = allOutcomes.stream().filter(outcome -> outcome.mount().equals(mount)).count();
            assertEquals(MEASURED_TICKS, forThisMount, "every mount must be considered exactly once per tick");
        }
        assertTrue(totalNs < CEILING_NS,
                MEASURED_TICKS + " ticks over " + SHIPS + " saturated mounts took " + totalNs + " ns");

        long[] sorted = tickNanos.clone();
        java.util.Arrays.sort(sorted);
        System.out.println("issue-26-pointdefense-density ships=" + SHIPS
                + " threatsPerShip=" + THREATS_PER_SHIP
                + " ticks=" + MEASURED_TICKS
                + " totalNs=" + totalNs
                + " perTickMinNs=" + sorted[0]
                + " perTickP50Ns=" + sorted[sorted.length / 2]
                + " perTickMaxNs=" + sorted[sorted.length - 1]);
    }

    private static void drain(PowerNetworkSystem topology, ShipKey ship) {
        for (int attempt = 0; attempt < 1_000; attempt++) {
            var view = topology.published(ship).orElse(null);
            if (view != null && !view.dirty() && !topology.dirty(ship)) {
                return;
            }
            topology.pumpTopology();
        }
        throw new IllegalStateException("topology did not settle for " + ship);
    }
}
