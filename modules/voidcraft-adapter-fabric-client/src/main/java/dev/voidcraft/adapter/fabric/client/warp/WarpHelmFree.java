package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.BreachRole;
import dev.voidcraft.model.warp.Warp.BreachStage;
import java.util.Objects;
import java.util.OptionalLong;

/**
 * When the server said this crew's Helm answers again inside the bubble they broke into (ADR-0187 D13, the exacthull
 * review's finding 3): the moment it let their ship go after her lead, sent as {@link BreachStage#FREE} to her own
 * crew only, and only for a ship that did join. The Warp camera's prompt reads it rather than counting the lead on
 * this client's clock, which is wrong whenever the server runs slow.
 *
 * <p>Pure; the client thread's.
 */
public final class WarpHelmFree {

    private long freeAt;
    private boolean free;

    /**
     * @param cue a cue the server sent this client
     * @param nanos when it arrived, by the client's clock
     */
    public void told(Warp.Breach cue, long nanos) {
        Objects.requireNonNull(cue, "cue");
        if (cue.role() != BreachRole.CHASER) {
            return;
        }
        switch (cue.stage()) {
            case FREE -> {
                freeAt = nanos;
                free = true;
            }
            // A break-in of her own begins, or hers came to nothing: whatever was said before is over.
            case CLOSING, BREAKING_IN, HELD, TEAR, FAILED, GOT_AWAY -> free = false;
            default -> {
            }
        }
    }

    /**
     * @return when the server let this crew's ship fly in the bubble she broke into, by the client's clock in
     *     nanoseconds; empty until it does, and again once another break-in of hers begins, one comes to nothing, or
     *     the connection ends. It does not end with her trip: a reader asks her crew record whether she still flies
     *     in a bubble.
     */
    public OptionalLong since() {
        return free ? OptionalLong.of(freeAt) : OptionalLong.empty();
    }

    /** The trip is over, or the connection: nothing is said any more. */
    public void clear() {
        free = false;
    }
}
