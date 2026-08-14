package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerEdge;
import dev.voidcraft.model.power.PowerEdgeId;
import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNode;
import java.util.List;
import java.util.Optional;

/**
 * Spanning-forest connectivity with a rebuild fallback.
 *
 * <p>Adds and non-tree deletes update the assignment in constant time. A tree-edge delete, node
 * isolation, or mixed batch falls back to the same bounded component rebuild the affected-network
 * engine uses. That is the production candidate: localized edits are cheap, pathological bursts
 * still converge.
 */
public final class SpanningForestEngine extends AbstractConnectivityEngine {

    public SpanningForestEngine() {
        super("spanning-forest");
    }

    @Override
    boolean tryFastPath(List<PowerGraphMutation> mutations) {
        if (hasPendingWork() || mutations.size() != 1) {
            return false;
        }
        PowerGraphMutation mutation = mutations.get(0);
        if (mutation instanceof PowerGraphMutation.AddNode addNode) {
            if (addNode.node().conducting()) {
                index().assign(addNode.node().id(), index().mint());
            }
            return true;
        }
        if (mutation instanceof PowerGraphMutation.AddEdge addEdge) {
            return unionIfConducting(addEdge.edge());
        }
        if (mutation instanceof PowerGraphMutation.RemoveEdge removeEdge) {
            return dropNonTree(removeEdge.edge());
        }
        if (mutation instanceof PowerGraphMutation.SetEdgeEnabled setEnabled) {
            return conductionToggle(setEnabled.edge());
        }
        if (mutation instanceof PowerGraphMutation.SetEdgeDamaged setDamaged) {
            return conductionToggle(setDamaged.edge());
        }
        if (mutation instanceof PowerGraphMutation.SetEdgeCapacity setCapacity) {
            return conductionToggle(setCapacity.edge());
        }
        return false;
    }

    private boolean unionIfConducting(PowerEdge edge) {
        if (!liveConducting(edge)) {
            return true;
        }
        Optional<PowerNetworkId> left = index().networkOf(edge.a());
        Optional<PowerNetworkId> right = index().networkOf(edge.b());
        if (left.isEmpty() || right.isEmpty()) {
            return false;
        }
        if (left.get().equals(right.get())) {
            return true;
        }
        PowerNetworkId survivor = index().larger(left.get(), right.get());
        PowerNetworkId absorbed = survivor.equals(left.get()) ? right.get() : left.get();
        index().merge(survivor, absorbed);
        index().addTreeEdge(edge.id());
        return true;
    }

    private boolean dropNonTree(PowerEdgeId edge) {
        if (index().isTreeEdge(edge)) {
            return false;
        }
        index().removeTreeEdge(edge);
        return true;
    }

    private boolean conductionToggle(PowerEdgeId id) {
        PowerEdge edge = graph().edge(id).orElse(null);
        if (edge == null) {
            return false;
        }
        if (liveConducting(edge)) {
            return unionIfConducting(edge);
        }
        return dropNonTree(id);
    }

    private boolean liveConducting(PowerEdge edge) {
        if (!edge.conducting()) {
            return false;
        }
        return graph().node(edge.a()).map(PowerNode::conducting).orElse(false)
                && graph().node(edge.b()).map(PowerNode::conducting).orElse(false);
    }
}
