package dev.voidcraft.contract.navigation;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.DestinationTier;
import dev.voidcraft.model.navigation.DisclosedFeature;
import dev.voidcraft.model.navigation.DistanceFrame;
import dev.voidcraft.model.navigation.KnowledgeState;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.PlanStatus;
import dev.voidcraft.model.navigation.RouteFault;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.navigation.SecurityLevel;
import dev.voidcraft.model.navigation.StaleReason;
import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * One seat's Helm map (ADR-0169 D7): one level of the hierarchy as the ship's charts know it, and nothing else.
 *
 * <p><b>A projection, never truth.</b> Every place in it is one the ship has charted; positions are in the named
 * {@link Frame}; every hazard, obstacle, anomaly, security level and faction is what the charts disclose, so an
 * unsurveyed place carries {@link KnowledgeState#UNKNOWN} and no value, and a suspected feature carries no label.
 * Route options are the server's own plans, and a confirmation names one by digest; the client draws, it never
 * routes.
 *
 * <p><b>One level at a time.</b> Children are one page of one focus: the map loads lazily as it is browsed, and no
 * level costs more than {@link #MAX_CHILDREN} entries, however large the catalog.
 *
 * @param catalogRevision the catalog revision every route here was planned under
 * @param chartsRevision the ship's charts revision this was projected from
 * @param focus the level shown
 * @param frame the frame of every position here
 * @param worldScale for {@link Frame#SPACE}, the system's {@code metres_per_world_metre}; zero otherwise
 * @param breadcrumb the focus's ancestors, root first
 * @param children this page of the focus's charted children
 * @param page which page this is
 * @param pages how many pages there are
 * @param shipAt where the ship is in this frame, when she is in it
 * @param shipPlace the destination the ship is at or in, when there is one
 * @param lanes the charted lanes among this page's systems
 * @param selection the selected destination, when it is charted
 * @param confirmed the ship's confirmed route, when she has one
 * @param contacts the ships her own sensors hold in this frame, where their positions are disclosed (Issue #43)
 * @param markers places her crew must find again in this frame: someone who fell out of her warp bubble (Issue #43)
 * @param warp the warp layer: fields and wakes her own warp scanner reads, in this frame (ADR-0186, the master
 *     plan's section 8)
 */
public record NavMapView(
        long catalogRevision,
        long chartsRevision,
        Place focus,
        Frame frame,
        long worldScale,
        List<Place> breadcrumb,
        List<MapNode> children,
        int page,
        int pages,
        Optional<MapPoint> shipAt,
        Optional<Place> shipPlace,
        List<MapLane> lanes,
        Optional<Selection> selection,
        Optional<Confirmed> confirmed,
        List<MapContact> contacts,
        List<MapMarker> markers,
        List<MapWarpTrace> warp) {

    /** The most contacts one view draws. */
    public static final int MAX_CONTACTS = 32;
    /** The most markers one view draws. */
    public static final int MAX_MARKERS = 8;
    /** The longest marker label. */
    public static final int MAX_MARKER_LABEL = 24;
    /** The most warp traces one view draws. */
    public static final int MAX_WARP = 32;
    /** The oldest a trace is told: the oldest wake a warp scanner keeps (ADR-0186). */
    public static final int MAX_TRACE_AGE_TICKS = 30 * 60 * 20;

    /** A view with no contacts: a frame her sensors are not drawn in. */
    public NavMapView(long catalogRevision, long chartsRevision, Place focus, Frame frame, long worldScale,
            List<Place> breadcrumb, List<MapNode> children, int page, int pages, Optional<MapPoint> shipAt,
            Optional<Place> shipPlace, List<MapLane> lanes, Optional<Selection> selection,
            Optional<Confirmed> confirmed) {
        this(catalogRevision, chartsRevision, focus, frame, worldScale, breadcrumb, children, page, pages, shipAt,
                shipPlace, lanes, selection, confirmed, List.of(), List.of());
    }

    /** A view with no warp layer: a ship with no warp scanner, or nothing read. */
    public NavMapView(long catalogRevision, long chartsRevision, Place focus, Frame frame, long worldScale,
            List<Place> breadcrumb, List<MapNode> children, int page, int pages, Optional<MapPoint> shipAt,
            Optional<Place> shipPlace, List<MapLane> lanes, Optional<Selection> selection,
            Optional<Confirmed> confirmed, List<MapContact> contacts, List<MapMarker> markers) {
        this(catalogRevision, chartsRevision, focus, frame, worldScale, breadcrumb, children, page, pages, shipAt,
                shipPlace, lanes, selection, confirmed, contacts, markers, List.of());
    }

    /** What a warp trace is. <b>Append-only.</b> */
    public enum WarpTraceKind { FIELD, DEPARTED, ARRIVED }

    /**
     * One thing her own warp scanner reads (ADR-0186, the master plan's section 8): a field forming, or a wake one
     * end of a warp left. Nothing names whose it is; its place is the rounded bearing and range her crew were
     * already shown, or, among the stars, a point on its lane near the end it is at.
     *
     * @param at where, in the view's frame
     * @param kind a field, or which end of a warp
     * @param ageTicks how long ago it was read, 0 for a field read now
     * @param sensor the class of the warp scanner that read it
     * @param drive which drive made it, where the class reads that
     * @param lane the index in {@link #lanes()} of the lane it lies on, or -1
     */
    public record MapWarpTrace(MapPoint at, WarpTraceKind kind, int ageTicks, ComponentGrade sensor,
            Optional<Warp.Kind> drive, int lane) {
        public MapWarpTrace {
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(sensor, "sensor");
            Objects.requireNonNull(drive, "drive");
            if (ageTicks < 0 || ageTicks > MAX_TRACE_AGE_TICKS || lane < -1 || lane >= MAX_LANES) {
                throw new IllegalArgumentException("a trace's age is 0 to " + MAX_TRACE_AGE_TICKS
                        + " ticks and its lane -1 or a lane's index");
            }
        }
    }

    /**
     * A place her crew must find again (Issue #43): where someone fell out of her warp bubble, in the view's frame.
     *
     * @param at where, in the frame
     * @param label who, at most {@link #MAX_MARKER_LABEL} characters
     */
    public record MapMarker(MapPoint at, String label) {
        public MapMarker {
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(label, "label");
            if (label.length() > MAX_MARKER_LABEL) {
                throw new IllegalArgumentException("a marker's label is at most " + MAX_MARKER_LABEL + " characters");
            }
        }
    }

    /** What her crew believe a contact to be, where its IFF is disclosed. <b>Append-only.</b> */
    public enum ContactRelation { UNKNOWN, FRIENDLY, NEUTRAL, HOSTILE }

    /**
     * One ship her own sensors hold (Issue #43): its disclosed position estimate in the view's frame, and its IFF
     * where that is disclosed. Nothing names it: the map shows that a ship is there and what the crew believe it is.
     *
     * @param at its estimated position in the frame
     * @param relation its IFF, or {@link ContactRelation#UNKNOWN}
     */
    public record MapContact(MapPoint at, ContactRelation relation) {
        public MapContact {
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(relation, "relation");
        }
    }

    /** The most children one page holds. */
    public static final int MAX_CHILDREN = 40;
    /** The most ancestors. */
    public static final int MAX_BREADCRUMB = 12;
    /** The most lanes one page draws. */
    public static final int MAX_LANES = 64;
    /** The most features a selection lists. */
    public static final int MAX_FEATURES = 16;
    /** The most legs a route lists. */
    public static final int MAX_LEGS = 24;

    /** What the positions of a view are measured in. <b>Append-only.</b> */
    public enum Frame {
        /** Celestial registry metres from the focus's centre; the map shows light-years. */
        CELESTIAL,
        /** {@code voidcraft:space} world metres from the focus body or system root at the projected tick. */
        SPACE,
        /** Surface chart metres (u, v) on each face of the focus's body. */
        SURFACE_CHART
    }

    /**
     * A place, by key, tier and name, at the level the ship knows it.
     *
     * @param key its key
     * @param tier its tier
     * @param name its name
     * @param level what the ship knows of it; never uncharted
     */
    public record Place(CelestialKey key, DestinationTier tier, String name, ChartLevel level) {
        public Place {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(tier, "tier");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(level, "level");
            if (level == ChartLevel.UNCHARTED) {
                throw new IllegalArgumentException("an uncharted place is never in a view");
            }
        }
    }

    /**
     * A point in the view's frame, top-down: x and z.
     *
     * @param x the x coordinate, in the frame's metres
     * @param z the z coordinate
     */
    public record MapPoint(double x, double z) {
        public MapPoint {
            if (!Double.isFinite(x) || !Double.isFinite(z)) {
                throw new IllegalArgumentException("a map point is finite");
            }
        }
    }

    /**
     * One child on the map.
     *
     * @param place what it is
     * @param at where, in the view's frame
     * @param ringMetres an orbit's radius from its body's centre, in world metres; zero otherwise
     * @param face a surface target's face
     * @param browsable whether it has charted children to look at
     * @param knownFeatures how many features of it are known
     * @param suspectedFeatures how many are suspected
     * @param security its security, when surveyed and charted
     * @param category a body's or star's surface category (ADR-0168), for how the map draws it; presentation only,
     *     the same the sky already sends
     * @param tintRgb its atmosphere's or corona's colour, zero when it has none
     */
    public record MapNode(Place place, MapPoint at, double ringMetres, Optional<CubeFace> face, boolean browsable,
            int knownFeatures, int suspectedFeatures, Optional<SecurityLevel> security,
            Optional<dev.voidcraft.model.celestial.SurfaceCategory> category, int tintRgb) {
        public MapNode {
            Objects.requireNonNull(place, "place");
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(face, "face");
            Objects.requireNonNull(security, "security");
            Objects.requireNonNull(category, "category");
            if (!Double.isFinite(ringMetres) || ringMetres < 0 || knownFeatures < 0 || suspectedFeatures < 0) {
                throw new IllegalArgumentException("bad map node figures");
            }
            if (tintRgb < 0 || tintRgb > 0xFFFFFF) {
                throw new IllegalArgumentException("tint is a 24-bit colour");
            }
        }

        /** A node with no look: drawn by its tier alone. */
        public MapNode(Place place, MapPoint at, double ringMetres, Optional<CubeFace> face, boolean browsable,
                int knownFeatures, int suspectedFeatures, Optional<SecurityLevel> security) {
            this(place, at, ringMetres, face, browsable, knownFeatures, suspectedFeatures, security,
                    Optional.empty(), 0);
        }
    }

    /**
     * A charted lane between two of this page's children.
     *
     * @param from the index of one end in {@link #children}
     * @param to the index of the other
     * @param level what the ship knows of the lane
     * @param blocked whether a known obstacle blocks it
     * @param requiredDrive the only drive that flies it (ADR-0194), never Warp; empty for a lane any drive flies
     */
    public record MapLane(int from, int to, ChartLevel level, boolean blocked, Optional<Warp.Kind> requiredDrive) {
        public MapLane {
            Objects.requireNonNull(level, "level");
            Objects.requireNonNull(requiredDrive, "requiredDrive");
            if (from < 0 || to < 0 || from == to || level == ChartLevel.UNCHARTED
                    || requiredDrive.filter(kind -> kind == Warp.Kind.NORMAL).isPresent()) {
                throw new IllegalArgumentException("bad map lane");
            }
        }

        /** A lane any drive flies. */
        public MapLane(int from, int to, ChartLevel level, boolean blocked) {
            this(from, to, level, blocked, Optional.empty());
        }
    }

    /**
     * What the Helm is told about the selected destination.
     *
     * @param place what it is
     * @param features what the charts disclose of it, at most {@link #MAX_FEATURES}
     * @param securityState whether its security is known
     * @param security its security, present exactly when known
     * @param factionState whether the power that holds it is known
     * @param faction that power, present exactly when known
     * @param routable whether a route may end there
     * @param options one route option a preference, when routable
     */
    public record Selection(Place place, List<DisclosedFeature> features, KnowledgeState securityState,
            Optional<SecurityLevel> security, KnowledgeState factionState, Optional<String> faction,
            boolean routable, List<RouteOption> options) {
        public Selection {
            Objects.requireNonNull(place, "place");
            features = List.copyOf(Objects.requireNonNull(features, "features"));
            Objects.requireNonNull(securityState, "securityState");
            Objects.requireNonNull(security, "security");
            Objects.requireNonNull(factionState, "factionState");
            Objects.requireNonNull(faction, "faction");
            options = List.copyOf(Objects.requireNonNull(options, "options"));
            if ((securityState == KnowledgeState.KNOWN) != security.isPresent()
                    || (factionState == KnowledgeState.KNOWN) != faction.isPresent()) {
                throw new IllegalArgumentException("a field carries a value exactly when it is known");
            }
            if (securityState == KnowledgeState.UNCERTAIN || factionState == KnowledgeState.UNCERTAIN) {
                throw new IllegalArgumentException("security and faction are known or unknown");
            }
            if (features.size() > MAX_FEATURES || options.size() > RoutePreference.values().length) {
                throw new IllegalArgumentException("too many features or options");
            }
        }
    }

    /**
     * One route the server would fly, or why there is none.
     *
     * @param preference what it was chosen for
     * @param fault why there is no route
     * @param legs its legs
     * @param seconds its estimated time
     * @param energyJoules its estimated energy beyond ordinary flight, when estimated
     * @param warpRequired whether it needs warp
     * @param digest its {@code RoutePlan.digestOf}, which a confirmation names
     */
    public record RouteOption(RoutePreference preference, Optional<RouteFault> fault, List<Leg> legs, long seconds,
            OptionalDouble energyJoules, boolean warpRequired, long digest) {
        public RouteOption {
            Objects.requireNonNull(preference, "preference");
            Objects.requireNonNull(fault, "fault");
            legs = List.copyOf(Objects.requireNonNull(legs, "legs"));
            Objects.requireNonNull(energyJoules, "energyJoules");
            if (fault.isPresent() != legs.isEmpty() || legs.size() > MAX_LEGS || seconds < 0) {
                throw new IllegalArgumentException("an option has legs exactly when it has no fault");
            }
        }
    }

    /**
     * One leg as the Helm reads it.
     *
     * @param to where it ends
     * @param mode how it is flown
     * @param frame its distance's frame
     * @param distanceMetres its distance
     * @param seconds its estimated time
     * @param warpRequired whether it needs warp
     * @param knownFeatures how many known features lie at its end
     * @param suspectedFeatures how many suspected ones
     */
    public record Leg(Place to, LegMode mode, DistanceFrame frame, double distanceMetres, long seconds,
            boolean warpRequired, int knownFeatures, int suspectedFeatures) {
        public Leg {
            Objects.requireNonNull(to, "to");
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(frame, "frame");
            if (!Double.isFinite(distanceMetres) || distanceMetres < 0 || seconds < 0 || knownFeatures < 0
                    || suspectedFeatures < 0) {
                throw new IllegalArgumentException("bad leg figures");
            }
        }
    }

    /**
     * The ship's confirmed route.
     *
     * @param destination where it ends
     * @param preference what it was chosen for
     * @param status whether it may still be flown
     * @param reason why not
     * @param legs its legs
     * @param seconds its estimated time when it was planned
     * @param digest its digest
     */
    public record Confirmed(Place destination, RoutePreference preference, PlanStatus status, StaleReason reason,
            List<Leg> legs, long seconds, long digest) {
        public Confirmed {
            Objects.requireNonNull(destination, "destination");
            Objects.requireNonNull(preference, "preference");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(reason, "reason");
            legs = List.copyOf(Objects.requireNonNull(legs, "legs"));
            if (legs.size() > MAX_LEGS || seconds < 0) {
                throw new IllegalArgumentException("bad confirmed route");
            }
        }
    }

    public NavMapView {
        Objects.requireNonNull(focus, "focus");
        Objects.requireNonNull(frame, "frame");
        breadcrumb = List.copyOf(Objects.requireNonNull(breadcrumb, "breadcrumb"));
        children = List.copyOf(Objects.requireNonNull(children, "children"));
        Objects.requireNonNull(shipAt, "shipAt");
        Objects.requireNonNull(shipPlace, "shipPlace");
        lanes = List.copyOf(Objects.requireNonNull(lanes, "lanes"));
        Objects.requireNonNull(selection, "selection");
        Objects.requireNonNull(confirmed, "confirmed");
        contacts = List.copyOf(Objects.requireNonNull(contacts, "contacts"));
        markers = List.copyOf(Objects.requireNonNull(markers, "markers"));
        warp = List.copyOf(Objects.requireNonNull(warp, "warp"));
        if (breadcrumb.size() > MAX_BREADCRUMB || children.size() > MAX_CHILDREN || lanes.size() > MAX_LANES
                || contacts.size() > MAX_CONTACTS || markers.size() > MAX_MARKERS || warp.size() > MAX_WARP) {
            throw new IllegalArgumentException("a view is bounded");
        }
        if (page < 0 || pages < 1 || page >= pages || worldScale < 0) {
            throw new IllegalArgumentException("bad page " + page + " of " + pages);
        }
        for (MapLane lane : lanes) {
            if (lane.from() >= children.size() || lane.to() >= children.size()) {
                throw new IllegalArgumentException("a lane joins two of this page's children");
            }
        }
        for (MapWarpTrace trace : warp) {
            if (trace.lane() >= lanes.size()) {
                throw new IllegalArgumentException("a trace lies on one of this view's lanes");
            }
        }
    }

    /**
     * This view with each route option cut to its last leg and the confirmed route to none: what is sent when the
     * whole view would not fit the per-seat byte budget. The options keep their figures and digests, so a route
     * can still be compared and confirmed. Its contacts, markers and warp layer are kept.
     *
     * @return the trimmed view
     */
    public NavMapView withoutLegs() {
        Optional<Selection> trimmed = selection.map(s -> new Selection(s.place(), s.features(), s.securityState(),
                s.security(), s.factionState(), s.faction(), s.routable(), s.options().stream()
                        .map(o -> new RouteOption(o.preference(), o.fault(), o.legs().isEmpty() ? List.of()
                                : List.of(o.legs().get(o.legs().size() - 1)), o.seconds(), o.energyJoules(),
                                o.warpRequired(), o.digest()))
                        .toList()));
        Optional<Confirmed> lighter = confirmed.map(c -> new Confirmed(c.destination(), c.preference(), c.status(),
                c.reason(), List.of(), c.seconds(), c.digest()));
        return new NavMapView(catalogRevision, chartsRevision, focus, frame, worldScale, breadcrumb, children, page,
                pages, shipAt, shipPlace, lanes, trimmed, lighter, contacts, markers, warp);
    }
}
