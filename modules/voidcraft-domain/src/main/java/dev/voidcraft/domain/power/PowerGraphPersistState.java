package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerGraphSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/**
 * One ship's durable power configuration: nodes, edges, version, and mint counters.
 *
 * <p>This is exactly ADR-0012 Decision D7's persisted set. Network ids, spanning-forest state,
 * and dirty cursors are absent on purpose; a reload reconstructs them by attaching an engine.
 *
 * @param ship the owning ship
 * @param snapshot the immutable node and edge set with its topology version
 * @param nodeMint the next node id the graph would mint
 * @param edgeMint the next edge id the graph would mint
 */
public record PowerGraphPersistState(
        ShipKey ship, PowerGraphSnapshot snapshot, long nodeMint, long edgeMint) {

    public PowerGraphPersistState {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(snapshot, "snapshot");
        if (nodeMint < 1L || edgeMint < 1L) {
            throw new IllegalArgumentException("mint counters must be positive, got node "
                    + nodeMint + " edge " + edgeMint);
        }
    }

    /**
     * Capture the persistable state of a live graph.
     *
     * @param graph the live graph
     * @return the durable state
     */
    public static PowerGraphPersistState of(PowerGraph graph) {
        Objects.requireNonNull(graph, "graph");
        return new PowerGraphPersistState(
                graph.ship(), graph.snapshot(), graph.nextNodeValue(), graph.nextEdgeValue());
    }
}
