package dev.voidcraft.domain.warp;

import dev.voidcraft.domain.navigation.NavigationChartsParser;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpDriveRatings;
import dev.voidcraft.model.warp.WarpFactors;
import dev.voidcraft.model.warp.WarpFieldReading;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * ADR-0186 (the master plan's B5): INTERCEPT, solved from what her crew's warp scanner disclosed and from the reading
 * ship's own facts, never from the server's truth of the other ship. Pure.
 *
 * <p>Her arrival is the earliest she could make ({@link #her}): she goes now, at her coils' top factor, on her drive,
 * over her lane's whole length as the reading ship's own charts give it. Only a strategic scanner's exact time replaces
 * it. A slower core, a group held to a slower ship, or a crew that waits all make her later, never earlier, so "you
 * arrive n s before her" means at least n s. Arriving after her is still a course: the crew are told how late.
 *
 * <p>The reading ship's own time is what her drive takes going now at full power (her coils' rated draw; the screen
 * says so) on every warp of the route planned: the first from her field as it stands, each later one from an empty
 * field, by the functions her drive flies them with. Between two warps she drops out at speed, her coils cool and her
 * crew slow her and arm again, and nothing can time that: such a course counts its {@link Solve#stops() stops}, and
 * its time is then only the soonest she could arrive, so no lead is claimed for it. A ship moving faster than a bubble
 * forms at charges her field as she slows, but cannot spin up until her crew have slowed her, which nothing can time
 * either: she is {@link Solve#slowFirst() slowed first}, her time is the soonest, and no lead is claimed. That is not a
 * stop on the way: she has not left yet.
 */
public final class WarpIntercept {

    private WarpIntercept() {
    }

    /**
     * When the other ship arrives at the end of her lane, as the reading ship may know it.
     *
     * @param arrivalTicks from now, ticks
     * @param exact whether it was read exactly (a strategic scanner), rather than the earliest she could make
     */
    public record Her(long arrivalTicks, boolean exact) {
        public Her {
            if (arrivalTicks < 0) {
                throw new IllegalArgumentException("an arrival is not in the past");
            }
        }
    }

    /**
     * The answer.
     *
     * @param reachable whether a course was planned
     * @param refusal why not, or {@link Warp.Refusal#NONE}
     * @param to the end of her lane, when it was read
     * @param yourArrivalTicks when you would arrive, from now, ticks; 0 when refused
     * @param herArrivalTicks when she would, from now, ticks; 0 when refused
     * @param marginTicks how much sooner you arrive (negative: how much later); 0 when refused
     * @param exact whether her time was read exactly
     * @param stops how many times her route has her stop on the way and go on: each later warp, and any other leg of
     *     it, which her crew fly, slow her for and arm again for, and which nothing can time. With none, your time is
     *     what her drive takes going now at full power; with any, it is only the soonest she could arrive, so the
     *     margin is not a lead she is sure of
     * @param slowFirst whether she is moving too fast for a bubble to form, so her crew must slow her before she can
     *     spin up: her field charges meanwhile, and her time assumes she is slowed before it is full, so it is only the
     *     soonest she could arrive and the margin is not a lead she is sure of
     */
    public record Solve(boolean reachable, Warp.Refusal refusal, Optional<CelestialKey> to, long yourArrivalTicks,
            long herArrivalTicks, long marginTicks, boolean exact, int stops, boolean slowFirst) {
        public Solve {
            Objects.requireNonNull(refusal, "refusal");
            Objects.requireNonNull(to, "to");
            if (reachable != (refusal == Warp.Refusal.NONE)) {
                throw new IllegalArgumentException("a course is planned exactly when nothing refused it");
            }
            if (stops < 0) {
                throw new IllegalArgumentException("stops are not negative");
            }
            if (slowFirst && !reachable) {
                throw new IllegalArgumentException("only a planned course is slowed for");
            }
        }

        /**
         * A course she need not slow for.
         *
         * @param reachable whether a course was planned
         * @param refusal why not, or none
         * @param to the end of her lane
         * @param yourArrivalTicks when you would arrive
         * @param herArrivalTicks when she would
         * @param marginTicks how much sooner you arrive
         * @param exact whether her time was read exactly
         * @param stops how many times she stops on the way
         */
        public Solve(boolean reachable, Warp.Refusal refusal, Optional<CelestialKey> to, long yourArrivalTicks,
                long herArrivalTicks, long marginTicks, boolean exact, int stops) {
            this(reachable, refusal, to, yourArrivalTicks, herArrivalTicks, marginTicks, exact, stops, false);
        }

        /**
         * @return whether the margin is a lead she is sure of: a planned course she arrives on no later than her
         *     rival, with no stop on the way and nothing to slow for first (her rival's time being the earliest she
         *     could make, a lead is then at least what it says)
         */
        public boolean sure() {
            return reachable && stops == 0 && !slowFirst && marginTicks >= 0;
        }

        /** @return the margin in whole seconds, rounded towards her (so never more than it is) */
        public long marginSeconds() {
            return Math.floorDiv(marginTicks, WarpDriveModel.TICKS_PER_SECOND);
        }

        static Solve refused(Warp.Refusal refusal, Optional<CelestialKey> to) {
            return new Solve(false, refusal, to, 0, 0, 0, false, 0);
        }

        /**
         * @param refusal why the course was not planned or her warp not armed
         * @return the refused answer
         */
        public static Solve refusedFor(Warp.Refusal refusal) {
            if (refusal == Warp.Refusal.NONE) {
                throw new IllegalArgumentException("a refusal names why");
            }
            return refused(refusal, Optional.empty());
        }
    }

    /**
     * What stops an INTERCEPT before any route is planned.
     *
     * @param her the reading
     * @param here the system the reading ship is in, when she is in one
     * @return the refusal, or empty when the reading names a lane's end she is not already at
     */
    public static Optional<Solve> refuse(WarpFieldReading her, Optional<CelestialKey> here) {
        Objects.requireNonNull(her, "her");
        Objects.requireNonNull(here, "here");
        if (her.to().isEmpty()) {
            return Optional.of(Solve.refused(Warp.Refusal.LANE_NOT_READ, Optional.empty()));
        }
        if (here.equals(her.to())) {
            return Optional.of(Solve.refused(Warp.Refusal.ALREADY_THERE, her.to()));
        }
        return Optional.empty();
    }

    /**
     * Her arrival from a reading that names her lane.
     *
     * @param her the reading; it must carry her lane, coil class and drive (a capital scanner or better)
     * @param laneMetres her lane's length, from the reading ship's own charts
     * @param spinUpTicks how long a spin-up holds a ship
     * @param secondsPerLightYear the server's standard-coil transit time a light-year
     * @return the earliest she could arrive, or the exact time a strategic scanner read
     */
    public static Her her(WarpFieldReading her, double laneMetres, int spinUpTicks, double secondsPerLightYear) {
        return her(her, laneMetres, laneMetres, spinUpTicks, secondsPerLightYear);
    }

    /**
     * Her arrival from a reading that names her lane, when she flies only what is left of it (she dropped out part way
     * and resumed). Transwarp's speed is read from the whole lane's length, as her own drive reads it
     * ({@link WarpDriveModel#transitTicks(double, double)}); counting it from what is left would make her slower than
     * she can be, and her earliest arrival later than it is.
     *
     * @param her the reading; it must carry her lane, coil class and drive (a capital scanner or better)
     * @param remainingMetres what is left of her lane, from the reading ship's own charts
     * @param laneMetres her whole lane's length
     * @param spinUpTicks how long a spin-up holds a ship
     * @param secondsPerLightYear the server's standard-coil transit time a light-year
     * @return the earliest she could arrive, or the exact time a strategic scanner read
     */
    public static Her her(WarpFieldReading her, double remainingMetres, double laneMetres, int spinUpTicks,
            double secondsPerLightYear) {
        Objects.requireNonNull(her, "her");
        if (her.etaTicks() != WarpFieldReading.UNKNOWN) {
            return new Her(her.etaTicks(), true);
        }
        if (her.coilClass().isEmpty() || her.kind().isEmpty() || !(remainingMetres > 0)
                || !(laneMetres >= remainingMetres) || spinUpTicks < 0 || !(secondsPerLightYear > 0)) {
            throw new IllegalArgumentException("her arrival needs her lane, her coils, her drive and its length");
        }
        Warp.Kind kind = her.kind().get();
        double years = remainingMetres / NavigationChartsParser.METRES_PER_LIGHT_YEAR;
        double speed = WarpFactors.speed(WarpFactors.top(her.coilClass().get()))
                * WarpDriveRatings.transitSpeed(kind, laneMetres / NavigationChartsParser.METRES_PER_LIGHT_YEAR);
        long transit = Math.max(1L, Math.round(years * secondsPerLightYear / speed * WarpDriveModel.TICKS_PER_SECOND));
        if (kind != Warp.Kind.NORMAL) {
            transit = Math.max(WarpDriveModel.MIN_SHAPED_TRANSIT_TICKS, transit);
        }
        // Already spinning up, she may go this very tick.
        return new Her((her.spinningUp() ? 0 : spinUpTicks) + transit, false);
    }

    /**
     * A warp of her route after the one she is armed for: she drops out at the end of the one before it, and her crew
     * arm, charge, confirm and engage again.
     *
     * @param celestialMetres its length
     * @param inSystem whether it is a jump within one system, whose transit has a floor of its own
     */
    public record LaterWarp(double celestialMetres, boolean inSystem) {
        public LaterWarp {
            if (!(celestialMetres > 0)) {
                throw new IllegalArgumentException("a warp has a length");
            }
        }
    }

    /**
     * What her own drive takes over the later warps of her route at full power, by the functions it flies them with:
     * for each, the tick ARM's checks take, an empty field charged at her coils' rated draw (every ENGAGE spends the
     * field), her spin-up and her transit at the factor she flies. What happens between them (she drops out at speed
     * and must be slowed for a bubble, her coils cool, her crew arm, confirm and engage, she is swung onto the next
     * lane) is not in it: nothing can time it, so it is counted as a stop ({@link Solve#stops()}).
     *
     * @param drive her drive as she flies it
     * @param spinUpTicks how long her spin-up holds her
     * @param systemFloorTicks the shortest a jump within one system lasts
     * @param later her route's warps after the first, in order
     * @return the ticks, never negative
     */
    public static long laterWarpTicks(WarpDriveModel drive, long spinUpTicks, long systemFloorTicks,
            List<LaterWarp> later) {
        Objects.requireNonNull(drive, "drive");
        Objects.requireNonNull(later, "later");
        if (spinUpTicks < 0 || systemFloorTicks < 0) {
            throw new IllegalArgumentException("times are not negative");
        }
        long rate = Math.max(1, drive.chargeWatts());
        long total = 0;
        for (LaterWarp warp : later) {
            long charge = (drive.requiredWattTicks(warp.celestialMetres()) + rate - 1) / rate;
            long transit = drive.transitTicks(warp.celestialMetres(), warp.celestialMetres());
            if (warp.inSystem()) {
                transit = Math.max(transit, systemFloorTicks);
            }
            // VALIDATING holds one tick before the coils draw anything.
            total = Math.addExact(total, 1 + charge + spinUpTicks + transit);
        }
        return total;
    }

    /**
     * @param her when she arrives
     * @param to the end of her lane
     * @param here the system the reading ship is in
     * @param yourChargeTicks how long the reading ship's field takes to fill, from her own last step
     * @param yourSpinUpTicks how long her spin-up holds her
     * @param yourTransitTicks her own transit on the route planned, at the factor she will fly
     * @return the course
     */
    public static Solve solve(Her her, CelestialKey to, Optional<CelestialKey> here, long yourChargeTicks,
            long yourSpinUpTicks, long yourTransitTicks) {
        return solve(her, to, here, yourChargeTicks, yourSpinUpTicks, yourTransitTicks, 0, 0);
    }

    /**
     * @param her when she arrives
     * @param to the end of her lane
     * @param here the system the reading ship is in
     * @param yourChargeTicks how long the reading ship's field takes to fill, from her own last step
     * @param yourSpinUpTicks how long her spin-up holds her
     * @param yourTransitTicks her own transit on the first warp of the route planned, at the factor she will fly
     * @param laterTicks what her drive takes over the route's later warps ({@link #laterWarpTicks})
     * @param stops how many times the route has her stop on the way and go on
     * @return the course
     */
    public static Solve solve(Her her, CelestialKey to, Optional<CelestialKey> here, long yourChargeTicks,
            long yourSpinUpTicks, long yourTransitTicks, long laterTicks, int stops) {
        return solve(her, to, here, yourChargeTicks, yourSpinUpTicks, yourTransitTicks, laterTicks, stops, false);
    }

    /**
     * Whether a ship moving so fast must be slowed before her bubble can form: ENGAGE refuses above the limit, though
     * her field charges.
     *
     * @param speedMetresPerSecond her speed through space
     * @param maxEngageSpeed the fastest a bubble forms at
     * @return whether she must be slowed first
     */
    public static boolean mustSlowFirst(double speedMetresPerSecond, double maxEngageSpeed) {
        return speedMetresPerSecond > maxEngageSpeed;
    }

    /**
     * @param her when she arrives
     * @param to the end of her lane
     * @param here the system the reading ship is in
     * @param yourChargeTicks how long the reading ship's field takes to fill, from her own last step
     * @param yourSpinUpTicks how long her spin-up holds her
     * @param yourTransitTicks her own transit on the first warp of the route planned, at the factor she will fly
     * @param laterTicks what her drive takes over the route's later warps ({@link #laterWarpTicks})
     * @param stops how many times the route has her stop on the way and go on
     * @param slowFirst whether she must be slowed before she can go ({@link #mustSlowFirst})
     * @return the course
     */
    public static Solve solve(Her her, CelestialKey to, Optional<CelestialKey> here, long yourChargeTicks,
            long yourSpinUpTicks, long yourTransitTicks, long laterTicks, int stops, boolean slowFirst) {
        Objects.requireNonNull(her, "her");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(here, "here");
        if (yourChargeTicks < 0 || yourSpinUpTicks < 0 || yourTransitTicks < 0 || laterTicks < 0 || stops < 0) {
            throw new IllegalArgumentException("times are not negative");
        }
        long yours = yourChargeTicks + yourSpinUpTicks + yourTransitTicks + laterTicks;
        return new Solve(true, Warp.Refusal.NONE, Optional.of(to), yours, her.arrivalTicks(),
                her.arrivalTicks() - yours, her.exact(), stops, slowFirst);
    }
}
