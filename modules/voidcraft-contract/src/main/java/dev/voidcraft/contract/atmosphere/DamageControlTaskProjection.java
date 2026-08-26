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
        java.util.List<String> affectedSystems,
        java.util.List<String> prerequisites,
        java.util.List<String> equipment,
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
        affectedSystems = bounded(affectedSystems, "affected systems");
        prerequisites = bounded(prerequisites, "prerequisites");
        equipment = bounded(equipment, "equipment");
    }

    /** Compatibility constructor used by producers that do not retain richer task context yet. */
    public DamageControlTaskProjection(String kind, int cellX, int cellY, int cellZ, double severity) {
        this(kind, cellX, cellY, cellZ, severity, "unspecified", java.util.List.of(),
                java.util.List.of(), java.util.List.of(), "UNKNOWN", "inspect");
    }

    private static void requireText(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank() || value.length() > 32) {
            throw new IllegalArgumentException(name + " must be nonblank and at most 32 characters");
        }
    }

    private static java.util.List<String> bounded(java.util.List<String> values, String name) {
        Objects.requireNonNull(values, name);
        if (values.size() > 1) {
            throw new IllegalArgumentException(name + " exceeds its wire bound");
        }
        values.forEach(value -> requireText(value, name));
        return java.util.List.copyOf(values);
    }
}
