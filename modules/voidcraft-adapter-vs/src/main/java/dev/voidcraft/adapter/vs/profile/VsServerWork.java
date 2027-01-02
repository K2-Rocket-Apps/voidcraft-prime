package dev.voidcraft.adapter.vs.profile;

import dev.voidcraft.model.profile.EngineProbe;

/**
 * What the tick overlay is told of Valkyrien Skies 2's work on the server thread. {@link VsTickWeaver} puts calls to
 * {@link #tickOpened}, {@link #tickClosed}, {@link #engineEnter} and {@link #engineLeave} into the game's own classes,
 * round the engine's four server-tick hooks, so their names are kept in the protected jar ({@code voidcraft.pro}).
 * Voidcraft's own work inside those hooks is bracketed by {@link #voidcraftEnter} and {@link #voidcraftLeave}.
 *
 * <p>Nothing is measured here: each call is one read of the observer and one call to it, and the observer (the
 * profiler's ledger) reads no clock unless somebody with access watches. Server thread only. The Voidcraft brackets
 * are also reached from the client thread (the dragger runs on both sides), and there they do nothing: only the
 * thread that last opened a tick or entered the engine is told.
 */
public final class VsServerWork {

    private static volatile EngineProbe probe = EngineProbe.OFF;
    private static volatile Thread server;

    private VsServerWork() {
    }

    /**
     * @param observer told of the engine's work, or {@link EngineProbe#OFF} (also for null) to tell nobody
     */
    public static void observe(EngineProbe observer) {
        probe = observer == null ? EngineProbe.OFF : observer;
        server = null;
    }

    /** The first thing the server's whole tick does. Called from woven code only. */
    public static void tickOpened() {
        server = Thread.currentThread();
        probe.tickOpened();
    }

    /** The last thing the server's whole tick does. Called from woven code only. */
    public static void tickClosed() {
        probe.tickClosed();
    }

    /** One of Valkyrien Skies 2's server-tick hooks begins. Called from woven code only. */
    public static void engineEnter() {
        server = Thread.currentThread();
        probe.engineEnter();
    }

    /** That hook ends. Called from woven code only. */
    public static void engineLeave() {
        probe.engineLeave();
    }

    /** Voidcraft's work, called by the engine, begins; nothing on any thread but the server's. */
    public static void voidcraftEnter() {
        if (Thread.currentThread() == server) {
            probe.voidcraftEnter();
        }
    }

    /** That work ends. Pair it with {@link #voidcraftEnter} on the same thread, in a {@code finally}. */
    public static void voidcraftLeave() {
        if (Thread.currentThread() == server) {
            probe.voidcraftLeave();
        }
    }
}
