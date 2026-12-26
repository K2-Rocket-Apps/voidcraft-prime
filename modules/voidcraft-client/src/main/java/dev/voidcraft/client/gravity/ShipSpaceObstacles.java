package dev.voidcraft.client.gravity;

import java.util.List;
import java.util.Objects;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * What stands in the way of somebody a ship's gravity holds and is not part of her (ADR-0079 Amendment 6): rock,
 * another ship, a boat. Their movement is resolved in her frame, where her own blocks are upright and these are turned
 * any way at all, so an upright box is swept against turned ones by the separating axis test.
 *
 * <p>It answers as vanilla does wherever vanilla has an answer: a body slides along what it hits, is stopped by
 * nothing it is already inside, and stands on what is under it. A surface up to about 45 degrees is a floor, with no
 * sliding down it, and a steeper one is a wall. Pure: no Minecraft and no Valkyrien Skies.
 */
public final class ShipSpaceObstacles {

    /** Nothing in the way. */
    public static final ShipSpaceObstacles NONE = new ShipSpaceObstacles(List.of());

    /** The gap kept to whatever is touched, so that touching is never mistaken for being inside. */
    private static final double SKIN = 1e-5;
    /** The least upward part of a surface's normal that makes it a floor. */
    private static final double FLOOR = 0.7;
    private static final int SURFACES_PER_STEP = 4;
    private static final double PARALLEL = 1e-8;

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

