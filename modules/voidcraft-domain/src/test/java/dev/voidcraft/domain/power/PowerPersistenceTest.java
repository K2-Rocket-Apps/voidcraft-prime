package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.power.PowerGraphMutation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PowerPersistenceTest {

    @Test
    @DisplayName("reload rebuilds the same partition from persisted nodes and edges")
    void roundTripMatchesOracle() {
        PowerGraph graph = PowerTestSupport.graph();
        ConnectivityEngine live = new SpanningForestEngine();
        live.attach(graph);
        PowerTestSupport.ring(graph, live, 24);
        PowerTestSupport.setEnabled(graph, live, 24, false);
        PowerTestSupport.drain(live);
        byte[] bytes = PowerGraphCodec.encode(graph);
        PowerGraph restored = PowerGraphCodec.decode(bytes);
        assertEquals(graph.nodeCount(), restored.nodeCount());
        assertEquals(graph.edgeCount(), restored.edgeCount());
        ConnectivityEngine reloaded = new AffectedNetworkEngine();
        reloaded.attach(restored);
        PowerTestSupport.drain(reloaded);
        assertEquals(live.checksum(), reloaded.checksum());
        byte[] again = PowerGraphCodec.encode(restored);
        PowerGraph third = PowerGraphCodec.decode(again);
        assertEquals(restored.nodeCount(), third.nodeCount());
    }

    @Test
    @DisplayName("a foreign schema or magic is refused")
    void foreignBytesAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> PowerGraphCodec.decode(new byte[] {1, 2, 3}));
        PowerGraph graph = PowerTestSupport.graph();
        graph.apply(new PowerGraphMutation.AddNode(PowerTestSupport.conduit(1, 0)));
        byte[] bytes = PowerGraphCodec.encode(graph);
        bytes[0] = 'X';
        assertThrows(IllegalArgumentException.class, () -> PowerGraphCodec.decode(bytes));
    }
}
