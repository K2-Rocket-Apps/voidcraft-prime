package dev.voidcraft.domain.navigation;

import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.RouteFault;
import dev.voidcraft.model.navigation.RoutePlan;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * The server's navigation (ADR-0169): the current catalog, every ship's charts and confirmed route, and the one
 * way to plan, so the Helm handler, the map projection, the survey pass and a developer command all plan against
 * the same state.
 *
 * <p>Thread ownership: the server thread. The catalog reference is replaced whole on a rebuild and never mutated.
 */
public final class NavigationService {

    /** Where the server holds a ship, as a route origin. */
    @FunctionalInterface
    public interface ShipLocator {
        /**
         * @param ship a ship
         * @param tick the celestial tick
         * @return where she is, empty when she is in no system and no surface world, or not loaded
         */
        Optional<RouteOrigin> originOf(ShipKey ship, long tick);
    }

    private final NavigationKnowledge knowledge = new NavigationKnowledge();
    private final RoutePlanBook plans = new RoutePlanBook();
    private final NavigationSpace space;
    private final RouteCostModel costs;
    private final ShipLocator locator;
    private final LongSupplier celestialTick;
    private NavigationCatalog catalog = NavigationCatalog.empty();
    private NavigationCharts charts = NavigationCharts.EMPTY;
    private java.util.function.Function<ShipKey, RouteCostModel> shipCosts;

    /**
     * @param space where bodies are
     * @param costs the estimate hooks
     * @param locator where the server holds each ship
     * @param celestialTick the celestial clock (ADR-0025 D4)
     */
    public NavigationService(NavigationSpace space, RouteCostModel costs, ShipLocator locator,
            LongSupplier celestialTick) {
        this.space = Objects.requireNonNull(space, "space");
        this.costs = Objects.requireNonNull(costs, "costs");
        this.locator = Objects.requireNonNull(locator, "locator");
        this.celestialTick = Objects.requireNonNull(celestialTick, "celestialTick");
        this.shipCosts = ignored -> this.costs;
    }

    /**
     * Each ship's own estimate hooks (Issue #43, ADR-0171 D2): her warp drive's speed and field energy, so the star map
     * shows what <em>she</em> would take. A ship with no drive model gets the standard one.
     *
     * @param byShip a ship's model; never null for a ship
     */
    public void useShipCosts(java.util.function.Function<ShipKey, RouteCostModel> byShip) {
        Objects.requireNonNull(byShip, "byShip");
        this.shipCosts = ship -> Objects.requireNonNullElse(byShip.apply(ship), costs);
    }

    /**
     * Builds the catalog again from charts and the registry, keeping its revision when nothing changed, and
     * checks every confirmed plan against it.
     *
     * @param newCharts the charts
     * @param registry the registry, read only
     * @return the catalog now in force
     */
    public NavigationCatalog rebuild(NavigationCharts newCharts, CelestialRegistry registry) {
        charts = Objects.requireNonNull(newCharts, "newCharts");
        catalog = NavigationCatalog.build(charts, registry, catalog);
        plans.revalidate(catalog, knowledge);
        return catalog;
    }

    /**
     * Seeds the revision a save recorded, before the first build of a run (ADR-0169 D6): the catalog's revision then
     * never goes back across a restart.
     *
     * @param revision the saved revision
     * @param fingerprint the saved fingerprint
     */
    public void seedRevision(long revision, long fingerprint) {
        if (catalog.size() == 0 && revision > catalog.revision()) {
            catalog = NavigationCatalog.seeded(revision, fingerprint);
        }
    }

    /**
     * Forgets a retired ship's charts and route.
     *
     * @param ship the ship
     */
    public void forget(ShipKey ship) {
        knowledge.forget(ship);
        plans.clear(ship);
    }

    /**
     * ADR-0194: the galaxy a point is in, for the sky: the chart root of the system whose root is nearest, so a ship
     * dropped out between the galaxies is under the sky of the one she is nearer.
     *
     * @param at a point in {@code voidcraft:space}
     * @param tick the server tick
     * @return the galaxy, empty when no charted system is placed
     */
    public Optional<CelestialKey> galaxyAt(dev.voidcraft.model.space.WorldPoint at, long tick) {
        Objects.requireNonNull(at, "at");
        NavigationCatalog current = catalog;
        CelestialKey nearest = null;
        double best = Double.POSITIVE_INFINITY;
        for (CelestialKey system : current.systems()) {
            Optional<dev.voidcraft.model.space.WorldPoint> root = space.worldPositionOf(system, tick);
            if (root.isEmpty()) {
                continue;
            }
            double dx = root.get().x() - at.x();
            double dy = root.get().y() - at.y();
            double dz = root.get().z() - at.z();
            double squared = dx * dx + dy * dy + dz * dz;
            if (squared < best) {
                best = squared;
                nearest = system;
            }
        }
        if (nearest == null) {
            return Optional.empty();
        }
        List<CelestialKey> chain = current.ancestorsOf(nearest);
        return chain.isEmpty() ? Optional.empty() : Optional.of(chain.get(0));
    }

    /** @return the catalog now in force */
    public NavigationCatalog catalog() {
        return catalog;
    }

    /** @return the charts the catalog was last built from */
    public NavigationCharts charts() {
        return charts;
    }

