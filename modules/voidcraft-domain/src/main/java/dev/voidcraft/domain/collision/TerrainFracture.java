package dev.voidcraft.domain.collision;

import dev.voidcraft.domain.damage.MechanicalMaterialCatalog;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog.Deformable;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.collision.CollisionCaps;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** World side of one measured ground contact. No independent credit and no work after separation. */
@CalledOn(ThreadRole.GAME)
public final class TerrainFracture {
    /** Capture the exact resident state at P7. A refusal stops the entire ray, including its backing. */
    public interface World {
        Optional<Edit> prepare(DimensionKey dimension, BlockCell cell, CollisionMaterialPort.Sample expected);
    }

    /** Compare state, recheck policy and remove one block without loot. Never valid beyond this tick. */
    public interface Edit {
        @CalledIn(TickPhase.P8_COMMIT)
        boolean remove();
    }

    record Cell(Edit edit, long cost) { }

    record Plan(List<List<Cell>> paths, long joules) {
        static final Plan NONE = new Plan(List.of(), 0);

        long commit() {
            long spent = 0;
            for (var path : paths) {
                for (var cell : path) {
                    if (!cell.edit().remove()) { break; }
                    spent += cell.cost();
                }
            }
            return spent;
        }
    }

    // No inventory, machinery, portals, custom block hooks, or blocks with unusually large update costs.
    private static final java.util.Set<String> STRATA = java.util.Set.of(
            "stone", "deepslate", "granite", "diorite", "andesite", "tuff", "calcite", "dripstone_block",
            "dirt", "coarse_dirt", "grass_block", "podzol", "clay", "sand", "red_sand", "gravel", "sandstone",
            "red_sandstone", "terracotta", "snow_block", "packed_ice", "blue_ice", "basalt", "blackstone",
            "oak_leaves", "spruce_leaves", "birch_leaves", "jungle_leaves", "acacia_leaves", "dark_oak_leaves",
            "mangrove_leaves", "cherry_leaves", "azalea_leaves", "flowering_azalea_leaves");

    private final CollisionMaterialPort materials;
    private final MechanicalMaterialCatalog catalog;
    private final World world;

    public TerrainFracture(CollisionMaterialPort materials, MechanicalMaterialCatalog catalog, World world) {
        this.materials = Objects.requireNonNull(materials);
        this.catalog = Objects.requireNonNull(catalog);
        this.world = Objects.requireNonNull(world);
    }

