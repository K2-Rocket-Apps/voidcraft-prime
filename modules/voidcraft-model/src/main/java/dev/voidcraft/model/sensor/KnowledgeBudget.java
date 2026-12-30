package dev.voidcraft.model.sensor;

import java.util.List;
import java.util.Objects;

/**
 * The per-observer storage and bandwidth ceiling for sensor knowledge at one ADR-0003 scale tier.
 *
 * <p>ADR-0003 gives the sensor-knowledge replication class 5% of the per-observer byte budget and
 * bounds an observer's whole interest set. This record turns those two numbers into the ones a
 * knowledge implementation actually needs: how many contacts an observer may hold, how many of
 * them may be deep, and how long a full refresh of the set is allowed to take.
 *
 * <p>The constructor refuses a budget that cannot service its own contact set inside its refresh
 * window. That is the check worth having: "we allow 256 contacts" and "we allow 4.8 KiB/s" are
 * individually plausible and jointly impossible, and nothing else in the stack would have noticed.
 * The first draft of these numbers was exactly that pairing, and this check is what caught it.
 *
 * <p>The refresh window is eight seconds rather than one tick. Sensor knowledge coalesces, so an
 * observer is owed the current value of each contact rather than every intermediate one, and a
 * contact that has not been re-observed has nothing new to send anyway. The window is what a full
 * sweep of a saturated set is allowed to take; a late join is a baseline transfer under ADR-0003's
 * separate snapshot budget, not a refresh.
 *
 * @param tierId the ADR-0003 tier this budget belongs to
 * @param observers how many observers the tier plans for, positive
 * @param interestSetMaximum the tier's whole-interest-set bound from ADR-0003, positive
 * @param maximumContacts contacts one observer may hold, positive and within the interest set
 * @param maximumDeepContacts how many of those may be at {@link ScanTier#DEEP}, positive
 * @param contactUpdateBytes wire cost of refreshing one contact below {@code DEEP}, positive
 * @param deepContactUpdateBytes wire cost of refreshing one deep contact, at least the shallow cost
 * @param bytesPerSecond the sensor-knowledge share of the per-observer budget, positive
 * @param refreshWindowSeconds how long a full sweep of the contact set may take, positive
 */
