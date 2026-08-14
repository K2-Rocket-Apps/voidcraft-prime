package dev.voidcraft.model.power;

import java.util.Objects;

/**
 * One undirected connection between two power nodes.
 *
 * <p>Endpoints are stored with the smaller node id first so the same physical link cannot exist
 * twice under swapped arguments. A breaker or switch is an {@code enabled} flag on this edge;
 * Issue #15 maps a breaker component onto the incident flags together.
 *
 * @param id stable edge identity
 * @param a endpoint with the smaller node id
 * @param b endpoint with the larger node id
 * @param capacity non-negative abstract throughput; zero does not conduct
 * @param enabled whether a breaker/switch currently allows flow
 * @param damaged whether the link is physically broken
 */
public record PowerEdge(
        PowerEdgeId id,
        PowerNodeId a,
        PowerNodeId b,
        int capacity,
        boolean enabled,
        boolean damaged) {

    public PowerEdge {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(a, "a");
        Objects.requireNonNull(b, "b");
        if (a.equals(b)) {
            throw new IllegalArgumentException("a power edge cannot be a self-loop on " + a);
        }
        if (capacity < 0) {
            throw new IllegalArgumentException("edge capacity must not be negative, got " + capacity);
        }
        if (a.value() > b.value()) {
            PowerNodeId swap = a;
            a = b;
            b = swap;
        }
    }

    /** Whether this edge currently connects its endpoints. */
    public boolean conducting() {
        return enabled && !damaged && capacity > 0;
    }

    /**
     * The other endpoint of this undirected edge.
     *
     * @param node one endpoint
     * @return the opposite endpoint
     */
    public PowerNodeId other(PowerNodeId node) {
        Objects.requireNonNull(node, "node");
        if (node.equals(a)) {
            return b;
        }
        if (node.equals(b)) {
            return a;
        }
        throw new IllegalArgumentException(node + " is not an endpoint of " + this);
    }

    /**
     * A copy with a different enabled flag.
     *
     * @param nextEnabled the new switch state
     * @return an edge with the same identity and endpoints
     */
    public PowerEdge withEnabled(boolean nextEnabled) {
        return new PowerEdge(id, a, b, capacity, nextEnabled, damaged);
    }

    /**
     * A copy with a different damage flag.
     *
     * @param nextDamaged the new flag
     * @return an edge with the same identity and endpoints
     */
    public PowerEdge withDamaged(boolean nextDamaged) {
        return new PowerEdge(id, a, b, capacity, enabled, nextDamaged);
    }

    /**
     * A copy with a different capacity.
     *
     * @param nextCapacity the new throughput
     * @return an edge with the same identity and endpoints
     */
    public PowerEdge withCapacity(int nextCapacity) {
        return new PowerEdge(id, a, b, nextCapacity, enabled, damaged);
    }
}
