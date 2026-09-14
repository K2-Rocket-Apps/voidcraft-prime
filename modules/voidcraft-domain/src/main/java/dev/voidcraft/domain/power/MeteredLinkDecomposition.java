package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerCutLink;
import dev.voidcraft.model.power.PowerDeliveryLimits;
import dev.voidcraft.model.power.PowerEdge;
import dev.voidcraft.model.power.PowerEdgeId;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerRating;
import dev.voidcraft.model.power.PowerSegmentId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Finds the metered links a network cannot route around, and the segments they separate.
 *
 * <p>A link rated below standard installation only limits anything if it is the <em>only</em> way
 * between the two halves it joins: with an alternate route, how much travels down each path is a
 * flow question ADR-0012 deliberately does not answer. So this looks for bridges — links whose
 * removal disconnects the network — among the metered links only, and publishes the components
 * that remain once they are cut as {@link PowerSegmentId segments}.
 *
 * <h2>Cost</h2>
 *
 * <p>A ship with no conducting metered link — which today means every ship carrying no emergency
 * cable — pays one scan of the retained edge list and stops there, walking no connectivity. When
 * one does exist, the bridge search and the segment walk are each one pass over the affected
 * networks only: proportional to those networks, the same order as building the published view
 * that carries them, and never a whole-ship or per-tick scan, because this runs where the view is
 * built, which is P4's already-bounded publication path. What the rated-link count bounds is the
 * number of segments produced, and therefore the allocator's per-demand walk — not this.
 */
final class MeteredLinkDecomposition {

    private MeteredLinkDecomposition() {
    }

    /**
     * Decomposes every published network that carries a metered link it cannot route around.
     *
     * @param graph the live graph the view is being built from
     * @param networkOf the conducting assignment the view publishes
     * @param members conducting members per network, insertion-stable
     * @return the limits, {@link PowerDeliveryLimits#none()} when no metered link binds
     */
    static PowerDeliveryLimits of(
            PowerGraph graph,
            Map<PowerNodeId, PowerNetworkId> networkOf,
            Map<PowerNetworkId, LinkedHashSet<PowerNodeId>> members) {
        LinkedHashSet<PowerNetworkId> candidates = new LinkedHashSet<>();
        for (PowerEdge edge : graph.edges()) {
            if (!edge.conducting() || !PowerRating.metered(edge.capacity())) {
                continue;
            }
            PowerNetworkId network = networkOf.get(edge.a());
            if (network != null && network.equals(networkOf.get(edge.b()))) {
                candidates.add(network);
            }
        }
        if (candidates.isEmpty()) {
            return PowerDeliveryLimits.none();
        }
        Map<PowerNodeId, PowerSegmentId> segmentOf = new LinkedHashMap<>();
        List<PowerCutLink> links = new ArrayList<>();
        long nextSegment = 1L;
        for (PowerNetworkId network : candidates) {
            LinkedHashSet<PowerNodeId> group = members.get(network);
            if (group == null || group.isEmpty()) {
                continue;
            }
            nextSegment = decompose(graph, group, nextSegment, segmentOf, links);
        }
        links.sort(Comparator.comparingLong(link -> link.link().value()));
        return new PowerDeliveryLimits(segmentOf, links);
    }

    private static long decompose(
            PowerGraph graph,
            LinkedHashSet<PowerNodeId> group,
            long nextSegment,
            Map<PowerNodeId, PowerSegmentId> segmentOf,
            List<PowerCutLink> links) {
        Adjacency adjacency = Adjacency.of(graph, group);
        boolean[] cut = bridges(adjacency);
        boolean any = false;
        for (int edge = 0; edge < cut.length; edge++) {
            if (cut[edge] && PowerRating.metered(adjacency.edges.get(edge).capacity())) {
                any = true;
            } else {
                cut[edge] = false;
            }
        }
        if (!any) {
            return nextSegment;
        }
        int[] segment = segments(adjacency, cut);
        Map<Integer, PowerSegmentId> minted = new LinkedHashMap<>();
        for (int node = 0; node < adjacency.size(); node++) {
            int component = segment[node];
            PowerSegmentId id = minted.get(component);
            if (id == null) {
                id = new PowerSegmentId(nextSegment++);
                minted.put(component, id);
            }
            segmentOf.put(adjacency.nodes.get(node), id);
        }
        for (int edge = 0; edge < cut.length; edge++) {
            if (!cut[edge]) {
                continue;
            }
            PowerEdge link = adjacency.edges.get(edge);
            PowerSegmentId a = minted.get(segment[adjacency.index(link.a())]);
            PowerSegmentId b = minted.get(segment[adjacency.index(link.b())]);
            if (a == null || b == null || a.equals(b)) {
                continue;
            }
            links.add(new PowerCutLink(link.id(), link.a(), link.b(), a, b, link.capacity()));
        }
        return nextSegment;
    }

