package dev.voidcraft.model.power;

import java.util.Objects;

/**
 * An authoritative change to a ship's power graph.
 *
 * <p>Mutations are applied on the game thread in P2 or P8. Derived connectivity is published later
 * in P4 from an immutable snapshot; a worker never applies one of these to live state.
 */
public sealed interface PowerGraphMutation {

    /** Insert a node. Duplicate ids are refused by the graph. */
    record AddNode(PowerNode node) implements PowerGraphMutation {

        public AddNode {
            Objects.requireNonNull(node, "node");
        }
    }

    /** Remove a node and every incident edge. */
    record RemoveNode(PowerNodeId node) implements PowerGraphMutation {

        public RemoveNode {
            Objects.requireNonNull(node, "node");
        }
    }

    /** Insert an undirected edge. Duplicate ids are refused. */
    record AddEdge(PowerEdge edge) implements PowerGraphMutation {

        public AddEdge {
            Objects.requireNonNull(edge, "edge");
        }
    }

    /** Remove one edge. */
    record RemoveEdge(PowerEdgeId edge) implements PowerGraphMutation {

        public RemoveEdge {
            Objects.requireNonNull(edge, "edge");
        }
    }

    /** Toggle a breaker/switch on one edge. */
    record SetEdgeEnabled(PowerEdgeId edge, boolean enabled) implements PowerGraphMutation {

        public SetEdgeEnabled {
            Objects.requireNonNull(edge, "edge");
        }
    }

    /** Mark an edge damaged or repaired. */
    record SetEdgeDamaged(PowerEdgeId edge, boolean damaged) implements PowerGraphMutation {

        public SetEdgeDamaged {
            Objects.requireNonNull(edge, "edge");
        }
    }

    /** Isolate or restore a node. Incident conduction follows {@link PowerNode#conducting()}. */
    record SetNodeDamaged(PowerNodeId node, boolean damaged) implements PowerGraphMutation {

        public SetNodeDamaged {
            Objects.requireNonNull(node, "node");
        }
    }

    /** Change an edge's throughput. Capacity zero stops conduction. */
    record SetEdgeCapacity(PowerEdgeId edge, int capacity) implements PowerGraphMutation {

        public SetEdgeCapacity {
            Objects.requireNonNull(edge, "edge");
        }
    }
}
