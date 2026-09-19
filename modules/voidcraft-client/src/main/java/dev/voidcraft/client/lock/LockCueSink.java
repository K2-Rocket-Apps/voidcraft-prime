package dev.voidcraft.client.lock;

import dev.voidcraft.model.sensor.ContactToken;

/**
 * Where a raised {@link LockCue} goes: the audio hook.
 *
 * <p>Called synchronously from {@link LockTracker#accept}, on the client thread, <em>after</em> the
 * tracker has finished updating every lock in the report and committed all of them, so a sink that
 * looks back at the tracker sees the complete picture. An implementation must not call
 * {@link LockTracker#accept} again and should return quickly; it decides whether and how loudly
 * anything plays. If it throws, the tracker is unharmed, the cues after it are still delivered, and
 * the first failure is rethrown to the caller of {@code accept}.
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
