package dev.voidcraft.replication.space;

import dev.voidcraft.domain.content.ContentCatalog;
import dev.voidcraft.domain.content.ContentInterest;
import dev.voidcraft.domain.content.ObjectPlanner;
import dev.voidcraft.domain.content.PlannedCells;
import dev.voidcraft.domain.space.InterestSet;
import dev.voidcraft.domain.space.SpaceInterestManager;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.celestial.SpaceLod;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.DiscRegion;
import dev.voidcraft.model.content.Distribution;
import dev.voidcraft.model.content.SpaceObject;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceResult;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The read-only questions diagnostics ask about content (ADR-0108 D5): what is around a position, and
 * what the server knows about one key.
 *
 * <p>Whether an object is <i>told</i> is read from the very interest manager a real observer's sky is
 * built from, so that verdict cannot disagree with what is sent. The <i>list</i> of objects is this
 * class's own walk of the cells in range, under one budget of {@link #CELL_BUDGET} cells for all
 * distributions, so with very many distributions in range it can omit the farthest objects. It never
 * invents an object: a procedural key is planned afresh from the pin and reported absent when the
 * planner places nothing there.
 */
final class ContentInspector {

    private static final Pattern PROCEDURAL = Pattern.compile("(.+)/g(\\d+)/(-?\\d+)\\.(-?\\d+)\\.(\\d+)");

    /** The cells one {@code objectsNear} call may visit, so a large radius stays bounded. */
    private static final int CELL_BUDGET = 4_096;

    /**
     * The live pieces a question is answered from, captured when it is asked.
     *
     * @param layout the sector lattice
     * @param lod the detail policy
     * @param radiusSectors how far an observer's interest reaches
     * @param interest the interest manager whose answer is the truth of what is told
     * @param contentInterest the content interest beneath it, asked whether a query ran out of cells
     * @param planner the planner, empty when the pinned generation is unsupported
     * @param cells the planned-cell cache, empty with the planner
     * @param pinnedGeneration the generation the world is pinned to
     */
    record State(
            SectorLayout layout,
            LodPolicy lod,
            int radiusSectors,
            SpaceInterestManager interest,
            ContentInterest contentInterest,
            Optional<ObjectPlanner> planner,
            Optional<PlannedCells> cells,
            int pinnedGeneration) {
    }

    private ContentInspector() {
    }

    static List<SpaceSkyService.NearbyObject> objectsNear(State state, ContentCatalog catalog, WorldPoint at,
            int radiusMetres, int limit, long tick) {
        if (limit < 1 || radiusMetres < 1) {
            return List.of();
        }
        long capHitsBefore = state.contentInterest().cellCapHits();
        Set<CelestialKey> told = told(state, at, tick);
        boolean cellBudgetReached = state.contentInterest().cellCapHits() > capHitsBefore;
        List<SpaceSkyService.NearbyObject> found = new ArrayList<>();
        if (state.planner().isPresent() && state.cells().isPresent() && catalog.densityMultiplierPermille() > 0) {
            SpaceResult<SectorIndex> sector = state.layout().sectorOf(at);
            SpaceResult<List<SectorIndex>> around = sector.isAvailable()
                    ? state.layout().neighbourhood(sector.orElseThrow(), state.radiusSectors())
                    : SpaceResult.unavailable(sector.fault().orElseThrow());
            if (around.isAvailable()) {
                int[] budget = {CELL_BUDGET};
                for (SectorIndex cell : around.orElseThrow()) {
                    for (DiscRegion region : catalog.regionsAnchoredIn(cell)) {
                        for (Distribution distribution : catalog.distributionsOf(region.key())) {
                            if (!catalog.isDisabled(distribution.type())) {
                                scan(state, catalog, region, distribution, at, radiusMetres, budget, told,
                                        cellBudgetReached, found);
                            }
                        }
                    }
                }
            }
        }
        for (SpaceObject object : ObjectPlanner.curated(catalog)) {
            if (!catalog.isDisabled(object.type())) {
                consider(state, catalog, object, at, radiusMetres, told, cellBudgetReached).ifPresent(found::add);
            }
        }
        found.sort(Comparator.comparingDouble(SpaceSkyService.NearbyObject::distanceMetres)
                .thenComparing(object -> object.key().toString()));
        return List.copyOf(found.size() > limit ? found.subList(0, limit) : found);
    }

