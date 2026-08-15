package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.helm.PhysicsResultIngestor;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.station.HelmIntentHandler;
import dev.voidcraft.domain.station.HelmLeaseBridge;
import dev.voidcraft.domain.station.StationCommandBus;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Two clients contend for the helm of a real fake-adapter ship, and only the lease holder moves it.
 *
 * <p>This is Issue #18's authority suite against observed motion rather than against a mock. The
 * chain under test is the whole one: envelope → ten validation stages → Helm session → Issue #12
 * allocator → published wrench → the fake world's integrator → observed velocity. A refused
 * command has to leave that velocity alone, which a stubbed handler could never prove.
 *
 * <p>Like Issue #13's fake-adapter suite, this test does not import the tick driver or any
 * projector, so it stays inside the module edges ADR-0002 approves for
 * {@code voidcraft-adapter-fake}.
 */
class StationAuthorityIntegrationTest {

    private static final ModelVector PLUS_Z = new ModelVector(0, 0, 1);
    private static final ActorKey PILOT = new ActorKey(11);
    private static final ActorKey RIVAL = new ActorKey(12);
    private static final ActorKey CAPTAIN = new ActorKey(13);
    private static final SessionKey PILOT_SESSION = new SessionKey(100, 1);
    private static final SessionKey RIVAL_SESSION = new SessionKey(200, 1);
    private static final SessionKey CAPTAIN_CHAIR_SESSION = new SessionKey(300, 1);
    private static final SessionKey CAPTAIN_HELM_SESSION = new SessionKey(301, 1);
    private static final BlockCell HELM_CELL = new BlockCell(8, 6, 8);
    private static final BlockCell CHAIR_CELL = new BlockCell(9, 6, 8);

    private FakeShipWorld world;
    private ShipKey key;
    private ShipHandle ship;
    private ComponentRegistry registry;
    private PropulsionSystem propulsion;
    private HelmSystem helm;
    private PhysicsResultIngestor ingest;
    private StationRegistry stations;
    private StationProtocol protocol;
    private StationCommandBus bus;
    private StationDescriptor helmStation;
    private StationDescriptor captainChair;
    private TickStamp tick = new TickStamp(300);

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        key = world.directory().activeShips().iterator().next().ship();
        ship = world.handleOf(key);
        registry = new ComponentRegistry(ThrusterTypes.catalog());
        propulsion = new PropulsionSystem(registry);
        PropulsionCommands propulsionCommands = new PropulsionCommands(propulsion, registry);
        helm = new HelmSystem(propulsion, propulsionCommands);
        helm.setGains(key, new AssistGains(0.05, 0.4, 0.0, 0.0, 0.0, 0.0, 0.0));
        HelmCommands helmCommands = new HelmCommands(helm);
        ingest = new PhysicsResultIngestor(propulsion);
        registry.addListener(propulsion);
        world.lifecycle().addLifecycleListener(propulsion);
        world.lifecycle().addLifecycleListener(helm);
        world.integratePublishedWrenches(true);

        stations = new StationRegistry();
        protocol = new StationProtocol(
                stations, StationPolicy.standard(), StationPermissions.standard(), world.proximity());
        protocol.observe(ship);
        protocol.addLeaseListener(new HelmLeaseBridge(helmCommands, StationRoles.HELM));
        bus = new StationCommandBus(protocol, List.of(StationCommandKinds.HELM_SET_INTENT));
        bus.register(new HelmIntentHandler(helmCommands));
        bus.start();

        helmStation = stations.bind(key, StationRoles.HELM, HELM_CELL, ControlSharing.EXCLUSIVE, tick);
        captainChair = stations.bind(
                key, StationRoles.CAPTAIN, CHAIR_CELL, ControlSharing.EXCLUSIVE, tick);
        world.placeActor(key, PILOT, HELM_CELL);
        world.placeActor(key, RIVAL, HELM_CELL);
        world.placeActor(key, CAPTAIN, HELM_CELL);

