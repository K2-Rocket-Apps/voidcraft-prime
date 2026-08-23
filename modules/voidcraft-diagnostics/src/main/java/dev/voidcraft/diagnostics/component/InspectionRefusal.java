package dev.voidcraft.diagnostics.component;

/** Named refusal reasons that disclose no component or ship state. */
public enum InspectionRefusal {
    UNAUTHORIZED,
    NOT_FOUND,
    RATE_LIMITED,
    TOO_MANY_PRINCIPALS,
    STALE_TICK,

    /**
     * The request itself was larger than the surface will answer.
     *
     * <p>Distinct from {@link #RATE_LIMITED}, which is about how often a principal asked. Reusing
     * that name for a size refusal made the two indistinguishable to the caller and to a test.
     */
    REQUEST_TOO_LARGE
}
