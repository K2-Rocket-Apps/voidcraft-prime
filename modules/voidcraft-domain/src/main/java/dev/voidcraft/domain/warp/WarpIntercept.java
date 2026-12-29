package dev.voidcraft.domain.warp;

import dev.voidcraft.domain.navigation.NavigationChartsParser;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpDriveRatings;
import dev.voidcraft.model.warp.WarpFactors;
import dev.voidcraft.model.warp.WarpFieldReading;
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
     */
    public record Solve(boolean reachable, Warp.Refusal refusal, Optional<CelestialKey> to, long yourArrivalTicks,
            long herArrivalTicks, long marginTicks, boolean exact) {
        public Solve {
            Objects.requireNonNull(refusal, "refusal");
            Objects.requireNonNull(to, "to");
            if (reachable != (refusal == Warp.Refusal.NONE)) {
                throw new IllegalArgumentException("a course is planned exactly when nothing refused it");
            }
        }

        /** @return the margin in whole seconds, rounded towards her (so never more than it is) */
        public long marginSeconds() {
            return Math.floorDiv(marginTicks, WarpDriveModel.TICKS_PER_SECOND);
        }

        static Solve refused(Warp.Refusal refusal, Optional<CelestialKey> to) {
            return new Solve(false, refusal, to, 0, 0, 0, false);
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
        Objects.requireNonNull(her, "her");
        if (her.etaTicks() != WarpFieldReading.UNKNOWN) {
            return new Her(her.etaTicks(), true);
        }
        if (her.coilClass().isEmpty() || her.kind().isEmpty() || !(laneMetres > 0) || spinUpTicks < 0
                || !(secondsPerLightYear > 0)) {
            throw new IllegalArgumentException("her arrival needs her lane, her coils, her drive and its length");
        }
        Warp.Kind kind = her.kind().get();
        double years = laneMetres / NavigationChartsParser.METRES_PER_LIGHT_YEAR;
        double speed = WarpFactors.speed(WarpFactors.top(her.coilClass().get()))
                * WarpDriveRatings.transitSpeed(kind, years);
        long transit = Math.max(1L, Math.round(years * secondsPerLightYear / speed * WarpDriveModel.TICKS_PER_SECOND));
        if (kind != Warp.Kind.NORMAL) {
            transit = Math.max(WarpDriveModel.MIN_SHAPED_TRANSIT_TICKS, transit);
        }
        // Already spinning up, she may go this very tick.
        return new Her((her.spinningUp() ? 0 : spinUpTicks) + transit, false);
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
        Objects.requireNonNull(her, "her");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(here, "here");
        if (yourChargeTicks < 0 || yourSpinUpTicks < 0 || yourTransitTicks < 0) {
            throw new IllegalArgumentException("times are not negative");
        }
        long yours = yourChargeTicks + yourSpinUpTicks + yourTransitTicks;
        return new Solve(true, Warp.Refusal.NONE, Optional.of(to), yours, her.arrivalTicks(),
                her.arrivalTicks() - yours, her.exact());
    }
}
