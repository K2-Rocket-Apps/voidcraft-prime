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
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #651 (B4): the measured columns of one ship-against-terrain contact, for {@link ContactPatch#capture}.
 *
 * <p>A2's witness names one point and one cell. The footprint is measured, not assumed: the witnessed exterior cell
 * and the eight cells beside it on the contact plane are each clipped against the world cell beneath them
 * ({@link ContactFootprint#measure}) with both cells' own resident collision shapes, at the compression pose the hull
 * would have reached had the ground not stopped it for one physics step (the pre-contact point velocity times the
 * step). A neighbour that is empty, not exterior to the ground, or that meets no ground contributes nothing, so a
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
        if (!(witness.bodyB() instanceof CollisionWitness.Terrain)) {
            return List.of();
        }
        CollisionWitness.Body body = witness.bodyA();
        ShipHandle ship = body.before().kinematics().ship();
        ShipFrame first = body.contactFrame();
        if (!first.isUnitScale()) {
            return List.of();
        }
        WorldVector travel = body.preContactPointVelocity().scaled(STEP_SECONDS);
        ShipFrame compressed = new ShipFrame(first.dimension(), first.modelAnchor(),
                first.worldAnchor().plus(travel), first.rotation(), first.scale());
        ShipFrame world = new ShipFrame(first.dimension(), ORIGIN, new WorldPoint(0, 0, 0), Rotation.IDENTITY, 1);
        ModelVector inward = body.normal();
        double length = inward.length();
        if (!(length > 0.5)) {
            return List.of();
        }
        inward = inward.scaled(1 / length);
        int axis = dominant(inward);
        List<ContactPatch.Column> columns = new ArrayList<>();
        BlockCell witnessed = body.cell();
        ModelVector toPoint = body.point().minus(witnessed.cornerInModel());
        for (int a = -1; a <= 1; a++) {
            for (int b = -1; b <= 1; b++) {
                BlockCell cell = lateral(witnessed, axis, a, b);
                ModelPoint plane = cell.cornerInModel().plus(clamp(toPoint));
                column(ship, first, compressed, world, cell, plane, inward, witness.stepFraction())
                        .ifPresent(columns::add);
            }
        }
        return List.copyOf(columns);
    }

    private Optional<ContactPatch.Column> column(ShipHandle ship, ShipFrame first, ShipFrame compressed,
            ShipFrame world, BlockCell cell, ModelPoint plane, ModelVector inward, double fraction) {
        var hull = material.hullMaterial(ship, cell).value().filter(CollisionMaterialPort.Sample::contact);
        if (hull.isEmpty()) {
            return Optional.empty();
        }
        // The ground cells the slice can meet: the one half a block outward from the plane point at first contact,
        // and the one just hull-side of the plane point at the compression pose (a fast hull's slice has passed
        // below the first by the end of one step: 72 m/s moves it 1.2 m). Its depth is that one cell, so a deep
        // slice is measured short, never long. Each is measured; the larger slice wins.
        WorldVector outward = first.toWorld(inward).scaled(-1);
        WorldPoint atFirst = first.toWorld(plane).plus(outward.scaled(0.5));
        WorldPoint atCompression = compressed.toWorld(plane).plus(outward.scaled(-1e-6));
        ContactPatch.Column best = null;
        BlockCell previous = null;
        for (WorldPoint outside : List.of(atFirst, atCompression)) {
            BlockCell ground = new BlockCell((int) Math.floor(outside.x()), (int) Math.floor(outside.y()),
                    (int) Math.floor(outside.z()));
            if (ground.equals(previous)) {
                continue;
            }
            previous = ground;
            var terrain = material.terrainMaterial(first.dimension(), ground).value()
                    .filter(CollisionMaterialPort.Sample::contact);
            if (terrain.isEmpty()) {
                continue;
            }
            for (BlockCollisionBox hullBox : hull.get().shape()) {
                for (BlockCollisionBox groundBox : terrain.get().shape()) {
                    var measured = ContactFootprint.measure(first,
                            new ContactFootprint.Shape(compressed, cell, hullBox),
                            new ContactFootprint.Shape(world, ground, groundBox), plane, inward, fraction);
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
