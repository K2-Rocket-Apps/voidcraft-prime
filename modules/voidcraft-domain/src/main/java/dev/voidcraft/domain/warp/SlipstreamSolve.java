package dev.voidcraft.domain.warp;

import dev.voidcraft.domain.navigation.NavigationChartsParser;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpDriveRatings;
import dev.voidcraft.model.warp.WarpFactors;
import java.util.Objects;

/**
 * ADR-0187 (the master plan's B10): whether, when and where a chaser riding her target's slipstream comes up on her.
 * Pure.
 *
 * <p>Two ships on one lane, each "at permille p at tick t, moving at v permille a tick" from the lane's {@code from}
 * end ({@link Run}): a fresh lane, a resumed one ({@link WarpLeg#startPermille()}) and one re-based by
 * {@link WarpMachine#retime} are all that. A ship holds her place until her own tick, so a chaser still spinning up is
 * at 0 until she snaps.
 *
 * <p>Your chase factor must be higher than hers ({@link #chaseFactor}: Warp counts one higher in a chase, never past
 * 9); that is the owner's rule, "your warp has to be higher than theirs". When and where come from the two real speeds,
 * which carry each drive's lane multiplier: a Transwarp ship on a long lane can be the faster with the lower chase
 * factor, and is then never caught. The catch must come at least {@link #JOIN_MIN_TICKS} before she arrives, so the
 * break-in, its film and its save fit before her bubble opens. The runtime solves again every {@link #RESOLVE_TICKS}.
 */
public final class SlipstreamSolve {

    /** The least time between a catch and her arrival, ticks: 10 s for the break-in and its journal's save. */
    public static final long JOIN_MIN_TICKS = 200;
    /** How often a pursuit is solved again, ticks: every second. */
    public static final int RESOLVE_TICKS = 20;
    /** How near in permille two ships count as level. */
    private static final double LEVEL_PERMILLE = 0.5;

    private SlipstreamSolve() {
    }

    /**
     * One ship's run along the lane.
     *
     * @param tick the tick she is at {@code permille}, and from which she moves (before it she holds her place)
     * @param permille where she is, 0 to 1000 from the lane's {@code from} end
     * @param permillePerTick how fast she moves along it, more than 0
     */
    public record Run(long tick, double permille, double permillePerTick) {
        public Run {
            if (tick < 0 || !(permille >= 0) || permille > 1000 || !(permillePerTick > 0)
                    || !Double.isFinite(permillePerTick)) {
                throw new IllegalArgumentException("a run is on her lane and moving along it");
            }
        }

        /**
         * @param at a tick
         * @return where she is then, permille; she holds her place before her own tick and stops at the end
         */
        public double at(long at) {
            return at <= tick ? permille : Math.min(1000.0, permille + permillePerTick * (at - tick));
        }

        /** @return the first tick she is at the end of her lane */
        public long arrivalTick() {
            return tick + (long) Math.ceil((1000.0 - permille) / permillePerTick - 1e-9);
        }
    }

    /**
     * The answer.
     *
     * @param catchable whether you come up on her in time
     * @param catchTick the first tick you are at or past her place; 0 when not catchable
     * @param catchPermille where along her lane that is, 0 to 1000; 0 when not catchable
     * @param why why not, or {@link Warp.Refusal#NONE}
     */
    public record Catch(boolean catchable, long catchTick, int catchPermille, Warp.Refusal why) {
        public Catch {
            Objects.requireNonNull(why, "why");
            if (catchable != (why == Warp.Refusal.NONE) || catchTick < 0 || catchPermille < 0
                    || catchPermille > 1000) {
                throw new IllegalArgumentException("a catch is refused by nothing, and is on her lane");
            }
        }

        static Catch refused(Warp.Refusal why) {
            return new Catch(false, 0, 0, why);
        }
    }

    /**
     * @param effectiveFactor the factor she flies, 1 to 9
     * @param kind her drive
     * @return her factor in a chase: Warp's one higher, never past 9; the others' as it is
     */
    public static int chaseFactor(int effectiveFactor, Warp.Kind kind) {
        Objects.requireNonNull(kind, "kind");
        if (effectiveFactor < WarpFactors.MIN || effectiveFactor > WarpFactors.MAX) {
            throw new IllegalArgumentException("a warp factor is 1 to 9, not " + effectiveFactor);
        }
        return kind == Warp.Kind.NORMAL ? Math.min(WarpFactors.MAX, effectiveFactor + 1) : effectiveFactor;
    }

