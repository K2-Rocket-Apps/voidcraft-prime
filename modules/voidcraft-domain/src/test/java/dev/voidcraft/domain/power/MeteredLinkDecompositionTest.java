package dev.voidcraft.domain.power;

import static dev.voidcraft.domain.power.PowerTestSupport.addEdge;
import static dev.voidcraft.domain.power.PowerTestSupport.addNode;
import static dev.voidcraft.domain.power.PowerTestSupport.drain;
import static dev.voidcraft.domain.power.PowerTestSupport.graph;
import static dev.voidcraft.domain.power.PowerTestSupport.node;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerAllocator;
import dev.voidcraft.model.power.PowerCutLink;
import dev.voidcraft.model.power.PowerDeliveryLimits;
import dev.voidcraft.model.power.PowerEdge;
import dev.voidcraft.model.power.PowerEdgeId;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerRating;
import dev.voidcraft.model.power.PowerShedReason;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #33 criterion 4: which links are published as enforceable limits, and which are not.
 *
 * <p>Two facts decide it, and both are asserted here rather than assumed by the allocator: a link
 * is metered only if it is rated below a standard installation, and it binds only if the network
 * cannot route around it. A thin link with a fat alternate route is deliberately <em>not</em>
 * published as a limit — splitting flow between parallel paths is the solver ADR-0012 rejected,
 * and pretending to enforce a rating there would be asserting something the allocator cannot
 * honestly compute.
 */
class MeteredLinkDecompositionTest {

    @Test
    @DisplayName("a cable in series is a rated cut link, and it separates two segments")
    void aSeriesCableIsACutLink() {
        PowerGraph graph = graph();
        SpanningForestEngine engine = new SpanningForestEngine();
        engine.attach(graph);
        run(graph, engine);

        PowerDeliveryLimits limits = engine.view().delivery();

        assertEquals(1, limits.links().size());
        PowerCutLink link = limits.links().get(0);
        assertEquals(new PowerEdgeId(2L), link.link());
        assertEquals(4, link.capacity());
        assertNotEquals(link.segmentA(), link.segmentB());
        assertEquals(
                limits.segmentOf(new PowerNodeId(1L)).orElseThrow(),
                limits.segmentOf(new PowerNodeId(2L)).orElseThrow(),
                "the plant and the conduit it feeds share a segment");
        assertNotEquals(
                limits.segmentOf(new PowerNodeId(2L)).orElseThrow(),
                limits.segmentOf(new PowerNodeId(3L)).orElseThrow(),
                "the cable's far side is a segment of its own");
    }

    @Test
    @DisplayName("every conducting member of a decomposed network is given a segment")
    void everyMemberOfADecomposedNetworkHasASegment() {
        PowerGraph graph = graph();
        SpanningForestEngine engine = new SpanningForestEngine();
        engine.attach(graph);
        run(graph, engine);

        PowerPublishedView view = engine.view();

        for (PowerNodeId member : view.members().values().iterator().next()) {
            assertTrue(view.delivery().segmentOf(member).isPresent(),
                    member + " conducts in a decomposed network but has no segment");
        }
    }

    @Test
    @DisplayName("a network of standard conduits publishes no limits at all")
    void standardConduitsPublishNothing() {
        PowerGraph graph = graph();
        SpanningForestEngine engine = new SpanningForestEngine();
        engine.attach(graph);
        addNode(graph, engine, node(1L, 0, PowerNodeRole.GENERATOR, 64));
        addNode(graph, engine, node(2L, 1, PowerNodeRole.CONDUIT, 0));
        addNode(graph, engine, node(3L, 2, PowerNodeRole.CONSUMER, 8));
        addEdge(graph, engine, rated(1L, 1L, 2L, PowerRating.STANDARD_LINK_CAPACITY));
        addEdge(graph, engine, rated(2L, 2L, 3L, PowerRating.STANDARD_LINK_CAPACITY));
        drain(engine);

        PowerDeliveryLimits limits = engine.view().delivery();

        assertTrue(limits.isEmpty(), "an unmetered ship must cost the decomposition nothing");
        assertEquals(PowerDeliveryLimits.none(), limits);
    }

    @Test
    @DisplayName("a cable with a standard conduit beside it is not a cut link and is not enforced")
    void aRedundantCableIsNotACutLink() {
        PowerGraph graph = graph();
        SpanningForestEngine engine = new SpanningForestEngine();
        engine.attach(graph);
        addNode(graph, engine, node(1L, 0, PowerNodeRole.GENERATOR, 64));
        addNode(graph, engine, node(2L, 1, PowerNodeRole.CONDUIT, 0));
        addNode(graph, engine, node(3L, 2, PowerNodeRole.CONSUMER, 8));
        addEdge(graph, engine, rated(1L, 1L, 2L, PowerRating.STANDARD_LINK_CAPACITY));
        addEdge(graph, engine, rated(2L, 2L, 3L, 4));
        addEdge(graph, engine, rated(3L, 2L, 3L, PowerRating.STANDARD_LINK_CAPACITY));
        drain(engine);

        PowerDeliveryLimits limits = engine.view().delivery();

        assertTrue(limits.links().isEmpty(),
                "the load can be fed around the cable, so the cable limits nothing");
    }

