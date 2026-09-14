package dev.voidcraft.model.power;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Authoritative P5 allocation for one ship in one tick.
 *
 * <p>Per-network flows satisfy ADR-0012 D6. Isolated demand is ship-level provenance for
 * consumers that sit in no conducting network — it is not added into a network's generation
 * account, so the conservation identity is the sum of per-network flows. Storage levels are
 * the post-tick stored watt-ticks, frozen when degraded.
 *
 * @param ship the ship
 * @param topologyVersion the published view this solve read
 * @param degrade why the solver refused, or {@link PowerDegradeReason#NONE}
 * @param flows per-network allocated watts, insertion-stable
 * @param consumers graph-node consumer shares, keyed by node id
 * @param attached attached-load shares, keyed by component
 * @param storedEnergy post-tick stored watt-ticks, keyed by storage node
 * @param isolatedDemand ship-level unserved isolated watts
 * @param linkLoads what each rated cut link was asked to carry and what it carried, by edge
 */
public record PowerAllocationView(
        ShipKey ship,
        long topologyVersion,
        PowerDegradeReason degrade,
        Map<PowerNetworkId, PowerNetworkFlow> flows,
        Map<PowerNodeId, PowerConsumerShare> consumers,
        Map<ComponentKey, PowerConsumerShare> attached,
        Map<PowerNodeId, Integer> storedEnergy,
        int isolatedDemand,
        Map<PowerEdgeId, PowerLinkLoad> linkLoads) {

    public PowerAllocationView {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(degrade, "degrade");
        Objects.requireNonNull(flows, "flows");
        Objects.requireNonNull(consumers, "consumers");
        Objects.requireNonNull(attached, "attached");
        Objects.requireNonNull(storedEnergy, "storedEnergy");
        Objects.requireNonNull(linkLoads, "linkLoads");
        if (topologyVersion < 0L) {
            throw new IllegalArgumentException(
                    "topology version must not be negative, got " + topologyVersion);
        }
        if (isolatedDemand < 0) {
            throw new IllegalArgumentException(
                    "isolated demand must not be negative, got " + isolatedDemand);
        }
        flows = Map.copyOf(flows);
        consumers = Map.copyOf(consumers);
        attached = Map.copyOf(attached);
        Map<PowerNodeId, Integer> copiedStored = new LinkedHashMap<>();
        for (Map.Entry<PowerNodeId, Integer> entry : storedEnergy.entrySet()) {
            if (entry.getValue() == null || entry.getValue() < 0) {
                throw new IllegalArgumentException("stored energy must not be negative");
            }
            copiedStored.put(entry.getKey(), entry.getValue());
        }
        storedEnergy = Map.copyOf(copiedStored);
        linkLoads = Map.copyOf(linkLoads);
        for (PowerNetworkFlow flow : flows.values()) {
            if (!flow.conserves()) {
                throw new IllegalArgumentException(
                        "network " + flow.network() + " violates conservation");
            }
        }
    }

    /**
     * An allocation over a ship with no rated cut link.
     *
     * @param ship the ship
     * @param topologyVersion the published view this solve read
     * @param degrade why the solver refused, or {@link PowerDegradeReason#NONE}
     * @param flows per-network allocated watts
     * @param consumers graph-node consumer shares
     * @param attached attached-load shares
     * @param storedEnergy post-tick stored watt-ticks
     * @param isolatedDemand ship-level unserved isolated watts
     */
    public PowerAllocationView(
            ShipKey ship,
            long topologyVersion,
            PowerDegradeReason degrade,
            Map<PowerNetworkId, PowerNetworkFlow> flows,
            Map<PowerNodeId, PowerConsumerShare> consumers,
            Map<ComponentKey, PowerConsumerShare> attached,
            Map<PowerNodeId, Integer> storedEnergy,
            int isolatedDemand) {
        this(
                ship,
                topologyVersion,
                degrade,
                flows,
                consumers,
                attached,
                storedEnergy,
                isolatedDemand,
                Map.of());
    }

    /**
     * The rated cut links that were asked for more than their rating this tick.
     *
     * <p>Sorted by edge id rather than served in map order: {@code linkLoads} is a
     * {@link Map#copyOf} whose iteration order is unspecified and salted per run, and a caller
     * that reads the first element must not get a different cable on a different boot.
     *
     * @return the overloaded loads, ordered by edge id; empty when every link kept up
     */
    public List<PowerLinkLoad> overloadedLinks() {
        List<PowerLinkLoad> overloaded = new ArrayList<>();
        for (PowerLinkLoad load : linkLoads.values()) {
            if (load.overloaded()) {
                overloaded.add(load);
            }
        }
        overloaded.sort(Comparator.comparingLong(load -> load.link().value()));
        return List.copyOf(overloaded);
    }

    /**
     * Whether every published network satisfies ADR-0012 D6.
     *
     * <p>{@link #isolatedDemand()} is provenance for loads that sit in no conducting network; it
     * is not generated energy, so it is not added to the right-hand side.
     *
     * @return true when every network conserves
     */
    public boolean conserves() {
        for (PowerNetworkFlow flow : flows.values()) {
            if (!flow.conserves()) {
                return false;
            }
        }
        return true;
    }

    /**
     * The flow of one published network.
     *
     * @param network the network
     * @return empty when that network was not in the published view
     */
    public Optional<PowerNetworkFlow> flow(PowerNetworkId network) {
        return Optional.ofNullable(flows.get(Objects.requireNonNull(network, "network")));
    }

    /**
     * The post-tick stored energy of one storage node.
     *
     * @param node the storage node
     * @return empty when the node is not storage in this view
     */
    public Optional<Integer> stored(PowerNodeId node) {
        return Optional.ofNullable(storedEnergy.get(Objects.requireNonNull(node, "node")));
    }

    /**
     * The power fraction an attached actuator should apply this tick.
     *
     * @param key the actuator
     * @return empty when the component was not an attached load
     */
    public Optional<Double> attachedFraction(ComponentKey key) {
        PowerConsumerShare share = attached.get(Objects.requireNonNull(key, "key"));
        return share == null ? Optional.empty() : Optional.of(share.fraction());
    }

    /** Whether the solver ran rather than degrading. */
    public boolean solvable() {
        return degrade == PowerDegradeReason.NONE;
    }
}
