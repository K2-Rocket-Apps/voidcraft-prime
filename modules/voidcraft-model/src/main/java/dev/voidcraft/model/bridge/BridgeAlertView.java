package dev.voidcraft.model.bridge;

import java.util.List;
import java.util.Objects;

/**
 * One ship's bounded, causally derived alert state for one tick.
 *
 * @param shipLevel the worst level any alert on this ship carries; {@link AlertLevel#NOMINAL}
 *     when {@code alerts} is empty
 * @param alerts bounded individual alerts, worst first
 */
public record BridgeAlertView(AlertLevel shipLevel, List<BridgeAlert> alerts) {

    /** The most individual alerts one view carries. */
    public static final int MAX_ALERTS = 32;

    public BridgeAlertView {
        Objects.requireNonNull(shipLevel, "shipLevel");
        Objects.requireNonNull(alerts, "alerts");
        alerts = List.copyOf(alerts);
        if (alerts.size() > MAX_ALERTS) {
            throw new IllegalArgumentException(
                    "alert view must not exceed " + MAX_ALERTS + " alerts, got " + alerts.size());
        }
        if (alerts.isEmpty() && shipLevel != AlertLevel.NOMINAL) {
            throw new IllegalArgumentException("an alert-free view must report NOMINAL");
        }
    }

    /** An empty, nominal view. */
    public static BridgeAlertView nominal() {
        return new BridgeAlertView(AlertLevel.NOMINAL, List.of());
    }
}
