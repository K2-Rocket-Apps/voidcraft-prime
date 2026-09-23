package dev.voidcraft.adapter.fake.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.pointdefense.PointDefenseDiscoveryRules;
import dev.voidcraft.domain.pointdefense.PointDefenseEngagementOutcome;
import dev.voidcraft.domain.pointdefense.PointDefenseSystem;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.pointdefense.PointDefenseExtension;
import dev.voidcraft.model.pointdefense.PointDefenseState;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectilePhase;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #132 end to end through the fake Ship API: a placed point-defense mount is oriented by its
 * facing, powers up beside a conduit exactly like a fixture-installed one, and engages an incoming
 * projectile through the unmodified {@code PointDefenseSystem}.
 */
class PointDefensePlacementIntegrationTest {

    private static final BlockCell MOUNT_CELL = new BlockCell(-10, 8, 0);
    private static final ShipKey THREAT_OWNER = new ShipKey(999L);

    private FakeShipWorld world;
    private ShipKey key;
    private ComponentRegistry registry;
    private PowerNetworkSystem topology;
    private PowerAllocationSystem allocation;
    private ProjectileRegistry projectiles;
    private PointDefenseSystem pointDefense;
    private IncrementalComponentDiscovery discovery;
    private long plan = 800L;

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        key = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        PointDefenseTypes.registerInto(types);
        registry = new ComponentRegistry(types);
        topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        projectiles = new ProjectileRegistry();
        pointDefense = new PointDefenseSystem(registry, allocation, projectiles, world.state());
        registry.addListener(topology);
        registry.addListener(allocation);
        world.lifecycle().addLifecycleListener(topology);
        world.lifecycle().addLifecycleListener(allocation);
        ComponentDiscoveryCatalog rules = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(rules);
        PointDefenseDiscoveryRules.registerInto(rules);
        discovery = new IncrementalComponentDiscovery(registry, rules, world.blocks(), world.lifecycle());
        world.suspend(key);
        world.reload(key);
        drainDiscovery();
    }

    @Test
    @DisplayName("a mount's forward axis is the face it was placed on, across all six facings")
    void forwardAxisAcrossAllSixFacings() {
        for (BlockFacing facing : BlockFacing.values()) {
            place(facing);
            ComponentRecord mount = onlyMount();
            assertEquals(new ModelVector(facing.stepX(), facing.stepY(), facing.stepZ()), mount.placement().forward());
            commit(new BlockMutation.RemoveBlock(MOUNT_CELL));
            drainDiscovery();
        }
    }

    @Test
    @DisplayName("a mount block with no facing is refused")
    void mountWithNoFacingIsRefused() {
        commit(new BlockMutation.SetBlock(MOUNT_CELL, PointDefenseTypes.MOUNT_BLOCK));
        drainDiscovery();

        assertTrue(registry.byCapability(key, PointDefenseTypes.CAPABILITY).isEmpty());
        assertTrue(discovery.refusedSamples(key) > 0);
    }

    @Test
    @DisplayName("a placed mount beside a conduit is powered, matching a fixture-installed one")
    void powerFollowsAdjacencyForPlacedMounts() {
        place(BlockFacing.EAST);
        commit(new BlockMutation.SetBlock(MOUNT_CELL.offset(0, 1, 0), PowerTypes.REACTOR_CORE_BLOCK));
        drainDiscovery();
        drainTopology();
        var tick = world.tick();
        pointDefense.declareDemand(world.handleOf(key), tick);

        var view = allocation.solve(world.handleOf(key), tick).orElseThrow();
        assertEquals(1.0, view.attachedFraction(onlyMount().key()).orElseThrow(),
                "a mount bolted beside a conduit-adjacent generator must be fully powered");
    }

    @Test
    @DisplayName("a block-built point-defense mount engages an incoming projectile")
    void blockBuiltMountEngagesAnIncomingProjectile() {
        place(BlockFacing.EAST);
        commit(new BlockMutation.SetBlock(MOUNT_CELL.offset(0, 1, 0), PowerTypes.REACTOR_CORE_BLOCK));
        drainDiscovery();
        ComponentRecord mount = onlyMount();
        var tick = world.tick();
        pointDefense.declareDemand(world.handleOf(key), tick);
        drainTopology();
        allocation.solve(world.handleOf(key), tick);
        pointDefense.solve(world.handleOf(key), tick);

        WorldPoint mountWorld = mount.placement().toWorld(world.frameOf(key));
        WorldVector mountForward = mount.placement().forwardInWorld(world.frameOf(key));
        spawnThreat(mountWorld.plus(mountForward.scaled(10)));

        List<PointDefenseEngagementOutcome> outcomes = pointDefense.engage(world.handleOf(key), world.tick());

        assertEquals(1, outcomes.size());
        assertEquals(mount.key(), outcomes.get(0).mount());
        assertTrue(outcomes.get(0).engaged().isPresent(),
                "a block-built, powered mount with a threat in range must engage it, "
                        + "exactly as a fixture-installed one would");
    }

    @Test
    @DisplayName("breaking a mount removes its component and stops it engaging")
    void breakingRemovesTheMount() {
        place(BlockFacing.EAST);
        ComponentRecord mount = onlyMount();

        commit(new BlockMutation.RemoveBlock(MOUNT_CELL));
        drainDiscovery();

        assertTrue(registry.byCapability(key, PointDefenseTypes.CAPABILITY).isEmpty());
        assertTrue(registry.get(mount.key(), key).isAvailable() == false,
                "the broken mount's component must no longer resolve");
    }

    @Test
    @DisplayName("a placed mount's mode survives an unload and reload of the ship")
    void placedMountSurvivesAReload() {
        place(BlockFacing.WEST);
        ComponentRecord before = onlyMount();

        world.suspend(key);
        world.reload(key);
        drainDiscovery();

        ComponentRecord after = onlyMount();
        assertEquals(before.key(), after.key());
        assertEquals(before.placement(), after.placement());
        PointDefenseExtension extension = (PointDefenseExtension) after.extension().orElseThrow();
        assertEquals(PointDefenseState.initial(), extension.state());
    }

    private void spawnThreat(WorldPoint position) {
        ProjectileState threat = new ProjectileState(
                new ProjectileKey(1L),
                THREAT_OWNER,
                new ComponentKey(900_001L),
                ProjectileTuning.missileDefaults(),
                Optional.empty(),
                position,
                WorldVector.ZERO,
                0,
                LockQuality.NONE,
                ProjectilePhase.IN_FLIGHT,
                world.tick(),
                1L);
        projectiles.spawn(world.frameOf(key).dimension(), threat).orElseThrow();
    }

    private ComponentRecord onlyMount() {
        List<ComponentRecord> mounts = registry.byCapability(key, PointDefenseTypes.CAPABILITY);
        assertEquals(1, mounts.size(), "expected exactly one mount, got " + mounts.size());
        return mounts.get(0);
    }

    private void place(BlockFacing facing) {
        world.placeOriented(key, MOUNT_CELL, PointDefenseTypes.MOUNT_BLOCK, facing);
        drainDiscovery();
    }

    private void commit(BlockMutation... mutations) {
        world.blocks().commit(new BlockMutationPlan(world.handleOf(key), new PlanId(plan++), List.of(mutations)))
                .orElseThrow();
    }

    private int drainDiscovery() {
        int passes = 0;
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 64);
            if (++passes > 10_000) {
                throw new AssertionError("discovery did not converge");
            }
        }
        return passes;
    }

    private void drainTopology() {
        for (int attempt = 0; attempt < 1_000; attempt++) {
            var view = topology.published(key).orElse(null);
            if (view != null && !view.dirty() && !topology.dirty(key)) {
                return;
            }
            topology.pumpTopology();
        }
        throw new IllegalStateException("topology did not settle for " + key);
    }
}
