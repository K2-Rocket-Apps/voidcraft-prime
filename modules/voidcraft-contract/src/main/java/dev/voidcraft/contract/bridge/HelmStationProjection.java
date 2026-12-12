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
 * <p>Issue #283 adds {@code navTarget}: this seat's own navigation target, which is the seat's own
 * knowledge and so rides here, on the per-observer channel, rather than on the Helm console's
 * per-hull menu slots.
 *
 * <p>Issue #276 (tractor T4) adds {@code tow}: whether the hull is towing another or held by one,
 * {@link TowState}'s one byte, gated with the rest of this projection to a {@code FLIGHT} seat.
 *
 * @param present whether this observer is entitled
 * @param kinematics the ship's motion, when a sample exists
 * @param authority control authority and saturation
 * @param degradedActuators propulsion actuators below full health or currently unpowered, bounded
 * @param navTarget this seat's navigation target, empty when it has selected none
 * @param tow whether the hull is towing or held, {@link TowState#NONE} when neither
 */
public record HelmStationProjection(
        boolean present,
        Optional<KinematicsProjection> kinematics,
        ControlAuthorityProjection authority,
        List<ComponentKey> degradedActuators,
        Optional<NavTargetProjection> navTarget,
        TowState tow,
        Optional<HelmImpactProjection> lastImpact,
        Optional<HelmWarningProjection> warning) {

    /** The most degraded actuators one projection names. */
    public static final int MAX_DEGRADED = 64;

    public HelmStationProjection {
        Objects.requireNonNull(kinematics, "kinematics");
        Objects.requireNonNull(authority, "authority");
        Objects.requireNonNull(degradedActuators, "degradedActuators");
        Objects.requireNonNull(navTarget, "navTarget");
        Objects.requireNonNull(tow, "tow");
        Objects.requireNonNull(lastImpact, "lastImpact");
        Objects.requireNonNull(warning, "warning");
        degradedActuators = List.copyOf(degradedActuators);
        if (degradedActuators.size() > MAX_DEGRADED) {
            throw new IllegalArgumentException(
                    "degraded actuator list must not exceed " + MAX_DEGRADED);
        }
        if (!present
                && (kinematics.isPresent() || !authority.equals(ControlAuthorityProjection.omitted())
                        || !degradedActuators.isEmpty() || navTarget.isPresent() || tow != TowState.NONE
                        || lastImpact.isPresent() || warning.isPresent())) {
            throw new IllegalArgumentException("an omitted projection cannot carry any field");
        }
    }

    /**
     * A projection neither towing nor held.
     *
     * @param present whether this observer is entitled
     * @param kinematics the ship's motion, when a sample exists
     * @param authority control authority and saturation
     * @param degradedActuators propulsion actuators below full health or currently unpowered
     * @param navTarget this seat's navigation target, empty when it has selected none
     */
    public HelmStationProjection(
            boolean present,
            Optional<KinematicsProjection> kinematics,
            ControlAuthorityProjection authority,
            List<ComponentKey> degradedActuators,
            Optional<NavTargetProjection> navTarget) {
        this(present, kinematics, authority, degradedActuators, navTarget, TowState.NONE);
    }

    /**
     * A projection with no navigation target selected.
     *
     * @param present whether this observer is entitled
     * @param kinematics the ship's motion, when a sample exists
     * @param authority control authority and saturation
     * @param degradedActuators propulsion actuators below full health or currently unpowered
     */
    public HelmStationProjection(
            boolean present,
            Optional<KinematicsProjection> kinematics,
            ControlAuthorityProjection authority,
            List<ComponentKey> degradedActuators) {
        this(present, kinematics, authority, degradedActuators, Optional.empty(), TowState.NONE);
    }

    /**
     * The same projection with another navigation target and tow state, as the readout composes it.
     *
     * @param target this seat's navigation target
     * @param state whether the hull is towing or held
     * @return the projection
     */
    public HelmStationProjection with(Optional<NavTargetProjection> target, TowState state) {
        return new HelmStationProjection(present, kinematics, authority, degradedActuators, target, state,
                lastImpact, warning);
    }

    /**
     * Issue #685 (E3): the same projection with her hull's last collision.
     *
     * @param impact what her own hull last took
     * @return the projection carrying it
     */
    public HelmStationProjection withImpact(HelmImpactProjection impact) {
        return new HelmStationProjection(present, kinematics, authority, degradedActuators, navTarget, tow,
                Optional.of(impact), warning);
    }

    /**
     * Issue #685 (E3): the same projection with her collision warning.
     *
     * @param next the warning the server computed for her
     * @return the projection carrying it
     */
    public HelmStationProjection withWarning(HelmWarningProjection next) {
        return new HelmStationProjection(present, kinematics, authority, degradedActuators, navTarget, tow,
                lastImpact, Optional.of(next));
    }

    /** The projection before Issue #685: no collision reported. */
    public HelmStationProjection(
            boolean present,
            Optional<KinematicsProjection> kinematics,
            ControlAuthorityProjection authority,
            List<ComponentKey> degradedActuators,
            Optional<NavTargetProjection> navTarget,
            TowState tow) {
        this(present, kinematics, authority, degradedActuators, navTarget, tow, Optional.empty(), Optional.empty());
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
