package dev.voidcraft.diagnostics.power;

import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerGraph;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTickResult;
import dev.voidcraft.model.power.PowerEdge;
import dev.voidcraft.model.power.PowerIsolationCause;
import dev.voidcraft.model.power.PowerNetworkAggregates;
import dev.voidcraft.model.power.PowerNetworkFlow;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Bounded diagnostic inspection of one ship's power topology.
 *
 * <p>This is the surface that answers "why is this consumer dark?": which networks exist and how
 * much they declare, which nodes are isolated and the exact {@link PowerIsolationCause} for each,
 * where each network's capacity bottleneck sits, and how far behind the published view is. Lines
 * are diagnostic phrases derived from retained authoritative state — the published view and the
 * live graph's edge list — never a fresh traversal, and every list is capped so a mega-ship
 * cannot turn one inspection into an unbounded payload. This is a server-side developer surface;
 * no ordinary client projection contains it.
 */
@CalledOn(ThreadRole.GAME)
public final class PowerInspector {

    /** The most network and isolation lines one inspection returns. */
    public static final int DEFAULT_LINE_LIMIT = 64;

    /** The most edges one bottleneck sweep examines. */
    public static final int DEFAULT_EDGE_LIMIT = 4_096;

    private final PowerNetworkSystem system;
    private final Optional<PowerAllocationSystem> allocation;
    private final int lineLimit;
    private final int edgeLimit;

    /**
     * @param system the live power topology
     */
    public PowerInspector(PowerNetworkSystem system) {
        this(system, null, DEFAULT_LINE_LIMIT, DEFAULT_EDGE_LIMIT);
    }

    /**
     * @param system the live power topology
     * @param allocation the P5 solver whose last view explains served watts
     */
    public PowerInspector(PowerNetworkSystem system, PowerAllocationSystem allocation) {
        this(system, allocation, DEFAULT_LINE_LIMIT, DEFAULT_EDGE_LIMIT);
    }

    /**
     * @param system the live power state
     * @param lineLimit the most network and isolation lines one inspection returns; positive
     * @param edgeLimit the most edges one bottleneck sweep examines; positive
     */
    public PowerInspector(PowerNetworkSystem system, int lineLimit, int edgeLimit) {
        this(system, null, lineLimit, edgeLimit);
    }

    /**
     * @param system the live power topology
     * @param allocation the P5 solver, or {@code null} when inspecting topology only
     * @param lineLimit the most network and isolation lines one inspection returns; positive
     * @param edgeLimit the most edges one bottleneck sweep examines; positive
     */
    public PowerInspector(
            PowerNetworkSystem system,
            PowerAllocationSystem allocation,
            int lineLimit,
            int edgeLimit) {
        this.system = Objects.requireNonNull(system, "system");
        this.allocation = Optional.ofNullable(allocation);
        if (lineLimit < 1) {
            throw new IllegalArgumentException("line limit must be positive, got " + lineLimit);
        }
        if (edgeLimit < 1) {
            throw new IllegalArgumentException("edge limit must be positive, got " + edgeLimit);
        }
        this.lineLimit = lineLimit;
        this.edgeLimit = edgeLimit;
    }

