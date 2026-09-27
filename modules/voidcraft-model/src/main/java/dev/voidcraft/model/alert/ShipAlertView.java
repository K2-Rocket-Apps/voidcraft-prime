package dev.voidcraft.model.alert;

import dev.voidcraft.model.bridge.AlertLevel;
import java.util.List;
import java.util.Objects;

/**
 * One ship's live alerts at one tick, worst first, and the ship's condition.
 *
 * <p>ADR-0068: the ship level is the <em>condition</em> — the worst level any held condition
 * carries, which is exactly the level the one server-side {@code ShipConditionSystem} derived and
 * the bridge readout, the console lights and the console arrays show. An event alert (a shield hit,
 * a torpedo inbound, a lock lost) is a row with its own severity and never moves the ship's
 * condition, so no two surfaces can disagree about it because one of them happened to count an
 * event.
 *
 * @param shipLevel the ship's condition: the worst level any held condition carries;
 *     {@link AlertLevel#NOMINAL} when no condition holds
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
        for (ShipAlert alert : alerts) {
            if (alert.held() && alert.level().compareTo(shipLevel) > 0) {
                throw new IllegalArgumentException("ship condition must be at least every held alert's level");
            }
        }
    }

    /** An empty, nominal view. */
    public static ShipAlertView nominal() {
        return new ShipAlertView(AlertLevel.NOMINAL, List.of());
    }

    /**
     * The view of a book's live alerts, its condition read from the held ones.
     *
     * @param alerts live alerts already in priority order
     * @return the view
     */
    public static ShipAlertView of(List<ShipAlert> alerts) {
        AlertLevel condition = AlertLevel.NOMINAL;
        for (ShipAlert alert : alerts) {
            if (alert.held() && alert.level().compareTo(condition) > 0) {
                condition = alert.level();
            }
        }
        return new ShipAlertView(condition, alerts);
    }
}
