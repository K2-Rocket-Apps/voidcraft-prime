package dev.voidcraft.domain.collision;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Issue #669 (C2): the measured columns of one ship-against-ship contact on one of its two hulls, for
 * {@link ContactPatch#capture}. The same measurement {@link GroundContactColumns} makes against terrain, with the
 * other hull's resident cell in place of the world cell: the witnessed exterior cell of the target hull and the
 * eight cells beside it on the contact plane are each clipped against the other hull's facing cells
 * ({@link ContactFootprint#measure}), both with their own resident collision shapes. The target is advanced by the
 * pre-contact relative point velocity for up to one physics step, sampling inside the first bearing layer.
 * Each full cell clips against all occupied pieces of the opposing layer at the same instant.
 * Partial shapes use the original shape probes.
 * A neighbour that is empty, or that meets nothing of the other hull,
 * contributes nothing; unread or unloaded cells contribute nothing.
 */
@CalledOn(ThreadRole.GAME)
public final class ShipContactColumns {
    private final CollisionMaterialPort material;

    public ShipContactColumns(CollisionMaterialPort material) {
        this.material = Objects.requireNonNull(material, "material");
    }

    /**
     * Measure one hull's columns of a ship-against-ship contact.
     *
     * @param witness the validated witness the episode opened on; its B must be a ship
     * @param targetIsA whether to measure A's hull (pressed by B) or B's (pressed by A)
     * @return the columns, empty when none could be measured
     */
    public List<ContactPatch.Column> measure(CollisionWitness witness, boolean targetIsA) {
        if (!(witness.bodyB() instanceof CollisionWitness.Body b)) {
            return List.of();
        }
        CollisionWitness.Body a = witness.bodyA();
        CollisionWitness.Body target = targetIsA ? a : b;
        CollisionWitness.Body other = targetIsA ? b : a;
        ShipHandle targetShip = target.before().kinematics().ship();
        ShipHandle otherShip = other.before().kinematics().ship();
        ShipFrame first = target.contactFrame();
        ShipFrame otherFrame = other.contactFrame();
        if (!first.isUnitScale() || !otherFrame.isUnitScale()) {
            return List.of();
        }
        WorldVector travel = target.preContactPointVelocity().minus(other.preContactPointVelocity())
                .scaled(GroundContactColumns.STEP_SECONDS);
        ShipFrame compressed = new ShipFrame(first.dimension(), first.modelAnchor(),
                first.worldAnchor().plus(travel), first.rotation(), first.scale());
        // Normals point from B toward A: into A as given, into B reversed.
        ModelVector inward = targetIsA ? target.normal() : target.normal().scaled(-1);
        double length = inward.length();
        if (!(length > 0.5)) {
            return List.of();
        }
        inward = inward.scaled(1 / length);
        int axis = dominant(inward);
        // Adjacent target faces can share several opposing cells. Retain even empty reads only
        // while clipping this immutable contact pose. A later revision must read both sides again.
        var samples = new HashMap<BlockCell, Optional<CollisionMaterialPort.Sample>>();
        Function<BlockCell, Optional<CollisionMaterialPort.Sample>> otherMaterial = tile ->
                samples.computeIfAbsent(tile, key -> material.hullMaterial(otherShip, key).value());
        var layer = new ContactTiles(first, compressed, otherFrame, inward, other.cell(), witness.stepFraction(),
                otherMaterial);
        List<ContactPatch.Column> columns = new ArrayList<>();
        BlockCell witnessed = target.cell();
        ModelVector toPoint = target.point().minus(witnessed.cornerInModel());
        for (int i = -1; i <= 1; i++) {
            for (int j = -1; j <= 1; j++) {
                BlockCell cell = lateral(witnessed, axis, i, j);
                ModelPoint plane = cell.cornerInModel().plus(clamp(toPoint));
                var sample = material.hullMaterial(targetShip, cell).value();
                if (sample.isEmpty() || !sample.get().contact()) { continue; }
                if (ContactTiles.full(sample.get())) {
                    var parts = layer.measure(cell, plane);
                    if (!parts.isEmpty()) {
                        columns.add(ContactTiles.combine(parts));
                        continue;
                    }
                }
                column(sample.get(), otherMaterial, first, compressed, otherFrame, cell, plane, inward,
                        witness.stepFraction(), Optional.empty()).ifPresent(columns::add);
            }
        }
        // An edge can meet between both projected probes, especially with rotation or a thin
        // opposing wall. Re-clip the actual witnessed pair at an intermediate compression pose.
        // Never synthesize an area for a point or substitute an unrelated neighbour as the anchor.
        if (columns.stream().noneMatch(column -> column.exterior().equals(witnessed))) {
            var facing = other.cell();
            var point = witnessed.cornerInModel().plus(clamp(toPoint));
            double distance = travel.length();
            var source = material.hullMaterial(targetShip, witnessed).value()
                    .filter(CollisionMaterialPort.Sample::contact);
            if (distance > 0 && source.isPresent()) {
                double fraction = Math.min(1, 0.5 / distance);
                var pose = new ShipFrame(first.dimension(), first.modelAnchor(),
                        first.worldAnchor().plus(travel.scaled(fraction)), first.rotation(), first.scale());
                double depth = -first.toWorld(inward).dot(travel) * fraction;
                if (depth > 0) {
                    var middle = witnessed.cornerInModel().plus(clamp(toPoint.plus(inward.scaled(depth / 2))));
                    var measured = column(source.get(), otherMaterial, first, pose, otherFrame, witnessed,
                            middle, inward, witness.stepFraction(), Optional.of(facing));
                    if (measured.isEmpty()) {
                        measured = column(source.get(), otherMaterial, first, pose, otherFrame, witnessed, point,
                                inward, witness.stepFraction(), Optional.of(facing));
                    }
                    measured.ifPresent(columns::add);
                }
            }
        }
        // A reduced page budget must keep the cell that binds this patch to the witness.
        columns.sort(java.util.Comparator.comparing(c -> !c.exterior().equals(witnessed)));
        return List.copyOf(columns);
    }

    private Optional<ContactPatch.Column> column(CollisionMaterialPort.Sample hull,
            Function<BlockCell, Optional<CollisionMaterialPort.Sample>> otherMaterial,
            ShipFrame first,
            ShipFrame compressed, ShipFrame otherFrame, BlockCell cell, ModelPoint plane, ModelVector inward,
            double fraction, Optional<BlockCell> anchor) {
        // Probe just across the initial interface and inside its facing voxel. A later
        // layer beyond a void cannot carry this load merely because the step ended there.
        WorldVector outward = first.toWorld(inward).scaled(-1);
        List<WorldPoint> candidates = anchor.isPresent() ? List.of(first.toWorld(plane)) : List.of(
                first.toWorld(plane).plus(outward.scaled(0.5)),
                ContactFootprint.alongSurface(first, compressed, plane, outward));
        ContactPatch.Column best = null;
        BlockCell previous = null;
        for (WorldPoint outside : candidates) {
            ModelPoint inOther = otherFrame.toModel(outside);
            BlockCell otherCell = anchor.orElseGet(() -> new BlockCell((int) Math.floor(inOther.x()),
                    (int) Math.floor(inOther.y()), (int) Math.floor(inOther.z())));
            if (otherCell.equals(previous)) {
                continue;
            }
            previous = otherCell;
            var opposing = otherMaterial.apply(otherCell)
                    .filter(CollisionMaterialPort.Sample::contact);
            if (opposing.isEmpty()) {
                continue;
            }
            for (BlockCollisionBox hullBox : hull.shape()) {
                for (BlockCollisionBox otherBox : opposing.get().shape()) {
                    Optional<ContactPatch.Column> measured;
                    try {
                        measured = ContactFootprint.entry(first,
                                new ContactFootprint.Shape(compressed, cell, hullBox),
                                new ContactFootprint.Shape(otherFrame, otherCell, otherBox), plane, inward,
                                fraction, false);
                    } catch (IllegalArgumentException outOfBounds) {
                        measured = Optional.empty();
                    }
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

    private static BlockCell lateral(BlockCell cell, int axis, int i, int j) {
        return switch (axis) {
            case 0 -> cell.offset(0, i, j);
            case 1 -> cell.offset(i, 0, j);
            default -> cell.offset(i, j, 0);
        };
    }

    private static ModelVector clamp(ModelVector v) {
        return new ModelVector(Math.min(1, Math.max(0, v.x())), Math.min(1, Math.max(0, v.y())),
                Math.min(1, Math.max(0, v.z())));
    }
}
