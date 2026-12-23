package dev.voidcraft.engine.contact;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;

/**
 * Two bodies that are tied together: a tow line or a docking clamp. The caller gives every joint anew in each step.
 * Bodies that are tied are solved together, wherever they are. A joint whose block is gone holds nothing, and neither
 * does one of a body that is not there any more.
 *
 * @param first    one end of it
 * @param second   the other end
 * @param length   how far a tow line lets its ends go apart before it pulls; a clamp keeps them in one place
 * @param strength newtons it holds with. Pulled harder it slips, and what that takes becomes heat
 */
public record Joint(Kind kind, Anchor first, Anchor second, double length, double strength) {

    /** What a joint does. */
    public enum Kind {
        /**
         * Keeps two points in one place, whichever way they are pulled. The two may still turn about it, so what is to
         * be held stiff needs three clamps or more that are not in one line. One whose points are more than a block
         * apart does not reach.
         */
        CLAMP,
        /** Pulls two points together when they are further apart than its length, and never pushes. */
        TOW
    }

    /**
     * Where one end of a joint is fixed.
     *
     * @param cell  the block it is fixed to
     * @param point the point it holds, in the axes of the body
     */
    public record Anchor(BodyId body, BlockCell cell, ModelPoint point) {

        public Anchor {
            Objects.requireNonNull(body, "body");
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(point, "point");
        }
    }

    public Joint {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        if (first.body().equals(second.body()) || !(length >= 0.0) || !(strength >= 0.0)
                || strength == Double.POSITIVE_INFINITY) {
            throw new IllegalArgumentException("a joint of " + length + " m and " + strength + " N between "
                    + first.body() + " and " + second.body());
        }
    }

    /** A clamp that holds two points together with so many newtons. */
    public static Joint clamp(Anchor first, Anchor second, double strength) {
        return new Joint(Kind.CLAMP, first, second, 0.0, strength);
    }

    /** A tow line of some length. */
    public static Joint tow(Anchor first, Anchor second, double length, double strength) {
        return new Joint(Kind.TOW, first, second, length, strength);
    }

    /** Whether a body is at one end of it. */
    public boolean holds(BodyId body) {
        return first.body().equals(body) || second.body().equals(body);
    }
}
