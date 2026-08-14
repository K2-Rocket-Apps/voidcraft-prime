package dev.voidcraft.model.power;

import java.util.List;
import java.util.Objects;

/**
 * Immutable copy of a ship's power graph for a worker thread.
 *
 * <p>The lists are unmodifiable. A worker may build a private mutable graph from them; it must not
 * be given the live graph. {@link #size()} is the input-bound quantity compared to ADR-0003's
 * max-input.
 *
 * @param topologyVersion live graph version at copy time
 * @param nodes copied nodes
 * @param edges copied edges
 */
public record PowerGraphSnapshot(long topologyVersion, List<PowerNode> nodes, List<PowerEdge> edges) {

    public PowerGraphSnapshot {
        Objects.requireNonNull(nodes, "nodes");
        Objects.requireNonNull(edges, "edges");
        if (topologyVersion <= 0L) {
            throw new IllegalArgumentException(
                    "topology version must be positive, got " + topologyVersion);
        }
        nodes = List.copyOf(nodes);
        edges = List.copyOf(edges);
    }

    /** Node count plus edge count, the job input size. */
    public int size() {
        return Math.addExact(nodes.size(), edges.size());
    }
}
