package dev.voidcraft.model.power;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bounded deterministic P5 allocator: declared watts in, conserved flows out.
 *
 * <p>This is not a Kirchhoff solver. ADR-0012 D6 makes allocation a declared-capacity contract
 * over the published networks: each conducting component is one pool of generation, storage, and
 * demand. Priorities order consumers inside a pool; storage charges from surplus and discharges
 * into deficit; attached loads join a pool by face adjacency. Everything a solve needs of the
 * view's shape — which network each cell is in, each network's generators and storage in id order,
 * its consumers — is an {@link Index} built once per published view; a solve against it costs
 * {@code O(consumers + sources + attached)}, with no search, no per-tick graph walk, and no work
 * for the conduits that only carry the watts.
 *
 * <p>One thing is more than a pool. A network that carries a {@link PowerRating#metered(int)
 * metered} cut link is published already decomposed into segments joined by rated links
 * ({@link PowerDeliveryLimits}), and watts crossing such a link are capped at its rating. Because
 * every listed link is a cut link, the segments form a tree and the flow across each one is
 * determined rather than searched for: serving one demand walks the segment tree, not the graph,
 * and the whole extra cost is bounded by the number of deliberately under-rated links a ship
 * carries. A load that could have been served by supply it cannot reach through a saturated link
 * is shed as {@link PowerShedReason#LINK_LIMITED}, which is distinct from running out of watts.
 *
 * <p>A dirty or ownership-invalid view degrades: generation is zero, storage is frozen, and every
 * load is isolated. The same inputs produce the same outputs; visit order is network id, then
 * priority, then component/node id.
 */
public final class PowerAllocator {

    private static final int[][] FACES = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    private static final Comparator<Demand> DEMAND_ORDER = Comparator
            .comparingInt((Demand demand) -> demand.priority.ordinal())
            .thenComparingLong(demand -> demand.sortId);

    private PowerAllocator() {
    }

    /**
     * Allocates one tick against a published topology view.
     *
     * @param view the P4-published view; never the live graph
     * @param storedEnergy current stored watt-ticks, missing treated as zero, clamped to capacity
     * @param priorities consumer bands, missing treated as {@link PowerPriority#NORMAL}
     * @param extraDemand same-tick reservations added to graph consumers, missing treated as zero
     * @param attached loads that join by adjacency (actuators)
     * @return a conserving allocation, possibly degraded
     */
    public static PowerAllocationView allocate(
            PowerPublishedView view,
            Map<PowerNodeId, Integer> storedEnergy,
            Map<PowerNodeId, PowerPriority> priorities,
            Map<PowerNodeId, Integer> extraDemand,
            List<PowerAttachedLoad> attached) {
        return allocate(view, storedEnergy, priorities, extraDemand, attached, Map.of());
    }

    /**
     * Allocates one tick with per-generator output ceilings (ADR-0017 D2).
     *
     * @param view the P4-published view; never the live graph
     * @param storedEnergy current stored watt-ticks, missing treated as zero, clamped to capacity
     * @param priorities consumer bands, missing treated as {@link PowerPriority#NORMAL}
     * @param extraDemand same-tick reservations added to graph consumers, missing treated as zero
     * @param attached loads that join by adjacency (actuators)
     * @param generationCeiling ramped output ceilings; a generator contributes
     *     {@code min(declaredCapacity, ceiling)} and a missing entry means declared capacity
     * @return a conserving allocation, possibly degraded
     */
    public static PowerAllocationView allocate(
            PowerPublishedView view,
            Map<PowerNodeId, Integer> storedEnergy,
            Map<PowerNodeId, PowerPriority> priorities,
            Map<PowerNodeId, Integer> extraDemand,
            List<PowerAttachedLoad> attached,
            Map<PowerNodeId, Integer> generationCeiling) {
        return allocate(view, index(view), storedEnergy, priorities, extraDemand, attached, generationCeiling);
    }

    /**
     * Allocates one tick against an {@link Index} already built for this view: the same answer as
     * {@link #allocate(PowerPublishedView, Map, Map, Map, List, Map)}, without rebuilding the index.
     * A caller that solves the same published view tick after tick builds the index once.
     *
     * @param view the P4-published view; never the live graph
     * @param index {@link #index(PowerPublishedView)} of this view
     * @param storedEnergy current stored watt-ticks, missing treated as zero, clamped to capacity
     * @param priorities consumer bands, missing treated as {@link PowerPriority#NORMAL}
     * @param extraDemand same-tick reservations added to graph consumers, missing treated as zero
     * @param attached loads that join by adjacency (actuators)
     * @param generationCeiling ramped output ceilings; a missing entry means declared capacity
     * @return a conserving allocation, possibly degraded
     * @throws IllegalArgumentException when the index was built for a different view
     */
    public static PowerAllocationView allocate(
            PowerPublishedView view,
            Index index,
            Map<PowerNodeId, Integer> storedEnergy,
            Map<PowerNodeId, PowerPriority> priorities,
            Map<PowerNodeId, Integer> extraDemand,
            List<PowerAttachedLoad> attached,
            Map<PowerNodeId, Integer> generationCeiling) {
        return allocate(view, index, storedEnergy, priorities, extraDemand, attached, generationCeiling, Set.of());
    }

    /** Allocates normally but lets only life support draw storage on the locked networks. */
    public static PowerAllocationView allocate(
            PowerPublishedView view, Index index, Map<PowerNodeId, Integer> storedEnergy,
            Map<PowerNodeId, PowerPriority> priorities, Map<PowerNodeId, Integer> extraDemand,
            List<PowerAttachedLoad> attached, Map<PowerNodeId, Integer> generationCeiling,
            Set<PowerNetworkId> lifeSupportLocks) {
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(index, "index");
        Objects.requireNonNull(storedEnergy, "storedEnergy");
        Objects.requireNonNull(priorities, "priorities");
        Objects.requireNonNull(extraDemand, "extraDemand");
        Objects.requireNonNull(attached, "attached");
        Objects.requireNonNull(generationCeiling, "generationCeiling");
        if (!index.isFor(view)) {
            throw new IllegalArgumentException("the index was built for a different published view of "
                    + view.ship() + " than version " + view.topologyVersion());
        }
        Map<PowerNodeId, Integer> stored = freezeStorage(view, index, storedEnergy);
        if (!PowerAllocationContract.solvable(view)) {
            return degrade(view, index, stored, priorities, extraDemand, attached);
        }
        return solve(view, index, stored, priorities, extraDemand, attached, generationCeiling, lifeSupportLocks);
    }

    /**
     * Builds what every solve of this view needs of its shape. Walks every node once.
     *
     * @param view the published view
     * @return its index
     */
    public static Index index(PowerPublishedView view) {
        Objects.requireNonNull(view, "view");
        return new Index(view);
    }

    /**
     * What a solve needs of a published view that does not change while the view does not: which
     * network each cell belongs to (for attaching loads by adjacency), the rated cut links by network,
     * each network's generators and storage in node-id order, the members of every network that has
     * rated links in node-id order, and the view's consumers and storage in the view's own order.
     *
     * <p>It is keyed to the view's node, contribution and delivery maps rather than to the view
     * object, so a republished copy of the same topology (a dirty flag raised and cleared) keeps it.
     * Immutable once built.
     */
    public static final class Index {
        private final Map<PowerNodeId, PowerNetworkId> networkOf;
        private final Map<PowerNodeId, PowerNodeContribution> contributions;
        private final PowerDeliveryLimits delivery;
        private final Map<BlockCell, PowerNetworkId> cellNetwork;
        private final Map<PowerNetworkId, List<PowerCutLink>> cutLinks;
        private final Map<BlockCell, PowerNodeId> cellNode;
        private final List<PowerNetworkId> networks;
        private final Map<PowerNetworkId, List<PowerNodeId>> sources;
        private final Map<PowerNetworkId, List<PowerNodeId>> sortedMembers;
        private final List<PowerNodeId> consumers;
        private final List<PowerNodeId> storage;
        private final List<PowerNodeId> generators;
        private final Map<PowerNetworkId, List<PowerNodeId>> breakers;
        /**
         * Which network a load at a cell attaches to, remembered per cell: the answer is a function of
         * this view alone, and a ship's actuators ask it from the same cells every tick. Filled as
         * cells are asked about, so it holds the ship's load cells and nothing else.
         */
        private final Map<BlockCell, Optional<PowerNetworkId>> attachments = new ConcurrentHashMap<>();

        private Index(PowerPublishedView view) {
            this.networkOf = view.networkOf();
            this.contributions = view.contributions();
            this.delivery = view.delivery();
            this.cellNetwork = Collections.unmodifiableMap(cellIndex(view));
            Map<PowerNetworkId, List<PowerCutLink>> links = delivery.byNetwork(networkOf);
            this.cutLinks = Collections.unmodifiableMap(links);
            this.cellNode = links.isEmpty() ? Map.of() : Collections.unmodifiableMap(nodeIndex(view));
            List<PowerNetworkId> ordered = new ArrayList<>(view.members().keySet());
            ordered.sort(Comparator.comparingLong(PowerNetworkId::value));
            this.networks = List.copyOf(ordered);
            Map<PowerNetworkId, List<PowerNodeId>> bySource = new HashMap<>();
            Map<PowerNetworkId, List<PowerNodeId>> bySorted = new HashMap<>();
            Map<PowerNetworkId, List<PowerNodeId>> byBreaker = new HashMap<>();
            for (PowerNetworkId network : ordered) {
                List<PowerNodeId> members = view.members().getOrDefault(network, List.of());
                List<PowerNodeId> supply = new ArrayList<>();
                List<PowerNodeId> switches = new ArrayList<>();
                for (PowerNodeId member : members) {
                    PowerNodeContribution contribution = contributions.get(member);
                    if (contribution != null && (contribution.role() == PowerNodeRole.GENERATOR
                            || contribution.role() == PowerNodeRole.STORAGE)) {
                        supply.add(member);
                    } else if (contribution != null && contribution.role() == PowerNodeRole.BREAKER) {
                        switches.add(member);
                    }
                }
                supply.sort(Comparator.comparingLong(PowerNodeId::value));
                bySource.put(network, List.copyOf(supply));
                if (!switches.isEmpty()) {
                    byBreaker.put(network, List.copyOf(switches));
                }
                if (links.containsKey(network)) {
                    List<PowerNodeId> sorted = new ArrayList<>(members);
                    sorted.sort(Comparator.comparingLong(PowerNodeId::value));
                    bySorted.put(network, List.copyOf(sorted));
                }
            }
            this.sources = Collections.unmodifiableMap(bySource);
            this.sortedMembers = Collections.unmodifiableMap(bySorted);
            this.breakers = Collections.unmodifiableMap(byBreaker);
            List<PowerNodeId> loads = new ArrayList<>();
            List<PowerNodeId> batteries = new ArrayList<>();
            List<PowerNodeId> cores = new ArrayList<>();
            for (Map.Entry<PowerNodeId, PowerNodeContribution> entry : contributions.entrySet()) {
                if (entry.getValue().role() == PowerNodeRole.CONSUMER) {
                    loads.add(entry.getKey());
                } else if (entry.getValue().role() == PowerNodeRole.STORAGE) {
                    batteries.add(entry.getKey());
                } else if (entry.getValue().role() == PowerNodeRole.GENERATOR) {
                    cores.add(entry.getKey());
                }
            }
            this.consumers = List.copyOf(loads);
            this.storage = List.copyOf(batteries);
            this.generators = List.copyOf(cores);
        }

        /**
         * The network a load at a cell joins: the lowest-id network among the nodes at and beside it.
         *
         * @param cell the load's cell
         * @return the network, or null when no conducting node touches it
         */
        public PowerNetworkId attached(BlockCell cell) {
            Optional<PowerNetworkId> known = attachments.get(cell);
            if (known == null) {
                known = Optional.ofNullable(attach(cell, cellNetwork));
                attachments.put(cell, known);
            }
            return known.orElse(null);
        }

        /** @return every generator the view knows, conducting or not, in the view's own order */
        public List<PowerNodeId> generators() {
            return generators;
        }

        /**
         * @param network a published network
         * @return its generators and storage, in node-id order; empty for an unknown network
         */
        public List<PowerNodeId> sources(PowerNetworkId network) {
            return sources.getOrDefault(network, List.of());
        }

        /**
         * @param network a published network
         * @return the breakers among its members, in member order; empty for an unknown network
         */
        public List<PowerNodeId> breakers(PowerNetworkId network) {
            return breakers.getOrDefault(network, List.of());
        }

        /**
         * @param view a published view
         * @return whether this index describes that view's topology
         */
        public boolean isFor(PowerPublishedView view) {
            return view.networkOf() == networkOf && view.contributions() == contributions
                    && view.delivery() == delivery;
        }
    }

    private static PowerAllocationView degrade(
            PowerPublishedView view,
            Index index,
            Map<PowerNodeId, Integer> stored,
            Map<PowerNodeId, PowerPriority> priorities,
            Map<PowerNodeId, Integer> extraDemand,
            List<PowerAttachedLoad> attached) {
        PowerDegradeReason reason = !view.ownershipValid()
                ? PowerDegradeReason.OWNERSHIP_INVALID
                : PowerDegradeReason.DIRTY;
        Map<PowerNetworkId, PowerNetworkFlow> flows = new LinkedHashMap<>();
        for (PowerNetworkId network : index.networks) {
            flows.put(network, new PowerNetworkFlow(network, 0, 0, 0, 0, 0, 0));
        }
        Map<PowerNodeId, PowerConsumerShare> consumers = new LinkedHashMap<>();
        int isolated = 0;
        for (PowerNodeId node : index.consumers) {
            int demand = demandOf(node, view.contributions().get(node), extraDemand);
            consumers.put(
                    node,
                    new PowerConsumerShare(
                            demand,
                            0,
                            priorities.getOrDefault(node, PowerPriority.NORMAL),
                            PowerShedReason.DEGRADED));
            isolated = Math.addExact(isolated, demand);
        }
        Map<ComponentKey, PowerConsumerShare> attachedShares = new LinkedHashMap<>();
        for (PowerAttachedLoad load : attached) {
            attachedShares.put(
                    load.key(),
                    new PowerConsumerShare(
                            load.demandWatts(), 0, load.priority(), PowerShedReason.DEGRADED));
            isolated = Math.addExact(isolated, load.demandWatts());
        }
        return new PowerAllocationView(
                view.ship(),
                view.topologyVersion(),
                reason,
                flows,
                consumers,
                attachedShares,
                stored,
                isolated);
    }

    private static PowerAllocationView solve(
            PowerPublishedView view,
            Index index,
            Map<PowerNodeId, Integer> stored,
            Map<PowerNodeId, PowerPriority> priorities,
            Map<PowerNodeId, Integer> extraDemand,
            List<PowerAttachedLoad> attached,
            Map<PowerNodeId, Integer> generationCeiling, Set<PowerNetworkId> lifeSupportLocks) {
        PowerDeliveryLimits limits = view.delivery();
        Map<PowerNetworkId, List<PowerCutLink>> cutLinks = index.cutLinks;
        Map<BlockCell, PowerNodeId> cellNode = index.cellNode;
        Map<PowerNetworkId, List<Demand>> demands = new LinkedHashMap<>();
        List<PowerNetworkId> networks = index.networks;
        for (PowerNetworkId network : networks) {
            demands.put(network, new ArrayList<>());
        }
        Map<PowerNodeId, PowerConsumerShare> consumers = new LinkedHashMap<>();
        Map<ComponentKey, PowerConsumerShare> attachedShares = new LinkedHashMap<>();
        int isolated = 0;

        for (PowerNodeId node : index.consumers) {
            int demand = demandOf(node, view.contributions().get(node), extraDemand);
            PowerPriority priority = priorities.getOrDefault(node, PowerPriority.NORMAL);
            PowerNetworkId network = view.networkOf().get(node);
            if (network == null) {
                consumers.put(
                        node,
                        new PowerConsumerShare(demand, 0, priority, PowerShedReason.ISOLATED));
                isolated = Math.addExact(isolated, demand);
            } else {
                Demand graphDemand = Demand.graph(node, demand, priority);
                graphDemand.segment = limits.segmentOf().get(node);
                demands.get(network).add(graphDemand);
            }
        }
        for (PowerAttachedLoad load : attached) {
            PowerNetworkId network = index.attached(load.cell());
            if (network == null) {
                attachedShares.put(
                        load.key(),
                        new PowerConsumerShare(
                                load.demandWatts(),
                                0,
                                load.priority(),
                                PowerShedReason.ISOLATED));
                isolated = Math.addExact(isolated, load.demandWatts());
            } else {
                Demand attachedDemand = Demand.attached(load);
                attachedDemand.segment =
                        attachSegment(load.cell(), network, cellNode, view, limits);
                demands.get(network).add(attachedDemand);
            }
        }

        Map<PowerNetworkId, PowerNetworkFlow> flows = new LinkedHashMap<>();
        Map<PowerNodeId, Integer> nextStored = new LinkedHashMap<>(stored);
        Map<PowerEdgeId, PowerLinkLoad> linkLoads = new LinkedHashMap<>();
        for (PowerNetworkId network : networks) {
            List<PowerCutLink> rated = cutLinks.getOrDefault(network, List.of());
            boolean locked = lifeSupportLocks.contains(network);
            NetworkSolve solved = rated.isEmpty()
                    ? solveNetwork(view, index, network, stored, demands.get(network), generationCeiling, locked)
                    : solveSegmented(
                            view,
                            index,
                            network,
                            stored,
                            demands.get(network),
                            generationCeiling,
                            rated,
                            linkLoads, locked);
            flows.put(network, solved.flow);
            nextStored.putAll(solved.stored);
            for (Demand demand : demands.get(network)) {
                PowerConsumerShare share = new PowerConsumerShare(
                        demand.watts, demand.served, demand.priority, demand.reason);
                if (demand.node != null) {
                    consumers.put(demand.node, share);
                } else {
                    attachedShares.put(demand.key, share);
                }
            }
        }
        return new PowerAllocationView(
                view.ship(),
                view.topologyVersion(),
                PowerDegradeReason.NONE,
                flows,
                consumers,
                attachedShares,
                nextStored,
                isolated,
                linkLoads);
    }

    private static NetworkSolve solveNetwork(
            PowerPublishedView view,
            Index index,
            PowerNetworkId network,
            Map<PowerNodeId, Integer> stored,
            List<Demand> demands,
            Map<PowerNodeId, Integer> generationCeiling, boolean locked) {
        // Only a network's generators and storage carry watts into it; its conduits and loads are
        // not read here, and the index already holds the supply in node-id order.
        int generationCap = 0;
        List<Battery> batteries = new ArrayList<>();
        for (PowerNodeId id : index.sources.getOrDefault(network, List.of())) {
            PowerNodeContribution contribution = view.contributions().get(id);
            if (contribution == null) {
                continue;
            }
            switch (contribution.role()) {
                case GENERATOR -> generationCap = Math.addExact(
                        generationCap, effectiveGeneration(id, contribution, generationCeiling));
                case STORAGE -> batteries.add(new Battery(id, stored.getOrDefault(id, 0),
                        contribution.declaredCapacity()));
                default -> { }
            }
        }
        demands.sort(DEMAND_ORDER);
        int generationLeft = generationCap;
        int consumption = 0;
        int discharge = 0;
        for (Demand demand : demands) {
            int generated = Math.min(demand.watts, generationLeft);
            generationLeft -= generated;
            int fromStorage = locked && !demand.lifeSupport ? 0
                    : discharge(batteries, demand.watts - generated, demand.lifeSupport);
            demand.served = generated + fromStorage;
            discharge = Math.addExact(discharge, fromStorage);
            consumption = Math.addExact(consumption, demand.served);
            boolean fed = demand.watts != 0 || generationLeft > 0
                    || (!locked || demand.lifeSupport)
                            && batteries.stream().anyMatch(battery -> battery.available(demand.lifeSupport) > 0);
            demand.reason = demand.served < demand.watts || !fed ? PowerShedReason.PRIORITY : PowerShedReason.NONE;
        }
        int charge = 0;
        if (discharge == 0) {
            int surplus = Math.min(generationLeft, chargingHeadroom(view, network, consumption));
            for (Battery battery : batteries) {
                int given = Math.min(surplus - charge, battery.chargeRoom());
                charge += given;
                battery.energy += given;
            }
        }
        Map<PowerNodeId, Integer> nextStored = new LinkedHashMap<>();
        for (Battery battery : batteries) {
            nextStored.put(battery.node, battery.energy);
        }
        return new NetworkSolve(new PowerNetworkFlow(network, generationCap, discharge, consumption,
                charge, generationLeft - charge, 0), nextStored);
    }

    private static int chargingHeadroom(PowerPublishedView view, PowerNetworkId network, int consumption) {
        var aggregate = view.aggregates().get(network);
        if (aggregate == null || !OverloadMath.overloadEvaluated(aggregate.conduitCount(), aggregate.breakerCount())) {
            return Integer.MAX_VALUE;
        }
        return Math.max(0, OverloadMath.networkRating(aggregate, ReactorTuning.defaults()) - consumption);
    }

    private static int discharge(List<Battery> batteries, int want, boolean lifeSupport) {
        int taken = 0;
        for (Battery battery : batteries) {
            if (taken >= want) {
                break;
            }
            int from = Math.min(battery.available(lifeSupport), want - taken);
            battery.energy -= from;
            battery.dischargeLeft -= from;
            taken += from;
        }
        return taken;
    }

    /**
     * Allocates one network whose published segments are joined by rated cut links.
     *
     * <p>Identical to {@link #solveNetwork} in every term it reports, and identical in result
     * whenever no rated link actually binds; what it adds is that a demand is served only from
     * supply it can reach without exceeding a link's rating, and that storage charges only from
     * surplus that can reach it. Demands are still served in priority order, so a saturated cable
     * refuses the least important load behind it rather than an arbitrary one.
     */
    private static NetworkSolve solveSegmented(
            PowerPublishedView view,
            Index index,
            PowerNetworkId network,
            Map<PowerNodeId, Integer> stored,
            List<Demand> demands,
            Map<PowerNodeId, Integer> generationCeiling,
            List<PowerCutLink> cutLinks,
            Map<PowerEdgeId, PowerLinkLoad> linkLoads, boolean locked) {
        SegmentTree tree = SegmentTree.of(
                view, index.sortedMembers.getOrDefault(network, List.of()), stored, generationCeiling, cutLinks);
        demands.sort(DEMAND_ORDER);
        // Long, unlike every other accumulator here: this one sums raw declared demand before
        // any supply bounds it, so a fixture that would merely starve on the pooled path must not
        // become an arithmetic failure on this one.
        long[] segmentDemand = new long[tree.size()];
        for (Demand demand : demands) {
            demand.segmentAt = tree.indexOf(demand.segment);
            if (demand.segmentAt >= 0) {
                segmentDemand[demand.segmentAt] += demand.watts;
            }
        }
        int[] required = tree.requiredImports(segmentDemand);
        int generationCap = tree.generationCapacity();
        int consumption = 0;
        int discharge = 0;
        for (Demand demand : demands) {
            int segment = demand.segmentAt;
            int served = 0;
            if (segment >= 0) {
                served = tree.pull(segment, demand.watts, true, demand.lifeSupport);
                int fromStorage = locked && !demand.lifeSupport ? 0
                        : tree.pull(segment, demand.watts - served, false, demand.lifeSupport);
                served = Math.addExact(served, fromStorage);
                discharge = Math.addExact(discharge, fromStorage);
            }
            demand.served = served;
            demand.reason = shedReason(tree, segment, served, demand.watts, demand.lifeSupport,
                    !locked || demand.lifeSupport);
            consumption = Math.addExact(consumption, served);
        }
        int charge = discharge == 0 ? tree.chargeFromSurplus(chargingHeadroom(view, network, consumption)) : 0;
        int unused = generationCap - (consumption - discharge) - charge;
        tree.reportLinks(view, required, linkLoads);
        return new NetworkSolve(
                new PowerNetworkFlow(
                        network, generationCap, discharge, consumption, charge, unused, 0),
                tree.storedEnergy());
    }

    private static PowerShedReason shedReason(
            SegmentTree tree, int segment, int served, int demanded, boolean lifeSupport, boolean useStorage) {
        if (demanded == 0) {
            // An idle load: fed exactly when it sits somewhere supply could still reach (ADR-0068).
            return segment < 0 ? PowerShedReason.ISOLATED
                    : tree.hasSupply(lifeSupport, useStorage) ? PowerShedReason.NONE : PowerShedReason.PRIORITY;
        }
        if (served >= demanded) {
            return PowerShedReason.NONE;
        }
        if (segment < 0) {
            return PowerShedReason.ISOLATED;
        }
        return tree.hasSupply(lifeSupport, useStorage)
                ? PowerShedReason.LINK_LIMITED
                : PowerShedReason.PRIORITY;
    }

    private static Map<BlockCell, PowerNodeId> nodeIndex(PowerPublishedView view) {
        Map<BlockCell, PowerNodeId> index = new LinkedHashMap<>();
        for (PowerNodeId node : view.networkOf().keySet()) {
            PowerNodeContribution contribution = view.contributions().get(node);
            if (contribution == null) {
                continue;
            }
            PowerNodeId existing = index.get(contribution.cell());
            if (existing == null || node.value() < existing.value()) {
                index.put(contribution.cell(), node);
            }
        }
        return index;
    }

    private static PowerSegmentId attachSegment(
            BlockCell cell,
            PowerNetworkId network,
            Map<BlockCell, PowerNodeId> cellNode,
            PowerPublishedView view,
            PowerDeliveryLimits limits) {
        if (cellNode.isEmpty()) {
            return null;
        }
        PowerSegmentId found = segmentAt(cell, network, cellNode, view, limits, null);
        for (int[] face : FACES) {
            found = segmentAt(
                    cell.offset(face[0], face[1], face[2]), network, cellNode, view, limits, found);
        }
        return found;
    }

    private static PowerSegmentId segmentAt(
            BlockCell cell,
            PowerNetworkId network,
            Map<BlockCell, PowerNodeId> cellNode,
            PowerPublishedView view,
            PowerDeliveryLimits limits,
            PowerSegmentId found) {
        PowerNodeId node = cellNode.get(cell);
        if (node == null || !network.equals(view.networkOf().get(node))) {
            return found;
        }
        PowerSegmentId segment = limits.segmentOf().get(node);
        if (segment == null) {
            return found;
        }
        return found == null || segment.value() < found.value() ? segment : found;
    }

    private static Map<PowerNodeId, Integer> freezeStorage(
            PowerPublishedView view, Index index, Map<PowerNodeId, Integer> storedEnergy) {
        Map<PowerNodeId, Integer> stored = new LinkedHashMap<>();
        for (PowerNodeId node : index.storage) {
            int capacity = view.contributions().get(node).declaredCapacity();
            int energy = storedEnergy.getOrDefault(node, 0);
            if (energy < 0) {
                energy = 0;
            }
            if (energy > capacity) {
                energy = capacity;
            }
            stored.put(node, energy);
        }
        return stored;
    }

    private static int effectiveGeneration(
            PowerNodeId node,
            PowerNodeContribution contribution,
            Map<PowerNodeId, Integer> generationCeiling) {
        Integer ceiling = generationCeiling.get(node);
        if (ceiling == null) {
            return contribution.declaredCapacity();
        }
        return Math.min(contribution.declaredCapacity(), Math.max(0, ceiling));
    }

    private static int demandOf(
            PowerNodeId node,
            PowerNodeContribution contribution,
            Map<PowerNodeId, Integer> extraDemand) {
        int extra = extraDemand.getOrDefault(node, 0);
        if (extra < 0) {
            extra = 0;
        }
        return Math.addExact(contribution.declaredCapacity(), extra);
    }

    private static Map<BlockCell, PowerNetworkId> cellIndex(PowerPublishedView view) {
        Map<BlockCell, PowerNetworkId> index = new LinkedHashMap<>();
        for (Map.Entry<PowerNodeId, PowerNetworkId> entry : view.networkOf().entrySet()) {
            PowerNodeContribution contribution = view.contributions().get(entry.getKey());
            if (contribution == null) {
                continue;
            }
            PowerNetworkId existing = index.get(contribution.cell());
            if (existing == null || entry.getValue().value() < existing.value()) {
                index.put(contribution.cell(), entry.getValue());
            }
        }
        return index;
    }

    private static PowerNetworkId attach(BlockCell cell, Map<BlockCell, PowerNetworkId> cellNetwork) {
        PowerNetworkId found = cellNetwork.get(cell);
        for (int[] face : FACES) {
            BlockCell neighbour = cell.offset(face[0], face[1], face[2]);
            PowerNetworkId network = cellNetwork.get(neighbour);
            if (network == null) {
                continue;
            }
            if (found == null || network.value() < found.value()) {
                found = network;
            }
        }
        return found;
    }

    private static final class Demand {
        private final PowerNodeId node;
        private final ComponentKey key;
        private final int watts;
        private final PowerPriority priority;
        private final long sortId;
        private final boolean lifeSupport;
        private int served;
        private PowerShedReason reason = PowerShedReason.NONE;
        private PowerSegmentId segment;
        private int segmentAt = -1;

        private Demand(
                PowerNodeId node, ComponentKey key, int watts, PowerPriority priority, long sortId,
                boolean lifeSupport) {
            this.node = node;
            this.key = key;
            this.watts = watts;
            this.priority = priority;
            this.sortId = sortId;
            this.lifeSupport = lifeSupport;
        }

        static Demand graph(PowerNodeId node, int watts, PowerPriority priority) {
            return new Demand(node, null, watts, priority, node.value(), false);
        }

        static Demand attached(PowerAttachedLoad load) {
            return new Demand(
                    null, load.key(), load.demandWatts(), load.priority(), load.key().value(), load.lifeSupport());
        }
    }

    /**
     * One network's published segments, the rated links joining them, and the flow over both.
     *
     * <p>The structure is a tree — every link here is a cut link — so the watts that must cross
     * each link are determined by what hangs below it, and taking watts out of the network for one
     * demand is a single bounded walk of that tree rather than a search. Nothing here reads the
     * power graph: it is built from the published view and the published decomposition.
     */
    private static final class SegmentTree {

        private final List<PowerSegmentId> segments;
        private final Map<PowerSegmentId, Integer> index;
        private final List<PowerCutLink> links;
        private final int[][] adjacency;
        private final List<List<Battery>> batteries;
        private final int[] linkA;
        private final int[] linkB;
        private final int[] capacity;
        private final int[] net;
        private final int[] generationRemaining;
        private final int[] initialSupply;
        private final int[] visitMark;
        private final int[] stackSegment;
        private final int[] stackBudget;
        private final int[] stackCursor;
        private final int[] stackLink;
        private final int[] stackTaken;
        private final int generationCapacity;
        private int visitEpoch;

        private SegmentTree(
                List<PowerSegmentId> segments,
                Map<PowerSegmentId, Integer> index,
                List<PowerCutLink> links,
                int[][] adjacency,
                List<List<Battery>> batteries,
                int[] linkA,
                int[] linkB,
                int[] capacity,
                int[] generationRemaining,
                int[] initialSupply,
                int generationCapacity) {
            this.segments = segments;
            this.index = index;
            this.links = links;
            this.adjacency = adjacency;
            this.batteries = batteries;
            this.linkA = linkA;
            this.linkB = linkB;
            this.capacity = capacity;
            this.net = new int[capacity.length];
            this.generationRemaining = generationRemaining;
            this.initialSupply = initialSupply;
            this.generationCapacity = generationCapacity;
            int size = Math.max(1, segments.size());
            this.visitMark = new int[size];
            this.stackSegment = new int[size];
            this.stackBudget = new int[size];
            this.stackCursor = new int[size];
            this.stackLink = new int[size];
            this.stackTaken = new int[size];
        }

        static SegmentTree of(
                PowerPublishedView view,
                List<PowerNodeId> members,
                Map<PowerNodeId, Integer> stored,
                Map<PowerNodeId, Integer> generationCeiling,
                List<PowerCutLink> cutLinks) {
            Map<PowerNodeId, PowerSegmentId> segmentOf = view.delivery().segmentOf();
            Map<PowerSegmentId, Integer> index = new LinkedHashMap<>();
            List<PowerSegmentId> segments = new ArrayList<>();
            for (PowerNodeId member : members) {
                PowerSegmentId segment = segmentOf.get(member);
                if (segment != null && !index.containsKey(segment)) {
                    index.put(segment, segments.size());
                    segments.add(segment);
                }
            }
            int size = segments.size();
            int[] generationRemaining = new int[size];
            int[] initialSupply = new int[size];
            List<List<Battery>> batteries = new ArrayList<>(size);
            List<List<Integer>> incidence = new ArrayList<>(size);
            for (int segment = 0; segment < size; segment++) {
                batteries.add(new ArrayList<>());
                incidence.add(new ArrayList<>());
            }
            int generationCapacity = 0;
            for (PowerNodeId member : members) {
                PowerNodeContribution contribution = view.contributions().get(member);
                PowerSegmentId segment = segmentOf.get(member);
                if (contribution == null || segment == null) {
                    continue;
                }
                int at = index.get(segment);
                switch (contribution.role()) {
                    case GENERATOR -> {
                        int watts = effectiveGeneration(member, contribution, generationCeiling);
                        generationRemaining[at] = Math.addExact(generationRemaining[at], watts);
                        initialSupply[at] = addSupply(initialSupply[at], watts);
                        generationCapacity = Math.addExact(generationCapacity, watts);
                    }
                    case STORAGE -> {
                        int energy = stored.getOrDefault(member, 0);
                        Battery battery = new Battery(member, energy, contribution.declaredCapacity());
                        batteries.get(at).add(battery);
                        initialSupply[at] = addSupply(initialSupply[at], battery.available(true));
                    }
                    default -> {
                    }
                }
            }
            List<PowerCutLink> links = new ArrayList<>();
            int[] linkA = new int[cutLinks.size()];
            int[] linkB = new int[cutLinks.size()];
            int[] capacity = new int[cutLinks.size()];
            for (PowerCutLink link : cutLinks) {
                Integer a = index.get(link.segmentA());
                Integer b = index.get(link.segmentB());
                if (a == null || b == null) {
                    continue;
                }
                int at = links.size();
                links.add(link);
                linkA[at] = a;
                linkB[at] = b;
                capacity[at] = link.capacity();
                incidence.get(a).add(at);
                incidence.get(b).add(at);
            }
            int[][] adjacency = new int[size][];
            for (int segment = 0; segment < size; segment++) {
                List<Integer> incident = incidence.get(segment);
                int[] row = new int[incident.size()];
                for (int slot = 0; slot < row.length; slot++) {
                    row[slot] = incident.get(slot);
                }
                adjacency[segment] = row;
            }
            return new SegmentTree(
                    segments,
                    index,
                    links,
                    adjacency,
                    batteries,
                    Arrays.copyOf(linkA, links.size()),
                    Arrays.copyOf(linkB, links.size()),
                    Arrays.copyOf(capacity, links.size()),
                    generationRemaining,
                    initialSupply,
                    generationCapacity);
        }

        int size() {
            return segments.size();
        }

        int generationCapacity() {
            return generationCapacity;
        }

        int indexOf(PowerSegmentId segment) {
            if (segment == null) {
                return -1;
            }
            Integer at = index.get(segment);
            return at == null ? -1 : at;
        }

        boolean hasSupply(boolean lifeSupport, boolean useStorage) {
            for (int watts : generationRemaining) {
                if (watts > 0) {
                    return true;
                }
            }
            if (!useStorage) {
                return false;
            }
            for (List<Battery> group : batteries) {
                for (Battery battery : group) {
                    if (battery.available(lifeSupport) > 0) {
                        return true;
                    }
                }
            }
            return false;
        }

        /**
         * Takes up to {@code want} watts into one segment from anywhere the rated links can still
         * carry them, consuming the supply taken and the link headroom used.
         *
         * <p>A link's state is its <em>net</em> flow, not a one-way residual: watts pulled one way
         * and watts pulled the other way cancel, because that is what a tick of steady flow across
         * an undirected link actually is. Booking them as separate withdrawals would saturate a
         * cable that is really carrying their difference, and would refuse load a rating covers.
         */
        int pull(int start, int want, boolean generation, boolean lifeSupport) {
            if (start < 0 || want <= 0 || segments.isEmpty()) {
                return 0;
            }
            visitEpoch++;
            visitMark[start] = visitEpoch;
            int top = 0;
            stackSegment[0] = start;
            stackBudget[0] = want;
            stackCursor[0] = 0;
            stackLink[0] = -1;
            stackTaken[0] = take(start, want, generation, lifeSupport);
            while (true) {
                int segment = stackSegment[top];
                int room = stackBudget[top] - stackTaken[top];
                int[] incident = adjacency[segment];
                if (room <= 0 || stackCursor[top] >= incident.length) {
                    int taken = stackTaken[top];
                    if (top == 0) {
                        return taken;
                    }
                    carry(stackLink[top], segment, taken);
                    top--;
                    stackTaken[top] = Math.addExact(stackTaken[top], taken);
                    continue;
                }
                int link = incident[stackCursor[top]++];
                int next = linkA[link] == segment ? linkB[link] : linkA[link];
                if (visitMark[next] == visitEpoch) {
                    continue;
                }
                int budget = Math.min(capacity[link] - flowing(link, next), room);
                if (budget <= 0) {
                    continue;
                }
                visitMark[next] = visitEpoch;
                top++;
                stackSegment[top] = next;
                stackBudget[top] = budget;
                stackCursor[top] = 0;
                stackLink[top] = link;
                stackTaken[top] = take(next, budget, generation, lifeSupport);
            }
        }

        /** Charges every battery from generation that can still reach it. */
        int chargeFromSurplus(int headroom) {
            int charged = 0;
            for (int segment = 0; segment < batteries.size(); segment++) {
                for (Battery battery : batteries.get(segment)) {
                    int room = Math.min(battery.chargeRoom(), headroom - charged);
                    if (room <= 0) {
                        continue;
                    }
                    int given = pull(segment, room, true, false);
                    battery.energy = Math.addExact(battery.energy, given);
                    charged = Math.addExact(charged, given);
                }
            }
            return charged;
        }

        /**
         * Watts each link must carry for the side that needs to import to serve all of its demand.
         *
         * <p>Determined by the tree, not by the order demands were served in, so a link whose
         * requirement exceeds its rating is overloaded no matter which consumer happened to ask
         * first. <b>Both</b> sides are measured: which end of a link holds the generation is a
         * property of the ship, not of the walk, and rooting the walk at one segment and reading
         * only the far side's deficit would report zero for every cable whose supply happens to
         * sit on the rooted side — which segment that is comes down to node-id order.
         */
        int[] requiredImports(long[] segmentDemand) {
            int[] required = new int[links.size()];
            if (segments.isEmpty() || links.isEmpty()) {
                return required;
            }
            int[] order = new int[segments.size()];
            int[] parentLink = new int[segments.size()];
            Arrays.fill(parentLink, -1);
            int[] stack = new int[segments.size()];
            visitEpoch++;
            visitMark[0] = visitEpoch;
            stack[0] = 0;
            int top = 0;
            int count = 0;
            while (top >= 0) {
                int segment = stack[top--];
                order[count++] = segment;
                for (int link : adjacency[segment]) {
                    int next = linkA[link] == segment ? linkB[link] : linkA[link];
                    if (visitMark[next] == visitEpoch) {
                        continue;
                    }
                    visitMark[next] = visitEpoch;
                    parentLink[next] = link;
                    stack[++top] = next;
                }
            }
            long[] demandBelow = new long[segments.size()];
            long[] supplyBelow = new long[segments.size()];
            long totalDemand = 0L;
            long totalSupply = 0L;
            for (int segment = 0; segment < segments.size(); segment++) {
                demandBelow[segment] = segmentDemand[segment];
                supplyBelow[segment] = initialSupply[segment];
                totalDemand += demandBelow[segment];
                totalSupply += supplyBelow[segment];
            }
            for (int at = count - 1; at >= 1; at--) {
                int segment = order[at];
                int link = parentLink[segment];
                if (link < 0) {
                    continue;
                }
                int parent = linkA[link] == segment ? linkB[link] : linkA[link];
                long below = demandBelow[segment] - supplyBelow[segment];
                long above = (totalDemand - demandBelow[segment])
                        - (totalSupply - supplyBelow[segment]);
                long deficit = Math.max(below, above);
                required[link] = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, deficit));
                demandBelow[parent] += demandBelow[segment];
                supplyBelow[parent] += supplyBelow[segment];
            }
            return required;
        }

        /** Publishes what each rated link was asked for and what it carried. */
        void reportLinks(
                PowerPublishedView view, int[] required, Map<PowerEdgeId, PowerLinkLoad> out) {
            for (int at = 0; at < links.size(); at++) {
                PowerCutLink link = links.get(at);
                PowerNodeContribution a = view.contributions().get(link.a());
                PowerNodeContribution b = view.contributions().get(link.b());
                if (a == null || b == null) {
                    continue;
                }
                out.put(
                        link.link(),
                        new PowerLinkLoad(
                                link.link(),
                                a.cell(),
                                b.cell(),
                                capacity[at],
                                Math.abs(net[at]),
                                required[at]));
            }
        }

        Map<PowerNodeId, Integer> storedEnergy() {
            Map<PowerNodeId, Integer> next = new LinkedHashMap<>();
            for (List<Battery> group : batteries) {
                for (Battery battery : group) {
                    next.put(battery.node, battery.energy);
                }
            }
            return next;
        }

        /**
         * Watts already moving across one link in the direction that would feed {@code from}'s
         * neighbour — negative when the link is currently carrying the other way, which is
         * exactly the headroom a reversing pull gets to reclaim.
         */
        private int flowing(int link, int from) {
            return from == linkA[link] ? net[link] : -net[link];
        }

        /** Books watts leaving {@code from} across one link toward its other endpoint. */
        private void carry(int link, int from, int watts) {
            if (from == linkA[link]) {
                net[link] += watts;
            } else {
                net[link] -= watts;
            }
        }

        private int take(int segment, int want, boolean generation, boolean lifeSupport) {
            if (want <= 0) {
                return 0;
            }
            if (generation) {
                int taken = Math.min(want, generationRemaining[segment]);
                generationRemaining[segment] -= taken;
                return taken;
            }
            return discharge(batteries.get(segment), want, lifeSupport);
        }

        private static int addSupply(int existing, int watts) {
            return (int) Math.min(Integer.MAX_VALUE, (long) existing + watts);
        }
    }

    /** One storage node's live energy while a segmented network is being solved. */
    private static final class Battery {
        private final PowerNodeId node;
        private final int capacity;
        private final int reserve;
        private final int chargeLimit;
        private int energy;
        private int dischargeLeft;

        private Battery(PowerNodeId node, int energy, int capacity) {
            this.node = node;
            this.energy = energy;
            this.capacity = capacity;
            this.reserve = PowerBlockRatings.lifeSupportReserve(capacity);
            this.chargeLimit = PowerBlockRatings.storageChargeWatts(capacity);
            this.dischargeLeft = PowerBlockRatings.storageDischargeWatts(capacity);
        }

        int available(boolean lifeSupport) {
            return Math.min(dischargeLeft, Math.max(0, energy - (lifeSupport ? 0 : reserve)));
        }

        int chargeRoom() {
            return Math.min(chargeLimit, capacity - energy);
        }
    }

    private record NetworkSolve(PowerNetworkFlow flow, Map<PowerNodeId, Integer> stored) {
    }
}