    @Test
    @DisplayName("cutting the alternate route turns the same cable into an enforced limit")
    void removingTheAlternateRouteMakesTheCableBind() {
        PowerGraph graph = graph();
        SpanningForestEngine engine = new SpanningForestEngine();
        engine.attach(graph);
        addNode(graph, engine, node(1L, 0, PowerNodeRole.GENERATOR, 64));
        addNode(graph, engine, node(2L, 1, PowerNodeRole.CONDUIT, 0));
        addNode(graph, engine, node(3L, 2, PowerNodeRole.CONSUMER, 8));
        addEdge(graph, engine, rated(1L, 1L, 2L, PowerRating.STANDARD_LINK_CAPACITY));
        addEdge(graph, engine, rated(2L, 2L, 3L, 4));
        addEdge(graph, engine, rated(3L, 2L, 3L, PowerRating.STANDARD_LINK_CAPACITY));
        drain(engine);
        assertTrue(engine.view().delivery().links().isEmpty());

        PowerTestSupport.removeEdge(graph, engine, 3L);
        drain(engine);

        List<PowerCutLink> links = engine.view().delivery().links();
        assertEquals(1, links.size());
        assertEquals(4, links.get(0).capacity());
    }

    @Test
    @DisplayName("an open breaker on the cable leaves it conducting nothing and publishing nothing")
    void anOpenCableIsNotPublishedAsALimit() {
        PowerGraph graph = graph();
        SpanningForestEngine engine = new SpanningForestEngine();
        engine.attach(graph);
        run(graph, engine);
        assertFalse(engine.view().delivery().isEmpty());

        PowerTestSupport.setEnabled(graph, engine, 2L, false);
        drain(engine);

        assertTrue(engine.view().delivery().isEmpty(),
                "a link that conducts nothing cannot be a route anything is limited by");
    }

    @Test
    @DisplayName("two cables side by side are not throttled at all, and this is what that costs")
    void parallelCablesAreNotThrottledAtAll() {
        // The disclosed limit of ADR-0038 D3, asserted rather than left in prose. Nothing stops a
        // crew running two cables across one severed run, and neither is a cut link, so the pair
        // carries the full demand — not 8, not 4, but everything. If edge-limited flow ever
        // covers parallel routes, this case should start failing and be rewritten, not deleted.
        PowerGraph graph = graph();
        SpanningForestEngine engine = new SpanningForestEngine();
        engine.attach(graph);
        addNode(graph, engine, node(1L, 0, PowerNodeRole.GENERATOR, 64));
        addNode(graph, engine, node(2L, 1, PowerNodeRole.CONDUIT, 0));
        addNode(graph, engine, node(3L, 2, PowerNodeRole.CONDUIT, 0));
        addNode(graph, engine, node(4L, 3, PowerNodeRole.CONSUMER, 40));
        addEdge(graph, engine, rated(1L, 1L, 2L, PowerRating.STANDARD_LINK_CAPACITY));
        addEdge(graph, engine, rated(2L, 2L, 3L, 4));
        addEdge(graph, engine, rated(3L, 2L, 3L, 4));
        addEdge(graph, engine, rated(4L, 3L, 4L, PowerRating.STANDARD_LINK_CAPACITY));
        drain(engine);
        PowerPublishedView view = engine.view();
        assertTrue(view.delivery().isEmpty(), "neither cable is a cut link, so neither is a limit");

        PowerAllocationView allocated =
                PowerAllocator.allocate(view, Map.of(), Map.of(), Map.of(), List.of());

        assertEquals(40, allocated.consumers().get(new PowerNodeId(4L)).served(),
                "two links rated 4 carry 40 W between them: the rating is not enforced here");
        assertEquals(PowerShedReason.NONE,
                allocated.consumers().get(new PowerNodeId(4L)).reason());
        assertTrue(allocated.linkLoads().isEmpty(), "and nothing is reported as carrying it");
    }

    /** A generator and conduit, a cable rated 4, then a conduit and a consumer beyond it. */
    private static void run(PowerGraph graph, SpanningForestEngine engine) {
        addNode(graph, engine, node(1L, 0, PowerNodeRole.GENERATOR, 64));
        addNode(graph, engine, node(2L, 1, PowerNodeRole.CONDUIT, 0));
        addNode(graph, engine, node(3L, 2, PowerNodeRole.CONDUIT, 0));
        addNode(graph, engine, node(4L, 3, PowerNodeRole.CONSUMER, 8));
        addEdge(graph, engine, rated(1L, 1L, 2L, PowerRating.STANDARD_LINK_CAPACITY));
        addEdge(graph, engine, rated(2L, 2L, 3L, 4));
        addEdge(graph, engine, rated(3L, 3L, 4L, PowerRating.STANDARD_LINK_CAPACITY));
        drain(engine);
    }

    private static PowerEdge rated(long id, long a, long b, int capacity) {
        return new PowerEdge(
                new PowerEdgeId(id), new PowerNodeId(a), new PowerNodeId(b), capacity, true, false);
    }
}
