package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.FieldDisclosure;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One observer's whole authoritative knowledge of one target.
 *
 * <p>Two tiers are stored, not one. {@code observedTier} is what the last return earned and never
 * moves without a return; {@code tier} is what survives decay and is what a projection is built
 * at. Keeping them apart is what lets a contact shed depth and get it back from a single
 * observation, instead of the ledger having to remember a separate decay clock per field.
 *
 * <p>{@code spoofed} is server-only. It marks a record whose believed values came from an
 * electronic-warfare effect rather than from the target, so a diagnostic can answer "why is that
 * contact wrong" without the deception ever reaching the observer's payload — which is what
 * "distinguish believed projection from server truth without corrupting truth" means in practice.
 *
 * @param token the per-observer opaque identity
 * @param target the ship this is knowledge of
 * @param state where the contact sits in its lifecycle
 * @param tier the depth that survives decay
 * @param observedTier the depth the last return earned
 * @param confidence the confidence the last return earned
 * @param lastObserved the tick of that return
 * @param provenance where the knowledge came from
 * @param share how far it may travel
 * @param estimate the believed kinematics
 * @param believed the reduced field values
 * @param heldTicks how long this target has been continuously held
 * @param spoofed whether an electronic-warfare effect produced these values
 */
public record ContactRecord(
        ContactToken token,
        ShipKey target,
        ContactState state,
        ScanTier tier,
        ScanTier observedTier,
        Confidence confidence,
        TickStamp lastObserved,
        Provenance provenance,
        SharePolicy share,
        ContactEstimate estimate,
        List<BelievedField> believed,
        int heldTicks,
        boolean spoofed) {

    public ContactRecord {
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(observedTier, "observedTier");
        Objects.requireNonNull(confidence, "confidence");
        Objects.requireNonNull(lastObserved, "lastObserved");
        Objects.requireNonNull(provenance, "provenance");
        Objects.requireNonNull(share, "share");
        Objects.requireNonNull(estimate, "estimate");
        Objects.requireNonNull(believed, "believed");
        believed = List.copyOf(believed);
        if (!observedTier.atLeast(tier)) {
            throw new IllegalArgumentException(
                    "decay cannot deepen a contact: " + tier + " survives a " + observedTier
                            + " observation");
        }
        if (heldTicks < 0) {
            throw new IllegalArgumentException("held ticks must not be negative, got " + heldTicks);
        }
        Map<KnowledgeField, Integer> counts = new EnumMap<>(KnowledgeField.class);
        for (BelievedField field : believed) {
            if (!field.survivesAt(tier)) {
                throw new IllegalArgumentException(
                        field.field() + " holds a " + field.precision() + " value that a " + tier
                                + " contact does not grant");
            }
            FieldDisclosure row = DisclosureMatrix.INSTANCE.row(field.field());
            int count = counts.merge(field.field(), 1, Integer::sum);
            if (count > row.maximumEntries()) {
                throw new IllegalArgumentException(
                        field.field() + " permits " + row.maximumEntries() + " entries, got "
                                + count);
            }
        }
    }

    /**
     * How old this knowledge is.
     *
     * @param now the current tick
     * @return ticks since the last observation, never negative
     */
    public int ageTicks(TickStamp now) {
        Objects.requireNonNull(now, "now");
        long age = now.tick() - lastObserved.tick();
        return (int) Math.max(0L, Math.min(Integer.MAX_VALUE, age));
    }

    /**
     * This record in a new lifecycle state.
     *
     * @param next the new state
     * @return the updated record
     */
    public ContactRecord inState(ContactState next) {
        return new ContactRecord(token, target, next, tier, observedTier, confidence, lastObserved,
                provenance, share, estimate, believed, heldTicks, spoofed);
    }

    /**
     * This record at a shallower surviving tier, having forgotten what that tier never earned.
     *
     * <p>The values go, not just the label. A projector would have filtered them anyway, but a
     * store that keeps a deep reading beside a shallow tier is one careless consumer away from
     * disclosing it — and the point of reducing at observation time is that the server's own copy
     * holds nothing the observer has not earned.
     *
     * @param next the surviving tier
     * @return the updated record
     */
    public ContactRecord shedTo(ScanTier next) {
        Objects.requireNonNull(next, "next");
        if (!tier.atLeast(next)) {
            throw new IllegalArgumentException("shedding cannot deepen a contact");
        }
        List<BelievedField> kept = new ArrayList<>(believed.size());
        for (BelievedField field : believed) {
            if (field.survivesAt(next)) {
                kept.add(field);
            }
        }
        return new ContactRecord(token, target, state, next, observedTier, confidence, lastObserved,
                provenance, share, estimate, kept, heldTicks, spoofed);
    }

    /**
     * This record with its held time reset, which is what a lapse in the track means.
     *
     * @return the updated record
     */
    public ContactRecord unheld() {
        return new ContactRecord(token, target, state, tier, observedTier, confidence, lastObserved,
                provenance, share, estimate, believed, 0, spoofed);
    }
}
