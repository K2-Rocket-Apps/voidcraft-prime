package dev.voidcraft.domain.collision;

import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.damage.ContactSource.Responsibility;
import dev.voidcraft.model.space.WorldVector;

/**
 * Who drove a ship-against-ship contact (Issue #670, C3; ADR-0172), measured only from the witness's own server state:
 * each body's pre-contact point velocity along the contact normal. A body whose own share of the closing speed is at
 * least {@link #SHARE} drove the contact. A ship that was standing still, or moving away, is not responsible for a ram.
 */
public final class ContactResponsibility {
    /** The share of the closing speed at or above which a body counts as having driven the contact. */
    public static final double SHARE = 0.25;
    /** Below this closing speed (m/s) nobody drove the contact. */
    public static final double MIN_CLOSING = 1.0e-6;

    private ContactResponsibility() {
    }

    /**
     * @param witness the witness; its normal points from B to A
     * @param targetIsA whether the damaged ship is body A
     * @return who drove the contact, from the damaged ship's point of view
     */
    public static Responsibility of(CollisionWitness witness, boolean targetIsA) {
        if (!(witness.bodyB() instanceof CollisionWitness.Body b)) {
            return targetIsA ? Responsibility.TARGET : Responsibility.UNKNOWN;
        }
        WorldVector n = witness.normal();
        double closingA = Math.max(0, -witness.bodyA().preContactPointVelocity().dot(n));
        double closingB = Math.max(0, b.preContactPointVelocity().dot(n));
        return of(targetIsA ? closingA : closingB, targetIsA ? closingB : closingA);
    }

    /**
     * @param target the damaged ship's own speed toward the other body (m/s, non-negative)
     * @param other the other body's own speed toward the damaged ship (m/s, non-negative)
     * @return who drove the contact
     */
    public static Responsibility of(double target, double other) {
        if (!Double.isFinite(target) || !Double.isFinite(other) || target < 0 || other < 0) {
            return Responsibility.UNKNOWN;
        }
        double total = target + other;
        if (total < MIN_CLOSING) {
            return Responsibility.NEITHER;
        }
        boolean t = target / total >= SHARE;
        boolean o = other / total >= SHARE;
        return t && o ? Responsibility.BOTH : t ? Responsibility.TARGET : Responsibility.OTHER;
    }
}
