package dev.voidcraft.domain.content;

import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.celestial.SpaceLod;
import dev.voidcraft.model.content.ActivationPolicy;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.DiscRegion;
import dev.voidcraft.model.content.Distribution;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.content.IonCurrent;
import dev.voidcraft.model.content.SpaceObject;
import dev.voidcraft.model.content.TrackedVessel;
import dev.voidcraft.model.content.VesselPose;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceResult;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.HashSet;
import java.util.Set;

/**
 * What one observer is told about content (ADR-0109 D5): hierarchical, bounded, and direction-only.
 *
 * <p>There are two levels. <b>A region is one aggregate entry</b> while the observer is outside it,
 * whatever it holds: its direction and angular radius {@code a = atan(R / d)} are enough for a client
 * to draw the whole disc, because every point in a horizontal disc is
 * {@code normalize(u + tan(a) * r * (cos t, 0, sin t))}. <b>Individual objects</b> are told about only
 * within their type's range, found by walking the cells around the observer nearest first.
 *
 * <p>The work is bounded three times: regions are found through the same capped sector neighbourhood
 * the celestial registry uses, so content elsewhere costs nothing; one query visits at most
 * {@code cellsPerQuery} cells; and the caller truncates to the per-observer cap. When the cell cap is
 * reached the walk stops, the nearest cells having been answered first, and the event is counted.
 *
 * <p><b>Two kinds of entry are decided per observer, before projection</b> (ADR-0109 D9, D11). An <i>anomaly</i> is
 * told only to a player who discovered it ({@link Visibility#discovered}); to anyone else nothing is built, sized or
 * encoded. A <i>vessel</i> is told to everyone within the naked-eye range of the ship's centre, except the crew aboard
 * it. Both are {@code SIMULATED} when the observer is in the thing's own space (inside an anomaly's field, or within
 * the activation range of a ship's hull), because then the world is what draws it, so a client never draws a glyph
 * that would cover the sky or ring a real hull.
 *
 * <p>Nothing here carries a coordinate to a client: an entry is a key, a kind, a unit direction, an
 * angle, a level of detail and an appearance.
 *
 * <p>Thread ownership: the server game thread. {@link #install} swaps the content whole.
 */
public final class ContentInterest implements ObjectIndex {

    /** The nearest an observer is taken to be to a centre, so an angle is always finite. */
    private static final double MIN_DISTANCE_METRES = 1.0e-6;

    /**
     * What a query found.
     *
     * @param entries the projections, in no particular order; the caller sorts and truncates
     */
    public record Result(List<CelestialProjection> entries) {

        public Result {
            entries = List.copyOf(entries);
        }
    }

    private final SectorLayout layout;
    private final LodPolicy lod;
    private ContentCatalog catalog = ContentCatalog.empty();
    private Optional<PlannedCells> cells = Optional.empty();
    private Map<SectorIndex, List<SpaceObject>> curatedBySector = Map.of();
    private Map<SectorIndex, List<SpaceObject>> anomaliesBySector = Map.of();
    private Set<SectorIndex> nearAnAnomaly = Set.of();
    private RealizationView realization = RealizationView.NONE;
    private VesselView vessels = VesselView.NONE;
    private long revision;
    private long cellCapHits;
    private int lastCellsVisited;

    /**
     * @param layout the sector lattice, which places observers and finds nearby regions
     * @param lod the detail thresholds, which decide what is too small to tell anyone about
     */
    public ContentInterest(SectorLayout layout, LodPolicy lod) {
        this.layout = Objects.requireNonNull(layout, "layout");
        this.lod = Objects.requireNonNull(lod, "lod");
    }