    /** @return every ship's charts */
    public NavigationKnowledge knowledge() {
        return knowledge;
    }

    /** @return every ship's confirmed route */
    public RoutePlanBook plans() {
        return plans;
    }

    /** @return where bodies are */
    public NavigationSpace space() {
        return space;
    }

    /** @return the celestial tick now */
    public long tick() {
        return celestialTick.getAsLong();
    }

    /**
     * @param ship a ship
     * @return where the server holds her now
     */
    public Optional<RouteOrigin> originOf(ShipKey ship) {
        return locator.originOf(ship, tick());
    }

    /**
     * @param ship whose charts
     * @param destination where to
     * @param preference what for
     * @return the route the server would plan now
     */
    public RoutePlanner.Result plan(ShipKey ship, CelestialKey destination, RoutePreference preference) {
        long now = tick();
        return planner(ship).plan(ship, locator.originOf(ship, now), destination, preference, now);
    }

    /**
     * @param ship whose charts
     * @param destination where to
     * @return one route of each preference, in {@link RoutePreference} order
     */
    public List<RoutePlanner.Result> compare(ShipKey ship, CelestialKey destination) {
        long now = tick();
        return planner(ship).compare(ship, locator.originOf(ship, now), destination, now);
    }

    /** @return a planner over the state now */
    public RoutePlanner planner() {
        return new RoutePlanner(catalog, knowledge, space, costs);
    }

    /**
     * @param ship whose drive estimates the costs
     * @return a planner over the state now with her own estimate hooks
     */
    public RoutePlanner planner(ShipKey ship) {
        return new RoutePlanner(catalog, knowledge, space, shipCosts.apply(Objects.requireNonNull(ship, "ship")));
    }

    /**
     * One survey of one ship from where the server holds her, then a check of her plan against what she now knows.
     *
     * @param ship the ship
     * @return how many chart levels rose
     */
    public int survey(ShipKey ship) {
        return survey(ship, InstrumentReach.NONE);
    }

    /**
     * The plain survey, carried further by the ship's working survey instruments (ADR-0184 D5).
     *
     * @param ship the ship
     * @param reach what her instruments add
     * @return how many levels rose
     */
    public int survey(ShipKey ship, InstrumentReach reach) {
        Objects.requireNonNull(reach, "reach");
        long now = tick();
        Optional<RouteOrigin> origin = locator.originOf(ship, now);
        if (origin.isEmpty()) {
            return 0;
        }
        int raised = new NavigationSurvey(catalog, knowledge, space).observe(ship, origin.get(), now, reach);
        if (raised > 0) {
            plans.revalidate(catalog, knowledge);
        }
        return raised;
    }

    /**
     * What her instruments would read of the system at the end of her lane while she is in warp (master plan R10):
     * nothing is raised. See {@link NavigationSurvey#planAhead}.
     *
     * @param ship the ship
     * @param system the system she is bound for
     * @param arrival where she will come out
     * @param reach what her instruments read
     * @return what they would raise, in order
     */
    public List<NavigationSurvey.Raise> planAhead(ShipKey ship, CelestialKey system,
            dev.voidcraft.model.space.WorldPoint arrival, InstrumentReach reach) {
        return new NavigationSurvey(catalog, knowledge, space).planAhead(ship, system, arrival, tick(), reach);
    }

    /**
     * Raises what a survey ahead has read, and checks every confirmed route once if anything rose.
     *
     * @param ship the ship
     * @param raises what was read
     * @return those whose own level rose
     */
    public List<NavigationSurvey.Raise> learn(ShipKey ship, List<NavigationSurvey.Raise> raises) {
        Objects.requireNonNull(raises, "raises");
        if (raises.isEmpty()) {
            return List.of();
        }
        List<NavigationSurvey.Raise> rose = new NavigationSurvey(catalog, knowledge, space).learn(ship, raises);
        if (!rose.isEmpty()) {
            plans.revalidate(catalog, knowledge);
        }
        return rose;
    }

    /**
     * Whether an order to confirm a route stands: what the handler checks at submission and again at drain.
     *
     * @param ship the ship
     * @param destination where to
     * @param preference which route
     * @param catalogRevision the revision the pilot reviewed
     * @param digest the route the pilot reviewed
     * @return the plan to confirm, or why not
     */
    public Confirmation confirmation(ShipKey ship, CelestialKey destination, RoutePreference preference,
            long catalogRevision, long digest) {
        if (catalogRevision != catalog.revision()) {
            return new Confirmation(Optional.empty(), Optional.empty(), true);
        }
        RoutePlanner.Result result = plan(ship, destination, preference);
        if (result.plan().isEmpty()) {
            return new Confirmation(Optional.empty(), result.fault(), false);
        }
        if (result.plan().get().digest() != digest) {
            return new Confirmation(Optional.empty(), Optional.empty(), true);
        }
        return new Confirmation(result.plan(), Optional.empty(), false);
    }

    /**
     * An order's verdict.
     *
     * @param plan the plan to confirm, when it stands
     * @param fault why the server would plan no route
     * @param superseded whether the reviewed route is no longer the one the server plans
     */
    public record Confirmation(Optional<RoutePlan> plan, Optional<RouteFault> fault, boolean superseded) {
        public Confirmation {
            Objects.requireNonNull(plan, "plan");
            Objects.requireNonNull(fault, "fault");
        }
    }
}
