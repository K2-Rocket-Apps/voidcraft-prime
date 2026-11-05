package dev.voidcraft.model.weapon;

import dev.voidcraft.model.damage.EnergyAccount;
import java.util.EnumMap;
import java.util.Map;

/**
 * Exact EU conservation ledger for one Nullstar detonation.
 *
 * <p>Invariant after every mutation: {@code pool + inFlight + sum(buckets) == budget}. Energy is
 * only ever moved, never created or destroyed. Every mutating method validates first and throws
 * {@link IllegalArgumentException} on a negative amount or an over-draw without changing state; the
 * domain layer catches that, counts a fault and logs it rather than failing the tick loop.
 */
public final class NullstarLedger {

    /** Where spent energy ended up. */
    public enum Bucket {
        SHIELD,
        FIELD,
        ARMOR,
        INTEGRITY,
        INTEGRITY_STOPPED,
        PERSONNEL_PATH,
        PERSONNEL_RADIAL,
        TERRAIN,
        DISSIPATED_VACUUM,
        DISSIPATED_HELD,
        DISSIPATED_RADIUS,
        DISSIPATED_TICK_CAP,
        DISSIPATED_UNLOADED,
        DISSIPATED_REFUSED,
        DISSIPATED_LATE
    }

    /**
     * An immutable copy of the books.
     *
     * @param budget the shot's EU
     * @param pool unspent
     * @param inFlight submitted, unanswered
     * @param buckets every bucket's total
     */
    public record Snapshot(long budget, long pool, long inFlight, Map<Bucket, Long> buckets) {
        public Snapshot {
            buckets = Map.copyOf(buckets);
        }

        public long get(Bucket b) {
            return buckets.getOrDefault(b, 0L);
        }

        /** True when {@code pool + inFlight + sum(buckets) == budget}. */
        public boolean balanced() {
            long sum = pool + inFlight;
            for (long v : buckets.values()) {
                sum += v;
            }
            return sum == budget;
        }
    }

    private final long budget;
    private final long[] buckets = new long[Bucket.values().length];
    private long pool;
    private long inFlight;

    private NullstarLedger(long budget) {
        this.budget = budget;
        this.pool = budget;
    }

    /**
     * A fresh ledger with the whole budget in the pool.
     *
     * @param budget shot EU, at least zero
     * @return the ledger
     */
    public static NullstarLedger open(long budget) {
        nonNegative(budget);
        return new NullstarLedger(budget);
    }

    public long budget() {
        return budget;
    }

    public long pool() {
        return pool;
    }

    public long inFlight() {
        return inFlight;
    }

    public long get(Bucket b) {
        return buckets[b.ordinal()];
    }

    /** Move {@code eu} from the pool to in-flight (a pulse has been handed to a resolver). */
    public void submit(long eu) {
        nonNegative(eu);
        requireAtMost(eu, pool, "pool");
        pool -= eu;
        inFlight += eu;
    }

    /**
     * Settle one resolved pulse: its account's terms move from in-flight to buckets and its
     * {@code leftoverExit} (plus any energy the account did not cover) returns to the pool.
     *
     * @param acct the resolved account; {@code incoming} must not exceed in-flight
     * @param volume true for a radial/volume pulse (personnel go to {@code PERSONNEL_RADIAL})
     */
    public void settle(EnergyAccount acct, boolean volume) {
        long incoming = acct.incoming();
        requireAtMost(incoming, inFlight, "in-flight");
        long spent = (long) acct.shieldAbsorbed() + acct.fieldAbsorbed() + acct.armorSpent()
                + acct.toughnessSpent() + acct.stopped() + acct.personnelAbsorbed();
        long back = incoming - spent;
        if (back < 0) {
            throw new IllegalArgumentException("account spends " + spent + " > incoming " + incoming);
        }
        inFlight -= incoming;
        add(Bucket.SHIELD, acct.shieldAbsorbed());
        add(Bucket.FIELD, acct.fieldAbsorbed());
        add(Bucket.ARMOR, acct.armorSpent());
        add(Bucket.INTEGRITY, acct.toughnessSpent());
        add(Bucket.INTEGRITY_STOPPED, acct.stopped());
        add(volume ? Bucket.PERSONNEL_RADIAL : Bucket.PERSONNEL_PATH, acct.personnelAbsorbed());
        pool += back;
    }

    /** A submitted pulse was refused by its resolver: in-flight to {@code DISSIPATED_REFUSED}. */
    public void refuse(long eu) {
        nonNegative(eu);
        requireAtMost(eu, inFlight, "in-flight");
        inFlight -= eu;
        add(Bucket.DISSIPATED_REFUSED, eu);
    }

    /** Spend directly from the pool into a bucket. */
    public void spendFromPool(Bucket b, long eu) {
        nonNegative(eu);
        requireAtMost(eu, pool, "pool");
        pool -= eu;
        add(b, eu);
    }

    /** Return energy previously booked to a bucket back to the pool. */
    public void refundToPool(Bucket b, long eu) {
        nonNegative(eu);
        requireAtMost(eu, buckets[b.ordinal()], b.name());
        buckets[b.ordinal()] -= eu;
        pool += eu;
    }

    /** Move whatever is left in the pool into {@code b}. */
    public void closeRemainder(Bucket b) {
        add(b, pool);
        pool = 0;
    }

    /** Close the books: any energy still in flight is booked as {@code DISSIPATED_LATE}. */
    public void close() {
        add(Bucket.DISSIPATED_LATE, inFlight);
        inFlight = 0;
    }

    /** @return an immutable copy of the books */
    public Snapshot snapshot() {
        Map<Bucket, Long> copy = new EnumMap<>(Bucket.class);
        for (Bucket b : Bucket.values()) {
            copy.put(b, buckets[b.ordinal()]);
        }
        return new Snapshot(budget, pool, inFlight, copy);
    }

    /** True when {@code pool + inFlight + sum(buckets) == budget}. */
    public boolean balanced() {
        long sum = pool + inFlight;
        for (long v : buckets) {
            sum += v;
        }
        return sum == budget;
    }

    private void add(Bucket b, long eu) {
        buckets[b.ordinal()] += eu;
    }

    private static void nonNegative(long eu) {
        if (eu < 0) {
            throw new IllegalArgumentException("energy must not be negative, got " + eu);
        }
    }

    private static void requireAtMost(long eu, long available, String from) {
        if (eu > available) {
            throw new IllegalArgumentException("over-draw: " + eu + " > " + from + " " + available);
        }
    }
}
