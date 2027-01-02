package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.model.warp.Warp;
import java.util.Optional;

/**
 * Whose the Warp camera is, and when it closes (live finding, 2026-12-29: it flipped to the player's eyes and back and
 * then closed by itself while she charged, "WARP-CAMERA closed: state=READY off=61", because a player whose feet were
 * off her deck was aboard nothing before ENGAGING).
 *
 * <p>Once open it belongs to the ship it was opened on, whatever carries the player or does not. It closes only for
 * the key, a hurt, a real step out of her bubble ({@link #OUT_TICKS} ticks running clearly past it, but nearer than a
 * jump), her being nowhere this client can find for {@link #LOST_NANOS}, or the end of the trip (a second after a warp
 * called off before the snap, the arrival's watch after one that went). A distance past her bubble of a jump or more,
 * or one the client cannot tell, is her jump parting them for a few frames, not their feet. Between, every frame has a
 * camera: the hull as this client has her now, or as it last had her ({@link #frame}).
 *
 * <p>Pure; the render thread's.
 */
final class WarpCameraKeeper {

    /** Why the camera closed. */
    enum Close {
        KEY, HURT, LEFT_BUBBLE, LOST, TRIP_OVER;

        /** @return whether one who watched from a console is at it again: not when hurt, nor when no longer aboard */
        boolean backToConsole() {
            return this == KEY || this == TRIP_OVER;
        }
    }

    /** How many client ticks running out of her bubble is a real step out of it. */
    static final int OUT_TICKS = WarpStepOff.WAIT_TICKS;
    /** How long she may be nowhere this client can find before the camera gives her up. */
    static final long LOST_NANOS = 10_000_000_000L;
    /** How long a warp called off before the snap is still watched, seconds. */
    static final double CALLED_OFF_WATCHED = 1.0;

    private boolean open;
    private long ship = -1;
    private boolean snapped;
    private long endAt;
    private int out;
    private long lostSince = -1;
    private Object last;

    /**
     * Opens it on a ship.
     *
     * @param id the ship's client id
     * @param now the clock, nanoseconds
     */
    void open(long id, long now) {
        open = true;
        ship = id;
        snapped = false;
        endAt = 0;
        out = 0;
        lostSince = -1;
        last = null;
    }

    /** Closes it. */
    void close() {
        open = false;
        ship = -1;
        last = null;
    }

    /** @return whether it is open */
    boolean isOpen() {
        return open;
    }

    /** @return the ship it watches, -1 when closed */
    long ship() {
        return ship;
    }

    /**
     * One client tick.
     *
     * @param now the clock, nanoseconds
     * @param state her drive's state, as her crew is told it
     * @param pastBubble how far past her bubble the player is, metres; unbounded when the client cannot tell
     * @param hurt whether the player was hurt this tick
     * @param arrivalWatched how long her arrival is watched, seconds
     * @return why it closes now, empty when it stays open
     */
    Optional<Close> tick(long now, Warp.State state, double pastBubble, boolean hurt, double arrivalWatched) {
        if (!open) {
            return Optional.empty();
        }
        if (hurt) {
            return closed(Close.HURT);
        }
        if (state == Warp.State.TRANSIT || state == Warp.State.DROPPING_OUT || state == Warp.State.ARRIVING) {
            snapped = true;
        }
        if (watchable(state)) {
            endAt = 0;
        } else if (endAt == 0) {
            endAt = now;
        }
        if (endAt != 0 && now - endAt >= (snapped ? arrivalWatched : CALLED_OFF_WATCHED) * 1e9) {
            return closed(Close.TRIP_OVER);
        }
        if (Double.isNaN(pastBubble) || pastBubble >= WarpStepOff.JUMP_METRES) {
            out = 0;
            lostSince = lostSince < 0 ? now : lostSince;
            return now - lostSince >= LOST_NANOS ? closed(Close.LOST) : Optional.empty();
        }
        lostSince = -1;
        out = pastBubble > 0 ? out + 1 : 0;
        return out >= OUT_TICKS ? closed(Close.LEFT_BUBBLE) : Optional.empty();
    }

    /**
     * One frame's hull: as this client has her now, or as it last had her while she is nowhere (her jump has just
     * moved her thousands of metres), so that no frame between falls back to the player's own eyes.
     *
     * @param <T> the hull's type
     * @param now her hull this frame, empty when this client has her nowhere
     * @return the hull to frame, empty only when it is closed
     */
    @SuppressWarnings("unchecked")
    <T> Optional<T> frame(Optional<T> now) {
        if (!open) {
            return Optional.empty();
        }
        if (now.isPresent()) {
            last = now.get();
            return now;
        }
        return Optional.ofNullable((T) last);
    }

    /** @return whether her state is one the camera watches her in, rather than one it watches her come out of */
    static boolean watchable(Warp.State state) {
        return state == Warp.State.VALIDATING || state == Warp.State.CHARGING || state == Warp.State.READY
                || state == Warp.State.ENGAGING || state == Warp.State.TRANSIT;
    }

    private Optional<Close> closed(Close why) {
        close();
        return Optional.of(why);
    }
}
