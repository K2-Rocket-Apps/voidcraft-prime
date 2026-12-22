package dev.voidcraft.client.warp;

import dev.voidcraft.model.audio.CombatCue;
import java.util.Objects;
import java.util.Optional;

/**
 * When a warp cue of the crew's own ship starts, so that its loudest moment falls on the picture's (Boreshot). A step
 * of her drive sounds as its record comes, but for the drop-out, whose thump belongs to the moment she goes through the
 * muzzle ({@link WarpConductor#MUZZLE_SECONDS}) and lies sooner than that in the sample. The samples are as they were.
 *
 * <p>The others already fall right. The spin-up's swell is three seconds long, as the spin-up is, the jump cracks at
 * its first instant, on the shot, and the abort's first blow is the bore starting to cave in.
 *
 * <p>Not thread safe; the client thread owns it.
 */
public final class WarpCueTimer {

    /** Where the thump is in the drop-out's sample ({@code scripts/render-warp-sounds.py}). */
    static final double DROP_OUT_THUMP_SECONDS = .34;
    /** Half a client tick: a cue starts on the tick nearest its moment. */
    static final long HALF_TICK_NANOS = 25_000_000L;

    private CombatCue waiting;
    private long at;

    /**
     * @param cue a warp cue
     * @return how long after its record it starts, nanoseconds
     */
    static long delayNanos(CombatCue cue) {
        return cue == CombatCue.WARP_DROP_OUT
                ? Math.round((WarpConductor.MUZZLE_SECONDS - DROP_OUT_THUMP_SECONDS) * 1e9) : 0;
    }

    /**
     * A step of her drive has a sound. It takes the place of one still waiting: she has gone on to the next step.
     *
     * @param cue the sound
     * @param now the clock ({@link WarpClock}), nanoseconds
     * @return the sound if it starts now; otherwise {@link #due} answers it when it does
     */
    public Optional<CombatCue> start(CombatCue cue, long now) {
        long delay = delayNanos(Objects.requireNonNull(cue, "cue"));
        waiting = delay == 0 ? null : cue;
        at = now + delay;
        return delay == 0 ? Optional.of(cue) : Optional.empty();
    }

    /**
     * Asked once a client tick.
     *
     * @param now the clock
     * @return the sound that was waiting, once, when its moment has come
     */
    public Optional<CombatCue> due(long now) {
        if (waiting == null || now < at - HALF_TICK_NANOS) {
            return Optional.empty();
        }
        CombatCue cue = waiting;
        waiting = null;
        return Optional.of(cue);
    }

    /** Whatever is waiting is not played: its player has left her, or the server. */
    public void cancel() {
        waiting = null;
    }
}