        addThruster(new BlockCell(5, 6, 8));
        addThruster(new BlockCell(10, 6, 8));
        helm.bindActiveShips(world.directory(), world.state());
        propulsion.bindActiveShips(world.directory(), world.state());
        propulsion.publish(world.physics(), world.directory(), nextTick());
        world.simulatePhysicsTick(key);
        ingest.ingest(ship, world.directory(), world.physics());
        ingest.lastAccepted(key).ifPresent(helm::recordKinematics);
    }

    @Test
    @DisplayName("the lease holder moves the ship and the denied client moves nothing")
    void onlyTheLeaseHolderFlies() {
        seat(PILOT_SESSION, PILOT, helmStation);
        seat(RIVAL_SESSION, RIVAL, helmStation);
        protocol.acquire(PILOT_SESSION, tick).orElseThrow();
        assertEquals(
                StationFaultCode.NO_CONTROL_LEASE,
                protocol.acquire(RIVAL_SESSION, tick).fault().orElseThrow().code());

        CommandAcknowledgement denied = flyOneTick(RIVAL_SESSION, 1L);
        assertEquals(StationFaultCode.NO_CONTROL_LEASE, denied.reason().orElseThrow());
        assertEquals(0.0, observedForwardSpeed(), 1.0e-9);

        for (long sequence = 1; sequence <= 6; sequence++) {
            assertEquals(CommandStatus.APPLIED, flyOneTick(PILOT_SESSION, sequence).status());
        }
        assertTrue(
                observedForwardSpeed() > 0.0,
                "the lease holder's stick must reach the allocator and move the ship");
    }

    @Test
    @DisplayName("a captain takeover moves flight control and the old pilot stops flying")
    void takeoverMovesTheStick() {
        seat(PILOT_SESSION, PILOT, helmStation);
        seat(CAPTAIN_CHAIR_SESSION, CAPTAIN, captainChair);
        seat(CAPTAIN_HELM_SESSION, CAPTAIN, helmStation);
        ControlLease pilots = protocol.acquire(PILOT_SESSION, tick).orElseThrow();
        for (long sequence = 1; sequence <= 4; sequence++) {
            flyOneTick(PILOT_SESSION, sequence);
        }
        double afterPilot = observedForwardSpeed();
        assertTrue(afterPilot > 0.0);

        ControlLease taken = protocol.takeOver(CAPTAIN_HELM_SESSION, tick).orElseThrow();
        assertNotEquals(pilots.id(), taken.id());
        assertEquals(taken.id(), helm.tokenOf(key).orElseThrow().id());
        assertEquals(
                StationFaultCode.NO_CONTROL_LEASE,
                flyOneTick(PILOT_SESSION, 5L).reason().orElseThrow());
        assertEquals(CommandStatus.APPLIED, flyOneTick(CAPTAIN_HELM_SESSION, 1L).status());
    }

    @Test
    @DisplayName("disconnect drops the stick; a reconnected incarnation must acquire again")
    void disconnectAndReconnect() {
        seat(PILOT_SESSION, PILOT, helmStation);
        protocol.acquire(PILOT_SESSION, tick).orElseThrow();
        flyOneTick(PILOT_SESSION, 1L);

        protocol.disconnect(PILOT, tick);
        assertTrue(helm.tokenOf(key).isEmpty());

        SessionKey reconnected = PILOT_SESSION.reconnected();
        seat(reconnected, PILOT, helmStation);
        assertEquals(
                StationFaultCode.NO_CONTROL_LEASE,
                flyOneTick(reconnected, 1L).reason().orElseThrow());
        protocol.acquire(reconnected, tick).orElseThrow();
        assertEquals(CommandStatus.APPLIED, flyOneTick(reconnected, 2L).status());
    }

    @Test
    @DisplayName("walking away from the console stops the ship answering that client")
    void walkingAwayEndsControl() {
        seat(PILOT_SESSION, PILOT, helmStation);
        protocol.acquire(PILOT_SESSION, tick).orElseThrow();
        assertEquals(CommandStatus.APPLIED, flyOneTick(PILOT_SESSION, 1L).status());
        world.placeActor(key, PILOT, new BlockCell(80, 6, 8));
        assertEquals(
                StationFaultCode.WRONG_CONTEXT,
                flyOneTick(PILOT_SESSION, 2L).reason().orElseThrow());
    }

    private void seat(SessionKey session, ActorKey actor, StationDescriptor station) {
        protocol.openSession(session, actor, ship, station.id(), StationAccessMode.PHYSICAL, tick)
                .orElseThrow();
    }

    /** Submits one envelope and runs the tick that would have carried it. */
    private CommandAcknowledgement flyOneTick(SessionKey session, long sequence) {
        TickStamp commandTick = nextTick();
        bus.submit(
                new CommandEnvelope(
                        session,
                        sequence,
                        StationCommandKinds.HELM_SET_INTENT,
                        ship,
                        helmStation.id(),
                        CommandTarget.NONE,
                        new CommandPayload.HelmIntentPayload(forwardStick())),
                commandTick);
        CommandAcknowledgement acknowledgement = bus.drain(commandTick).get(0);
        TickStamp solveTick = nextTick();
        helm.bindActiveShips(world.directory(), world.state());
        propulsion.bindActiveShips(world.directory(), world.state());
        helm.solve(world.directory(), solveTick);
        propulsion.solve(world.directory(), solveTick);
        propulsion.commitDemands(solveTick);
        helm.commitAuthority(world.directory(), solveTick);
        propulsion.publish(world.physics(), world.directory(), solveTick);
        world.simulatePhysicsTick(key);
        ingest.ingest(ship, world.directory(), world.physics());
        ingest.lastAccepted(key).ifPresent(helm::recordKinematics);
        return acknowledgement;
    }

    private double observedForwardSpeed() {
        return ingest.lastAccepted(key)
                .map(kinematics -> kinematics.linearVelocityMetresPerSecond().length())
                .orElse(0.0);
    }

    private static HelmIntent forwardStick() {
        return new HelmIntent(
                PLUS_Z, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.NONE, false);
    }

    private void addThruster(BlockCell cell) {
        registry.register(
                key,
                ThrusterTypes.MANEUVERING_THRUSTER,
                new ComponentPlacement(cell, PLUS_Z),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ThrusterExtension(
                        ThrusterTypes.MANEUVERING_THRUSTER,
                        10_000.0,
                        ActuatorControlState.ENABLED,
                        1.0,
                        0.0,
                        Optional.empty())),
                ComponentCause.EXPLICIT_MUTATION,
                tick).orElseThrow();
    }

    private TickStamp nextTick() {
        tick = tick.next();
        return tick;
    }

}
