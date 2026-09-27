package dev.voidcraft.model.bridge;

import java.util.List;
import java.util.Objects;

/**
 * One ship's bounded, causally derived alert state for one tick.
 *
 * <p>ADR-0064: {@code shipLevel} is the ship's condition, which is at least the worst entry here but
 * may be higher — a ship whose weapons are destroyed has no reactor, network, shield, atmosphere or
 * fire entry in alarm and is still not nominal. Every surface that shows "ship condition" shows it.
 *
 * @param shipLevel the ship's condition: at least the worst level any alert here carries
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
        for (BridgeAlert alert : alerts) {
            if (alert.level().compareTo(shipLevel) > 0) {
                throw new IllegalArgumentException("the ship level must be at least every alert's level");
            }
        }
    }

    /** An empty, nominal view. */
    public static BridgeAlertView nominal() {
        return new BridgeAlertView(AlertLevel.NOMINAL, List.of());
    }
}
