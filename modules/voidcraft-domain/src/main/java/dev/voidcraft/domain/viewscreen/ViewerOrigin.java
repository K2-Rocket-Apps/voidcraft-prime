package dev.voidcraft.domain.viewscreen;

/**
 * Where a purported change to a ship's main viewer came from.
 *
 * <p>The server owns the selection. A {@link #CLIENT} origin is refused even when it names a real
 * ship and a legal request, exactly as a client-origin shield or weapon mutation is: a client asks
 * through a console's seat, whose command the pipeline admits and a server-side handler applies.
 */
public enum ViewerOrigin {

    /** The command pipeline's handler, or the server restoring a saved selection. */
    SERVER,

    /** Anything a client sent directly. */
    CLIENT
}
