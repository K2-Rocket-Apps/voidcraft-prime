package dev.voidcraft.domain.navigation;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.Destination;
import dev.voidcraft.model.navigation.DestinationTier;
import dev.voidcraft.model.navigation.DisclosedFeature;
import dev.voidcraft.model.navigation.DistanceFrame;
import dev.voidcraft.model.navigation.FeatureCategory;
import dev.voidcraft.model.navigation.KnowledgeState;
import dev.voidcraft.model.navigation.Lane;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.RouteFault;
import dev.voidcraft.model.navigation.RouteLeg;
import dev.voidcraft.model.navigation.RoutePlan;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.planet.PlanetRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.PriorityQueue;

/**
 * Plans routes over one ship's own charts (ADR-0169 D5).
 *
 * <p><b>The graph is the hierarchy, read through the ship's knowledge.</b> A node is a routable destination the ship
 * has charted; nothing uncharted is ever a node, an end or a step, so a route can neither reveal nor use a place
 * the ship does not know. Edges are generated as the search reaches a node, never stored: sublight between the
 * bodies of one system, orbit insertion, change and departure within one body's bands, descent from low orbit to a
 * surface target, ascent from a surface world, and warp along a charted lane between two systems. Two systems with
 * no charted lane between them are disconnected, whatever the distance. A place or lane a known blocking obstacle
 * holds is not entered. A warp arrives at a system's root, so no route warps back into the system it started in,
 * which would be a jump across it; and a ship already inside a body's arrival radius starts as from that body.
 *
 * <p><b>Costs.</b> {@link RoutePreference#FASTEST} minimises the estimated time; {@link RoutePreference#SAFEST}
 * adds a time-equivalent penalty for each known hazard, obstacle and anomaly by severity, each suspected feature,
 * and each place charted but not surveyed, so the Helm can compare the quick way with the careful one.
 *
 * <p><b>Pruned exactly, then searched with A*.</b> A warp leg spans two system origins whichever body it leaves
 * from, so a system's bodies are expanded only in the system the route ends in, and a body's orbits only under the
 * body it ends at: neither prune removes a best route. The search is A* with the straight-line warp time between
 * systems as its estimate, which never overstates.
 *
 * <p><b>Bounded.</b> At most {@link #MAX_EXPANSIONS} nodes expanded and {@link #MAX_EDGE_EVALUATIONS} edges looked
 * at a query; a query that reaches either answers {@link RouteFault#SEARCH_LIMIT} rather than running on. Body
 * positions are read once a query, from the registry's pure ephemeris.
 *
 * <p>Stateless apart from its collaborators; called on the server thread.
 */
public final class RoutePlanner {

    /** The most nodes one query expands. */
    public static final int MAX_EXPANSIONS = 65_536;

    /** The most edges one query looks at. */
    public static final int MAX_EDGE_EVALUATIONS = 2_000_000;

    /** SAFEST's penalty for each point of a known hazard's severity, in seconds. */
    public static final double HAZARD_PENALTY_SECONDS = 600.0;
    /** SAFEST's penalty for each point of a known, unblocking obstacle's severity, in seconds. */
    public static final double OBSTACLE_PENALTY_SECONDS = 300.0;
    /** SAFEST's penalty for each point of a known anomaly's severity, in seconds. */
    public static final double ANOMALY_PENALTY_SECONDS = 200.0;
    /** SAFEST's penalty for each suspected feature, in seconds. */
    public static final double SUSPECTED_PENALTY_SECONDS = 900.0;
    /** SAFEST's penalty for ending a leg somewhere charted but not surveyed, in seconds. */
    public static final double UNSURVEYED_PENALTY_SECONDS = 600.0;

    /**
     * One query's answer: a plan or a fault, and what it cost to find.
     *
     * @param plan the plan, present exactly when {@code fault} is absent
     * @param fault why there is no plan
     * @param expansions how many nodes were expanded
     * @param edgeEvaluations how many edges were looked at
     */
    public record Result(Optional<RoutePlan> plan, Optional<RouteFault> fault, int expansions, int edgeEvaluations) {
        public Result {
            Objects.requireNonNull(plan, "plan");
            Objects.requireNonNull(fault, "fault");
            if (plan.isPresent() == fault.isPresent()) {
                throw new IllegalArgumentException("a result has exactly one of a plan and a fault");
            }
        }

