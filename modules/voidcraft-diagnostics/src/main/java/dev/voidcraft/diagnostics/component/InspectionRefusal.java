package dev.voidcraft.diagnostics.component;

/** Named refusal reasons that disclose no component or ship state. */
public enum InspectionRefusal {
    UNAUTHORIZED,
    NOT_FOUND,
    RATE_LIMITED,
    TOO_MANY_PRINCIPALS,
    STALE_TICK
}
