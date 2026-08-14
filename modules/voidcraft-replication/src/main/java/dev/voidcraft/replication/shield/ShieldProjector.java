package dev.voidcraft.replication.shield;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.shield.ShieldHitProjection;
import dev.voidcraft.contract.shield.ShieldRegionProjection;
import dev.voidcraft.contract.shield.ShieldShipProjection;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldHitResult;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Builds per-observer shield projections from authoritative banks and committed hits.
 *
 * <p>Unauthorized observers receive {@link ShieldShipProjection#omitted()}: no region rows, no
 * hit, no frequency. Owners and allies receive charge/enabled/collapsed and the server-classified
 * last hit. A client-claimed region never appears here because it never reaches the system.
 */
public final class ShieldProjector {

    /**
     * Projects one ship's shield state for an observer.
     *
     * @param system the authoritative banks
     * @param ship the ship
     * @param relation the observer's relationship
     * @return the projection
     */
    public ShieldShipProjection project(ShieldSystem system, ShipKey ship, ObserverRelation relation) {
        Objects.requireNonNull(system, "system");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(relation, "relation");
        if (relation != ObserverRelation.OWNER && relation != ObserverRelation.ALLIED) {
            return ShieldShipProjection.omitted();
        }
        var snapshot = system.snapshot(ship);
        if (!snapshot.isAvailable()) {
            return ShieldShipProjection.omitted();
        }
        ShieldBankSnapshot bank = snapshot.orElseThrow();
        List<ShieldRegionProjection> regions = new ArrayList<>(ShieldRegion.values().length);
        for (ShieldRegion region : ShieldRegion.values()) {
            var state = bank.region(region);
            regions.add(new ShieldRegionProjection(
                    region,
                    state.capacity(),
                    state.charge(),
                    state.enabled(),
                    state.collapsed(),
                    state.emitters().size()));
        }
        Optional<ShieldHitProjection> hit = system.lastHit(ship).map(ShieldProjector::hitProjection);
        return new ShieldShipProjection(regions, hit);
    }

    private static ShieldHitProjection hitProjection(ShieldHitResult hit) {
        return new ShieldHitProjection(
                hit.region(), hit.occupancy(), hit.frameVersion(), hit.sequence());
    }
}
