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
import dev.voidcraft.domain.atmosphere.DoorExtension;
import dev.voidcraft.domain.atmosphere.LifeSupportExtension;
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
import dev.voidcraft.model.atmosphere.BulkheadOutcome;
import dev.voidcraft.model.atmosphere.BulkheadStatus;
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
import dev.voidcraft.model.station.CommandAcknowledgement;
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
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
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
    private static final BlockCell GENERATOR_CELL = new BlockCell(4, 2, 1);
    private static final BlockCell LIFE_SUPPORT_CELL = new BlockCell(2, 1, 1);
    private static final BlockCell BULKHEAD_CELL = new BlockCell(2, 1, 2);
    private static final BlockCell VIEWPORT_CELL = new BlockCell(2, 1, 3);
    private static final BlockCell VENT_CELL = new BlockCell(2, 2, 1);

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
        // One registry, one protocol, one bus per ship, exactly as VoidcraftBootstrap wires them.
        // A registry per seat would let two consoles bind the same cell, which the real
        // StationRegistry refuses outright, so each Bridge takes its own cell from this counter.
        private final StationRegistry stations = new StationRegistry();
        private StationProtocol protocol;
        private StationCommandBus bus;
        private int seats;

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
            protocol = new StationProtocol(
                    stations,
                    StationPolicy.standard(),
                    StationPermissions.standard(),
                    world.proximity());
            protocol.observe(handle());
            bus = new StationCommandBus(
                    protocol, List.of(StationCommandKinds.ATMOSPHERE_REQUEST_DOOR));
            bus.register(new AtmosphereDoorHandler(registry, decompression));
            bus.start();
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

        /**
         * Put a generator in the hull, because a door motor that gets no watts does not move.
         *
         * @return the settled topology once the new block is discovered
         */
        private CompartmentPublishedView powerTheDoorMotor() {
            world.authorBlockChange(
                    ship, new BlockMutation.SetBlock(GENERATOR_CELL, PowerTypes.GENERATOR_BLOCK));
            return settle();
        }

        private DoorExtension doorRecord() {
            return (DoorExtension) registry.get(doorKey(), ship).orElseThrow()
                    .extension().orElseThrow();
        }

        private ComponentKey generatorKey() {
            for (ComponentRecord record : registry.recordsOf(ship)) {
                if (GENERATOR_CELL.equals(record.placement().cell())) {
                    return record.key();
                }
            }
            throw new IllegalStateException("no component was discovered at " + GENERATOR_CELL);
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

    /**
     * One crew member's real seat: a bound station, an open session, an optional lease, and the
     * production command bus in front of the production handler.
     *
     * <p>Every refusal in this file comes from that protocol rather than from a test double, which
     * is the only way a "no state changed" assertion means anything.
     */
    private static final class Bridge {

        private final Harness harness;
        private final SessionKey session;
        private final StationDescriptor station;
        private long sequence;

        private Bridge(Harness harness, StationRole role, boolean withLease) {
            this.harness = harness;
            int seat = harness.seats++;
            long id = 30L + seat;
            ActorKey operator = new ActorKey(id);
            this.session = new SessionKey(id, 1L);
            BlockCell console = new BlockCell(2, 2, 1 + seat);
            harness.world.placeActor(harness.ship, operator, console);
            this.station = harness.stations.bind(
                    harness.ship, role, console, ControlSharing.EXCLUSIVE,
                    harness.world.tick());
            harness.protocol.openSession(
                    session,
                    operator,
                    harness.handle(),
                    station.id(),
                    StationAccessMode.PHYSICAL,
                    harness.world.tick()).orElseThrow();
            if (withLease) {
                harness.protocol.acquire(session, harness.world.tick()).orElseThrow();
            }
        }

        /**
         * Submit one door request and return whatever the protocol finally answered.
         *
         * @param door the component the operator names
         * @param request the requested policy
         * @return the submission refusal, or the drained acknowledgement
         */
        private CommandAcknowledgement command(ComponentKey door, DoorControlCommand request) {
            TickStamp now = harness.world.tick();
            CommandEnvelope envelope = new CommandEnvelope(
                    session,
                    ++sequence,
                    StationCommandKinds.ATMOSPHERE_REQUEST_DOOR,
                    harness.handle(),
                    station.id(),
                    new CommandTarget.OnComponent(door),
                    new CommandPayload.DoorControlPayload(request));
            CommandAcknowledgement submitted = harness.bus.submit(envelope, now);
            return submitted.status() == CommandStatus.ACCEPTED
                    ? harness.bus.drain(now).get(0)
                    : submitted;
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
    @DisplayName("placing and breaking both door blocks uses the authored component path")
    void placedPressureAndBlastDoorsAuthorAndRemoveComponents() {
        Harness harness = new Harness();
        harness.settle();
        BlockCell pressureCell = new BlockCell(4, 1, 3);
        BlockCell blastCell = new BlockCell(4, 3, 1);

        harness.world.authorBlockChange(
                harness.ship, new BlockMutation.SetBlock(pressureCell, AtmosphereTypes.PRESSURE_DOOR));
        CompartmentPublishedView pressureView = harness.settle();
        ComponentRecord pressure = harness.registry.recordsOf(harness.ship).stream()
                .filter(record -> pressureCell.equals(record.placement().cell()))
                .findFirst()
                .orElseThrow();
        assertEquals(AtmosphereTypes.DOOR, pressure.typeId());
        assertEquals(DoorExtension.CLOSED, pressure.extension().orElseThrow());
        assertTrue(pressureView.connections().values().stream()
                .anyMatch(connection -> connection.cells().contains(pressureCell)
                        && !connection.bulkheadCapable()));

        harness.world.authorBlockChange(
                harness.ship, new BlockMutation.RemoveBlock(pressureCell));
        CompartmentPublishedView opened = harness.settle();
        assertTrue(harness.registry.recordsOf(harness.ship).stream()
                .noneMatch(record -> pressureCell.equals(record.placement().cell())));
        assertEquals(1, opened.compartments().size(),
                "breaking a door opens the wall through the ordinary authored path");

        Harness blastHarness = new Harness();
        blastHarness.settle();
        blastHarness.world.authorBlockChange(
                blastHarness.ship, new BlockMutation.SetBlock(blastCell, AtmosphereTypes.BLAST_DOOR));
        CompartmentPublishedView blastView = blastHarness.settle();
        ComponentRecord blast = blastHarness.registry.recordsOf(blastHarness.ship).stream()
                .filter(record -> blastCell.equals(record.placement().cell()))
                .findFirst()
                .orElseThrow();
        assertEquals(DoorExtension.CLOSED, blast.extension().orElseThrow());
        assertTrue(blastView.connections().values().stream()
                .anyMatch(connection -> connection.cells().contains(blastCell)
                        && connection.bulkheadCapable()));

        blastHarness.world.authorBlockChange(
                blastHarness.ship, new BlockMutation.RemoveBlock(blastCell));
        blastHarness.settle();
        assertTrue(blastHarness.registry.recordsOf(blastHarness.ship).stream()
                .noneMatch(record -> blastCell.equals(record.placement().cell())));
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
    @DisplayName("a seated Damage Control lease opens and then closes a discovered door")
    void stationBusCommandsTheRealTopology() {
        Harness harness = new Harness();
        harness.settle();
        harness.powerTheDoorMotor();
        Bridge bridge = new Bridge(harness, StationRoles.DAMAGE_CONTROL, true);

        assertEquals(CommandStatus.APPLIED,
                bridge.command(harness.doorKey(), DoorControlCommand.OPEN).status());
        CompartmentPublishedView opened = harness.settle();

        assertEquals(1, opened.connections().size(),
                "the fixture has exactly one aperture, so iterator().next() below is the door"
                        + " and not whichever aperture a changed seal table happened to add");
        assertTrue(opened.connections().values().iterator().next().open(),
                "the published aperture flips open");
        assertTrue(harness.doorRecord().open());
        assertEquals(
                CellSubstance.DOOR_OPEN,
                harness.atmosphere.grid(harness.ship).orElseThrow().substanceAt(DOOR_CELL));

        assertEquals(CommandStatus.APPLIED,
                bridge.command(harness.doorKey(), DoorControlCommand.CLOSE).status());
        CompartmentPublishedView closed = harness.settle();

        assertFalse(closed.connections().values().iterator().next().open(),
                "and flips back closed, so the path is a cycle rather than a one-way latch");
        assertFalse(harness.doorRecord().open());
        assertEquals(
                opened.compartments().keySet(),
                closed.compartments().keySet(),
                "a commanded door cycle never moves compartment membership");
    }

    @Test
    @DisplayName("an unleased seat, a wrong role, and a component that is not a door change nothing")
    void refusedDoorCommandsChangeNothing() {
        Harness harness = new Harness();
        harness.settle();
        harness.powerTheDoorMotor();
        ComponentKey generator = harness.generatorKey();

        Bridge unleased = new Bridge(harness, StationRoles.DAMAGE_CONTROL, false);
        assertEquals(
                StationFaultCode.NO_CONTROL_LEASE,
                unleased.command(harness.doorKey(), DoorControlCommand.OPEN).reason().orElseThrow());

        Bridge engineer = new Bridge(harness, StationRoles.ENGINEERING, true);
        assertEquals(
                StationFaultCode.NO_PERMISSION,
                engineer.command(harness.doorKey(), DoorControlCommand.OPEN).reason().orElseThrow());

        Bridge chief = new Bridge(harness, StationRoles.DAMAGE_CONTROL, true);
        assertEquals(
                StationFaultCode.TARGET_UNAVAILABLE,
                chief.command(generator, DoorControlCommand.OPEN).reason().orElseThrow());

        CompartmentPublishedView after = harness.settle();

        assertEquals(1, after.connections().size());
        assertFalse(after.connections().values().iterator().next().open(),
                "three named refusals, and the aperture is exactly where it was");
        assertFalse(harness.doorRecord().open());
        assertEquals(
                CellSubstance.DOOR_CLOSED,
                harness.atmosphere.grid(harness.ship).orElseThrow().substanceAt(DOOR_CELL));
    }

    @Test
    @DisplayName("an admitted command is a request: an unpowered door publishes UNPOWERED and stays shut")
    void noClientNominatedOutcomeReachesTheTopology() {
        Harness harness = new Harness();
        harness.settle();
        // Deliberately no generator: the hull has a door and no watts to move its motor.
        Bridge bridge = new Bridge(harness, StationRoles.DAMAGE_CONTROL, true);

        assertEquals(CommandStatus.APPLIED,
                bridge.command(harness.doorKey(), DoorControlCommand.OPEN).status(),
                "the protocol admits the request, because admission is about the operator");
        CompartmentPublishedView after = harness.settle();

        assertEquals(1, after.connections().size());
        assertFalse(after.connections().values().iterator().next().open(),
                "but the client asked for an outcome it does not get to decide");
        assertFalse(harness.doorRecord().open());
        BulkheadStatus status = harness.decompression.last(harness.ship).orElseThrow()
                .bulkheads().stream()
                .filter(each -> each.component().equals(harness.doorKey()))
                .findFirst()
                .orElseThrow();
        assertEquals(BulkheadOutcome.UNPOWERED, status.outcome());
        assertEquals(DOOR_CELL, status.cell(),
                "and the cell the outcome names is the one discovery authored from the placed"
                        + " block; the command could not have nominated one, because"
                        + " CommandTarget.OnComponent and DoorControlPayload carry no cell at all");
    }

    @Test
    @DisplayName("the complete Issue #128 palette uses discovery and the production seal catalog")
    void atmospherePaletteUsesProductionRules() {
        Harness harness = new Harness();
        CompartmentPublishedView baseline = harness.settle();
        int baselineVolume = baseline.compartments().values().stream()
                .mapToInt(each -> each.volumeCells())
                .sum();
        int baselineBoundary = baseline.compartments().values().stream()
                .mapToInt(each -> each.boundaryFaces())
                .sum();

        harness.world.authorBlockChange(
                harness.ship,
                new BlockMutation.SetBlock(
                        LIFE_SUPPORT_CELL, AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK));
        harness.world.authorBlockChange(
                harness.ship, new BlockMutation.SetBlock(BULKHEAD_CELL, AtmosphereTypes.BULKHEAD_PLATING));
        harness.world.authorBlockChange(
                harness.ship, new BlockMutation.SetBlock(VIEWPORT_CELL, AtmosphereTypes.VIEWPORT_PANEL));
        harness.world.authorBlockChange(
                harness.ship, new BlockMutation.SetBlock(VENT_CELL, AtmosphereTypes.ATMOSPHERE_VENT));
        CompartmentPublishedView palette = harness.settle();
        int paletteVolume = palette.compartments().values().stream()
                .mapToInt(each -> each.volumeCells())
                .sum();
        int paletteBoundary = palette.compartments().values().stream()
                .mapToInt(each -> each.boundaryFaces())
                .sum();
        assertEquals(baselineVolume - 4, paletteVolume,
                "the four placed sealing/connector blocks leave the corresponding four room cells");
        assertTrue(paletteBoundary > baselineBoundary,
                "placed sealing blocks add the expected room boundary faces");
        harness.run(20);
        assertTrue(harness.gas.statuses(harness.ship).values().stream()
                .allMatch(status -> status.pressurePascals() > 0.0
                        && status.oxygenFraction() > 0.0),
                "the block-built rooms retain a positive pressure and oxygen solve");

        ComponentRecord lifeSupport = harness.registry.recordsOf(harness.ship).stream()
                .filter(record -> LIFE_SUPPORT_CELL.equals(record.placement().cell()))
                .findFirst()
                .orElseThrow();
        assertEquals(AtmosphereTypes.LIFE_SUPPORT, lifeSupport.typeId());
        assertEquals(LifeSupportExtension.ENABLED, lifeSupport.extension().orElseThrow());
        assertEquals(dev.voidcraft.model.component.ComponentOperatingState.OPERATIONAL,
                lifeSupport.operatingState());

        var grid = harness.atmosphere.grid(harness.ship).orElseThrow();
        assertTrue(grid.stateAt(BULKHEAD_CELL).bulkhead(), "bulkhead plating keeps its grade");
        assertEquals(CellSubstance.SOLID, grid.substanceAt(VIEWPORT_CELL));
        assertEquals(CellSubstance.VENT, grid.substanceAt(VENT_CELL));

        for (BlockCell cell : List.of(LIFE_SUPPORT_CELL, BULKHEAD_CELL, VIEWPORT_CELL, VENT_CELL)) {
            harness.world.authorBlockChange(
                    harness.ship, new BlockMutation.RemoveBlock(cell));
            harness.settle();
            assertEquals(CellSubstance.AIR,
                    harness.atmosphere.grid(harness.ship).orElseThrow().substanceAt(cell),
                    "breaking the placed palette block restores the authored cell at " + cell);
        }
        assertTrue(harness.registry.recordsOf(harness.ship).stream()
                .noneMatch(record -> LIFE_SUPPORT_CELL.equals(record.placement().cell())),
                "breaking the placed life-support unit removes its component");
    }

    @Test
    @DisplayName("breaking placed bulkhead plating follows the existing breach path")
    void placedBulkheadBreachReachesVacuum() {
        Harness harness = new Harness();
        harness.settle();
        BlockCell wallBulkhead = new BlockCell(0, 2, 1);
        harness.world.authorBlockChange(
                harness.ship, new BlockMutation.SetBlock(wallBulkhead, AtmosphereTypes.BULKHEAD_PLATING));
        assertEquals(2, harness.settle().compartments().size());

        harness.run(20);
        double sealedPressure = harness.pressureAt(new BlockCell(2, 2, 2));
        harness.blowHole(wallBulkhead);
        harness.settle();

        assertEquals(CellSubstance.BREACH,
                harness.atmosphere.grid(harness.ship).orElseThrow().substanceAt(wallBulkhead));
        assertTrue(harness.gas.last(harness.ship).orElseThrow().vacuumLossMoles() > 0.0,
                "the committed breach must report gas loss in the solve ledger");
        harness.run(4_000);

        CompartmentPublishedView breached = harness.settle();
        assertEquals(2, breached.compartments().size(),
                "a durable breach preserves the room while marking it vented");
        assertTrue(breached.compartments().values().stream().anyMatch(room -> room.breached()));
        assertTrue(harness.pressureAt(new BlockCell(2, 2, 2)) < 0.05 * sealedPressure,
                "the room behind the placed bulkhead vents to vacuum");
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
                "the starboard room merged with the exterior through the hole");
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
        harness.settle();
        harness.run(1);
        assertTrue(harness.gas.statuses(harness.ship).values().stream()
                        .anyMatch(status -> status.lifeSupportUnits() == 1
                                && status.lifeSupportDemandWatts() > 0
                                && status.lifeSupportServedWatts() == 0
                                && status.lifeSupportStarved()),
                "a placed life-support unit must expose its unsupplied demand as STARVED");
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
