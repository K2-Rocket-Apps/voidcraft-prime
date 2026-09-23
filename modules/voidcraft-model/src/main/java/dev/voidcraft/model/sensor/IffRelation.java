package dev.voidcraft.model.sensor;

import java.util.Objects;
import java.util.Optional;

/**
 * What one disclosed {@link KnowledgeField#IFF_RELATION} bucket means: the believed allegiance of a
 * contact, on the field's coarse scale.
 *
 * <p>{@link DisclosureMatrix} discloses the relation as a {@link DisclosedValue.Bucket} of
 * {@link DisclosureMatrix#COARSE_BUCKETS} buckets and, until Issue #216, nothing said which bucket was
 * which side, so every display drew a disclosed relation as a bare bucket number. This enum is that
 * missing half of the contract, in the one module both the server's reduction and every client
 * already share. It adds no field and no precision: it names the four values the existing four-bucket
 * scale already carries, in bucket order.
 *
 * <p>The order runs from most to least threatening so that "the bucket below" is never mistaken
 * for "friendlier". It is the four standard identities a crew needs at a glance, and nothing more.
 * <b>Unknown is not one of them</b>: a relation the observer has not earned is absent from the
 * projection, and {@link #of} returns empty for it rather than any of these values. A display that
 * drew an undisclosed relation as {@link #NEUTRAL} would be telling the crew something nobody sent.
 *
 * <p>The relation is believed, not authoritative ({@link KnowledgeField#IFF_RELATION}'s own javadoc):
 * it is exactly what spoofing targets, so a display must never treat it as ground truth either.
 */
public enum IffRelation {

    /** Believed hostile: bucket 0. */
    HOSTILE,

    /** Believed suspect: behaving like a threat without being confirmed as one. Bucket 1. */
    SUSPECT,

    /** Believed neutral: neither side. Bucket 2. */
    NEUTRAL,

    /** Believed friendly: own side or allied. Bucket 3. */
    FRIENDLY;

    /**
     * The relation one disclosed bucket names.
     *
     * @param bucket the disclosed {@code IFF_RELATION} value
     * @return the relation, or empty when the bucket is not on the field's own coarse scale — a
     *     value no valid projection can carry, and which is therefore read as unknown rather than
     *     guessed
     */
    public static Optional<IffRelation> of(DisclosedValue.Bucket bucket) {
        Objects.requireNonNull(bucket, "bucket");
        int scale = DisclosureMatrix.INSTANCE.row(KnowledgeField.IFF_RELATION).coarseScale();
        if (bucket.bucketCount() != scale || scale != values().length) {
            return Optional.empty();
        }
        return Optional.of(values()[bucket.index()]);
    }

    /**
     * The bucket a producer discloses this relation as.
     *
     * @return the bucket on the field's coarse scale
     */
    public DisclosedValue.Bucket bucket() {
        return new DisclosedValue.Bucket(ordinal(), values().length);
    }
}