    /** Each footprint centroid sweeps its pre-response velocity for the same step as GroundContactColumns.
     * With up to 16 columns, each covering at most nine tiles, at most 144 * (4 + ceil(sqrt(3) * 5)) cells
     * can intersect. Charge full cells. Never let a grazing contact discount the cost of a whole block.
     */
    Plan plan(ContactPatch patch, CollisionWitness witness, long available, int limit,
            GroundContactColumns.Footprint footprint) {
        if (available <= 0 || !patch.episode().terrain()) { return Plan.NONE; }
        var primaryVelocity = witness.bodyA().preContactPointVelocity();
        var claimed = new HashSet<BlockCell>();
        var paths = new ArrayList<List<Cell>>();
        long total = 0;
        var dimension = witness.dimension();
        // Start at the leading edge. Otherwise a trailing centroid claims the leading one's
        // start cell and stops its ray before it can reach fresh ground, but only for one sign of slip.
        var columns = new ArrayList<>(footprint.terrain(patch.columns()));
        columns.sort(java.util.Comparator.comparingDouble(column ->
                -column.centroid().minus(witness.point()).dot(primaryVelocity)));
        for (var column : columns) {
            var hit = footprint.sources().getOrDefault(column.exterior(), witness);
            var velocity = hit.bodyA().preContactPointVelocity();
            double speed = velocity.length();
            if (!(speed > 0 && speed <= CollisionCaps.SPEED_CEILING) || velocity.dot(hit.normal()) > 0
                    || velocity.dot(hit.normal()) == 0 && (!patch.scrape()
                    || !(SlideMeasure.of(hit).normalForceNewtons() > 0))) { continue; }
            var direction = new ModelVector(velocity.x(), velocity.y(), velocity.z()).scaled(1 / speed);
            double travel = speed * GroundContactColumns.STEP_SECONDS;
            var source = materials.hullMaterial(patch.target(), column.exterior()).value();
            if (source.isEmpty() || !(catalog.resolve(source.get(), false) instanceof Deformable hull)) {
                continue;
            }
            var at = column.centroid();
            if (patch.scrape() && velocity.dot(hit.normal()) == 0) {
                at = at.plus(hit.normal().scaled(-1e-7));
            }
            // A tilted hull touches at an edge. Its column centroid can still be on the
            // air side of the measured plane. Count that approach against the original
            // travel. Never skip air behind the plane or after entering the first solid.
            double approach = -velocity.dot(hit.normal()) / speed;
            double clearance = approach > 0 && !patch.scrape()
                    ? clearance(hit, at, direction, approach) : 0;
            var entry = new ModelPoint(at.x(), at.y(), at.z());
            var start = new BlockCell(inside(at.x(), direction.x()), inside(at.y(), direction.y()),
                    inside(at.z(), direction.z()));
            var ray = new ContactPatch.Column(start, at, column.areaSquareMetres(), travel, column.firstFraction());
            var path = new ContactPatch.Path(ray, entry, ContactPatch.trace(ray, entry, direction));
            var cuts = new ArrayList<Cell>();
            long load = (long) (available * (column.areaSquareMetres() / patch.areaSquareMetres()));
            long spent = 0;
            for (var span : path.spans()) {
                var cell = span.cell();
                if (claimed.size() >= limit || claimed.contains(cell)) { break; }
                var sample = materials.terrainMaterial(dimension, cell).value();
                if (cuts.isEmpty() && span.to() <= clearance + 1e-7 && sample.isPresent()
                        && !sample.get().contact() && sample.get().type().equals(BlockTypeId.AIR)) {
                    continue;
                }
                if (sample.isEmpty() || !sample.get().type().namespace().equals("minecraft")
                        || !STRATA.contains(sample.get().type().path())
                        || !(catalog.resolve(sample.get(), false) instanceof Deformable rock)
                        || sample.get().shape().stream().noneMatch(box -> path.intersects(span, direction, box))) {
                    break;
                }
                // The two faces share displacement inversely to their yield under the common pressure.
                var ground = rock.profile();
                long strength = patch.scrape() ? ground.shearYieldPa() : ground.impactYieldPa();
                long hullStrength = patch.scrape() ? hull.profile().shearYieldPa() : hull.profile().impactYieldPa();
                long cost = (patch.scrape() ? ground.shearWork() : ground.crushWork()).value();
                long share = (long) (load * ((double) hullStrength / (hullStrength + strength)));
                if (patch.pressurePa() < strength || cost > share - spent || cost > available - total) { break; }
                var edit = world.prepare(dimension, cell, sample.get());
                if (edit.isEmpty()) { break; }
                claimed.add(cell);
                cuts.add(new Cell(() -> materials.terrainMaterial(dimension, cell).value().equals(sample)
                        && edit.get().remove(), cost));
                spent += cost;
                total += cost;
            }
            if (!cuts.isEmpty()) { paths.add(List.copyOf(cuts)); }
        }
        return new Plan(List.copyOf(paths), total);
    }

    // SAT may return a rotated hull normal at a terrain edge. When the witness lies
    // on the corresponding voxel face, measure to that fixed face along the ray.
    // Keep the measured plane for partial shapes and ambiguous interior contacts.
    private static double clearance(CollisionWitness witness, WorldPoint at, ModelVector direction, double approach) {
        var point = witness.point();
        var n = witness.normal();
        double measured = at.minus(point).dot(n) / approach;
        if (!(witness.bodyB() instanceof CollisionWitness.Terrain terrain)) { return measured; }
        var cell = terrain.cell();
        if (Math.abs(n.x()) > Math.max(Math.abs(n.y()), Math.abs(n.z()))) {
            return toFace(point.x(), at.x(), direction.x(), n.x(), cell.x(), measured);
        }
        if (Math.abs(n.y()) > Math.max(Math.abs(n.x()), Math.abs(n.z()))) {
            return toFace(point.y(), at.y(), direction.y(), n.y(), cell.y(), measured);
        }
        if (Math.abs(n.z()) > Math.max(Math.abs(n.x()), Math.abs(n.y()))) {
            return toFace(point.z(), at.z(), direction.z(), n.z(), cell.z(), measured);
        }
        return measured;
    }

    static double toFace(double point, double at, double direction, double normal, int cell, double measured) {
        double face = normal > 0 ? cell + 1.0 : cell;
        return normal * direction < 0 && Math.abs(point - face) <= CollisionSweep.EPSILON
                ? (face - at) / direction : measured;
    }

    private static int inside(double at, double direction) {
        return (int) Math.floor(direction < 0 ? Math.nextDown(at) : at);
    }
}
