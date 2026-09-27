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

    private static final int MAX_ITEMS = 1;
    private static final int MAX_TEXT = 32;

    public DamageControlTaskContext {
        causeRef = requireText(causeRef, "cause ref");
        affectedSystems = bounded(affectedSystems, "affected systems");
        prerequisites = bounded(prerequisites, "prerequisites");
        equipment = bounded(equipment, "equipment");
        Objects.requireNonNull(accessibility, "accessibility");
        recommendedAction = requireText(recommendedAction, "recommended action");
    }

    /**
     * A free-text field fitted to this context's bound: blank becomes {@code "unspecified"}, and a
     * longer one keeps its head and is marked cut. A damage plan's cause reference may run to 256
     * characters and a secondary's grows with every generation, so a producer that copies one in
     * fits it here rather than throwing — which, before ADR-0068, cost a tick's fire tasks or a
     * seat's whole bridge readout.
     *
     * @param value the text
     * @return a value this context accepts
     */
    public static String fit(String value) {
        if (value == null || value.isBlank()) {
            return "unspecified";
        }
        String trimmed = value.strip();
        return trimmed.length() <= MAX_TEXT ? trimmed : trimmed.substring(0, MAX_TEXT - 1) + "~";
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