    /**
     * Inspects one ship's power topology.
     *
     * @param ship the ship
     * @return the inspection, empty when the ship is not admitted to the power system
     */
    public Optional<ShipPowerInspection> inspect(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Optional<PowerPublishedView> published = system.published(ship);
        if (published.isEmpty()) {
            return Optional.empty();
        }
        PowerPublishedView view = published.get();
        Map<PowerNetworkId, Integer> bottlenecks = bottlenecksOf(ship, view);
        List<String> networkLines = new ArrayList<>();
        for (PowerNetworkAggregates aggregates : view.aggregates().values()) {
            if (networkLines.size() == lineLimit) {
                break;
            }
            Integer bottleneck = bottlenecks.get(aggregates.network());
            String line = String.format(Locale.ROOT,
                    "%s:nodes=%d:conduits=%d:breakers=%d:gen=%d:store=%d:demand=%d:bottleneck=%s",
                    aggregates.network(),
                    aggregates.nodeCount(),
                    aggregates.conduitCount(),
                    aggregates.breakerCount(),
                    aggregates.generationCapacity(),
                    aggregates.storageCapacity(),
                    aggregates.consumerDemand(),
                    bottleneck == null ? "none" : bottleneck.toString());
            PowerNetworkFlow flow = allocation
                    .flatMap(allocator -> allocator.last(ship))
                    .flatMap(allocated -> allocated.flow(aggregates.network()))
                    .orElse(null);
            if (flow != null) {
                line = String.format(Locale.ROOT,
                        "%s:alloc=g%d/c%d/ch%d/dch%d/u%d",
                        line,
                        flow.generation(),
                        flow.consumption(),
                        flow.storageCharge(),
                        flow.storageDischarge(),
                        flow.unused());
            }
            networkLines.add(line);
        }
        List<String> isolationLines = new ArrayList<>();
        for (Map.Entry<PowerNodeId, PowerIsolationCause> isolated : view.isolated().entrySet()) {
            if (isolationLines.size() == lineLimit) {
                break;
            }
            isolationLines.add(isolated.getKey() + ":isolated=" + isolated.getValue());
        }
        PowerTickResult last = system.lastTickResult();
        String backlog = String.format(Locale.ROOT,
                "dirty=%s:remaining=%d:examined=%d:published=%d:stale=%d:cancelled=%d:rejected=%d",
                system.dirty(ship),
                last.returnedObligations(),
                last.examinedDirty(),
                last.published(),
                last.staleRejections(),
                last.cancelledRejections(),
                last.jobsRejected());
        return Optional.of(new ShipPowerInspection(
                ship,
                view.topologyVersion(),
                view.ownershipValid(),
                view.dirty(),
                view.aggregates().size(),
                view.isolated().size(),
                networkLines,
                isolationLines,
                backlog));
    }

    /**
     * The smallest conducting-edge capacity per network: the link a saturated network fails at
     * first. ADR-0012 D1 conduction requires the edge and both endpoints, so an edge into a
     * damaged node contributes nothing. Reads a bounded copy of the retained edge list; it never
     * walks connectivity.
     */
    private Map<PowerNetworkId, Integer> bottlenecksOf(ShipKey ship, PowerPublishedView view) {
        Optional<PowerGraph> graph = system.graph(ship);
        Map<PowerNetworkId, Integer> bottlenecks = new LinkedHashMap<>();
        if (graph.isEmpty() || view.dirty() || !view.ownershipValid()) {
            return bottlenecks;
        }
        for (PowerEdge edge : graph.get().edges(edgeLimit)) {
            if (!edge.conducting()) {
                continue;
            }
            Optional<PowerNetworkId> networkA = view.networkOf(edge.a());
            Optional<PowerNetworkId> networkB = view.networkOf(edge.b());
            if (networkA.isEmpty() || !networkA.equals(networkB)) {
                continue;
            }
            bottlenecks.merge(networkA.get(), edge.capacity(), Math::min);
        }
        return bottlenecks;
    }

    /**
     * Bounded per-ship inspection payload.
     *
     * @param ship the ship
     * @param topologyVersion the graph version the published view was computed from
     * @param ownershipValid false while split/merge ownership is unassigned
     * @param dirty whether the live graph is ahead of the published view
     * @param networkCount every conducting network, including ones beyond the line cap
     * @param isolatedCount every isolated node, including ones beyond the line cap
     * @param networkLines bounded per-network aggregate and bottleneck phrases
     * @param isolationLines bounded per-node isolation causes
     * @param backlog update backlog and last-pump counters as one phrase
     */
    public record ShipPowerInspection(
            ShipKey ship,
            long topologyVersion,
            boolean ownershipValid,
            boolean dirty,
            int networkCount,
            int isolatedCount,
            List<String> networkLines,
            List<String> isolationLines,
            String backlog) {

        public ShipPowerInspection {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(networkLines, "networkLines");
            Objects.requireNonNull(isolationLines, "isolationLines");
            Objects.requireNonNull(backlog, "backlog");
            networkLines = List.copyOf(networkLines);
            isolationLines = List.copyOf(isolationLines);
        }
    }
}
