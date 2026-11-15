package dev.voidcraft.adapter.fake.launcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.launcher.LauncherCommandOrigin;
import dev.voidcraft.domain.launcher.LauncherDiscoveryRules;
import dev.voidcraft.domain.launcher.LauncherMagazineAssociationSystem;
import dev.voidcraft.domain.launcher.LauncherSystem;
import dev.voidcraft.domain.launcher.LauncherTypes;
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
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.launcher.LauncherResult;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #132 end to end through the fake Ship API: a placed launcher mount and magazine become
 * fireable, oriented by facing, and the magazine's launcher association — the design gap ADR-0049
 * documents, since a discovery rule cannot know a real launcher's key at placement time — is
 * exercised over its actual rule: nearest operational launcher on the same ship, including the
 * negative case (no launcher present).
 */
class LauncherPlacementIntegrationTest {

    private static final BlockCell LAUNCHER_CELL = new BlockCell(-10, 8, 0);
    private static final BlockCell NEAR_MAGAZINE_CELL = new BlockCell(-10, 7, 0);
    private static final BlockCell FAR_LAUNCHER_CELL = new BlockCell(-10, 20, 0);

    private FakeShipWorld world;
    private ShipKey key;
    private ComponentRegistry registry;
    private PowerNetworkSystem topology;
    private PowerAllocationSystem allocation;
    private LauncherSystem launchers;
    private LauncherMagazineAssociationSystem magazineAssociation;
    private IncrementalComponentDiscovery discovery;
    private long plan = 700L;

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        key = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        LauncherTypes.registerInto(types);
        registry = new ComponentRegistry(types);
        topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        launchers = new LauncherSystem(registry, allocation, new ProjectileRegistry(), world.state());
        magazineAssociation = new LauncherMagazineAssociationSystem(registry);
        registry.addListener(topology);
        registry.addListener(allocation);
        registry.addListener(magazineAssociation);
        world.lifecycle().addLifecycleListener(topology);
        world.lifecycle().addLifecycleListener(allocation);
        ComponentDiscoveryCatalog rules = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(rules);
        LauncherDiscoveryRules.registerInto(rules);
        discovery = new IncrementalComponentDiscovery(registry, rules, world.blocks(), world.lifecycle());
        world.suspend(key);
        world.reload(key);
        drainDiscovery();
    }

    @Test
    @DisplayName("a launcher mount's forward axis is the face it was placed on, across all six facings")
    void mountForwardAxisAcrossAllSixFacings() {
        for (BlockFacing facing : BlockFacing.values()) {
            place(LAUNCHER_CELL, LauncherTypes.LAUNCHER_MOUNT_BLOCK, facing);
            ComponentRecord mount = onlyLauncherMount();
            assertEquals(new ModelVector(facing.stepX(), facing.stepY(), facing.stepZ()), mount.placement().forward());
            commit(new BlockMutation.RemoveBlock(LAUNCHER_CELL));
            drainDiscovery();
        }
    }

    @Test
    @DisplayName("a launcher mount block with no facing is refused")
    void mountWithNoFacingIsRefused() {
        commit(new BlockMutation.SetBlock(LAUNCHER_CELL, LauncherTypes.LAUNCHER_MOUNT_BLOCK));
        drainDiscovery();

        assertTrue(registry.byCapability(key, LauncherTypes.LAUNCHER_CAPABILITY).isEmpty());
        assertTrue(discovery.refusedSamples(key) > 0);
    }

    @Test
    @DisplayName("negative case: a magazine placed with no launcher on the ship stays unassociated")
    void magazineWithNoLauncherStaysUnassociated() {
        place(NEAR_MAGAZINE_CELL, LauncherTypes.MAGAZINE_BLOCK, null);
        reconcile();

        MagazineExtension extension = onlyMagazineExtension();
        assertEquals(Optional.empty(), extension.feedsLauncher(),
                "no launcher exists on this ship yet; the magazine must not point at nothing real");
    }

    @Test
    @DisplayName("a placed magazine associates with the nearest launcher after reconciliation")
    void magazineAssociatesWithTheNearestLauncher() {
        place(LAUNCHER_CELL, LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.EAST);
        ComponentRecord launcher = onlyLauncherMount();
        place(NEAR_MAGAZINE_CELL, LauncherTypes.MAGAZINE_BLOCK, null);
        reconcile();

        MagazineExtension extension = onlyMagazineExtension();
        assertEquals(Optional.of(launcher.key()), extension.feedsLauncher());
    }

    @Test
    @DisplayName("a magazine picks the nearer of two launchers, not the first one placed")
    void magazinePicksTheNearerLauncher() {
        place(FAR_LAUNCHER_CELL, LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.EAST);
        ComponentRecord far = onlyLauncherMountAt(FAR_LAUNCHER_CELL);
        place(LAUNCHER_CELL, LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.EAST);
        ComponentRecord near = onlyLauncherMountAt(LAUNCHER_CELL);
        place(NEAR_MAGAZINE_CELL, LauncherTypes.MAGAZINE_BLOCK, null);
        reconcile();

        MagazineExtension extension = onlyMagazineExtension();
        assertEquals(Optional.of(near.key()), extension.feedsLauncher());
        assertNotEquals(Optional.of(far.key()), extension.feedsLauncher());
    }

    @Test
    @DisplayName("an exact distance tie breaks toward the lower cell in x, then y, then z")
    void anExactTieBreaksTowardTheLowerCell() {
        BlockCell magazineCell = new BlockCell(-10, 7, 0);
        BlockCell lowerX = new BlockCell(-11, 7, 0);
        BlockCell higherX = new BlockCell(-9, 7, 0);
        place(lowerX, LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.EAST);
        ComponentRecord lower = onlyLauncherMountAt(lowerX);
        place(higherX, LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.EAST);
        place(magazineCell, LauncherTypes.MAGAZINE_BLOCK, null);
        reconcile();

        assertEquals(Optional.of(lower.key()), onlyMagazineExtension().feedsLauncher(),
                "both launchers are exactly one cell from the magazine; the tie must break toward "
                        + "the lower x, not toward whichever was placed first");
    }

    @Test
    @DisplayName("breaking the fed launcher re-associates the magazine with a surviving one")
    void breakingTheFedLauncherReassociates() {
        place(LAUNCHER_CELL, LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.EAST);
        ComponentRecord first = onlyLauncherMountAt(LAUNCHER_CELL);
        place(FAR_LAUNCHER_CELL, LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.EAST);
        ComponentRecord second = onlyLauncherMountAt(FAR_LAUNCHER_CELL);
        place(NEAR_MAGAZINE_CELL, LauncherTypes.MAGAZINE_BLOCK, null);
        reconcile();
        assertEquals(Optional.of(first.key()), onlyMagazineExtension().feedsLauncher());

        commit(new BlockMutation.RemoveBlock(LAUNCHER_CELL));
        drainDiscovery();
        reconcile();

        assertEquals(Optional.of(second.key()), onlyMagazineExtension().feedsLauncher(),
                "a magazine whose launcher was destroyed must re-associate with the surviving one");
    }

    @Test
    @DisplayName("a block-built launcher fed by its associated magazine, beside a reactor core, accepts a real launch")
    void blockBuiltLauncherAndMagazineAcceptARealLaunch() {
        place(LAUNCHER_CELL, LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.EAST);
        ComponentRecord mount = onlyLauncherMount();
        place(NEAR_MAGAZINE_CELL, LauncherTypes.MAGAZINE_BLOCK, null);
        // Issue #239: a tube launches only once it has been served its launch power, so it is built
        // with a placed reactor core beside it (above, clear of its +X bore), as a crew would.
        place(LAUNCHER_CELL.offset(0, 1, 0), PowerTypes.REACTOR_CORE_BLOCK, null);
        reconcile();
        for (int tick = 0; tick < 4; tick++) {
            launchers.declareDemand(world.handleOf(key), world.tick());
            topology.pumpTopology();
            allocation.solve(world.handleOf(key), world.tick());
            launchers.solve(world.handleOf(key), world.tick());
        }

        LauncherResult<Void> result = launchers.requestLaunch(
                LauncherCommandOrigin.SERVER, world.handleOf(key), mount.key(), Optional.of(target()),
                new ModelVector(1, 0, 0), 1L, world.tick());

        assertTrue(result.isAvailable(), () -> "launch refused: " + result.fault());
    }

    @Test
    @DisplayName("a launcher with no magazine feeding it refuses to launch")
    void launcherWithNoMagazineRefusesToLaunch() {
        place(LAUNCHER_CELL, LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.EAST);
        ComponentRecord mount = onlyLauncherMount();
        reconcile();

        LauncherResult<Void> result = launchers.requestLaunch(
                LauncherCommandOrigin.SERVER, world.handleOf(key), mount.key(), Optional.of(target()),
                new ModelVector(1, 0, 0), 1L, world.tick());

        assertFalse(result.isAvailable(), "no magazine feeds this launcher; a launch must be refused");
    }

    @Test
    @DisplayName("breaking a magazine removes its component and its association with it")
    void breakingAMagazineRemovesTheComponent() {
        place(LAUNCHER_CELL, LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.EAST);
        place(NEAR_MAGAZINE_CELL, LauncherTypes.MAGAZINE_BLOCK, null);
        reconcile();
        assertEquals(1, registry.byCapability(key, LauncherTypes.MAGAZINE_CAPABILITY).size());

        commit(new BlockMutation.RemoveBlock(NEAR_MAGAZINE_CELL));
        drainDiscovery();

        assertTrue(registry.byCapability(key, LauncherTypes.MAGAZINE_CAPABILITY).isEmpty());
    }

    @Test
    @DisplayName("an associated magazine's link survives an unload and reload of the ship")
    void associationSurvivesAReload() {
        place(LAUNCHER_CELL, LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.EAST);
        ComponentRecord mount = onlyLauncherMount();
        place(NEAR_MAGAZINE_CELL, LauncherTypes.MAGAZINE_BLOCK, null);
        reconcile();
        assertEquals(Optional.of(mount.key()), onlyMagazineExtension().feedsLauncher());

        world.suspend(key);
        world.reload(key);
        drainDiscovery();

        assertEquals(Optional.of(mount.key()), onlyMagazineExtension().feedsLauncher(),
                "the association is durable component state, so a reload without any placement "
                        + "change must not lose or need to redo it");
    }

    private void reconcile() {
        magazineAssociation.reconcile(world.handleOf(key), world.tick());
    }

    private ComponentRecord onlyLauncherMount() {
        List<ComponentRecord> mounts = registry.byCapability(key, LauncherTypes.LAUNCHER_CAPABILITY);
        assertEquals(1, mounts.size(), "expected exactly one launcher mount, got " + mounts.size());
        return mounts.get(0);
    }

    private ComponentRecord onlyLauncherMountAt(BlockCell cell) {
        return registry.byCapability(key, LauncherTypes.LAUNCHER_CAPABILITY).stream()
                .filter(record -> record.placement().cell().equals(cell))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no launcher mount at " + cell));
    }

    private MagazineExtension onlyMagazineExtension() {
        List<ComponentRecord> magazines = registry.byCapability(key, LauncherTypes.MAGAZINE_CAPABILITY);
        assertEquals(1, magazines.size(), "expected exactly one magazine, got " + magazines.size());
        return (MagazineExtension) magazines.get(0).extension().orElseThrow();
    }

    private static TargetRef target() {
        return new TargetRef(new ShipKey(999L));
    }

    private void place(BlockCell cell, BlockTypeId type, BlockFacing facing) {
        if (facing == null) {
            world.blocks().commit(new BlockMutationPlan(
                            world.handleOf(key), new PlanId(plan++), List.of(new BlockMutation.SetBlock(cell, type))))
                    .orElseThrow();
        } else {
            world.placeOriented(key, cell, type, facing);
        }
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
}
