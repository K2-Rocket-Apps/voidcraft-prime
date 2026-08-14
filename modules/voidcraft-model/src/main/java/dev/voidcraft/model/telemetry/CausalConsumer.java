package dev.voidcraft.model.telemetry;

/** A bounded causal entry's declared consumers. */
public enum CausalConsumer {
    PRESENTATION,
    TASK,
    ALERT,
    DIAGNOSTIC,
    TEST
}