public record KnowledgeBudget(
        String tierId,
        int observers,
        int interestSetMaximum,
        int maximumContacts,
        int maximumDeepContacts,
        int contactUpdateBytes,
        int deepContactUpdateBytes,
        int bytesPerSecond,
        int refreshWindowSeconds) {

    /**
     * Worst-case wire cost of one contact below {@link ScanTier#DEEP}, measured against the real
     * payload format rather than estimated. {@code KnowledgeBudgetCostTest} in
     * {@code voidcraft-replication} encodes a maximally populated contact and fails if it grows
     * past this. 248 since ADR-0134's {@code HULL_SILHOUETTE} flag (two bytes) took a saturated {@code BETTER}
     * Tactical contact to 242; every tier's refresh cycle still fits its share.
     */
    public static final int CONTACT_BYTES = 248;

    /**
     * Worst-case wire cost of one {@link ScanTier#DEEP} contact, measured the same way. 1600 since ADR-0152 Amendment
     * 9's life-sign fields (a presence flag and six banded region counts) took a saturated deep Science contact to
     * 1592. 1968 since ADR-0191 (the targeting plan's R1): a Tactical seat is told every Science field beside its own
     * mount and weakness fields, 1954 B saturated. A Conn seat, which holds every domain, already cost 1963 B and was
     * never measured; {@code KnowledgeBudgetCostTest} now measures it too.
     */
    public static final int DEEP_CONTACT_BYTES = 1968;

    /**
     * S — Patrol: 24 KiB/s per observer, 5% of it here. A 9 s refresh window since ADR-0191: three saturated 1968 B
     * deep contacts and seventeen shallow ones take 10,120 B, past 8 s of the share and inside 9.
     */
    public static final KnowledgeBudget PATROL = new KnowledgeBudget(
            "S", 8, 256, 20, 3, CONTACT_BYTES, DEEP_CONTACT_BYTES, 1228, 9);

    /** L — Capital: 64 KiB/s per observer. */
    public static final KnowledgeBudget CAPITAL = new KnowledgeBudget(
            "L", 32, 1024, 56, 7, CONTACT_BYTES, DEEP_CONTACT_BYTES, 3276, 8);

    /** M — Mega: 96 KiB/s per observer. */
    public static final KnowledgeBudget MEGA = new KnowledgeBudget(
            "M", 48, 2048, 80, 10, CONTACT_BYTES, DEEP_CONTACT_BYTES, 4915, 8);

    /** Fleet: 128 KiB/s per observer. */
    public static final KnowledgeBudget FLEET = new KnowledgeBudget(
            "Fleet", 64, 2048, 96, 12, CONTACT_BYTES, DEEP_CONTACT_BYTES, 6553, 8);

    public KnowledgeBudget {
        Objects.requireNonNull(tierId, "tierId");
        if (tierId.isBlank()) {
            throw new IllegalArgumentException("tier id must not be blank");
        }
        requirePositive(observers, "observers");
        requirePositive(interestSetMaximum, "interestSetMaximum");
        requirePositive(maximumContacts, "maximumContacts");
        requirePositive(maximumDeepContacts, "maximumDeepContacts");
        requirePositive(contactUpdateBytes, "contactUpdateBytes");
        requirePositive(deepContactUpdateBytes, "deepContactUpdateBytes");
        requirePositive(bytesPerSecond, "bytesPerSecond");
        requirePositive(refreshWindowSeconds, "refreshWindowSeconds");
        if (maximumDeepContacts > maximumContacts) {
            throw new IllegalArgumentException(
                    "deep contacts cannot outnumber contacts: " + maximumDeepContacts
                            + " > " + maximumContacts);
        }
        if (maximumContacts > interestSetMaximum) {
            throw new IllegalArgumentException(
                    "contacts alone cannot exceed the whole interest set: " + maximumContacts
                            + " > " + interestSetMaximum);
        }
        if (deepContactUpdateBytes < contactUpdateBytes) {
            throw new IllegalArgumentException("a deep update cannot be cheaper than a shallow one");
        }
        long cycle = (long) (maximumContacts - maximumDeepContacts) * contactUpdateBytes
                + (long) maximumDeepContacts * deepContactUpdateBytes;
        long allowance = (long) bytesPerSecond * refreshWindowSeconds;
        if (cycle > allowance) {
            throw new IllegalArgumentException(
                    "tier " + tierId + " cannot refresh " + maximumContacts + " contacts in "
                            + refreshWindowSeconds + "s: " + cycle + " B needed, "
                            + allowance + " B allowed");
        }
    }

    /** The four approved tiers, in ADR-0003 order. */
    public static List<KnowledgeBudget> approved() {
        return List.of(PATROL, CAPITAL, MEGA, FLEET);
    }

    /**
     * Worst-case bytes to refresh every contact an observer may hold once.
     *
     * <p>This is also the snapshot size for a late join: a joining observer receives its whole
     * contact set, and the set is capped, so the snapshot is capped.
     *
     * @return the bytes
     */
    public int fullCycleBytes() {
        return (maximumContacts - maximumDeepContacts) * contactUpdateBytes
                + maximumDeepContacts * deepContactUpdateBytes;
    }

    /**
     * Worst-case sensor-knowledge egress for the whole tier, in bytes per second.
     *
     * @return every observer's steady share added up
     */
    public long tierBytesPerSecond() {
        return (long) observers * bytesPerSecond;
    }

    private static void requirePositive(int value, String name) {
        if (value < 1) {
            throw new IllegalArgumentException(name + " must be positive, got " + value);
        }
    }
}
