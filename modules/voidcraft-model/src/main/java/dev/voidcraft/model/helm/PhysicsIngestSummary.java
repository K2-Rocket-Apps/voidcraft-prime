package dev.voidcraft.model.helm;

import dev.voidcraft.model.physics.PhysicsResultRejection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * What one P1 ingest produced for one ship: accepted frames, and rejections metered by reason.
 *
 * @param delivered how many frames this drain accepted (the newest accepted sample is kept)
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

    /**
     * Combine two per-ship summaries into one fleet summary.
     *
     * @param other the other ship's counts
     * @return summed delivered, dropped, and rejected counts
     */
    public PhysicsIngestSummary plus(PhysicsIngestSummary other) {
        Objects.requireNonNull(other, "other");
        EnumMap<PhysicsResultRejection, Integer> merged = new EnumMap<>(PhysicsResultRejection.class);
        merged.putAll(rejectedByReason);
        for (Map.Entry<PhysicsResultRejection, Integer> entry : other.rejectedByReason.entrySet()) {
            merged.merge(entry.getKey(), entry.getValue(), Integer::sum);
        }
        return new PhysicsIngestSummary(
                delivered + other.delivered, droppedBySupersession + other.droppedBySupersession, merged);
    }
}
