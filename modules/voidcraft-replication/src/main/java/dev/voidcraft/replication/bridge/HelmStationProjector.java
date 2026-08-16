package dev.voidcraft.replication.bridge;

import dev.voidcraft.contract.bridge.HelmStationProjection;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.helm.ControlAuthorityProjection;
import dev.voidcraft.contract.helm.KinematicsProjection;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.replication.helm.HelmProjector;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Builds Helm's own station projection: the generic Helm data every owner/ally already receives,
 * plus which propulsion actuators are degraded — a detail scoped to an observer seated in a role
 * {@code FLIGHT}-permitted, per ADR-0018 D-026's role/crew split.
 *
 * <p>{@code flightPermitted} is supplied by the caller, which already knows the requesting
 * session's seated role and the permission table in force; this class stays ignorant of station
 * sessions entirely, matching {@link dev.voidcraft.replication.power.ReactorProjector}'s shape.
 */
public final class HelmStationProjector {

    private final HelmProjector helm = new HelmProjector();

    /**
     * Projects one ship's Helm station detail for one observer.
     *
     * @param system the authoritative Helm session
     * @param components the component registry actuator health is read from
     * @param ship the ship
     * @param relation the observer's relationship
     * @param flightPermitted whether this observer's seated role is granted the FLIGHT domain
     * @return the projection, omitted when not entitled
     */
    public HelmStationProjection project(
            HelmSystem system,
            ComponentRegistry components,
            ShipKey ship,
            ObserverRelation relation,
            boolean flightPermitted) {
        Objects.requireNonNull(system, "system");
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(relation, "relation");
        if (!flightPermitted) {
            return HelmStationProjection.omitted();
        }
        Optional<KinematicsProjection> kinematics = helm.projectKinematics(system, ship, relation);
        ControlAuthorityProjection authority = helm.projectAuthority(system, ship, relation);
        List<ComponentKey> degraded = components.byCapability(ship, ThrusterTypes.PROPULSION_ACTUATOR)
                .stream()
                .filter(HelmStationProjector::degraded)
                .map(ComponentRecord::key)
                .limit(HelmStationProjection.MAX_DEGRADED)
                .toList();
        return new HelmStationProjection(true, kinematics, authority, degraded);
    }

    private static boolean degraded(ComponentRecord record) {
        return record.operatingState() != ComponentOperatingState.OPERATIONAL
                || !record.health().isIntact();
    }
}
