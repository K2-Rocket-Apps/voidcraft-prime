package dev.voidcraft.model.collision;

import java.util.Objects;

/**
 * How a contact episode was classified when it opened (Issue #664, B6): an ordinary impact, or one of the three kinds
 * of soft contact a server system authorized for that pair of bodies and that time. Stored on the episode, so a restart
 * never reclassifies it.
 *
 * <p>An authorization can only remove impact work, only for its pair and its time, and only while the closing speed at
 * first contact stays at or under its tolerance: a 60 m/s "docking" is a ram ({@link #exceeded}).
 *
 * @param kind the classification
 * @param cause what granted it, {@link Cause#NONE} when nothing applied
 * @param tolerance the grant's closing-speed tolerance in m/s, {@code 0} when nothing applied
 * @param closingSpeed the closing speed at first contact, m/s
 * @param exceeded whether a grant applied but the closing speed was above its tolerance (so it is an impact)
 */
public record ContactAuthorization(Kind kind, Cause cause, double tolerance, double closingSpeed, boolean exceeded) {

    /** The classification. Declaration order is file order. */
    public enum Kind {
        /** An ordinary impact, classified by A2's witness: it may carry work. */
        IMPACT,
        /** The ship was created, assembled, copied, launched or teleported: overlap is not impact energy. */
        RECOVERY,
        /** The ship is clamped or resting on a registered pad or pylon. */
        SUPPORTED,
        /** A controlled approach: bay recovery or a tractor DOCK. */
        CONTROLLED;

        /** @return whether this kind removes impact work */
        public boolean soft() {
            return this != IMPACT;
        }
    }

    /** What granted the authorization. Declaration order is file order. */
    public enum Cause {
        /** Nothing applied. */
        NONE(Kind.IMPACT),
        /** The ship was created this boot (assembled, spawned, copied, built from content, launched from a bay). */
        CREATED(Kind.RECOVERY),
        /** A2 saw the ship move without a physics step (a teleport). */
        TELEPORTED(Kind.RECOVERY),
        /** The ship changed dimension. */
        DIMENSION_CHANGED(Kind.RECOVERY),
        /** A2 saw the ship start a step already overlapping something. */
        INITIAL_OVERLAP(Kind.RECOVERY),
        /** A2 saw a new incarnation of the ship (a restart of its body). */
        NEW_INCARNATION(Kind.RECOVERY),
        /** A craft launched from a hangar bay, against her carrier. */
        BAY_LAUNCH(Kind.RECOVERY),
        /** A scenario or spawn released the ship onto her pad or pylons. */
        SPAWN_PAD(Kind.SUPPORTED),
        /** A drydock clamp holds or released the ship. */
        DRYDOCK(Kind.SUPPORTED),
        /** A hangar bay docking, boarding or recovering a craft, against her carrier. */
        BAY_RECOVERY(Kind.CONTROLLED),
        /** A tractor beam in DOCK mode, between emitter ship and target. */
        TRACTOR_DOCK(Kind.CONTROLLED),
        /** Match staging or reset is placing the ship. */
        MATCH_STAGING(Kind.RECOVERY);

        private final Kind kind;

        Cause(Kind kind) {
            this.kind = kind;
        }

        /** @return the kind this cause grants */
        public Kind kind() {
            return kind;
        }
    }

    /** No grant applied: an ordinary impact. */
    public static ContactAuthorization impact(double closingSpeed) {
        return new ContactAuthorization(Kind.IMPACT, Cause.NONE, 0, closingSpeed, false);
    }

    /** The decision before B6 existed (schema 1 episodes): an ordinary impact with no recorded closing speed. */
    public static final ContactAuthorization LEGACY = new ContactAuthorization(Kind.IMPACT, Cause.NONE, 0, 0, false);

    public ContactAuthorization {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(cause, "cause");
        if (!Double.isFinite(tolerance) || !Double.isFinite(closingSpeed) || tolerance < 0) {
            throw new IllegalArgumentException("invalid contact authorization numbers");
        }
        if (kind.soft() && (exceeded || cause.kind() != kind)) {
            throw new IllegalArgumentException("a soft contact names its own cause and is within tolerance");
        }
        if (kind == Kind.IMPACT && cause == Cause.NONE && (exceeded || tolerance != 0)) {
            throw new IllegalArgumentException("an unauthorized impact has no tolerance");
        }
        if (kind == Kind.IMPACT && cause != Cause.NONE && !exceeded) {
            throw new IllegalArgumentException("an impact under a grant must have exceeded it");
        }
    }

    /** @return one line for the inspector */
    public String describe() {
        if (kind.soft()) {
            return String.format(java.util.Locale.ROOT, "%s (%s): closing %.2f m/s <= tolerance %.2f m/s",
                    kind, cause, closingSpeed, tolerance);
        }
        if (exceeded) {
            return String.format(java.util.Locale.ROOT, "IMPACT: closing %.2f m/s above %s tolerance %.2f m/s",
                    closingSpeed, cause, tolerance);
        }
        return String.format(java.util.Locale.ROOT, "IMPACT: no authorization applied (closing %.2f m/s)",
                closingSpeed);
    }
}
