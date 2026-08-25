package dev.voidcraft.domain.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.DoorExtension;
import dev.voidcraft.domain.atmosphere.DoorRequestFault;
import dev.voidcraft.domain.atmosphere.DoorRequestResult;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AtmosphereDoorHandlerTest {

    private static final ShipKey SHIP = new ShipKey(30L);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, ShipEpoch.INITIAL);
    private static final SessionKey SESSION = new SessionKey(30L, 1L);
    private static final ActorKey ACTOR = new ActorKey(30L);
    private static final StationId STATION = new StationId(30L);
    private static final TickStamp TICK = new TickStamp(30L);

    @Test
    @DisplayName("the Damage Control handler forwards the validated door, policy, ship, and tick")
    void forwardsAValidatedCommand() {
        ComponentRegistry components = new ComponentRegistry(AtmosphereTypes.catalog());
        var door = components.register(
                SHIP,
                AtmosphereTypes.DOOR,
                new ComponentPlacement(
                        new BlockCell(4, 5, 6), new ModelVector(0.0, 1.0, 0.0)),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(DoorExtension.CLOSED),
                ComponentCause.FIXTURE,
                TICK).orElseThrow();
        AtomicReference<DoorControlCommand> received = new AtomicReference<>();
        AtmosphereDoorHandler handler = new AtmosphereDoorHandler(
                components,
                (ship, component, command, tick) -> {
                    assertEquals(HANDLE, ship);
                    assertEquals(door.key(), component);
                    assertEquals(TICK, tick);
                    received.set(command);
                    return DoorRequestResult.accepted();
                });

        AdmittedCommand command = admitted(
                door.key(), DoorControlCommand.AUTOMATIC);

        assertTrue(handler.accepts(command.envelope().payload(), command.envelope().target()));
        assertTrue(handler.resolveTarget(command).isEmpty());
        assertTrue(handler.apply(command).isEmpty());
        assertEquals(DoorControlCommand.AUTOMATIC, received.get());
    }

    @Test
    @DisplayName("a physical-policy refusal becomes an honest component-unavailable station fault")
    void translatesPolicyRefusal() {
        ComponentRegistry components = new ComponentRegistry(AtmosphereTypes.catalog());
        var door = components.register(
                SHIP,
                AtmosphereTypes.DOOR,
                new ComponentPlacement(
                        new BlockCell(4, 5, 6), new ModelVector(0.0, 1.0, 0.0)),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(DoorExtension.CLOSED),
                ComponentCause.FIXTURE,
                TICK).orElseThrow();
        AtmosphereDoorHandler handler = new AtmosphereDoorHandler(
                components,
                (ship, component, policy, tick) -> DoorRequestResult.refused(
                        DoorRequestFault.AUTOMATIC_REQUIRES_BULKHEAD));

        assertEquals(
                StationFaultCode.COMPONENT_UNAVAILABLE,
                handler.apply(admitted(door.key(), DoorControlCommand.AUTOMATIC))
                        .orElseThrow().code());
    }

    private static AdmittedCommand admitted(
            dev.voidcraft.model.component.ComponentKey door, DoorControlCommand policy) {
        StationSession session = new StationSession(
                SESSION,
                ACTOR,
                SHIP,
                STATION,
                StationRoles.DAMAGE_CONTROL,
                StationAccessMode.PHYSICAL,
                SessionState.OPEN,
                1L,
                TICK.tick());
        ControlLease lease = new ControlLease(
                1L,
                SHIP,
                STATION,
                StationRoles.DAMAGE_CONTROL,
                SESSION,
                ACTOR,
                ControlSharing.EXCLUSIVE,
                1L,
                100L);
        CommandEnvelope envelope = new CommandEnvelope(
                SESSION,
                1L,
                dev.voidcraft.model.station.StationCommandKinds.ATMOSPHERE_REQUEST_DOOR,
                HANDLE,
                STATION,
                new CommandTarget.OnComponent(door),
                new CommandPayload.DoorControlPayload(policy));
        return new AdmittedCommand(envelope, session, lease, TICK);
    }
}