    /**
     * Replace the content this interest serves.
     *
     * @param newCatalog the admitted content
     * @param newCells the planned-cell cache, empty when the world's generation is unsupported, in
     *     which case regions still draw as dust and curated objects still appear, but no individual
     *     procedural object is told about
     */
    public void install(ContentCatalog newCatalog, Optional<PlannedCells> newCells) {
        Objects.requireNonNull(newCatalog, "newCatalog");
        Objects.requireNonNull(newCells, "newCells");
        Map<SectorIndex, List<SpaceObject>> bySector = new LinkedHashMap<>();
        Map<SectorIndex, List<SpaceObject>> anomalies = new LinkedHashMap<>();
        Set<SectorIndex> near = new HashSet<>();
        for (SpaceObject object : ObjectPlanner.curated(newCatalog)) {
            if (newCatalog.isDisabled(object.type())) {
                continue;
            }
            SpaceResult<SectorIndex> sector = layout.sectorOf(object.position());
            if (sector.isAvailable()) {
                bySector.computeIfAbsent(sector.orElseThrow(), unused -> new ArrayList<>()).add(object);
                if (object.contentClass() == ContentClass.ANOMALY) {
                    anomalies.computeIfAbsent(sector.orElseThrow(), unused -> new ArrayList<>()).add(object);
                    // A field has a radius of at most 128 m, so it is at most 256 m across, and a sector is 1,000 km:
                    // a field reaches one sector away at most, so a point can be inside it only from its own sector
                    // or a neighbour's.
                    near.add(sector.orElseThrow());
                    SpaceResult<List<SectorIndex>> around = layout.neighbourhood(sector.orElseThrow(), 1);
                    if (around.isAvailable()) {
                        near.addAll(around.orElseThrow());
                    }
                }
            }
        }
        // Everything that can fail has run. What follows only assigns, so an install that throws leaves
        // the interest serving exactly what it served before: a review found the catalog was assigned
        // before the cells were checked.
        this.catalog = newCatalog;
        this.cells = newCells;
        this.curatedBySector = bySector;
        this.anomaliesBySector = anomalies;
        this.nearAnAnomaly = near;
        this.revision++;
    }

    /**
     * Tell this interest which objects stand as blocks and where they really are (ADR-0109 D6, D7). Until
     * a view is attached no object is simulated and every object has its planned geometry.
     *
     * @param view what activation knows
     */
    public void attach(RealizationView view) {
        this.realization = Objects.requireNonNull(view, "view");
    }

    /**
     * Tell this interest which vessels are tracked (ADR-0109 D11). Until a view is attached none is.
     *
     * @param view what vessel tracking knows
     */
    public void attachVessels(VesselView view) {
        this.vessels = Objects.requireNonNull(view, "view");
    }

    /**
     * @return a number that moves whenever content is installed, what stands changes, or the set of tracked vessels
     *     does, which is what a sky's coalescing key needs: an object becoming real, or a ship appearing, must be
     *     sent promptly, not at the next refresh
     */
    public long coalescingRevision() {
        return revision + realization.version() + vessels.trackingVersion();
    }

    /** @return whether the installed catalog has an anomaly that is not disabled */
    public boolean hasAnomalies() {
        return !anomaliesBySector.isEmpty();
    }

    /**
     * The anomalies whose field holds a point: what discovery and the push both ask, so the two cannot disagree.
     * Cheap when nothing is near: one sector lookup and one set lookup.
     *
     * @param point a world position, such as a player's
     * @return the anomalies whose field contains it (at most the radius from their centre), empty for a point
     *     outside the envelope or near none
     */
    public List<SpaceObject> anomaliesContaining(WorldPoint point) {
        Objects.requireNonNull(point, "point");
        if (anomaliesBySector.isEmpty()) {
            return List.of();
        }
        SpaceResult<SectorIndex> located = layout.sectorOf(point);
        if (!located.isAvailable() || !nearAnAnomaly.contains(located.orElseThrow())) {
            return List.of();
        }
        SpaceResult<List<SectorIndex>> around = layout.neighbourhood(located.orElseThrow(), 1);
        if (!around.isAvailable()) {
            return List.of();
        }
        List<SpaceObject> found = new ArrayList<>();
        for (SectorIndex sector : around.orElseThrow()) {
            for (SpaceObject anomaly : anomaliesBySector.getOrDefault(sector, List.of())) {
                if (IonCurrent.contains(anomaly.position(), anomaly.radiusMetres(), point)) {
                    found.add(anomaly);
                }
            }
        }
        return found;
    }

    /**
     * What an observer who has discovered nothing and is aboard nothing is told about content.
     *
     * @param observer the observer's authoritative world position
     * @param radiusSectors how many sectors out to look
     * @return the entries; empty, never an exception, for an observer outside the envelope
     */
    public Result project(WorldPoint observer, int radiusSectors) {
        return project(observer, radiusSectors, Visibility.NONE);
    }

