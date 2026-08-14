package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerEdge;
import dev.voidcraft.model.power.PowerEdgeId;
import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerNode;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

final class PowerTestSupport {

    static final ShipKey SHIP = new ShipKey(1L);
    static final int DRAIN = 65_536;

    private PowerTestSupport() {}

    static List<Supplier<ConnectivityEngine>> engines() {
        return List.of(SpanningForestEngine::new, AffectedNetworkEngine::new, FullRebuildOracle::new);
    }

    static PowerGraph graph() {
        return new PowerGraph(SHIP);
    }

    static PowerNode conduit(long id, int x) {
        return new PowerNode(
                new PowerNodeId(id), SHIP, new BlockCell(x, 0, 0), PowerNodeRole.CONDUIT, 0, false);
    }

    static PowerNode node(long id, int x, PowerNodeRole role, int capacity) {
        return new PowerNode(
                new PowerNodeId(id), SHIP, new BlockCell(x, 0, 0), role, capacity, false);
    }

    static PowerEdge edge(long id, long a, long b) {
        return new PowerEdge(new PowerEdgeId(id), new PowerNodeId(a), new PowerNodeId(b), 10, true, false);
    }

    static void addNode(PowerGraph graph, ConnectivityEngine engine, PowerNode node) {
        PowerMutationPreview.apply(graph, engine, new PowerGraphMutation.AddNode(node));
    }

    static void addEdge(PowerGraph graph, ConnectivityEngine engine, PowerEdge edge) {
        PowerMutationPreview.apply(graph, engine, new PowerGraphMutation.AddEdge(edge));
    }

    static void removeEdge(PowerGraph graph, ConnectivityEngine engine, long edgeId) {
        PowerMutationPreview.apply(
                graph, engine, new PowerGraphMutation.RemoveEdge(new PowerEdgeId(edgeId)));
    }

    static void setEnabled(PowerGraph graph, ConnectivityEngine engine, long edgeId, boolean enabled) {
        PowerMutationPreview.apply(
                graph, engine, new PowerGraphMutation.SetEdgeEnabled(new PowerEdgeId(edgeId), enabled));
    }

    static void setDamaged(PowerGraph graph, ConnectivityEngine engine, long nodeId, boolean damaged) {
        PowerMutationPreview.apply(
                graph, engine, new PowerGraphMutation.SetNodeDamaged(new PowerNodeId(nodeId), damaged));
    }

    static void drain(ConnectivityEngine engine) {
        engine.drain(DRAIN);
    }

    /** A ring of {@code n} conduits, edge i connects i to i+1, last edge n connects n to 1. */
    static void ring(PowerGraph graph, ConnectivityEngine engine, int n) {
        for (int i = 1; i <= n; i++) {
            addNode(graph, engine, conduit(i, i));
        }
        for (int i = 1; i < n; i++) {
            addEdge(graph, engine, edge(i, i, i + 1));
        }
        addEdge(graph, engine, edge(n, n, 1));
        drain(engine);
    }

    /** Two cliques of {@code size} linked by one bridge edge with id {@code bridgeId}. */
    static long bridge(PowerGraph graph, ConnectivityEngine engine, int size) {
        int n = size * 2;
        for (int i = 1; i <= n; i++) {
            addNode(graph, engine, conduit(i, i));
        }
        long edgeId = 1L;
        for (int i = 1; i <= size; i++) {
            for (int j = i + 1; j <= size; j++) {
                addEdge(graph, engine, edge(edgeId++, i, j));
            }
        }
        for (int i = size + 1; i <= n; i++) {
            for (int j = i + 1; j <= n; j++) {
                addEdge(graph, engine, edge(edgeId++, i, j));
            }
        }
        long bridgeId = edgeId;
        addEdge(graph, engine, edge(bridgeId, 1, size + 1));
        drain(engine);
        return bridgeId;
    }

    static List<PowerNode> gridNodes(int width, int height) {
        List<PowerNode> nodes = new ArrayList<>();
        int id = 1;
        for (int z = 0; z < height; z++) {
            for (int x = 0; x < width; x++) {
                nodes.add(new PowerNode(
                        new PowerNodeId(id++),
                        SHIP,
                        new BlockCell(x, 0, z),
                        PowerNodeRole.CONDUIT,
                        0,
                        false));
            }
        }
        return nodes;
    }
}
