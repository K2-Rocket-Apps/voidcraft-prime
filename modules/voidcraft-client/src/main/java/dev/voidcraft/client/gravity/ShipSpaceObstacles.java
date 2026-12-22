package dev.voidcraft.client.gravity;

import java.util.List;
import java.util.Objects;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** What stands in the way of somebody a ship's gravity holds and is not part of her. Nothing is, yet. */
public final class ShipSpaceObstacles {

    /** Nothing in the way. */
    public static final ShipSpaceObstacles NONE = new ShipSpaceObstacles(List.of());

    /**
     * One box, turned.
     *
     * @param centre its centre, in the ship's frame
     * @param x its own x axis there, unit length
     * @param y its own y axis there, unit length
     * @param z its own z axis there, unit length
     * @param half its half sizes along those axes
     */
    public record Box(Vector3dc centre, Vector3dc x, Vector3dc y, Vector3dc z, Vector3dc half) {

        /**
         * A box upright in some other frame, as the ship sees it.
         *
         * @param toShip from that frame to hers
         * @param min its least corner in that frame
         * @param max its greatest corner in that frame
         * @return the box in her frame
         */
        public static Box seenFrom(Matrix4dc toShip, Vector3dc min, Vector3dc max) {
            Vector3d x = toShip.transformDirection(new Vector3d(1, 0, 0));
            Vector3d y = toShip.transformDirection(new Vector3d(0, 1, 0));
            Vector3d z = toShip.transformDirection(new Vector3d(0, 0, 1));
            Vector3d half = new Vector3d(max).sub(min).mul(0.5).mul(x.length(), y.length(), z.length());
            return new Box(toShip.transformPosition(new Vector3d(min).add(max).mul(0.5)), x.normalize(),
                    y.normalize(), z.normalize(), half);
        }
    }

    /**
     * The upright body.
     *
     * @param centre its centre
     * @param half its half sizes
     */
    public record Body(Vector3dc centre, Vector3dc half) {

        Body moved(Vector3dc by) {
            return new Body(new Vector3d(centre).add(by), half);
        }
    }

    /**
     * How a body moved.
     *
     * @param moved how far it went
     * @param hit whether anything here turned it aside
     * @param standing whether what it hit was a floor under it
     */
    public record Step(Vector3dc moved, boolean hit, boolean standing) {
    }

    private final List<Box> boxes;

    /** @param boxes the boxes near the body, already gathered for the whole of its step */
    public ShipSpaceObstacles(List<Box> boxes) {
        this.boxes = List.copyOf(Objects.requireNonNull(boxes, "boxes"));
    }

    /** @return whether nothing is in the way */
    public boolean isEmpty() {
        return boxes.isEmpty();
    }

    /**
     * @param body a body
     * @return whether it is inside none of them
     */
    public boolean clear(Body body) {
        return true;
    }

    /**
     * Moves a body, sliding along whatever it meets.
     *
     * @param body the body
     * @param wanted how far it would go
     * @return how far it goes
     */
    public Step slide(Body body, Vector3dc wanted) {
        return new Step(new Vector3d(wanted), false, false);
    }

    /**
     * The shortest way out of whatever a body has ended up inside, because the ship carried it there.
     *
     * @param body the body
     * @param limit the furthest it may be pushed at once
     * @return the push, zero when it is inside nothing
     */
    public Vector3d pushOut(Body body, double limit) {
        return new Vector3d();
    }
}
