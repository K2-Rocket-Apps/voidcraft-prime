package dev.voidcraft.domain.warp;

import java.util.Objects;
import java.util.OptionalLong;

/**
 * ADR-0187 D20: a ship's own pace on her lane while a chase times her transit. A chaser holding station flies at her
 * quarry's pace, and a quarry whose arrival waits for a late break-in flies slower than her drive; what decides a
 * chase is still each ship's own drive. So whenever the chase writes a ship's transit it keeps what it wrote and her
 * own pace then ({@link Written}); a later change nobody but her crew or the lane made (a new factor, drag) scales her
 * transit, and so scales her own pace by as much. Pure.
 */
public final class SlipstreamPace {

    private SlipstreamPace() {
    }

    /**
     * What the chase last wrote into one ship's transit.
     *
     * @param run her run as it was written
     * @param own her own drive's pace then, permille a tick
     */
    public record Written(SlipstreamSolve.Run run, double own) {
        public Written {
            Objects.requireNonNull(run, "run");
            if (!(own > 0) || !Double.isFinite(own)) {
                throw new IllegalArgumentException("a drive's pace is more than nothing");
            }
        }
    }

    /**
     * @param actual her run as she flies it
     * @param written what the chase last wrote into it, or null when it wrote nothing
     * @return her own drive's pace now, permille a tick
     */
    public static double own(SlipstreamSolve.Run actual, Written written) {
        Objects.requireNonNull(actual, "actual");
        if (written == null) {
            return actual.permillePerTick();
        }
        SlipstreamSolve.Run was = written.run();
        if (was.tick() == actual.tick() && Math.abs(was.permille() - actual.permille()) < 1e-9
                && Math.abs(was.permillePerTick() - actual.permillePerTick()) <= 1e-12 * was.permillePerTick()) {
            return written.own();
        }
        // Rebased since by something else: a factor or drag scales what is left of her transit, and her pace with it.
        return written.own() * actual.permillePerTick() / was.permillePerTick();
    }

    /**
     * @param actual her run as she flies it
     * @param written what the chase last wrote into it, or null
     * @param now the tick
     * @return her run from where she is now at her own drive's pace: what a chase is solved by
     */
    public static SlipstreamSolve.Run natural(SlipstreamSolve.Run actual, Written written, long now) {
        if (written == null || now < actual.tick()) {
            return actual;
        }
        return new SlipstreamSolve.Run(now, actual.at(now), own(actual, written));
    }

    /**
     * When the ship chased comes out: at her own pace, or no sooner than a break-in into her needs.
     *
     * @param actual her run as she flies it
     * @param written what the chase last wrote into it, or null
     * @param need the first tick she may come out on for the break-ins into her ({@code WarpChases#holds}), if any
     * @param now the tick
     * @return the end to time her transit to; empty when she is to be left as she is
     */
    public static OptionalLong hostEnd(SlipstreamSolve.Run actual, Written written, OptionalLong need, long now) {
        Objects.requireNonNull(need, "need");
        long end = actual.arrivalTick();
        double at = actual.at(now);
        if (end <= now || at >= 1000 || now < actual.tick()) {
            return OptionalLong.empty();
        }
        // Unwritten, her run is her own drive's pace and its end hers. Written, her own end is reckoned from where she
        // is exactly: from the whole permille, a slow ship's end came out a little later every tick, and each rewrite
        // (which starts her again from the whole permille) made it later still.
        long own = written == null ? end
                : now + Math.max(1, (long) Math.ceil((1000.0 - at) / own(actual, written) - 1e-9));
        long target = need.isPresent() ? Math.max(own, need.getAsLong()) : own;
        if (Math.abs(target - end) <= 1) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(target);
    }
}
