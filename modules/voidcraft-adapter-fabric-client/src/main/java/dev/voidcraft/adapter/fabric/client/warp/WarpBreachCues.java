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
     * How long past the tick it was due a tear the server said waits for its ground is still held: 6 minutes, twice
     * the server's stand-down of a ship that waits that long ({@code MoveWaits.STAND_DOWN_TICKS}, 3,600). The end of
     * this crew's trip ({@link #crew}) is what lets one go; this is the net under it, for a client that heard neither
     * that nor how it ended.
     */
    public static final int HELD_TEAR_TICKS = 7_200;

    /** How long a chase she got away from is still held from when that was told: the 6 s it is pictured. */
    public static final int AWAY_TICKS = 120;

    /**
     * One break-in, now, from her CLOSING on: the Movie's chase from 17 s before her tear.
     *
     * @param host the bubble's ship, by her engine id
     * @param guest the chaser, likewise
     * @param role whose crew this client is: a chaser's, the bubble's or a mate's
     * @param side the side she comes in on: 0 behind, 1 above, 2 below
     * @param stage how it last stood
     * @param q seconds from her own tear, negative before it: the film's own clock; standing still once she got away
     * @param shake how hard the shake is now, 0 to 1; the film's curve is drawn under it
     * @param berth the Movie's berth she comes in at, 0 to 4
     * @param order her turn among those who tear in together, from 0
     * @param together how many tear in together
     * @param longest the longest of them, metres
     * @param away whether the ship chased outran her: the last that is told of it ({@link BreachStage#GOT_AWAY})
     */
    public record View(long host, long guest, BreachRole role, int side, BreachStage stage, double q, double shake,
            int berth, int order, int together, double longest, boolean away) {
    }

    private static final class Held {
        Warp.Breach cue;
        long tearAt;
        long shakeFrom;
        /** For a chase she got away from: when that was told, and the q it stands at. */
        long awayAt;
        double awayQ;
        /**
         * Whether this crew was told she was CLOSING: the server tells that only to a crew whose own scanner reads
         * her, so it is what lets the warning stand through the notice that follows it.
         */
        boolean warned;
        /** Whether the server said her tear waits for its ground: she is still coming, however late. */
        boolean waits;

        Held(Warp.Breach cue, long tearAt, long shakeFrom) {
            this.cue = cue;
            this.tearAt = tearAt;
            this.shakeFrom = shakeFrom;
        }
    }

    private final Map<List<Long>, Held> held = new LinkedHashMap<>();
    /** Whether this crew's record said TRANSIT when last looked at. */
    private boolean transit;

    /**
     * This crew's own warp record, every tick. When it leaves TRANSIT the trip is over, and with it every break-in told
     * for it: one whose ending was told to her crew while this player was not in it (dead and respawned, stepped or
     * beamed off) is not carried into the next trip. Only the edge does this: a cue told a tick before the record
     * says TRANSIT is kept. She got away is kept, for its 6 s; nothing of it is pictured outside TRANSIT anyway.
     *
     * @param state the state of this crew's record now
     */
    public void crew(Warp.State state) {
        boolean now = state == Warp.State.TRANSIT;
        if (transit && !now) {
            held.values().removeIf(h -> h.cue.stage() != BreachStage.GOT_AWAY);
        }
        transit = now;
    }

    /**
     * @param cue a cue the server sent this client
     * @param nanos when it arrived
     */
    public void told(Warp.Breach cue, long nanos) {
        Objects.requireNonNull(cue, "cue");
        List<Long> key = List.of(cue.host(), cue.guest());
        Held was = held.get(key);
        boolean warned = cue.stage() == BreachStage.CLOSING || (was != null && was.warned);
        switch (cue.stage()) {
            // Told again when her tear moves: the same break-in, its clock set again.
            case CLOSING -> held.put(key, new Held(cue, nanos + cue.tearInTicks() * TICK_NANOS, nanos));
            case BREAKING_IN -> held.put(key, new Held(cue, nanos + cue.tearInTicks() * TICK_NANOS, nanos));
            case TEAR -> held.put(key, new Held(cue, nanos, nanos));
            case JOINED -> {
                if (was != null) {
                    // Her place in the bubble: the tear's clock and its knock go on as they were.
                    Warp.Breach knock = was.cue;
                    was.cue = new Warp.Breach(BreachStage.JOINED, cue.role(), cue.host(), cue.guest(), cue.side(), 0,
                            knock.shakePermille(), knock.shakeTicks(), cue.berth(), cue.order(), cue.together(),
                            cue.longest());
                }
            }
            case GOT_AWAY -> {
                Held away = new Held(cue, was != null ? was.tearAt : nanos, nanos);
                away.awayAt = nanos;
                away.awayQ = was != null ? qOf(was, nanos) : 0;
                held.put(key, away);
            }
            case FAILED -> held.remove(key);
            // Her ground is not there yet: what is seen of it stays at the wall until TEAR or FAILED is told.
            case HELD -> {
                Held waiting = was != null ? was : new Held(new Warp.Breach(BreachStage.BREAKING_IN, cue.role(),
                        cue.host(), cue.guest(), cue.side(), 0, 0, 0, cue.berth(), cue.order(), cue.together(),
                        cue.longest()), nanos, nanos);
                waiting.waits = waiting.cue.stage() == BreachStage.CLOSING
                        || waiting.cue.stage() == BreachStage.BREAKING_IN;
                held.put(key, waiting);
            }
            // Her own Helm answers: WarpHelmFree's.
            case FREE -> {
            }
        }
        Held now = held.get(key);
        if (now != null) {
            now.warned = warned;
        }
    }

    /**
     * The master plan's warnings for this crew's bridge, from what it holds: BREACHED while a chaser torn into her
     * bubble is still held (the film's 5 s), else CLOSING while a ship this crew was warned of is still to come. A
     * chaser's own crew get neither: her break-in is her film. Empty when there is nothing to say.
     *
     * @param nanos now
     * @return the warning, the breach first
     */
    public Optional<WarpBreachAlert> alert(long nanos) {
        int torn = 0;
        int closing = 0;
        long first = Long.MAX_VALUE;
        for (Held h : held.values()) {
            if (h.cue.role() == BreachRole.CHASER || over(h, nanos)) {
                continue;
            }
            BreachStage stage = h.cue.stage();
            if ((stage == BreachStage.TEAR || stage == BreachStage.JOINED)
                    && nanos - h.tearAt <= HOLD_TICKS * TICK_NANOS) {
                torn++;
            } else if ((stage == BreachStage.CLOSING || stage == BreachStage.BREAKING_IN) && h.warned
                    && (h.waits || nanos <= h.tearAt)) {
                closing++;
                first = Math.min(first, Math.max(0, h.tearAt - nanos));
            }
        }
        if (torn > 0) {
            return Optional.of(new WarpBreachAlert(WarpBreachAlert.Kind.BREACHED, torn, 0, closing));
        }
        if (closing > 0) {
            int ticks = (int) Math.min(Integer.MAX_VALUE, (first + TICK_NANOS - 1) / TICK_NANOS);
            return Optional.of(new WarpBreachAlert(WarpBreachAlert.Kind.CLOSING, closing, ticks, 0));
        }
        return Optional.empty();
    }

    /** @return whether nothing more of it is shown; one held for its ground is given up only long after */
    private static boolean over(Held h, long nanos) {
        return switch (h.cue.stage()) {
            case GOT_AWAY -> nanos - h.awayAt > AWAY_TICKS * TICK_NANOS;
            case BREAKING_IN, CLOSING -> nanos - h.tearAt > (h.waits ? HELD_TEAR_TICKS : LATE_TEAR_TICKS) * TICK_NANOS;
            default -> nanos - h.tearAt > HOLD_TICKS * TICK_NANOS;
        };
    }

    private static double qOf(Held h, long nanos) {
        return (nanos - h.tearAt) / (double) (20 * TICK_NANOS);
    }

    /**
     * @param nanos now
     * @return every break-in in hand, closing ones too, in the order they were told
     */
    public List<View> views(long nanos) {
        List<View> out = new ArrayList<>();
        held.values().removeIf(h -> over(h, nanos));
        for (Held h : held.values()) {
            boolean away = h.cue.stage() == BreachStage.GOT_AWAY;
            double q = away ? h.awayQ : qOf(h, nanos);
            boolean shaking = !away && nanos - h.shakeFrom <= h.cue.shakeTicks() * TICK_NANOS;
            double shake = shaking ? h.cue.shakePermille() / 1000.0 : 0.0;
            out.add(new View(h.cue.host(), h.cue.guest(), h.cue.role(), h.cue.side(), h.cue.stage(), q, shake,
                    h.cue.berth(), h.cue.order(), h.cue.together(), h.cue.longest(), away));
        }
        return out;
    }

    /**
     * @param nanos now
     * @return the latest ship told closing on this crew's, until she is due; one of {@link #views}
     */
    public Optional<Warp.Breach> closing(long nanos) {
        Warp.Breach latest = null;
        for (Held h : held.values()) {
            if (h.cue.stage() == BreachStage.CLOSING && nanos <= h.tearAt) {
                latest = h.cue;
            }
        }
        return Optional.ofNullable(latest);
    }

    /** Forgets everything: the connection closed. */
    public void clear() {
        held.clear();
        transit = false;
    }
}
