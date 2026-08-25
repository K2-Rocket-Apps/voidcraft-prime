package dev.voidcraft.contract.atmosphere;

import java.util.Objects;

/** Entitled-client localized damage-control task hook. */
public record DamageControlTaskProjection(
        String kind,
        int cellX,
        int cellY,
        int cellZ,
        double severity,
        String causeRef,
        int affectedSystemCount,
        int prerequisiteCount,
        int equipmentCount,
        String accessibility,
        String recommendedAction) {

    public DamageControlTaskProjection {
        Objects.requireNonNull(kind, "kind");
        requireText(causeRef, "cause ref");
        requireText(accessibility, "accessibility");
        requireText(recommendedAction, "recommended action");
        if (!Double.isFinite(severity) || severity < 0.0 || severity > 1.0) {
            throw new IllegalArgumentException("task severity must be in [0, 1]");
        }
        if (affectedSystemCount < 0 || prerequisiteCount < 0 || equipmentCount < 0) {
            throw new IllegalArgumentException("task context counts must be non-negative");
        }
    }

    /** Compatibility constructor used by producers that do not retain richer task context yet. */
    public DamageControlTaskProjection(String kind, int cellX, int cellY, int cellZ, double severity) {
        this(kind, cellX, cellY, cellZ, severity, "unspecified", 0, 0, 0, "UNKNOWN", "inspect");
    }

    private static void requireText(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank() || value.length() > 128) {
            throw new IllegalArgumentException(name + " must be nonblank and at most 128 characters");
        }
    }
}
