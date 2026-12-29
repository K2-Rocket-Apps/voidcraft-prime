package dev.voidcraft.domain.warp;

import java.util.List;
import java.util.Objects;

/**
 * ADR-0187 (the master plan's B10): where a chaser comes out in the bubble she breaks into. Pure.
 *
 * <p>Places are in the group's own frame, the one its formation places are in: metres to the leader's right, up and
 * back from her anchor. Hulls are taken as spheres of their bounding radius, as the group takes them, which is never
 * less room than a hull needs.
 *
 * <p>A guest comes out {@link #OFF_HULL_METRES} off the bubble's hulls (all of them, so never on a formation mate) on
 * the side her crew chose: BEHIND along the back axis, ABOVE and BELOW along the up axis, centred on the bubble's
 * middle on the other two. Guests on one side stand in one row across it (along the right axis), each at the free place
 * nearest the middle, at least {@link #ROW_GAP_METRES} clear of the others: a guest already there is never moved, so
 * two break-in groups on one side share the row.
 */
public final class BubbleSlots {

    /** How far off the bubble's hulls a guest comes out, hull to hull, metres. */
    public static final double OFF_HULL_METRES = 400;
    /** The least room between two guests side by side, beyond their sizes, metres. */
    public static final double ROW_GAP_METRES = 50;

    private BubbleSlots() {
    }

    /** Which side of the bubble a chaser breaks in on, in wire order. */
    public enum Side {
        BEHIND,
        ABOVE,
        BELOW
    }

    /** The space the bubble's own hulls take, in the group's frame. */
    public record Box(double minRight, double maxRight, double minUp, double maxUp, double minBack, double maxBack) {
        public Box {
            if (!(minRight <= maxRight) || !(minUp <= maxUp) || !(minBack <= maxBack)
                    || !Double.isFinite(minRight + maxRight + minUp + maxUp + minBack + maxBack)) {
                throw new IllegalArgumentException("a box has finite sides in order");
            }
        }

        /**
         * @param radius the leader's bounding radius, metres
         * @return the space she takes at her anchor
         */
        public static Box of(double radius) {
            requireRadius(radius);
            return new Box(-radius, radius, -radius, radius, -radius, radius);
        }

        /**
         * @param right a hull's place to the right
         * @param up up
         * @param back back
         * @param radius her bounding radius
         * @return this box grown to hold her too
         */
        public Box with(double right, double up, double back, double radius) {
            requireRadius(radius);
            return new Box(Math.min(minRight, right - radius), Math.max(maxRight, right + radius),
                    Math.min(minUp, up - radius), Math.max(maxUp, up + radius), Math.min(minBack, back - radius),
                    Math.max(maxBack, back + radius));
        }
    }

    /**
     * A guest already in the bubble, as the row sees her.
     *
     * @param side her side
     * @param lateral her place across the row (to the right), metres
     * @param radius her bounding radius
     */
    public record Placed(Side side, double lateral, double radius) {
        public Placed {
            Objects.requireNonNull(side, "side");
            requireRadius(radius);
            if (!Double.isFinite(lateral)) {
                throw new IllegalArgumentException("a place is finite");
            }
        }
    }

    /**
     * Where she comes out.
     *
     * @param side her side
     * @param rank how many guests were on that side before her
     * @param right metres to the leader's right
     * @param up up
     * @param back back
     */
    public record Slot(Side side, int rank, double right, double up, double back) {
        public Slot {
            Objects.requireNonNull(side, "side");
            if (rank < 0 || !Double.isFinite(right + up + back)) {
                throw new IllegalArgumentException("invalid bubble slot");
            }
        }

        /**
         * @param radius her bounding radius
         * @return her, as the row sees her once she is in it
         */
        public Placed placed(double radius) {
            return new Placed(side, right, radius);
        }
    }

    /**
     * @param side the side her crew chose
     * @param bubble the space the bubble's own hulls take (its formation, not its guests)
     * @param guests the guests already in it, on every side
     * @param radius her bounding radius, metres
     * @return where she comes out
     */
    public static Slot place(Side side, Box bubble, List<Placed> guests, double radius) {
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(bubble, "bubble");
        Objects.requireNonNull(guests, "guests");
        requireRadius(radius);
        List<Placed> row = guests.stream().filter(g -> g.side() == side).toList();
        double middle = (bubble.minRight() + bubble.maxRight()) / 2.0;
        double lateral = middle;
        if (!free(row, middle, radius)) {
            double right = middle;
            double left = middle;
            for (Placed g : row) {
                right = Math.max(right, g.lateral() + g.radius() + ROW_GAP_METRES + radius);
                left = Math.min(left, g.lateral() - g.radius() - ROW_GAP_METRES - radius);
            }
            lateral = right - middle <= middle - left ? right : left;
        }
        double upMiddle = (bubble.minUp() + bubble.maxUp()) / 2.0;
        double backMiddle = (bubble.minBack() + bubble.maxBack()) / 2.0;
        double off = OFF_HULL_METRES + radius;
        return switch (side) {
            case BEHIND -> new Slot(side, row.size(), lateral, upMiddle, bubble.maxBack() + off);
            case ABOVE -> new Slot(side, row.size(), lateral, bubble.maxUp() + off, backMiddle);
            case BELOW -> new Slot(side, row.size(), lateral, bubble.minUp() - off, backMiddle);
        };
    }

    private static boolean free(List<Placed> row, double at, double radius) {
        for (Placed g : row) {
            if (Math.abs(at - g.lateral()) < g.radius() + radius + ROW_GAP_METRES - 1e-9) {
                return false;
            }
        }
        return true;
    }

    private static void requireRadius(double radius) {
        if (!(radius > 0) || !Double.isFinite(radius)) {
            throw new IllegalArgumentException("a hull has a size");
        }
    }
}
