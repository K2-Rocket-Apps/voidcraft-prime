package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.BreachRole;
import dev.voidcraft.model.warp.Warp.BreachStage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * ADR-0187 C7: what this client holds of the break-ins its crew were told of, as the look reads them. Nothing here is
 * decided on the client: the server tells the tear ahead ({@link BreachStage#BREAKING_IN}), tells it again when the
 * chaser's move is really made ({@link BreachStage#TEAR}, which puts the film's q at zero), and tells how it ended.
 *
 * <p>The shake is a strength for a length from its cue, never a place or an offset: nobody is moved by it, and a
 * client with reduced motion draws none of it. Times are {@link System#nanoTime()} readings, so a frame between ticks
 * reads its own q. Client thread only.
 */
public final class WarpBreachCues {

    /** One tick, in nanoseconds. */
    public static final long TICK_NANOS = 50_000_000L;
    /** How long past the tear a break-in is still held: the film runs to 4.4 s. */
    public static final int HOLD_TICKS = 100;
    /**
     * How long past the tick it was told for a tear that has not come is still waited for: 30 s. The server makes the
     * move late when her chunks are slow (up to its chunk wait past the tear), when her journal is saved again, or when
     * it runs below 20 ticks a second; it tells TEAR when it does, or FAILED. A break-in dropped and told again would
     * fade and start its film over; one the server said nothing more of is let go here.
     */
    public static final int LATE_TEAR_TICKS = 600;

    /**
     * One break-in, now.
     *
     * @param host the bubble's ship, by her engine id
     * @param guest the chaser, likewise
     * @param role whose crew this client is: the chaser's or the bubble's
     * @param side the side she comes in on: 0 behind, 1 above, 2 below
     * @param stage how it last stood
     * @param q seconds from the tear, negative before it: the film's own clock
     * @param shake how hard the shake is now, 0 to 1; the film's curve is drawn under it
     */
    public record View(long host, long guest, BreachRole role, int side, BreachStage stage, double q, double shake) {
        int berth() {
            return dev.voidcraft.model.warp.ChaseBerths.of(side, 0);
        }

        int order() {
            return 0;
        }

        int together() {
            return 1;
        }

        double longest() {
            return 0;
        }

        /** @return whether the chased ship outran her: the last that is told of it, its q standing still */
        boolean away() {
            return false;
        }
    }

    private static final class Held {
        Warp.Breach cue;
        long tearAt;
        long shakeFrom;

        Held(Warp.Breach cue, long tearAt, long shakeFrom) {
            this.cue = cue;
            this.tearAt = tearAt;
            this.shakeFrom = shakeFrom;
        }
    }

    private final Map<List<Long>, Held> held = new LinkedHashMap<>();
    private Warp.Breach closing;
    private long closingUntil;

    /**
     * @param cue a cue the server sent this client
     * @param nanos when it arrived
     */
    public void told(Warp.Breach cue, long nanos) {
        Objects.requireNonNull(cue, "cue");
        List<Long> key = List.of(cue.host(), cue.guest());
        switch (cue.stage()) {
            case CLOSING -> {
                closing = cue;
                closingUntil = nanos + cue.tearInTicks() * TICK_NANOS;
            }
            case BREAKING_IN -> {
                held.put(key, new Held(cue, nanos + cue.tearInTicks() * TICK_NANOS, nanos));
                if (closing != null && closing.guest() == cue.guest()) {
                    closing = null;
                }
            }
            case TEAR -> held.put(key, new Held(cue, nanos, nanos));
            case JOINED -> {
                Held was = held.get(key);
                if (was != null) {
                    // Her place in the bubble: the tear's clock and its knock go on as they were.
                    Warp.Breach knock = was.cue;
                    was.cue = new Warp.Breach(BreachStage.JOINED, cue.role(), cue.host(), cue.guest(), cue.side(), 0,
                            knock.shakePermille(), knock.shakeTicks());
                }
            }
            case FAILED -> {
                held.remove(key);
                // Her chase came to nothing: the warning that she was closing ends with it.
                if (closing != null && closing.guest() == cue.guest()) {
                    closing = null;
                }
            }
        }
    }

    /**
     * @param nanos now
     * @return every break-in in hand, in the order they were told
     */
    public List<View> views(long nanos) {
        List<View> out = new ArrayList<>();
        held.values().removeIf(h -> nanos - h.tearAt > (h.cue.stage() == BreachStage.BREAKING_IN ? LATE_TEAR_TICKS
                : HOLD_TICKS) * TICK_NANOS);
        for (Held h : held.values()) {
            double q = (nanos - h.tearAt) / (double) (20 * TICK_NANOS);
            boolean shaking = nanos - h.shakeFrom <= h.cue.shakeTicks() * TICK_NANOS;
            double shake = shaking ? h.cue.shakePermille() / 1000.0 : 0.0;
            out.add(new View(h.cue.host(), h.cue.guest(), h.cue.role(), h.cue.side(), h.cue.stage(), q, shake));
        }
        return out;
    }

    /**
     * @param nanos now
     * @return the ship her scanner reads closing on this crew's, until she is due
     */
    public Optional<Warp.Breach> closing(long nanos) {
        if (closing != null && nanos > closingUntil) {
            closing = null;
        }
        return Optional.ofNullable(closing);
    }

    /** Forgets everything: the connection closed. */
    public void clear() {
        held.clear();
        closing = null;
    }
}
