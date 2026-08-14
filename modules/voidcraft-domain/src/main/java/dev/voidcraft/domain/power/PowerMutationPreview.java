package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerEdge;
import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerNodeId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/**
 * Nodes a mutation can touch, read from the graph <em>before</em> the mutation is applied.
 *
 * <p>Remove-edge and toggle mutations only carry an id. After apply the edge may be gone, so the
 * engine would not know which networks to rebuild. Previewing first is the named conversion
 * between "this edit" and "these seeds".
 */
public final class PowerMutationPreview {

    private PowerMutationPreview() {}

    /**
     * Endpoints and the edited node, if they are currently in the graph.
     *
     * @param graph live graph before apply
     * @param mutation the pending mutation
     * @return insertion-ordered seeds, never null
     */
    public static LinkedHashSet<PowerNodeId> nodes(PowerGraph graph, PowerGraphMutation mutation) {
        Objects.requireNonNull(graph, "graph");
        Objects.requireNonNull(mutation, "mutation");
        LinkedHashSet<PowerNodeId> seeds = new LinkedHashSet<>();
        if (mutation instanceof PowerGraphMutation.AddNode addNode) {
            seeds.add(addNode.node().id());
        } else if (mutation instanceof PowerGraphMutation.RemoveNode removeNode) {
            seeds.add(removeNode.node());
            for (PowerEdge edge : graph.incidentEdges(removeNode.node())) {
                seeds.add(edge.other(removeNode.node()));
            }
        } else if (mutation instanceof PowerGraphMutation.AddEdge addEdge) {
            seeds.add(addEdge.edge().a());
            seeds.add(addEdge.edge().b());
        } else if (mutation instanceof PowerGraphMutation.RemoveEdge removeEdge) {
            graph.edge(removeEdge.edge()).ifPresent(edge -> {
                seeds.add(edge.a());
                seeds.add(edge.b());
            });
        } else if (mutation instanceof PowerGraphMutation.SetEdgeEnabled setEnabled) {
            graph.edge(setEnabled.edge()).ifPresent(edge -> {
                seeds.add(edge.a());
                seeds.add(edge.b());
            });
        } else if (mutation instanceof PowerGraphMutation.SetEdgeDamaged setDamaged) {
            graph.edge(setDamaged.edge()).ifPresent(edge -> {
                seeds.add(edge.a());
                seeds.add(edge.b());
            });
        } else if (mutation instanceof PowerGraphMutation.SetEdgeCapacity setCapacity) {
            graph.edge(setCapacity.edge()).ifPresent(edge -> {
                seeds.add(edge.a());
                seeds.add(edge.b());
            });
        } else if (mutation instanceof PowerGraphMutation.SetNodeDamaged setNode) {
            seeds.add(setNode.node());
            for (PowerEdge edge : graph.incidentEdges(setNode.node())) {
                seeds.add(edge.other(setNode.node()));
            }
        }
        return seeds;
    }

    /**
     * Apply one mutation to the graph and notify the engine with preview seeds.
     *
     * @param graph the live graph
     * @param engine the derived connectivity
     * @param mutation the change
     */
    public static void apply(
            PowerGraph graph, ConnectivityEngine engine, PowerGraphMutation mutation) {
        LinkedHashSet<PowerNodeId> preview = nodes(graph, mutation);
        graph.apply(mutation);
        engine.onMutations(List.of(mutation), preview);
    }
}
