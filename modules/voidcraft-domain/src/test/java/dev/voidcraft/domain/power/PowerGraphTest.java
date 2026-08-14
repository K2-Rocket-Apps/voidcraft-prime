package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.power.PowerEdge;
import dev.voidcraft.model.power.PowerEdgeId;
import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerGraphSnapshot;
import dev.voidcraft.model.power.PowerNodeId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PowerGraphTest {

    @Test
    @DisplayName("mutations bump version and snapshot copies are independent of later edits")
    void snapshotIsImmutable() {
        PowerGraph graph = PowerTestSupport.graph();
        long initial = graph.version();
        graph.apply(new PowerGraphMutation.AddNode(PowerTestSupport.conduit(1, 0)));
        graph.apply(new PowerGraphMutation.AddNode(PowerTestSupport.conduit(2, 1)));
        graph.apply(new PowerGraphMutation.AddEdge(PowerTestSupport.edge(1, 1, 2)));
        assertTrue(graph.version() > initial);
        PowerGraphSnapshot snapshot = graph.snapshot();
        assertEquals(2, snapshot.nodes().size());
        assertEquals(1, snapshot.edges().size());
        graph.apply(new PowerGraphMutation.RemoveEdge(new PowerEdgeId(1L)));
        assertEquals(1, snapshot.edges().size());
        assertEquals(0, graph.edgeCount());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.nodes().add(null));
    }

    @Test
    @DisplayName("a damaged node has no conducting incident edges")
    void damagedNodeDoesNotConduct() {
        PowerGraph graph = PowerTestSupport.graph();
        graph.apply(new PowerGraphMutation.AddNode(PowerTestSupport.conduit(1, 0)));
        graph.apply(new PowerGraphMutation.AddNode(PowerTestSupport.conduit(2, 1)));
        graph.apply(new PowerGraphMutation.AddEdge(PowerTestSupport.edge(1, 1, 2)));
        assertEquals(1, graph.conductingIncident(new PowerNodeId(1L)).size());
        graph.apply(new PowerGraphMutation.SetNodeDamaged(new PowerNodeId(1L), true));
        assertTrue(graph.conductingIncident(new PowerNodeId(1L)).isEmpty());
        assertTrue(graph.conductingIncident(new PowerNodeId(2L)).isEmpty());
    }

    @Test
    @DisplayName("detach returns incident edges so a successor can reinsert same-ship links")
    void detachReturnsDroppedEdges() {
        PowerGraph graph = PowerTestSupport.graph();
        graph.apply(new PowerGraphMutation.AddNode(PowerTestSupport.conduit(1, 0)));
        graph.apply(new PowerGraphMutation.AddNode(PowerTestSupport.conduit(2, 1)));
        PowerEdge link = PowerTestSupport.edge(1, 1, 2);
        graph.apply(new PowerGraphMutation.AddEdge(link));
        PowerGraph.DetachedNode detached = graph.detachNode(new PowerNodeId(1L)).orElseThrow();
        assertEquals(1, detached.droppedEdges().size());
        assertEquals(link.id(), detached.droppedEdges().get(0).id());
        assertFalse(graph.node(new PowerNodeId(1L)).isPresent());
        assertEquals(0, graph.edgeCount());
    }
}
