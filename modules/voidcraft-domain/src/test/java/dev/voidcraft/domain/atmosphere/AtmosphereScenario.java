package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.fixture.HullFixtureWorld;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.DoorControlMode;
import dev.voidcraft.model.atmosphere.SealCatalog;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelVector;
import java.util.Optional;

/**
 * One ship wired the way the composition root wires it: a real registry, the production seal
 * table, the region-graph engine behind the scheduler, and the topology system subscribed to the
 * world's structure and component events.
 */
final class AtmosphereScenario {

    static final int CELL_BUDGET = 4_096;

    final HullFixtureWorld world = new HullFixtureWorld();
    final ComponentTypeCatalog types = new ComponentTypeCatalog();
    final ComponentDiscoveryCatalog discovery = new ComponentDiscoveryCatalog();
    final ComponentRegistry registry;
    final CompartmentTopologyScheduler scheduler;
    final CompartmentTopologySystem system;
    final SealCatalog seals;

    ShipHandle handle;
    BlockRegion extent;

    AtmosphereScenario(ShipKey ship) {
        this(ship, ProductionSealCatalog.create());
    }

    AtmosphereScenario(ShipKey ship, SealCatalog seals) {
        this.seals = seals;
        AtmosphereTypes.registerInto(types);
        AtmosphereDiscoveryRules.registerInto(discovery);
        registry = new ComponentRegistry(types);
        scheduler = new CompartmentTopologyScheduler(
                CompartmentTopologyBudgets.tierS(), RegionGraphEngine::new);
        system = new CompartmentTopologySystem(scheduler, seals, world, registry);
        world.addStructureListener(system);
        world.addLifecycleListener(system);
        registry.addListener(system);
        handle = new ShipHandle(ship, ShipEpoch.INITIAL);
    }

    ShipKey ship() {
        return handle.ship();
    }

    void extent(BlockCell min, BlockCell max) {
        extent = BlockRegion.between(min, max);
        world.setExtent(handle.ship(), extent);
    }

    void admit() {
        system.register(handle, world.tick());
    }

    /** Run P2 and P4 until the mirror is caught up and the topology has published. */
    CompartmentPublishedView settle() {
        return settle(CELL_BUDGET);
    }

    /**
     * Settle under an explicit cell budget.
     *
     * <p>A budget smaller than the extent is the only way to reach the multi-pass window where the
     * mirror is behind the world, which is where independent review found four defects that a
     * fixture settling in one pass could not see.
     *
     * @param budget authoritative block samples one P2 call may read
     * @return the settled view
     */
    CompartmentPublishedView settle(int budget) {
        for (int pass = 0; pass < 4_096; pass++) {
            world.advanceTick();
            system.applyStructureEvents(world.tick(), budget);
            system.pumpTopology();
            if (system.pendingCells(handle.ship()) == 0L
                    && !system.wholeShipPending(handle.ship())
                    && !system.dirty(handle.ship())) {
                CompartmentPublishedView view =
                        system.published(handle.ship()).orElseThrow();
                if (!view.dirty()) {
                    return view;
                }
            }
        }
        throw new IllegalStateException("compartment topology did not settle");
    }

    /** Admit a second ship into the same system and world, for split and fleet tests. */
    ShipHandle addShip(ShipKey ship, BlockCell min, BlockCell max) {
        ShipHandle other = new ShipHandle(ship, ShipEpoch.INITIAL);
        world.setExtent(ship, BlockRegion.between(min, max));
        system.register(other, world.tick());
        return other;
    }

    /** Run P2 and P4 until every named ship is caught up. */
    void settleAll(ShipKey... ships) {
        for (int pass = 0; pass < 1_024; pass++) {
            world.advanceTick();
            system.applyStructureEvents(world.tick(), CELL_BUDGET);
            system.pumpTopology();
            boolean settled = true;
            for (ShipKey ship : ships) {
                if (system.dirty(ship)) {
                    settled = false;
                }
            }
            if (settled) {
                return;
            }
        }
        throw new IllegalStateException("compartment topology did not settle for every ship");
    }

