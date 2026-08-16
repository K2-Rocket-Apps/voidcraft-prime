package dev.voidcraft.replication.bridge;

import dev.voidcraft.contract.bridge.EngineeringStationProjection;
import dev.voidcraft.contract.bridge.PowerNetworkDetailProjection;
import dev.voidcraft.contract.bridge.ReactorNodeProjection;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.model.power.NetworkLoadStatus;
import dev.voidcraft.model.power.ReactorProfile;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Builds Engineering's own station projection: per-reactor and per-network detail, scoped to an
 * observer seated in a role {@code POWER}-permitted.
 *
 * <p>Reads the same committed {@link ReactorThermalView} {@code ReactorInspector} and
 * {@code ReactorProjector} already read; never steps the system. {@code powerPermitted} is
 * supplied by the caller for the same reason {@link HelmStationProjector#project} takes
 * {@code flightPermitted}.
 */
public final class EngineeringStationProjector {

    /**
     * Projects one ship's Engineering station detail for one observer.
     *
     * @param system the authoritative reactor/thermal system
     * @param ship the ship
     * @param powerPermitted whether this observer's seated role is granted the POWER domain
     * @return the projection, omitted when not entitled
     */
    public EngineeringStationProjection project(
            ReactorThermalSystem system, ShipKey ship, boolean powerPermitted) {
        Objects.requireNonNull(system, "system");
        Objects.requireNonNull(ship, "ship");
        if (!powerPermitted) {
            return EngineeringStationProjection.omitted();
        }
        var last = system.last(ship);
        if (last.isEmpty()) {
            return EngineeringStationProjection.omitted();
        }
        ReactorThermalView view = last.get();
        List<ReactorNodeProjection> reactors = new ArrayList<>();
        for (ReactorStatus status : view.reactors().values()) {
            if (reactors.size() >= EngineeringStationProjection.MAX_ROWS) {
                break;
            }
            ReactorProfile profile = system.tuning().profileFor(status.declaredCapacityWatts());
            int heatPermille = profile.damageHeat() > 0
                    ? (int) Math.min(2_000L, (long) status.state().heat() * 1_000 / profile.damageHeat())
                    : 0;
            int coolantPermille = profile.coolantMax() > 0
                    ? (int) Math.min(1_000L, (long) status.state().coolant() * 1_000 / profile.coolantMax())
                    : 0;
            reactors.add(new ReactorNodeProjection(
                    status.node(),
                    status.state().mode(),
                    status.state().ceilingWatts(),
                    status.state().targetWatts(),
                    status.utilizedWatts(),
                    status.requestedWatts(),
                    heatPermille,
                    coolantPermille,
                    status.alarmLevel(),
                    status.alarmCause()));
        }
        List<PowerNetworkDetailProjection> networks = new ArrayList<>();
        for (NetworkLoadStatus network : view.networks().values()) {
            if (networks.size() >= EngineeringStationProjection.MAX_ROWS) {
                break;
            }
            networks.add(new PowerNetworkDetailProjection(
                    network.network(),
                    network.loadWatts(),
                    network.ratingWatts(),
                    network.evaluated(),
                    network.overloaded(),
                    network.maxBreakerStress()));
        }
        return new EngineeringStationProjection(
                true, List.copyOf(reactors), List.copyOf(networks), view.queuedTripCount());
    }
}
