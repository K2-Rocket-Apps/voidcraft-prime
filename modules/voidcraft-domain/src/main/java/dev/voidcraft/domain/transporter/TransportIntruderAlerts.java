package dev.voidcraft.domain.transporter;

import dev.voidcraft.domain.alert.ShipAlertSystem;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.transporter.TransportAnchor;
import dev.voidcraft.model.transporter.TransportOperationId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Raises {@link ShipAlertKind#INTRUDER_ALERT} on a ship when a transport from a ship that is not friendly to her
 * commits aboard her (ADR-0152 Amendment 9, plan section 11.5). Only the moment the passengers move counts: a
 * transport refused or aborted before its commit raises nothing.
 */
public final class TransportIntruderAlerts implements TransportCycleListener {

    private final ShipAlertSystem alerts;
    private final TransportAffiliation affiliation;
    private final Map<TransportOperationId, ShipKey> boarded = new HashMap<>();

    /**
     * @param alerts the alert system
     * @param affiliation who is friendly to whom
     */
    public TransportIntruderAlerts(ShipAlertSystem alerts, TransportAffiliation affiliation) {
        this.alerts = Objects.requireNonNull(alerts, "alerts");
        this.affiliation = Objects.requireNonNull(affiliation, "affiliation");
    }

    @Override
    public void started(TransportOperationId operation, List<Leg> legs, long tick) {
        for (Leg leg : legs) {
            if (leg.from() instanceof TransportAnchor.Ship ship && leg.destinationShip().isPresent()
                    && !ship.ship().equals(leg.destinationShip().get())
                    && !affiliation.friendly(ship.ship(), leg.destinationShip().get())) {
                boarded.put(operation, leg.destinationShip().get());
                return;
            }
        }
    }

    @Override
    public void committed(TransportOperationId operation, List<UUID> moved, long tick) {
        ShipKey ship = boarded.get(operation);
        if (ship != null && !moved.isEmpty()) {
            alerts.raise(ship, ShipAlertKind.INTRUDER_ALERT, Optional.empty(), AlertLevel.CRITICAL,
                    new TickStamp(tick));
        }
    }

    @Override
    public void ended(TransportOperationId operation, boolean completed, long tick) {
        boarded.remove(operation);
    }

    /** @return how many hostile transports are being followed */
    public int following() {
        return boarded.size();
    }
}
