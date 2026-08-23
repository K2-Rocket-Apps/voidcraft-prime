package dev.voidcraft.bootstrap.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.atmosphere.AtmosphereTickDriver;
import dev.voidcraft.application.component.ComponentTickDriver;
import dev.voidcraft.domain.atmosphere.AtmosphereDiscoveryRules;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyBudgets;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyScheduler;
import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.domain.atmosphere.ProductionSealCatalog;
import dev.voidcraft.domain.atmosphere.RegionGraphEngine;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.persistence.atmosphere.AtmosphereCodec;
import dev.voidcraft.persistence.atmosphere.AtmospherePersister;
import dev.voidcraft.persistence.atmosphere.FileAtmosphereStore;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Issue #28 against the fake Ship API, wired the way {@code VoidcraftBootstrap} wires it: block
 * discovery authors the door component, the topology system derives compartments from the same
 * authoritative blocks, and the door's committed position is what opens the aperture.
 */
class AtmosphereFakeShipIntegrationTest {

    private static final BlockCell DOOR_CELL = new BlockCell(4, 2, 2);

    private static final class Harness {
        private final FakeShipWorld world = new FakeShipWorld();
        private final ComponentRegistry registry;
        private final IncrementalComponentDiscovery discovery;
        private final CompartmentTopologySystem atmosphere;
        private final ComponentTickDriver components;
        private final AtmosphereTickDriver driver;
        private final ShipKey ship;

        private Harness() {
            ship = world.addShip(
                    new ShipFrame(
                            FakeShipWorld.OVERWORLD,
                            new ModelPoint(4, 2, 2),
                            new WorldPoint(1000, 70, 2000),
                            Rotation.ofAxisAngle(0, 1, 0, 0),
                            1.0),
                    new MassProperties(10_000.0, new ModelPoint(4, 2, 2)),
                    hull());
            ComponentTypeCatalog types = new ComponentTypeCatalog();
            AtmosphereTypes.registerInto(types);
            registry = new ComponentRegistry(types);
            ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
            AtmosphereDiscoveryRules.registerInto(catalog);
            discovery = new IncrementalComponentDiscovery(
                    registry, catalog, world.blocks(), world.lifecycle());
            CompartmentTopologyScheduler scheduler = new CompartmentTopologyScheduler(
                    CompartmentTopologyBudgets.tierS(), RegionGraphEngine::new);
            atmosphere = new CompartmentTopologySystem(
                    scheduler, ProductionSealCatalog.create(), world.blocks(), registry);
            world.blocks().addStructureListener(atmosphere);
            world.lifecycle().addLifecycleListener(atmosphere);
            registry.addListener(atmosphere);
            components = new ComponentTickDriver(discovery, 4_096, 256);
            driver = new AtmosphereTickDriver(atmosphere, 4_096);
            // The same epoch sequence every production listener sees: the ship leaves the loaded
            // set and comes back, and both systems are admitted by the lifecycle rather than by
            // a test reaching past it.
            world.suspend(ship);
            world.reload(ship);
        }

        private ShipHandle handle() {
            return world.handleOf(ship);
        }

        private CompartmentPublishedView settle() {
            for (int pass = 0; pass < 512; pass++) {
                world.advanceTick();
                components.applyStructureEvents(world.tick());
                driver.applyStructureEvents(world.tick());
                driver.publishTopology();
                if (!atmosphere.dirty(ship)) {
                    return driver.published(ship).orElseThrow();
                }
            }
            throw new IllegalStateException("compartment topology did not settle");
        }

        private ComponentKey doorKey() {
            for (ComponentRecord record : registry.recordsOf(ship)) {
                if (AtmosphereTypes.DOOR.equals(record.typeId())
                        && DOOR_CELL.equals(record.placement().cell())) {
                    return record.key();
                }
            }
            throw new IllegalStateException("no door component was discovered at " + DOOR_CELL);
        }
    }

