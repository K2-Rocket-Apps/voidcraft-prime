package dev.voidcraft.client.hud;

import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.IffRelation;
import java.util.Objects;
import java.util.Optional;

/**
 * One contact as the conformal overlay reads it: exactly the disclosed values the overlay draws from,
 * decoded once per report, and nothing that names where the contact came from.
 *
 * <p>Each group below is present only when the report disclosed the field behind it; an absent
 * group is not zero, it is unknown. So a contact with no {@code ESTIMATED_POSITION} has no position
 * here — not the origin — and is drawn as a bearing strobe; a contact with no
 * {@code ESTIMATED_VELOCITY} has no velocity, and gets no lead pip and no closing rate; and a
 * contact with no {@code IFF_RELATION} has no relation, and is drawn UNKNOWN.
 *
 * <p>There is no component here that could tell a decoy from a ship. A decoy reaches the client as an
 * ordinary contact under an ordinary token (ADR-0041), and this record carries nothing but the
 * disclosed values, the contact's own lifecycle state and age, and this seat's own lock and
 * designation on it. {@code Provenance} is dropped deliberately, for the reason
 * {@code docs/tactical-plot.md} gives: a shared contact is never a decoy, so drawing provenance would
 * let the crew rule decoys out.
 *
 * @param token the observer's opaque handle, drawn as its number and nothing else
 * @param state the contact's authoritative lifecycle state
 * @param ageTicks ticks since the observation behind these values
 * @param positioned whether {@code ESTIMATED_POSITION} was disclosed
 * @param positionX believed metres east, meaningful only when {@code positioned}
 * @param positionY believed metres up
 * @param positionZ believed metres south
 * @param positionQuantumMetres the grid the position was disclosed on, in metres
 * @param uncertaintyBand how loose this seat's fix is, 0 the tightest
 * @param uncertaintyBandCount how many bands that scale has, positive
 * @param bearing whether {@code BEARING} was disclosed
 * @param bearingFromDegrees the bearing sector's start, clockwise from north, 0 to 360
 * @param bearingToDegrees the bearing sector's end, greater than the start, at most 360
 * @param ranged whether {@code RANGE_BAND} was disclosed
 * @param rangeBucket the disclosed range bucket, meaningful only when {@code ranged}
 * @param rangeBucketCount that scale's bucket count, zero when not {@code ranged}
 * @param velocityKnown whether {@code ESTIMATED_VELOCITY} was disclosed
 * @param velocityX believed metres per second east, meaningful only when {@code velocityKnown}
 * @param velocityY believed metres per second up
 * @param velocityZ believed metres per second south
 * @param relation the disclosed relation; empty is unknown, never a default side
 * @param lock this seat's own lock on the contact, empty when it holds none
 * @param lockProgressPermille how far this seat's acquisition has got, 0 to 1000
 * @param selected whether this is the seat's own designated target
 * @param priority where it ranks when the view has room for only some contacts
 * @param sizeBucket the disclosed {@code SIZE_BAND} bucket, meaningful only when {@code sizeBucketCount}
 *     is positive
 * @param sizeBucketCount that scale's bucket count, zero when no size was disclosed
 */
