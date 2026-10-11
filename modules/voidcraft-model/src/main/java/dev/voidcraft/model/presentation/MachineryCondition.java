package dev.voidcraft.model.presentation;

import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import java.util.Objects;

/** Persistent presentation of committed integrity and availability, never a gameplay input. */
public enum MachineryCondition {
    OFFLINE,
    ACTIVE,
    DAMAGED;

    /** Damage takes precedence even when an injured component can still work. */
    public static MachineryCondition of(
            ComponentHealth health, ComponentOperatingState state, boolean available) {
        Objects.requireNonNull(health, "health");
        Objects.requireNonNull(state, "state");
        if (health.current() < health.maximum()) {
            return DAMAGED;
        }
        return state == ComponentOperatingState.OPERATIONAL && available ? ACTIVE : OFFLINE;
    }
}
