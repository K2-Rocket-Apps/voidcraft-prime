package dev.voidcraft.bootstrap.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.atmosphere.AtmosphereTickDriver;
import dev.voidcraft.application.component.ComponentTickDriver;
import dev.voidcraft.domain.atmosphere.AirlockSystem;
import dev.voidcraft.domain.atmosphere.AirlockTuning;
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
import dev.voidcraft.domain.station.AirlockCycleHandler;
import dev.voidcraft.domain.station.AirlockOverrideHandler;
import dev.voidcraft.domain.station.AtmosphereDoorHandler;
import dev.voidcraft.domain.station.StationCommandBus;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.atmosphere.AirlockPhase;
import dev.voidcraft.model.atmosphere.AirlockShipView;
import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.atmosphere.AirlockStatus;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.DecompressionEntityKey;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * An airlock a player built, on a hull a player built, cycled by a crew member at a console.
 *
 * <p>Nothing here is installed by a fixture. The lock, its two doors, its power trunk and its
 * controller are placed blocks that {@link AtmosphereDiscoveryRules} turns into components, the
 * rooms come from the real {@link CompartmentTopologySystem} walking that hull, and the commands
 * arrive through the real {@link StationCommandBus}. That is the difference between "the cycle
 * works" and "the cycle works on a ship somebody could actually make".
 *
 * <p>Two crew members are seated throughout, because the interesting failure is not one player
 * cycling a lock — it is one player cycling a lock while another is standing in it. The second
 * seat holds a Science station: entitled to nothing here, which is exactly what makes it a useful
 * second client.
 */
class AirlockFakeShipIntegrationTest {

    private static final BlockCell INNER_DOOR = new BlockCell(6, 2, 2);
    private static final BlockCell OUTER_DOOR = new BlockCell(8, 2, 2);
    private static final BlockCell CONTROLLER = new BlockCell(7, 2, 1);
    private static final BlockCell LOCK_AIR = new BlockCell(7, 2, 2);
    private static final BlockCell CABIN_AIR = new BlockCell(3, 2, 2);
    private static final StationRole FIRE_TEAM = new StationRole("voidcraft", "fire_team");

    /** Fast enough that a six-cell lock empties in one tick; the rate is proved elsewhere. */
    private static final AirlockTuning FAST =
            new AirlockTuning(500.0, 400.0, 50_000.0, 48, 4, 16, 16);

    @Test
    @DisplayName("a placed airlock cycles a player out to vacuum without venting the cabin")
    void aPlacedAirlockCyclesOutward() {
        Harness harness = new Harness();
        harness.settle();
        double cabinBefore = harness.pressureOf(harness.cabin());
        assertTrue(cabinBefore > 90_000.0, "the cabin starts habitable");

        harness.chief.cycle(harness.controller(), AirlockSide.EXTERIOR);
        assertTrue(harness.runUntil(AirlockPhase.UNLOCKED, 64), "the lock pumps down and unlocks");

        assertTrue(harness.doorOpen(OUTER_DOOR), "the door to space is the one that opened");
        assertFalse(harness.doorOpen(INNER_DOOR), "and the one inward stayed shut");
        assertTrue(harness.pressureOf(harness.cabin()) > cabinBefore * 0.95,
                "getting one person out does not cost the cabin its air");

        assertTrue(harness.runUntil(AirlockPhase.IDLE, 64), "the lock reseals on its own");
        assertFalse(harness.doorOpen(OUTER_DOOR));
    }

    @Test
    @DisplayName("and cycles them back in again, with the lock repressurised first")
    void aPlacedAirlockCyclesInward() {
        Harness harness = new Harness();
        harness.settle();
        harness.chief.cycle(harness.controller(), AirlockSide.EXTERIOR);
        assertTrue(harness.runUntil(AirlockPhase.IDLE, 128));

        harness.chief.cycle(harness.controller(), AirlockSide.INTERIOR);
        assertTrue(harness.runUntil(AirlockPhase.UNLOCKED, 64));

        assertTrue(harness.doorOpen(INNER_DOOR));
        assertFalse(harness.doorOpen(OUTER_DOOR),
                "the hull is closed before the ship is opened to the lock");
        assertTrue(harness.pressureOf(harness.cabin()) > 90_000.0,
                "and the cabin is still breathable afterwards");
    }

