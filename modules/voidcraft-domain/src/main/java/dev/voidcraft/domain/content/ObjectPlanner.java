package dev.voidcraft.domain.content;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ContentRandom;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.CuratedObject;
import dev.voidcraft.model.content.DiscRegion;
import dev.voidcraft.model.content.Distribution;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.content.SpaceObject;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.SpaceResult;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Placement generations G1 and G2: the pure function from a world's pinned seed, a distribution and a cell to
 * the objects in that cell (ADR-0109 D2, D4, ADR-0113). The two differ only in the band the objects' heights are
 * drawn over.
 *
 * <p>Nothing here is stored and nothing accumulates, so a restarted server, a second server and a
 * reconnecting client agree on every object exactly. Existence is a threshold on one hash stream and
 * position, radius and seed come from independent ones, so changing density only adds or removes
 * objects: no survivor moves or is renamed.
 *
 * <p>The algorithm is pinned by {@code ContentRandomTest} and {@code ObjectPlannerTest}. Changing what
 * it produces is a new {@link ObjectGeneration}, not an edit to this class.
 *
 * <p>Thread ownership: stateless apart from its construction arguments, so any thread.
 */
public final class ObjectPlanner {

    private final long spaceSeed;
    private final int generation;
    private final ContentCatalog catalog;

    private ObjectPlanner(long spaceSeed, int generation, ContentCatalog catalog) {
        this.spaceSeed = spaceSeed;
        this.generation = generation;
        this.catalog = catalog;
    }

    /**
     * A planner for one world.
     *
     * @param spaceSeed the world's pinned space seed
     * @param generation the generation the world is pinned to
     * @param catalog the admitted content
     * @return the planner, or {@link SpaceFaultCode#GENERATION_UNSUPPORTED} when this build does not
     *     implement that generation
     */
    public static SpaceResult<ObjectPlanner> create(long spaceSeed, int generation, ContentCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog");
        if (!ObjectGeneration.isSupported(generation)) {
            return SpaceResult.unavailable(SpaceFaultCode.GENERATION_UNSUPPORTED,
                    "generation " + generation + ", this build implements " + ObjectGeneration.G1 + " and "
                            + ObjectGeneration.G2);
        }
        SlabBand expected = SlabBand.forGeneration(generation).orElseThrow();
        if (!catalog.band().equals(expected)) {
            throw new IllegalArgumentException("the catalog was admitted under " + catalog.band().describe()
                    + ", but generation " + generation + " places in " + expected.describe());
        }
        return SpaceResult.of(new ObjectPlanner(spaceSeed, generation, catalog));
    }

