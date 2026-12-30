package dev.voidcraft.domain.navigation;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.Destination;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.Optional;

/**
 * How a ship's charts grow (ADR-0169 D4): from where she is, read from the server's own record of her position,
 * never from anything a client says.
 *
 * <ul>
 *   <li>In a system of {@code voidcraft:space}: the system is surveyed (its security and faction, and so the lanes
 *       out of it are charted, with the system at each one's far end); every body in it, with its orbits and
 *       surface targets, is charted; and every body
 *       she is within {@link NavigationCatalog#surveyRangeMetres} of its arrival radius is surveyed, with them.
 *   <li>In a body's surface world: that body, its orbits and surface targets are surveyed, and its system charted.
 * </ul>
 *
 * <p>The regions and galaxy above whatever she charts are charted too, so the map can always browse down to it.
 * Bounded by one system's bodies and their subtrees a call; the composition root calls it once a second a ship.
 */
public final class NavigationSurvey {

    private final NavigationCatalog catalog;
    private final NavigationKnowledge knowledge;
    private final NavigationSpace space;

    /**
     * @param catalog the destinations
     * @param knowledge every ship's charts
     * @param space where bodies are
     */
    public NavigationSurvey(NavigationCatalog catalog, NavigationKnowledge knowledge, NavigationSpace space) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.knowledge = Objects.requireNonNull(knowledge, "knowledge");
        this.space = Objects.requireNonNull(space, "space");
    }

    /**
     * @param ship the ship
     * @param origin where the server holds her
     * @param tick the celestial tick
     * @return how many levels rose
     */
    public int observe(ShipKey ship, RouteOrigin origin, long tick) {
        return observe(ship, origin, tick, InstrumentReach.NONE);
    }

    /**
     * The plain survey, then what her instruments add (ADR-0184 D5). Bounded as the plain survey is, plus the systems
     * within {@link InstrumentReach#MAX_LANES} lanes and their bodies.
     *
     * @param ship the ship
     * @param origin where the server holds her
     * @param tick the celestial tick
     * @param reach what her working survey instruments add
     * @return how many levels rose
     */
    public int observe(ShipKey ship, RouteOrigin origin, long tick, InstrumentReach reach) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(reach, "reach");
        int raised = 0;
        if (origin instanceof RouteOrigin.InSpace inSpace) {
            raised += raise(ship, inSpace.system(), ChartLevel.SURVEYED);
            // A surveyed system's lanes are charted (NavigationKnowledge), and so is the system at each one's end.
            for (dev.voidcraft.model.navigation.Lane lane : catalog.lanesOf(inSpace.system())) {
                if (knowledge.levelOf(ship, lane, catalog) != ChartLevel.UNCHARTED) {
                    raised += raise(ship, lane.otherEnd(inSpace.system()), ChartLevel.CHARTED);
                }
            }
            for (CelestialKey body : catalog.bodiesIn(inSpace.system())) {
                Destination destination = catalog.destination(body).orElseThrow();
                Optional<WorldPoint> at = space.worldPositionOf(body, tick);
                double distance = at.isPresent() ? RouteOrigin.distance(at.get(), inSpace.position())
                        : Double.POSITIVE_INFINITY;
                boolean near = distance <= destination.arrivalRadiusMetres() + catalog.surveyRangeMetres();
                boolean scanned = distance <= destination.arrivalRadiusMetres() + reach.bodySurveyMetres();
                ChartLevel level = scanned && reach.resolve() ? ChartLevel.RESOLVED
                        : near || scanned || reach.wholeSystem() ? ChartLevel.SURVEYED : ChartLevel.CHARTED;
                raised += subtree(ship, body, level);
            }
            raised += lanes(ship, inSpace.system(), reach);
        } else {
            CelestialKey body = ((RouteOrigin.OnSurface) origin).body();
            if (catalog.destination(body).isEmpty()) {
                return 0;
            }
            raised += subtree(ship, body, ChartLevel.SURVEYED);
        }
        return raised;
    }

    /** The systems out along her charted lanes, breadth first, to the reach's depth; their bodies with them. */
    private int lanes(ShipKey ship, CelestialKey here, InstrumentReach reach) {
        int depth = Math.max(Math.max(reach.chartLanes(), reach.surveyLanes()), reach.laneStars() ? 1 : 0);
        if (depth == 0) {
            return 0;
        }
        int raised = 0;
        java.util.Set<CelestialKey> seen = new java.util.HashSet<>(java.util.List.of(here));
        java.util.List<CelestialKey> ring = java.util.List.of(here);
        for (int lanesOut = 1; lanesOut <= depth; lanesOut++) {
            java.util.List<CelestialKey> next = new java.util.ArrayList<>();
            for (CelestialKey from : ring) {
                for (dev.voidcraft.model.navigation.Lane lane : catalog.lanesOf(from)) {
                    if (knowledge.levelOf(ship, lane, catalog) == ChartLevel.UNCHARTED) {
                        continue;
                    }
                    CelestialKey there = lane.otherEnd(from);
                    if (seen.add(there)) {
                        next.add(there);
                    }
                }
            }
            for (CelestialKey system : next) {
                boolean survey = lanesOut <= reach.surveyLanes();
                ChartLevel systemLevel = survey || (lanesOut == 1 && reach.laneStars()) ? ChartLevel.SURVEYED
                        : lanesOut <= reach.chartLanes() ? ChartLevel.CHARTED : ChartLevel.UNCHARTED;
                if (systemLevel == ChartLevel.UNCHARTED) {
                    continue;
                }
                raised += raise(ship, system, systemLevel);
                if (survey || lanesOut <= reach.chartLanes()) {
                    for (CelestialKey body : catalog.bodiesIn(system)) {
                        raised += subtree(ship, body, survey ? ChartLevel.SURVEYED : ChartLevel.CHARTED);
                    }
                }
            }
            ring = next;
        }
        return raised;
    }

    private int raise(ShipKey ship, CelestialKey key, ChartLevel level) {
        if (catalog.destination(key).isEmpty()) {
            return 0;
        }
        int raised = raiseIfNew(ship, key, level);
        for (CelestialKey ancestor : catalog.ancestorsOf(key)) {
            raised += raiseIfNew(ship, ancestor, ChartLevel.CHARTED);
        }
        return raised;
    }

    /** Raises only what the ship does not already know, public charts included, so a book holds only her own. */
    private int raiseIfNew(ShipKey ship, CelestialKey key, ChartLevel level) {
        java.util.Optional<Destination> destination = catalog.destination(key);
        if (destination.isPresent() && knowledge.levelOf(ship, destination.get()).atLeast(level)) {
            return 0;
        }
        return knowledge.raise(ship, key, level) ? 1 : 0;
    }

    /** A body, then every orbit, site and moon under it, at one level; moons only charted unless near. */
    private int subtree(ShipKey ship, CelestialKey body, ChartLevel level) {
        int raised = raise(ship, body, level);
        Deque<CelestialKey> open = new ArrayDeque<>(catalog.childrenOf(body));
        while (!open.isEmpty()) {
            CelestialKey key = open.pop();
            Destination child = catalog.destination(key).orElseThrow();
            if (child.tier() == dev.voidcraft.model.navigation.DestinationTier.BODY) {
                // A moon is a body of its own: the system pass charts or surveys it by its own distance.
                continue;
            }
            raised += raiseIfNew(ship, key, level);
            open.addAll(catalog.childrenOf(key));
        }
        return raised;
    }
}
