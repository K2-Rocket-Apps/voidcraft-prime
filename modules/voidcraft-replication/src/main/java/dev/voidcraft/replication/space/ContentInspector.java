package dev.voidcraft.replication.space;

import dev.voidcraft.domain.content.ActivationManager;
import dev.voidcraft.domain.content.ActivationSnapshot;
import dev.voidcraft.domain.content.ContentCatalog;
import dev.voidcraft.domain.content.ContentInterest;
import dev.voidcraft.domain.content.DiscoveryLedger;
import dev.voidcraft.domain.content.ObjectPlanner;
import dev.voidcraft.domain.content.ObjectStateTable;
import dev.voidcraft.domain.content.structure.Blueprints;
import dev.voidcraft.domain.content.structure.DerelictBlueprint;
import dev.voidcraft.domain.content.PlannedCells;
import dev.voidcraft.domain.content.VesselRegistry;
import dev.voidcraft.domain.content.Visibility;
import dev.voidcraft.domain.space.InterestSet;
import dev.voidcraft.domain.space.SpaceInterestManager;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.celestial.SpaceLod;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.LootStack;
import dev.voidcraft.model.content.IonCurrent;
import dev.voidcraft.model.content.ObjectState;
import dev.voidcraft.model.content.TrackedVessel;
import dev.voidcraft.model.content.DiscRegion;
import dev.voidcraft.model.content.Distribution;
import dev.voidcraft.model.content.SpaceObject;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceResult;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The read-only questions diagnostics ask about content (ADR-0109 D5): what is around a position, and
 * what the server knows about one key.
 *
 * <p>Whether an object is <i>told</i> is read from the very interest manager a real observer's sky is
 * built from, so that verdict cannot disagree with what is sent. The <i>list</i> of objects is this
 * interest layer's own ring walk, nearest cells first and fair across distributions, under the budget a
 * real query has, so with very many distributions in range it stops at the farthest cells and says so. It
 * never invents an object: a procedural key is planned afresh from the pin and reported absent when the
 * planner places nothing there. Asking changes no counter it reports.
 */
final class ContentInspector {

    private static final Pattern PROCEDURAL = Pattern.compile("(.+)/g(\\d+)/(-?\\d+)\\.(-?\\d+)\\.(\\d+)");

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
     * @param activation what is held and why
     * @param states the durable record of every object that has begun
     * @param vessels the declared vessels, their bindings and which ships resolve
     * @param discoveries who has discovered which hidden object
     */
    record State(
            SectorLayout layout,
            LodPolicy lod,
            int radiusSectors,
            SpaceInterestManager interest,
            ContentInterest contentInterest,
            Optional<ObjectPlanner> planner,
            Optional<PlannedCells> cells,
            int pinnedGeneration,
            ActivationManager activation,
            ObjectStateTable states,
            VesselRegistry vessels,
            DiscoveryLedger discoveries) {
    }

    private ContentInspector() {
    }