    /** Iterative low-link search; the incoming edge is skipped by identity, so parallels survive. */
    private static boolean[] bridges(Adjacency adjacency) {
        int size = adjacency.size();
        boolean[] cut = new boolean[adjacency.edges.size()];
        int[] discovered = new int[size];
        int[] low = new int[size];
        Arrays.fill(discovered, -1);
        int[] stackNode = new int[size];
        int[] stackCursor = new int[size];
        int[] stackEdge = new int[size];
        int timer = 0;
        for (int start = 0; start < size; start++) {
            if (discovered[start] != -1) {
                continue;
            }
            int top = 0;
            stackNode[0] = start;
            stackCursor[0] = 0;
            stackEdge[0] = -1;
            discovered[start] = timer;
            low[start] = timer;
            timer++;
            while (top >= 0) {
                int node = stackNode[top];
                int[] incident = adjacency.incident(node);
                if (stackCursor[top] < incident.length) {
                    int at = stackCursor[top];
                    stackCursor[top] += 2;
                    int next = incident[at];
                    int edge = incident[at + 1];
                    if (edge == stackEdge[top]) {
                        continue;
                    }
                    if (discovered[next] != -1) {
                        low[node] = Math.min(low[node], discovered[next]);
                        continue;
                    }
                    discovered[next] = timer;
                    low[next] = timer;
                    timer++;
                    top++;
                    stackNode[top] = next;
                    stackCursor[top] = 0;
                    stackEdge[top] = edge;
                    continue;
                }
                int entered = stackEdge[top];
                top--;
                if (top < 0) {
                    break;
                }
                int parent = stackNode[top];
                low[parent] = Math.min(low[parent], low[node]);
                if (low[node] > discovered[parent]) {
                    cut[entered] = true;
                }
            }
        }
        return cut;
    }

    /** Components that remain once every metered cut link is removed. */
    private static int[] segments(Adjacency adjacency, boolean[] cut) {
        int size = adjacency.size();
        int[] segment = new int[size];
        Arrays.fill(segment, -1);
        int[] stack = new int[size];
        int next = 0;
        for (int start = 0; start < size; start++) {
            if (segment[start] != -1) {
                continue;
            }
            int component = next++;
            int top = 0;
            stack[0] = start;
            segment[start] = component;
            while (top >= 0) {
                int node = stack[top--];
                int[] incident = adjacency.incident(node);
                for (int at = 0; at < incident.length; at += 2) {
                    if (cut[incident[at + 1]] || segment[incident[at]] != -1) {
                        continue;
                    }
                    segment[incident[at]] = component;
                    stack[++top] = incident[at];
                }
            }
        }
        return segment;
    }

    /** The conducting subgraph of one network, indexed for array walks. */
    private static final class Adjacency {

        private final List<PowerNodeId> nodes;
        private final Map<PowerNodeId, Integer> index;
        private final List<PowerEdge> edges;
        private final int[][] incident;

        private Adjacency(
                List<PowerNodeId> nodes,
                Map<PowerNodeId, Integer> index,
                List<PowerEdge> edges,
                int[][] incident) {
            this.nodes = nodes;
            this.index = index;
            this.edges = edges;
            this.incident = incident;
        }

        static Adjacency of(PowerGraph graph, LinkedHashSet<PowerNodeId> group) {
            List<PowerNodeId> nodes = new ArrayList<>(group);
            Map<PowerNodeId, Integer> index = new LinkedHashMap<>();
            for (int at = 0; at < nodes.size(); at++) {
                index.put(nodes.get(at), at);
            }
            Map<PowerEdgeId, Integer> edgeIndex = new LinkedHashMap<>();
            List<PowerEdge> edges = new ArrayList<>();
            List<List<Integer>> pairs = new ArrayList<>(nodes.size());
            for (int at = 0; at < nodes.size(); at++) {
                pairs.add(new ArrayList<>());
            }
            for (int at = 0; at < nodes.size(); at++) {
                PowerNodeId node = nodes.get(at);
                for (PowerEdge edge : graph.conductingIncident(node)) {
                    Integer other = index.get(edge.other(node));
                    if (other == null) {
                        continue;
                    }
                    Integer edgeAt = edgeIndex.get(edge.id());
                    if (edgeAt == null) {
                        edgeAt = edges.size();
                        edgeIndex.put(edge.id(), edgeAt);
                        edges.add(edge);
                    }
                    pairs.get(at).add(other);
                    pairs.get(at).add(edgeAt);
                }
            }
            int[][] incident = new int[nodes.size()][];
            for (int at = 0; at < nodes.size(); at++) {
                List<Integer> flat = pairs.get(at);
                int[] row = new int[flat.size()];
                for (int slot = 0; slot < flat.size(); slot++) {
                    row[slot] = flat.get(slot);
                }
                incident[at] = row;
            }
            return new Adjacency(nodes, index, edges, incident);
        }

        int size() {
            return nodes.size();
        }

        int index(PowerNodeId node) {
            Integer at = index.get(node);
            return at == null ? -1 : at;
        }

        int[] incident(int node) {
            return incident[node];
        }
    }
}