    @Test
    @DisplayName("a parked lock holds the ship's own pressure, so its outer door is refused again")
    void aParkedLockIsNotAWayIn() {
        Harness harness = new Harness();
        harness.settle();

        harness.chief.cycle(harness.controller(), AirlockSide.EXTERIOR);
        assertTrue(harness.runUntil(AirlockPhase.IDLE, 256), "the whole cycle, out and back to idle");

        assertTrue(harness.pressureOf(harness.lock()) > 90_000.0,
                "a lock that parked evacuated would leave a door onto space anyone could open: "
                        + harness.pressureOf(harness.lock()) + " Pa");
        CommandAcknowledgement refused =
                harness.chief.door(harness.componentAt(OUTER_DOOR), DoorControlCommand.OPEN);
        assertEquals(StationFaultCode.COMPONENT_UNAVAILABLE, refused.reason().orElseThrow(),
                "and the interlock refuses it exactly as it did before the cycle ran");
        assertFalse(harness.doorOpen(OUTER_DOOR));
    }

    @Test
    @DisplayName("a second crew member who may work doors still cannot work the lock")
    void aSecondClientInTheLockCommandsNothing() {
        Harness harness = new Harness();
        harness.settle();
        // The second seat holds the Damage Control *domain* through a second role the server
        // granted it, and not the exterior entitlement — which is the configuration the
        // entitlement exists for, and the only one in which the refusal means what it says. They
        // are standing in the lock's own air while the first crew member cycles it.
        harness.world.placeActor(harness.ship, harness.fireTeam.operator, LOCK_AIR);

        CommandAcknowledgement refusedCycle =
                harness.fireTeam.cycle(harness.controller(), AirlockSide.EXTERIOR);
        CommandAcknowledgement refusedInward =
                harness.fireTeam.cycle(harness.controller(), AirlockSide.INTERIOR);

        assertEquals(CommandStatus.REJECTED, refusedCycle.status());
        assertEquals(StationFaultCode.NO_PERMISSION, refusedCycle.reason().orElseThrow());
        assertEquals(StationFaultCode.NO_PERMISSION, refusedInward.reason().orElseThrow(),
                "neither half of the walk aboard");
        // Back at their console, because a crew member standing in the lock is out of proximity of
        // their own station and stage 7 refuses them for that instead — which is the right answer
        // and not the one this assertion is about.
        harness.world.placeActor(
                harness.ship, harness.fireTeam.operator, harness.fireTeam.consoleCell);
        assertEquals(
                CommandStatus.APPLIED,
                harness.fireTeam.door(
                                harness.componentAt(INNER_DOOR), DoorControlCommand.CLOSE)
                        .status(),
                "but an ordinary door on the same lease still answers them");

        harness.chief.cycle(harness.controller(), AirlockSide.EXTERIOR);
        assertTrue(harness.runUntil(AirlockPhase.UNLOCKED, 64),
                "and the crew member who does hold the entitlement still cycles the lock");
        assertTrue(harness.runUntil(AirlockPhase.IDLE, 128),
                "which reseals on its own timer, with no second command from anyone");
    }

    @Test
    @DisplayName("the interlock refuses an outer door commanded straight from the station")
    void theStationCannotOpenTheHullDirectly() {
        Harness harness = new Harness();
        harness.settle();

        CommandAcknowledgement refused =
                harness.chief.door(harness.componentAt(OUTER_DOOR), DoorControlCommand.OPEN);

        assertEquals(CommandStatus.REJECTED, refused.status());
        assertEquals(StationFaultCode.COMPONENT_UNAVAILABLE, refused.reason().orElseThrow());
        assertFalse(harness.doorOpen(OUTER_DOOR), "and nothing moved");
    }

    @Test
    @DisplayName("the manual override opens that same door, and the lock really does vent")
    void theOverrideOpensWhatTheInterlockRefused() {
        Harness harness = new Harness();
        harness.settle();
        double lockBefore = harness.pressureOf(harness.lock());
        assertTrue(lockBefore > 90_000.0);

        assertEquals(
                CommandStatus.APPLIED,
                harness.chief.override(harness.componentAt(OUTER_DOOR)).status());
        harness.run(64);

        assertTrue(harness.doorOpen(OUTER_DOOR), "a hand crank opens it");
        assertTrue(harness.pressureOf(harness.lock()) < lockBefore * 0.5,
                "and what the interlock was protecting leaves through the hole");
    }

    @Test
    @DisplayName("an unentitled seat is refused the override too")
    void theOverrideNeedsTheEntitlement() {
        Harness harness = new Harness();
        harness.settle();

        CommandAcknowledgement refused =
                harness.science.override(harness.componentAt(OUTER_DOOR));

        assertEquals(StationFaultCode.NO_PERMISSION, refused.reason().orElseThrow());
        assertFalse(harness.doorOpen(OUTER_DOOR));
    }

    // ---------------------------------------------------------------- harness

    private static final class Harness {

