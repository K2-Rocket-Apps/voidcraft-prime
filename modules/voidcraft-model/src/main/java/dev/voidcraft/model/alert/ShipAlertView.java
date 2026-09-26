package dev.voidcraft.model.alert;

import dev.voidcraft.model.bridge.AlertLevel;
import java.util.List;
import java.util.Objects;

/**
 * One ship's live alerts at one tick, worst first.
 *
 * @param shipLevel the worst level any live alert carries; {@link AlertLevel#NOMINAL} when none
 * @param alerts every live alert in {@link ShipAlert#PRIORITY} order, at most
 *     {@link ShipAlertBook#MAX_LIVE_ALERTS}
 */
public record ShipAlertView(AlertLevel shipLevel, List<ShipAlert> alerts) {

    public ShipAlertView {
        Objects.requireNonNull(shipLevel, "shipLevel");
        alerts = List.copyOf(Objects.requireNonNull(alerts, "alerts"));
        if (alerts.size() > ShipAlertBook.MAX_LIVE_ALERTS) {
            throw new IllegalArgumentException("more live alerts than the vocabulary has kinds");
        }
        AlertLevel worst = alerts.isEmpty() ? AlertLevel.NOMINAL : alerts.get(0).level();
        if (shipLevel != worst) {
            throw new IllegalArgumentException("ship level must be the worst live alert's level");
        }
    }

    /** An empty, nominal view. */
    public static ShipAlertView nominal() {
        return new ShipAlertView(AlertLevel.NOMINAL, List.of());
    }

    /**
     * The view of a book's live alerts.
     *
     * @param alerts live alerts already in priority order
     * @return the view
     */
    public static ShipAlertView of(List<ShipAlert> alerts) {
        return new ShipAlertView(alerts.isEmpty() ? AlertLevel.NOMINAL : alerts.get(0).level(), alerts);
    }
}
