package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerChecksum;
import dev.voidcraft.model.power.PowerEdge;
import dev.voidcraft.model.power.PowerEdgeId;
import dev.voidcraft.model.power.PowerIsolationCause;
import dev.voidcraft.model.power.PowerNetworkAggregates;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNode;
import dev.voidcraft.model.power.PowerNodeContribution;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPublishedView;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Session-stable network assignment plus the spanning-forest edges that justify it.
 *
 * <p>Hash iteration is avoided: every map is insertion-ordered, and new network ids are minted
 * monotonically rather than taken from a hash set.
 */
final class NetworkIndex {

    private final Map<PowerNodeId, PowerNetworkId> networkOf = new LinkedHashMap<>();
    private final Map<PowerNetworkId, LinkedHashSet<PowerNodeId>> members = new LinkedHashMap<>();
    private final LinkedHashSet<PowerEdgeId> treeEdges = new LinkedHashSet<>();
    private long nextNetworkId = 1L;
    private boolean ownershipValid = true;

    Optional<PowerNetworkId> networkOf(PowerNodeId node) {
        return Optional.ofNullable(networkOf.get(node));
    }

    LinkedHashSet<PowerNodeId> members(PowerNetworkId network) {
        LinkedHashSet<PowerNodeId> found = members.get(network);
        return found == null ? new LinkedHashSet<>() : new LinkedHashSet<>(found);
    }

    boolean isTreeEdge(PowerEdgeId edge) {
        return treeEdges.contains(edge);
    }

    void addTreeEdge(PowerEdgeId edge) {
        treeEdges.add(Objects.requireNonNull(edge, "edge"));
    }

    void removeTreeEdge(PowerEdgeId edge) {
        treeEdges.remove(edge);
    }

    void replaceTreeEdges(LinkedHashSet<PowerEdgeId> next) {
        treeEdges.clear();
        treeEdges.addAll(next);
    }

    LinkedHashSet<PowerEdgeId> treeEdges() {
        return new LinkedHashSet<>(treeEdges);
    }

    int networkCount() {
        return members.size();
    }

    boolean ownershipValid() {
        return ownershipValid;
    }

    void setOwnershipValid(boolean valid) {
        this.ownershipValid = valid;
    }

    PowerNetworkId mint() {
        PowerNetworkId id = new PowerNetworkId(nextNetworkId);
        nextNetworkId = Math.addExact(nextNetworkId, 1L);
        return id;
    }

    long nextNetworkValue() {
        return nextNetworkId;
    }

    void restoreMint(long next) {
        if (next < 1L) {
            throw new IllegalArgumentException("next network id must be positive");
        }
        this.nextNetworkId = next;
    }

    void assign(PowerNodeId node, PowerNetworkId network) {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(network, "network");
        unassign(node);
        networkOf.put(node, network);
        members.computeIfAbsent(network, ignored -> new LinkedHashSet<>()).add(node);
    }

    void unassign(PowerNodeId node) {
        PowerNetworkId network = networkOf.remove(node);
        if (network == null) {
            return;
        }
        LinkedHashSet<PowerNodeId> group = members.get(network);
        if (group != null) {
            group.remove(node);
            if (group.isEmpty()) {
                members.remove(network);
            }
        }
    }

    void merge(PowerNetworkId survivor, PowerNetworkId absorbed) {
        if (survivor.equals(absorbed)) {
            return;
        }
        LinkedHashSet<PowerNodeId> moving = members.remove(absorbed);
        if (moving == null) {
            return;
        }
        LinkedHashSet<PowerNodeId> kept = members.computeIfAbsent(survivor, ignored -> new LinkedHashSet<>());
        for (PowerNodeId node : moving) {
            networkOf.put(node, survivor);
            kept.add(node);
        }
    }

    PowerNetworkId larger(PowerNetworkId left, PowerNetworkId right) {
        int leftSize = members.containsKey(left) ? members.get(left).size() : 0;
        int rightSize = members.containsKey(right) ? members.get(right).size() : 0;
        if (leftSize > rightSize) {
            return left;
        }
        if (rightSize > leftSize) {
            return right;
        }
        return left.value() < right.value() ? left : right;
    }

