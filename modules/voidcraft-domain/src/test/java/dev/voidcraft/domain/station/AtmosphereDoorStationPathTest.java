package dev.voidcraft.domain.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.DoorCommandPort;
import dev.voidcraft.domain.atmosphere.DoorExtension;
import dev.voidcraft.domain.atmosphere.DoorRequestFault;
import dev.voidcraft.domain.atmosphere.DoorRequestResult;
import dev.voidcraft.domain.atmosphere.LifeSupportExtension;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.station.CommandAcknowledgement;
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
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #100: {@code voidcraft:atmosphere.request_door} really moves through the shared station
 * path — admission, role, lease, shape, target, and the ACTION disposition.
 *
 * <p>Issue #28 made a door's position authoritative component state and left
 * {@code CompartmentTopologySystem.setDoor} with no production caller; Issue #30 built the P3/P6/P8
 * machinery behind {@link DoorCommandPort}. This suite is the gate in front of it: it proves that a
 * crew member's throw is admitted only when the protocol says so, and that every refusal names a
 * fault and reaches no subsystem at all.
 *
 * <p>The port here is a recorder rather than the real {@code DecompressionSystem}. That is the
 * point of the split: what happens to the gas, the motor watts, and the published connection is
 * proved end to end against a fake ship in {@code AtmosphereFakeShipIntegrationTest}, while this
 * suite can assert the thing that test cannot — that a refused command never reached the subsystem
 * in the first place.
 */
class AtmosphereDoorStationPathTest {

    private static final ActorKey CHIEF = new ActorKey(71);
    private static final ActorKey ENGINEER = new ActorKey(72);
    private static final SessionKey CHIEF_SESSION = new SessionKey(710, 1);
    private static final SessionKey ENGINEER_SESSION = new SessionKey(720, 1);
    private static final BlockCell DAMAGE_CONTROL_CELL = new BlockCell(0, 0, 0);
    private static final BlockCell ENGINE_ROOM_CELL = new BlockCell(0, 0, 20);
    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private ComponentRegistry components;
    private RecordingDoors doors;
    private StationRegistry stations;
    private StationProtocol protocol;
    private StationCommandBus bus;
    private StationTestSupport.MovableCrew crew;
    private StationDescriptor damageControl;
    private StationDescriptor engineering;
    private ShipKey ship;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        AtmosphereTypes.registerInto(catalog);
        components = new ComponentRegistry(catalog);
        doors = new RecordingDoors();
        ship = new ShipKey(1);

