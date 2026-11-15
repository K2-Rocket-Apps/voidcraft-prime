package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerEdge;
import dev.voidcraft.model.power.PowerEdgeId;
import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerGraphSnapshot;
import dev.voidcraft.model.power.PowerNode;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * Authoritative per-ship power graph.
 *
 * <p>Mutations run on the game thread. Workers receive immutable snapshots or capture pages only.
 * Derived connectivity lives in a {@link ConnectivityEngine}, not here.
 */
@CalledOn(ThreadRole.GAME)
public final class PowerGraph {

    private final ShipKey ship;
    private final Map<PowerNodeId, PowerNode> nodes = new LinkedHashMap<>();
    private final Map<PowerEdgeId, PowerEdge> edges = new LinkedHashMap<>();
    private final Map<PowerNodeId, List<PowerEdgeId>> incident = new LinkedHashMap<>();
    private long version = 1L;
    private long nextNodeId = 1L;
    private long nextEdgeId = 1L;

    public PowerGraph(ShipKey ship) {
        this.ship = Objects.requireNonNull(ship, "ship");
    }

    public ShipKey ship() {
        return ship;
    }

    public long version() {
        return version;
    }

    public int nodeCount() {
        return nodes.size();
    }

    public int edgeCount() {
        return edges.size();
    }

    /** Node count plus edge count, compared to ADR-0003 max-input before a snapshot copy. */
    public int size() {
        return Math.addExact(nodes.size(), edges.size());
    }

    public Optional<PowerNode> node(PowerNodeId id) {
        return Optional.ofNullable(nodes.get(Objects.requireNonNull(id, "id")));
    }

    public Optional<PowerEdge> edge(PowerEdgeId id) {
        return Optional.ofNullable(edges.get(Objects.requireNonNull(id, "id")));
    }

    public List<PowerNode> nodes() {
        return List.copyOf(nodes.values());
    }

    public List<PowerEdge> edges() {
        return List.copyOf(edges.values());
    }