    static SpaceSkyService.NearbyReport objectsNear(State state, ContentCatalog catalog, WorldPoint at,
            int radiusMetres, int limit, long tick, Visibility visibility) {
        if (limit < 1 || radiusMetres < 1) {
            return new SpaceSkyService.NearbyReport(List.of(), false);
        }
        boolean cellBudgetReached;
        Set<CelestialKey> told;
        ContentInterest.Stats stats = state.contentInterest().stats();
        try {
            // The verdict has to come from the same query a real sky uses, so it runs that query, with
            // the cache silent and the interest's own counters put back afterwards: asking a question must
            // not change any number the answer reports, nor leave cells behind.
            told = state.cells().map(cache -> cache.quietly(() -> told(state, at, tick, visibility)))
                    .orElseGet(() -> told(state, at, tick, visibility));
            cellBudgetReached = state.contentInterest().cellCapHits() > stats.cellCapHits();
        } finally {
            state.contentInterest().restoreStats(stats);
        }
        List<SpaceSkyService.NearbyObject> found = new ArrayList<>();
        ContentInterest.Scan scan = state.contentInterest().proceduralObjectsWithin(at, state.radiusSectors(),
                radiusMetres);
        for (SpaceObject object : scan.objects()) {
            consider(state, catalog, object, at, radiusMetres, told, cellBudgetReached,
                    visibility).ifPresent(found::add);
        }
        for (SpaceObject object : ObjectPlanner.curated(catalog)) {
            if (!catalog.isDisabled(object.type())) {
                consider(state, catalog, object, at, radiusMetres, told, cellBudgetReached,
                        visibility).ifPresent(found::add);
            }
        }
        for (TrackedVessel vessel : state.vessels().tracked()) {
            considerVessel(state, catalog, vessel, at, radiusMetres, told, visibility).ifPresent(found::add);
        }
        found.sort(Comparator.comparingDouble(SpaceSkyService.NearbyObject::distanceMetres)
                .thenComparing(object -> object.key().toString()));
        return new SpaceSkyService.NearbyReport(found.size() > limit ? found.subList(0, limit) : found,
                scan.budgetReached());
    }