    /** Assert one named ship's committed topology equals an offline flood fill of its mirror. */
    void assertMatchesOracle(ShipKey ship) {
        CompartmentGrid mirror = system.grid(ship).orElseThrow();
        FullFloodOracle oracle = new FullFloodOracle();
        oracle.attach(CompartmentGrid.fromSnapshot(mirror.snapshot()));
        oracle.drain(CompartmentTestSupport.BIG_BUDGET);
        assertEquals(
                oracle.checksum(),
                scheduler.checksum(ship).orElseThrow(),
                "production topology diverged from the offline oracle for " + ship);
    }

    /** Register a door component the way incremental discovery would, and return its key. */
    ComponentKey placeDoor(BlockCell cell, boolean open) {
        ComponentRecord record = registry.register(
                handle.ship(),
                AtmosphereTypes.DOOR,
                new ComponentPlacement(cell, new ModelVector(0, 1, 0)),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new DoorExtension(
                        open, open ? DoorControlMode.MANUAL_OPEN : DoorControlMode.MANUAL_CLOSED)),
                ComponentCause.DISCOVERY,
                world.tick()).orElseThrow();
        return record.key();
    }

    /**
     * Assert the mirror agrees with the world it was built from.
     *
     * <p>The oracle comparison floods the <em>same mirror</em> the engine used, so it cannot see a
     * mirror that disagrees with the blocks — a phantom wall, a cell nobody re-read. This closes
     * that gap by classifying the world afresh and comparing cell by cell. A mirror {@code BREACH}
     * over world air is the one legitimate difference: it is the durable identity ADR-0033 D4
     * exists to carry, and it is checked against the ship's own breach set.
     */
    void assertMirrorMatchesWorld() {
        CompartmentGrid mirror = system.grid(handle.ship()).orElseThrow();
        java.util.Set<BlockCell> breaches =
                new java.util.LinkedHashSet<>(system.breachCells(handle.ship()));
        for (int x = extent.min().x(); x <= extent.max().x(); x++) {
            for (int y = extent.min().y(); y <= extent.max().y(); y++) {
                for (int z = extent.min().z(); z <= extent.max().z(); z++) {
                    BlockCell cell = new BlockCell(x, y, z);
                    CellState fromWorld = seals.classify(
                            world.sample(handle, cell).orElseThrow());
                    CellState held = mirror.stateAt(cell);
                    if (held.substance() == CellSubstance.BREACH) {
                        assertEquals(CellSubstance.AIR, fromWorld.substance(),
                                "a breach cell must stand where the world holds no block: " + cell);
                        assertTrue(breaches.contains(cell),
                                "mirror holds an unrecorded breach at " + cell);
                        continue;
                    }
                    if (fromWorld.substance() == CellSubstance.DOOR_CLOSED
                            && held.substance() == CellSubstance.DOOR_OPEN) {
                        assertEquals(fromWorld.bulkhead(), held.bulkhead(),
                                "an opened door keeps its grading at " + cell);
                        continue;
                    }
                    assertEquals(fromWorld, held, "mirror disagrees with the world at " + cell);
                }
            }
        }
    }

    /** Assert the committed topology equals an independent full flood fill of the same mirror. */
    void assertMatchesOracle() {
        CompartmentGrid mirror = system.grid(handle.ship()).orElseThrow();
        FullFloodOracle oracle = new FullFloodOracle();
        oracle.attach(CompartmentGrid.fromSnapshot(mirror.snapshot()));
        oracle.drain(CompartmentTestSupport.BIG_BUDGET);
        assertEquals(
                oracle.checksum(),
                scheduler.checksum(handle.ship()).orElseThrow(),
                "production topology diverged from the offline oracle");
    }
}
