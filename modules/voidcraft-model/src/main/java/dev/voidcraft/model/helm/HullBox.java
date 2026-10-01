package dev.voidcraft.model.helm;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * A hull as the box it is fitted in (ADR-0095): the box's centre in the world, its half-extents along the
 * ship's own axes, and those axes.
 *
 * <p>What an autopilot measures a standoff from. "Stand off 77 m" from a point is 77 m of clear space
 * between two small hulls and nothing at all between a small hull and the USS Cosco, whose centre lies
 * more than 130 m inside her own skin; measured from box to box, it is the same 77 m of clear space
 * whichever two hulls they are.
 *
 * @param centre the box's centre, in the world
 * @param halfExtents half the box's size along the ship's model axes, positive
 * @param axes the frame whose rotation turns a world direction into the ship's own; its translation is
 *     not used
 */
public record HullBox(WorldPoint centre, ModelVector halfExtents, ShipFrame axes) {

    public HullBox {
        Objects.requireNonNull(centre, "centre");
        Objects.requireNonNull(halfExtents, "halfExtents");
        Objects.requireNonNull(axes, "axes");
        if (!(halfExtents.x() > 0.0) || !(halfExtents.y() > 0.0) || !(halfExtents.z() > 0.0)
                || !Double.isFinite(halfExtents.x() + halfExtents.y() + halfExtents.z())) {
            throw new IllegalArgumentException("half-extents must be finite and positive, got " + halfExtents);
        }
    }

    /**
     * A ship's box from its frame and a box authored in its model space, such as its shield field.
     *
     * @param frame the ship's frame this tick
     * @param origin the box's centre in model space
     * @param halfExtents the box's half-extents in model metres
     * @return the box in the world
     */
    public static HullBox of(ShipFrame frame, ModelPoint origin, ModelVector halfExtents) {
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(origin, "origin");
        double scale = frame.scale();
        return new HullBox(frame.toWorld(origin), halfExtents.scaled(scale), frame);
    }

    /**
     * The same box, carried to where it is believed to be: a seat's contact estimate moves a hull by the
     * error its sensors earned, and the box goes with it.
     *
     * @param offset how far to move it
     * @return the moved box
     */
    public HullBox movedBy(WorldVector offset) {
        return new HullBox(centre.plus(offset), halfExtents, axes);
    }

    /**
     * How far from the centre, along a world direction, the box's surface lies: where a line from the
     * centre in that direction leaves the box.
     *
     * @param direction a world direction; its length does not matter
     * @return metres, zero for a zero direction
     */
    public double reach(WorldVector direction) {
        Objects.requireNonNull(direction, "direction");
        double length = direction.length();
        if (!(length > 0.0)) {
            return 0.0;
        }
        // A free vector turns onto the ship's axes by rotation alone, and the half-extents are in world metres.
        ModelVector along = axes.toModel(direction.scaled(1.0 / length));
        double reach = Double.POSITIVE_INFINITY;
        reach = Math.min(reach, leave(halfExtents.x(), along.x()));
        reach = Math.min(reach, leave(halfExtents.y(), along.y()));
        reach = Math.min(reach, leave(halfExtents.z(), along.z()));
        return Double.isFinite(reach) ? reach : 0.0;
    }

    private static double leave(double halfExtent, double component) {
        double magnitude = Math.abs(component);
        return magnitude > 1.0e-9 ? halfExtent / magnitude : Double.POSITIVE_INFINITY;
    }
}