    static List<String> inspect(State state, ContentCatalog catalog, CelestialKey key, WorldPoint from) {
        List<String> lines = new ArrayList<>();
        catalog.region(key).ifPresent(region -> describeRegion(catalog, region, from, lines));
        describeVessel(state, catalog, key, from, lines);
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

    /**
     * The object a key names, planned afresh and never invented: a curated object, or a procedural one at the
     * pinned generation whose cell really holds it.
     */
    static Optional<SpaceObject> find(State state, ContentCatalog catalog, CelestialKey key) {
        for (SpaceObject object : ObjectPlanner.curated(catalog)) {
            if (object.key().equals(key)) {
                return Optional.of(object);
            }
        }
        Matcher shape = PROCEDURAL.matcher(key.path());
        if (!shape.matches() || state.planner().isEmpty()) {
            return Optional.empty();
        }
        OptionalInt generation = asInt(shape.group(2));
        OptionalInt cellX = asInt(shape.group(3));
        OptionalInt cellZ = asInt(shape.group(4));
        if (generation.isEmpty() || cellX.isEmpty() || cellZ.isEmpty()
                || generation.getAsInt() != state.pinnedGeneration()) {
            return Optional.empty();
        }
        CelestialKey distributionKey = new CelestialKey(key.namespace(), shape.group(1));
        return catalog.distributions().stream().filter(candidate -> candidate.key().equals(distributionKey))
                .findFirst().flatMap(distribution -> state.planner().orElseThrow()
                        .planCell(distribution, cellX.getAsInt(), cellZ.getAsInt()).stream()
                        .filter(candidate -> candidate.key().equals(key)).findFirst());
    }

    private static Set<CelestialKey> told(State state, WorldPoint at, long tick, Visibility visibility) {
        Set<CelestialKey> told = new HashSet<>();
        SpaceResult<InterestSet> sky = state.interest().project(at, state.radiusSectors(), tick, visibility);
        if (sky.isAvailable()) {
            for (CelestialProjection body : sky.orElseThrow().bodies()) {
                told.add(body.key());
            }
        }
        return told;
    }

    private static Optional<SpaceSkyService.NearbyObject> consider(State state, ContentCatalog catalog,
            SpaceObject object, WorldPoint at, int radiusMetres, Set<CelestialKey> told, boolean cellBudgetReached,
            Visibility visibility) {
        double distance = object.position().distanceTo(at);
        // An object exactly at the position is listed: the sky tells it from there, and a listing that left it out
        // would disagree with what is sent.
        if (distance > radiusMetres) {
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
        } else if (object.contentClass() == ContentClass.ANOMALY && !visibility.discovered(object.key())) {
            // A console has discovered nothing, which is the only honest thing a position alone can be: an anomaly is
            // told to a player who entered its field, and to no one else. A player running the command is judged as
            // themselves.
            note = origin + "hidden: told only to a player who has entered its field";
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

    /** A vessel the sky would tell, listed with its binding. */
    private static Optional<SpaceSkyService.NearbyObject> considerVessel(State state, ContentCatalog catalog,
            TrackedVessel vessel, WorldPoint at, int radiusMetres, Set<CelestialKey> told, Visibility visibility) {
        double distance = vessel.pose().centre().distanceTo(at);
        if (distance > radiusMetres) {
            return Optional.empty();
        }
        double angular = Math.atan2(vessel.pose().radiusMetres(), distance);
        Optional<SpaceLod> level = state.lod().lodFor(angular);
        String bound = "tracked, bound to " + vessel.ship() + "; ";
        String note;
        if (told.contains(vessel.key())) {
            note = bound + "told to this observer";
        } else if (visibility.aboard().filter(vessel.ship()::equals).isPresent()) {
            note = bound + "not told: you are aboard it, and a ship is never shown to its own crew";
        } else if (distance > catalog.limits().nakedEyeRangeMetres()) {
            note = bound + "not told: beyond the naked-eye range of " + catalog.limits().nakedEyeRangeMetres() + " m";
        } else if (level.isEmpty()) {
            note = bound + "not told: below the visibility floor of " + state.lod().minVisibleAngularRadiusRadians()
                    + " rad";
        } else {
            note = bound + "not told: cut by the per-observer cap of " + catalog.limits().projectedPerObserver();
        }
        return Optional.of(new SpaceSkyService.NearbyObject(vessel.key(), "vessel", distance, angular, level,
                told.contains(vessel.key()), note));
    }

    /** What the server knows about a vessel key: whether it is declared, what it is bound to, and where that is. */
    private static void describeVessel(State state, ContentCatalog catalog, CelestialKey key, WorldPoint from,
            List<String> lines) {
        Optional<VesselRegistry.VesselStatus> status = state.vessels().status().stream()
                .filter(line -> line.vessel().equals(key)).findFirst();
        if (status.isEmpty()) {
            return;
        }
        VesselRegistry.VesselStatus line = status.get();
        lines.add(String.format(Locale.ROOT, "vessel %s: %s, look %s, naked-eye range %d m", key,
                line.declared() ? "declared" : "NOT DECLARED (a binding left over from an earlier pack)",
                catalog.vessel(key).map(declaration -> declaration.appearance().id()).orElse("none"),
                catalog.limits().nakedEyeRangeMetres()));
        if (line.ship().isEmpty()) {
            lines.add("  bound to no ship: bind one with `space vessels bind`");
        } else if (line.pose().isEmpty()) {
            lines.add("  bound to " + line.ship().get() + ", which does not resolve: not loaded, destroyed, in "
                    + "another dimension or outside the envelope; the binding is kept");
        } else {
            WorldPoint centre = line.pose().get().centre();
            lines.add(String.format(Locale.ROOT, "  bound to %s, which resolves at (%.1f, %.1f, %.1f), extent radius "
                    + "%.1f m, %.1f m from you", line.ship().get(), centre.x(), centre.y(), centre.z(),
                    line.pose().get().radiusMetres(), centre.distanceTo(from)));
        }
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
        if (object.contentClass() == ContentClass.ANOMALY) {
            describeAnomaly(state, object, lines);
            return;
        }
        Optional<ActivationSnapshot.EntryView> held = state.activation().snapshot().entries().stream()
                .filter(entry -> entry.key().equals(object.key())).findFirst();
        lines.add("  activation: " + held.map(entry -> entry.state() + " (" + entry.cause() + ") since tick "
                + entry.sinceTick() + ", " + entry.chunks() + " chunks: " + entry.detail())
                .orElse("DISTANT: nothing near it"));
        describeChests(state, object, lines);
        Optional<ObjectState> record = state.states().get(object.key());
        lines.add(record.map(saved -> String.format(Locale.ROOT,
                "  record: %s%s, built at radius %d m, seed %d, centre block (%d, %d, %d)",
                saved.realized() ? "realized" : "begun, not finished", saved.modified() ? ", modified by a player" : "",
                saved.radiusMetres(), saved.seed(), saved.centreX(), saved.centreY(), saved.centreZ()))
                .orElse("  record: none, realization has not begun"));
    }

    /** An anomaly is not blocks: its field, its push and who has discovered it, not an activation or a record. */
    private static void describeAnomaly(State state, SpaceObject anomaly, List<String> lines) {
        WorldVector push = IonCurrent.direction(anomaly.seed());
        lines.add(String.format(Locale.ROOT, "  field: radius %d m, pushes weightless players at %.2f m/s^2 along "
                + "(%.3f, 0, %.3f), a pure function of its seed", anomaly.radiusMetres(),
                IonCurrent.STRENGTH_METRES_PER_SECOND_SQUARED, push.x(), push.z()));
        long discoverers = state.discoveries().snapshot().stream()
                .filter(discovery -> discovery.object().equals(anomaly.key())).count();
        lines.add("  hidden until a player enters its field; discovered by " + discoverers + " player(s)");
    }

    /** Where a derelict's chests are and what each holds, at the geometry the object is, or will be, built at. */
    private static void describeChests(State state, SpaceObject planned, List<String> lines) {
        if (planned.contentClass() != ContentClass.DERELICT) {
            return;
        }
        if (!state.states().durable()) {
            lines.add("  chests: none are placed while space-objects.dat cannot be used, because the loot would be "
                    + "new on every boot");
            return;
        }
        SpaceObject built = state.states().effective(planned);
        Optional<String> cannotBuild = Blueprints.refusal(built.contentClass(), built.radiusMetres());
        if (cannotBuild.isPresent()) {
            lines.add("  chests: none, the object cannot be built (" + cannotBuild.get() + ")");
            return;
        }
        if (!(Blueprints.of(built.contentClass(), built.key(), built.seed(), built.radiusMetres())
                instanceof DerelictBlueprint wreck)) {
            return;
        }
        int centreX = (int) Math.floor(built.position().x());
        int centreY = (int) Math.floor(built.position().y());
        int centreZ = (int) Math.floor(built.position().z());
        for (DerelictBlueprint.Chest chest : wreck.chests()) {
            StringBuilder stacks = new StringBuilder();
            for (LootStack stack : chest.stacks()) {
                stacks.append(stacks.length() == 0 ? "" : ", ").append(stack.count()).append(" x ")
                        .append(stack.itemId());
            }
            lines.add(String.format(Locale.ROOT, "  chest at (%d, %d, %d): %d stacks: %s", centreX + chest.dx(),
                    centreY + chest.dy(), centreZ + chest.dz(), chest.stacks().size(), stacks));
        }
    }

    private static OptionalInt asInt(String digits) {
        try {
            return OptionalInt.of(Integer.parseInt(digits));
        } catch (NumberFormatException tooLarge) {
            return OptionalInt.empty();
        }
    }

    private static void describeProcedural(State state, ContentCatalog catalog, CelestialKey key, Matcher shape,
            WorldPoint from, List<String> lines) {
        OptionalInt generationNumber = asInt(shape.group(2));
        OptionalInt cellX = asInt(shape.group(3));
        OptionalInt cellZ = asInt(shape.group(4));
        if (generationNumber.isEmpty() || cellX.isEmpty() || cellZ.isEmpty()) {
            lines.add("object " + key + ": a number in it is out of range, so it names nothing");
            return;
        }
        int generation = generationNumber.getAsInt();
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
        int cx = cellX.getAsInt();
        int cz = cellZ.getAsInt();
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
