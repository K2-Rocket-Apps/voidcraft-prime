package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.domain.warp.SlipstreamPace;
import dev.voidcraft.domain.warp.SlipstreamSolve;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

/**
 * ADR-0187 D20: how the chase times the transits it flies. A chaser under SLIPSTREAM flies to the ship she chases, not
 * to the far end: the tick before she would pass her she is put level with her and timed to come out with her, and she
 * holds station there at her pace, following it as far as her own drive can, until the tear ({@link #keepChasers}). A
 * ship chased whose break-in came too late for its film waits at the end of her lane for it ({@link #holdHosts}), and
 * is let go to her own pace once none needs her. Every pursuit is solved by each ship's own drive's pace
 * ({@link #natural}), whatever the chase has her flying at.
 *
 * <p>Pure: the runtime gives it the lanes ({@link Transits}) on the server thread. Held in memory, as the pursuits
 * are: a restart ends both, and a ship it held flies on at the pace it was last given.
 */
final class ChasePacer {

    /** The transits the pacer reads and writes. */
    interface Transits {
        /** @return her run on her lane while she is in transit on it, else empty */
        Optional<SlipstreamSolve.Run> run(ShipKey ship);

        /** @return the bubble a ship flies in: her group's leader, or herself */
        ShipKey hostOf(ShipKey chased);

        /** @return whether both are on one lane from one end */
        boolean sameLane(ShipKey one, ShipKey other);

        /** @return whether she rides another's bubble already */
        boolean inBubble(ShipKey ship);

        /** Rebases her at {@code permille} now (never behind where she is) and ends her transit on {@code end}. */
        void keep(ShipKey ship, int permille, long end);

        /** Ends the rest of her transit on {@code end}, from where she is now. */
        void retime(ShipKey ship, long end);

        /** What the server log is told. */
        default void log(String line) {
        }
    }

    private final Map<ShipKey, SlipstreamPace.Written> kept = new HashMap<>();
    private final Map<ShipKey, SlipstreamPace.Written> held = new HashMap<>();

    /**
     * @param ship a ship in transit
     * @param actual her run as she flies it
     * @param now the tick
     * @return her run from now at her own drive's pace, what her chase is solved by
     */
    SlipstreamSolve.Run natural(ShipKey ship, SlipstreamSolve.Run actual, long now) {
        SlipstreamPace.Written written = kept.containsKey(ship) ? kept.get(ship) : held.get(ship);
        return SlipstreamPace.natural(actual, written, now);
    }

    /** @return whether she holds station beside the ship she chases */
    boolean keeping(ShipKey chaser) {
        return kept.containsKey(chaser);
    }

    /** @return whether her arrival is held for a break-in into her */
    boolean holding(ShipKey host) {
        return held.containsKey(host);
    }

    /** Her warp is over: nothing of it is kept. */
    void forget(ShipKey ship) {
        kept.remove(ship);
        held.remove(ship);
    }