    static List<String> inspect(State state, ContentCatalog catalog, CelestialKey key, WorldPoint from) {
        List<String> lines = new ArrayList<>();
        catalog.region(key).ifPresent(region -> describeRegion(catalog, region, from, lines));
        catalog.type(key).ifPresent(type -> lines.add(String.format(Locale.ROOT,
                "type %s: %s, radius %d to %d m, told individually within %d m, appearance %s%s", key,
                type.contentClass().name().toLowerCase(Locale.ROOT), type.minRadiusMetres(), type.maxRadiusMetres(),
                type.individualRangeMetres(), type.appearance().id(),
                catalog.isDisabled(key) ? ", DISABLED by tuning" : "")));
        for (SpaceObject object : ObjectPlanner.curated(catalog)) {
            if (object.key().equals(key)) {
                describeObject(state, catalog, object, from, lines);
            }
        }
        Matcher shape = PROCEDURAL.matcher(key.path());
        if (shape.matches()) {
            describeProcedural(state, catalog, key, shape, from, lines);
        }
        if (lines.isEmpty()) {
            lines.add("no such region, type or object: " + key);
        }
        return lines;
    }

    private static Set<CelestialKey> told(State state, WorldPoint at, long tick) {
        Set<CelestialKey> told = new HashSet<>();
        SpaceResult<InterestSet> sky = state.interest().project(at, state.radiusSectors(), tick);
        if (sky.isAvailable()) {
            for (CelestialProjection body : sky.orElseThrow().bodies()) {
                told.add(body.key());
            }
        }
        return told;
    }

    private static void scan(State state, ContentCatalog catalog, DiscRegion region, Distribution distribution,
            WorldPoint at, int radiusMetres, int[] budget, Set<CelestialKey> told, boolean cellBudgetReached,
            List<SpaceSkyService.NearbyObject> out) {
        double minX = Math.max(at.x() - radiusMetres, (double) region.centreX() - region.radiusMetres());
        double maxX = Math.min(at.x() + radiusMetres, (double) region.centreX() + region.radiusMetres());
        double minZ = Math.max(at.z() - radiusMetres, (double) region.centreZ() - region.radiusMetres());
        double maxZ = Math.min(at.z() + radiusMetres, (double) region.centreZ() + region.radiusMetres());
        if (minX > maxX || minZ > maxZ) {
            return;
        }
        PlannedCells cells = state.cells().orElseThrow();
        for (int cx = ObjectPlanner.cellIndex(minX); cx <= ObjectPlanner.cellIndex(maxX); cx++) {
            for (int cz = ObjectPlanner.cellIndex(minZ); cz <= ObjectPlanner.cellIndex(maxZ); cz++) {
                if (budget[0] <= 0) {
                    return;
                }
                budget[0]--;
                for (SpaceObject object : cells.cell(distribution, cx, cz)) {
                    consider(state, catalog, object, at, radiusMetres, told, cellBudgetReached).ifPresent(out::add);
                }
            }
        }
    }

    private static Optional<SpaceSkyService.NearbyObject> consider(State state, ContentCatalog catalog,
            SpaceObject object, WorldPoint at, int radiusMetres, Set<CelestialKey> told, boolean cellBudgetReached) {
        double distance = object.position().distanceTo(at);
        if (!(distance > 0.0) || distance > radiusMetres) {
            return Optional.empty();
        }
        ContentType type = catalog.type(object.type()).orElseThrow();
        double angular = Math.atan2(object.radiusMetres(), distance);
        Optional<SpaceLod> level = state.lod().lodFor(angular);
        boolean projected = told.contains(object.key());
        String origin = object.generation() == 0 ? "curated; " : "";
        String note;
        if (projected) {
            note = origin + "told to this observer";
        } else if (distance > type.individualRangeMetres()) {
            note = origin + "not told: beyond this type's individual range of " + type.individualRangeMetres() + " m";
        } else if (level.isEmpty()) {
            note = origin + "not told: below the visibility floor of " + state.lod().minVisibleAngularRadiusRadians()
                    + " rad";
        } else if (cellBudgetReached) {
            // Both limits can cut an object, and a query that ran out of cells cannot say which did.
            note = origin + "not told: cut by the cell budget of " + catalog.limits().cellsPerQuery()
                    + " or the per-observer cap of " + catalog.limits().projectedPerObserver();
        } else {
            note = origin + "not told: cut by the per-observer cap of " + catalog.limits().projectedPerObserver();
        }
        return Optional.of(new SpaceSkyService.NearbyObject(object.key(),
                object.contentClass().name().toLowerCase(Locale.ROOT), distance, angular, level, projected, note));
    }

