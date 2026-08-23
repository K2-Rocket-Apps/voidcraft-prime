package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.atmosphere.fixture.HullFixtureWorld;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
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

    ShipHandle handle;

    AtmosphereScenario(ShipKey ship) {
        this(ship, ProductionSealCatalog.create());
    }

    AtmosphereScenario(ShipKey ship, SealCatalog seals) {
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
        world.setExtent(handle.ship(), BlockRegion.between(min, max));
    }

    void admit() {
        system.register(handle, world.tick());
    }

    /** Run P2 and P4 until the mirror is caught up and the topology has published. */
    CompartmentPublishedView settle() {
        for (int pass = 0; pass < 512; pass++) {
            world.advanceTick();
            system.applyStructureEvents(world.tick(), CELL_BUDGET);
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
                Optional.of(new DoorExtension(open)),
                ComponentCause.DISCOVERY,
                world.tick()).orElseThrow();
        return record.key();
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