        private final FakeShipWorld world = new FakeShipWorld();
        private final ComponentRegistry registry;
        private final IncrementalComponentDiscovery discovery;
        private final CompartmentTopologySystem atmosphere;
        private final CompartmentAtmosphereSystem gas;
        private final PowerNetworkSystem powerTopology;
        private final PowerAllocationSystem allocation;
        private final DecompressionSystem decompression;
        private final AirlockSystem airlocks;
        private final ComponentTickDriver components;
        private final AtmosphereTickDriver driver;
        private final ShipKey ship;
        private final StationRegistry stations = new StationRegistry();
        private final StationProtocol protocol;
        private final StationCommandBus bus;
        private final Bridge chief;
        private final Bridge science;
        private final Bridge fireTeam;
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
            atmosphere = new CompartmentTopologySystem(
                    new CompartmentTopologyScheduler(
                            CompartmentTopologyBudgets.tierS(), RegionGraphEngine::new),
                    ProductionSealCatalog.create(),
                    world.blocks(),
                    registry);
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
                    registry, atmosphere, atmosphere, gas, allocation, world.state(),
                    new NoEntities(), DecompressionTuning.defaults());
            world.lifecycle().addLifecycleListener(decompression);
            airlocks = new AirlockSystem(
                    registry, atmosphere, gas, allocation, decompression, decompression, FAST,
                    DecompressionTuning.defaults().pressureInterlockThresholdPascals());
            world.lifecycle().addLifecycleListener(airlocks);
            components = new ComponentTickDriver(discovery, 4_096, 256);
            driver = new AtmosphereTickDriver(atmosphere, gas, 4_096);
            world.suspend(ship);
            world.reload(ship);
            protocol = new StationProtocol(
                    stations,
                    StationPolicy.standard(),
                    // A second role the server granted the Damage Control domain and not the
                    // exterior entitlement: doors yes, the hull no.
                    StationPermissions.standard()
                            .with(FIRE_TEAM, Set.of(CommandDomain.DAMAGE_CONTROL)),
                    world.proximity());
            protocol.observe(handle());
            bus = new StationCommandBus(
                    protocol,
                    List.of(
                            StationCommandKinds.ATMOSPHERE_REQUEST_DOOR,
                            StationCommandKinds.ATMOSPHERE_REQUEST_AIRLOCK,
                            StationCommandKinds.ATMOSPHERE_REQUEST_OVERRIDE));
            bus.register(new AtmosphereDoorHandler(registry, decompression));
            bus.register(new AirlockCycleHandler(registry, airlocks));
            bus.register(new AirlockOverrideHandler(registry, decompression));
            bus.start();
            chief = new Bridge(this, StationRoles.DAMAGE_CONTROL, true);
            science = new Bridge(this, StationRoles.SCIENCE, true);
            fireTeam = new Bridge(this, FIRE_TEAM, true);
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

        /** One whole server tick, in the phase order {@code VoidcraftBootstrap} uses. */
        private boolean tick() {
            world.advanceTick();
            components.applyStructureEvents(world.tick());
            driver.applyStructureEvents(world.tick());
            driver.declareLifeSupportDemand(handle(), world.tick());
            decompression.declareBulkheadDemand(handle(), world.tick());
            airlocks.declareDemand(handle(), world.tick());
            driver.publishTopology();
            powerTopology.pumpTopology();
            allocation.solve(handle(), world.tick());
            driver.solveAtmosphere(handle(), world.tick());
            decompression.solve(handle(), world.tick());
            airlocks.solve(handle(), world.tick());
            decompression.commit(handle(), world.tick());
            airlocks.commit(handle(), world.tick());
            return !atmosphere.dirty(ship);
        }

        private void run(int ticks) {
            for (int index = 0; index < ticks; index++) {
                tick();
            }
        }

        private boolean runUntil(AirlockPhase phase, int limit) {
            for (int index = 0; index < limit; index++) {
                tick();
                if (phaseOrNull() == phase) {
                    return true;
                }
            }
            return phaseOrNull() == phase;
        }

        private AirlockPhase phaseOrNull() {
            return airlocks.last(ship)
                    .map(AirlockShipView::airlocks)
                    .flatMap(rows -> rows.stream().findFirst())
                    .map(AirlockStatus::phase)
                    .orElse(null);
        }

        private ComponentKey controller() {
            return componentAt(CONTROLLER);
        }

        private ComponentKey componentAt(BlockCell cell) {
            for (ComponentRecord record : registry.recordsOf(ship)) {
                if (record.placement().cell().equals(cell)) {
                    return record.key();
                }
            }
            throw new IllegalStateException("no component was discovered at " + cell);
        }

        private boolean doorOpen(BlockCell cell) {
            return ((DoorExtension) registry.get(componentAt(cell), ship).orElseThrow()
                    .extension().orElseThrow()).open();
        }

        private CompartmentId lock() {
            return compartmentAt(LOCK_AIR);
        }