    void clear() {
        networkOf.clear();
        members.clear();
        treeEdges.clear();
        ownershipValid = true;
    }

    PowerPublishedView view(PowerGraph graph) {
        Objects.requireNonNull(graph, "graph");
        Map<PowerNetworkId, List<PowerNodeId>> memberLists = new LinkedHashMap<>();
        Map<PowerNetworkId, PowerNetworkAggregates> aggregates = new LinkedHashMap<>();
        for (Map.Entry<PowerNetworkId, LinkedHashSet<PowerNodeId>> entry : members.entrySet()) {
            List<PowerNodeId> list = List.copyOf(entry.getValue());
            memberLists.put(entry.getKey(), list);
            aggregates.put(entry.getKey(), aggregatesOf(graph, entry.getKey(), list));
        }
        Map<PowerNodeId, PowerIsolationCause> isolated = new LinkedHashMap<>();
        Map<PowerNodeId, PowerNodeContribution> contributions = new LinkedHashMap<>();
        for (PowerNode node : graph.nodes()) {
            contributions.put(
                    node.id(),
                    new PowerNodeContribution(node.role(), node.declaredCapacity(), node.cell()));
            if (networkOf.containsKey(node.id())) {
                continue;
            }
            isolated.put(node.id(), isolationCause(graph, node));
        }
        return new PowerPublishedView(
                graph.ship(),
                graph.version(),
                ownershipValid,
                false,
                new LinkedHashMap<>(networkOf),
                memberLists,
                aggregates,
                isolated,
                contributions,
                MeteredLinkDecomposition.of(graph, networkOf, members));
    }

    PowerChecksum checksum() {
        return PowerChecksum.ofGroups(members.values());
    }

    private static PowerNetworkAggregates aggregatesOf(
            PowerGraph graph, PowerNetworkId network, List<PowerNodeId> group) {
        int generation = 0;
        long storage = 0;
        int demand = 0;
        int conduits = 0;
        int breakers = 0;
        int trunkBonus = 0;
        for (PowerNodeId id : group) {
            PowerNode node = graph.node(id).orElse(null);
            if (node == null || !node.conducting()) {
                continue;
            }
            switch (node.role()) {
                case GENERATOR -> generation = Math.addExact(generation, node.declaredCapacity());
                case STORAGE -> storage += node.declaredCapacity();
                case CONSUMER -> demand = Math.addExact(demand, node.declaredCapacity());
                case CONDUIT -> {
                    conduits++;
                    // A conduit's declared capacity is zero for a plain conduit and its rating bonus for a graded
                    // trunk cell (ADR-0174 D7).
                    trunkBonus = Math.addExact(trunkBonus, node.declaredCapacity());
                }
                case BREAKER -> breakers++;
            }
        }
        return new PowerNetworkAggregates(
                network, generation, (int) Math.min(storage, Integer.MAX_VALUE), demand, conduits, breakers,
                group.size(), trunkBonus);
    }

    private PowerIsolationCause isolationCause(PowerGraph graph, PowerNode node) {
        if (!ownershipValid) {
            return PowerIsolationCause.OWNERSHIP_INVALID;
        }
        if (node.damaged()) {
            return PowerIsolationCause.DAMAGED_NODE;
        }
        boolean any = false;
        boolean allOpen = true;
        boolean allZero = true;
        boolean allDamaged = true;
        for (PowerEdge edge : graph.incidentEdges(node.id())) {
            any = true;
            if (edge.enabled()) {
                allOpen = false;
            }
            if (edge.capacity() > 0) {
                allZero = false;
            }
            if (!edge.damaged()) {
                allDamaged = false;
            }
        }
        if (!any) {
            return PowerIsolationCause.UNPUBLISHED;
        }
        if (allDamaged) {
            return PowerIsolationCause.DAMAGED_EDGE;
        }
        if (allZero) {
            return PowerIsolationCause.ZERO_CAPACITY;
        }
        if (allOpen) {
            return PowerIsolationCause.OPEN_BREAKER;
        }
        return PowerIsolationCause.UNPUBLISHED;
    }
}
