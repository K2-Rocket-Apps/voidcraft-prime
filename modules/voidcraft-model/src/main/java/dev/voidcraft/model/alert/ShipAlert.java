package dev.voidcraft.model.alert;

import dev.voidcraft.model.bridge.AlertLevel;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;

/**
 * One live, aggregated alert on one ship: every occurrence of one {@link ShipAlertKind} folded into
 * a single entry with a count.
 *
 * <p>Aggregation is by kind, not by subject. Twelve shield hits across three regions in three
 * seconds is one {@link ShipAlertKind#SHIELDS_HIT} with a count of twelve, not twelve alerts and
 * not three: the subject survives the fold only while every occurrence named the same one, and
 * becomes empty — "several" — the moment two disagree. That bounds a ship's live alerts at the size
 * of the vocabulary, structurally, whatever the event rate.
 *
 * @param kind which alert this is
 * @param level the worst level any live occurrence carries
 * @param subject the one own-ship subject every live occurrence named, empty when none or several
 * @param count how many occurrences this entry aggregates, saturating at {@link #MAX_COUNT}
 * @param lastRaisedTick the tick the entry last gained an occurrence or changed condition
 * @param expiresAtTick the tick it expires on; {@link #HELD} while an underlying condition holds
 */
public record ShipAlert(
        ShipAlertKind kind,
        AlertLevel level,
        Optional<ShipAlertSubject> subject,
        int count,
        long lastRaisedTick,
        long expiresAtTick) {

    /** The largest count an entry reports; more occurrences than this read as this. */
    public static final int MAX_COUNT = 9_999;

    /** The expiry of an entry whose condition still holds: it has none. */
    public static final long HELD = Long.MAX_VALUE;

    /**
     * Issue #161's severity ordering: worst level first, then the vocabulary's declared priority,
     * then the most recently raised. Total, so two boards that hold the same alerts always agree
     * on their order.
     */
    public static final Comparator<ShipAlert> PRIORITY = Comparator
            .comparing(ShipAlert::level, Comparator.reverseOrder())
            .thenComparing(ShipAlert::kind)
            .thenComparing(ShipAlert::lastRaisedTick, Comparator.reverseOrder());

    public ShipAlert {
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
        if (expiresAtTick < lastRaisedTick) {
            throw new IllegalArgumentException("an alert cannot expire before it was raised");
        }
    }

    /** @return whether an underlying condition still holds this alert open */
    public boolean held() {
        return expiresAtTick == HELD;
    }

    /**
     * How long this alert has left from a given tick.
     *
     * @param now the tick to measure from
     * @return ticks until expiry, {@link Long#MAX_VALUE} while held, zero once expired
     */
    public long ticksRemaining(long now) {
        if (held()) {
            return Long.MAX_VALUE;
        }
        return Math.max(0L, expiresAtTick - now);
    }
}
