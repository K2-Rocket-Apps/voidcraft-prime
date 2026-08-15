package dev.voidcraft.model.power;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Bounded deterministic P5 allocator: declared watts in, conserved flows out.
 *
 * <p>This is not a Kirchhoff solver. ADR-0012 D6 makes allocation a declared-capacity contract
 * over the published networks: each conducting component is one pool of generation, storage, and
 * demand. Priorities order consumers inside a pool; storage charges from surplus and discharges
 * into deficit; attached loads join a pool by face adjacency. Cost is {@code O(nodes + attached)}
 * with no search and no per-tick graph walk.
 *
 * <p>A dirty or ownership-invalid view degrades: generation is zero, storage is frozen, and every
 * load is isolated. The same inputs produce the same outputs; visit order is network id, then
 * priority, then component/node id.
 */
public final class PowerAllocator {

    private static final int[][] FACES = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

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
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(storedEnergy, "storedEnergy");
        Objects.requireNonNull(priorities, "priorities");
        Objects.requireNonNull(extraDemand, "extraDemand");
        Objects.requireNonNull(attached, "attached");
        Objects.requireNonNull(generationCeiling, "generationCeiling");
        Map<PowerNodeId, Integer> stored = freezeStorage(view, storedEnergy);
        if (!PowerAllocationContract.solvable(view)) {
            return degrade(view, stored, priorities, extraDemand, attached);
        }
        return solve(view, stored, priorities, extraDemand, attached, generationCeiling);
    }

    private static PowerAllocationView degrade(
            PowerPublishedView view,
            Map<PowerNodeId, Integer> stored,
            Map<PowerNodeId, PowerPriority> priorities,
            Map<PowerNodeId, Integer> extraDemand,
            List<PowerAttachedLoad> attached) {
        PowerDegradeReason reason = !view.ownershipValid()
                ? PowerDegradeReason.OWNERSHIP_INVALID
                : PowerDegradeReason.DIRTY;
        Map<PowerNetworkId, PowerNetworkFlow> flows = new LinkedHashMap<>();
        List<PowerNetworkId> networks = new ArrayList<>(view.members().keySet());
        networks.sort(Comparator.comparingLong(PowerNetworkId::value));
        for (PowerNetworkId network : networks) {
            flows.put(network, new PowerNetworkFlow(network, 0, 0, 0, 0, 0, 0));
        }
        Map<PowerNodeId, PowerConsumerShare> consumers = new LinkedHashMap<>();
        int isolated = 0;
        for (Map.Entry<PowerNodeId, PowerNodeContribution> entry : view.contributions().entrySet()) {
            if (entry.getValue().role() != PowerNodeRole.CONSUMER) {
                continue;
            }
            int demand = demandOf(entry.getKey(), entry.getValue(), extraDemand);
            consumers.put(
                    entry.getKey(),
                    new PowerConsumerShare(
                            demand,
                            0,
                            priorities.getOrDefault(entry.getKey(), PowerPriority.NORMAL),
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
            Map<PowerNodeId, Integer> stored,
            Map<PowerNodeId, PowerPriority> priorities,
            Map<PowerNodeId, Integer> extraDemand,
            List<PowerAttachedLoad> attached,
            Map<PowerNodeId, Integer> generationCeiling) {
        Map<BlockCell, PowerNetworkId> cellNetwork = cellIndex(view);
        Map<PowerNetworkId, List<Demand>> demands = new LinkedHashMap<>();
        List<PowerNetworkId> networks = new ArrayList<>(view.members().keySet());
        networks.sort(Comparator.comparingLong(PowerNetworkId::value));
        for (PowerNetworkId network : networks) {
            demands.put(network, new ArrayList<>());
        }
        Map<PowerNodeId, PowerConsumerShare> consumers = new LinkedHashMap<>();
        Map<ComponentKey, PowerConsumerShare> attachedShares = new LinkedHashMap<>();
        int isolated = 0;

        for (Map.Entry<PowerNodeId, PowerNodeContribution> entry : view.contributions().entrySet()) {
            if (entry.getValue().role() != PowerNodeRole.CONSUMER) {
                continue;
            }
            int demand = demandOf(entry.getKey(), entry.getValue(), extraDemand);
            PowerPriority priority = priorities.getOrDefault(entry.getKey(), PowerPriority.NORMAL);
            PowerNetworkId network = view.networkOf().get(entry.getKey());
            if (network == null) {
                consumers.put(
                        entry.getKey(),
                        new PowerConsumerShare(demand, 0, priority, PowerShedReason.ISOLATED));
                isolated = Math.addExact(isolated, demand);
            } else {
                demands.get(network).add(Demand.graph(entry.getKey(), demand, priority));
            }
        }
        for (PowerAttachedLoad load : attached) {
            PowerNetworkId network = attach(load.cell(), cellNetwork);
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
                demands.get(network).add(Demand.attached(load));
            }
        }

        Map<PowerNetworkId, PowerNetworkFlow> flows = new LinkedHashMap<>();
        Map<PowerNodeId, Integer> nextStored = new LinkedHashMap<>(stored);
        for (PowerNetworkId network : networks) {
            NetworkSolve solved = solveNetwork(
                    view, network, stored, demands.get(network), generationCeiling);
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
                isolated);
    }

    private static NetworkSolve solveNetwork(
            PowerPublishedView view,
            PowerNetworkId network,
            Map<PowerNodeId, Integer> stored,
            List<Demand> demands,
            Map<PowerNodeId, Integer> generationCeiling) {
        List<PowerNodeId> members = new ArrayList<>(view.members().getOrDefault(network, List.of()));
        members.sort(Comparator.comparingLong(PowerNodeId::value));
        int generationCap = 0;
        List<PowerNodeId> batteries = new ArrayList<>();
        int available = 0;
        int room = 0;
        for (PowerNodeId id : members) {
            PowerNodeContribution contribution = view.contributions().get(id);
            if (contribution == null) {
                continue;
            }
            switch (contribution.role()) {
                case GENERATOR -> generationCap = Math.addExact(
                        generationCap,
                        effectiveGeneration(id, contribution, generationCeiling));
                case STORAGE -> {
                    batteries.add(id);
                    int energy = stored.getOrDefault(id, 0);
                    available = Math.addExact(available, energy);
                    room = Math.addExact(
                            room, contribution.declaredCapacity() - energy);
                }
                default -> {
                }
            }
        }
        demands.sort(Comparator
                .comparingInt((Demand demand) -> demand.priority.ordinal())
                .thenComparingLong(demand -> demand.sortId));
        int remaining = Math.addExact(generationCap, available);
        int consumption = 0;
        for (Demand demand : demands) {
            int served = Math.min(demand.watts, remaining);
            demand.served = served;
            demand.reason = served < demand.watts ? PowerShedReason.PRIORITY : PowerShedReason.NONE;
            remaining -= served;
            consumption = Math.addExact(consumption, served);
        }
        int discharge;
        int charge;
        int unused;
        if (consumption <= generationCap) {
            discharge = 0;
            int surplus = generationCap - consumption;
            charge = Math.min(surplus, room);
            unused = surplus - charge;
        } else {
            discharge = consumption - generationCap;
            charge = 0;
            unused = 0;
        }
        Map<PowerNodeId, Integer> nextStored = applyStorage(batteries, view, stored, charge, discharge);
        return new NetworkSolve(
                new PowerNetworkFlow(
                        network, generationCap, discharge, consumption, charge, unused, 0),
                nextStored);
    }

    private static Map<PowerNodeId, Integer> applyStorage(
            List<PowerNodeId> batteries,
            PowerPublishedView view,
            Map<PowerNodeId, Integer> stored,
            int charge,
            int discharge) {
        Map<PowerNodeId, Integer> next = new LinkedHashMap<>();
        int remainingCharge = charge;
        int remainingDischarge = discharge;
        for (PowerNodeId id : batteries) {
            int energy = stored.getOrDefault(id, 0);
            int capacity = view.contributions().get(id).declaredCapacity();
            if (remainingDischarge > 0) {
                int take = Math.min(energy, remainingDischarge);
                energy -= take;
                remainingDischarge -= take;
            } else if (remainingCharge > 0) {
                int give = Math.min(capacity - energy, remainingCharge);
                energy += give;
                remainingCharge -= give;
            }
            next.put(id, energy);
        }
        return next;
    }

    private static Map<PowerNodeId, Integer> freezeStorage(
            PowerPublishedView view, Map<PowerNodeId, Integer> storedEnergy) {
        Map<PowerNodeId, Integer> stored = new LinkedHashMap<>();
        for (Map.Entry<PowerNodeId, PowerNodeContribution> entry : view.contributions().entrySet()) {
            if (entry.getValue().role() != PowerNodeRole.STORAGE) {
                continue;
            }
            int capacity = entry.getValue().declaredCapacity();
            int energy = storedEnergy.getOrDefault(entry.getKey(), 0);
            if (energy < 0) {
                energy = 0;
            }
            if (energy > capacity) {
                energy = capacity;
            }
            stored.put(entry.getKey(), energy);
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
        private int served;
        private PowerShedReason reason = PowerShedReason.NONE;

        private Demand(
                PowerNodeId node, ComponentKey key, int watts, PowerPriority priority, long sortId) {
            this.node = node;
            this.key = key;
            this.watts = watts;
            this.priority = priority;
            this.sortId = sortId;
        }

        static Demand graph(PowerNodeId node, int watts, PowerPriority priority) {
            return new Demand(node, null, watts, priority, node.value());
        }

        static Demand attached(PowerAttachedLoad load) {
            return new Demand(
                    null, load.key(), load.demandWatts(), load.priority(), load.key().value());
        }
    }

    private record NetworkSolve(PowerNetworkFlow flow, Map<PowerNodeId, Integer> stored) {
    }
}
