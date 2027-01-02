package dev.voidcraft.model.profile;

/**
 * Where the ship engine's own work on the server thread begins and ends, told by the engine's adapter; measurement
 * only, nothing may be decided from it. Server thread only: the adapter calls it from nowhere else.
 *
 * <p>{@link #tickOpened} and {@link #tickClosed} are the first and last things the server's whole tick does, so the
 * engine's work before Voidcraft's start-of-tick callback and after its end-of-tick callback lies between them.
 * {@link #engineEnter} and {@link #engineLeave} bracket each of the engine's own calls in the tick, and
 * {@link #voidcraftEnter} and {@link #voidcraftLeave} bracket Voidcraft's work the engine calls from inside one (its
 * event listeners and Voidcraft's changes to the engine), which stays Voidcraft's.
 */
public interface EngineProbe {
    EngineProbe OFF = new EngineProbe() { };

    /** The server's whole tick begins. */
    default void tickOpened() { }

    /** The server's whole tick ends. */
    default void tickClosed() { }

    /** One of the engine's own calls begins. */
    default void engineEnter() { }

    /** That call ends. */
    default void engineLeave() { }

    /** Voidcraft's work, called by the engine, begins. */
    default void voidcraftEnter() { }

    /** That work ends. */
    default void voidcraftLeave() { }
}
