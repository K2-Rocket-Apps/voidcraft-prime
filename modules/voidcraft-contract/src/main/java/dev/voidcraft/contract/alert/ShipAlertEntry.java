package dev.voidcraft.contract.alert;

import dev.voidcraft.model.alert.ShipAlert;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.bridge.AlertLevel;
import java.util.Objects;
import java.util.Optional;

/**
 * One aggregated alert as one observer is allowed to see it.
 *
 * @param kind the typed alert
 * @param level its severity
 * @param subject the own-ship subject, present only where this observer's seat is relevant to it
 * @param count how many occurrences it aggregates
 * @param held whether an underlying condition still holds it open
 * @param remainingTicks ticks until it expires when not held, from the tick it was projected on;
 *     zero when held
 */
public record ShipAlertEntry(
        ShipAlertKind kind,
        AlertLevel level,
        Optional<ShipAlertSubject> subject,
        int count,
        boolean held,
        int remainingTicks) {

    /** The longest an event-raised alert can have left: the vocabulary's longest lifetime. */
    public static final int MAX_REMAINING_TICKS = maxLifetime();

    /** The largest count an entry carries. */
    public static final int MAX_COUNT = ShipAlert.MAX_COUNT;

    public ShipAlertEntry {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(subject, "subject");
        if (level == AlertLevel.NOMINAL || kind.clamp(level) != level) {
            throw new IllegalArgumentException(kind + " cannot carry level " + level);
        }
        if (subject.isPresent() && subject.get().type() != kind.subjectType()) {
            throw new IllegalArgumentException(kind + " cannot name a " + subject.get().type());
        }
        if (count < 1 || count > MAX_COUNT) {
            throw new IllegalArgumentException("alert count out of range: " + count);
        }
        if (held ? remainingTicks != 0 : remainingTicks < 1 || remainingTicks > MAX_REMAINING_TICKS) {
            throw new IllegalArgumentException("remaining ticks out of range: " + remainingTicks);
        }
    }

    /**
     * The same entry without its subject: what an observer not relevant to it may see.
     *
     * @return the redacted entry
     */
    public ShipAlertEntry withoutSubject() {
        return new ShipAlertEntry(kind, level, Optional.empty(), count, held, remainingTicks);
    }

    private static int maxLifetime() {
        int max = 1;
        for (ShipAlertKind kind : ShipAlertKind.values()) {
            max = Math.max(max, kind.lifetimeTicks());
        }
        return max;
    }
}
