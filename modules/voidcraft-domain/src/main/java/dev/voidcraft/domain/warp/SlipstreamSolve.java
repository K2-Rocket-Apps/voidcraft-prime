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
 * factor, and is then never caught. A catch is a catch whenever it comes before she reaches the end of her lane (the
 * owner, 30 Dec 2026: "i chase at warp 9 they are warp 2, it said chase over"): what the break-in needs after it, its
 * film and {@link #JOIN_MIN_TICKS} before her bubble opens, is made by her arrival waiting for it, never by calling the
 * catch too late. Once level the chaser holds station beside her at her pace ({@link #keep}): she never passes her and
 * never arrives first while her chase lives. The runtime solves again every {@link #RESOLVE_TICKS}.
 */
public final class SlipstreamSolve {

    /**
     * The least time between the last tear and her arrival, ticks: 10 s for the break-in's film and its journal's
     * save. Her arrival waits for it when the catch came late ({@code WarpChases#holds}).
     */
    public static final long JOIN_MIN_TICKS = 200;
    /** How often a pursuit is solved again, ticks: every second. */
    public static final int RESOLVE_TICKS = 20;
    /**
     * How near in permille two ships count as level: one put level with her is rebased on a whole permille, so she
     * may be up to one behind her and closing on her till her arrival.
     */
    static final double LEVEL_PERMILLE = 1.0;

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
     * @param her the ship chased, at her own drive's pace
     * @param herChaseFactor her chase factor
     * @param yours the chaser, at her own drive's pace
     * @param yourChaseFactor yours
     * @param now the tick it is solved on
     * @return whether, when and where you come up on her: too late only when she reaches the end of her lane first
     */
    public static Catch solve(Run her, int herChaseFactor, Run yours, int yourChaseFactor, long now) {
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
            if (yours.permillePerTick() < her.permillePerTick()) {
                // Beside her, and her own drive the faster: she draws away.
                return Catch.refused(Warp.Refusal.SHE_IS_FASTER);
            }
            caught = from;
        } else {
            double closing = yours.permillePerTick() - her.permillePerTick();
            if (!(closing > 0)) {
                return Catch.refused(Warp.Refusal.SHE_IS_FASTER);
            }
            caught = from + (long) Math.ceil(gap / closing - 1e-9);
        }
        if (caught >= her.arrivalTick()) {
            // She is at the end of her lane before you are on her.
            return Catch.refused(Warp.Refusal.CATCH_TOO_LATE);
        }
        return new Catch(true, caught, (int) Math.min(1000, Math.round(her.at(caught))), Warp.Refusal.NONE);
    }

    /**
     * What a chaser's transit is made to do on one tick: rebased at a whole permille now, ending on a tick.
     *
     * @param tick the tick it is written on
     * @param permille where she is put, never behind where she is
     * @param end the tick her transit ends on
     */
    public record Pace(long tick, int permille, long end) {
        public Pace {
            if (permille < 0 || permille > 999 || end <= tick) {
                throw new IllegalArgumentException("a pace is on her lane and ends after it is written");
            }
        }
    }

    /**
     * What station-keeping does with a chaser on one tick.
     *
     * @param keeping whether she holds station beside her after it
     * @param pace what is written into her transit now, if anything
     */
    public record Keep(boolean keeping, java.util.Optional<Pace> pace) {
        public Keep {
            Objects.requireNonNull(pace, "pace");
        }
    }

    /**
     * ADR-0187 D20: a chaser under SLIPSTREAM flies to her, not to the far end. The tick before she would pass her she
     * is put level with her and timed to come out with her, at her pace; while she holds station she follows every
     * change of her pace that her own drive can, and falls back to her own pace when she cannot.
     *
     * @param her the ship chased, as she flies
     * @param yours the chaser, as she flies
     * @param own the chaser's own drive's pace, permille a tick
     * @param keeping whether she already holds station beside her
     * @param now the tick
     * @return what she does
     */
    public static Keep keep(Run her, Run yours, double own, boolean keeping, long now) {
        Objects.requireNonNull(her, "her");
        Objects.requireNonNull(yours, "yours");
        if (!(own > 0) || !Double.isFinite(own)) {
            throw new IllegalArgumentException("a drive's pace is more than nothing");
        }
        java.util.Optional<Pace> none = java.util.Optional.empty();
        double h = her.at(now);
        double c = yours.at(now);
        int reached = (int) Math.floor(c + 1e-9);
        long herEnd = her.arrivalTick();
        if (now < yours.tick() || now < her.tick() || herEnd <= now || reached >= 1000) {
            return new Keep(keeping, none);
        }
        // Level, and never ahead of her: her whole permille, or where she is when that is behind her.
        int beside = Math.min(999, Math.max(reached, (int) Math.floor(h + 1e-9)));
        if (keeping) {
            if (own < her.permillePerTick()) {
                // Her own drive cannot hold her pace: back to it.
                return new Keep(false, java.util.Optional.of(new Pace(now, reached,
                        now + Math.max(1, (long) Math.ceil((1000.0 - reached) / own - 1e-9)))));
            }
            if (yours.arrivalTick() == herEnd && Math.abs(h - c) <= LEVEL_PERMILLE) {
                return new Keep(true, none);
            }
            return new Keep(true, java.util.Optional.of(new Pace(now, beside, herEnd)));
        }
        if (own < her.permillePerTick() || c - h > LEVEL_PERMILLE || Math.min(1000.0, c + own) < her.at(now + 1)) {
            // Slower, ahead of her already (no chase of hers to fly: AHEAD_OF_HER), or not yet up with her.
            return new Keep(false, none);
        }
        return new Keep(true, java.util.Optional.of(new Pace(now, beside, herEnd)));
    }
}