        crew = new StationTestSupport.MovableCrew();
        stations = new StationRegistry();
        protocol = new StationProtocol(
                stations, StationPolicy.standard(), StationPermissions.standard(), crew);
        bus = new StationCommandBus(protocol, StationCommandKinds.registered());
        bus.register(new AtmosphereDoorHandler(components, doors));
        // Every other declared kind belongs to a subsystem this suite never wires and never
        // submits to; start()'s "every declared kind has a handler" invariant still needs one
        // registered for each, exactly as the neighbouring handler suites do.
        for (StationCommandKind kind : StationCommandKinds.registered()) {
            if (!kind.equals(StationCommandKinds.ATMOSPHERE_REQUEST_DOOR)) {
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
        crew.place(CHIEF, DAMAGE_CONTROL_CELL);
        crew.place(ENGINEER, ENGINE_ROOM_CELL);
    }

    @Test
    @DisplayName("a seated Damage Control lease holder opens and then closes a door")
    void seatedLeaseHolderOpensAndCloses() {
        ComponentKey door = registerDoor(new BlockCell(4, 2, 2));
        seat(CHIEF_SESSION, CHIEF, damageControl);
        protocol.acquire(CHIEF_SESSION, stamp()).orElseThrow();

        TickStamp opening = stamp();
        assertEquals(
                CommandStatus.ACCEPTED,
                bus.submit(doorEnvelope(CHIEF_SESSION, 1L, door, DoorControlCommand.OPEN), opening)
                        .status());
        assertEquals(CommandStatus.APPLIED, bus.drain(opening).get(0).status());

        TickStamp closing = stamp();
        assertEquals(
                CommandStatus.ACCEPTED,
                bus.submit(doorEnvelope(CHIEF_SESSION, 2L, door, DoorControlCommand.CLOSE), closing)
                        .status());
        assertEquals(CommandStatus.APPLIED, bus.drain(closing).get(0).status());

        assertEquals(
                List.of(
                        new Request(handle(), door, DoorControlCommand.OPEN, opening),
                        new Request(handle(), door, DoorControlCommand.CLOSE, closing)),
                doors.received,
                "the subsystem sees the commanding ship, the resolved door, the request, and the"
                        + " server's own tick — and nothing the client nominated beyond the key");
    }

    @Test
    @DisplayName("two door throws in one tick are two intentions, not one superseded by the other")
    void twoThrowsInOneTickDoNotCoalesce() {
        ComponentKey door = registerDoor(new BlockCell(4, 2, 2));
        seat(CHIEF_SESSION, CHIEF, damageControl);
        protocol.acquire(CHIEF_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();

        bus.submit(doorEnvelope(CHIEF_SESSION, 1L, door, DoorControlCommand.OPEN), now);
        bus.submit(doorEnvelope(CHIEF_SESSION, 2L, door, DoorControlCommand.CLOSE), now);

        List<CommandStatus> statuses = bus.drain(now).stream()
                .map(acknowledgement -> acknowledgement.status())
                .toList();

        // This is the load-bearing assertion, and it is the one that moves: flipping the kind to
        // DESIRED_STATE turns it into [SUPERSEDED, APPLIED]. The supersession counter below does
        // not move, because StationPolicy.standard() retains 16 supersession records and a single
        // one is recorded rather than collapsed — so it is a secondary check that nothing was
        // silently dropped under the cap, not proof of the disposition.
        assertEquals(List.of(CommandStatus.APPLIED, CommandStatus.APPLIED), statuses);
        assertEquals(
                0L,
                bus.collapsedSupersessions(CHIEF_SESSION),
                "and nothing was collapsed out of the retained supersession records either");
        assertEquals(
                List.of(DoorControlCommand.OPEN, DoorControlCommand.CLOSE),
                doors.received.stream().map(request -> request.command()).toList(),
                "and both reach the subsystem in submitted sequence order");
    }

    @Test
    @DisplayName("a payload of the wrong shape for atmosphere.request_door is malformed")
    void malformedPayloadIsRefused() {
        ComponentKey door = registerDoor(new BlockCell(4, 2, 2));
        seat(CHIEF_SESSION, CHIEF, damageControl);
        protocol.acquire(CHIEF_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        CommandEnvelope wrong = new CommandEnvelope(
                CHIEF_SESSION, 1L, StationCommandKinds.ATMOSPHERE_REQUEST_DOOR, handle(),
                damageControl.id(), new CommandTarget.OnComponent(door),
                new CommandPayload.BreakerPayload(true));

        assertEquals(StationFaultCode.MALFORMED, bus.submit(wrong, now).reason().orElseThrow());
        assertTrue(doors.received.isEmpty(), "a malformed envelope reaches no subsystem");
    }

    @Test
    @DisplayName("a door request that names no component is malformed")
    void malformedTargetIsRefused() {
        registerDoor(new BlockCell(4, 2, 2));
        seat(CHIEF_SESSION, CHIEF, damageControl);
        protocol.acquire(CHIEF_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        CommandEnvelope wrong = new CommandEnvelope(
                CHIEF_SESSION, 1L, StationCommandKinds.ATMOSPHERE_REQUEST_DOOR, handle(),
                damageControl.id(), CommandTarget.NONE,
                new CommandPayload.DoorControlPayload(DoorControlCommand.OPEN));

        assertEquals(StationFaultCode.MALFORMED, bus.submit(wrong, now).reason().orElseThrow());
        assertTrue(doors.received.isEmpty(), "a malformed envelope reaches no subsystem");
    }

    @Test
    @DisplayName("an Engineering seat is refused a door command by domain")
    void engineeringCannotCommandADoor() {
        ComponentKey door = registerDoor(new BlockCell(4, 2, 2));
        seat(ENGINEER_SESSION, ENGINEER, engineering);
        protocol.acquire(ENGINEER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();

        bus.submit(
                doorEnvelope(ENGINEER_SESSION, 1L, engineering, door, DoorControlCommand.OPEN),
                now);

        assertEquals(
                StationFaultCode.NO_PERMISSION, bus.drain(now).get(0).reason().orElseThrow());
        assertTrue(doors.received.isEmpty(), "a role refusal reaches no subsystem");
    }

    @Test
    @DisplayName("without a lease the same door command is refused")
    void withoutLeaseTheDoorCommandIsRefused() {
        ComponentKey door = registerDoor(new BlockCell(4, 2, 2));
        seat(CHIEF_SESSION, CHIEF, damageControl);
        TickStamp now = stamp();

        bus.submit(doorEnvelope(CHIEF_SESSION, 1L, door, DoorControlCommand.OPEN), now);

        assertEquals(
                StationFaultCode.NO_CONTROL_LEASE, bus.drain(now).get(0).reason().orElseThrow());
        assertTrue(doors.received.isEmpty(), "a lease refusal reaches no subsystem");
    }

    @Test
    @DisplayName("an unknown component and a component that is not a door refuse identically")
    void nonDoorTargetsAreTheSameRefusal() {
        ComponentKey removed = registerDoor(new BlockCell(4, 2, 2));
        ComponentRecord record = components.get(removed, ship).orElseThrow();
        components.remove(removed, ship, record.revision(), ComponentCause.FIXTURE, stamp());
        ComponentKey lifeSupport = registerLifeSupport(new BlockCell(2, 1, 2));
        seat(CHIEF_SESSION, CHIEF, damageControl);
        protocol.acquire(CHIEF_SESSION, stamp()).orElseThrow();

        TickStamp first = stamp();
        bus.submit(doorEnvelope(CHIEF_SESSION, 1L, removed, DoorControlCommand.OPEN), first);
        CommandAcknowledgement unknown = bus.drain(first).get(0);

        TickStamp second = stamp();
        bus.submit(doorEnvelope(CHIEF_SESSION, 2L, lifeSupport, DoorControlCommand.OPEN), second);
        CommandAcknowledgement notADoor = bus.drain(second).get(0);

        // Assert the status before the reason: a handler that stopped refusing would otherwise
        // fail this test with NoSuchElementException from an empty reason(), which names the
        // symptom rather than the defect.
        assertEquals(CommandStatus.REJECTED, unknown.status(), "an unknown component is refused");
        assertEquals(CommandStatus.REJECTED, notADoor.status(), "and so is a non-door component");
        assertEquals(StationFaultCode.TARGET_UNAVAILABLE, unknown.reason().orElseThrow());
        assertEquals(
                unknown.reason().orElseThrow(),
                notADoor.reason().orElseThrow(),
                "telling the two apart would let a Damage Control lease enumerate component keys"
                        + " and read back each one's type");
        assertTrue(doors.received.isEmpty(), "neither refusal reaches the subsystem");
    }

    @Test
    @DisplayName("a session that was never opened is refused before any of this is consulted")
    void unseatedSessionIsNotAuthenticated() {
        ComponentKey door = registerDoor(new BlockCell(4, 2, 2));
        TickStamp now = stamp();
        // Never seated, never leased: a forged session key naming a real ship, station and door.
        SessionKey forged = new SessionKey(999L, 1L);

        CommandAcknowledgement acknowledgement =
                bus.submit(doorEnvelope(forged, 1L, door, DoorControlCommand.OPEN), now);

        assertEquals(CommandStatus.REJECTED, acknowledgement.status());
        assertEquals(
                StationFaultCode.NOT_AUTHENTICATED, acknowledgement.reason().orElseThrow());
        assertTrue(doors.received.isEmpty(), "and it reaches no subsystem");
    }

    /** Every named intake refusal reaches the operator as a named station fault. */
    @Test
    @DisplayName("each P3 intake refusal is translated to a named station fault")
    void intakeRefusalsAreTranslated() {
        ComponentKey door = registerDoor(new BlockCell(4, 2, 2));
        seat(CHIEF_SESSION, CHIEF, damageControl);
        protocol.acquire(CHIEF_SESSION, stamp()).orElseThrow();
        long sequence = 1L;

        for (var expected : List.of(
                entry(DoorRequestFault.SHIP_UNKNOWN, StationFaultCode.LIFECYCLE_INVALIDATED),
                entry(DoorRequestFault.SHIP_NOT_ACTIVE, StationFaultCode.LIFECYCLE_INVALIDATED),
                entry(DoorRequestFault.EPOCH_SUPERSEDED, StationFaultCode.LIFECYCLE_INVALIDATED),
                entry(DoorRequestFault.QUEUE_FULL, StationFaultCode.INSUFFICIENT_RESOURCE),
                entry(DoorRequestFault.COMPONENT_UNKNOWN, StationFaultCode.TARGET_UNAVAILABLE),
                entry(DoorRequestFault.NOT_A_DOOR, StationFaultCode.TARGET_UNAVAILABLE),
                entry(
                        DoorRequestFault.AUTOMATIC_REQUIRES_BULKHEAD,
                        StationFaultCode.COMPONENT_UNAVAILABLE),
                entry(
                        DoorRequestFault.TOPOLOGY_UNAVAILABLE,
                        StationFaultCode.COMPONENT_UNAVAILABLE))) {
            doors.answer = DoorRequestResult.refused(expected.getKey());
            TickStamp now = stamp();
            bus.submit(
                    doorEnvelope(CHIEF_SESSION, sequence++, door, DoorControlCommand.OPEN), now);

            assertEquals(
                    expected.getValue(),
                    bus.drain(now).get(0).reason().orElseThrow(),
                    "intake refusal " + expected.getKey());
        }
    }

    private static Map.Entry<DoorRequestFault, StationFaultCode> entry(
            DoorRequestFault fault, StationFaultCode code) {
        return Map.entry(fault, code);
    }

    private ComponentKey registerDoor(BlockCell cell) {
        return register(AtmosphereTypes.DOOR, cell, DoorExtension.CLOSED);
    }

    private ComponentKey registerLifeSupport(BlockCell cell) {
        return register(AtmosphereTypes.LIFE_SUPPORT, cell, LifeSupportExtension.ENABLED);
    }

    private ComponentKey register(
            ComponentTypeId type,
            BlockCell cell,
            ComponentExtension extension) {
        return components.register(
                ship,
                type,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(extension),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow().key();
    }

    private void seat(SessionKey key, ActorKey actor, StationDescriptor station) {
        protocol.openSession(
                        key, actor, handle(), station.id(), StationAccessMode.PHYSICAL, stamp())
                .orElseThrow();
    }

    private CommandEnvelope doorEnvelope(
            SessionKey session, long sequence, ComponentKey door, DoorControlCommand command) {
        return doorEnvelope(session, sequence, damageControl, door, command);
    }

    private CommandEnvelope doorEnvelope(
            SessionKey session,
            long sequence,
            StationDescriptor station,
            ComponentKey door,
            DoorControlCommand command) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.ATMOSPHERE_REQUEST_DOOR, handle(),
                station.id(), new CommandTarget.OnComponent(door),
                new CommandPayload.DoorControlPayload(command));
    }

    private ShipHandle handle() {
        return new ShipHandle(ship, ShipEpoch.INITIAL);
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }

    /** What the P3 intake was actually asked for. */
    private record Request(
            ShipHandle ship, ComponentKey door, DoorControlCommand command, TickStamp tick) {
    }

    /** A {@link DoorCommandPort} that records rather than simulating, so refusals are visible. */
    private static final class RecordingDoors implements DoorCommandPort {

        private final List<Request> received = new ArrayList<>();
        private DoorRequestResult answer = DoorRequestResult.accepted();

        @Override
        public DoorRequestResult requestDoor(
                ShipHandle ship, ComponentKey door, DoorControlCommand command, TickStamp tick) {
            received.add(new Request(ship, door, command, tick));
            return answer;
        }
    }

}
