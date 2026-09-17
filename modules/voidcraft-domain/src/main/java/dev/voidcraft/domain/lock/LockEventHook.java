package dev.voidcraft.domain.lock;

/**
 * Where committed lock changes go for presentation and diagnostics.
 *
 * <p>A domain interface with a default no-op, exactly like {@code ProjectileEffectHook}: the
 * simulation does not depend on anybody listening, and a server with no presentation wired runs
 * identically. The composition root supplies the implementation that decides what, if anything,
 * reaches a client.
 */
public interface LockEventHook {

    /**
     * A lock changed state.
     *
     * @param event the committed change
     */
    default void onLockChanged(LockChangeEvent event) {
        // Presentation is optional; the simulation does not depend on anybody listening.
    }
}
