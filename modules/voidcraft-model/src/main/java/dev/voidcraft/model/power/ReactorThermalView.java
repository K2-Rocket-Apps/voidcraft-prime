package dev.voidcraft.model.power;

import dev.voidcraft.model.ship.ShipKey;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One ship's authoritative reactor/thermal/overload picture for one tick.
 *
 * <p>Produced by the P5 thermal step after allocation, consumed by diagnostics, replication,
 * and tests. Immutable: maps are defensively copied. Queued trips are counted rather than named
 * so the view itself carries no pending-mutation authority — the trip queue lives in the domain
 * system and commits in P8 (ADR-0017 D5/D7).
 *
 * @param ship the ship this view describes
 * @param reactors per-reactor status, keyed and ordered by node id
 * @param networks per-network carrying status, ordered by network id
 * @param queuedTripCount protective trips awaiting the P8 commit
 */
public record ReactorThermalView(
        ShipKey ship,
        Map<PowerNodeId, ReactorStatus> reactors,
        Map<PowerNetworkId, NetworkLoadStatus> networks,
        int queuedTripCount) {

    public ReactorThermalView {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(reactors, "reactors");
        Objects.requireNonNull(networks, "networks");
        if (queuedTripCount < 0) {
            throw new IllegalArgumentException(
                    "queued trip count must not be negative, got " + queuedTripCount);
        }
        reactors = copyOrdered(reactors);
        networks = copyOrdered(networks);
    }

    /** An empty view for a ship with no reactors and no networks. */
    public static ReactorThermalView empty(ShipKey ship) {
        return new ReactorThermalView(ship, Map.of(), Map.of(), 0);
    }

    /**
     * One reactor's status.
     *
     * @param node the generator node
     * @return the status, or empty when the node is not a known reactor
     */
    public Optional<ReactorStatus> reactor(PowerNodeId node) {
        return Optional.ofNullable(reactors.get(Objects.requireNonNull(node, "node")));
    }

    /**
     * One network's carrying status.
     *
     * @param network the published network
     * @return the status, or empty when the network was not published this tick
     */
    public Optional<NetworkLoadStatus> network(PowerNetworkId network) {
        return Optional.ofNullable(networks.get(Objects.requireNonNull(network, "network")));
    }

    /** The worst alarm level any reactor on the ship reports. */
    public ThermalAlarmLevel worstAlarm() {
        ThermalAlarmLevel worst = ThermalAlarmLevel.NOMINAL;
        for (ReactorStatus status : reactors.values()) {
            if (status.alarmLevel().ordinal() > worst.ordinal()) {
                worst = status.alarmLevel();
            }
        }
        return worst;
    }

    private static <K, V> Map<K, V> copyOrdered(Map<K, V> source) {
        return java.util.Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }
}
