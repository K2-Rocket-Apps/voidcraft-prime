package dev.voidcraft.domain.content;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.IntSupplier;

/**
 * The one cap on durable records (ADR-0109 D8, D12): the records {@code space-objects.dat} holds, object state,
 * discoveries and vessel bindings together, against {@code durable_state_records}.
 *
 * <p>Each kind of record registers a holder that says how many it has, so the cap is judged against what is held now,
 * never against a counter that could drift. The cap is on <i>new</i> records. A holder that holds more than the cap
 * (the cap was lowered, or a file written under a larger one was loaded) keeps every record and admits no more.
 *
 * <p>Thread ownership: the server game thread.
 */
public final class RecordCap {

    private final List<IntSupplier> holders = new ArrayList<>();
    private int capacity;

    /**
     * @param capacity the most records the holders may be brought to by new ones; at least one
     */
    public RecordCap(int capacity) {
        setCapacity(capacity);
    }

    /**
     * @param holder how many records some kind of record holds, read each time the cap is asked
     */
    public void add(IntSupplier holder) {
        holders.add(Objects.requireNonNull(holder, "holder"));
    }

    /**
     * @param newCapacity the new cap, at least one; no record is dropped when it is lowered
     */
    public void setCapacity(int newCapacity) {
        if (newCapacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1, got " + newCapacity);
        }
        this.capacity = newCapacity;
    }

    /** @return the cap */
    public int capacity() {
        return capacity;
    }

    /** @return how many records every holder holds together */
    public int used() {
        long total = 0L;
        for (IntSupplier holder : holders) {
            total += holder.getAsInt();
        }
        return (int) Math.min(Integer.MAX_VALUE, total);
    }

    /** @return whether one more record may be made: the holders are under the cap */
    public boolean hasRoom() {
        return used() < capacity;
    }
}
