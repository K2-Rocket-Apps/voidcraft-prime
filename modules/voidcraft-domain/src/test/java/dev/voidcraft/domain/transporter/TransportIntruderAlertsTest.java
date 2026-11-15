package dev.voidcraft.domain.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.alert.ShipAlertSystem;
import dev.voidcraft.model.alert.ShipAlert;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.transporter.TransportAnchor;
import dev.voidcraft.model.transporter.TransportOperationId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan section 11.5 (ADR-0152 Amendment 15): the intruder alert names where, when her own sensing saw it. */
class TransportIntruderAlertsTest {

    private static final ShipKey RAIDER = new ShipKey(1);
    private static final ShipKey TARGET = new ShipKey(2);

    private List<ShipAlert> board(TransportIntruderAlerts.Detection detection, List<ShipKey> heard) {
        ShipAlertSystem alerts = new ShipAlertSystem();
        TransportIntruderAlerts listener = new TransportIntruderAlerts(alerts, (a, b) -> false, detection);
        listener.onIntrusion(heard::add);
        TransportOperationId operation = new TransportOperationId(UUID.randomUUID(), 1);
        UUID boarder = UUID.randomUUID();
        listener.started(operation, List.of(new TransportCycleListener.Leg(boarder,
                new TransportAnchor.Ship(RAIDER, new ModelPoint(0.5, 1, 0.5)),
                new TransportAnchor.Ship(TARGET, new ModelPoint(4.5, 2, 6.5)))), 10);
        listener.committed(operation, List.of(boarder), 42);
        listener.ended(operation, true, 60);
        return alerts.view(TARGET, new TickStamp(42)).alerts();
    }

    @Test
    @DisplayName("seen by her inhibitor or her sensors: INTRUDER ALERT naming the cell they arrived in")
    void located() {
        List<ShipKey> heard = new ArrayList<>();
        List<ShipAlert> raised = board((ship, at) -> true, heard);
        ShipAlert alert = raised.stream().filter(seen -> seen.kind() == ShipAlertKind.INTRUDER_ALERT).findFirst()
                .orElseThrow();
        assertEquals(Optional.of(new BlockCell(4, 2, 6)), alert.subject().flatMap(subject -> subject.cell()));
        assertEquals(List.of(TARGET), heard, "her crew hear the alarm");
    }

    @Test
    @DisplayName("unseen: UNAUTHORIZED TRANSPORT SIGNATURE, naming no place")
    void unlocated() {
        List<ShipKey> heard = new ArrayList<>();
        List<ShipAlert> raised = board(TransportIntruderAlerts.Detection.NONE, heard);
        assertTrue(raised.stream().noneMatch(seen -> seen.kind() == ShipAlertKind.INTRUDER_ALERT));
        ShipAlert alert = raised.stream()
                .filter(seen -> seen.kind() == ShipAlertKind.UNAUTHORIZED_TRANSPORT_SIGNATURE).findFirst()
                .orElseThrow();
        assertTrue(alert.subject().isEmpty());
        assertEquals(List.of(TARGET), heard);
    }
}
