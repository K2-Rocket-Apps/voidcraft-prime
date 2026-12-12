package dev.voidcraft.model.navigation;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.planet.PlanetRegion;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * One leg of a route (ADR-0169 D5): where it starts and ends, how it is flown, how far in which frame, how long it
 * is estimated to take and what it is estimated to cost, whether it needs warp, and what the planning ship's charts
 * say lies at its end.
 *
 * <p>Estimates are estimates: a body moves while a ship flies to it, and {@link #estimatedSeconds} is computed from
 * where it is at planning. Execution (Issue #43, the autopilot, ADR-0163's transfer) re-reads the live positions.
 *
 * @param from where it starts; empty for the first leg, which starts wherever the ship was when it was planned
 * @param to where it ends
 * @param mode how it is flown
 * @param lane the lane, for a warp leg only
 * @param frame the frame of {@link #distanceMetres}
 * @param distanceMetres how far, in {@link #frame}
 * @param estimatedSeconds the estimated time, at least zero
 * @param estimatedEnergyJoules the estimated energy beyond ordinary flight, when the cost model gives one
 * @param warpRequired whether only a warp drive can fly it
 * @param knowledge what the planning ship's charts know of where it ends (or of the lane, for warp)
 * @param features what those charts disclose there, from {@link NavDetails#disclosedFeatures}: for a warp leg,
 *     the lane's and then the system's
 * @param band the band an orbit leg ends in
 * @param site the surface site a descent ends at
 */
public record RouteLeg(
        Optional<CelestialKey> from,
        CelestialKey to,
        LegMode mode,
        Optional<CelestialKey> lane,
        DistanceFrame frame,
        double distanceMetres,
        long estimatedSeconds,
        OptionalDouble estimatedEnergyJoules,
        boolean warpRequired,
        ChartLevel knowledge,
        List<DisclosedFeature> features,
        Optional<PlanetRegion> band,
        Optional<SurfaceSite> site) {

    /** The most features a leg carries: a warp leg's lane and the system it ends in, each at most eight. */
    public static final int MAX_FEATURES = 2 * NavDetails.MAX_FEATURES;

    public RouteLeg {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(lane, "lane");
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(estimatedEnergyJoules, "estimatedEnergyJoules");
        Objects.requireNonNull(knowledge, "knowledge");
        Objects.requireNonNull(band, "band");
        Objects.requireNonNull(site, "site");
        features = List.copyOf(Objects.requireNonNull(features, "features"));
        if (!Double.isFinite(distanceMetres) || distanceMetres < 0) {
            throw new IllegalArgumentException("distance must be finite and non-negative, got " + distanceMetres);
        }
        if (estimatedSeconds < 0) {
            throw new IllegalArgumentException("estimated time must be non-negative, got " + estimatedSeconds);
        }
        estimatedEnergyJoules.ifPresent(joules -> {
            if (!Double.isFinite(joules) || joules < 0) {
                throw new IllegalArgumentException("estimated energy must be finite and non-negative");
            }
        });
        if ((mode == LegMode.WARP) != lane.isPresent() || mode.warp() != warpRequired) {
            throw new IllegalArgumentException("exactly a lane warp leg has a lane, and exactly a warp leg requires"
                    + " warp");
        }
        if ((mode == LegMode.WARP) != (frame == DistanceFrame.CELESTIAL_METRES)) {
            throw new IllegalArgumentException("exactly a warp leg is measured in celestial metres");
        }
        if (knowledge == ChartLevel.UNCHARTED) {
            throw new IllegalArgumentException("a route never ends a leg somewhere its ship has not charted");
        }
        if (features.size() > MAX_FEATURES) {
            throw new IllegalArgumentException("at most " + MAX_FEATURES + " features a leg");
        }
        if (from.isPresent() && from.get().equals(to)) {
            throw new IllegalArgumentException("a leg goes somewhere: " + to);
        }
    }

    /** @return how many features at its end are known */
    public int knownFeatures() {
        return (int) features.stream().filter(feature -> feature.state() == KnowledgeState.KNOWN).count();
    }

    /** @return how many are only suspected */
    public int suspectedFeatures() {
        return (int) features.stream().filter(feature -> feature.state() == KnowledgeState.UNCERTAIN).count();
    }
}
