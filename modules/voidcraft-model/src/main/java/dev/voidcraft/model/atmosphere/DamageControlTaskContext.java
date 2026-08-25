package dev.voidcraft.model.atmosphere;

import java.util.List;
import java.util.Objects;

/** Explainable, bounded operational context derived with a damage-control task. */
public record DamageControlTaskContext(
        String causeRef,
        List<String> affectedSystems,
        List<String> prerequisites,
        List<String> equipment,
        DamageControlTaskAccessibility accessibility,
        String recommendedAction) {

    private static final int MAX_ITEMS = 8;
    private static final int MAX_TEXT = 128;

    public DamageControlTaskContext {
        causeRef = requireText(causeRef, "cause ref");
        affectedSystems = bounded(affectedSystems, "affected systems");
        prerequisites = bounded(prerequisites, "prerequisites");
        equipment = bounded(equipment, "equipment");
        Objects.requireNonNull(accessibility, "accessibility");
        recommendedAction = requireText(recommendedAction, "recommended action");
    }

    /** Compatibility context for task producers that have no more specific causal state. */
    public static DamageControlTaskContext unspecified() {
        return new DamageControlTaskContext(
                "unspecified", List.of(), List.of(), List.of(), DamageControlTaskAccessibility.UNKNOWN,
                "inspect");
    }

    private static List<String> bounded(List<String> values, String name) {
        Objects.requireNonNull(values, name);
        if (values.size() > MAX_ITEMS) {
            throw new IllegalArgumentException(name + " exceeds " + MAX_ITEMS);
        }
        return values.stream().map(value -> requireText(value, name)).toList();
    }

    private static String requireText(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank() || value.length() > MAX_TEXT) {
            throw new IllegalArgumentException(name + " must be nonblank and at most " + MAX_TEXT + " characters");
        }
        return value;
    }
}