        private CompartmentId cabin() {
            return compartmentAt(CABIN_AIR);
        }

        private CompartmentId compartmentAt(BlockCell cell) {
            return driver.published(ship).orElseThrow().lookup().compartmentAt(cell).orElseThrow();
        }

        private double pressureOf(CompartmentId compartment) {
            return gas.status(ship, compartment)
                    .map(CompartmentAtmosphereStatus::pressurePascals)
                    .orElse(0.0);
        }
    }

    /** One crew member's real seat, exactly as the door suite's Bridge builds one. */
    private static final class Bridge {

        private final Harness harness;
        private final ActorKey operator;
        private final SessionKey session;
        private final StationDescriptor station;
        private final BlockCell consoleCell;
        private long sequence;

        private Bridge(Harness harness, StationRole role, boolean withLease) {
            this.harness = harness;
            int seat = harness.seats++;
            long id = 30L + seat;
            this.operator = new ActorKey(id);
            this.session = new SessionKey(id, 1L);
            BlockCell console = new BlockCell(2, 2, 1 + seat);
            this.consoleCell = console;
            harness.world.placeActor(harness.ship, operator, console);
            this.station = harness.stations.bind(
                    harness.ship, role, console, ControlSharing.EXCLUSIVE, harness.world.tick());
            harness.protocol.openSession(
                    session, operator, harness.handle(), station.id(),
                    StationAccessMode.PHYSICAL, harness.world.tick()).orElseThrow();
            if (withLease) {
                harness.protocol.acquire(session, harness.world.tick()).orElseThrow();
            }
        }

        private CommandAcknowledgement cycle(ComponentKey controller, AirlockSide side) {
            return submit(
                    StationCommandKinds.ATMOSPHERE_REQUEST_AIRLOCK,
                    new CommandTarget.OnComponent(controller),
                    new CommandPayload.AirlockCyclePayload(side));
        }

        private CommandAcknowledgement override(ComponentKey door) {
            return submit(
                    StationCommandKinds.ATMOSPHERE_REQUEST_OVERRIDE,
                    new CommandTarget.OnComponent(door),
                    new CommandPayload.AirlockOverridePayload());
        }

        private CommandAcknowledgement door(ComponentKey door, DoorControlCommand request) {
            return submit(
                    StationCommandKinds.ATMOSPHERE_REQUEST_DOOR,
                    new CommandTarget.OnComponent(door),
                    new CommandPayload.DoorControlPayload(request));
        }

        private CommandAcknowledgement submit(
                StationCommandKind kind, CommandTarget target, CommandPayload payload) {
            TickStamp now = harness.world.tick();
            CommandAcknowledgement submitted = harness.bus.submit(
                    new CommandEnvelope(
                            session, ++sequence, kind, harness.handle(), station.id(), target,
                            payload),
                    now);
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
        public boolean bulkheadObstructed(ShipHandle ship, ShipFrame frame, BlockCell cell) {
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

    /**
     * A 9x5x5 hull whose far column is an airlock: a wall at {@code x=6} with a pressure door in
     * it, a second pressure door in the outer shell, a controller bolted beside them, and a power
     * trunk that reaches all three.
     *
     * <p>The conduits sit where a builder would actually run them — through the dividing wall and
     * along the lock's floor — which is why the lock's own volume is six cells rather than nine.
     */
    private static Map<BlockCell, BlockTypeId> hull() {
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int x = 0; x < 9; x++) {
            for (int y = 0; y < 5; y++) {
                for (int z = 0; z < 5; z++) {
                    boolean shell = x == 0 || x == 8 || y == 0 || y == 4 || z == 0 || z == 4;
                    if (shell || x == 6) {
                        blocks.put(new BlockCell(x, y, z), AtmosphereTypes.HULL_PLATING);
                    }
                }
            }
        }
        blocks.put(INNER_DOOR, AtmosphereTypes.PRESSURE_DOOR);
        blocks.put(OUTER_DOOR, AtmosphereTypes.PRESSURE_DOOR);
        blocks.put(CONTROLLER, AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK);
        blocks.put(new BlockCell(4, 1, 2), PowerTypes.GENERATOR_BLOCK);
        blocks.put(new BlockCell(5, 1, 2), PowerTypes.CONDUIT_BLOCK);
        blocks.put(new BlockCell(6, 1, 2), PowerTypes.CONDUIT_BLOCK);
        blocks.put(new BlockCell(7, 1, 2), PowerTypes.CONDUIT_BLOCK);
        blocks.put(new BlockCell(8, 1, 2), PowerTypes.CONDUIT_BLOCK);
        blocks.put(new BlockCell(7, 1, 1), PowerTypes.CONDUIT_BLOCK);
        return blocks;
    }
}