    /**
     * What one observer is told about content, given what the server has decided they may see.
     *
     * @param observer the observer's authoritative world position
     * @param radiusSectors how many sectors out to look
     * @param visibility which hidden objects this observer has discovered and which ship they are aboard
     * @return the entries; empty, never an exception, for an observer outside the envelope
     */
    public Result project(WorldPoint observer, int radiusSectors, Visibility visibility) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(visibility, "visibility");
        lastCellsVisited = 0;
        SpaceResult<SectorIndex> located = layout.sectorOf(observer);
        if (!located.isAvailable()) {
            return new Result(List.of());
        }
        SpaceResult<List<SectorIndex>> around = layout.neighbourhood(located.orElseThrow(), radiusSectors);
        if (!around.isAvailable()) {
            return new Result(List.of());
        }
        List<CelestialProjection> entries = new ArrayList<>();
        List<Walk> walks = new ArrayList<>();
        boolean placing = catalog.densityMultiplierPermille() > 0;
        for (SectorIndex sector : around.orElseThrow()) {
            for (DiscRegion region : catalog.regionsAnchoredIn(sector)) {
                List<Distribution> active = placing ? activeDistributions(region) : List.of();
                if (active.isEmpty()) {
                    continue;
                }
                aggregate(region, observer).ifPresent(entries::add);
                if (cells.isPresent()) {
                    for (Distribution distribution : active) {
                        ContentType type = catalog.type(distribution.type()).orElseThrow();
                        walkOf(region, distribution, type, observer, type.individualRangeMetres())
                                .ifPresent(walks::add);
                    }
                }
            }
            for (SpaceObject object : curatedBySector.getOrDefault(sector, List.of())) {
                ContentType type = catalog.type(object.type()).orElseThrow();
                if (object.contentClass() == ContentClass.ANOMALY) {
                    anomaly(object, type, observer, visibility).ifPresent(entries::add);
                } else {
                    individual(object, type, observer).ifPresent(entries::add);
                }
            }
        }
        for (TrackedVessel vessel : vessels.tracked()) {
            vessel(vessel, observer, visibility).ifPresent(entries::add);
        }
        Walked walked = walkRings(walks, catalog.limits().cellsPerQuery(), true,
                (walk, objects) -> objects.forEach(object -> individual(object, walk.type(), observer)
                        .ifPresent(entries::add)));
        lastCellsVisited = walked.visited();
        if (walked.budgetReached()) {
            cellCapHits++;
        }
        return new Result(entries);
    }

    /**
     * The objects near a point, for activation (ADR-0109 D6): curated objects of the point's neighbourhood and
     * the procedural objects of the cells within reach, found through the same index, ring walk and cell
     * budget a sky is built from, so activation costs the same however much content exists elsewhere.
     *
     * <p>It is real work and counted as such: it fills the cache and moves its hit and miss counts, and when it
     * runs out of cells it counts a cell-cap hit. It does not touch the last-query cell count, which describes
     * the sky's own queries.
     *
     * @param at a world position
     * @param radiusMetres how far to look
     * @return the objects whose centre is within {@code radiusMetres} plus their own radius of the point, each
     *     at most once; empty, never an exception, for a point outside the envelope
     */
    @Override
    public List<SpaceObject> near(WorldPoint at, long radiusMetres) {
        Objects.requireNonNull(at, "at");
        SpaceResult<SectorIndex> located = layout.sectorOf(at);
        if (!located.isAvailable()) {
            return List.of();
        }
        SpaceResult<List<SectorIndex>> around = layout.neighbourhood(located.orElseThrow(), 1);
        if (!around.isAvailable()) {
            return List.of();
        }
        List<SpaceObject> found = new ArrayList<>();
        List<Walk> walks = new ArrayList<>();
        boolean placing = catalog.densityMultiplierPermille() > 0;
        for (SectorIndex sector : around.orElseThrow()) {
            for (SpaceObject object : curatedBySector.getOrDefault(sector, List.of())) {
                if (within(object, at, radiusMetres)) {
                    found.add(object);
                }
            }
            if (cells.isPresent() && placing) {
                for (DiscRegion region : catalog.regionsAnchoredIn(sector)) {
                    for (Distribution distribution : activeDistributions(region)) {
                        ContentType type = catalog.type(distribution.type()).orElseThrow();
                        walkOf(region, distribution, type, at, radiusMetres + type.maxRadiusMetres())
                                .ifPresent(walks::add);
                    }
                }
            }
        }
        Walked walked = walkRings(walks, catalog.limits().cellsPerQuery(), true,
                (walk, objects) -> objects.stream().filter(object -> within(object, at, radiusMetres))
                        .forEach(found::add));
        if (walked.budgetReached()) {
            cellCapHits++;
        }
        return found;
    }

    private static boolean within(SpaceObject object, WorldPoint at, long radiusMetres) {
        return object.position().distanceTo(at) <= radiusMetres + object.radiusMetres();
    }

    /**
     * What a diagnostic scan found.
     *
     * @param objects the procedural objects in the cells visited, nearest cells first, not filtered by
     *     distance
     * @param budgetReached whether the scan stopped for want of cells, so the farthest were not visited
     */
    public record Scan(List<SpaceObject> objects, boolean budgetReached) {

        public Scan {
            objects = List.copyOf(objects);
        }
    }

    /**
     * The procedural objects around a position, for diagnostics: the same cells in the same ring order
     * under the same budget a real query uses, but a radius of the caller's choosing in place of each
     * type's range, and without touching any counter, so asking does not change what is reported.
     *
     * @param observer the position to look from
     * @param radiusSectors how many sectors out to look for regions
     * @param radiusMetres how far to look
     * @return the objects found; empty when no cache is installed
     */
    public Scan proceduralObjectsWithin(WorldPoint observer, int radiusSectors, int radiusMetres) {
        Objects.requireNonNull(observer, "observer");
        if (cells.isEmpty() || catalog.densityMultiplierPermille() == 0) {
            return new Scan(List.of(), false);
        }
        SpaceResult<SectorIndex> located = layout.sectorOf(observer);
        if (!located.isAvailable()) {
            return new Scan(List.of(), false);
        }
        SpaceResult<List<SectorIndex>> around = layout.neighbourhood(located.orElseThrow(), radiusSectors);
        if (!around.isAvailable()) {
            return new Scan(List.of(), false);
        }
        List<Walk> walks = new ArrayList<>();
        for (SectorIndex sector : around.orElseThrow()) {
            for (DiscRegion region : catalog.regionsAnchoredIn(sector)) {
                for (Distribution distribution : activeDistributions(region)) {
                    ContentType type = catalog.type(distribution.type()).orElseThrow();
                    walkOf(region, distribution, type, observer, radiusMetres).ifPresent(walks::add);
                }
            }
        }
        List<SpaceObject> found = new ArrayList<>();
        Walked walked = walkRings(walks, catalog.limits().cellsPerQuery(), false,
                (walk, objects) -> found.addAll(objects));
        return new Scan(found, walked.budgetReached());
    }

    /**
     * The counters a query changes.
     *
     * @param lastCellsVisited how many cells the most recent query visited
     * @param cellCapHits how many queries stopped at the cell cap
     */
    public record Stats(int lastCellsVisited, long cellCapHits) {
    }

    /** @return the counters now, to hand back to {@link #restoreStats} */
    public Stats stats() {
        return new Stats(lastCellsVisited, cellCapHits);
    }

    /**
     * Put the counters back as they were, for a diagnostic that has to use the counted path.
     *
     * @param stats an earlier {@link #stats()}
     */
    public void restoreStats(Stats stats) {
        this.lastCellsVisited = stats.lastCellsVisited();
        this.cellCapHits = stats.cellCapHits();
    }

    /** @return how many times a query stopped because it reached the cell cap */
    public long cellCapHits() {
        return cellCapHits;
    }

    /** @return how many cells the most recent query visited */
    public int lastCellsVisited() {
        return lastCellsVisited;
    }

    /** @return how many times content has been installed; a coalescing key component */
    public long revision() {
        return revision;
    }

    /** @return the most objects one observer may be told about, from the installed catalog's limits */
    public int projectedPerObserver() {
        return catalog.limits().projectedPerObserver();
    }

    private List<Distribution> activeDistributions(DiscRegion region) {
        List<Distribution> active = new ArrayList<>();
        for (Distribution distribution : catalog.distributionsOf(region.key())) {
            if (!catalog.isDisabled(distribution.type())) {
                active.add(distribution);
            }
        }
        return active;
    }

    private Optional<CelestialProjection> aggregate(DiscRegion region, WorldPoint observer) {
        double dx = observer.x() - region.centreX();
        double dz = observer.z() - region.centreZ();
        SlabBand band = catalog.band();
        double dy = observer.y() - band.centreY();
        boolean inside = Math.sqrt(dx * dx + dz * dz) <= region.radiusMetres()
                && Math.abs(dy) <= band.height() / 2.0;
        if (inside) {
            return Optional.empty();
        }
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (!(distance > 0.0)) {
            return Optional.empty();
        }
        double angular = Math.atan2(region.radiusMetres(), distance);
        Optional<SpaceLod> level = lod.lodFor(angular);
        if (level.isEmpty()) {
            return Optional.empty();
        }
        WorldVector towards = unit(new WorldVector(-dx / distance, -dy / distance, -dz / distance));
        return Optional.of(new CelestialProjection(region.key(), CelestialKind.FIELD, towards, angular, level.get(),
                SkyAppearance.DUST_GREY));
    }

    /**
     * One distribution's window of cells around an observer: the cells its type's individual range
     * reaches, clipped to its region's disc, walked outward from the observer's own cell.
     */
    private record Walk(Distribution distribution, ContentType type, int cxMin, int cxMax, int czMin, int czMax,
            int centreX, int centreZ, int rings) {
    }

    private Optional<Walk> walkOf(DiscRegion region, Distribution distribution, ContentType type,
            WorldPoint observer, long range) {
        double minX = Math.max(observer.x() - range, (double) region.centreX() - region.radiusMetres());
        double maxX = Math.min(observer.x() + range, (double) region.centreX() + region.radiusMetres());
        double minZ = Math.max(observer.z() - range, (double) region.centreZ() - region.radiusMetres());
        double maxZ = Math.min(observer.z() + range, (double) region.centreZ() + region.radiusMetres());
        if (minX > maxX || minZ > maxZ) {
            return Optional.empty();
        }
        int cxMin = ObjectPlanner.cellIndex(minX);
        int cxMax = ObjectPlanner.cellIndex(maxX);
        int czMin = ObjectPlanner.cellIndex(minZ);
        int czMax = ObjectPlanner.cellIndex(maxZ);
        int centreX = Math.max(cxMin, Math.min(cxMax, ObjectPlanner.cellIndex(observer.x())));
        int centreZ = Math.max(czMin, Math.min(czMax, ObjectPlanner.cellIndex(observer.z())));
        int rings = Math.max(Math.max(cxMax - centreX, centreX - cxMin), Math.max(czMax - centreZ, centreZ - czMin));
        return Optional.of(new Walk(distribution, type, cxMin, cxMax, czMin, czMax, centreX, centreZ, rings));
    }

    private record Walked(int visited, boolean budgetReached) {
    }

    private interface CellVisitor {

        void visit(Walk walk, List<SpaceObject> objects);
    }

    /**
     * Visit the cells of every walk under one budget, nearest rings first across all of them: ring
     * {@code r} of every distribution is visited before ring {@code r + 1} of any. A review found that
     * giving each distribution its own walk against a shared budget let the first ones spend all of
     * it, so the later ones told an observer nothing, rocks a few hundred metres away included. The
     * diagnostics walk with this same method, so what they list is what a real query would see.
     *
     * @param counted whether the cache counts these asks
     */
    private Walked walkRings(List<Walk> walks, int budget, boolean counted, CellVisitor visitor) {
        int farthest = 0;
        for (Walk walk : walks) {
            farthest = Math.max(farthest, walk.rings());
        }
        PlannedCells planned = walks.isEmpty() ? null : cells.orElseThrow();
        int visited = 0;
        for (int ring = 0; ring <= farthest; ring++) {
            for (Walk walk : walks) {
                if (ring > walk.rings()) {
                    continue;
                }
                for (int cx = walk.centreX() - ring; cx <= walk.centreX() + ring; cx++) {
                    boolean edgeColumn = cx == walk.centreX() - ring || cx == walk.centreX() + ring;
                    int step = edgeColumn || ring == 0 ? 1 : 2 * ring;
                    for (int cz = walk.centreZ() - ring; cz <= walk.centreZ() + ring; cz += step) {
                        if (cx < walk.cxMin() || cx > walk.cxMax() || cz < walk.czMin() || cz > walk.czMax()) {
                            continue;
                        }
                        if (visited >= budget) {
                            return new Walked(visited, true);
                        }
                        visited++;
                        visitor.visit(walk, counted
                                ? planned.cell(walk.distribution(), cx, cz)
                                : planned.cellQuietly(walk.distribution(), cx, cz));
                    }
                }
            }
        }
        return new Walked(visited, false);
    }

    private Optional<CelestialProjection> individual(SpaceObject planned, ContentType type, WorldPoint observer) {
        SpaceObject object = realization.effective(planned);
        WorldVector separation = object.position().minus(observer);
        double distance = separation.length();
        // An observer exactly at the centre (the middle of a hollow station is somewhere a player can stand) is told,
        // like one a metre away, with a direction that has no meaning and so points up: dropping the entry there was
        // a gap in an object's identity that slice 3's every-class walk found.
        if (distance > type.individualRangeMetres()) {
            return Optional.empty();
        }
        double angular = Math.atan2(object.radiusMetres(), Math.max(distance, MIN_DISTANCE_METRES));
        Optional<SpaceLod> level = lod.lodFor(angular);
        if (level.isEmpty()) {
            return Optional.empty();
        }
        // An object that stands as blocks, seen by an observer within its activation range of its edge, is the
        // world's to draw, so the client is told and draws no glyph. Beyond that range it is a glyph again, which
        // is what a realized object far from the observer needs: its blocks are not loaded on their client.
        if (realization.simulated(object.key())
                && distance - object.radiusMetres() <= ActivationPolicy.playerRange(type, catalog.limits())) {
            level = Optional.of(SpaceLod.SIMULATED);
        }
        return Optional.of(new CelestialProjection(object.key(), object.contentClass().celestialKind(),
                directionOf(separation, distance), angular, level.get(), type.appearance()));
    }

    /**
     * An anomaly, told only to a player who discovered it. Inside its field the world is what shows it, so the
     * client is told {@code SIMULATED} and draws no glyph; beyond it, it is a glow of the field's apparent size.
     */
    private Optional<CelestialProjection> anomaly(SpaceObject object, ContentType type, WorldPoint observer,
            Visibility visibility) {
        if (!visibility.discovered(object.key())) {
            return Optional.empty();
        }
        WorldVector separation = object.position().minus(observer);
        double distance = separation.length();
        boolean inside = distance <= object.radiusMetres();
        if (!inside && distance > type.individualRangeMetres()) {
            return Optional.empty();
        }
        double angular = Math.atan2(object.radiusMetres(), Math.max(distance, MIN_DISTANCE_METRES));
        Optional<SpaceLod> level = inside ? Optional.of(SpaceLod.SIMULATED) : lod.lodFor(angular);
        if (level.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new CelestialProjection(object.key(), object.contentClass().celestialKind(),
                directionOf(separation, distance), angular, level.get(), type.appearance()));
    }

    /**
     * A tracked vessel, told to everyone within the naked-eye range of its centre except the crew aboard it.
     * Within the activation range of its hull (which includes the inside of its bounding sphere) the real ship is
     * what draws it, so the client is told {@code SIMULATED}. The direction and size come from the ship's pose,
     * which the server read from the Ship API this pass; no coordinate is on the wire.
     */
    private Optional<CelestialProjection> vessel(TrackedVessel vessel, WorldPoint observer, Visibility visibility) {
        if (visibility.aboard().filter(vessel.ship()::equals).isPresent()) {
            return Optional.empty();
        }
        VesselPose pose = vessel.pose();
        WorldVector separation = pose.centre().minus(observer);
        double distance = separation.length();
        ContentLimits limits = catalog.limits();
        if (distance > limits.nakedEyeRangeMetres()) {
            return Optional.empty();
        }
        double angular = Math.atan2(pose.radiusMetres(), Math.max(distance, MIN_DISTANCE_METRES));
        boolean near = distance - pose.radiusMetres() <= limits.activationRangeMetres();
        Optional<SpaceLod> level = near ? Optional.of(SpaceLod.SIMULATED) : lod.lodFor(angular);
        if (level.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new CelestialProjection(vessel.key(), ContentClass.VESSEL.celestialKind(),
                directionOf(separation, distance), angular, level.get(), vessel.appearance()));
    }

    /** The unit vector of a separation; straight up for an observer exactly at a centre, which is SIMULATED. */
    private static WorldVector directionOf(WorldVector separation, double distance) {
        return distance > 0.0 ? unit(separation.scaled(1.0 / distance)) : new WorldVector(0.0, 1.0, 0.0);
    }

    /**
     * Renormalises a direction already close to unit length: dividing by the length can leave an ulp
     * or two of error, and a projection refuses anything more than 1e-9 out.
     */
    private static WorldVector unit(WorldVector vector) {
        double length = vector.length();
        if (length == 1.0 || length == 0.0) {
            return vector;
        }
        return vector.scaled(1.0 / length);
    }
}
