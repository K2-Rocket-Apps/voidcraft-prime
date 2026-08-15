package dev.voidcraft.replication.helm;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.helm.ControlAuthorityProjection;
import dev.voidcraft.contract.helm.KinematicsProjection;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.model.helm.ControlAuthoritySnapshot;
import dev.voidcraft.model.helm.KinematicsSample;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * Builds per-observer Helm projections from authoritative session and kinematics state.
 *
 * <p>Kinematics are spatial: any observer who can see the ship receives the same sample, so two
 * clients interpolate identically. Control authority is role-gated: owners and allies see
 * saturation and residual; unauthorized observers receive {@link ControlAuthorityProjection#omitted()}
 * rather than redacted rows. Client correction cannot mutate the snapshots this class reads.
 */
public final class HelmProjector {

    /**
     * Projects control authority for one observer.
     *
     * @param system the authoritative session
     * @param ship the ship
     * @param relation the observer's relationship
     * @return the projection
     */
    public ControlAuthorityProjection projectAuthority(
            HelmSystem system, ShipKey ship, ObserverRelation relation) {
        Objects.requireNonNull(system, "system");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(relation, "relation");
        if (relation != ObserverRelation.OWNER && relation != ObserverRelation.ALLIED) {
            return ControlAuthorityProjection.omitted();
        }
        Optional<ControlAuthoritySnapshot> snapshot = system.authorityOf(ship);
        if (snapshot.isEmpty()) {
            return ControlAuthorityProjection.omitted();
        }
        ControlAuthoritySnapshot authority = snapshot.get();
        ControlAuthorityProjection projection = new ControlAuthorityProjection(
                true,
                authority.status(),
                authority.outcome(),
                authority.residual(),
                authority.saturated(),
                authority.feasibleCount(),
                authority.excludedCount(),
                authority.assists(),
                authority.tokenId().isPresent());
        system.markAuthorityProjected(ship);
        return projection;
    }

    /**
     * Projects the latest kinematics sample for one observer.
     *
     * @param system the authoritative session
     * @param ship the ship
     * @param relation the observer's relationship; unauthorized observers still receive pose if
     *     they have spatial entitlement, which this issue models as any non-omitted observer
     * @return the sample, empty when none has been accepted
     */
    public Optional<KinematicsProjection> projectKinematics(
            HelmSystem system, ShipKey ship, ObserverRelation relation) {
        Objects.requireNonNull(system, "system");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(relation, "relation");
        Optional<KinematicsSample> sample = system.lastSample(ship);
        if (sample.isEmpty()) {
            return Optional.empty();
        }
        KinematicsSample kinematics = sample.get();
        system.markKinematicsProjected(ship);
        return Optional.of(new KinematicsProjection(
                kinematics.tick(),
                kinematics.sequence(),
                kinematics.position(),
                kinematics.orientation(),
                kinematics.linearVelocityMetresPerSecond(),
                kinematics.angularVelocityRadiansPerSecond()));
    }
}