        static Result of(RouteFault fault, int expansions, int edges) {
            return new Result(Optional.empty(), Optional.of(fault), expansions, edges);
        }
    }

    private final NavigationCatalog catalog;
    private final NavigationKnowledge knowledge;
    private final NavigationSpace space;
    private final RouteCostModel costs;

    /**
     * @param catalog the destinations and lanes
     * @param knowledge every ship's charts
     * @param space where bodies are
     * @param costs the estimate hooks
     */
    public RoutePlanner(NavigationCatalog catalog, NavigationKnowledge knowledge, NavigationSpace space,
            RouteCostModel costs) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.knowledge = Objects.requireNonNull(knowledge, "knowledge");
        this.space = Objects.requireNonNull(space, "space");
        this.costs = Objects.requireNonNull(costs, "costs");
    }

    /** @return the catalog this planner plans over */
    public NavigationCatalog catalog() {
        return catalog;
    }

    /**
     * Plans one route.
     *
     * @param ship whose charts
     * @param origin where she is
     * @param destination where to
     * @param preference what for
     * @param tick the celestial tick the estimates are computed at
     * @return the plan, or why there is none
     */
    public Result plan(ShipKey ship, Optional<RouteOrigin> origin, CelestialKey destination,
            RoutePreference preference, long tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(preference, "preference");
        Optional<Destination> target = catalog.destination(destination);
        if (target.isEmpty() || !target.get().tier().routable()
                || knowledge.levelOf(ship, target.get()) == ChartLevel.UNCHARTED) {
            return Result.of(RouteFault.UNKNOWN_DESTINATION, 0, 0);
        }
        if (origin.isEmpty() || !known(ship, origin.get())) {
            return Result.of(RouteFault.NO_ORIGIN, 0, 0);
        }
        Optional<RouteOrigin> start = origin.map(where -> chartedOrigin(ship, where));
        if (start.get() instanceof RouteOrigin.InSpace inSpace && (inSpace.system().equals(destination)
                || inSpace.atBody().filter(destination::equals).isPresent())) {
            return Result.of(RouteFault.ALREADY_THERE, 0, 0);
        }
        if (start.get() instanceof RouteOrigin.OnSurface onSurface
                && catalog.systemOf(onSurface.body()).filter(destination::equals).isPresent()) {
            // On a planet of the system asked for: she is in it, as a ship in its space is.
            return Result.of(RouteFault.ALREADY_THERE, 0, 0);
        }
        origin = start;
        Result result = new Search(ship, origin.get(), destination, preference, tick, false).run();
        if (result.fault().equals(Optional.of(RouteFault.NO_ROUTE))
                && new Search(ship, origin.get(), destination, preference, tick, true).run().plan().isPresent()) {
            // ADR-0194: a way exists, but only across a lane whose drive she has no working core for. The second
            // search is bounded as the first is and runs only when the first found nothing.
            return Result.of(RouteFault.NEEDS_TRANSWARP, result.expansions(), result.edgeEvaluations());
        }
        return result;
    }

    /**
     * Plans the routes the Helm compares: one of each preference.
     *
     * @param ship whose charts
     * @param origin where she is
     * @param destination where to
     * @param tick the celestial tick
     * @return the results, in {@link RoutePreference} order
     */
    public List<Result> compare(ShipKey ship, Optional<RouteOrigin> origin, CelestialKey destination, long tick) {
        List<Result> results = new ArrayList<>();
        for (RoutePreference preference : RoutePreference.values()) {
            results.add(plan(ship, origin, destination, preference, tick));
        }
        return results;
    }

    /** An origin at a body the ship has not charted starts as from her position, not from that body. */
    private RouteOrigin chartedOrigin(ShipKey ship, RouteOrigin origin) {
        if (origin instanceof RouteOrigin.InSpace inSpace && inSpace.atBody().isPresent()
                && catalog.destination(inSpace.atBody().get()).map(body -> knowledge.levelOf(ship, body))
                        .filter(level -> level != ChartLevel.UNCHARTED).isEmpty()) {
            return new RouteOrigin.InSpace(inSpace.system(), inSpace.position());
        }
        return origin;
    }

    private boolean known(ShipKey ship, RouteOrigin origin) {
        CelestialKey key = origin instanceof RouteOrigin.InSpace inSpace ? inSpace.system()
                : ((RouteOrigin.OnSurface) origin).body();
        return catalog.destination(key).map(destination -> knowledge.levelOf(ship, destination))
                .filter(level -> level != ChartLevel.UNCHARTED).isPresent();
    }

    /**
     * The shortest in-system warp jump offered, world metres beyond the body's arrival radius: anything nearer is
     * flown at sublight.
     */
    public static final double SYSTEM_WARP_MIN_METRES = 50_000.0;

    /** Seconds of tunnel an in-system jump always lasts, however short (WarpRuntime's floor on its transit). */
    public static final long SYSTEM_WARP_TRANSIT_SECONDS = 5L;

    /**
     * A step the search found: everything a leg needs, before it is known to be on the best path. {@code celestial}
     * is an in-system jump's length in celestial metres, what its drive is costed by; zero for every other mode.
     */
    private record Step(CelestialKey from, CelestialKey to, LegMode mode, Optional<Lane> lane, double distance,
            long seconds, double celestial) {
        Step(CelestialKey from, CelestialKey to, LegMode mode, Optional<Lane> lane, double distance, long seconds) {
            this(from, to, mode, lane, distance, seconds, 0.0);
        }
    }

    /** The one sentinel key the origin is searched under; never a catalog key, since it has no namespace rules. */
    private static final CelestialKey ORIGIN = new CelestialKey("voidcraft-route", "origin");

    private final class Search {

        private final ShipKey ship;
        private final RouteOrigin origin;
        private final CelestialKey destination;
        private final RoutePreference preference;
        private final long tick;
        private final Map<CelestialKey, Double> best = new HashMap<>();
        private final Map<CelestialKey, Step> via = new HashMap<>();
        private final Map<CelestialKey, Optional<WorldPoint>> positions = new HashMap<>();
        private final CelestialKey originSystem;
        private final CelestialKey destinationSystem;
        private final Optional<CelestialKey> destinationBody;
        private final Optional<CelestialPoint> destinationOrigin;
        private final Map<CelestialKey, Optional<CelestialPoint>> systemOrigins = new HashMap<>();
        private final Map<CelestialKey, Boolean> usableCache = new HashMap<>();
        /** Whether lanes are flown whatever drive they need: only to tell NEEDS_TRANSWARP from NO_ROUTE. */
        private final boolean anyDrive;
        private int expansions;
        private int edges;
        private long sequence;

        private record Queued(CelestialKey node, double cost, long sequence) {
        }

        Search(ShipKey ship, RouteOrigin origin, CelestialKey destination, RoutePreference preference, long tick,
                boolean anyDrive) {
            this.anyDrive = anyDrive;
            this.ship = ship;
            this.origin = origin;
            this.destination = destination;
            this.preference = preference;
            this.tick = tick;
            this.originSystem = origin instanceof RouteOrigin.InSpace inSpace ? inSpace.system()
                    : catalog.systemOf(((RouteOrigin.OnSurface) origin).body()).orElse(ORIGIN);
            Destination target = catalog.destination(destination).orElseThrow();
            this.destinationSystem = catalog.systemOf(destination).orElseThrow();
            this.destinationBody = target.tier() == DestinationTier.SYSTEM ? Optional.empty()
                    : Optional.of(target.celestialBody());
            this.destinationOrigin = systemOrigin(destinationSystem);
        }

        private Optional<CelestialPoint> systemOrigin(CelestialKey system) {
            return systemOrigins.computeIfAbsent(system, key -> space.system(key).map(d -> d.origin()));
        }

        /**
         * A* heuristic: the warp time of the straight line between this node's system and the destination's. Every
         * route between two systems warps lanes whose ends are system origins, so by the triangle inequality it
         * warps at least this far, and SAFEST's penalties only add: the estimate never overstates.
         */
        private double heuristic(CelestialKey node) {
            CelestialKey system = node.equals(ORIGIN) ? originSystem : catalog.systemOf(node).orElse(originSystem);
            if (system.equals(destinationSystem) || destinationOrigin.isEmpty()) {
                return 0.0;
            }
            Optional<CelestialPoint> here = systemOrigin(system);
            return here.map(point -> celestialDistance(point, destinationOrigin.get())
                    / costs.fastestWarpCelestialMetresPerSecond()).orElse(0.0);
        }

        Result run() {
            PriorityQueue<Queued> open = new PriorityQueue<>((a, b) -> {
                int byCost = Double.compare(a.cost, b.cost);
                return byCost != 0 ? byCost : Long.compare(a.sequence, b.sequence);
            });
            best.put(ORIGIN, 0.0);
            open.add(new Queued(ORIGIN, heuristic(ORIGIN), sequence++));
            java.util.Set<CelestialKey> closed = new java.util.HashSet<>();
            while (!open.isEmpty()) {
                Queued next = open.poll();
                if (!closed.add(next.node)) {
                    continue;
                }
                double g = best.get(next.node);
                if (next.node.equals(destination)) {
                    return build();
                }
                if (++expansions > MAX_EXPANSIONS) {
                    return Result.of(RouteFault.SEARCH_LIMIT, expansions, edges);
                }
                for (Step step : steps(next.node)) {
                    if (++edges > MAX_EDGE_EVALUATIONS) {
                        return Result.of(RouteFault.SEARCH_LIMIT, expansions, edges);
                    }
                    if (closed.contains(step.to)) {
                        continue;
                    }
                    double cost = g + weight(step);
                    if (cost < best.getOrDefault(step.to, Double.POSITIVE_INFINITY)) {
                        best.put(step.to, cost);
                        via.put(step.to, step);
                        open.add(new Queued(step.to, cost + heuristic(step.to), sequence++));
                    }
                }
            }
            return Result.of(RouteFault.NO_ROUTE, expansions, edges);
        }

        private Result build() {
            List<Step> path = new ArrayList<>();
            CelestialKey at = destination;
            while (!at.equals(ORIGIN)) {
                Step step = via.get(at);
                path.add(step);
                at = step.from;
                if (path.size() > RoutePlan.MAX_LEGS) {
                    return Result.of(RouteFault.SEARCH_LIMIT, expansions, edges);
                }
            }
            Collections.reverse(path);
            List<RouteLeg> legs = new ArrayList<>(path.size());
            for (Step step : path) {
                legs.add(leg(step));
            }
            return new Result(Optional.of(new RoutePlan(ship, destination, preference, catalog.revision(), tick,
                    legs)), Optional.empty(), expansions, edges);
        }

        private RouteLeg leg(Step step) {
            Destination to = catalog.destination(step.to).orElseThrow();
            ChartLevel level = knowledge.levelOf(ship, to);
            List<DisclosedFeature> features = new ArrayList<>();
            if (step.lane.isPresent()) {
                ChartLevel laneLevel = knowledge.levelOf(ship, step.lane.get(), catalog);
                features.addAll(step.lane.get().details().disclosedFeatures(laneLevel));
                level = laneLevel.ordinal() < level.ordinal() ? laneLevel : level;
            }
            features.addAll(to.details().disclosedFeatures(knowledge.levelOf(ship, to)));
            boolean warp = step.mode == LegMode.WARP;
            OptionalDouble energy = step.mode == LegMode.SYSTEM_WARP ? costs.energyJoules(LegMode.WARP, step.celestial)
                    : step.mode == LegMode.WARP && step.lane.isPresent()
                            ? costs.laneEnergyJoules(step.distance, step.lane.get().requiredDrive())
                            : costs.energyJoules(step.mode, step.distance);
            return new RouteLeg(step.from.equals(ORIGIN) ? Optional.empty() : Optional.of(step.from), step.to,
                    step.mode, step.lane.map(Lane::key), warp ? DistanceFrame.CELESTIAL_METRES
                            : DistanceFrame.WORLD_METRES, step.distance, step.seconds, energy, step.mode.warp(), level,
                    features, step.mode == LegMode.ORBIT_INSERTION || step.mode == LegMode.ORBIT_CHANGE
                            || step.mode == LegMode.ASCENT && to.tier() == DestinationTier.ORBIT
                            ? to.band() : Optional.empty(),
                    to.site());
        }

        private double weight(Step step) {
            double seconds = step.seconds;
            if (preference == RoutePreference.FASTEST) {
                return seconds;
            }
            Destination to = catalog.destination(step.to).orElseThrow();
            double penalty = penalty(to.details().disclosedFeatures(knowledge.levelOf(ship, to)),
                    knowledge.levelOf(ship, to));
            if (step.lane.isPresent()) {
                ChartLevel laneLevel = knowledge.levelOf(ship, step.lane.get(), catalog);
                penalty += penalty(step.lane.get().details().disclosedFeatures(laneLevel), laneLevel);
            }
            return seconds + penalty;
        }

        private double penalty(List<DisclosedFeature> features, ChartLevel level) {
            double penalty = level == ChartLevel.SURVEYED ? 0.0 : UNSURVEYED_PENALTY_SECONDS;
            for (DisclosedFeature feature : features) {
                if (feature.state() == KnowledgeState.UNCERTAIN) {
                    penalty += SUSPECTED_PENALTY_SECONDS;
                    continue;
                }
                double each = switch (feature.category()) {
                    case HAZARD -> HAZARD_PENALTY_SECONDS;
                    case OBSTACLE -> OBSTACLE_PENALTY_SECONDS;
                    case ANOMALY -> ANOMALY_PENALTY_SECONDS;
                };
                penalty += each * feature.severity();
            }
            return penalty;
        }

        private List<Step> steps(CelestialKey node) {
            List<Step> steps = new ArrayList<>();
            if (node.equals(ORIGIN)) {
                if (origin instanceof RouteOrigin.InSpace inSpace) {
                    if (inSpace.atBody().isPresent()) {
                        // Already at a body: a route from here is a route from it, leg for leg.
                        bodySteps(ORIGIN, catalog.destination(inSpace.atBody().get()).orElseThrow(), steps);
                        return steps;
                    }
                    if (inSpace.system().equals(destinationSystem)) {
                        sublightToBodies(ORIGIN, inSpace.position(), inSpace.system(), Optional.empty(), steps);
                        systemWarpToBodies(ORIGIN, inSpace.position(), inSpace.system(), Optional.empty(), steps);
                    }
                    warpFrom(ORIGIN, inSpace.system(), steps);
                } else {
                    ascend(((RouteOrigin.OnSurface) origin).body(), steps);
                }
                return steps;
            }
            Destination at = catalog.destination(node).orElseThrow();
            switch (at.tier()) {
                case SYSTEM -> {
                    // Warp from a body costs what warp from the root does (lanes join system origins), so a
                    // system's bodies matter only in the system the route ends in.
                    if (node.equals(destinationSystem)) {
                        position(node).ifPresent(root -> {
                            sublightToBodies(node, root, node, Optional.empty(), steps);
                            systemWarpToBodies(node, root, node, Optional.empty(), steps);
                        });
                    }
                    warpFrom(node, node, steps);
                }
                case BODY -> bodySteps(node, at, steps);
                case ORBIT -> {
                    CelestialKey bodyKey = at.parent().orElseThrow();
                    Destination body = catalog.destination(bodyKey).orElseThrow();
                    for (CelestialKey sibling : catalog.childrenOf(bodyKey)) {
                        Destination other = catalog.destination(sibling).orElseThrow();
                        if (!sibling.equals(node) && other.tier() == DestinationTier.ORBIT && usable(other)) {
                            steps.add(orbital(node, sibling, LegMode.ORBIT_CHANGE,
                                    Math.abs(other.altitudeMetres() - at.altitudeMetres())));
                        }
                    }
                    if (usable(body)) {
                        steps.add(orbital(node, bodyKey, LegMode.ORBIT_DEPARTURE, Math.max(0.0,
                                body.arrivalRadiusMetres() - (body.surfaceRadiusMetres() + at.altitudeMetres()))));
                    }
                    if (at.band().orElseThrow() == PlanetRegion.LOW_ORBIT) {
                        for (CelestialKey child : catalog.childrenOf(node)) {
                            Destination site = catalog.destination(child).orElseThrow();
                            if (site.tier() == DestinationTier.SURFACE_TARGET && usable(site)) {
                                steps.add(orbital(node, child, LegMode.DESCENT, at.altitudeMetres()));
                            }
                        }
                    }
                }
                default -> {
                    // A surface target is a leaf: routes leave a surface from the origin, by ascent.
                }
            }
            return steps;
        }

        /** Every step out of a body: sublight to the system's other bodies, into its orbits, warp out. */
        private void bodySteps(CelestialKey from, Destination at, List<Step> steps) {
            CelestialKey system = catalog.systemOf(at.key()).orElseThrow();
            // A body reached by sublight is never a waypoint for more sublight: it would only "stop" at a body that
            // happens to lie near the line to save its approach radius, which is no route a pilot would fly.
            Step reached = via.get(at.key());
            // The same holds of a body jumped to: a second jump from it is never shorter than one straight there.
            boolean passingThrough = reached != null && (reached.mode == LegMode.SUBLIGHT
                    || reached.mode == LegMode.SYSTEM_WARP) && !from.equals(ORIGIN);
            if (system.equals(destinationSystem) && !passingThrough) {
                position(at.key()).ifPresent(here -> {
                    sublightToBodies(from, here, system, Optional.of(at.key()), steps);
                    systemWarpToBodies(from, here, system, Optional.of(at.key()), steps);
                });
            }
            // An orbit is a dead end but for its own body's other bands and sites: only the destination's body's
            // orbits can be on a best route.
            for (CelestialKey child : destinationBody.filter(at.key()::equals).isPresent()
                    ? catalog.childrenOf(at.key()) : List.<CelestialKey>of()) {
                Destination orbit = catalog.destination(child).orElseThrow();
                if (orbit.tier() == DestinationTier.ORBIT && usable(orbit)) {
                    double distance = Math.max(0.0, at.arrivalRadiusMetres()
                            - (at.surfaceRadiusMetres() + orbit.altitudeMetres()));
                    steps.add(orbital(from, child, LegMode.ORBIT_INSERTION, distance));
                }
            }
            warpFrom(from, system, steps);
        }

        private void sublightToBodies(CelestialKey from, WorldPoint here, CelestialKey system,
                Optional<CelestialKey> self, List<Step> steps) {
            for (CelestialKey key : catalog.bodiesIn(system)) {
                if (self.isPresent() && self.get().equals(key)) {
                    continue;
                }
                Destination body = catalog.destination(key).orElseThrow();
                if (!usable(body)) {
                    continue;
                }
                edges++;
                Optional<WorldPoint> there = position(key);
                if (there.isEmpty()) {
                    continue;
                }
                double distance = Math.max(0.0, RouteOrigin.distance(here, there.get()) - body.arrivalRadiusMetres());
                steps.add(new Step(from, key, LegMode.SUBLIGHT, Optional.empty(), distance,
                        seconds(distance, costs.sublightMetresPerSecond(), LegMode.SUBLIGHT)));
            }
        }

        /**
         * In-system warp (the owner's 2026-11-23 request): a short jump from here to each charted body of the system
         * that lies far enough off, dropping out just ahead of it. Costed as the drive's warp over the jump's length
         * in celestial metres (the system's own scale), plus its spool and the tunnel's floor.
         */
        private void systemWarpToBodies(CelestialKey from, WorldPoint here, CelestialKey system,
                Optional<CelestialKey> self, List<Step> steps) {
            Optional<Double> scale = space.system(system).map(descriptor -> (double) descriptor.metresPerWorldMetre());
            if (scale.isEmpty()) {
                return;
            }
            for (CelestialKey key : catalog.bodiesIn(system)) {
                if (self.isPresent() && self.get().equals(key)) {
                    continue;
                }
                Destination body = catalog.destination(key).orElseThrow();
                if (!usable(body)) {
                    continue;
                }
                edges++;
                Optional<WorldPoint> there = position(key);
                if (there.isEmpty()) {
                    continue;
                }
                double distance = Math.max(0.0, RouteOrigin.distance(here, there.get()) - body.arrivalRadiusMetres());
                if (distance < SYSTEM_WARP_MIN_METRES) {
                    continue;
                }
                double celestial = distance * scale.get();
                long seconds = seconds(celestial, costs.warpCelestialMetresPerSecond(), LegMode.WARP)
                        + SYSTEM_WARP_TRANSIT_SECONDS;
                steps.add(new Step(from, key, LegMode.SYSTEM_WARP, Optional.empty(), distance, seconds, celestial));
            }
        }

        private void warpFrom(CelestialKey from, CelestialKey system, List<Step> steps) {
            for (Lane lane : catalog.lanesOf(system)) {
                CelestialKey other = lane.otherEnd(system);
                if (other.equals(originSystem)) {
                    // Warping back into the system the route started in would arrive at its root: a teleport
                    // across her own system, not a route. The search found it; it is refused here.
                    continue;
                }
                Destination end = catalog.destination(other).orElseThrow();
                ChartLevel laneLevel = knowledge.levelOf(ship, lane, catalog);
                if (laneLevel == ChartLevel.UNCHARTED || blocked(lane.details().disclosedFeatures(laneLevel))
                        || !usable(end) || !(anyDrive || lane.flownBy(costs::flies))) {
                    continue;
                }
                Optional<CelestialPoint> a = systemOrigin(system);
                Optional<CelestialPoint> b = systemOrigin(other);
                if (a.isEmpty() || b.isEmpty()) {
                    continue;
                }
                double distance = celestialDistance(a.get(), b.get());
                steps.add(new Step(from, other, LegMode.WARP, Optional.of(lane), distance,
                        (long) Math.ceil(distance / costs.laneWarpCelestialMetresPerSecond(distance,
                                lane.requiredDrive())) + costs.laneOverheadSeconds(lane.requiredDrive())));
            }
        }

        private void ascend(CelestialKey body, List<Step> steps) {
            Destination at = catalog.destination(body).orElseThrow();
            boolean any = false;
            for (CelestialKey child : catalog.childrenOf(body)) {
                Destination orbit = catalog.destination(child).orElseThrow();
                if (orbit.tier() == DestinationTier.ORBIT && orbit.band().orElseThrow() == PlanetRegion.LOW_ORBIT
                        && usable(orbit)) {
                    steps.add(orbital(ORIGIN, child, LegMode.ASCENT, orbit.altitudeMetres()));
                    any = true;
                }
            }
            if (!any && usable(at)) {
                steps.add(orbital(ORIGIN, body, LegMode.ASCENT,
                        Math.max(0.0, at.arrivalRadiusMetres() - at.surfaceRadiusMetres())));
            }
        }

        private Step orbital(CelestialKey from, CelestialKey to, LegMode mode, double distance) {
            edges++;
            return new Step(from, to, mode, Optional.empty(), distance,
                    seconds(distance, costs.orbitalMetresPerSecond(), mode));
        }

        private long seconds(double distance, double speed, LegMode mode) {
            return (long) Math.ceil(distance / speed) + costs.overheadSeconds(mode);
        }

        private boolean usable(Destination destination) {
            return usableCache.computeIfAbsent(destination.key(), key -> {
                ChartLevel level = knowledge.levelOf(ship, destination);
                return level != ChartLevel.UNCHARTED && !blocked(destination.details().disclosedFeatures(level));
            });
        }

        private boolean blocked(List<DisclosedFeature> features) {
            for (DisclosedFeature feature : features) {
                if (feature.state() == KnowledgeState.KNOWN && feature.blocking()
                        && feature.category() == FeatureCategory.OBSTACLE) {
                    return true;
                }
            }
            return false;
        }

        private Optional<WorldPoint> position(CelestialKey body) {
            return positions.computeIfAbsent(body, key -> space.worldPositionOf(key, tick));
        }
    }

    private static double celestialDistance(CelestialPoint a, CelestialPoint b) {
        double dx = (double) a.x() - (double) b.x();
        double dy = (double) a.y() - (double) b.y();
        double dz = (double) a.z() - (double) b.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