        private double reach(Vector3dc axis) {
            return half.x() * Math.abs(x.dot(axis)) + half.y() * Math.abs(y.dot(axis))
                    + half.z() * Math.abs(z.dot(axis));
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

        private double reach(Vector3dc axis) {
            return half.x() * Math.abs(axis.x()) + half.y() * Math.abs(axis.y()) + half.z() * Math.abs(axis.z());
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

    private record Contact(double time, Vector3dc normal) {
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
        return boxes.stream().allMatch(box -> wayOut(body, box) == null);
    }

    /**
     * Moves a body, sliding along whatever it meets.
     *
     * @param body the body
     * @param wanted how far it would go
     * @return how far it goes
     */
    public Step slide(Body body, Vector3dc wanted) {
        Vector3d moved = new Vector3d();
        Vector3d rest = new Vector3d(wanted);
        boolean hit = false;
        boolean standing = false;
        for (int surface = 0; surface < SURFACES_PER_STEP; surface++) {
            Contact contact = first(body.moved(moved), rest);
            if (contact == null) {
                moved.add(rest);
                break;
            }
            hit = true;
            standing |= contact.normal().y() >= FLOOR && wanted.y() <= 0;
            moved.fma(contact.time(), rest);
            rest.mul(1 - contact.time());
            turnAside(rest, contact.normal());
        }
        return new Step(moved, hit, standing);
    }

    /**
     * The shortest way out of whatever a body has ended up inside, because the ship carried it there.
     *
     * @param body the body
     * @param limit the furthest it may be pushed at once
     * @return the push, zero when it is inside nothing
     */
    public Vector3d pushOut(Body body, double limit) {
        Vector3d out = new Vector3d();
        for (int surface = 0; surface < SURFACES_PER_STEP; surface++) {
            Vector3d deepest = null;
            for (Box box : boxes) {
                Vector3d way = wayOut(body.moved(out), box);
                if (way != null && (deepest == null || way.lengthSquared() > deepest.lengthSquared())) {
                    deepest = way;
                }
            }
            if (deepest == null) {
                break;
            }
            out.add(deepest);
        }
        double length = out.length();
        return length > limit ? out.mul(limit / length) : out;
    }

    private static void turnAside(Vector3d rest, Vector3dc normal) {
        if (normal.y() >= FLOOR) {
            // Standing on a slope is standing: only the fall is taken away.
            rest.y = Math.max(rest.y, 0);
        } else if (normal.y() > 0) {
            // Too steep to walk up: against the way it faces it is a wall.
            double flat = Math.hypot(normal.x(), normal.z());
            double into = (rest.x * normal.x() + rest.z * normal.z()) / flat;
            if (into < 0) {
                rest.x -= into * normal.x() / flat;
                rest.z -= into * normal.z() / flat;
            }
        }
        double into = rest.dot(normal);
        if (into < 0) {
            rest.fma(-into, normal);
        }
    }

    private Contact first(Body body, Vector3dc move) {
        Contact first = null;
        if (move.lengthSquared() == 0) {
            return null;
        }
        for (Box box : boxes) {
            Contact contact = meet(body, move, box);
            if (contact != null && (first == null || contact.time() < first.time())) {
                first = contact;
            }
        }
        return first;
    }

    /** When and against which face a moving body first touches a box; null when never, or when it began inside. */
    private static Contact meet(Body body, Vector3dc move, Box box) {
        Vector3d apart = new Vector3d(box.centre()).sub(body.centre());
        double enters = Double.NEGATIVE_INFINITY;
        double leaves = Double.POSITIVE_INFINITY;
        double closing = 0;
        Vector3d normal = null;
        for (int i = 0; i < 15; i++) {
            Vector3d axis = axis(i, box);
            if (axis == null) {
                continue;
            }
            double distance = apart.dot(axis);
            double reach = body.reach(axis) + box.reach(axis);
            double speed = move.dot(axis);
            if (Math.abs(distance) >= reach) {
                double towards = Math.signum(distance) * speed;
                if (towards <= 0) {
                    return null;
                }
                double at = (Math.abs(distance) - reach) / towards;
                if (at > 1) {
                    return null;
                }
                // An edge direction must be plainly later than a face to be the one that was hit.
                if (at > enters + (i < 6 ? 0 : 1e-7)) {
                    enters = at;
                    closing = towards;
                    normal = new Vector3d(axis).mul(-Math.signum(distance));
                }
                leaves = Math.min(leaves, (Math.abs(distance) + reach) / towards);
            } else if (speed != 0) {
                leaves = Math.min(leaves, (distance * Math.signum(speed) + reach) / Math.abs(speed));
            }
        }
        return normal == null || enters > leaves ? null
                : new Contact(Math.max(0, enters - SKIN / closing), normal);
    }

    /** The shortest move that takes a body out of a box; null when it is not in it. */
    private static Vector3d wayOut(Body body, Box box) {
        Vector3d apart = new Vector3d(box.centre()).sub(body.centre());
        double least = Double.POSITIVE_INFINITY;
        Vector3d way = null;
        for (int i = 0; i < 15; i++) {
            Vector3d axis = axis(i, box);
            if (axis == null) {
                continue;
            }
            double distance = apart.dot(axis);
            double depth = body.reach(axis) + box.reach(axis) - Math.abs(distance);
            if (depth <= 0) {
                return null;
            }
            if (depth < least - (i < 6 ? 0 : 1e-7)) {
                least = depth;
                way = axis.mul(distance > 0 ? -1 : 1);
            }
        }
        return way == null ? null : way.mul(least + SKIN);
    }

    /** The fifteen directions two boxes can be apart in: each one's three faces, and every pair of their edges. */
    private static Vector3d axis(int index, Box box) {
        if (index < 3) {
            return upright(index);
        }
        if (index < 6) {
            return new Vector3d(own(index - 3, box));
        }
        Vector3d edge = upright((index - 6) / 3).cross(own((index - 6) % 3, box));
        double length = edge.length();
        return length * length < PARALLEL ? null : edge.div(length);
    }

    private static Vector3d upright(int index) {
        return new Vector3d(index == 0 ? 1 : 0, index == 1 ? 1 : 0, index == 2 ? 1 : 0);
    }

    private static Vector3dc own(int index, Box box) {
        return index == 0 ? box.x() : index == 1 ? box.y() : box.z();
    }
}
