package dev.voidcraft.model.firecontrol;

import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.Objects;
import java.util.Optional;

/**
 * What the server decided became of one press of a Tactical seat's fire or launch key (ADR-0067).
 *
 * <p>Every field is the server's committed answer, and each is carried only for the outcomes it
 * describes, so a client cannot draw a shield hit on a miss or a block count on a refusal. The
 * struck ship is never named by any server identity: only by the seat's own {@link ContactToken},
 * and only when the seat already holds a contact on it, so a result discloses nothing the seat's
 * Science report does not. The struck face's charge is deliberately absent — that field is gated to
 * {@code SENSORS} (ADR-0031), and a gunner learns what its own shot did: which face, how much of
 * the shot the face absorbed, and whether that collapsed it, which the shield-impact effect already
 * shows everyone in sight.
 *
 * @param sequence the press's identity: the fire command's own sequence, or a console-minted one for
 *     a press refused before anything was submitted
 * @param mount which key
 * @param slot the mount's slot as the console numbers it (W1, L1), 0 when unknown
 * @param outcome what happened
 * @param refusal why nothing fired, present exactly when {@code outcome} is {@link FireOutcome#REFUSED}
 * @param cooldownSeconds for a {@link FireRefusal#COOLDOWN} refusal, whole seconds until the mount may
 *     fire again; 0 otherwise
 * @param relation whether the struck or targeted ship is the seat's designated one
 * @param contact the seat's own contact on that ship, present exactly for
 *     {@link FireTargetRelation#DESIGNATED} and {@link FireTargetRelation#OTHER_CONTACT}
 * @param face the shield face the shot met, when it met one
 * @param absorbed how much of the shot's energy that face absorbed
 * @param faceCollapsed whether this shot collapsed that face
 * @param blocksDamaged hull blocks the shot damaged and left standing
 * @param blocksDestroyed hull blocks the shot destroyed
 * @param componentsHit components the shot struck
 * @param mountFacing the hull direction the firing mount faces, for a miss
 * @param offAxisDegrees for a miss, how far off the mount's axis the seat believes its designated
 *     contact lies, in whole degrees; -1 when the seat has no designated contact to measure
 * @param rangeMetres for a miss, how far away the seat believes its designated contact is; -1 when
 *     unknown
 * @param maxRangeMetres how far the mount reaches; 0 when not reported
 */
