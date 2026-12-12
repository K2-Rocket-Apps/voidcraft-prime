package dev.voidcraft.domain.navigation;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * Where a route starts (ADR-0169 D5): a ship in a system of {@code voidcraft:space}, or a ship in a body's surface
 * world (ADR-0163 D1). A ship anywhere else has no origin, and no route.
 */
public sealed interface RouteOrigin {

    /**
     * In space, in a system.
     *
     * @param system the system she is in
     * @param position where, in {@code voidcraft:space} world metres
     * @param atBody the body whose arrival radius she is inside, if any: she is already there, and a route from
     *     here starts as a route from that body does
     */
    record InSpace(CelestialKey system, WorldPoint position, Optional<CelestialKey> atBody) implements RouteOrigin {
        public InSpace {
            Objects.requireNonNull(system, "system");
            Objects.requireNonNull(position, "position");
            Objects.requireNonNull(atBody, "atBody");
        }

        /**
         * @param system the system
         * @param position the position
         */
        public InSpace(CelestialKey system, WorldPoint position) {
            this(system, position, Optional.empty());
        }
    }

    /**
     * In a body's surface world.
     *
     * @param body the body
     */
    record OnSurface(CelestialKey body) implements RouteOrigin {
        public OnSurface {
            Objects.requireNonNull(body, "body");
        }
    }

    /**
     * The system a point of {@code voidcraft:space} is in: the nearest system root whose charted bodies reach that
     * far, plus {@link #SYSTEM_MARGIN_METRES}; and the body of it whose arrival radius holds the point, if one does.
     * One distance a catalog system and one a body of the chosen system, which the catalog caps.
     *
     * @param catalog the catalog
     * @param space where systems are
     * @param position the point
     * @param tick the celestial tick
     * @return the origin, empty when the point is in no system
     */
    static Optional<RouteOrigin> inSpace(NavigationCatalog catalog, NavigationSpace space, WorldPoint position,
            long tick) {
        Objects.requireNonNull(catalog, "catalog");
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(position, "position");
        CelestialKey best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (CelestialKey system : catalog.systems()) {
            Optional<WorldPoint> root = space.worldPositionOf(system, tick);
            if (root.isEmpty()) {
                continue;
            }
            double distance = distance(root.get(), position);
            if (distance <= catalog.extentOf(system) + SYSTEM_MARGIN_METRES && distance < bestDistance) {
                best = system;
                bestDistance = distance;
            }
        }
        if (best == null) {
            return Optional.empty();
        }
        CelestialKey at = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (CelestialKey body : catalog.bodiesIn(best)) {
            Optional<WorldPoint> centre = space.worldPositionOf(body, tick);
            double radius = catalog.destination(body).orElseThrow().arrivalRadiusMetres();
            if (centre.isPresent()) {
                double distance = distance(centre.get(), position);
                if (distance <= radius && distance < nearest) {
                    at = body;
                    nearest = distance;
                }
            }
        }
        return Optional.of(new InSpace(best, position, Optional.ofNullable(at)));
    }

    /** How far beyond its charted bodies' reach a system extends, in world metres. */
    double SYSTEM_MARGIN_METRES = 250_000.0;

    /**
     * @param a one point
     * @param b another
     * @return the distance between them, in metres
     */
    static double distance(WorldPoint a, WorldPoint b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