public record OverlayContact(
        ContactToken token,
        ContactState state,
        int ageTicks,
        boolean positioned,
        double positionX,
        double positionY,
        double positionZ,
        double positionQuantumMetres,
        int uncertaintyBand,
        int uncertaintyBandCount,
        boolean bearing,
        double bearingFromDegrees,
        double bearingToDegrees,
        boolean ranged,
        int rangeBucket,
        int rangeBucketCount,
        boolean velocityKnown,
        double velocityX,
        double velocityY,
        double velocityZ,
        Optional<IffRelation> relation,
        Optional<LockState> lock,
        int lockProgressPermille,
        boolean selected,
        Priority priority,
        int sizeBucket,
        int sizeBucketCount) {

    public OverlayContact {
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(relation, "relation");
        Objects.requireNonNull(lock, "lock");
        Objects.requireNonNull(priority, "priority");
        if (ageTicks < 0) {
            throw new IllegalArgumentException("age must not be negative, got " + ageTicks);
        }
        if (uncertaintyBandCount < 1 || uncertaintyBand < 0 || uncertaintyBand >= uncertaintyBandCount) {
            throw new IllegalArgumentException(
                    "uncertainty band " + uncertaintyBand + " is outside 0.." + (uncertaintyBandCount - 1));
        }
        if (bearing && !(bearingFromDegrees >= 0.0 && bearingFromDegrees < bearingToDegrees
                && bearingToDegrees <= 360.0)) {
            throw new IllegalArgumentException(
                    "bearing sector must be ordered inside 0..360, got " + bearingFromDegrees + ".."
                            + bearingToDegrees);
        }
        if (ranged != (rangeBucketCount > 0) || (ranged && (rangeBucket < 0 || rangeBucket >= rangeBucketCount))) {
            throw new IllegalArgumentException("a range bucket needs a scale, and only a range has one");
        }
        if (sizeBucketCount < 0 || (sizeBucketCount > 0 && (sizeBucket < 0 || sizeBucket >= sizeBucketCount))) {
            throw new IllegalArgumentException("size bucket " + sizeBucket + " is outside its scale of "
                    + sizeBucketCount);
        }
        if (lockProgressPermille < 0 || lockProgressPermille > 1000) {
            throw new IllegalArgumentException("lock progress must be 0..1000, got " + lockProgressPermille);
        }
    }

    /**
     * A contact placed without a size, as every caller before ADR-0078 built one.
     */
    public OverlayContact(
            ContactToken token, ContactState state, int ageTicks, boolean positioned, double positionX,
            double positionY, double positionZ, double positionQuantumMetres, int uncertaintyBand,
            int uncertaintyBandCount, boolean bearing, double bearingFromDegrees, double bearingToDegrees,
            boolean ranged, int rangeBucket, int rangeBucketCount, boolean velocityKnown, double velocityX,
            double velocityY, double velocityZ, Optional<IffRelation> relation, Optional<LockState> lock,
            int lockProgressPermille, boolean selected, Priority priority) {
        this(token, state, ageTicks, positioned, positionX, positionY, positionZ, positionQuantumMetres,
                uncertaintyBand, uncertaintyBandCount, bearing, bearingFromDegrees, bearingToDegrees, ranged,
                rangeBucket, rangeBucketCount, velocityKnown, velocityX, velocityY, velocityZ, relation, lock,
                lockProgressPermille, selected, priority, 0, 0);
    }

    /**
     * Whether a hull size was disclosed.
     *
     * @return true when {@code SIZE_BAND} arrived
     */
    public boolean sized() {
        return sizeBucketCount > 0;
    }

    /**
     * Half the largest hull dimension the disclosed size band stands for, in metres: the middle of the
     * band ({@code DisclosureMatrix.SIZE_SCALE_METRES × (bucket + ½) / count}), halved. The band says how
     * big the hull is, never where it is, so a bracket sized from it discloses nothing the band did not.
     *
     * @return the hull's half-size, or NaN when no size was disclosed
     */
    public double hullRadiusMetres() {
        if (!sized()) {
            return Double.NaN;
        }
        return dev.voidcraft.model.sensor.DisclosureMatrix.SIZE_SCALE_METRES * (sizeBucket + 0.5)
                / sizeBucketCount / 2.0;
    }

    /**
     * Whether the overlay may draw the contact at all: a {@code LOST} contact is held without a
     * plotted position ({@code ContactState#plotted}), so it is listed in the text alternative only.
     *
     * @return false for a contact the server no longer plots
     */
    public boolean drawable() {
        return state.plotted() && (positioned || bearing);
    }

    /**
     * Whether the contact is stale enough to be dashed: the server's own degraded or stale state,
     * never an age threshold invented here.
     *
     * @return true for a degraded or stale track
     */
    public boolean dashed() {
        return state == ContactState.DEGRADED || state == ContactState.STALE;
    }

    /**
     * The order in which contacts earn a place when the view has room for only some of them.
     *
     * <p>The issue's order: the seat's own designated target first, then contacts it holds a lock on,
     * then those believed hostile (or suspect), then those whose relation is unknown, and everyone
     * else last. Within a rank the report's own order holds.
     */
    public enum Priority {

        /** The seat's own designated target. */
        SELECTED,

        /** A contact this seat holds a live lock on. */
        LOCKED,

        /** Believed hostile or suspect. */
        HOSTILE,

        /** No relation disclosed. */
        UNKNOWN,

        /** Believed neutral or friendly. */
        OTHER
    }
}
