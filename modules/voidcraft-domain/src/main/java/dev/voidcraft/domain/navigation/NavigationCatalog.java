package dev.voidcraft.domain.navigation;

import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.Destination;
import dev.voidcraft.model.navigation.DestinationTier;
import dev.voidcraft.model.navigation.Lane;
import dev.voidcraft.model.navigation.NavDetails;
import dev.voidcraft.model.planet.PlanetRegion;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The Helm's destination hierarchy and lanes, validated against each other and against the celestial registry, and
 * indexed for the planner and the map (ADR-0169 D1, D2).
 *
 * <p><b>Immutable and versioned.</b> A catalog is built once from charts and a registry and never changes; a
 * registry update or a charts reload builds a new one. {@link #revision} is the number a route plan records and a
 * confirmation must match, and it changes only when the built content does ({@link #fingerprint}): a registry
 * update that touches nothing the Helm can see leaves every plan and every reviewed route standing.
 *
 * <p><b>The registry decides what exists.</b> A system or body destination names a registry key, and one whose
 * registry entry is missing, quarantined or in another system is refused here, with its subtree, and reported in
 * {@link #refusals}: charts can describe a place, never create one. A registry system or body the charts do not
 * name is still navigable once discovered: it is derived here, under the charts' default region and its orbit
 * parent's destination, uncharted. Belts, stations, waypoints and content objects are not part of the hierarchy.
 *
 * <p><b>Bounded.</b> At most {@link #MAX_DESTINATIONS} destinations and {@link #MAX_LANES} lanes, a hierarchy at
 * most {@link #MAX_DEPTH} deep; what does not fit is refused by name, never truncated silently.
 *
 * <p>Thread ownership: built and read on the server thread; immutable, so safe to read anywhere once published.
 */
public final class NavigationCatalog {

    /** The most destinations a catalog holds: the registry's 8,192 bodies, with room for orbits and sites. */
    public static final int MAX_DESTINATIONS = 16_384;

    /** The most lanes. */
    public static final int MAX_LANES = 2_048;

    /** The deepest hierarchy: galaxy, three sector levels, system, planet, moon, orbit, site, and slack. */
    public static final int MAX_DEPTH = 12;

    /** One destination or lane the catalog refused, and why. */
    public record Refusal(CelestialKey key, String reason) {
        public Refusal {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(reason, "reason");
        }
    }

    private final long revision;
    private final long fingerprint;
    private final double surveyRangeMetres;
    private final Map<CelestialKey, Destination> destinations;
    private final Map<CelestialKey, List<CelestialKey>> children;
    private final Map<CelestialKey, CelestialKey> systemOf;
    private final Map<CelestialKey, List<CelestialKey>> bodiesBySystem;
    private final Map<CelestialKey, Lane> lanes;
    private final Map<CelestialKey, List<Lane>> lanesBySystem;
    private final Map<CelestialKey, Double> systemExtents;
    private final List<CelestialKey> roots;
    private final List<Refusal> refusals;
    private final List<CelestialKey> systems;

    private NavigationCatalog(long revision, long fingerprint, double surveyRangeMetres,
            Map<CelestialKey, Destination> destinations, Map<CelestialKey, List<CelestialKey>> children,
            Map<CelestialKey, CelestialKey> systemOf, Map<CelestialKey, List<CelestialKey>> bodiesBySystem,
            Map<CelestialKey, Lane> lanes, Map<CelestialKey, List<Lane>> lanesBySystem,
            Map<CelestialKey, Double> systemExtents, List<CelestialKey> roots, List<Refusal> refusals) {
        this.revision = revision;
        this.fingerprint = fingerprint;
        this.surveyRangeMetres = surveyRangeMetres;
        this.destinations = destinations;
        this.children = children;
        this.systemOf = systemOf;
        this.bodiesBySystem = bodiesBySystem;
        this.lanes = lanes;
        this.lanesBySystem = lanesBySystem;
        this.systemExtents = systemExtents;
        this.roots = roots;
        this.refusals = refusals;
        this.systems = systemOf.entrySet().stream().filter(entry -> entry.getKey().equals(entry.getValue()))
                .map(Map.Entry::getKey).sorted(CelestialKey.TEXT_ORDER).toList();
    }

    /**
     * An empty catalog that remembers a saved revision and fingerprint, so the first build after a restart keeps the
     * revision when the content is unchanged and moves past it when it is not: a revision never goes back.
     *
     * @param revision the saved revision
     * @param fingerprint the saved fingerprint
     * @return the seed
     */
    public static NavigationCatalog seeded(long revision, long fingerprint) {
        if (revision < 0) {
            throw new IllegalArgumentException("revision must be non-negative");
        }
        return new NavigationCatalog(revision, fingerprint, NavigationCharts.DEFAULT_SURVEY_RANGE_METRES, Map.of(),
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), List.of(), List.of());
    }

    /** @return a catalog with nothing in it, at revision 0 */
    public static NavigationCatalog empty() {
        return new NavigationCatalog(0L, 0L, NavigationCharts.DEFAULT_SURVEY_RANGE_METRES, Map.of(), Map.of(),
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), List.of(), List.of());
    }

    /**
     * Builds a catalog.
     *
     * @param charts the declared charts
     * @param registry the celestial registry, read only
     * @param previous the catalog this one replaces; its revision is kept when nothing changed
     * @return the catalog
     */
    public static NavigationCatalog build(NavigationCharts charts, CelestialRegistry registry,
            NavigationCatalog previous) {
        Objects.requireNonNull(charts, "charts");
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(previous, "previous");
        List<Refusal> refusals = new ArrayList<>();
        java.util.Set<CelestialKey> refusedKeys = new java.util.HashSet<>();
        LinkedHashMap<CelestialKey, Destination> declared = new LinkedHashMap<>();
        for (Destination destination : charts.destinations()) {
            if (declared.putIfAbsent(destination.key(), destination) != null) {
                refusals.add(new Refusal(destination.key(), "declared twice; the first one stands"));
            }
        }
        derive(charts, registry, declared);

        // Parents first: a destination is admitted only once its parent is, which makes the hierarchy acyclic by
        // construction, as the registry's orbits are (ADR-0025 D5).
        LinkedHashMap<CelestialKey, Destination> admitted = new LinkedHashMap<>();
        Map<CelestialKey, Integer> depth = new HashMap<>();
        Map<CelestialKey, CelestialKey> systemOf = new HashMap<>();
        List<Destination> pending = new ArrayList<>(declared.values());
        boolean progress = true;
        while (progress && !pending.isEmpty()) {
            progress = false;
            List<Destination> waiting = new ArrayList<>();
            for (Destination destination : pending) {
                Optional<CelestialKey> parent = destination.parent();
                if (parent.isPresent() && !admitted.containsKey(parent.get())) {
                    if (declared.containsKey(parent.get()) && !refusedKeys.contains(parent.get())) {
                        waiting.add(destination);
                    } else {
                        refuse(refusals, refusedKeys, destination.key(), "its parent " + parent.get()
                                + (declared.containsKey(parent.get()) ? " was refused" : " does not exist"));
                        progress = true;
                    }
                    continue;
                }
                progress = true;
                if (admitted.size() >= MAX_DESTINATIONS) {
                    refuse(refusals, refusedKeys, destination.key(), "over the catalog's " + MAX_DESTINATIONS
                            + " destinations");
                    continue;
                }
                Optional<Destination> parentDestination = parent.map(admitted::get);
                int level = parentDestination.map(p -> depth.get(p.key()) + 1).orElse(0);
                if (level >= MAX_DEPTH) {
                    refuse(refusals, refusedKeys, destination.key(), "deeper than " + MAX_DEPTH + " levels");
                    continue;
                }
                Optional<String> fault = check(destination, parentDestination, registry, systemOf);
                if (fault.isPresent()) {
                    refuse(refusals, refusedKeys, destination.key(), fault.get());
                    continue;
                }
                Destination resolved = destination;
                if (destination.tier() == DestinationTier.ORBIT
                        || destination.tier() == DestinationTier.SURFACE_TARGET) {
                    resolved = destination.withBody(parentDestination.orElseThrow().celestialBody());
                }
                admitted.put(resolved.key(), resolved);
                depth.put(resolved.key(), level);
                if (resolved.tier() == DestinationTier.SYSTEM) {
                    systemOf.put(resolved.key(), resolved.key());
                } else if (resolved.tier().routable()) {
                    systemOf.put(resolved.key(), systemOf.get(parent.orElseThrow()));
                }
            }
            pending = waiting;
        }
        for (Destination left : pending) {
            refusals.add(new Refusal(left.key(), "its parent chain never resolved"));
        }

        Map<CelestialKey, List<CelestialKey>> children = new HashMap<>();
        Map<CelestialKey, List<CelestialKey>> bodiesBySystem = new HashMap<>();
        List<CelestialKey> roots = new ArrayList<>();
        for (Destination destination : admitted.values()) {
            if (destination.parent().isEmpty()) {
                roots.add(destination.key());
            } else {
                children.computeIfAbsent(destination.parent().get(), ignored -> new ArrayList<>())
                        .add(destination.key());
            }
            if (destination.tier() == DestinationTier.BODY) {
                bodiesBySystem.computeIfAbsent(systemOf.get(destination.key()), ignored -> new ArrayList<>())
                        .add(destination.key());
            }
        }

        LinkedHashMap<CelestialKey, Lane> lanes = new LinkedHashMap<>();
        Map<CelestialKey, List<Lane>> lanesBySystem = new HashMap<>();
        for (Lane lane : charts.lanes()) {
            Optional<String> fault = checkLane(lane, admitted, lanes);
            if (fault.isPresent()) {
                refusals.add(new Refusal(lane.key(), fault.get()));
                continue;
            }
            lanes.put(lane.key(), lane);
            lanesBySystem.computeIfAbsent(lane.from(), ignored -> new ArrayList<>()).add(lane);
            lanesBySystem.computeIfAbsent(lane.to(), ignored -> new ArrayList<>()).add(lane);
        }

        Map<CelestialKey, Double> extents = new HashMap<>();
        for (Map.Entry<CelestialKey, List<CelestialKey>> system : bodiesBySystem.entrySet()) {
            extents.put(system.getKey(), extentOf(system.getValue(), admitted, registry, system.getKey()));
        }

        long fingerprint = fingerprintOf(admitted, lanes, charts.surveyRangeMetres());
        long revision = fingerprint == previous.fingerprint && previous.revision > 0 ? previous.revision
                : previous.revision + 1;
        return new NavigationCatalog(revision, fingerprint, charts.surveyRangeMetres(),
                Collections.unmodifiableMap(admitted), freeze(children), Map.copyOf(systemOf),
                freeze(bodiesBySystem), Collections.unmodifiableMap(lanes), freezeLanes(lanesBySystem),
                Map.copyOf(extents), List.copyOf(roots), List.copyOf(refusals));
    }

    private static void refuse(List<Refusal> refusals, java.util.Set<CelestialKey> refusedKeys, CelestialKey key,
            String reason) {
        refusals.add(new Refusal(key, reason));
        refusedKeys.add(key);
    }

    /** Registry systems and bodies the charts do not name, as uncharted destinations. */
    private static void derive(NavigationCharts charts, CelestialRegistry registry,
            LinkedHashMap<CelestialKey, Destination> declared) {
        Optional<CelestialKey> region = charts.defaultRegion()
                .filter(key -> declared.containsKey(key) && declared.get(key).tier() == DestinationTier.REGION);
        if (region.isPresent()) {
            for (SystemDescriptor system : registry.systems()) {
                declared.computeIfAbsent(system.key(), key -> new Destination(key, DestinationTier.SYSTEM,
                        region, nameOf(key), Optional.of(key), Optional.empty(), Optional.empty(), 0, 0, 0,
                        Optional.empty(), NavDetails.NONE, ChartLevel.UNCHARTED));
            }
        }
        // Registry order admits parents before children; a pass per level makes that an optimisation, not a rule.
        for (int pass = 0; pass < MAX_DEPTH; pass++) {
            int before = declared.size();
            deriveBodies(registry, declared);
            if (declared.size() == before) {
                return;
            }
        }
    }

    private static void deriveBodies(CelestialRegistry registry, LinkedHashMap<CelestialKey, Destination> declared) {
        for (CelestialBody body : registry.bodies()) {
            if (body.kind() != CelestialKind.PLANET && body.kind() != CelestialKind.MOON
                    && !(body.kind() == CelestialKind.STAR && !body.key().equals(body.system()))) {
                continue;
            }
            if (body.orbit().isEmpty() || declared.containsKey(body.key())) {
                continue;
            }
            CelestialKey parent = body.orbit().get().parent();
            if (!declared.containsKey(parent)) {
                continue;
            }
            declared.put(body.key(), new Destination(body.key(), DestinationTier.BODY, Optional.of(parent),
                    nameOf(body.key()), Optional.of(body.key()), Optional.empty(), Optional.empty(), 0, 0, 0,
                    Optional.empty(), NavDetails.NONE, ChartLevel.UNCHARTED));
        }
    }

    private static String nameOf(CelestialKey key) {
        String path = key.path();
        String tail = path.substring(path.lastIndexOf('/') + 1).replace('_', ' ');
        String name = tail.isEmpty() ? path : Character.toUpperCase(tail.charAt(0)) + tail.substring(1);
        return name.length() > Destination.MAX_NAME_CHARS ? name.substring(0, Destination.MAX_NAME_CHARS) : name;
    }

    private static Optional<String> check(Destination destination, Optional<Destination> parent,
            CelestialRegistry registry, Map<CelestialKey, CelestialKey> systemOf) {
        if (parent.isPresent() && !destination.tier().mayNestUnder(parent.get().tier())) {
            return Optional.of("a " + lower(destination.tier()) + " cannot sit under a " + lower(parent.get().tier()));
        }
        switch (destination.tier()) {
            case SYSTEM -> {
                if (registry.system(destination.key()).isEmpty()) {
                    return Optional.of("no such system in the celestial registry");
                }
            }
            case BODY -> {
                Optional<CelestialBody> body = registry.body(destination.key());
                if (body.isEmpty()) {
                    return Optional.of("no such body in the celestial registry");
                }
                CelestialKey system = systemOf.get(parent.orElseThrow().key());
                if (!body.get().system().equals(system)) {
                    return Optional.of("the registry puts it in " + body.get().system() + ", not " + system);
                }
                if (body.get().orbit().isEmpty()
                        || !body.get().orbit().get().parent().equals(parent.get().celestialBody())) {
                    return Optional.of("it does not orbit " + parent.get().key() + " in the registry");
                }
            }
            case ORBIT -> {
                // Checked by the record: an orbit is under a body and has a band.
            }
            case SURFACE_TARGET -> {
                if (parent.orElseThrow().band().orElseThrow() != PlanetRegion.LOW_ORBIT) {
                    return Optional.of("a surface target is reached from low orbit");
                }
            }
            default -> {
                // A galaxy or region has nothing in the registry to check.
            }
        }
        return Optional.empty();
    }

    private static Optional<String> checkLane(Lane lane, Map<CelestialKey, Destination> admitted,
            Map<CelestialKey, Lane> lanes) {
        if (lanes.containsKey(lane.key())) {
            return Optional.of("declared twice; the first one stands");
        }
        if (lanes.size() >= MAX_LANES) {
            return Optional.of("over the catalog's " + MAX_LANES + " lanes");
        }
        for (CelestialKey end : List.of(lane.from(), lane.to())) {
            Destination destination = admitted.get(end);
            if (destination == null || destination.tier() != DestinationTier.SYSTEM) {
                return Optional.of(end + " is not a system in the catalog");
            }
        }
        return Optional.empty();
    }

    /** How far from its root a system's charted bodies reach, in world metres. */
    private static double extentOf(List<CelestialKey> bodies, Map<CelestialKey, Destination> admitted,
            CelestialRegistry registry, CelestialKey system) {
        SystemDescriptor descriptor = registry.system(system).orElseThrow();
        double extent = 0;
        for (CelestialKey key : bodies) {
            double reach = admitted.get(key).arrivalRadiusMetres();
            Optional<CelestialBody> body = registry.body(key);
            int guard = 0;
            while (body.isPresent() && body.get().orbit().isPresent() && guard++ < MAX_DEPTH) {
                reach += body.get().orbit().get().radiusMetres() / (double) descriptor.metresPerWorldMetre();
                body = registry.body(body.get().orbit().get().parent());
            }
            extent = Math.max(extent, reach);
        }
        return extent;
    }

    private static long fingerprintOf(Map<CelestialKey, Destination> destinations, Map<CelestialKey, Lane> lanes,
            double surveyRange) {
        long hash = 0xcbf29ce484222325L;
        for (Destination destination : destinations.values()) {
            hash = mix(hash, destination.toString());
        }
        for (Lane lane : lanes.values()) {
            hash = mix(hash, lane.toString());
        }
        return mix(hash, Double.toString(surveyRange));
    }

    private static long mix(long hash, String text) {
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            hash ^= b & 0xff;
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    private static String lower(DestinationTier tier) {
        return tier.name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private static Map<CelestialKey, List<CelestialKey>> freeze(Map<CelestialKey, List<CelestialKey>> map) {
        Map<CelestialKey, List<CelestialKey>> frozen = new HashMap<>();
        map.forEach((key, list) -> frozen.put(key, List.copyOf(list)));
        return Map.copyOf(frozen);
    }

    private static Map<CelestialKey, List<Lane>> freezeLanes(Map<CelestialKey, List<Lane>> map) {
        Map<CelestialKey, List<Lane>> frozen = new HashMap<>();
        map.forEach((key, list) -> frozen.put(key, List.copyOf(list)));
        return Map.copyOf(frozen);
    }

    /** @return the revision a plan records; changes only when the content does, and never goes back */
    public long revision() {
        return revision;
    }

    /** @return a digest of the content, which decides whether a rebuild is a new revision */
    public long fingerprint() {
        return fingerprint;
    }

    /** @return how close, beyond a body's arrival radius in world metres, a ship comes to survey it */
    public double surveyRangeMetres() {
        return surveyRangeMetres;
    }

    /**
     * @param key a destination key
     * @return the destination, empty when it is not in the catalog
     */
    public Optional<Destination> destination(CelestialKey key) {
        return Optional.ofNullable(destinations.get(key));
    }

    /** @return every destination, parents before children */
    public java.util.Collection<Destination> destinations() {
        return destinations.values();
    }

    /** @return how many destinations the catalog holds */
    public int size() {
        return destinations.size();
    }

    /**
     * @param key a destination key
     * @return its children, in declaration order; empty when it has none or is not in the catalog
     */
    public List<CelestialKey> childrenOf(CelestialKey key) {
        return children.getOrDefault(key, List.of());
    }

    /** @return the destinations with no parent: the galaxies */
    public List<CelestialKey> roots() {
        return roots;
    }

    /**
     * @param key a destination key
     * @return its ancestors, the root first and its parent last
     */
    public List<CelestialKey> ancestorsOf(CelestialKey key) {
        List<CelestialKey> chain = new ArrayList<>();
        Destination current = destinations.get(key);
        while (current != null && current.parent().isPresent() && chain.size() <= MAX_DEPTH) {
            CelestialKey parent = current.parent().get();
            chain.add(parent);
            current = destinations.get(parent);
        }
        Collections.reverse(chain);
        return chain;
    }

    /**
     * @param key a routable destination
     * @return the system it is in, empty for a galaxy, region or unknown key
     */
    public Optional<CelestialKey> systemOf(CelestialKey key) {
        return Optional.ofNullable(systemOf.get(key));
    }

    /**
     * @param system a system key
     * @return every planet and moon destination in it
     */
    public List<CelestialKey> bodiesIn(CelestialKey system) {
        return bodiesBySystem.getOrDefault(system, List.of());
    }

    /** @return every system destination's key */
    public List<CelestialKey> systems() {
        return systems;
    }

    /**
     * @param system a system key
     * @return the world-metre distance from its root its charted bodies reach, zero when it has none
     */
    public double extentOf(CelestialKey system) {
        return systemExtents.getOrDefault(system, 0.0);
    }

    /**
     * @param key a lane key
     * @return the lane, empty when it is not in the catalog
     */
    public Optional<Lane> lane(CelestialKey key) {
        return Optional.ofNullable(lanes.get(key));
    }

    /** @return every lane */
    public java.util.Collection<Lane> lanes() {
        return lanes.values();
    }

    /**
     * @param system a system key
     * @return every lane with an end there
     */
    public List<Lane> lanesOf(CelestialKey system) {
        return lanesBySystem.getOrDefault(system, List.of());
    }

    /** @return every destination and lane refused, and why */
    public List<Refusal> refusals() {
        return refusals;
    }
}
