package dev.voidcraft.model.automation;

import java.util.Objects;

/**
 * WHEN an automation rule fires.
 *
 * @param kind what is watched
 * @param argument its argument, in the range {@link AutomationTriggerKind#value()} admits
 */
public record AutomationTrigger(AutomationTriggerKind kind, int argument) {

    public AutomationTrigger {
        Objects.requireNonNull(kind, "kind");
        if (!kind.value().admits(argument)) {
            throw new IllegalArgumentException("trigger " + kind + " does not admit " + argument);
        }
    }

    /** @return the trigger in words, after "When" */
    public String describe() {
        return kind.describe(argument);
    }
}
