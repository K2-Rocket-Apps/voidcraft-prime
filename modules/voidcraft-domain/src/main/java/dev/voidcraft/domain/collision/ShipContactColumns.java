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
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #669 (C2): the measured columns of one ship-against-ship contact on one of its two hulls, for
 * {@link ContactPatch#capture}. The same measurement {@link GroundContactColumns} makes against terrain, with the
 * other hull's resident cell in place of the world cell: the witnessed exterior cell of the target hull and the
 * eight cells beside it on the contact plane are each clipped against the other hull's cell beyond them
 * ({@link ContactFootprint#measure}), both with their own resident collision shapes. The target is advanced by the
 * pre-contact relative point velocity for one physics step, so the compression pose is the one the two hulls would
 * have reached had neither stopped the other. A neighbour that is empty, or that meets nothing of the other hull,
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
        List<ContactPatch.Column> columns = new ArrayList<>();
        BlockCell witnessed = target.cell();
        ModelVector toPoint = target.point().minus(witnessed.cornerInModel());
        for (int i = -1; i <= 1; i++) {
            for (int j = -1; j <= 1; j++) {
                BlockCell cell = lateral(witnessed, axis, i, j);
                ModelPoint plane = cell.cornerInModel().plus(clamp(toPoint));
                column(targetShip, otherShip, first, compressed, otherFrame, cell, plane, inward,
                        witness.stepFraction()).ifPresent(columns::add);
            }
        }
        return List.copyOf(columns);
    }

    private Optional<ContactPatch.Column> column(ShipHandle targetShip, ShipHandle otherShip, ShipFrame first,
            ShipFrame compressed, ShipFrame otherFrame, BlockCell cell, ModelPoint plane, ModelVector inward,
            double fraction) {
        var hull = material.hullMaterial(targetShip, cell).value().filter(CollisionMaterialPort.Sample::contact);
        if (hull.isEmpty()) {
            return Optional.empty();
        }
        // The other hull's cell beyond the plane point at first contact: half a block outward from the target.
        WorldPoint outside = first.toWorld(plane).plus(first.toWorld(inward).scaled(-0.5));
        ModelPoint inOther = otherFrame.toModel(outside);
        BlockCell otherCell = new BlockCell((int) Math.floor(inOther.x()), (int) Math.floor(inOther.y()),
                (int) Math.floor(inOther.z()));
        var opposing = material.hullMaterial(otherShip, otherCell).value()
                .filter(CollisionMaterialPort.Sample::contact);
        if (opposing.isEmpty()) {
            return Optional.empty();
        }
        ContactPatch.Column best = null;
        for (BlockCollisionBox hullBox : hull.get().shape()) {
            for (BlockCollisionBox otherBox : opposing.get().shape()) {
                Optional<ContactPatch.Column> measured;
                try {
                    measured = ContactFootprint.measure(first, new ContactFootprint.Shape(compressed, cell, hullBox),
                            new ContactFootprint.Shape(otherFrame, otherCell, otherBox), plane, inward, fraction);
                } catch (IllegalArgumentException outOfBounds) {
                    measured = Optional.empty();
                }
                if (measured.isPresent() && (best == null
                        || measured.get().areaSquareMetres() > best.areaSquareMetres())) {
                    best = measured.get();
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
