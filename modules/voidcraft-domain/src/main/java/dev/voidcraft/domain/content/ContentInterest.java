package dev.voidcraft.domain.content;

import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.celestial.SpaceLod;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.DiscRegion;
import dev.voidcraft.model.content.Distribution;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.content.SpaceObject;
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

/**
 * What one observer is told about content (ADR-0108 D5): hierarchical, bounded, and direction-only.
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
 * <p>Nothing here carries a coordinate to a client: an entry is a key, a kind, a unit direction, an
 * angle, a level of detail and an appearance.
 *
 * <p>Thread ownership: the server game thread. {@link #install} swaps the content whole.
 */
public final class ContentInterest {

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
        this.catalog = Objects.requireNonNull(newCatalog, "newCatalog");
        this.cells = Objects.requireNonNull(newCells, "newCells");
        Map<SectorIndex, List<SpaceObject>> bySector = new LinkedHashMap<>();
        for (SpaceObject object : ObjectPlanner.curated(newCatalog)) {
            if (newCatalog.isDisabled(object.type())) {
                continue;
            }
            SpaceResult<SectorIndex> sector = layout.sectorOf(object.position());
            if (sector.isAvailable()) {
                bySector.computeIfAbsent(sector.orElseThrow(), unused -> new ArrayList<>()).add(object);
            }
        }
        this.curatedBySector = bySector;
        this.revision++;
    }

    /**
     * What an observer is told about content.
     *
     * @param observer the observer's authoritative world position
     * @param radiusSectors how many sectors out to look
     * @return the entries; empty, never an exception, for an observer outside the envelope
     */
    public Result project(WorldPoint observer, int radiusSectors) {
        Objects.requireNonNull(observer, "observer");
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
                        walkOf(region, distribution, observer).ifPresent(walks::add);
                    }
                }
            }
            for (SpaceObject object : curatedBySector.getOrDefault(sector, List.of())) {
                ContentType type = catalog.type(object.type()).orElseThrow();
                individual(object, type, observer).ifPresent(entries::add);
            }
        }
        lastCellsVisited = walkRings(walks, observer, entries);
        return new Result(entries);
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
        double dy = observer.y() - SlabBand.CENTRE_Y;
        boolean inside = Math.sqrt(dx * dx + dz * dz) <= region.radiusMetres()
                && Math.abs(dy) <= SlabBand.HEIGHT / 2.0;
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

    private Optional<Walk> walkOf(DiscRegion region, Distribution distribution, WorldPoint observer) {
        ContentType type = catalog.type(distribution.type()).orElseThrow();
        long range = type.individualRangeMetres();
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

    /**
     * Visit the cells of every walk under one budget, nearest rings first across all of them: ring
     * {@code r} of every distribution is visited before ring {@code r + 1} of any. A review found that
     * giving each distribution its own walk against a shared budget let the first ones spend all of
     * it, so the later ones told an observer nothing, rocks a few hundred metres away included.
     *
     * @return how many cells were visited
     */
    private int walkRings(List<Walk> walks, WorldPoint observer, List<CelestialProjection> out) {
        int budget = catalog.limits().cellsPerQuery();
        int farthest = 0;
        for (Walk walk : walks) {
            farthest = Math.max(farthest, walk.rings());
        }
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
                            cellCapHits++;
                            return visited;
                        }
                        visited++;
                        for (SpaceObject object : cells.orElseThrow().cell(walk.distribution(), cx, cz)) {
                            individual(object, walk.type(), observer).ifPresent(out::add);
                        }
                    }
                }
            }
        }
        return visited;
    }

    private Optional<CelestialProjection> individual(SpaceObject object, ContentType type, WorldPoint observer) {
        WorldVector separation = object.position().minus(observer);
        double distance = separation.length();
        if (!(distance > 0.0) || distance > type.individualRangeMetres()) {
            return Optional.empty();
        }
        double angular = Math.atan2(object.radiusMetres(), distance);
        Optional<SpaceLod> level = lod.lodFor(angular);
        if (level.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new CelestialProjection(object.key(), kindOf(object.contentClass()),
                unit(separation.scaled(1.0 / distance)), angular, level.get(), type.appearance()));
    }

    private static CelestialKind kindOf(ContentClass contentClass) {
        return switch (contentClass) {
            case ASTEROID -> CelestialKind.ASTEROID;
        };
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
