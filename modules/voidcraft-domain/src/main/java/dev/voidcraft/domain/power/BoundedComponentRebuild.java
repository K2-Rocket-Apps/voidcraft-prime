package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerEdge;
import dev.voidcraft.model.power.PowerEdgeId;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNode;
import dev.voidcraft.model.power.PowerNodeId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Bounded rebuild of the conducting components reachable from a seed set.
 *
 * <p>The live {@link NetworkIndex} is not mutated until {@link #commit(NetworkIndex)} so a
 * budget-exhausted tick cannot publish a half-split. Scope is discovered during {@link #pump(int)}
 * by walking conducting edges; starting a job only enqueues the seeds. Progress is retained across
 * pumps of the same graph version; a newer version discards the job.
 */
final class BoundedComponentRebuild {

    private final PowerGraph graph;
    private final long graphVersion;
    private final NetworkIndex index;
    private final LinkedHashSet<PowerNetworkId> claimedNetworks = new LinkedHashSet<>();
    private final ArrayDeque<PowerNodeId> remainingSeeds = new ArrayDeque<>();
    private final List<LinkedHashSet<PowerNodeId>> completed = new ArrayList<>();
    private final List<LinkedHashSet<PowerEdgeId>> completedTrees = new ArrayList<>();
    private final ArrayDeque<PowerNodeId> queue = new ArrayDeque<>();
    private final LinkedHashSet<PowerNodeId> visited = new LinkedHashSet<>();
    private final LinkedHashSet<PowerEdgeId> currentTree = new LinkedHashSet<>();
    private boolean started;
    private boolean done;

    private BoundedComponentRebuild(
            PowerGraph graph, NetworkIndex index, LinkedHashSet<PowerNodeId> seeds) {
        this.graph = graph;
        this.graphVersion = graph.version();
        this.index = index;
        for (PowerNodeId seed : seeds) {
            claim(seed);
            if (graph.node(seed).map(PowerNode::conducting).orElse(false)) {
                remainingSeeds.add(seed);
            }
        }
    }

    static BoundedComponentRebuild start(
            PowerGraph graph, LinkedHashSet<PowerNodeId> seeds, NetworkIndex index) {
        Objects.requireNonNull(graph, "graph");
        Objects.requireNonNull(seeds, "seeds");
        Objects.requireNonNull(index, "index");
        return new BoundedComponentRebuild(graph, index, new LinkedHashSet<>(seeds));
    }

    long graphVersion() {
        return graphVersion;
    }

    boolean done() {
        return done;
    }

    /**
     * Nodes already dequeued into a component. Empty until the first pump; a mutation must not
     * treat this as the closed old network.
     */
    LinkedHashSet<PowerNodeId> scope() {
        LinkedHashSet<PowerNodeId> nodes = new LinkedHashSet<>();
        for (LinkedHashSet<PowerNodeId> component : completed) {
            nodes.addAll(component);
        }
        nodes.addAll(visited);
        return nodes;
    }

    /**
     * Seeds, in-flight BFS, completed remnants, and one representative of each claimed old
     * network.
     *
     * <p>A mutation that arrives mid-rebuild unions this set so an in-flight split cannot be
     * dropped by a narrower restart. Members of a claimed network are not copied here; restart
     * reclaims the network from the representative.
     */
    LinkedHashSet<PowerNodeId> unfinishedWork() {
        LinkedHashSet<PowerNodeId> nodes = scope();
        nodes.addAll(remainingSeeds);
        nodes.addAll(queue);
        for (PowerNetworkId network : claimedNetworks) {
            LinkedHashSet<PowerNodeId> members = index.members(network);
            if (!members.isEmpty()) {
                nodes.add(members.iterator().next());
            }
        }
        return nodes;
    }

    /**
     * Advance component construction. Each dequeued node costs one visit.
     *
     * @param visitBudget maximum nodes to dequeue this call
     * @return visits consumed
     */
    int pump(int visitBudget) {
        if (visitBudget < 0) {
            throw new IllegalArgumentException("visit budget must not be negative");
        }
        if (done || visitBudget == 0) {
            return 0;
        }
        if (graph.version() != graphVersion) {
            throw new IllegalStateException("rebuild snapshot is stale at graph version "
                    + graph.version());
        }
        started = true;
        int visits = 0;
        while (visits < visitBudget && !done) {
            if (queue.isEmpty()) {
                if (!visited.isEmpty()) {
                    completed.add(new LinkedHashSet<>(visited));
                    completedTrees.add(new LinkedHashSet<>(currentTree));
                    visited.clear();
                    currentTree.clear();
                }
                PowerNodeId seed = nextSeed();
                if (seed == null) {
                    done = true;
                    break;
                }
                queue.add(seed);
                visited.add(seed);
            }
            PowerNodeId node = queue.removeFirst();
            visits++;
            claim(node);
            for (PowerEdge edge : graph.conductingIncident(node)) {
                PowerNodeId other = edge.other(node);
                if (visited.contains(other) || alreadyCompleted(other)) {
                    continue;
                }
                visited.add(other);
                queue.addLast(other);
                currentTree.add(edge.id());
            }
        }
        if (queue.isEmpty() && remainingSeeds.isEmpty() && visited.isEmpty()) {
            done = true;
        }
        return visits;
    }

    void commit(NetworkIndex live) {
        if (!done) {
            throw new IllegalStateException("cannot commit an unfinished rebuild");
        }
        List<ComponentClaim> claims = claims();
        LinkedHashSet<PowerNodeId> rebuilt = new LinkedHashSet<>();
        for (PowerNetworkId network : claimedNetworks) {
            rebuilt.addAll(live.members(network));
        }
        for (LinkedHashSet<PowerNodeId> component : completed) {
            rebuilt.addAll(component);
        }
        for (PowerNodeId node : rebuilt) {
            live.unassign(node);
        }
        LinkedHashSet<PowerEdgeId> nextTree = new LinkedHashSet<>();
        for (PowerEdgeId edge : live.treeEdges()) {
            if (!treeEdgeTouches(graph, edge, rebuilt)) {
                nextTree.add(edge);
            }
        }
        LinkedHashSet<PowerNetworkId> used = new LinkedHashSet<>();
        for (ComponentClaim claim : claims) {
            PowerNetworkId assigned = inherit(claim, used, live);
            used.add(assigned);
            for (PowerNodeId node : claim.nodes) {
                live.assign(node, assigned);
            }
            for (PowerEdgeId tree : claim.tree) {
                nextTree.add(tree);
            }
        }
        live.replaceTreeEdges(nextTree);
    }

    boolean started() {
        return started;
    }

    private void claim(PowerNodeId node) {
        index.networkOf(node).ifPresent(claimedNetworks::add);
    }

    private boolean alreadyCompleted(PowerNodeId node) {
        for (LinkedHashSet<PowerNodeId> component : completed) {
            if (component.contains(node)) {
                return true;
            }
        }
        return false;
    }

    private PowerNetworkId inherit(
            ComponentClaim claim, LinkedHashSet<PowerNetworkId> used, NetworkIndex live) {
        if (claim.inherited != null && !used.contains(claim.inherited)) {
            return claim.inherited;
        }
        return live.mint();
    }

    private List<ComponentClaim> claims() {
        List<ComponentClaim> claims = new ArrayList<>();
        for (int i = 0; i < completed.size(); i++) {
            claims.add(new ComponentClaim(completed.get(i), mode(completed.get(i)), completedTrees.get(i)));
        }
        Map<PowerNetworkId, ComponentClaim> largestRemnant = new LinkedHashMap<>();
        for (ComponentClaim claim : claims) {
            if (claim.mode == null) {
                continue;
            }
            ComponentClaim current = largestRemnant.get(claim.mode);
            if (current == null || claim.nodes.size() > current.nodes.size()
                    || (claim.nodes.size() == current.nodes.size()
                            && minId(claim.nodes) < minId(current.nodes))) {
                largestRemnant.put(claim.mode, claim);
            }
        }
        List<ComponentClaim> ordered = new ArrayList<>(claims);
        ordered.sort(Comparator
                .comparingInt((ComponentClaim claim) -> claim.nodes.size())
                .reversed()
                .thenComparingLong(claim -> minId(claim.nodes)));
        List<ComponentClaim> result = new ArrayList<>();
        for (ComponentClaim claim : ordered) {
            PowerNetworkId inherited = null;
            if (claim.mode != null && largestRemnant.get(claim.mode) == claim) {
                inherited = claim.mode;
            }
            result.add(new ComponentClaim(claim.nodes, inherited, claim.tree));
        }
        return result;
    }

    private PowerNetworkId mode(LinkedHashSet<PowerNodeId> component) {
        Map<PowerNetworkId, Integer> counts = new LinkedHashMap<>();
        for (PowerNodeId node : component) {
            index.networkOf(node).ifPresent(old -> counts.merge(old, 1, Integer::sum));
        }
        PowerNetworkId best = null;
        int bestCount = 0;
        for (Map.Entry<PowerNetworkId, Integer> entry : counts.entrySet()) {
            if (entry.getValue() > bestCount
                    || (entry.getValue() == bestCount
                            && best != null
                            && entry.getKey().value() < best.value())
                    || (entry.getValue() == bestCount && best == null)) {
                best = entry.getKey();
                bestCount = entry.getValue();
            }
        }
        return best;
    }

    private PowerNodeId nextSeed() {
        while (!remainingSeeds.isEmpty()) {
            PowerNodeId seed = remainingSeeds.removeFirst();
            if (!alreadyCompleted(seed) && !visited.contains(seed)) {
                return seed;
            }
        }
        return null;
    }

    private static boolean treeEdgeTouches(
            PowerGraph host, PowerEdgeId edge, LinkedHashSet<PowerNodeId> rebuilt) {
        return host.edge(edge).map(found ->
                rebuilt.contains(found.a()) || rebuilt.contains(found.b())).orElse(true);
    }

    private static long minId(LinkedHashSet<PowerNodeId> nodes) {
        long min = Long.MAX_VALUE;
        for (PowerNodeId node : nodes) {
            min = Math.min(min, node.value());
        }
        return min;
    }

    private static final class ComponentClaim {
        private final LinkedHashSet<PowerNodeId> nodes;
        private final PowerNetworkId mode;
        private final PowerNetworkId inherited;
        private final LinkedHashSet<PowerEdgeId> tree;

        private ComponentClaim(
                LinkedHashSet<PowerNodeId> nodes,
                PowerNetworkId inherited,
                LinkedHashSet<PowerEdgeId> tree) {
            this.nodes = nodes;
            this.mode = inherited;
            this.inherited = inherited;
            this.tree = tree;
        }
    }
}
