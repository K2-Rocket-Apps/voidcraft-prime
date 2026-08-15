package dev.voidcraft.model.power;

/**
 * The server-owned operating mode of one reactor (generator node).
 *
 * <p>Only {@link #RUNNING} and {@link #SHUTTING_DOWN} produce output; the other modes hold the
 * output ceiling at zero. Transitions are made by {@link ReactorMath} so every mode change is a
 * deterministic function of commanded intent and thermal state, never a random event.
 *
 * <p>Ordinals are persisted by the reactor codec: the order is append-only. Reordering or
 * removing a constant silently corrupts every saved file whose ordinal still decodes in range.
 */
public enum ReactorMode {

    /** Producing power; the ceiling ramps toward the commanded or automatic target. */
    RUNNING,

    /** Orderly shutdown: the ceiling ramps to zero, then the reactor parks in {@link #SHUTDOWN}. */
    SHUTTING_DOWN,

    /** Cold and parked at zero output; restart is a commanded transition. */
    SHUTDOWN,

    /** Emergency shutdown: output dropped to zero at once and decay heat keeps arriving. */
    SCRAMMED,

    /** Restart sequence counting down; output stays at zero until it completes. */
    RESTARTING
}
