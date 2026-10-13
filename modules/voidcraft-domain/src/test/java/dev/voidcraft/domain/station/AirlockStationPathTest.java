package dev.voidcraft.domain.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AirlockCommandPort;
import dev.voidcraft.domain.atmosphere.AirlockExtension;
import dev.voidcraft.domain.atmosphere.AirlockRequestFault;
import dev.voidcraft.domain.atmosphere.AirlockRequestResult;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.DoorCommandPort;
import dev.voidcraft.domain.atmosphere.DoorExtension;
import dev.voidcraft.domain.atmosphere.DoorOverridePort;
import dev.voidcraft.domain.atmosphere.DoorRequestFault;
import dev.voidcraft.domain.atmosphere.DoorRequestResult;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #129's authority: who may cycle a lock, who may open the hull, and who may hand-crank it.
 *
 * <p>The ports here record rather than simulating, for the reason the door suite's do: what the gas
 * and the doors then do is proved against the real systems in {@code AirlockSystemTest}, and what
 * this suite can assert instead is the thing that one cannot — that a refused command reached no
 * subsystem at all, and allocated nothing on the way.
 *
 * <p>The exterior-access entitlement is exercised against a <b>second</b> Damage-Control-domain
 * role rather than against the built-in one, because that is the configuration it exists for: a
 * server that wants another role able to work bulkheads during an emergency grants it the domain
 * and leaves the entitlement alone, and the new role must then close bulkheads and be refused at
 * the outer door.
 */
class AirlockStationPathTest {

    private static final StationRole FIRE_TEAM = new StationRole("voidcraft", "fire_team");
    private static final ActorKey CHIEF = new ActorKey(71);
    private static final ActorKey ENGINEER = new ActorKey(72);
    private static final ActorKey RATING = new ActorKey(73);
    private static final SessionKey CHIEF_SESSION = new SessionKey(710, 1);
    private static final SessionKey ENGINEER_SESSION = new SessionKey(720, 1);
    private static final SessionKey RATING_SESSION = new SessionKey(730, 1);
    private static final BlockCell DAMAGE_CONTROL_CELL = new BlockCell(0, 0, 0);
    private static final BlockCell ENGINE_ROOM_CELL = new BlockCell(0, 0, 20);
    private static final BlockCell FIRE_TEAM_CELL = new BlockCell(0, 0, 40);
    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private ComponentRegistry components;
    private RecordingAirlocks airlocks;
    private RecordingOverrides overrides;
    private RecordingDoors doors;
    private StationRegistry stations;
    private StationProtocol protocol;
    private StationCommandBus bus;
    private StationTestSupport.MovableCrew crew;
    private StationDescriptor damageControl;
    private StationDescriptor engineering;
    private StationDescriptor fireTeam;
    private ShipKey ship;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        AtmosphereTypes.registerInto(catalog);
        components = new ComponentRegistry(catalog);
        airlocks = new RecordingAirlocks();
        overrides = new RecordingOverrides();
        doors = new RecordingDoors();
        ship = new ShipKey(1);

        crew = new StationTestSupport.MovableCrew();
        stations = new StationRegistry();
        // The fire team may work doors and may not open the hull: the table's own extension point,
        // used exactly as StationPermissions documents it.
        StationPermissions permissions = StationPermissions.standard()
                .with(FIRE_TEAM, Set.of(CommandDomain.DAMAGE_CONTROL));
        protocol = new StationProtocol(stations, StationPolicy.standard(), permissions, crew);
        bus = new StationCommandBus(protocol, StationCommandKinds.registered());
        bus.register(new AirlockCycleHandler(components, airlocks));
        bus.register(new AirlockOverrideHandler(components, overrides));
        // The ordinary door kind is registered for real, not stubbed: the entitlement's whole claim
        // is that it narrows the lock and not the domain, and that claim is only checkable with a
        // door command in the same suite.
        bus.register(new AtmosphereDoorHandler(components, doors));
        for (StationCommandKind kind : StationCommandKinds.registered()) {
            if (!kind.equals(StationCommandKinds.ATMOSPHERE_REQUEST_AIRLOCK)
                    && !kind.equals(StationCommandKinds.ATMOSPHERE_REQUEST_OVERRIDE)
                    && !kind.equals(StationCommandKinds.ATMOSPHERE_REQUEST_DOOR)) {
                bus.register(StationTestSupport.unexercised(kind));
            }
        }
        bus.start();