    /**
     * How fast a ship moves along a lane: 1,000 permille over her transit at that factor on that drive, a light-year
     * in {@code secondsPerLightYear} at 1.0x, Transwarp's lane multiplier read from the whole lane's length as her
     * drive reads it. A chaser on Warp rides at her chase factor's speed.
     *
     * @param laneMetres the whole lane's length
     * @param factor the factor she moves at, 1 to 9
     * @param kind her drive
     * @param secondsPerLightYear the server's standard transit time a light-year
     * @return permille a tick
     */
    public static double permillePerTick(double laneMetres, int factor, Warp.Kind kind, double secondsPerLightYear) {
        if (!(laneMetres > 0) || !(secondsPerLightYear > 0)) {
            throw new IllegalArgumentException("a lane has a length and a transit time");
        }
        double years = laneMetres / NavigationChartsParser.METRES_PER_LIGHT_YEAR;
        double speed = WarpFactors.speed(factor) * WarpDriveRatings.transitSpeed(kind, years);
        double ticks = years * secondsPerLightYear / speed * WarpDriveModel.TICKS_PER_SECOND;
        return 1000.0 / ticks;
    }

    /**
     * @param her the ship chased
     * @param herChaseFactor her chase factor
     * @param yours the chaser
     * @param yourChaseFactor yours
     * @param now the tick it is solved on
     * @return whether, when and where you come up on her
     */
    public static Catch solve(Run her, int herChaseFactor, Run yours, int yourChaseFactor, long now) {
        return solve(her, herChaseFactor, yours, yourChaseFactor, now, 0);
    }

    /**
     * As {@link #solve(Run, int, Run, int, long)}, with the earliest tick her tear can come: the owner's order of
     * 2026-12-29 tells a chase for the Movie's 17 s before its tear, so a catch made now is torn no sooner than that,
     * and is too late when that tear would fall inside her last {@link #JOIN_MIN_TICKS}.
     *
     * @param her the ship chased
     * @param herChaseFactor her chase factor
     * @param yours the chaser
     * @param yourChaseFactor yours
     * @param now the tick it is solved on
     * @param tearNotBefore the earliest tick the tear can come
     * @return whether, when and where you come up on her; the catch is where you are level, whenever the tear
     */
    public static Catch solve(Run her, int herChaseFactor, Run yours, int yourChaseFactor, long now,
            long tearNotBefore) {
        Objects.requireNonNull(her, "her");
        Objects.requireNonNull(yours, "yours");
        if (now < 0) {
            throw new IllegalArgumentException("a tick is not negative");
        }
        if (yourChaseFactor <= herChaseFactor) {
            return Catch.refused(Warp.Refusal.NOT_FASTER);
        }
        // From the first tick both are moving: before it, one of them holds her place.
        long from = Math.max(now, Math.max(her.tick(), yours.tick()));
        double gap = her.at(from) - yours.at(from);
        long latest = her.arrivalTick() - JOIN_MIN_TICKS;
        long caught;
        if (gap < -LEVEL_PERMILLE) {
            // Past her now: caught already when she was not ahead of her once both were moving, for then she came up
            // on her since (between two solves, or before the first).
            long moving = Math.max(her.tick(), yours.tick());
            if (her.at(moving) - yours.at(moving) < -LEVEL_PERMILLE) {
                return Catch.refused(Warp.Refusal.AHEAD_OF_HER);
            }
            caught = from;
        } else if (gap <= LEVEL_PERMILLE) {
            caught = from;
        } else {
            double closing = yours.permillePerTick() - her.permillePerTick();
            if (!(closing > 0)) {
                return Catch.refused(Warp.Refusal.SHE_IS_FASTER);
            }
            caught = from + (long) Math.ceil(gap / closing - 1e-9);
        }
        if (Math.max(caught, tearNotBefore) > latest) {
            return Catch.refused(Warp.Refusal.CATCH_TOO_LATE);
        }
        return new Catch(true, caught, (int) Math.min(1000, Math.round(her.at(caught))), Warp.Refusal.NONE);
    }
}
