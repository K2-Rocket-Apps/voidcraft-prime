package dev.voidcraft.client.lock;

import dev.voidcraft.model.sensor.ContactToken;

/**
 * Where a raised {@link LockCue} goes: the audio hook.
 *
 * <p>Called synchronously from {@link LockTracker#accept}, on the client thread, after the tracker's
 * own state already reflects the transition. An implementation must not call back into the tracker
 * and should return quickly; it decides whether and how loudly anything plays.
 */
@FunctionalInterface
public interface LockCueSink {

    /** A sink that ignores every cue: what runs until a sample exists. */
    LockCueSink NONE = (cue, contact) -> {
    };

    /**
     * A committed transition worth hearing.
     *
     * @param cue which moment it was
     * @param contact the observer's own handle on the lock it happened to
     */
    void raise(LockCue cue, ContactToken contact);
}
