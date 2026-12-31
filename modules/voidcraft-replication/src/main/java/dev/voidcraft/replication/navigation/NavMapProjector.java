package dev.voidcraft.replication.navigation;

import dev.voidcraft.contract.navigation.NavMapRequest;
import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.domain.navigation.NavigationCatalog;
import dev.voidcraft.domain.navigation.NavigationKnowledge;
import dev.voidcraft.domain.navigation.NavigationService;
import dev.voidcraft.domain.navigation.RouteOrigin;
import dev.voidcraft.domain.navigation.RoutePlanBook;
import dev.voidcraft.domain.navigation.RoutePlanner;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.Destination;
import dev.voidcraft.model.navigation.DestinationTier;
import dev.voidcraft.model.navigation.DisclosedFeature;
import dev.voidcraft.model.navigation.KnowledgeState;
import dev.voidcraft.model.navigation.Lane;
import dev.voidcraft.model.navigation.RouteLeg;
import dev.voidcraft.model.navigation.RoutePlan;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Builds one seat's Helm map from the server's navigation (ADR-0169 D7).
 *
 * <p><b>What is projected is what the ship's charts hold.</b> The focus, every child, every lane and the selection
 * are resolved against {@link NavigationKnowledge}: an uncharted key asked for is answered as if it had not been
 * (the focus falls back to where the ship is, the selection is dropped), an uncharted child is not listed and not
 * counted, and every feature is {@link dev.voidcraft.model.navigation.NavDetails#disclosedFeatures}. Security and
 * faction are sent only for a surveyed place, and then only when the charts record one. Nothing here reads a
 * client value but the request's keys and page.
 *
 * <p><b>One level, one page.</b> At most {@link NavMapView#MAX_CHILDREN} children are looked at past the page's
 * start; positions come from the registry's pure ephemeris; routes are the planner's, bounded as it is. Browsing
 * never loads a chunk or simulates a world.
 *
 * <p>Stateless; called on the server thread.
 */
public final class NavMapProjector {

    private final NavigationService navigation;
    private final java.util.function.Function<CelestialKey, Optional<dev.voidcraft.model.celestial.BodyLook>> looks;

    /**
     * @param navigation the server's navigation
     */
    public NavMapProjector(NavigationService navigation) {
        this(navigation, key -> Optional.empty());
    }

    /**
     * @param navigation the server's navigation
     * @param looks each body's admitted look (ADR-0126, ADR-0168), for how the map draws it
     */
    public NavMapProjector(NavigationService navigation,
            java.util.function.Function<CelestialKey, Optional<dev.voidcraft.model.celestial.BodyLook>> looks) {
        this.navigation = Objects.requireNonNull(navigation, "navigation");
        this.looks = Objects.requireNonNull(looks, "looks");
    }

    /**
     * @param ship whose charts the seat reads
     * @param request what the seat asked for
     * @return the view
     */
    public NavMapView project(ShipKey ship, NavMapRequest request) {
        return project(ship, request, true);
    }

    private NavMapView project(ShipKey ship, NavMapRequest request, boolean mayClimb) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(request, "request");
        NavigationCatalog catalog = navigation.catalog();
        NavigationKnowledge knowledge = navigation.knowledge();
        long tick = navigation.tick();
        Optional<RouteOrigin> origin = navigation.originOf(ship);
        Optional<CelestialKey> shipPlace = origin.flatMap(where -> where instanceof RouteOrigin.InSpace inSpace
                ? inSpace.atBody().filter(key -> charted(catalog, knowledge, ship, key))
                        .or(() -> Optional.of(inSpace.system()))
                : Optional.of(((RouteOrigin.OnSurface) where).body()))
                .filter(key -> charted(catalog, knowledge, ship, key));

        Optional<CelestialKey> selection = request.selection().filter(key -> charted(catalog, knowledge, ship, key));
        // ADR-0194: the level above the galaxies, once she has charted two.
        List<CelestialKey> galaxies = catalog.roots().stream()
                .filter(root -> charted(catalog, knowledge, ship, root)).toList();
        boolean aboveGalaxies = galaxies.size() >= 2;
        boolean knownSpace = aboveGalaxies && request.focus().filter(NavMapRequest.KNOWN_SPACE::equals).isPresent();
        Destination focus = knownSpace ? KNOWN_SPACE : focusOf(catalog, knowledge, ship, request.focus(), shipPlace);
        List<CelestialKey> charted = new ArrayList<>();
        for (CelestialKey child : knownSpace ? galaxies : catalog.childrenOf(focus.key())) {
            if (charted(catalog, knowledge, ship, child)) {
                charted.add(child);
            }
        }
        if (charted.isEmpty() && mayClimb && focus.parent().filter(parent -> charted(catalog, knowledge, ship,
                parent)).isPresent()) {
            // A leaf is shown in its charted parent's level, selected; once, so no chain of fallbacks can loop.
            selection = selection.or(() -> Optional.of(focus.key()));
            return project(ship, new NavMapRequest(focus.parent(), selection, 0), false);
        }
        int pages = Math.max(1, (charted.size() + NavMapView.MAX_CHILDREN - 1) / NavMapView.MAX_CHILDREN);
        int page = Math.min(request.page(), pages - 1);
        List<CelestialKey> shown = charted.subList(page * NavMapView.MAX_CHILDREN,
                Math.min(charted.size(), (page + 1) * NavMapView.MAX_CHILDREN));

        Frame frame = frameOf(catalog, focus, tick);
        List<NavMapView.MapNode> children = new ArrayList<>(shown.size());
        Map<CelestialKey, Integer> index = new HashMap<>();
        for (CelestialKey key : shown) {
            Destination child = catalog.destination(key).orElseThrow();
            ChartLevel level = knowledge.levelOf(ship, child);
            List<DisclosedFeature> features = child.details().disclosedFeatures(level);
            boolean browsable = catalog.childrenOf(key).stream().anyMatch(grand -> charted(catalog, knowledge, ship,
                    grand));
            index.put(key, children.size());
            children.add(new NavMapView.MapNode(place(child, level), frame.locate(child, tick),
                    child.tier() == DestinationTier.ORBIT ? bodyOf(catalog, child).surfaceRadiusMetres()
                            + child.altitudeMetres() : 0.0,
                    child.site().map(site -> site.face()), browsable, count(features, KnowledgeState.KNOWN),
                    count(features, KnowledgeState.UNCERTAIN), securityOf(child, level),
                    lookOf(child).map(dev.voidcraft.model.celestial.BodyLook::category),
                    lookOf(child).map(look -> look.atmosphereRgb() & 0xFFFFFF).orElse(0)));
        }

        List<NavMapView.MapLane> lanes = knownSpace ? betweenGalaxies(catalog, knowledge, ship, index)
                : new ArrayList<>();
        for (CelestialKey key : knownSpace ? List.<CelestialKey>of() : shown) {
            for (Lane lane : catalog.lanesOf(key)) {
                Integer from = index.get(lane.from());
                Integer to = index.get(lane.to());
                if (from == null || to == null || !lane.from().equals(key) || lanes.size() >= NavMapView.MAX_LANES) {
                    continue;
                }
                ChartLevel level = knowledge.levelOf(ship, lane, catalog);
                if (level == ChartLevel.UNCHARTED) {
                    continue;
                }
                lanes.add(new NavMapView.MapLane(from, to, level, blocked(lane, level), lane.requiredDrive()));
            }
        }

        // Only charted ancestors: an uncharted region above a charted system is not disclosed by the breadcrumb.
        // ADR-0194: with two galaxies charted every level climbs to Known Space; Known Space itself has nothing above.
        List<NavMapView.Place> breadcrumb = new ArrayList<>();
        if (aboveGalaxies && !knownSpace) {
            breadcrumb.add(place(KNOWN_SPACE, ChartLevel.CHARTED));
        }
        for (CelestialKey key : knownSpace ? List.<CelestialKey>of() : catalog.ancestorsOf(focus.key())) {
            Destination ancestor = catalog.destination(key).orElseThrow();
            if (knowledge.levelOf(ship, ancestor) != ChartLevel.UNCHARTED
                    && breadcrumb.size() < NavMapView.MAX_BREADCRUMB) {
                breadcrumb.add(place(ancestor, knowledge.levelOf(ship, ancestor)));
            }
        }

        Optional<NavMapView.MapPoint> shipAt = origin.flatMap(where -> frame.ship(where, tick));
        return new NavMapView(catalog.revision(), knowledge.revision(ship),
                place(focus, knowledge.levelOf(ship, focus).max(ChartLevel.CHARTED)), frame.kind, frame.worldScale,
                List.copyOf(breadcrumb), children, page, pages, shipAt,
                shipPlace.map(key -> place(catalog.destination(key).orElseThrow(),
                        knowledge.levelOf(ship, catalog.destination(key).orElseThrow()))),
                lanes, selection.map(key -> selection(ship, key)), confirmed(ship), contacts(ship, frame),
                markers(ship, children), warp(ship, frame, children, lanes, shipAt.isPresent()));
    }

    /**
     * One ship her own sensors hold, as the crew's picture discloses it (Issue #43): its position estimate, only where
     * that is disclosed at its tier, and its IFF, or unknown.
     *
     * @param at the estimated world position
     * @param relation what the crew believe it is
     */
    public record Sensed(WorldPoint at, NavMapView.ContactRelation relation) {
        public Sensed {
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(relation, "relation");
        }
    }

    private volatile java.util.function.Function<ShipKey, List<Sensed>> sensed = ship -> List.of();

    /**
     * Gives the map her crew's sensor picture (Issue #43). Contacts are drawn only in a space frame, nearest first, at
     * most {@link NavMapView#MAX_CONTACTS}.
     *
     * @param source the ships each ship's crew hold, with disclosed positions only
     */
    public void useContacts(java.util.function.Function<ShipKey, List<Sensed>> source) {
        this.sensed = Objects.requireNonNull(source, "source");
    }

    /**
     * Where someone fell out of her warp bubble (Issue #43): the lane, how far along it, and who.
     *
     * @param lane the lane's key
     * @param from the system the warp left, which may be either end of the lane
     * @param permille how far from {@code from}
     * @param name who fell
     */
    public record Overboard(CelestialKey lane, CelestialKey from, int permille, String name) {
        public Overboard {
            Objects.requireNonNull(lane, "lane");
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(name, "name");
        }
    }

    private volatile java.util.function.Function<ShipKey, List<Overboard>> overboard = ship -> List.of();

    /**
     * Gives the map where each ship's people fell out of her warp bubble (Issue #43).
     *
     * @param source each ship's overboard records, newest last
     */
    public void useOverboard(java.util.function.Function<ShipKey, List<Overboard>> source) {
        this.overboard = Objects.requireNonNull(source, "source");
    }

    /** Each overboard point on a lane whose two systems are both on this page, at its fraction between them. */
    private List<NavMapView.MapMarker> markers(ShipKey ship, List<NavMapView.MapNode> children) {
        List<Overboard> fallen = overboard.apply(ship);
        if (fallen.isEmpty()) {
            return List.of();
        }
        NavigationCatalog catalog = navigation.catalog();
        List<NavMapView.MapMarker> markers = new java.util.ArrayList<>();
        for (int i = fallen.size() - 1; i >= 0 && markers.size() < NavMapView.MAX_MARKERS; i--) {
            Overboard one = fallen.get(i);
            catalog.lane(one.lane()).ifPresent(lane -> {
                Optional<NavMapView.MapPoint> from = pointOf(children, lane.from());
                Optional<NavMapView.MapPoint> to = pointOf(children, lane.to());
                if (from.isPresent() && to.isPresent()) {
                    // Her run is measured from the system she left, which is the lane's far end on a warp flown
                    // against the catalog's direction (Issue #43 review: the marker was mirrored).
                    double run = Math.max(0, Math.min(1000, one.permille())) / 1000.0;
                    double f = one.from().equals(lane.to()) ? 1.0 - run : run;
                    String label = one.name().length() > NavMapView.MAX_MARKER_LABEL
                            ? one.name().substring(0, NavMapView.MAX_MARKER_LABEL) : one.name();
                    markers.add(new NavMapView.MapMarker(new NavMapView.MapPoint(
                            from.get().x() + (to.get().x() - from.get().x()) * f,
                            from.get().z() + (to.get().z() - from.get().z()) * f), label));
                }
            });
        }
        return markers;
    }

    /** How far along its lane, from the end it is at, a warp trace is drawn among the stars. */
    public static final double ON_LANE = 0.04;

    /**
     * One thing a ship's own warp scanner reads, as her crew were already shown it (ADR-0186): never whose it is,
     * never her route or orders.
     *
     * @param kind a field, or which end of a warp
     * @param at where, from the rounded bearing and range her crew were shown
     * @param lane the lane, where the scanner's class reads it
     * @param towards the end of that lane the warp goes to, with the lane
     * @param ageTicks how long ago it was read
     * @param sensor the class of the scanner that read it
     * @param drive which drive, where the class reads it
     */
    public record WarpTrace(NavMapView.WarpTraceKind kind, WorldPoint at, Optional<CelestialKey> lane,
            Optional<CelestialKey> towards, int ageTicks, dev.voidcraft.model.component.ComponentGrade sensor,
            Optional<dev.voidcraft.model.warp.Warp.Kind> drive) {
        public WarpTrace {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(lane, "lane");
            Objects.requireNonNull(towards, "towards");
            Objects.requireNonNull(sensor, "sensor");
            Objects.requireNonNull(drive, "drive");
            if (lane.isPresent() != towards.isPresent()) {
                throw new IllegalArgumentException("a lane is read with the end it goes to");
            }
        }
    }

    private volatile java.util.function.Function<ShipKey, List<WarpTrace>> traces = ship -> List.of();

    /**
     * Gives the map the warp layer: what each ship's own warp scanner reads (ADR-0186, the master plan's section
     * 8). In her own system each trace is drawn where it was read; among the stars, on its lane near the end it is
     * at, when both ends are on the page; at most {@link NavMapView#MAX_WARP}, youngest first.
     *
     * @param source each ship's traces, as her crew may already be shown them
     */
    public void useWarpTraces(java.util.function.Function<ShipKey, List<WarpTrace>> source) {
        this.traces = Objects.requireNonNull(source, "source");
    }

    private List<NavMapView.MapWarpTrace> warp(ShipKey ship, Frame frame, List<NavMapView.MapNode> children,
            List<NavMapView.MapLane> lanes, boolean sheIsHere) {
        List<WarpTrace> read = traces.apply(ship);
        if (read.isEmpty()) {
            return List.of();
        }
        List<WarpTrace> youngest = read.stream()
                .sorted(java.util.Comparator.comparingInt(WarpTrace::ageTicks)).toList();
        List<NavMapView.MapWarpTrace> out = new ArrayList<>();
        NavigationCatalog catalog = navigation.catalog();
        for (WarpTrace trace : youngest) {
            if (out.size() == NavMapView.MAX_WARP) {
                break;
            }
            int age = Math.max(0, Math.min(NavMapView.MAX_TRACE_AGE_TICKS, trace.ageTicks()));
            if (frame.kind == NavMapView.Frame.SPACE && frame.centre.isPresent() && sheIsHere) {
                WorldPoint centre = frame.centre.get();
                out.add(new NavMapView.MapWarpTrace(new NavMapView.MapPoint(trace.at().x() - centre.x(),
                        trace.at().z() - centre.z()), trace.kind(), age, trace.sensor(), trace.drive(), -1));
            } else if (frame.kind == NavMapView.Frame.CELESTIAL && trace.lane().isPresent()) {
                Optional<Lane> lane = catalog.lane(trace.lane().get());
                if (lane.isEmpty()) {
                    continue;
                }
                CelestialKey towards = trace.towards().orElseThrow();
                CelestialKey other = lane.get().from().equals(towards) ? lane.get().to() : lane.get().from();
                // A wake where she arrived lies at the end she went to; a field or a wake she left, at the other.
                CelestialKey here = trace.kind() == NavMapView.WarpTraceKind.ARRIVED ? towards : other;
                CelestialKey there = here.equals(towards) ? other : towards;
                Optional<NavMapView.MapPoint> a = pointOf(children, here);
                Optional<NavMapView.MapPoint> b = pointOf(children, there);
                if (a.isEmpty() || b.isEmpty()) {
                    continue;
                }
                out.add(new NavMapView.MapWarpTrace(new NavMapView.MapPoint(
                        a.get().x() + (b.get().x() - a.get().x()) * ON_LANE,
                        a.get().z() + (b.get().z() - a.get().z()) * ON_LANE), trace.kind(), age, trace.sensor(),
                        trace.drive(), laneIndex(children, lanes, here, there)));
            }
        }
        return out;
    }

    private static int laneIndex(List<NavMapView.MapNode> children, List<NavMapView.MapLane> lanes,
            CelestialKey one, CelestialKey other) {
        for (int i = 0; i < lanes.size(); i++) {
            CelestialKey from = children.get(lanes.get(i).from()).place().key();
            CelestialKey to = children.get(lanes.get(i).to()).place().key();
            if ((from.equals(one) && to.equals(other)) || (from.equals(other) && to.equals(one))) {
                return i;
            }
        }
        return -1;
    }

    private static Optional<NavMapView.MapPoint> pointOf(List<NavMapView.MapNode> children, CelestialKey key) {
        return children.stream().filter(node -> node.place().key().equals(key)).map(NavMapView.MapNode::at)
                .findFirst();
    }

    private List<NavMapView.MapContact> contacts(ShipKey ship, Frame frame) {
        if (frame.kind != NavMapView.Frame.SPACE || frame.centre.isEmpty()) {
            return List.of();
        }
        WorldPoint centre = frame.centre.get();
        return sensed.apply(ship).stream()
                .sorted(java.util.Comparator.comparingDouble(contact -> Math.hypot(contact.at().x() - centre.x(),
                        contact.at().z() - centre.z())))
                .limit(NavMapView.MAX_CONTACTS)
                .map(contact -> new NavMapView.MapContact(new NavMapView.MapPoint(contact.at().x() - centre.x(),
                        contact.at().z() - centre.z()), contact.relation()))
                .toList();
    }

    /**
     * ADR-0194: the level above the galaxies. No chart names it; it is a galaxy-tier place at the celestial origin, so
     * each galaxy on it is placed at its own centre.
     */
    private static final Destination KNOWN_SPACE = new Destination(NavMapRequest.KNOWN_SPACE, DestinationTier.GALAXY,
            Optional.empty(), "Known Space", Optional.empty(), Optional.of(new CelestialPoint(0, 0, 0)),
            Optional.empty(), 0, 0, 0, Optional.empty(), dev.voidcraft.model.navigation.NavDetails.NONE,
            ChartLevel.CHARTED);

    /**
     * Every charted lane whose ends are in two galaxies on the page, once for each pair of galaxies, at most
     * {@link NavMapView#MAX_LANES}. One look at the catalog's lanes, which the catalog bounds.
     */
    private static List<NavMapView.MapLane> betweenGalaxies(NavigationCatalog catalog, NavigationKnowledge knowledge,
            ShipKey ship, Map<CelestialKey, Integer> index) {
        List<NavMapView.MapLane> lanes = new ArrayList<>();
        java.util.Set<Long> pairs = new java.util.HashSet<>();
        for (Lane lane : catalog.lanes()) {
            if (lanes.size() >= NavMapView.MAX_LANES) {
                break;
            }
            Integer from = index.get(rootOf(catalog, lane.from()));
            Integer to = index.get(rootOf(catalog, lane.to()));
            if (from == null || to == null || from.equals(to)) {
                continue;
            }
            ChartLevel level = knowledge.levelOf(ship, lane, catalog);
            if (level == ChartLevel.UNCHARTED || !pairs.add((long) Math.min(from, to) << 32 | Math.max(from, to))) {
                continue;
            }
            lanes.add(new NavMapView.MapLane(from, to, level, blocked(lane, level), lane.requiredDrive()));
        }
        return lanes;
    }

    private static CelestialKey rootOf(NavigationCatalog catalog, CelestialKey key) {
        return catalog.ancestorsOf(key).stream().findFirst().orElse(key);
    }

    private static boolean blocked(Lane lane, ChartLevel level) {
        return lane.details().disclosedFeatures(level).stream().anyMatch(feature ->
                feature.state() == KnowledgeState.KNOWN && feature.blocking()
                        && feature.category() == dev.voidcraft.model.navigation.FeatureCategory.OBSTACLE);
    }

    private Destination focusOf(NavigationCatalog catalog, NavigationKnowledge knowledge, ShipKey ship,
            Optional<CelestialKey> asked, Optional<CelestialKey> shipPlace) {
        Optional<CelestialKey> key = asked.filter(k -> charted(catalog, knowledge, ship, k));
        if (key.isEmpty()) {
            // Where she is: her system, so the bodies around her are the first thing on the map.
            key = shipPlace.flatMap(catalog::systemOf).filter(k -> charted(catalog, knowledge, ship, k))
                    .or(() -> catalog.roots().stream()
                            .filter(root -> charted(catalog, knowledge, ship, root)).findFirst());
        }
        return key.flatMap(catalog::destination).orElseGet(() -> new Destination(
                new CelestialKey("voidcraft", "uncharted"), DestinationTier.GALAXY, Optional.empty(), "No charts",
                Optional.empty(), Optional.of(new CelestialPoint(0, 0, 0)), Optional.empty(), 0, 0, 0,
                Optional.empty(), dev.voidcraft.model.navigation.NavDetails.NONE, ChartLevel.CHARTED));
    }

    private NavMapView.Selection selection(ShipKey ship, CelestialKey key) {
        NavigationCatalog catalog = navigation.catalog();
        Destination destination = catalog.destination(key).orElseThrow();
        ChartLevel level = navigation.knowledge().levelOf(ship, destination);
        List<DisclosedFeature> features = destination.details().disclosedFeatures(level);
        boolean surveyed = level == ChartLevel.SURVEYED;
        Optional<dev.voidcraft.model.navigation.SecurityLevel> security = surveyed
                ? destination.details().security() : Optional.empty();
        Optional<String> faction = surveyed ? destination.details().faction() : Optional.empty();
        List<NavMapView.RouteOption> options = new ArrayList<>();
        if (destination.tier().routable()) {
            List<RoutePlanner.Result> results = navigation.compare(ship, key);
            for (int i = 0; i < results.size(); i++) {
                options.add(option(RoutePreference.values()[i], results.get(i)));
            }
        }
        return new NavMapView.Selection(place(destination, level),
                features.subList(0, Math.min(features.size(), NavMapView.MAX_FEATURES)),
                security.isPresent() ? KnowledgeState.KNOWN : KnowledgeState.UNKNOWN, security,
                faction.isPresent() ? KnowledgeState.KNOWN : KnowledgeState.UNKNOWN, faction,
                destination.tier().routable(), options);
    }

    private NavMapView.RouteOption option(RoutePreference preference, RoutePlanner.Result result) {
        if (result.plan().isEmpty()) {
            return new NavMapView.RouteOption(preference, result.fault(), List.of(), 0L, OptionalDouble.empty(),
                    false, 0L);
        }
        RoutePlan plan = result.plan().get();
        return new NavMapView.RouteOption(preference, Optional.empty(), legs(plan), plan.estimatedSeconds(),
                energy(plan), plan.warpRequired(), plan.digest());
    }

    private Optional<NavMapView.Confirmed> confirmed(ShipKey ship) {
        return navigation.plans().of(ship).map(this::confirmedView);
    }

    private NavMapView.Confirmed confirmedView(RoutePlanBook.Confirmed confirmed) {
        RoutePlan plan = confirmed.plan();
        return new NavMapView.Confirmed(placeOrKey(plan.ship(), plan.destination()), plan.preference(),
                confirmed.status(), confirmed.reason(), legs(plan), plan.estimatedSeconds(), plan.digest());
    }

    private List<NavMapView.Leg> legs(RoutePlan plan) {
        List<NavMapView.Leg> legs = new ArrayList<>(plan.legs().size());
        for (RouteLeg leg : plan.legs()) {
            legs.add(new NavMapView.Leg(placeOrKey(plan.ship(), leg.to()), leg.mode(), leg.frame(),
                    leg.distanceMetres(), leg.estimatedSeconds(), leg.warpRequired(), leg.knownFeatures(),
                    leg.suspectedFeatures()));
        }
        return legs;
    }

    /** A plan's place as the catalog has it now; one a stale plan names that is gone is shown by its key. */
    private NavMapView.Place placeOrKey(ShipKey ship, CelestialKey key) {
        return navigation.catalog().destination(key)
                .map(destination -> place(destination,
                        navigation.knowledge().levelOf(ship, destination).max(ChartLevel.CHARTED)))
                .orElseGet(() -> new NavMapView.Place(key, DestinationTier.BODY,
                        clip(key.path()), ChartLevel.CHARTED));
    }

    private static String clip(String text) {
        return text.length() > Destination.MAX_NAME_CHARS ? text.substring(0, Destination.MAX_NAME_CHARS) : text;
    }

    private static OptionalDouble energy(RoutePlan plan) {
        double total = 0;
        boolean any = false;
        for (RouteLeg leg : plan.legs()) {
            if (leg.estimatedEnergyJoules().isPresent()) {
                total += leg.estimatedEnergyJoules().getAsDouble();
                any = true;
            }
        }
        return any ? OptionalDouble.of(total) : OptionalDouble.empty();
    }

    private Optional<dev.voidcraft.model.celestial.BodyLook> lookOf(Destination destination) {
        if (destination.tier() != DestinationTier.SYSTEM && destination.tier() != DestinationTier.BODY) {
            return Optional.empty();
        }
        try {
            return looks.apply(destination.celestialBody());
        } catch (RuntimeException unavailable) {
            return Optional.empty();
        }
    }

    private static boolean charted(NavigationCatalog catalog, NavigationKnowledge knowledge, ShipKey ship,
            CelestialKey key) {
        return catalog.destination(key).map(destination -> knowledge.levelOf(ship, destination))
                .filter(level -> level != ChartLevel.UNCHARTED).isPresent();
    }

    private static NavMapView.Place place(Destination destination, ChartLevel level) {
        return new NavMapView.Place(destination.key(), destination.tier(), destination.name(), level);
    }

    private static Optional<dev.voidcraft.model.navigation.SecurityLevel> securityOf(Destination destination,
            ChartLevel level) {
        return level == ChartLevel.SURVEYED ? destination.details().security() : Optional.empty();
    }

    private static int count(List<DisclosedFeature> features, KnowledgeState state) {
        return (int) features.stream().filter(feature -> feature.state() == state).count();
    }

    private static Destination bodyOf(NavigationCatalog catalog, Destination orbit) {
        return catalog.destination(orbit.parent().orElseThrow()).orElseThrow();
    }

    private Frame frameOf(NavigationCatalog catalog, Destination focus, long tick) {
        return switch (focus.tier()) {
            case GALAXY, REGION -> new Frame(NavMapView.Frame.CELESTIAL, 0L, focus, catalog, tick);
            case SYSTEM, BODY -> new Frame(NavMapView.Frame.SPACE, navigation.space()
                    .system(catalog.systemOf(focus.key()).orElseThrow()).map(SystemDescriptor::metresPerWorldMetre)
                    .orElse(0L), focus, catalog, tick);
            case ORBIT, SURFACE_TARGET -> new Frame(NavMapView.Frame.SURFACE_CHART, 0L, focus, catalog, tick);
        };
    }

    /** Where a focus's children are, in its frame. */
    private final class Frame {
        private final NavMapView.Frame kind;
        private final long worldScale;
        private final Destination focus;
        private final NavigationCatalog catalog;
        private final Optional<WorldPoint> centre;

        Frame(NavMapView.Frame kind, long worldScale, Destination focus, NavigationCatalog catalog, long tick) {
            this.kind = kind;
            this.worldScale = worldScale;
            this.focus = focus;
            this.catalog = catalog;
            this.centre = kind == NavMapView.Frame.SPACE
                    ? navigation.space().worldPositionOf(focus.celestialBody(), tick) : Optional.empty();
        }

        NavMapView.MapPoint locate(Destination child, long tick) {
            return switch (kind) {
                case CELESTIAL -> celestial(child).map(point -> new NavMapView.MapPoint(
                        (double) point.x() - (double) focusPoint().x(), (double) point.z() - (double) focusPoint().z()))
                        .orElse(new NavMapView.MapPoint(0, 0));
                case SPACE -> child.tier() == DestinationTier.BODY && centre.isPresent()
                        ? navigation.space().worldPositionOf(child.key(), tick)
                                .map(at -> new NavMapView.MapPoint(at.x() - centre.get().x(),
                                        at.z() - centre.get().z()))
                                .orElse(new NavMapView.MapPoint(0, 0))
                        : new NavMapView.MapPoint(0, 0);
                case SURFACE_CHART -> child.site().map(site -> new NavMapView.MapPoint(site.u(), site.v()))
                        .orElse(new NavMapView.MapPoint(0, 0));
            };
        }

        Optional<NavMapView.MapPoint> ship(RouteOrigin origin, long tick) {
            if (kind != NavMapView.Frame.SPACE || centre.isEmpty() || !(origin instanceof RouteOrigin.InSpace in)
                    || !in.system().equals(catalog.systemOf(focus.key()).orElse(null))) {
                return Optional.empty();
            }
            return Optional.of(new NavMapView.MapPoint(in.position().x() - centre.get().x(),
                    in.position().z() - centre.get().z()));
        }

        private CelestialPoint focusPoint() {
            return celestial(focus).orElse(new CelestialPoint(0, 0, 0));
        }

        private Optional<CelestialPoint> celestial(Destination destination) {
            if (destination.centre().isPresent()) {
                return destination.centre();
            }
            if (destination.tier() == DestinationTier.SYSTEM) {
                return navigation.space().system(destination.key()).map(SystemDescriptor::origin);
            }
            return Optional.empty();
        }
    }
}
