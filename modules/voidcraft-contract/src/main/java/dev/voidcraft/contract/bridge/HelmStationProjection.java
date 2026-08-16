package dev.voidcraft.contract.bridge;

import dev.voidcraft.contract.helm.ControlAuthorityProjection;
import dev.voidcraft.contract.helm.KinematicsProjection;
import dev.voidcraft.model.component.ComponentKey;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Helm's own station display: motion plus which actuators are degraded, gated by role.
 *
 * <p>{@code kinematics} and {@code authority} are already ship-relation-safe (any owner/ally
 * receives them through {@link dev.voidcraft.replication.helm.HelmProjector}); what this
 * projection adds is {@code degradedActuators} — component identities, which are internal — so
 * that field alone is gated to an observer seated at a station whose permission table grants
 * {@code FLIGHT}. A non-Helm crew member or ally sees {@link #omitted()}.
 *
 * @param present whether this observer is entitled
 * @param kinematics the ship's motion, when a sample exists
 * @param authority control authority and saturation
 * @param degradedActuators propulsion actuators below full health or currently unpowered, bounded
 */
public record HelmStationProjection(
        boolean present,
        Optional<KinematicsProjection> kinematics,
        ControlAuthorityProjection authority,
        List<ComponentKey> degradedActuators) {

    /** The most degraded actuators one projection names. */
    public static final int MAX_DEGRADED = 64;

    public HelmStationProjection {
        Objects.requireNonNull(kinematics, "kinematics");
        Objects.requireNonNull(authority, "authority");
        Objects.requireNonNull(degradedActuators, "degradedActuators");
        degradedActuators = List.copyOf(degradedActuators);
        if (degradedActuators.size() > MAX_DEGRADED) {
            throw new IllegalArgumentException(
                    "degraded actuator list must not exceed " + MAX_DEGRADED);
        }
        if (!present
                && (kinematics.isPresent() || !authority.equals(ControlAuthorityProjection.omitted())
                        || !degradedActuators.isEmpty())) {
            throw new IllegalArgumentException("an omitted projection cannot carry any field");
        }
    }

    /**
     * An omitted projection: an unentitled observer receives this, not redacted rows.
     *
     * @return no kinematics, omitted authority, no actuators
     */
    public static HelmStationProjection omitted() {
        return new HelmStationProjection(
                false, Optional.empty(), ControlAuthorityProjection.omitted(), List.of());
    }
}
