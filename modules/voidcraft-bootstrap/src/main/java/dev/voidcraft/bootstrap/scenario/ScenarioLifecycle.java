package dev.voidcraft.bootstrap.scenario;

/**
 * Where one scenario run is in its life.
 *
 * <p>{@link #SETUP} builds the stage, the ships and the crews; {@link #READY} is the moment the
 * crews are seated and nothing has been pressed yet; {@link #RUNNING} is the engagement. A run ends
 * in exactly one of {@link #COMPLETED}, {@link #FAILED} or {@link #CANCELLED}, and keeps its
 * battlefield standing for inspection until it is stopped, when it passes through {@link #CLEANUP}
 * to {@link #CLEANED}.
 */
public enum ScenarioLifecycle {
    SETUP,
    READY,
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED,
    CLEANUP,
    CLEANED;

    /** @return whether the run is still advancing */
    public boolean advancing() {
        return this == SETUP || this == READY || this == RUNNING;
    }

    /** @return whether the run has an outcome, successful or not */
    public boolean ended() {
        return this == COMPLETED || this == FAILED || this == CANCELLED;
    }
}