    private static void describeRegion(ContentCatalog catalog, DiscRegion region, WorldPoint from,
            List<String> lines) {
        lines.add(String.format(Locale.ROOT, "region %s: centre (%d, %d), radius %d m, %.0f m from you horizontally",
                region.key(), region.centreX(), region.centreZ(), region.radiusMetres(),
                Math.hypot(from.x() - region.centreX(), from.z() - region.centreZ())));
        for (Distribution distribution : catalog.distributionsOf(region.key())) {
            lines.add(String.format(Locale.ROOT,
                    "  distribution %s: type %s, %.3f objects per cell over %d slots, salt %d%s", distribution.key(),
                    distribution.type(), distribution.densityMilli() / 1000.0, distribution.slots(),
                    distribution.salt(), catalog.isDisabled(distribution.type()) ? ", DISABLED by tuning" : ""));
        }
    }

    private static void describeObject(State state, ContentCatalog catalog, SpaceObject object, WorldPoint from,
            List<String> lines) {
        ContentType type = catalog.type(object.type()).orElseThrow();
        double distance = object.position().distanceTo(from);
        double angular = distance > 0.0 ? Math.atan2(object.radiusMetres(), distance) : Double.NaN;
        String sector = state.layout().sectorOf(object.position()).value().map(SectorIndex::toString)
                .orElse("outside the envelope");
        lines.add(String.format(Locale.ROOT,
                "object %s: %s of type %s, %s, centre (%.1f, %.1f, %.1f), radius %d m, seed %d, sector %s",
                object.key(), object.contentClass().name().toLowerCase(Locale.ROOT), object.type(),
                object.generation() == 0 ? "curated" : "generation " + object.generation(),
                object.position().x(), object.position().y(), object.position().z(), object.radiusMetres(),
                object.seed(), sector));
        lines.add(String.format(Locale.ROOT,
                "  from you: %.1f m away, %s rad, level of detail %s, individual range %d m",
                distance, Double.isNaN(angular) ? "undefined" : String.format(Locale.ROOT, "%.6f", angular),
                Double.isNaN(angular) ? "none" : state.lod().lodFor(angular).map(Enum::name).orElse("none"),
                type.individualRangeMetres()));
    }

    private static void describeProcedural(State state, ContentCatalog catalog, CelestialKey key, Matcher shape,
            WorldPoint from, List<String> lines) {
        int generation = Integer.parseInt(shape.group(2));
        if (generation != state.pinnedGeneration()) {
            lines.add("object " + key + ": belongs to generation " + generation + ", but this world is pinned to "
                    + state.pinnedGeneration() + ", so durable state for it would not apply");
            return;
        }
        if (state.planner().isEmpty()) {
            lines.add("object " + key + ": procedural placement is off for this world, so it cannot be planned");
            return;
        }
        CelestialKey distributionKey = new CelestialKey(key.namespace(), shape.group(1));
        Optional<Distribution> distribution = catalog.distributions().stream()
                .filter(candidate -> candidate.key().equals(distributionKey)).findFirst();
        if (distribution.isEmpty()) {
            lines.add("no such distribution " + distributionKey + " for object " + key);
            return;
        }
        int cx = Integer.parseInt(shape.group(3));
        int cz = Integer.parseInt(shape.group(4));
        Optional<SpaceObject> object = state.planner().orElseThrow().planCell(distribution.get(), cx, cz).stream()
                .filter(candidate -> candidate.key().equals(key)).findFirst();
        if (object.isPresent()) {
            describeObject(state, catalog, object.get(), from, lines);
        } else {
            lines.add("no such object: the planner places nothing in slot " + shape.group(5) + " of cell (" + cx
                    + ", " + cz + ") of " + distributionKey);
        }
    }
}
