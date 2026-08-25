package dev.voidcraft.replication.bridge;

import dev.voidcraft.contract.bridge.BridgeAlertProjection;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.domain.bridge.BridgeAlertSystem;
import dev.voidcraft.model.bridge.BridgeAlertView;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Objects;

/**
 * Builds one observer's bridge alert projection from the causally derived {@link BridgeAlertView}.
 *
 * <p>Ship-wide severity is crew information: any owner/ally receives it, matching
 * {@link dev.voidcraft.replication.station.StationProjector}'s crew-visible gate. Individual
 * alerts are role information: Engineering power alerts require {@code powerPermitted}, while
 * Issue #30 atmosphere alerts require Damage Control permission.
 */
public final class BridgeAlertProjector {

    /**
     * Projects one ship's alert state for one observer.
     *
     * @param system the alert derivation system
     * @param ship the ship
     * @param relation the observer's relationship
     * @param powerPermitted whether this observer's seated role is granted the POWER domain
     * @return the projection, omitted when the observer is not crew-visible
     */
    public BridgeAlertProjection project(
            BridgeAlertSystem system, ShipKey ship, ObserverRelation relation, boolean powerPermitted) {
        return project(system, ship, relation, powerPermitted, false);
    }

    /** The full role filter, with Damage Control permission independent of Engineering power. */
    public BridgeAlertProjection project(
            BridgeAlertSystem system,
            ShipKey ship,
            ObserverRelation relation,
            boolean powerPermitted,
            boolean damageControlPermitted) {
        Objects.requireNonNull(system, "system");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(relation, "relation");
        if (relation != ObserverRelation.OWNER && relation != ObserverRelation.ALLIED) {
            return BridgeAlertProjection.omitted();
        }
        BridgeAlertView view = system.view(ship);
        List<dev.voidcraft.model.bridge.BridgeAlert> permitted = view.alerts().stream()
                .filter(alert -> alert.source() == AlertSource.ATMOSPHERE
                        ? damageControlPermitted
                        : powerPermitted)
                .toList();
        return new BridgeAlertProjection(
                true, view.shipLevel(), permitted);
    }
}
