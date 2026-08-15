package dev.voidcraft.model.helm;

import dev.voidcraft.model.physics.PhysicsResultRejection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * What one P1 ingest produced for one ship: accepted frames, and rejections metered by reason.
 *
 * @param delivered how many frames reached presentation
 * @param droppedBySupersession how many the ring discarded before the drain
 * @param rejectedByReason counts for each ADR-0002 rejection rule that fired
 */
public record PhysicsIngestSummary(
        int delivered,
        int droppedBySupersession,
        Map<PhysicsResultRejection, Integer> rejectedByReason) {

    /** A drain that found nothing. */
    public static final PhysicsIngestSummary EMPTY = new PhysicsIngestSummary(0, 0, Map.of());

    public PhysicsIngestSummary {
        if (delivered < 0) {
            throw new IllegalArgumentException("delivered must not be negative, got " + delivered);
        }
        if (droppedBySupersession < 0) {
            throw new IllegalArgumentException(
                    "droppedBySupersession must not be negative, got " + droppedBySupersession);
        }
        Objects.requireNonNull(rejectedByReason, "rejectedByReason");
        EnumMap<PhysicsResultRejection, Integer> copy = new EnumMap<>(PhysicsResultRejection.class);
        for (Map.Entry<PhysicsResultRejection, Integer> entry : rejectedByReason.entrySet()) {
            if (entry.getValue() < 0) {
                throw new IllegalArgumentException("rejection count must not be negative");
            }
            if (entry.getValue() > 0) {
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        rejectedByReason = Collections.unmodifiableMap(copy);
    }

    /**
     * How many frames were rejected for one rule.
     *
     * @param reason the rule
     * @return the count, zero when none
     */
    public int rejected(PhysicsResultRejection reason) {
        return rejectedByReason.getOrDefault(reason, 0);
    }
}