    /**
     * Each chaser under way, PURSUING or BREAKING_IN and not yet in the bubble, flies to her; one whose pursuit is
     * over goes back to her own pace.
     *
     * @param chases the pursuits
     * @param lanes the transits
     * @param now the tick
     * @return the chasers who came level with her on this tick: their catch is a fact, to be solved now
     */
    Set<ShipKey> keepChasers(WarpChases chases, Transits lanes, long now) {
        Set<ShipKey> level = new LinkedHashSet<>();
        Set<ShipKey> pursuing = new HashSet<>();
        for (WarpChases.Pursuit pursuit : chases.all()) {
            ShipKey chaser = pursuit.chaser();
            if ((pursuit.join() != Warp.ChaseJoin.PURSUING && pursuit.join() != Warp.ChaseJoin.BREAKING_IN)
                    || lanes.inBubble(chaser)) {
                continue;
            }
            pursuing.add(chaser);
            ShipKey host = lanes.hostOf(pursuit.chased());
            Optional<SlipstreamSolve.Run> yours = lanes.run(chaser);
            Optional<SlipstreamSolve.Run> her = lanes.run(host);
            if (yours.isEmpty() || her.isEmpty() || !lanes.sameLane(chaser, host)) {
                continue;
            }
            SlipstreamPace.Written was = kept.get(chaser);
            double own = SlipstreamPace.own(yours.get(), was);
            SlipstreamSolve.Keep keep = SlipstreamSolve.keep(her.get(), yours.get(), own, was != null, now);
            keep.pace().ifPresent(p -> lanes.keep(chaser, p.permille(), p.end()));
            Optional<SlipstreamSolve.Run> after = lanes.run(chaser);
            if (keep.keeping() && after.isPresent()) {
                if (was == null) {
                    level.add(chaser);
                    lanes.log("WARP-CHASE ship=" + chaser + " on=" + host + " level with her at "
                            + Math.round(after.get().permille()) + " permille: she holds station beside her, out with"
                            + " her at " + after.get().arrivalTick());
                }
                kept.put(chaser, new SlipstreamPace.Written(after.get(), own));
            } else if (was != null) {
                lanes.log("WARP-CHASE ship=" + chaser + " on=" + host + " cannot hold her pace: back to her own");
                kept.remove(chaser);
            }
        }
        for (ShipKey chaser : List.copyOf(kept.keySet())) {
            if (pursuing.contains(chaser)) {
                continue;
            }
            SlipstreamPace.Written was = kept.remove(chaser);
            Optional<SlipstreamSolve.Run> run = lanes.run(chaser);
            if (run.isPresent() && !lanes.inBubble(chaser) && run.get().arrivalTick() > now) {
                // Her chase is over and she is not in the bubble: she flies on by her own drive.
                double own = SlipstreamPace.own(run.get(), was);
                double at = Math.floor(run.get().at(now) + 1e-9);
                lanes.retime(chaser, now + Math.max(1, (long) Math.ceil((1000.0 - at) / own - 1e-9)));
            }
        }
        return level;
    }

    /**
     * Each ship chased whose break-ins need her longer than her lane has her waits for them; one none needs any more
     * goes on at her own pace.
     *
     * @param chases the pursuits and their tears
     * @param lanes the transits
     * @param now the tick
     */
    void holdHosts(WarpChases chases, Transits lanes, long now) {
        Map<ShipKey, Long> needs = chases.holds(now);
        Set<ShipKey> hosts = new LinkedHashSet<>(needs.keySet());
        hosts.addAll(held.keySet());
        for (ShipKey host : hosts) {
            Optional<SlipstreamSolve.Run> run = lanes.run(host);
            if (run.isEmpty()) {
                held.remove(host);
                continue;
            }
            SlipstreamPace.Written was = held.get(host);
            double own = SlipstreamPace.own(run.get(), was);
            Long need = needs.get(host);
            OptionalLong end = SlipstreamPace.hostEnd(run.get(), was, need == null ? OptionalLong.empty()
                    : OptionalLong.of(need), now);
            if (end.isPresent()) {
                lanes.retime(host, end.getAsLong());
                lanes.log("WARP-CHASE host=" + host + (need == null ? " let go: out at " + end.getAsLong()
                        : " waits for the break-in into her: out at " + end.getAsLong() + ", not "
                                + run.get().arrivalTick() + " (her last tear and "
                                + SlipstreamSolve.JOIN_MIN_TICKS + " ticks)"));
            }
            // Held only while a break-in holds her: written to its need now, or as written before and still needed.
            // Let go to her own end, she is her own run again.
            Optional<SlipstreamSolve.Run> after = lanes.run(host);
            boolean holds = need != null && (end.isPresent() ? end.getAsLong() == need : was != null);
            if (holds && after.isPresent()) {
                held.put(host, end.isPresent() ? new SlipstreamPace.Written(after.get(), own) : was);
            } else {
                held.remove(host);
            }
        }
    }
}
