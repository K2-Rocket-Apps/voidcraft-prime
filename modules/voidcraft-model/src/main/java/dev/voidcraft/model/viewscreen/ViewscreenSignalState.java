package dev.voidcraft.model.viewscreen;

/**
 * The server-authoritative state a viewscreen publishes for its selected hull camera.
 *
 * <p>The client formats this value and may choose a matching presentation, but never derives it
 * from local chunks, component health, or power allocation. A camera can be physically present
 * and still have {@link #NO_SIGNAL}, which is why the state is distinct from a link coordinate.
 */
public enum ViewscreenSignalState {

    /** No linked camera exists, or its component cannot operate. */
    NO_SIGNAL,

    /** The linked camera is operable but the authoritative allocation served no power. */
    UNPOWERED,

    /** The linked camera is powered but its integrity is below the published damage threshold. */
    DEGRADED,

    /** The linked camera is operable, powered, and above its damage threshold. */
    LIVE
}