public record FireResult(
        long sequence,
        FireMount mount,
        int slot,
        FireOutcome outcome,
        Optional<FireRefusal> refusal,
        int cooldownSeconds,
        FireTargetRelation relation,
        Optional<ContactToken> contact,
        Optional<ShieldRegion> face,
        int absorbed,
        boolean faceCollapsed,
        int blocksDamaged,
        int blocksDestroyed,
        int componentsHit,
        Optional<ShieldRegion> mountFacing,
        int offAxisDegrees,
        int rangeMetres,
        int maxRangeMetres) {

    /** The highest slot a result names, matching the readiness report's row ceiling. */
    public static final int MAXIMUM_SLOT = 255;

    /** The largest count, energy, range or duration any field carries; wider values saturate. */
    public static final int MAXIMUM_VALUE = 65_535;

    public FireResult {
        Objects.requireNonNull(mount, "mount");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(refusal, "refusal");
        Objects.requireNonNull(relation, "relation");
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(face, "face");
        Objects.requireNonNull(mountFacing, "mountFacing");
        if (sequence <= 0L) {
            throw new IllegalArgumentException("a result's sequence must be positive, got " + sequence);
        }
        if (slot < 0 || slot > MAXIMUM_SLOT) {
            throw new IllegalArgumentException("slot is outside 0.." + MAXIMUM_SLOT + ": " + slot);
        }
        if ((outcome == FireOutcome.REFUSED) != refusal.isPresent()) {
            throw new IllegalArgumentException("a refusal reason travels exactly with a REFUSED outcome");
        }
        if (cooldownSeconds != 0 && refusal.orElse(null) != FireRefusal.COOLDOWN) {
            throw new IllegalArgumentException("a cooldown travels only with a COOLDOWN refusal");
        }
        boolean named = relation == FireTargetRelation.DESIGNATED || relation == FireTargetRelation.OTHER_CONTACT;
        if (named != contact.isPresent()) {
            throw new IllegalArgumentException("a contact travels exactly with a relation that names one");
        }
        boolean struck = outcome == FireOutcome.HIT_SHIELD || outcome == FireOutcome.HIT_HULL;
        if (!struck && (face.isPresent() || absorbed != 0 || faceCollapsed)) {
            throw new IllegalArgumentException("shield detail travels only with a shield or hull hit");
        }
        if (outcome == FireOutcome.HIT_SHIELD && face.isEmpty()) {
            throw new IllegalArgumentException("a shield hit names its face");
        }
        boolean hull = outcome == FireOutcome.HIT_HULL || outcome == FireOutcome.HIT_OWN_HULL;
        if (!hull && (blocksDamaged != 0 || blocksDestroyed != 0 || componentsHit != 0)) {
            throw new IllegalArgumentException("hull detail travels only with a hull hit");
        }
        if (outcome != FireOutcome.MISS && (mountFacing.isPresent() || offAxisDegrees != -1 || rangeMetres != -1)) {
            throw new IllegalArgumentException("aim detail travels only with a miss");
        }
        if (offAxisDegrees < -1 || offAxisDegrees > 180) {
            throw new IllegalArgumentException("offAxisDegrees is outside -1..180: " + offAxisDegrees);
        }
        requireRange(cooldownSeconds, 0, "cooldownSeconds");
        requireRange(absorbed, 0, "absorbed");
        requireRange(blocksDamaged, 0, "blocksDamaged");
        requireRange(blocksDestroyed, 0, "blocksDestroyed");
        requireRange(componentsHit, 0, "componentsHit");
        requireRange(rangeMetres, -1, "rangeMetres");
        requireRange(maxRangeMetres, 0, "maxRangeMetres");
    }

    private static void requireRange(int value, int minimum, String name) {
        if (value < minimum || value > MAXIMUM_VALUE) {
            throw new IllegalArgumentException(name + " is outside " + minimum + ".." + MAXIMUM_VALUE + ": " + value);
        }
    }

    /**
     * Clamps a count into the range every numeric field carries.
     *
     * @param value any non-negative count
     * @return the value, saturated at {@link #MAXIMUM_VALUE}
     */
    public static int saturate(long value) {
        return (int) Math.max(0L, Math.min(MAXIMUM_VALUE, value));
    }

    /**
     * A press that fired nothing.
     *
     * @param sequence the press's identity
     * @param mount which key
     * @param slot the mount's slot, 0 when unknown
     * @param refusal why
     * @param cooldownSeconds whole seconds left, for a cooldown; 0 otherwise
     * @return the result
     */
    public static FireResult refused(
            long sequence, FireMount mount, int slot, FireRefusal refusal, int cooldownSeconds) {
        return new FireResult(sequence, mount, slot, FireOutcome.REFUSED, Optional.of(refusal),
                refusal == FireRefusal.COOLDOWN ? saturate(cooldownSeconds) : 0,
                FireTargetRelation.NONE, Optional.empty(), Optional.empty(), 0, false, 0, 0, 0,
                Optional.empty(), -1, -1, 0);
    }

    /**
     * A result with no refusal, no shield, hull or aim detail, aimed at or striking one ship.
     *
     * @param sequence the press's identity
     * @param mount which key
     * @param slot the mount's slot
     * @param outcome what happened
     * @param relation the struck or targeted ship's relation to the seat's designation
     * @param contact the seat's contact on it, when the relation names one
     * @param maxRangeMetres how far the mount reaches, 0 when not reported
     * @return the result
     */
    public static FireResult plain(long sequence, FireMount mount, int slot, FireOutcome outcome,
            FireTargetRelation relation, Optional<ContactToken> contact, int maxRangeMetres) {
        return new FireResult(sequence, mount, slot, outcome, Optional.empty(), 0, relation, contact,
                Optional.empty(), 0, false, 0, 0, 0, Optional.empty(), -1, -1, saturate(maxRangeMetres));
    }
}
