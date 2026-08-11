package dev.voidcraft.verification.issue2.tick;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The only queue type the model offers.
 *
 * <p>ADR-0002 forbids an unbounded queue anywhere in the architecture, so the
 * constructor rejects a non-positive capacity. Every overflow is counted and
 * attributed, which is what makes the #3 backpressure budgets measurable.</p>
 *
 * <p>Revision 2 added the superseded-entry callback. In revision 1 a coalescing
 * queue replaced an entry and told nobody, so a superseded command was neither
 * applied, rejected, nor acknowledged — which contradicted the ADR's own
 * "nothing is silently dropped" rule.</p>
 */
public final class BoundedQueue<T> {

    public enum Overflow {
        /** Replace the superseded entry with the same coalescing key. */
        COALESCE,
        /** Drop the oldest entry; permitted for presentation-class traffic only. */
        DROP_OLDEST,
        /** Refuse the new entry; the producer receives a rejection. */
        REJECT_NEW
    }

    private final String id;
    private final int capacity;
    private final Overflow overflow;
    private final Function<T, String> coalescingKey;
    private final Deque<T> entries = new ArrayDeque<>();
    private final Map<String, T> byKey = new LinkedHashMap<>();
    private Consumer<T> supersededListener = entry -> { };

    private long accepted;
    private long coalesced;
    private long dropped;
    private long rejected;
    private int highWater;

    public BoundedQueue(String id, int capacity, Overflow overflow, Function<T, String> coalescingKey) {
        if (capacity <= 0) {
            throw new SpecViolation("queue " + id + " declared without a positive capacity; "
                    + "ADR-0002 permits no unbounded queue");
        }
        if (overflow == Overflow.COALESCE && coalescingKey == null) {
            throw new SpecViolation("queue " + id + " uses COALESCE without a coalescing key");
        }
        this.id = id;
        this.capacity = capacity;
        this.overflow = overflow;
        this.coalescingKey = coalescingKey;
    }

    /**
     * Registers the callback that receives every entry this queue supersedes or
     * drops, so the owner can answer for it instead of losing it.
     */
    public BoundedQueue<T> onSuperseded(Consumer<T> listener) {
        this.supersededListener = listener;
        return this;
    }

    public String id() {
        return id;
    }

    public int capacity() {
        return capacity;
    }

    public Overflow overflow() {
        return overflow;
    }

    public boolean offer(T entry) {
        if (overflow == Overflow.COALESCE) {
            String key = coalescingKey.apply(entry);
            T superseded = byKey.get(key);
            if (superseded != null) {
                byKey.put(key, entry);
                entries.remove(superseded);
                entries.addLast(entry);
                coalesced++;
                supersededListener.accept(superseded);
                return true;
            }
            if (entries.size() >= capacity) {
                rejected++;
                return false;
            }
            byKey.put(key, entry);
            entries.addLast(entry);
            accepted++;
            highWater = Math.max(highWater, entries.size());
            return true;
        }

        if (entries.size() >= capacity) {
            if (overflow == Overflow.REJECT_NEW) {
                rejected++;
                return false;
            }
            T evicted = entries.removeFirst();
            dropped++;
            supersededListener.accept(evicted);
        }
        entries.addLast(entry);
        accepted++;
        highWater = Math.max(highWater, entries.size());
        return true;
    }

    /** Removes the first matching entry while preserving the order of everything else. */
    public T pollFirstMatching(java.util.function.Predicate<T> predicate) {
        java.util.Iterator<T> iterator = entries.iterator();
        while (iterator.hasNext()) {
            T entry = iterator.next();
            if (!predicate.test(entry)) {
                continue;
            }
            iterator.remove();
            if (overflow == Overflow.COALESCE) {
                byKey.remove(coalescingKey.apply(entry));
            }
            return entry;
        }
        return null;
    }

    public T poll() {
        T entry = entries.pollFirst();
        if (entry != null && overflow == Overflow.COALESCE) {
            byKey.values().remove(entry);
        }
        return entry;
    }

    /** Returns the entry to the front without counting it as new work. */
    public boolean requeue(T entry) {
        if (entries.size() >= capacity) {
            rejected++;
            return false;
        }
        entries.addFirst(entry);
        if (overflow == Overflow.COALESCE) {
            byKey.put(coalescingKey.apply(entry), entry);
        }
        return true;
    }

    public List<T> drain() {
        List<T> drained = List.copyOf(entries);
        entries.clear();
        byKey.clear();
        return drained;
    }

    /** Read-only snapshot of the current contents; the queue is left untouched. */
    public List<T> view() {
        return List.copyOf(entries);
    }

    public T peek() {
        return entries.peekFirst();
    }

    /** Removes every entry matching the predicate, reporting each to the listener. */
    public int evictMatching(java.util.function.Predicate<T> predicate) {
        List<T> retained = new java.util.ArrayList<>();
        int evicted = 0;
        for (T entry : entries) {
            if (predicate.test(entry)) {
                evicted++;
                supersededListener.accept(entry);
            } else {
                retained.add(entry);
            }
        }
        entries.clear();
        byKey.clear();
        for (T entry : retained) {
            entries.addLast(entry);
            if (overflow == Overflow.COALESCE) {
                byKey.put(coalescingKey.apply(entry), entry);
            }
        }
        return evicted;
    }

    public int size() {
        return entries.size();
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    public long accepted() {
        return accepted;
    }

    public long coalesced() {
        return coalesced;
    }

    public long dropped() {
        return dropped;
    }

    public long rejected() {
        return rejected;
    }

    public int highWater() {
        return highWater;
    }

    public String metrics() {
        return id + "{capacity=" + capacity + ",overflow=" + overflow + ",size=" + entries.size()
                + ",highWater=" + highWater + ",accepted=" + accepted + ",coalesced=" + coalesced
                + ",dropped=" + dropped + ",rejected=" + rejected + "}";
    }
}
