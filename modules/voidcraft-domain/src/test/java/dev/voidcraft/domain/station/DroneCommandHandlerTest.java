package dev.voidcraft.domain.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.drone.DroneFaultCode;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DronePolicy;
import dev.voidcraft.model.repair.RepairTaskId;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDisposition;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Spec section 14: every DRONES tab order is a registered Damage Control kind with exactly one handler. */
class DroneCommandHandlerTest {

    private static final ShipKey SHIP = new ShipKey(30L);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, ShipEpoch.INITIAL);
    private static final SessionKey SESSION = new SessionKey(30L, 1L);
    private static final ActorKey ACTOR = new ActorKey(30L);
    private static final StationId STATION = new StationId(30L);
    private static final TickStamp TICK = new TickStamp(30L);
    private static final DroneId DRONE = DroneId.of(SHIP, 1);

    private static final Map<StationCommandKind, DroneCommand> ORDERS = Map.ofEntries(
            Map.entry(StationCommandKinds.DRONE_SET_AUTO, new DroneCommand.SetAuto(false)),
            Map.entry(StationCommandKinds.DRONE_SET_PRIORITY, new DroneCommand.SetPriority(0b11)),
            Map.entry(StationCommandKinds.DRONE_SET_BEHAVIOR,
                    new DroneCommand.SetBehavior(DronePolicy.SAFE, 2, 4, 25)),
            Map.entry(StationCommandKinds.DRONE_LAUNCH, new DroneCommand.Launch(DRONE)),
            Map.entry(StationCommandKinds.DRONE_RECALL, new DroneCommand.Recall(DRONE)),
            Map.entry(StationCommandKinds.COMMAND_RECALL_DRONES, new DroneCommand.RecallAll()),
            Map.entry(StationCommandKinds.DRONE_RECALL_ALL, new DroneCommand.RecallAll()),
            Map.entry(StationCommandKinds.DRONE_ASSIGN_TASK,
                    new DroneCommand.AssignTask(DRONE, new RepairTaskId(4L))),
            Map.entry(StationCommandKinds.DRONE_PAUSE, new DroneCommand.Pause(DRONE)),
            Map.entry(StationCommandKinds.DRONE_RESUME, new DroneCommand.Resume(DRONE)),
            Map.entry(StationCommandKinds.DRONE_FABRICATE,
                    new DroneCommand.Fabricate(new DroneBayId(1), ComponentGrade.LIGHT)),
            Map.entry(StationCommandKinds.DRONE_CANCEL_FABRICATION,
                    new DroneCommand.CancelFabrication(new DroneBayId(1))),
            Map.entry(StationCommandKinds.DRONE_SERVICE, new DroneCommand.Service(DRONE)));

    @Test
    @DisplayName("twelve Damage Control kinds and the Captain recall; settings are desired state, the rest are actions")
    void kindsAreRegistered() {
        List<StationCommandHandler> handlers = DroneCommandHandler.all((ship, order) -> Optional.empty());
        assertEquals(ORDERS.keySet(), handlers.stream().map(StationCommandHandler::kind)
                .collect(java.util.stream.Collectors.toSet()));
        for (StationCommandKind kind : ORDERS.keySet()) {
            assertTrue(StationCommandKinds.registered().contains(kind), kind.toString());
            assertEquals(kind.equals(StationCommandKinds.COMMAND_RECALL_DRONES) ? CommandDomain.COMMAND
                    : CommandDomain.DAMAGE_CONTROL, kind.domain());
            boolean setting = kind.equals(StationCommandKinds.DRONE_SET_AUTO)
                    || kind.equals(StationCommandKinds.DRONE_SET_PRIORITY)
                    || kind.equals(StationCommandKinds.DRONE_SET_BEHAVIOR);
            assertEquals(setting ? CommandDisposition.DESIRED_STATE : CommandDisposition.ACTION,
                    kind.disposition(), kind.toString());
        }
    }

    @Test
    @DisplayName("each handler admits only its own order and forwards it with the envelope's ship")
    void routing() {
        List<String> received = new ArrayList<>();
        List<StationCommandHandler> handlers = DroneCommandHandler.all((ship, order) -> {
            received.add(ship.value() + ":" + order.getClass().getSimpleName());
            return Optional.empty();
        });
        for (StationCommandHandler handler : handlers) {
            for (Map.Entry<StationCommandKind, DroneCommand> entry : ORDERS.entrySet()) {
                boolean own = entry.getKey().equals(handler.kind());
                assertEquals(own || (ORDERS.get(handler.kind()) instanceof DroneCommand.RecallAll
                        && entry.getValue() instanceof DroneCommand.RecallAll),
                        handler.accepts(new CommandPayload.DronePayload(entry.getValue()), new CommandTarget.None()),
                        handler.kind() + " vs " + entry.getKey());
            }
            assertFalse(handler.accepts(new CommandPayload.TransportersEnabledPayload(true),
                    new CommandTarget.None()));
            assertTrue(handler.apply(admitted(handler.kind(), ORDERS.get(handler.kind()))).isEmpty());
        }
        assertEquals(13, received.size());
        assertTrue(received.stream().allMatch(entry -> entry.startsWith("30:")));
    }

    @Test
    @DisplayName("a refusal is reported: Fleet Battle is WRONG_CONTEXT, missing supplies INSUFFICIENT_RESOURCE")
    void refusals() {
        StationCommandHandler launch = DroneCommandHandler.all(
                (ship, order) -> Optional.of(DroneFaultCode.DRONE_FLEET_BATTLE_DISABLED)).get(3);
        assertEquals(StationFaultCode.WRONG_CONTEXT, launch.apply(admitted(StationCommandKinds.DRONE_LAUNCH,
                ORDERS.get(StationCommandKinds.DRONE_LAUNCH))).orElseThrow().code());
        assertEquals(StationFaultCode.INSUFFICIENT_RESOURCE,
                DroneCommandHandler.translate(DroneFaultCode.MATERIAL_MISSING));
        assertEquals(StationFaultCode.MALFORMED, DroneCommandHandler.translate(DroneFaultCode.INVALID_SETTINGS));
        for (DroneFaultCode fault : DroneFaultCode.values()) {
            DroneCommandHandler.translate(fault);
        }
    }

    @Test
    @DisplayName("every refusal preserves exact feedback; navigation failures reject the target, not crew authority")
    void navigationRefusalsKeepTheirExactReasonAndSubmittingSession() {
        Set<DroneFaultCode> navigation = Set.of(DroneFaultCode.NAVIGATION_START_BLOCKED,
                DroneFaultCode.NO_WORK_POSITION, DroneFaultCode.NAVIGATION_LIMIT, DroneFaultCode.NAVIGATION_TIMEOUT);
        record Feedback(SessionKey session, long sequence, Optional<DroneFaultCode> refusal) {}
        for (DroneFaultCode fault : DroneFaultCode.values()) {
            List<Feedback> observed = new ArrayList<>();
            StationCommandHandler launch = DroneCommandHandler.all((ship, order) -> Optional.of(fault),
                    (session, sequence, refusal) -> observed.add(new Feedback(session, sequence, refusal)))
                    .stream().filter(handler -> handler.kind().equals(StationCommandKinds.DRONE_LAUNCH))
                    .findFirst().orElseThrow();
            var refused = launch.apply(admitted(StationCommandKinds.DRONE_LAUNCH,
                    ORDERS.get(StationCommandKinds.DRONE_LAUNCH))).orElseThrow();
            assertEquals(Optional.of(SHIP), refused.ship(), fault.name());
            assertEquals(Optional.of(STATION), refused.station(), fault.name());
            assertEquals(List.of(new Feedback(SESSION, 1L, Optional.of(fault))), observed, fault.name());
            if (navigation.contains(fault)) {
                assertEquals(StationFaultCode.TARGET_UNAVAILABLE, refused.code(), fault.name());
            }
        }
    }

    private static AdmittedCommand admitted(StationCommandKind kind, DroneCommand order) {
        StationSession session = new StationSession(SESSION, ACTOR, SHIP, STATION, StationRoles.DAMAGE_CONTROL,
                StationAccessMode.PHYSICAL, SessionState.OPEN, 1L, TICK.tick());
        ControlLease lease = new ControlLease(1L, SHIP, STATION, StationRoles.DAMAGE_CONTROL, SESSION, ACTOR,
                ControlSharing.EXCLUSIVE, 1L, 100L);
        CommandEnvelope envelope = new CommandEnvelope(SESSION, 1L, kind, HANDLE, STATION, new CommandTarget.None(),
                new CommandPayload.DronePayload(order));
        return new AdmittedCommand(envelope, session, lease, TICK);
    }
}
