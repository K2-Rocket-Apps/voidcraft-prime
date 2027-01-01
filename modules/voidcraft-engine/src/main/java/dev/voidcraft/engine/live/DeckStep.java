package dev.voidcraft.engine.live;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.function.Function;

/** One relative move on a deck. The next pose carries the same local feet, never the last world box. */
public final class DeckStep {
    private static final ModelVector UP = new ModelVector(0, 1, 0);

    public record Result(ModelPoint feet, BodySlide.Result slide, boolean onDeck) {
    }

    private DeckStep() {
    }

    /**
     * Feet are the projection of the box centre onto its supporting plane along deck gravity.
     * On a roll the world box rests on an edge or corner, so half the standing height alone is wrong.
     */
    public static WorldAabb bounds(ShipFrame frame, ModelPoint feet, WorldVector half) {
        if (!frame.isUnitScale() || half.x() <= 0 || half.y() <= 0 || half.z() <= 0) {
            throw new IllegalArgumentException("Expected a unit-scale ship and positive body dimensions");
        }
        var up = frame.toWorld(UP);
        var centre = frame.toWorld(feet).plus(up.scaled(radius(up, half)));
        return new WorldAabb(frame.dimension(), centre.plus(half.scaled(-1)), centre.plus(half));
    }

    /** Supply the hull's movement shapes for the reachable region, including protruding neighbour shapes. */
    public static Result move(ShipFrame frame, ModelPoint feet, WorldVector half, ModelVector wanted,
            Function<BlockRegion, List<BodySlide.Shape>> nearby) {
        var body = bounds(frame, feet, half);
        var up = frame.toWorld(UP);
        // A slide can redirect travel along any of the three axes but cannot lengthen the path.
        double reach = wanted.length();
        double x = radius(frame.toWorld(new ModelVector(1, 0, 0)), half) + reach;
        double y = 2 * radius(up, half);
        double z = radius(frame.toWorld(new ModelVector(0, 0, 1)), half) + reach;
        var from = feet.plus(new ModelVector(-x, -reach, -z));
        var to = feet.plus(new ModelVector(x, y + reach, z));
        List<BodySlide.Shape> shapes = nearby.apply(BlockRegion.between(lower(from), to.containingCell()));
        var slide = BodySlide.resolve(body, frame.toWorld(wanted), frame, shapes);
        var end = feet.plus(frame.toModel(slide.travelled()));
        boolean supported = !slide.embedded() && supported(bounds(frame, end, half), frame, up, shapes);
        return new Result(end, slide, supported);
    }

    /**
     * Move a body that is held upright by this deck's gravity. Its box turns with the deck, so solve in
     * the unrotated frame, anchored at the feet to keep the coordinates small. Report travel and normals
     * in the world as usual. A free world-axis body approaching the hull must use {@link #move} instead.
     */
    public static Result moveHeld(ShipFrame frame, ModelPoint feet, ModelVector half, ModelVector wanted,
            Function<BlockRegion, List<BodySlide.Shape>> nearby) {
        var local = new ShipFrame(frame.dimension(), feet, new WorldPoint(0, 0, 0), Rotation.IDENTITY, frame.scale());
        var step = move(local, feet, local.toWorld(half), wanted, nearby);
        var slide = step.slide();
        var contacts = slide.contacts().stream().map(contact -> new BodySlide.Contact(contact.cell(),
                frame.toWorld(local.toModel(contact.normal())))).toList();
        var travelled = frame.toWorld(local.toModel(slide.travelled()));
        return new Result(step.feet(), new BodySlide.Result(travelled, contacts, slide.embedded()), step.onDeck());
    }

    /** Only an immediate stop against deck gravity at the final position supports the next step. */
    private static boolean supported(WorldAabb body, ShipFrame frame, WorldVector up, List<BodySlide.Shape> shapes) {
        var down = new BodySweep(body, up.scaled(-1), frame);
        for (var shape : shapes) {
            var contact = down.hit(shape.cell(), shape.box());
            if (contact.isPresent()) {
                var hit = contact.orElseThrow();
                if (hit.fraction() == 0 && hit.penetration() == 0 && hit.normal().dot(up) > 0.5) {
                    return true;
                }
            }
        }
        return false;
    }

    private static double radius(WorldVector axis, WorldVector half) {
        return Math.abs(axis.x()) * half.x() + Math.abs(axis.y()) * half.y() + Math.abs(axis.z()) * half.z();
    }

    /** A surface exactly at a block boundary can also be a face of the block below it. */
    private static BlockCell lower(ModelPoint point) {
        return new ModelPoint(Math.nextDown(point.x()), Math.nextDown(point.y()), Math.nextDown(point.z()))
                .containingCell();
    }
}
