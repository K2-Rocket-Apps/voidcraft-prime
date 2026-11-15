package dev.voidcraft.model.automation;

import java.util.Objects;

/**
 * IF: one reading compared with one value.
 *
 * @param kind what is read
 * @param comparison how it is compared; an ordered comparison only for an ordered reading
 * @param value the value, in the range {@link AutomationConditionKind#value()} admits
 */
public record AutomationCondition(AutomationConditionKind kind, AutomationComparison comparison, int value) {

    public AutomationCondition {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(comparison, "comparison");
        if (!kind.value().admits(value)) {
            throw new IllegalArgumentException("condition " + kind + " does not admit " + value);
        }
        if (comparison.ordered() && !kind.ordered()) {
            throw new IllegalArgumentException("condition " + kind + " cannot be compared " + comparison);
        }
    }

    /** @return the condition in words */
    public String describe() {
        return kind.describe(comparison, value);
    }
}
