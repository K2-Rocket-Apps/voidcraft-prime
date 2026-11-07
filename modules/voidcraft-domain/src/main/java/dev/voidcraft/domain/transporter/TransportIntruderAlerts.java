package dev.voidcraft.domain.transporter;

import dev.voidcraft.domain.alert.ShipAlertSystem;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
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
 * commits aboard her (ADR-0152 Amendments 9 and 15, plan section 11.5). Only the moment the passengers move counts: a
 * transport refused or aborted before its commit raises nothing. The alert names the cell they arrived in when her
 * security sensing saw it ({@link Detection}); otherwise she is raised
 * {@link ShipAlertKind#UNAUTHORIZED_TRANSPORT_SIGNATURE}, which names no place.
 */
public final class TransportIntruderAlerts implements TransportCycleListener {

    /** Whether a ship's own security sensing sees an arrival at a point of her interior (plan section 11.5). */
    @FunctionalInterface
    public interface Detection {

        /** Sees nothing: every intrusion is an unlocated signature. */
        Detection NONE = (ship, at) -> false;

        /**
         * @param ship the boarded ship
         * @param at where the boarder arrived, in her model space
         * @return whether she saw where: a working inhibitor in that room or a working sensor array of her own
         */
        boolean sees(ShipKey ship, ModelPoint at);
    }

    private final ShipAlertSystem alerts;
    private final TransportAffiliation affiliation;
    private final Detection detection;
    private final Map<TransportOperationId, Boarding> boarded = new HashMap<>();
    private java.util.function.Consumer<ShipKey> intruded = ship -> { };

    /**
     * Sees every arrival, as before plan section 11.5's detection rule (for rigs with no sensors).
     *
     * @param alerts the alert system
     * @param affiliation who is friendly to whom
     */
    public TransportIntruderAlerts(ShipAlertSystem alerts, TransportAffiliation affiliation) {
        this(alerts, affiliation, (ship, at) -> true);
    }

    /**
     * @param alerts the alert system
     * @param affiliation who is friendly to whom
     * @param detection whether a ship's own security sensing sees an arrival
     */
    public TransportIntruderAlerts(ShipAlertSystem alerts, TransportAffiliation affiliation, Detection detection) {
        this.alerts = Objects.requireNonNull(alerts, "alerts");
        this.affiliation = Objects.requireNonNull(affiliation, "affiliation");
        this.detection = Objects.requireNonNull(detection, "detection");
    }

    @Override
    public void started(TransportOperationId operation, List<Leg> legs, long tick) {
        for (Leg leg : legs) {
            if (leg.from() instanceof TransportAnchor.Ship ship
                    && leg.destination() instanceof TransportAnchor.Ship arrival
                    && !ship.ship().equals(arrival.ship()) && !affiliation.friendly(ship.ship(), arrival.ship())) {
                boarded.put(operation, new Boarding(arrival.ship(), arrival.feet()));
                return;
            }
        }
    }

    @Override
    public void committed(TransportOperationId operation, List<UUID> moved, long tick) {
        Boarding boarding = boarded.get(operation);
        if (boarding == null || moved.isEmpty()) {
            return;
        }
        intruded.accept(boarding.ship);
        if (detection.sees(boarding.ship, boarding.at)) {
            alerts.raise(boarding.ship, ShipAlertKind.INTRUDER_ALERT,
                    Optional.of(ShipAlertSubject.cell(boarding.at.containingCell())), AlertLevel.CRITICAL,
                    new TickStamp(tick));
        } else {
            alerts.raise(boarding.ship, ShipAlertKind.UNAUTHORIZED_TRANSPORT_SIGNATURE, Optional.empty(),
                    AlertLevel.WARNING, new TickStamp(tick));
        }
    }

    @Override
    public void ended(TransportOperationId operation, boolean completed, long tick) {
        boarded.remove(operation);
    }

    /**
     * @param intruded told the boarded ship each time a hostile transport commits aboard her, so her crew aboard hear
     *     the {@code intruder_alert} cue (plan section 15.1), located or not
     */
    public void onIntrusion(java.util.function.Consumer<ShipKey> intruded) {
        this.intruded = Objects.requireNonNull(intruded, "intruded");
    }

    private record Boarding(ShipKey ship, ModelPoint at) {
    }

    /** @return how many hostile transports are being followed */
    public int following() {
        return boarded.size();
    }
}
