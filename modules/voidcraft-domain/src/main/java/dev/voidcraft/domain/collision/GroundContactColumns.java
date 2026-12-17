package dev.voidcraft.domain.collision;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #651 (B4): the measured columns of one ship-against-terrain contact, for {@link ContactPatch#capture}.
 *
 * <p>A2's witness names one point and one cell. The footprint is measured, not assumed: the witnessed exterior cell
 * and the eight cells beside it on the contact plane are each clipped against the facing terrain
 * ({@link ContactFootprint#measure}) with both resident collision shapes during the first layer of compression.
 * Full cubes sharing a layer are clipped at the same pose. Disjoint pieces keep separate terrain paths but
 * contribute a single area-weighted hull column. Partial shapes retain the individual shape measurement.
 * A neighbour that is empty, not exterior to the ground, or that meets no ground contributes nothing, so a
 * one-cell nacelle tip gets one column and a flat keel up to nine. Unread or unloaded cells contribute nothing; a
 * contact with no column is not planned.
 */
@CalledOn(ThreadRole.GAME)
public final class GroundContactColumns {
    /** The physics step the compression pose is advanced by (VS steps at 60 Hz). */
    public static final double STEP_SECONDS = 1.0 / 60;
    /** The world frame terrain cells are measured in: model coordinates are world coordinates. */
    private static final ModelPoint ORIGIN = ModelPoint.ORIGIN;

    private final CollisionMaterialPort material;

    public GroundContactColumns(CollisionMaterialPort material) {
        this.material = Objects.requireNonNull(material, "material");
    }

    /**
     * Measure the columns of one terrain contact.
     *
     * @param witness the validated witness the episode opened on; its target B must be terrain
     * @return the columns, empty when none could be measured
     */
    public List<ContactPatch.Column> measure(CollisionWitness witness) {
        return footprint(witness).columns();
    }

    record Footprint(List<ContactPatch.Column> columns, Map<BlockCell, List<ContactPatch.Column>> tiles,
            Map<BlockCell, CollisionWitness> sources) {
        static final Footprint EMPTY = new Footprint(List.of(), Map.of(), Map.of());

        List<ContactPatch.Column> terrain(List<ContactPatch.Column> admitted) {
            if (tiles.isEmpty()) { return admitted; }
            var result = new ArrayList<ContactPatch.Column>();
            for (var column : admitted) {
                var parts = tiles.get(column.exterior());
                if (parts == null) { result.add(column); } else { result.addAll(parts); }
            }
            return result;
        }
    }

    // The energy witness sets one shared load. Other revalidated anchors can support it at
    // separate points. Only use them where a common inward direction represents the same face.
    Footprint opening(CollisionWitness primary, List<CollisionWitness> wave) {
        var first = footprint(primary);
        if (wave.size() < 2 || first.columns().isEmpty()) { return first; }
        var main = primary.bodyA();
        var hull = new ArrayList<>(first.columns());
        var tiles = new HashMap<>(first.tiles());
        var sources = new HashMap<BlockCell, CollisionWitness>();
        var occupied = new HashSet<BlockCell>();
        var direction = main.contactFrame().toModel(primary.normal());
        for (var hit : wave) {
            var body = hit.bodyA();
            // The original sweep may precede this step. Require identical response samples,
            // including motion, mass, frame, actuator generation, callback and participant.
            double alignment = body.normal().dot(main.normal());
            if (alignment < 1 - CollisionSweep.EPSILON || !(hit.bodyB() instanceof CollisionWitness.Terrain)
                    || !body.after().equals(main.after())
                    || !body.beforeResponse().equals(main.beforeResponse())
                    || hull.stream().anyMatch(c -> c.exterior().equals(body.cell()))) {
                continue;
            }
            var extra = footprint(hit, 0);
            if (extra.columns().isEmpty()) { continue; }
            var part = extra.columns().get(0);
            var local = body.contactFrame().toModel(part.centroid());
            var point = main.contactFrame().toWorld(local);
            if (point.minus(primary.point()).length() > ContactPatch.MAX_RADIUS_METRES) { continue; }
            var column = new ContactPatch.Column(body.cell(), point, part.areaSquareMetres(),
                    part.depthMetres() * Math.min(1, alignment), part.firstFraction());
            // Keep the patch path invariant before passing it to the shared planner. One
            // auxiliary anchor cannot invalidate the primary by crossing its backing.
            try {
                if (occupied.isEmpty()) {
                    for (var bearing : hull) {
                        var start = main.contactFrame().toModel(bearing.centroid());
                        for (var span : ContactPatch.trace(bearing, start, direction)) { occupied.add(span.cell()); }
                    }
                }
                var start = main.contactFrame().toModel(point);
                var path = ContactPatch.trace(column, start, direction);
                if (path.stream().anyMatch(span -> occupied.contains(span.cell()))) { continue; }
                for (var span : path) { occupied.add(span.cell()); }
            } catch (IllegalArgumentException invalid) {
                return first;
            }
            hull.add(column);
            tiles.put(body.cell(), extra.tiles().getOrDefault(body.cell(), List.of(part)));
            sources.put(body.cell(), hit);
        }
        return new Footprint(List.copyOf(hull), Map.copyOf(tiles), Map.copyOf(sources));
    }

    Footprint footprint(CollisionWitness witness) {
        return footprint(witness, 1);
    }

    private Footprint footprint(CollisionWitness witness, int radius) {
        if (!(witness.bodyB() instanceof CollisionWitness.Terrain target)) {
            return Footprint.EMPTY;
        }
        CollisionWitness.Body body = witness.bodyA();
        ShipHandle ship = body.before().kinematics().ship();
        ShipFrame first = body.contactFrame();
        if (!first.isUnitScale()) {
            return Footprint.EMPTY;
        }
        boolean supported = body.preContactPointVelocity().dot(witness.normal()) == 0
                && body.preContactPointVelocity().length() > 0 && SlideMeasure.of(witness).normalForceNewtons() > 0;
        WorldVector travel = supported ? WorldVector.ZERO : body.preContactPointVelocity().scaled(STEP_SECONDS);
        ShipFrame compressed = new ShipFrame(first.dimension(), first.modelAnchor(),
                first.worldAnchor().plus(travel), first.rotation(), first.scale());
        ShipFrame world = new ShipFrame(first.dimension(), ORIGIN, new WorldPoint(0, 0, 0), Rotation.IDENTITY, 1);
        double length = body.normal().length();
        if (!(length > 0.5)) {
            return Footprint.EMPTY;
        }
        var inward = body.normal().scaled(1 / length);
        int axis = dominant(inward);
        List<ContactPatch.Column> columns = new ArrayList<>();
        var half = extent(first);
        var tiles = new HashMap<BlockCell, List<ContactPatch.Column>>();
        BlockCell witnessed = body.cell();
        ModelVector toPoint = body.point().minus(witnessed.cornerInModel());
        for (int a = -radius; a <= radius; a++) {
            for (int b = -radius; b <= radius; b++) {
                BlockCell cell = lateral(witnessed, axis, a, b);
                ModelPoint plane = cell.cornerInModel().plus(clamp(toPoint));
                var source = material.hullMaterial(ship, cell).value().filter(CollisionMaterialPort.Sample::contact);
                if (source.isEmpty()) { continue; }
                if (!supported && full(source.get()) && tiled(half, first, compressed, world, cell, plane,
                        inward, witness, target.cell(), columns, tiles)) {
                    continue;
                }
                column(source.get(), first, compressed, world, cell, plane, inward, witness.stepFraction(),
                        supported).ifPresent(columns::add);
            }
        }
        if (columns.stream().noneMatch(c -> c.exterior().equals(witnessed))) {
            // An overturned hull first bears on an edge or a vertex. Clipping through that
            // extremum gives zero area even after a translation. A fast hull can also have
            // passed the entire first world cell by the end of the step. Intersect the actual
            // two witnessed shapes part way into compression, inside that first voxel.
            double distance = travel.length();
            if (distance > 0) {
                double share = Math.min(1, 0.5 / distance);
                var offset = travel.scaled(share);
                double depth = -first.toWorld(inward).dot(offset);
                if (depth > 0) {
                    var pose = new ShipFrame(first.dimension(), first.modelAnchor(),
                            first.worldAnchor().plus(offset), first.rotation(), first.scale());
                    var middle = witnessed.cornerInModel().plus(clamp(toPoint.plus(inward.scaled(depth / 2))));
                    material.hullMaterial(ship, witnessed).value().filter(CollisionMaterialPort.Sample::contact)
                            .flatMap(hull -> clip(hull, first, pose, world, witnessed, middle, inward,
                                    witness.stepFraction(), List.of(target.cell()), false))
                            .ifPresent(c -> columns.add(0, c));
                }
            }
        }
        // A reduced page budget must keep the cell that binds this patch to the witness.
        columns.sort(java.util.Comparator.comparing(c -> !c.exterior().equals(witnessed)));
        return new Footprint(List.copyOf(columns), Map.copyOf(tiles), Map.of());
    }

    private static WorldVector extent(ShipFrame frame) {
        var x = frame.toWorld(new ModelVector(1, 0, 0));
        var y = frame.toWorld(new ModelVector(0, 1, 0));
        var z = frame.toWorld(new ModelVector(0, 0, 1));
        return new WorldVector(Math.abs(x.x()) + Math.abs(y.x()) + Math.abs(z.x()),
                Math.abs(x.y()) + Math.abs(y.y()) + Math.abs(z.y()),
                Math.abs(x.z()) + Math.abs(y.z()) + Math.abs(z.z())).scaled(.5);
    }

    // A single keel cell may bear on several world cells. Clip full, coplanar tiles at one instant.
    // The hull planner must see each exterior only once. Preserve the actual subareas for excavation.
    private boolean tiled(WorldVector half, ShipFrame first, ShipFrame compressed, ShipFrame world, BlockCell cell,
            ModelPoint plane, ModelVector inward, CollisionWitness witness, BlockCell ground,
            List<ContactPatch.Column> columns, Map<BlockCell, List<ContactPatch.Column>> tiles) {
        var normal = witness.normal();
        int axis = dominant(world.toModel(normal));
        var cut = ContactFootprint.section(first, new ContactFootprint.Shape(compressed, cell,
                BlockCollisionBox.FULL_CELL), new ContactFootprint.Shape(world, ground, BlockCollisionBox.FULL_CELL),
                plane, inward);
        if (cut.isEmpty()) { return false; }
        var section = cut.get();
        var centre = section.hull().frame().toWorld(cell.centreInModel());
        var grid = grid(centre);
        var base = switch (axis) {
            case 0 -> new BlockCell(ground.x(), grid.y(), grid.z());
            case 1 -> new BlockCell(grid.x(), ground.y(), grid.z());
            default -> new BlockCell(grid.x(), grid.y(), ground.z());
        };
        var parts = new ArrayList<ContactPatch.Column>();
        // Even a rotated unit cube fits within sqrt(3)/2 metres of its centre in every axis.
        for (int a = -1; a <= 1; a++) {
            for (int b = -1; b <= 1; b++) {
                var tile = lateral(base, axis, a, b);
                if (tile.x() >= centre.x() + half.x() || tile.x() + 1.0 <= centre.x() - half.x()
                        || tile.y() >= centre.y() + half.y() || tile.y() + 1.0 <= centre.y() - half.y()
                        || tile.z() >= centre.z() + half.z() || tile.z() + 1.0 <= centre.z() - half.z()) {
                    continue;
                }
                var shape = new ContactFootprint.Shape(world, tile, BlockCollisionBox.FULL_CELL);
                var part = section.clip(first, shape, plane, inward, witness.stepFraction());
                if (part.isEmpty()) { continue; }
                var read = material.terrainMaterial(first.dimension(), tile).value();
                if (read.isEmpty() || !read.get().contact()) { continue; }
                if (!full(read.get())) { return false; }
                parts.add(part.get());
            }
        }
        if (parts.isEmpty()) { return false; }
        var firstPart = parts.get(0);
        if (parts.size() == 1) {
            columns.add(firstPart);
            return true;
        }
        double area = 0;
        double volume = 0;
        var offset = WorldVector.ZERO;
        for (var part : parts) {
            double weight = part.areaSquareMetres();
            area += weight;
            volume += weight * part.depthMetres();
            offset = offset.plus(part.centroid().minus(firstPart.centroid()).scaled(weight));
        }
        var at = firstPart.centroid().plus(offset.scaled(1 / area));
        columns.add(new ContactPatch.Column(cell, at, area, volume / area, witness.stepFraction()));
        tiles.put(cell, List.copyOf(parts));
        return true;
    }

    private static boolean full(CollisionMaterialPort.Sample sample) {
        return sample.contact() && sample.shape().size() == 1
                && sample.shape().get(0).equals(BlockCollisionBox.FULL_CELL);
    }

    private Optional<ContactPatch.Column> column(CollisionMaterialPort.Sample hull, ShipFrame first,
            ShipFrame compressed, ShipFrame world, BlockCell cell, ModelPoint plane, ModelVector inward,
            double fraction, boolean supported) {
        // Use the facing voxel even when the projected end point is many layers underground.
        WorldVector outward = first.toWorld(inward).scaled(-1);
        WorldPoint atFirst = first.toWorld(plane).plus(outward.scaled(0.5));
        WorldPoint atInterface = ContactFootprint.alongSurface(first, compressed, plane, outward);
        // Project the cell centre onto the facing plane. A pitched neighbour can
        // otherwise inherit a witness on the far side of a grid edge.
        var offset = first.toWorld(cell.centreInModel()).minus(first.toWorld(plane));
        var facing = atFirst.plus(offset.minus(outward.scaled(offset.dot(outward))));
        return clip(hull, first, compressed, world, cell, plane, inward, fraction,
                List.of(grid(facing), grid(atInterface)), supported);
    }

    private static BlockCell grid(WorldPoint point) {
        return new BlockCell((int) Math.floor(point.x()), (int) Math.floor(point.y()), (int) Math.floor(point.z()));
    }

    private Optional<ContactPatch.Column> clip(CollisionMaterialPort.Sample hull, ShipFrame first, ShipFrame compressed,
            ShipFrame world, BlockCell cell, ModelPoint plane, ModelVector inward,
            double fraction, List<BlockCell> candidates, boolean supported) {
        ContactPatch.Column best = null;
        BlockCell previous = null;
        for (BlockCell ground : candidates) {
            if (ground.equals(previous)) { continue; }
            previous = ground;
            var terrain = material.terrainMaterial(first.dimension(), ground).value()
                    .filter(CollisionMaterialPort.Sample::contact);
            if (terrain.isEmpty()) {
                continue;
            }
            for (BlockCollisionBox hullBox : hull.shape()) {
                for (BlockCollisionBox groundBox : terrain.get().shape()) {
                    var measured = ContactFootprint.entry(first,
                            new ContactFootprint.Shape(compressed, cell, hullBox),
                            new ContactFootprint.Shape(world, ground, groundBox), plane, inward, fraction,
                            supported);
                    if (measured.isPresent() && (best == null
                            || measured.get().areaSquareMetres() > best.areaSquareMetres())) {
                        best = measured.get();
                    }
                }
            }
        }
        return Optional.ofNullable(best);
    }

    private static int dominant(ModelVector v) {
        double x = Math.abs(v.x());
        double y = Math.abs(v.y());
        double z = Math.abs(v.z());
        return x >= y && x >= z ? 0 : y >= z ? 1 : 2;
    }

    private static BlockCell lateral(BlockCell cell, int axis, int a, int b) {
        return switch (axis) {
            case 0 -> cell.offset(0, a, b);
            case 1 -> cell.offset(a, 0, b);
            default -> cell.offset(a, b, 0);
        };
    }

    private static ModelVector clamp(ModelVector v) {
        return new ModelVector(Math.min(1, Math.max(0, v.x())), Math.min(1, Math.max(0, v.y())),
                Math.min(1, Math.max(0, v.z())));
    }
}
