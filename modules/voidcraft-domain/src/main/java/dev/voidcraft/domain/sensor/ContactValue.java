package dev.voidcraft.domain.sensor;

import java.util.Comparator;

/**
 * How a full contact set decides what to give up.
 *
 * <p>Eviction order is deterministic and is stated once here rather than inline at the call site,
 * because "which contact do we drop" is a gameplay decision: dropping the freshest track to keep a
 * ten-second-old memory is how a player loses a fight to a data-structure detail.
 *
 * <p>Least valuable first: the furthest through its lifecycle, then the shallowest scan, then the
 * lowest confidence, then the oldest observation, then the lowest token so the order is total.
 */
public final class ContactValue {

    private static final Comparator<ContactRecord> BY_VALUE =
            Comparator.<ContactRecord>comparingInt(record -> -record.state().ordinal())
                    .thenComparingInt(record -> record.tier().ordinal())
                    .thenComparingInt(record -> record.confidence().permille())
                    .thenComparingLong(record -> record.lastObserved().tick())
                    .thenComparingLong(record -> record.token().value());

    private ContactValue() {
    }

    /**
     * The eviction order: the first element of a sorted set is the one to drop.
     *
     * @return the comparator
     */
    public static Comparator<ContactRecord> byValue() {
        return BY_VALUE;
    }
}
