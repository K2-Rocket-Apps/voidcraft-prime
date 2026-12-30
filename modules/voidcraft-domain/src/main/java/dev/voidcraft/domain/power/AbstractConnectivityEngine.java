package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerChecksum;
import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPublishedView;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/**
 * Shared attach/pump/ownership machinery. Subclasses decide which nodes a mutation dirties.
 */
abstract class AbstractConnectivityEngine implements ConnectivityEngine {

    private final String name;
    private final NetworkIndex index = new NetworkIndex();
    private PowerGraph graph;
    private BoundedComponentRebuild pending;
    /**
     * The graph version the index was whole for when ownership was last withdrawn, or -1. A lifecycle fence over a
     * move that changed none of her blocks (a warp turn, jump or arrival) leaves her graph as it was, and an index
     * whole for that version is carried over it rather than built again from nothing (the Cosco hang, 2026-12-29).
     */
    private long carried = -1L;
    private int visits;

    AbstractConnectivityEngine(String name) {
        this.name = Objects.requireNonNull(name, "name");
    }

    @Override
    public final String name() {
        return name;
    }

    NetworkIndex index() {
        return index;
    }

    PowerGraph graph() {
        return graph;
    }

    @Override
    public final void attach(PowerGraph next) {
        this.graph = Objects.requireNonNull(next, "graph");
        index.clear();
        index.restoreMint(1L);
        pending = null;
        carried = -1L;
        LinkedHashSet<PowerNodeId> seeds = allConductingNodes();
        if (seeds.isEmpty()) {
            return;
        }
        pending = BoundedComponentRebuild.start(graph, seeds, index);
    }

    @Override
    public final void onMutations(
            List<PowerGraphMutation> mutations, LinkedHashSet<PowerNodeId> previewedNodes) {
        Objects.requireNonNull(mutations, "mutations");
        Objects.requireNonNull(previewedNodes, "previewedNodes");
        if (graph == null) {
            throw new IllegalStateException("engine is not attached");
        }
        if (mutations.isEmpty() && previewedNodes.isEmpty()) {
            return;
        }
        carried = -1L;
        if (!tryFastPath(mutations)) {
            LinkedHashSet<PowerNodeId> seeds = seedsFor(mutations);
            seeds.addAll(previewedNodes);
            if (pending != null) {
                seeds.addAll(pending.unfinishedWork());
            }
            if (seeds.isEmpty()) {
                seeds = allConductingNodes();
            }
            pending = BoundedComponentRebuild.start(graph, seeds, index);
        }
    }

    @Override
    public final int pump(int visitBudget) {
        if (pending == null) {
            return 0;
        }
        if (pending.graphVersion() != graph.version()) {
            LinkedHashSet<PowerNodeId> seeds = pending.unfinishedWork();
            seeds.addAll(allConductingNodes());
            pending = BoundedComponentRebuild.start(graph, seeds, index);
        }
        int used = pending.pump(visitBudget);
        visits = Math.addExact(visits, used);
        if (pending.done()) {
            pending.commit(index);
            pending = null;
        }
        return used;
    }

    @Override
    public final boolean hasPendingWork() {
        return pending != null;
    }

    @Override
    public final PowerPublishedView view() {
        if (graph == null) {
            throw new IllegalStateException("engine is not attached");
        }
        return index.view(graph);
    }

    @Override
    public final PowerChecksum checksum() {
        return index.checksum();
    }

    @Override
    public final int visitCount() {
        return visits;
    }

    @Override
    public final void resetVisitCount() {
        visits = 0;
    }

    @Override
    public final void markOwnershipInvalid() {
        index.setOwnershipValid(false);
        carried = graph != null && pending == null ? graph.version() : -1L;
        pending = null;
    }

    @Override
    public final void markOwnershipValid() {
        index.setOwnershipValid(true);
        boolean whole = graph != null && carried == graph.version();
        carried = -1L;
        if (graph != null && !whole) {
            pending = BoundedComponentRebuild.start(graph, allConductingNodes(), index);
        }
    }

    @Override
    public final boolean ownershipValid() {
        return index.ownershipValid();
    }

    /** Nodes already dequeued in the in-flight rebuild, or 0 when none is running. */
    final int pendingScopeSize() {
        return pending == null ? 0 : pending.scope().size();
    }

    /**
     * Attempt an O(touched) update that does not start a rebuild.
     *
     * @param mutations the batch already applied to the graph
     * @return true when derived state is already consistent
     */
    boolean tryFastPath(List<PowerGraphMutation> mutations) {
        return false;
    }

    LinkedHashSet<PowerNodeId> seedsFor(List<PowerGraphMutation> mutations) {
        LinkedHashSet<PowerNodeId> seeds = new LinkedHashSet<>();
        for (PowerGraphMutation mutation : mutations) {
            if (mutation instanceof PowerGraphMutation.AddNode addNode) {
                seeds.add(addNode.node().id());
            } else if (mutation instanceof PowerGraphMutation.RemoveNode removeNode) {
                seeds.add(removeNode.node());
            } else if (mutation instanceof PowerGraphMutation.AddEdge addEdge) {
                seeds.add(addEdge.edge().a());
                seeds.add(addEdge.edge().b());
            } else if (mutation instanceof PowerGraphMutation.SetNodeDamaged setNode) {
                seeds.add(setNode.node());
            }
        }
        return seeds;
    }

    final LinkedHashSet<PowerNodeId> allConductingNodes() {
        LinkedHashSet<PowerNodeId> seeds = new LinkedHashSet<>();
        if (graph == null) {
            return seeds;
        }
        graph.nodes().forEach(node -> {
            if (node.conducting()) {
                seeds.add(node.id());
            }
        });
        return seeds;
    }
}
