package dev.voidcraft.model.viewscreen;

import java.util.Objects;

/**
 * Whether one hull sector has a camera that can feed the viewer, as the server resolved it (ADR-0078
 * D1). A control for a sector whose camera cannot show a picture is drawn disabled, and says why.
 *
 * <p>The declaration order is a wire contract (three bits per sector in the viewer's status words) and
 * runs from worst to best, so the better of two states is the one with the higher ordinal.
 */
public enum ViewerSectorState {

    /** No camera on the hull looks this way. */
    ABSENT,

    /** Its cameras are destroyed or inoperative. */
    NO_SIGNAL,

    /** Its best camera is intact but the power solve served it nothing. */
    UNPOWERED,

    /** Its best camera is powered but damaged: a picture, with scanlines. */
    DEGRADED,

    /** A healthy, powered camera. */
    LIVE;

    /**
     * Whether a view of this sector shows a picture at all.
     *
     * @return true for {@link #DEGRADED} and {@link #LIVE}
     */
    public boolean selectable() {
        return this == DEGRADED || this == LIVE;
    }

    /**
     * The sector state one camera's signal gives.
     *
     * @param signal the camera's resolved signal
     * @return the matching state
     */
    public static ViewerSectorState of(ViewscreenSignalState signal) {
        Objects.requireNonNull(signal, "signal");
        return switch (signal) {
            case NO_SIGNAL -> NO_SIGNAL;
            case UNPOWERED -> UNPOWERED;
            case DEGRADED -> DEGRADED;
            case LIVE -> LIVE;
        };
    }

    /**
     * The signal a screen showing this sector publishes.
     *
     * @return {@link ViewscreenSignalState#NO_SIGNAL} for a sector with no camera at all
     */
    public ViewscreenSignalState signal() {
        return switch (this) {
            case ABSENT, NO_SIGNAL -> ViewscreenSignalState.NO_SIGNAL;
            case UNPOWERED -> ViewscreenSignalState.UNPOWERED;
            case DEGRADED -> ViewscreenSignalState.DEGRADED;
            case LIVE -> ViewscreenSignalState.LIVE;
        };
    }

    /**
     * The better of two states.
     *
     * @param other the other state
     * @return whichever shows more
     */
    public ViewerSectorState better(ViewerSectorState other) {
        Objects.requireNonNull(other, "other");
        return other.ordinal() > ordinal() ? other : this;
    }

    /**
     * The state with a wire ordinal, or {@link #ABSENT} for one out of range.
     *
     * @param ordinal the ordinal
     * @return the state
     */
    public static ViewerSectorState ofOrdinal(int ordinal) {
        ViewerSectorState[] states = values();
        return ordinal >= 0 && ordinal < states.length ? states[ordinal] : ABSENT;
    }
}
