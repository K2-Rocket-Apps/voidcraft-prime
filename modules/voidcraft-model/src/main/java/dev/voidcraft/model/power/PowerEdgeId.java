package dev.voidcraft.model.power;

/**
 * Stable identity of one undirected power-graph edge.
 *
 * @param value the identity, positive
 */
public record PowerEdgeId(long value) {

    public PowerEdgeId {
        if (value <= 0L) {
            throw new IllegalArgumentException("power edge id must be positive, got " + value);
        }
    }

    @Override
    public String toString() {
        return "power-edge#" + value;
    }
}
