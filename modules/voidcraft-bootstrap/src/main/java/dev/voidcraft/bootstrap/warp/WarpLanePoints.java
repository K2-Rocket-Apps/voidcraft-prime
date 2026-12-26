package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.domain.navigation.NavigationService;
import dev.voidcraft.domain.warp.WarpLeg;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.DestinationTier;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Function;

/**
 * Where a warp leg starts, runs and ends in {@code voidcraft:space}, at any tick: the far star's root for a lane, and
 * for an in-system jump to a body, the point ahead of it on its orbit (ADR-0171, ADR-0181 D6). A body does not wait for
 * whoever is on her way to it, so every answer here is an answer for a tick. Pure: it reads the ephemeris and moves
 * nothing.
 */
final class WarpLanePoints {

    /**
     * Where a ship comes out.
     *
     * @param point her anchor
     * @param along the way she faces, the leg's own; empty when the leg has no length
     */
    record Out(WorldPoint point, Optional<WorldVector> along) { }

    private final NavigationService nav;
    private final Function<CelestialKey, OptionalDouble> captureRadius;
    private final double standoff;

    /**
     * @param nav where bodies are, and which of them the charts know
     * @param captureRadius ADR-0181: how far out each body's capture line lies; empty for one with no surface world
     * @param standoff how far short of a star a leg ends, metres
     */
    WarpLanePoints(NavigationService nav, Function<CelestialKey, OptionalDouble> captureRadius, double standoff) {
        this.nav = Objects.requireNonNull(nav, "nav");
        this.captureRadius = Objects.requireNonNull(captureRadius, "captureRadius");
        this.standoff = standoff;
    }

    private Optional<WorldPoint> placeOf(CelestialKey body, long tick) {
        return nav.space().worldPositionOf(body, tick);
    }

    /**
     * The world point a leg starts from: for an in-system jump, where she left normal space when that is known.
     *
     * @param leg the leg
     * @param left where she left normal space
     * @param tick the celestial tick
     */
    Optional<WorldPoint> start(WarpLeg leg, Optional<WorldPoint> left, long tick) {
        return leg.inSystem() && left.isPresent() ? left : placeOf(leg.from(), tick);
    }

    /**
     * The world point a leg ends at: the far star's root for a lane, and for an in-system jump to a body, the point
     * just ahead of it on its orbit ({@link WarpRuntime#systemArrival}); a jump back to a system's root ends at its
     * root.
     *
     * @param leg the leg
     * @param left where she left normal space
     * @param tick the celestial tick she comes out at
     */
    Optional<WorldPoint> end(WarpLeg leg, Optional<WorldPoint> left, long tick) {
        Optional<WorldPoint> body = placeOf(leg.to(), tick);
        Optional<dev.voidcraft.model.navigation.Destination> chart = nav.catalog().destination(leg.to())
                .filter(d -> d.tier() == DestinationTier.BODY);
        if (!leg.inSystem() || chart.isEmpty() || body.isEmpty()) {
            return body;
        }
        WorldPoint later = placeOf(leg.to(), tick + 20).orElse(body.get());
        double distance = WarpRuntime.SYSTEM_ARRIVAL_SHARE * chart.get().arrivalRadiusMetres();
        OptionalDouble capture = captureRadius.apply(leg.to());
        double speed = Math.hypot(later.x() - body.get().x(), later.z() - body.get().z());
        if (capture.isPresent()) {
            // ADR-0181: outside the capture line, on the body's own predicted track, so it sweeps over her. The line
            // is a turning cube whose corners stand sqrt(3) times its inscribed radius from the centre: beyond them
            // she cannot drop out already inside it, whichever way the body has turned (found by review).
            distance = WarpRuntime.captureDropDistance(distance, capture.getAsDouble(), speed);
            if (speed > 1e-3) {
                long lead = Math.round(distance / speed * 20);
                Optional<WorldPoint> onTrack = placeOf(leg.to(), tick + lead);
                if (onTrack.isPresent()) {
                    return Optional.of(new WorldPoint(onTrack.get().x(), WarpRuntime.CORRIDOR_Y, onTrack.get().z()));
                }
            }
        }
        return Optional.of(WarpRuntime.systemArrival(body.get(), later, start(leg, left, tick).orElse(body.get()),
                distance));
    }

    /**
     * The way a leg runs.
     *
     * @param leg the leg
     * @param left where she left normal space
     * @param tick the celestial tick
     * @return a level unit vector; empty when the leg has no length, or an end nobody can place
     */
    Optional<WorldVector> direction(WarpLeg leg, Optional<WorldPoint> left, long tick) {
        Optional<WorldPoint> from = start(leg, left, tick);
        Optional<WorldPoint> to = end(leg, left, tick);
        if (from.isEmpty() || to.isEmpty()) {
            return Optional.empty();
        }
        double dx = to.get().x() - from.get().x();
        double dz = to.get().z() - from.get().z();
        double length = Math.hypot(dx, dz);
        return length < 1 ? Optional.empty() : Optional.of(new WorldVector(dx / length, 0, dz / length));
    }

    /**
     * The world point a permille along a leg's lane names: the two system roots, interpolated, and short of the far
     * star by the arrival standoff at the lane's end. An in-system jump runs from where she started to her drop-out
     * point beside the body, with no standoff.
     *
     * @param leg the leg
     * @param left where she left normal space
     * @param permille how far along it, when she is not arriving
     * @param arrival whether she comes out at its end
     * @param tick the celestial tick
     */
    Optional<WorldPoint> at(WarpLeg leg, Optional<WorldPoint> left, int permille, boolean arrival, long tick) {
        return at(leg, left, permille, arrival, end(leg, left, tick), direction(leg, left, tick), tick);
    }

    private Optional<WorldPoint> at(WarpLeg leg, Optional<WorldPoint> left, int permille, boolean arrival,
            Optional<WorldPoint> to, Optional<WorldVector> dir, long tick) {
        Optional<WorldPoint> from = start(leg, left, tick);
        if (from.isEmpty() || to.isEmpty() || dir.isEmpty()) {
            return leg.inSystem() && arrival ? to : Optional.empty();
        }
        double length = Math.hypot(to.get().x() - from.get().x(), to.get().z() - from.get().z());
        double least = standoff;
        double most = length - standoff;
        if (leg.inSystem()) {
            boolean toBody = nav.catalog().destination(leg.to()).map(d -> d.tier() == DestinationTier.BODY)
                    .orElse(false);
            least = 0;
            most = length - (toBody ? 0.0 : Math.min(length, standoff));
        }
        double along = arrival ? most : Math.min(most, Math.max(least, length * permille / 1000.0));
        return Optional.of(new WorldPoint(from.get().x() + dir.get().x() * along, WarpRuntime.CORRIDOR_Y,
                from.get().z() + dir.get().z() * along));
    }

    /**
     * Where a ship still on her way will come out at the leg's end, and how she will face.
     *
     * @param leg the leg
     * @param left where she left normal space
     * @param now the celestial tick now
     * @param ahead ticks until she comes out
     */
    Optional<Out> comingOut(WarpLeg leg, Optional<WorldPoint> left, long now, long ahead) {
        Optional<WorldVector> along = direction(leg, left, now);
        return at(leg, left, 1000, true, end(leg, left, now + ahead), along, now).map(point -> new Out(point, along));
    }
}