    /**
     * The objects one cell of one distribution holds, in ascending slot order.
     *
     * <p>A disabled type, a multiplier of zero, and a distribution this planner's catalog does not hold
     * all plan nothing. An object whose centre falls outside its region's disc is not returned.
     *
     * @param distribution the distribution
     * @param cx the cell's index on the x axis
     * @param cz the cell's index on the z axis
     * @return at most {@code slots} objects
     */
    public List<SpaceObject> planCell(Distribution distribution, int cx, int cz) {
        Objects.requireNonNull(distribution, "distribution");
        int multiplier = catalog.densityMultiplierPermille();
        if (multiplier == 0 || catalog.isDisabled(distribution.type())) {
            return List.of();
        }
        Optional<DiscRegion> region = catalog.region(distribution.region());
        Optional<ContentType> type = catalog.type(distribution.type());
        if (region.isEmpty() || type.isEmpty()) {
            return List.of();
        }
        double perSlot = Math.min(1.0,
                distribution.densityMilli() * (double) multiplier / 1_000_000.0 / distribution.slots());
        SlabBand band = catalog.band();
        long minRadius = type.get().minRadiusMetres();
        long maxRadius = type.get().maxRadiusMetres();
        List<SpaceObject> objects = new ArrayList<>(distribution.slots());
        for (int slot = 0; slot < distribution.slots(); slot++) {
            if (!(ContentRandom.unit(draw(distribution, cx, cz, slot, ContentRandom.EXISTS)) < perSlot)) {
                continue;
            }
            long x = (long) cx * Distribution.CELL_METRES
                    + (long) Math.floor(ContentRandom.unit(draw(distribution, cx, cz, slot, ContentRandom.X))
                            * Distribution.CELL_METRES);
            long z = (long) cz * Distribution.CELL_METRES
                    + (long) Math.floor(ContentRandom.unit(draw(distribution, cx, cz, slot, ContentRandom.Z))
                            * Distribution.CELL_METRES);
            long dx = x - region.get().centreX();
            long dz = z - region.get().centreZ();
            long radiusOfRegion = region.get().radiusMetres();
            if (dx * dx + dz * dz > radiusOfRegion * radiusOfRegion) {
                continue;
            }
            // StrictMath, not Math: Math.pow may differ by an ulp between JVMs, and a rounded radius
            // that differs by one metre is a different object.
            double spread = StrictMath.pow((double) maxRadius / (double) minRadius,
                    ContentRandom.unit(draw(distribution, cx, cz, slot, ContentRandom.RADIUS)));
            long radius = Math.max(minRadius, Math.min(maxRadius, Math.round(minRadius * spread)));
            long lowestY = band.lowestCentreY(radius);
            long highestY = band.highestCentreY(radius);
            long y = lowestY + (long) Math.floor(ContentRandom.unit(draw(distribution, cx, cz, slot, ContentRandom.Y))
                    * (highestY - lowestY + 1));
            objects.add(new SpaceObject(
                    objectKey(distribution, cx, cz, slot),
                    distribution.type(),
                    type.get().contentClass(),
                    new WorldPoint(x + 0.5, y + 0.5, z + 0.5),
                    radius,
                    draw(distribution, cx, cz, slot, ContentRandom.SEED),
                    generation));
        }
        return List.copyOf(objects);
    }

    /**
     * The catalog's curated objects as space objects.
     *
     * @return one object per curated entry, in the catalog's order
     */
    public List<SpaceObject> curated() {
        return curated(catalog);
    }

    /**
     * Curated objects, which need no generation and so no planner: an author chose their identity.
     * This is what keeps them present when a world is pinned to a generation this build lacks.
     *
     * @param catalog the admitted content
     * @return one object per curated entry, in the catalog's order, each centred half a metre into its
     *     block and carrying generation 0
     */
    public static List<SpaceObject> curated(ContentCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog");
        List<SpaceObject> objects = new ArrayList<>(catalog.curated().size());
        for (CuratedObject curated : catalog.curated()) {
            ContentType type = catalog.type(curated.type()).orElseThrow();
            objects.add(new SpaceObject(
                    curated.key(),
                    curated.type(),
                    type.contentClass(),
                    new WorldPoint(curated.x() + 0.5, curated.y() + 0.5, curated.z() + 0.5),
                    curated.radiusMetres(),
                    ContentRandom.mix(ContentRandom.fnv1a(curated.key().toString())),
                    0));
        }
        return List.copyOf(objects);
    }

    /**
     * The cell index containing a world coordinate.
     *
     * @param coordinateMetres a world {@code x} or {@code z}
     * @return the index, flooring towards negative infinity
     */
    public static int cellIndex(double coordinateMetres) {
        return (int) Math.floorDiv((long) Math.floor(coordinateMetres), (long) Distribution.CELL_METRES);
    }

    /** @return the generation this planner implements */
    public int generation() {
        return generation;
    }

    /** @return the pinned space seed this planner draws from */
    public long spaceSeed() {
        return spaceSeed;
    }

    private long draw(Distribution distribution, int cx, int cz, int slot, int stream) {
        return ContentRandom.hash(spaceSeed, generation, distribution.salt(), cx, cz, slot, stream);
    }

    private CelestialKey objectKey(Distribution distribution, int cx, int cz, int slot) {
        return new CelestialKey(distribution.key().namespace(),
                distribution.key().path() + "/g" + generation + "/" + cx + "." + cz + "." + slot);
    }
}