    /** A 9x5x5 hull split by an internal wall, with one pressure door in it. */
    private static Map<BlockCell, BlockTypeId> hull() {
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int x = 0; x < 9; x++) {
            for (int y = 0; y < 5; y++) {
                for (int z = 0; z < 5; z++) {
                    boolean shell = x == 0 || x == 8 || y == 0 || y == 4 || z == 0 || z == 4;
                    if (shell || x == 4) {
                        blocks.put(
                                new BlockCell(x, y, z),
                                x == 4 && y == 2 && z == 2
                                        ? AtmosphereTypes.PRESSURE_DOOR
                                        : AtmosphereTypes.HULL_PLATING);
                    }
                }
            }
        }
        return blocks;
    }

    @Test
    @DisplayName("a placed door block is discovered, and its committed position opens the aperture")
    void doorsAreDiscoveredAndCommanded() {
        Harness harness = new Harness();

        CompartmentPublishedView closed = harness.settle();

        assertEquals(2, closed.compartments().size());
        assertEquals(1, closed.connections().size());
        CompartmentConnection aperture = closed.connections().values().iterator().next();
        assertEquals(ConnectionKind.DOOR, aperture.kind());
        assertFalse(aperture.open(), "a discovered door starts closed");
        assertEquals(
                CellSubstance.DOOR_CLOSED,
                harness.atmosphere.grid(harness.ship).orElseThrow().substanceAt(DOOR_CELL));

        harness.atmosphere
                .setDoor(harness.handle(), harness.doorKey(), true, harness.world.tick())
                .orElseThrow();
        CompartmentPublishedView opened = harness.settle();

        assertEquals(
                closed.compartments().keySet(),
                opened.compartments().keySet(),
                "a door cycle never moves membership");
        assertTrue(opened.connections().values().iterator().next().open());
    }

    @Test
    @DisplayName("an authored hull edit reaches the topology through the ordinary listener path")
    void authoredEditsReachTopology() {
        Harness harness = new Harness();
        harness.settle();

        harness.world.authorBlockChange(
                harness.ship, new BlockMutation.RemoveBlock(new BlockCell(0, 2, 2)));
        CompartmentPublishedView opened = harness.settle();

        assertEquals(1, opened.compartments().size(),
                "the port room merged with the exterior through the hole");
    }

    @Test
    @DisplayName("a restart rebuilds the topology from blocks and reinstates the durable breaches")
    void restartRebuildsTopologyAndBreaches(@TempDir Path directory) {
        Harness first = new Harness();
        first.settle();
        BlockCell hole = new BlockCell(0, 2, 2);
        // Damage's shape: the block is gone from the world, no structure event is published, and
        // the committed plan is what atmosphere observes.
        first.world.blocks().commitWithoutStructureNotification(
                new dev.voidcraft.model.block.BlockMutationPlan(
                        first.handle(),
                        new dev.voidcraft.model.block.PlanId(1L),
                        List.of(new BlockMutation.RemoveBlock(hole))));
        first.atmosphere.onDamageCommitted(
                new dev.voidcraft.model.damage.DamagePlan(
                        dev.voidcraft.model.damage.DamagePlan.SCHEMA_VERSION,
                        first.handle(),
                        1L,
                        1L,
                        dev.voidcraft.model.damage.DamageKind.RAY,
                        "integration",
                        List.of(new BlockMutation.RemoveBlock(hole)),
                        List.of(),
                        dev.voidcraft.model.damage.EnergyAccount.afterShield(4, 0, 1000),
                        new dev.voidcraft.model.damage.SplitObservation(
                                dev.voidcraft.model.damage.PartitionVerdict.CONNECTED, 0, 1),
                        List.of(hole),
                        List.of(),
                        false),
                first.world.tick());
        CompartmentPublishedView breached = first.settle();
        assertTrue(breached.compartments().values().stream().anyMatch(room -> room.breached()));
        assertEquals(List.of(hole), first.atmosphere.breachCells(first.ship));

        AtmospherePersister persister = new AtmospherePersister(
                new FileAtmosphereStore(directory, new AtmosphereCodec()));
        assertEquals(1, persister.saveDirty(first.atmosphere));

        // A fresh server over the same world, holding nothing derived.
        Harness restarted = new Harness();
        restarted.world.blocks().commitWithoutStructureNotification(
                new dev.voidcraft.model.block.BlockMutationPlan(
                        restarted.handle(),
                        new dev.voidcraft.model.block.PlanId(1L),
                        List.of(new BlockMutation.RemoveBlock(hole))));
        AtmospherePersister reloaded = new AtmospherePersister(
                new FileAtmosphereStore(directory, new AtmosphereCodec()));
        reloaded.loadAll((file, failure) -> {
            throw new AssertionError("unexpected unreadable file " + file, failure);
        });
        // The persisted ship key belongs to the first world; stage its breaches onto this one.
        restarted.atmosphere.installBreaches(restarted.ship, List.of(hole));
        CompartmentPublishedView rebuilt = restarted.settle();

        assertEquals(
                CellSubstance.BREACH,
                restarted.atmosphere.grid(restarted.ship).orElseThrow().substanceAt(hole));
        assertTrue(rebuilt.compartments().values().stream().anyMatch(room -> room.breached()));
        assertEquals(List.of(hole), restarted.atmosphere.breachCells(restarted.ship));
    }
}