    /**
     * At most {@code limit} edges in insertion order, so a bounded diagnostic sweep does not
     * copy a mega-ship's whole edge list first.
     *
     * @param limit the most edges to return; positive
     * @return a bounded copy
     */
    public List<PowerEdge> edges(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("edge limit must be positive, got " + limit);
        }
        List<PowerEdge> result = new ArrayList<>(Math.min(limit, edges.size()));
        for (PowerEdge edge : edges.values()) {
            if (result.size() == limit) {
                break;
            }
            result.add(edge);
        }
        return List.copyOf(result);
    }

    /**
     * Incident edges of a node in insertion order.
     *
     * @param id the node
     * @return a snapshot of incident edges, empty when the node is unknown
     */
    public List<PowerEdge> incidentEdges(PowerNodeId id) {
        Objects.requireNonNull(id, "id");
        List<PowerEdgeId> ids = incident.get(id);
        if (ids == null) {
            return List.of();
        }
        List<PowerEdge> result = new ArrayList<>(ids.size());
        for (PowerEdgeId edgeId : ids) {
            PowerEdge edge = edges.get(edgeId);
            if (edge != null) {
                result.add(edge);
            }
        }
        return List.copyOf(result);
    }

    /**
     * Conducting incident edges of a conducting node.
     *
     * @param id the node
     * @return conducting neighbours' edges
     */
    public List<PowerEdge> conductingIncident(PowerNodeId id) {
        PowerNode node = nodes.get(Objects.requireNonNull(id, "id"));
        if (node == null || !node.conducting()) {
            return List.of();
        }
        List<PowerEdge> result = new ArrayList<>();
        for (PowerEdge edge : incidentEdges(id)) {
            if (!edge.conducting()) {
                continue;
            }
            PowerNode other = nodes.get(edge.other(id));
            if (other != null && other.conducting()) {
                result.add(edge);
            }
        }
        return result;
    }

    /** Mint the next node id without inserting a node. */
    public PowerNodeId peekNextNodeId() {
        return new PowerNodeId(nextNodeId);
    }

    /** Mint the next edge id without inserting an edge. */
    public PowerEdgeId peekNextEdgeId() {
        return new PowerEdgeId(nextEdgeId);
    }

    public PowerNode apply(PowerGraphMutation.AddNode mutation) {
        PowerNode node = mutation.node();
        if (!node.ship().equals(ship)) {
            throw new IllegalArgumentException("node " + node.id() + " belongs to " + node.ship()
                    + ", not " + ship);
        }
        if (nodes.putIfAbsent(node.id(), node) != null) {
            throw new IllegalArgumentException("duplicate power node " + node.id());
        }
        incident.putIfAbsent(node.id(), new ArrayList<>());
        nextNodeId = Math.max(nextNodeId, node.id().value() + 1L);
        bump();
        return node;
    }

    public void apply(PowerGraphMutation.RemoveNode mutation) {
        PowerNodeId id = mutation.node();
        if (!nodes.containsKey(id)) {
            return;
        }
        List<PowerEdgeId> incidentIds = List.copyOf(incident.getOrDefault(id, List.of()));
        for (PowerEdgeId edgeId : incidentIds) {
            apply(new PowerGraphMutation.RemoveEdge(edgeId));
        }
        nodes.remove(id);
        incident.remove(id);
        bump();
    }

    public PowerEdge apply(PowerGraphMutation.AddEdge mutation) {
        PowerEdge edge = mutation.edge();
        if (!nodes.containsKey(edge.a()) || !nodes.containsKey(edge.b())) {
            throw new IllegalArgumentException("edge " + edge.id() + " names a missing endpoint");
        }
        if (edges.putIfAbsent(edge.id(), edge) != null) {
            throw new IllegalArgumentException("duplicate power edge " + edge.id());
        }
        incident.computeIfAbsent(edge.a(), ignored -> new ArrayList<>()).add(edge.id());
        incident.computeIfAbsent(edge.b(), ignored -> new ArrayList<>()).add(edge.id());
        nextEdgeId = Math.max(nextEdgeId, edge.id().value() + 1L);
        bump();
        return edge;
    }

    public void apply(PowerGraphMutation.RemoveEdge mutation) {
        PowerEdge removed = edges.remove(mutation.edge());
        if (removed == null) {
            return;
        }
        removeIncident(removed.a(), removed.id());
        removeIncident(removed.b(), removed.id());
        bump();
    }

    public void apply(PowerGraphMutation.SetEdgeEnabled mutation) {
        PowerEdge current = requireEdge(mutation.edge());
        edges.put(current.id(), current.withEnabled(mutation.enabled()));
        bump();
    }

    public void apply(PowerGraphMutation.SetEdgeDamaged mutation) {
        PowerEdge current = requireEdge(mutation.edge());
        edges.put(current.id(), current.withDamaged(mutation.damaged()));
        bump();
    }

    public void apply(PowerGraphMutation.SetEdgeCapacity mutation) {
        PowerEdge current = requireEdge(mutation.edge());
        edges.put(current.id(), current.withCapacity(mutation.capacity()));
        bump();
    }

    public void apply(PowerGraphMutation.SetNodeDamaged mutation) {
        PowerNode current = requireNode(mutation.node());
        nodes.put(current.id(), current.withDamaged(mutation.damaged()));
        bump();
    }

    /**
     * Apply any mutation variant.
     *
     * @param mutation the change
     */
    public void apply(PowerGraphMutation mutation) {
        Objects.requireNonNull(mutation, "mutation");
        if (mutation instanceof PowerGraphMutation.AddNode addNode) {
            apply(addNode);
        } else if (mutation instanceof PowerGraphMutation.RemoveNode removeNode) {
            apply(removeNode);
        } else if (mutation instanceof PowerGraphMutation.AddEdge addEdge) {
            apply(addEdge);
        } else if (mutation instanceof PowerGraphMutation.RemoveEdge removeEdge) {
            apply(removeEdge);
        } else if (mutation instanceof PowerGraphMutation.SetEdgeEnabled setEnabled) {
            apply(setEnabled);
        } else if (mutation instanceof PowerGraphMutation.SetEdgeDamaged setDamaged) {
            apply(setDamaged);
        } else if (mutation instanceof PowerGraphMutation.SetEdgeCapacity setCapacity) {
            apply(setCapacity);
        } else if (mutation instanceof PowerGraphMutation.SetNodeDamaged setNodeDamaged) {
            apply(setNodeDamaged);
        } else {
            throw new IllegalArgumentException("unsupported mutation " + mutation);
        }
    }

    /**
     * Remove a node and return the edges that had to be dropped with it.
     *
     * <p>Issue #15's ownership migration reinserts an edge only when both endpoints land on the
     * same successor. Crossing edges stay dropped.
     *
     * @param id the node
     * @return the detached node and its former incident edges, or empty when unknown
     */
    public Optional<DetachedNode> detachNode(PowerNodeId id) {
        Objects.requireNonNull(id, "id");
        PowerNode node = nodes.get(id);
        if (node == null) {
            return Optional.empty();
        }
        List<PowerEdge> dropped = new ArrayList<>();
        List<PowerEdgeId> incidentIds = List.copyOf(incident.getOrDefault(id, List.of()));
        for (PowerEdgeId edgeId : incidentIds) {
            PowerEdge edge = edges.get(edgeId);
            if (edge != null) {
                dropped.add(edge);
                apply(new PowerGraphMutation.RemoveEdge(edgeId));
            }
        }
        nodes.remove(id);
        incident.remove(id);
        bump();
        return Optional.of(new DetachedNode(node, List.copyOf(dropped)));
    }

    /** A node removed from this graph together with the edges that previously touched it. */
    public record DetachedNode(PowerNode node, List<PowerEdge> droppedEdges) {

        public DetachedNode {
            Objects.requireNonNull(node, "node");
            Objects.requireNonNull(droppedEdges, "droppedEdges");
            droppedEdges = List.copyOf(droppedEdges);
        }
    }

    /** Immutable copy safe for a worker. */
    public PowerGraphSnapshot snapshot() {
        return new PowerGraphSnapshot(version, nodes(), edges());
    }

    /** Starts an O(1) owner-thread cursor; each page copies at most 128 node/edge values in total. */
    public PowerGraphCapture captureForPersist() { return captureForPersist(() -> true); }

    PowerGraphCapture captureForPersist(BooleanSupplier stillOwned) {
        long capturedVersion = version;
        long capturedNodeMint = nextNodeId;
        long capturedEdgeMint = nextEdgeId;
        return new PowerGraphCapture(ship, version, nextNodeId, nextEdgeId, size(),
                nodes.values().iterator(), edges.values().iterator(),
                () -> stillOwned.getAsBoolean() && version == capturedVersion
                        && nextNodeId == capturedNodeMint && nextEdgeId == capturedEdgeMint);
    }

    /**
     * Rebuild a graph from a snapshot, including mint counters.
     *
     * @param ship owner
     * @param snapshot copied nodes and edges
     * @return a new live graph
     */
    public static PowerGraph fromSnapshot(ShipKey ship, PowerGraphSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        PowerGraph graph = new PowerGraph(ship);
        for (PowerNode node : snapshot.nodes()) {
            graph.apply(new PowerGraphMutation.AddNode(node.withShip(ship)));
        }
        for (PowerEdge edge : snapshot.edges()) {
            graph.apply(new PowerGraphMutation.AddEdge(edge));
        }
        graph.version = snapshot.topologyVersion();
        return graph;
    }

    public long nextNodeValue() {
        return nextNodeId;
    }

    public long nextEdgeValue() {
        return nextEdgeId;
    }

    public void restoreMintCounters(long nodeMint, long edgeMint) {
        if (nodeMint < 1L || edgeMint < 1L) {
            throw new IllegalArgumentException("mint counters must be positive");
        }
        this.nextNodeId = nodeMint;
        this.nextEdgeId = edgeMint;
    }

    private PowerNode requireNode(PowerNodeId id) {
        PowerNode node = nodes.get(id);
        if (node == null) {
            throw new IllegalArgumentException("unknown power node " + id);
        }
        return node;
    }

    private PowerEdge requireEdge(PowerEdgeId id) {
        PowerEdge edge = edges.get(id);
        if (edge == null) {
            throw new IllegalArgumentException("unknown power edge " + id);
        }
        return edge;
    }

    private void removeIncident(PowerNodeId node, PowerEdgeId edge) {
        List<PowerEdgeId> ids = incident.get(node);
        if (ids != null) {
            ids.remove(edge);
        }
    }

    private void bump() {
        version = Math.addExact(version, 1L);
    }
}
