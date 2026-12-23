package dev.voidcraft.engine.body;

/**
 * The number of one body in one region. A body keeps it for life, and the number of a body that is gone is not used
 * again. Bodies are always worked through in the order of this number, never in the order they were added.
 */
public record BodyId(long value) implements Comparable<BodyId> {

    public BodyId {
        if (value <= 0) {
            throw new IllegalArgumentException("a body number starts at 1, got " + value);
        }
    }

    @Override
    public int compareTo(BodyId other) {
        return Long.compare(value, other.value);
    }

    @Override
    public String toString() {
        return "body " + value;
    }
}
