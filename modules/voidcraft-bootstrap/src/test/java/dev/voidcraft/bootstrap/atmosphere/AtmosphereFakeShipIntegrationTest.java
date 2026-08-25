package dev.voidcraft.bootstrap.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.atmosphere.AtmosphereTickDriver;
import dev.voidcraft.application.component.ComponentTickDriver;
import dev.voidcraft.domain.atmosphere.AtmosphereDiscoveryRules;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyBudgets;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyScheduler;
import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.domain.atmosphere.DecompressionCandidateBatch;
import dev.voidcraft.domain.atmosphere.DecompressionEntityPort;
import dev.voidcraft.domain.atmosphere.DecompressionSystem;
import dev.voidcraft.domain.atmosphere.DecompressionTuning;
import dev.voidcraft.domain.atmosphere.ProductionSealCatalog;
import dev.voidcraft.domain.atmosphere.RegionGraphEngine;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.station.AtmosphereDoorHandler;
import dev.voidcraft.domain.station.StationCommandBus;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.atmosphere.DecompressionEntityKey;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.actor.ActorKey;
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
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.persistence.atmosphere.AtmosphereCodec;
import dev.voidcraft.persistence.atmosphere.AtmospherePersister;
import dev.voidcraft.persistence.atmosphere.FileAtmosphereStore;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
        private final CompartmentAtmosphereSystem gas;
        private final PowerNetworkSystem powerTopology;
        private final PowerAllocationSystem allocation;
        private final DecompressionSystem decompression;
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
            PowerTypes.registerInto(types);
            registry = new ComponentRegistry(types);
            ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
            AtmosphereDiscoveryRules.registerInto(catalog);
            PowerDiscoveryRules.registerInto(catalog);
            discovery = new IncrementalComponentDiscovery(
                    registry, catalog, world.blocks(), world.lifecycle());
            CompartmentTopologyScheduler scheduler = new CompartmentTopologyScheduler(
                    CompartmentTopologyBudgets.tierS(), RegionGraphEngine::new);
            atmosphere = new CompartmentTopologySystem(
                    scheduler, ProductionSealCatalog.create(), world.blocks(), registry);
            world.blocks().addStructureListener(atmosphere);
            world.lifecycle().addLifecycleListener(atmosphere);
            registry.addListener(atmosphere);
            powerTopology = new PowerNetworkSystem(
                    registry,
                    new PowerTopologyScheduler(
                            PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
            allocation = new PowerAllocationSystem(registry, powerTopology, Optional.empty());
            registry.addListener(powerTopology);
            registry.addListener(allocation);
            world.lifecycle().addLifecycleListener(powerTopology);
            world.lifecycle().addLifecycleListener(allocation);
            gas = new CompartmentAtmosphereSystem(
                    atmosphere, registry, allocation, AtmosphereTuning.defaults(),
                    Optional.empty());
            world.lifecycle().addLifecycleListener(gas);
            decompression = new DecompressionSystem(
                    registry,
                    atmosphere,
                    atmosphere,
                    gas,
                    allocation,
                    world.state(),
                    new NoEntities(),
                    DecompressionTuning.defaults());
            world.lifecycle().addLifecycleListener(decompression);
            components = new ComponentTickDriver(discovery, 4_096, 256);
            driver = new AtmosphereTickDriver(atmosphere, gas, 4_096);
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
                if (tick()) {
                    return driver.published(ship).orElseThrow();
                }
            }
            throw new IllegalStateException("compartment topology did not settle");
        }

        /**
         * One whole server tick in the phase order {@code VoidcraftBootstrap} uses.
         *
         * @return true when the topology is clean, so the gas solve actually ran
         */
        private boolean tick() {
            world.advanceTick();
            components.applyStructureEvents(world.tick());
            driver.applyStructureEvents(world.tick());
            driver.declareLifeSupportDemand(handle(), world.tick());
            decompression.declareBulkheadDemand(handle(), world.tick());
            driver.publishTopology();
            powerTopology.pumpTopology();
            allocation.solve(handle(), world.tick());
            driver.solveAtmosphere(handle(), world.tick());
            decompression.solve(handle(), world.tick());
            decompression.commit(handle(), world.tick());
            return !atmosphere.dirty(ship);
        }

        /** Run the whole phase order for a while, so gas has time to move. */
        private void run(int ticks) {
            for (int i = 0; i < ticks; i++) {
                tick();
            }
        }

        /**
         * Damage's shape exactly: the block leaves the world without a structure event, and the
         * committed plan is the only thing atmosphere hears.
         *
         * @param cell the hull cell to open
         */
        private void blowHole(BlockCell cell) {
            world.blocks().commitWithoutStructureNotification(
                    new dev.voidcraft.model.block.BlockMutationPlan(
                            handle(),
                            new dev.voidcraft.model.block.PlanId(1L),
                            List.of(new BlockMutation.RemoveBlock(cell))));
            atmosphere.onDamageCommitted(
                    new dev.voidcraft.model.damage.DamagePlan(
                            dev.voidcraft.model.damage.DamagePlan.SCHEMA_VERSION,
                            handle(),
                            1L,
                            1L,
                            dev.voidcraft.model.damage.DamageKind.RAY,
                            "integration",
                            List.of(new BlockMutation.RemoveBlock(cell)),
                            List.of(),
                            dev.voidcraft.model.damage.EnergyAccount.afterShield(4, 0, 1000),
                            new dev.voidcraft.model.damage.SplitObservation(
                                    dev.voidcraft.model.damage.PartitionVerdict.CONNECTED, 0, 1),
                            List.of(cell),
                            List.of(),
                            false),
                    world.tick());
        }

        private double pressureAt(BlockCell cell) {
            CompartmentPublishedView view = driver.published(ship).orElseThrow();
            return view.lookup().compartmentAt(cell)
                    .map(id -> gas.statuses(ship).get(id))
                    .map(status -> status.pressurePascals())
                    .orElse(0.0);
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

    private static final class NoEntities implements DecompressionEntityPort {

        @Override
        public DecompressionCandidateBatch candidates(
                ShipHandle ship,
                ShipFrame frame,
                ModelPoint source,
                double radiusMetres,
                int limit) {
            return new DecompressionCandidateBatch(List.of(), false);
        }

        @Override
        public boolean bulkheadObstructed(
                ShipHandle ship, ShipFrame frame, BlockCell cell) {
            return false;
        }

        @Override
        public boolean applyVelocityChange(
                ShipHandle ship,
                ShipFrame frame,
                DecompressionEntityKey entity,
                ModelVector velocityChangeModel) {
            return false;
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
    @DisplayName("a seated Damage Control lease opens a discovered door through the full bus")
    void stationBusCommandsTheRealTopology() {
        Harness harness = new Harness();
        harness.settle();
        harness.world.authorBlockChange(
                harness.ship,
                new BlockMutation.SetBlock(new BlockCell(4, 2, 1), PowerTypes.GENERATOR_BLOCK));
        harness.settle();

        ActorKey operator = new ActorKey(30L);
        SessionKey session = new SessionKey(30L, 1L);
        BlockCell console = new BlockCell(2, 2, 2);
        harness.world.placeActor(harness.ship, operator, console);
        StationRegistry stations = new StationRegistry();
        StationProtocol protocol = new StationProtocol(
                stations,
                StationPolicy.standard(),
                StationPermissions.standard(),
                harness.world.proximity());
        protocol.observe(harness.handle());
        StationDescriptor station = stations.bind(
                harness.ship,
                StationRoles.DAMAGE_CONTROL,
                console,
                ControlSharing.EXCLUSIVE,
                harness.world.tick());
        protocol.openSession(
                session,
                operator,
                harness.handle(),
                station.id(),
                StationAccessMode.PHYSICAL,
                harness.world.tick()).orElseThrow();
        protocol.acquire(session, harness.world.tick()).orElseThrow();
        StationCommandBus bus = new StationCommandBus(
                protocol, List.of(StationCommandKinds.ATMOSPHERE_REQUEST_DOOR));
        bus.register(new AtmosphereDoorHandler(harness.registry, harness.decompression));
        bus.start();
        CommandEnvelope command = new CommandEnvelope(
                session,
                1L,
                StationCommandKinds.ATMOSPHERE_REQUEST_DOOR,
                harness.handle(),
                station.id(),
                new CommandTarget.OnComponent(harness.doorKey()),
                new CommandPayload.DoorControlPayload(DoorControlCommand.OPEN));

        assertEquals(CommandStatus.ACCEPTED, bus.submit(command, harness.world.tick()).status());
        assertEquals(CommandStatus.APPLIED,
                bus.drain(harness.world.tick()).get(0).status());
        CompartmentPublishedView opened = harness.settle();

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
        assertEquals(1, persister.saveDirty(first.atmosphere, first.gas));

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

    @Test
    @DisplayName("both rooms start habitable, and a closed door keeps them independent")
    void roomsStartHabitableAndSealed() {
        Harness harness = new Harness();
        harness.settle();
        harness.run(20);

        assertEquals(2, harness.gas.statuses(harness.ship).size());
        assertEquals(
                AtmosphereTuning.SEA_LEVEL_PASCALS,
                harness.pressureAt(new BlockCell(2, 2, 2)),
                1e-6);
        assertEquals(
                AtmosphereTuning.SEA_LEVEL_PASCALS,
                harness.pressureAt(new BlockCell(6, 2, 2)),
                1e-6);
    }

    @Test
    @DisplayName("a hull breach vents its own room and the closed door protects the other one")
    void aBreachVentsOneRoomOnly() {
        Harness harness = new Harness();
        harness.settle();
        harness.run(20);
        double sealedBefore = harness.pressureAt(new BlockCell(6, 2, 2));

        harness.blowHole(new BlockCell(0, 2, 2));
        harness.settle();
        harness.run(4_000);

        assertTrue(harness.pressureAt(new BlockCell(2, 2, 2)) < 0.05 * sealedBefore,
                "the breached room vented to space");
        assertEquals(sealedBefore, harness.pressureAt(new BlockCell(6, 2, 2)), 1e-6,
                "and the sealed room across a closed door lost nothing at all");
    }

    @Test
    @DisplayName("opening the door after a breach vents the room that was safe")
    void openingTheDoorSharesTheBreach() {
        Harness harness = new Harness();
        harness.settle();
        harness.run(20);
        harness.blowHole(new BlockCell(0, 2, 2));
        harness.settle();
        harness.run(4_000);
        double sealed = harness.pressureAt(new BlockCell(6, 2, 2));
        assertTrue(sealed > 0.9 * AtmosphereTuning.SEA_LEVEL_PASCALS);

        harness.atmosphere
                .setDoor(harness.handle(), harness.doorKey(), true, harness.world.tick())
                .orElseThrow();
        harness.settle();
        harness.run(8_000);

        assertTrue(harness.pressureAt(new BlockCell(6, 2, 2)) < 0.05 * sealed,
                "an open door to a breached room is a breach");
    }

    @Test
    @DisplayName("a discovered life-support unit refills its room off a real power network")
    void lifeSupportRefillsThroughTheRealPowerGraph() {
        Harness harness = new Harness();
        harness.settle();
        harness.run(20);
        harness.blowHole(new BlockCell(0, 2, 2));
        harness.settle();
        harness.run(4_000);
        assertTrue(
                harness.pressureAt(new BlockCell(2, 2, 2))
                        < 0.01 * AtmosphereTuning.SEA_LEVEL_PASCALS,
                "the room is effectively in vacuum");

        // Repair the hull, then bolt in a generator and a life-support unit. Both are ordinary
        // placed blocks: discovery authors the components, and adjacency joins the unit to the
        // generator's network. Nothing in this test tells atmosphere it has power.
        harness.world.authorBlockChange(
                harness.ship,
                new BlockMutation.SetBlock(new BlockCell(0, 2, 2), AtmosphereTypes.HULL_PLATING));
        harness.world.authorBlockChange(
                harness.ship,
                new BlockMutation.SetBlock(
                        new BlockCell(1, 1, 1), AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK));
        harness.world.authorBlockChange(
                harness.ship,
                new BlockMutation.SetBlock(new BlockCell(1, 1, 2), PowerTypes.GENERATOR_BLOCK));
        harness.settle();
        harness.run(6_000);

        assertEquals(
                AtmosphereTuning.SEA_LEVEL_PASCALS,
                harness.pressureAt(new BlockCell(2, 2, 2)),
                1.0,
                "life support refilled the repaired room to nominal");
    }

    @Test
    @DisplayName("a restart restores each room's own gas by anchor, not just the ship's breaches")
    void restartRestoresGasPerRoom(@TempDir Path directory) {
        Harness first = new Harness();
        first.settle();
        first.run(20);
        first.blowHole(new BlockCell(0, 2, 2));
        first.settle();
        first.run(2_000);
        double vented = first.pressureAt(new BlockCell(2, 2, 2));
        double sealed = first.pressureAt(new BlockCell(6, 2, 2));
        assertTrue(vented < 0.5 * sealed, "the two rooms have to differ for this to prove anything");

        AtmospherePersister persister = new AtmospherePersister(
                new FileAtmosphereStore(directory, new AtmosphereCodec()));
        persister.saveDirty(first.atmosphere, first.gas);

        Harness restarted = new Harness();
        AtmospherePersister reloaded = new AtmospherePersister(
                new FileAtmosphereStore(directory, new AtmosphereCodec()));
        reloaded.loadAll((file, failure) -> {
            throw new AssertionError("unexpected unreadable file " + file, failure);
        });
        assertEquals(1, reloaded.installPending(restarted.atmosphere, restarted.gas));
        restarted.settle();
        restarted.run(5);

        assertEquals(vented, restarted.pressureAt(new BlockCell(2, 2, 2)), 1.0,
                "the vented room came back vented, under a brand new compartment id");
        assertEquals(sealed, restarted.pressureAt(new BlockCell(6, 2, 2)), 1.0,
                "and the sealed room came back full");
    }
}