        protocol.observe(handle());
        damageControl = stations.bind(
                ship, StationRoles.DAMAGE_CONTROL, DAMAGE_CONTROL_CELL,
                ControlSharing.EXCLUSIVE, stamp());
        engineering = stations.bind(
                ship, StationRoles.ENGINEERING, ENGINE_ROOM_CELL,
                ControlSharing.EXCLUSIVE, stamp());
        fireTeam = stations.bind(
                ship, FIRE_TEAM, FIRE_TEAM_CELL, ControlSharing.EXCLUSIVE, stamp());
        crew.place(CHIEF, DAMAGE_CONTROL_CELL);
        crew.place(ENGINEER, ENGINE_ROOM_CELL);
        crew.place(RATING, FIRE_TEAM_CELL);
    }

    @Test
    @DisplayName("a seated Damage Control lease holder cycles a lock in both directions")
    void seatedLeaseHolderCyclesBothWays() {
        ComponentKey controller = registerController();
        lease(CHIEF_SESSION, CHIEF, damageControl);

        assertEquals(CommandStatus.APPLIED, submit(cycle(
                CHIEF_SESSION, 1L, damageControl, controller, AirlockSide.INTERIOR)).status());
        assertEquals(CommandStatus.APPLIED, submit(cycle(
                CHIEF_SESSION, 2L, damageControl, controller, AirlockSide.EXTERIOR)).status());

        assertEquals(
                List.of(AirlockSide.INTERIOR, AirlockSide.EXTERIOR),
                airlocks.received.stream().map(Request::side).toList());
    }

    @Test
    @DisplayName("a role with the domain but not the entitlement is refused the outward cycle")
    void withoutTheEntitlementTheOutwardCycleIsRefused() {
        ComponentKey controller = registerController();
        lease(RATING_SESSION, RATING, fireTeam);

        CommandAcknowledgement refused = submit(
                cycle(RATING_SESSION, 1L, fireTeam, controller, AirlockSide.EXTERIOR));

        assertEquals(CommandStatus.REJECTED, refused.status());
        assertEquals(StationFaultCode.NO_PERMISSION, refused.reason().orElseThrow());
        assertTrue(airlocks.received.isEmpty(), "an unentitled cycle reaches no subsystem");
    }

    @Test
    @DisplayName("and the inward one too, because a lock is two halves of one walk aboard")
    void theInwardCycleNeedsItAsWell() {
        ComponentKey controller = registerController();
        lease(RATING_SESSION, RATING, fireTeam);

        CommandAcknowledgement refused = submit(
                cycle(RATING_SESSION, 1L, fireTeam, controller, AirlockSide.INTERIOR));

        assertEquals(StationFaultCode.NO_PERMISSION, refused.reason().orElseThrow());
        assertTrue(airlocks.received.isEmpty(),
                "entitling one half of a cycle entitles the whole walk: open an evacuated lock's "
                        + "outer door, let someone in, shut it, cycle inward");
    }

    @Test
    @DisplayName("but it still works every ordinary door on the ship")
    void theSameRoleStillWorksOrdinaryDoors() {
        ComponentKey door = registerDoor();
        lease(RATING_SESSION, RATING, fireTeam);

        assertEquals(
                CommandStatus.APPLIED,
                submit(doorCommand(RATING_SESSION, 1L, fireTeam, door, DoorControlCommand.CLOSE))
                        .status());
        assertEquals(List.of(door), doors.received,
                "the entitlement narrows the lock, not the Damage Control domain");
    }

    @Test
    @DisplayName("the built-in Damage Control role and the single-seat Conn hold the exterior entitlement")
    void damageControlHoldsTheEntitlement() {
        assertTrue(StationPermissions.standard().mayAccessExterior(StationRoles.DAMAGE_CONTROL));
        // ADR-0125: a one-seat ship's only airlock is worked from her Conn; nobody else aboard could.
        assertTrue(StationPermissions.standard().mayAccessExterior(StationRoles.CONN));
        assertEquals(
                Set.of(StationRoles.DAMAGE_CONTROL, StationRoles.CONN),
                StationPermissions.standard().exteriorAccessRoles());
    }

    @Test
    @DisplayName("an unentitled role is refused every override, whichever door it names")
    void everyOverrideNeedsTheEntitlement() {
        ComponentKey door = registerDoor();
        lease(RATING_SESSION, RATING, fireTeam);

        CommandAcknowledgement refused =
                submit(override(RATING_SESSION, 1L, fireTeam, door));

        assertEquals(StationFaultCode.NO_PERMISSION, refused.reason().orElseThrow());
        assertTrue(overrides.received.isEmpty(), "an unentitled override reaches no subsystem");
    }

    @Test
    @DisplayName("an entitled lease holder's override reaches the hand crank")
    void anEntitledOverrideIsApplied() {
        ComponentKey door = registerDoor();
        lease(CHIEF_SESSION, CHIEF, damageControl);

        assertEquals(
                CommandStatus.APPLIED,
                submit(override(CHIEF_SESSION, 1L, damageControl, door)).status());
        assertEquals(List.of(door), overrides.received);
    }

    @Test
    @DisplayName("an Engineering seat is refused both kinds by domain, one stage earlier")
    void engineeringIsRefusedByDomain() {
        ComponentKey controller = registerController();
        ComponentKey door = registerDoor();
        lease(ENGINEER_SESSION, ENGINEER, engineering);

        assertEquals(
                StationFaultCode.NO_PERMISSION,
                submit(cycle(ENGINEER_SESSION, 1L, engineering, controller, AirlockSide.INTERIOR))
                        .reason()
                        .orElseThrow());
        assertEquals(
                StationFaultCode.NO_PERMISSION,
                submit(override(ENGINEER_SESSION, 2L, engineering, door)).reason().orElseThrow());
        assertTrue(airlocks.received.isEmpty() && overrides.received.isEmpty());
    }

    @Test
    @DisplayName("without a lease the same cycle command is refused and nothing is queued")
    void withoutALeaseTheCycleIsRefused() {
        ComponentKey controller = registerController();
        seat(CHIEF_SESSION, CHIEF, damageControl);

        CommandAcknowledgement refused = submit(
                cycle(CHIEF_SESSION, 1L, damageControl, controller, AirlockSide.INTERIOR));

        assertEquals(StationFaultCode.NO_CONTROL_LEASE, refused.reason().orElseThrow());
        assertTrue(airlocks.received.isEmpty());
    }

    @Test
    @DisplayName("a forged session is not authenticated and allocates no queue")
    void aForgedSessionAllocatesNothing() {
        ComponentKey controller = registerController();
        TickStamp now = stamp();

        CommandAcknowledgement refused = bus.submit(
                cycle(new SessionKey(999, 1), 1L, damageControl, controller, AirlockSide.INTERIOR),
                now);

        assertEquals(StationFaultCode.NOT_AUTHENTICATED, refused.reason().orElseThrow());
        assertEquals(0, bus.queueCount(), "nothing is allocated under an unauthenticated claim");
        assertTrue(airlocks.received.isEmpty());
    }

    @Test
    @DisplayName("a door and a missing component are the same refusal for a cycle")
    void nonControllerTargetsAreTheSameRefusal() {
        ComponentKey door = registerDoor();
        lease(CHIEF_SESSION, CHIEF, damageControl);

        assertEquals(
                StationFaultCode.TARGET_UNAVAILABLE,
                submit(cycle(CHIEF_SESSION, 1L, damageControl, door, AirlockSide.INTERIOR))
                        .reason()
                        .orElseThrow());
        assertEquals(
                StationFaultCode.TARGET_UNAVAILABLE,
                submit(cycle(
                                CHIEF_SESSION,
                                2L,
                                damageControl,
                                new ComponentKey(4_242L),
                                AirlockSide.INTERIOR))
                        .reason()
                        .orElseThrow());
        assertTrue(airlocks.received.isEmpty());
    }

    @Test
    @DisplayName("a controller is not a door, so an override naming one is refused the same way")
    void aControllerIsNotAnOverrideTarget() {
        ComponentKey controller = registerController();
        lease(CHIEF_SESSION, CHIEF, damageControl);

        assertEquals(
                StationFaultCode.TARGET_UNAVAILABLE,
                submit(override(CHIEF_SESSION, 1L, damageControl, controller))
                        .reason()
                        .orElseThrow());
    }

    @Test
    @DisplayName("a payload of the wrong shape for either kind is malformed")
    void malformedPayloadsAreRefused() {
        ComponentKey controller = registerController();
        lease(CHIEF_SESSION, CHIEF, damageControl);
        TickStamp now = stamp();

        CommandAcknowledgement refused = bus.submit(
                new CommandEnvelope(
                        CHIEF_SESSION, 1L, StationCommandKinds.ATMOSPHERE_REQUEST_AIRLOCK,
                        handle(), damageControl.id(), new CommandTarget.OnComponent(controller),
                        new CommandPayload.AirlockOverridePayload()),
                now);

        assertEquals(StationFaultCode.MALFORMED, refused.reason().orElseThrow());
        assertTrue(airlocks.received.isEmpty(), "a malformed envelope reaches no subsystem");
    }

    @Test
    @DisplayName("two cycle requests in one tick are two intentions, not one")
    void twoCyclesInOneTickDoNotCoalesce() {
        ComponentKey controller = registerController();
        lease(CHIEF_SESSION, CHIEF, damageControl);
        TickStamp now = stamp();

        bus.submit(cycle(CHIEF_SESSION, 1L, damageControl, controller, AirlockSide.INTERIOR), now);
        bus.submit(cycle(CHIEF_SESSION, 2L, damageControl, controller, AirlockSide.EXTERIOR), now);
        List<CommandAcknowledgement> drained = bus.drain(now);

        assertEquals(
                List.of(CommandStatus.APPLIED, CommandStatus.APPLIED),
                drained.stream().map(CommandAcknowledgement::status).toList());
        assertEquals(0, bus.collapsedSupersessions(CHIEF_SESSION));
        assertEquals(2, airlocks.received.size());
    }

    @Test
    @DisplayName("each P3 intake refusal is translated to a named station fault")
    void intakeRefusalsAreTranslated() {
        ComponentKey controller = registerController();
        lease(CHIEF_SESSION, CHIEF, damageControl);
        long sequence = 1L;

        for (AirlockRequestFault fault : AirlockRequestFault.values()) {
            airlocks.answer = AirlockRequestResult.refused(fault);
            TickStamp now = stamp();
            bus.submit(
                    cycle(CHIEF_SESSION, sequence++, damageControl, controller,
                            AirlockSide.INTERIOR),
                    now);

            assertEquals(
                    switch (fault) {
                        case SHIP_UNKNOWN, SHIP_NOT_ACTIVE, EPOCH_SUPERSEDED ->
                                StationFaultCode.LIFECYCLE_INVALIDATED;
                        case COMPONENT_UNKNOWN, NOT_AN_AIRLOCK_CONTROLLER ->
                                StationFaultCode.TARGET_UNAVAILABLE;
                        case QUEUE_FULL -> StationFaultCode.INSUFFICIENT_RESOURCE;
                    },
                    bus.drain(now).get(0).reason().orElseThrow(),
                    "intake refusal " + fault);
        }
    }

    @Test
    @DisplayName("the override's own intake refusals are translated too")
    void overrideIntakeRefusalsAreTranslated() {
        ComponentKey door = registerDoor();
        lease(CHIEF_SESSION, CHIEF, damageControl);
        long sequence = 1L;

        for (DoorRequestFault fault : DoorRequestFault.values()) {
            overrides.answer = DoorRequestResult.refused(fault);
            TickStamp now = stamp();
            bus.submit(override(CHIEF_SESSION, sequence++, damageControl, door), now);

            assertEquals(
                    switch (fault) {
                        case SHIP_UNKNOWN, SHIP_NOT_ACTIVE, EPOCH_SUPERSEDED ->
                                StationFaultCode.LIFECYCLE_INVALIDATED;
                        case QUEUE_FULL -> StationFaultCode.INSUFFICIENT_RESOURCE;
                        case COMPONENT_UNKNOWN, NOT_A_DOOR ->
                                StationFaultCode.TARGET_UNAVAILABLE;
                        case AUTOMATIC_REQUIRES_BULKHEAD, TOPOLOGY_UNAVAILABLE,
                                PRESSURE_INTERLOCK -> StationFaultCode.COMPONENT_UNAVAILABLE;
                    },
                    bus.drain(now).get(0).reason().orElseThrow(),
                    "override intake refusal " + fault);
        }
    }

    // ---------------------------------------------------------------- harness

    private CommandAcknowledgement submit(CommandEnvelope envelope) {
        TickStamp now = stamp();
        CommandAcknowledgement accepted = bus.submit(envelope, now);
        if (accepted.status() != CommandStatus.ACCEPTED) {
            return accepted;
        }
        return bus.drain(now).get(0);
    }

    private CommandEnvelope cycle(
            SessionKey session,
            long sequence,
            StationDescriptor station,
            ComponentKey controller,
            AirlockSide side) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.ATMOSPHERE_REQUEST_AIRLOCK, handle(),
                station.id(), new CommandTarget.OnComponent(controller),
                new CommandPayload.AirlockCyclePayload(side));
    }

    private CommandEnvelope doorCommand(
            SessionKey session,
            long sequence,
            StationDescriptor station,
            ComponentKey door,
            DoorControlCommand request) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.ATMOSPHERE_REQUEST_DOOR, handle(),
                station.id(), new CommandTarget.OnComponent(door),
                new CommandPayload.DoorControlPayload(request));
    }

    private CommandEnvelope override(
            SessionKey session, long sequence, StationDescriptor station, ComponentKey door) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.ATMOSPHERE_REQUEST_OVERRIDE, handle(),
                station.id(), new CommandTarget.OnComponent(door),
                new CommandPayload.AirlockOverridePayload());
    }

    private ComponentKey registerController() {
        return register(AtmosphereTypes.AIRLOCK_CONTROLLER, new BlockCell(4, 2, 2),
                AirlockExtension.PARKED);
    }

    private ComponentKey registerDoor() {
        return register(AtmosphereTypes.DOOR, new BlockCell(5, 2, 2), DoorExtension.CLOSED);
    }

    private ComponentKey register(
            ComponentTypeId type, BlockCell cell, ComponentExtension extension) {
        return components.register(
                ship,
                type,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(extension),
                ComponentCause.DISCOVERY,
                stamp()).orElseThrow().key();
    }

    private void seat(SessionKey key, ActorKey actor, StationDescriptor station) {
        protocol.openSession(
                        key, actor, handle(), station.id(), StationAccessMode.PHYSICAL, stamp())
                .orElseThrow();
    }

    private void lease(SessionKey key, ActorKey actor, StationDescriptor station) {
        seat(key, actor, station);
        protocol.acquire(key, stamp()).orElseThrow();
    }

    private ShipHandle handle() {
        return new ShipHandle(ship, ShipEpoch.INITIAL);
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }

    /** What the cycle intake was actually asked for. */
    private record Request(ShipHandle ship, ComponentKey controller, AirlockSide side) {
    }

    /** An {@link AirlockCommandPort} that records rather than cycling, so refusals are visible. */
    private static final class RecordingAirlocks implements AirlockCommandPort {

        private final List<Request> received = new ArrayList<>();
        private AirlockRequestResult answer = AirlockRequestResult.accepted();

        @Override
        public AirlockRequestResult requestCycle(
                ShipHandle ship, ComponentKey controller, AirlockSide side, TickStamp tick) {
            received.add(new Request(ship, controller, side));
            return answer;
        }
    }

    /** A {@link DoorCommandPort} that records rather than moving a door. */
    private static final class RecordingDoors implements DoorCommandPort {

        private final List<ComponentKey> received = new ArrayList<>();

        @Override
        public DoorRequestResult requestDoor(
                ShipHandle ship, ComponentKey door, DoorControlCommand command, TickStamp tick) {
            received.add(door);
            return DoorRequestResult.accepted();
        }
    }

    /** A {@link DoorOverridePort} that records rather than cranking. */
    private static final class RecordingOverrides implements DoorOverridePort {

        private final List<ComponentKey> received = new ArrayList<>();
        private DoorRequestResult answer = DoorRequestResult.accepted();

        @Override
        public DoorRequestResult overrideDoor(
                ShipHandle ship, ComponentKey door, TickStamp tick) {
            received.add(door);
            return answer;
        }
    }
}
