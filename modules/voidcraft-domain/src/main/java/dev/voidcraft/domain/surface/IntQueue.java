package dev.voidcraft.domain.surface;

/**
 * A first-in, first-out queue of ints that reuses its array's front as it drains: the flood fills' work list, shared
 * by {@code ExteriorShellService} (ADR-0148 D2) and the hull surface index (Issue #661) so neither keeps its own.
 */
public final class IntQueue {

    private int[] items;
    private int head;
    private int tail;

    /** A queue with room for 65,536 values before it first grows. */
    public IntQueue() {
        this(1 << 16);
    }

    /**
     * @param capacity the values it holds before it first grows, positive
     */
    public IntQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive: " + capacity);
        }
        items = new int[capacity];
    }

    /**
     * @param value appended at the back
     */
    public void add(int value) {
        if (tail == items.length) {
            int live = tail - head;
            if (live < items.length / 2) {
                System.arraycopy(items, head, items, 0, live);
            } else {
                int[] grown = new int[items.length * 2];
                System.arraycopy(items, head, grown, 0, live);
                items = grown;
            }
            head = 0;
            tail = live;
        }
        items[tail++] = value;
    }

    /** @return the value at the front, removed; only when not {@link #isEmpty()} */
    public int poll() {
        return items[head++];
    }

    /** @return whether it holds nothing */
    public boolean isEmpty() {
        return head == tail;
    }

    /** @return the values it holds */
    public int size() {
        return tail - head;
    }

    /** Empties it, keeping its array. */
    public void clear() {
        head = 0;
        tail = 0;
    }
}
