package dev.voidcraft.replication.shield;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.shield.ShieldHitProjection;
import dev.voidcraft.contract.shield.ShieldImpactProjection;
import dev.voidcraft.contract.shield.ShieldRegionProjection;
import dev.voidcraft.contract.shield.ShieldShipProjection;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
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
 * Builds per-observer shield projections from authoritative banks, committed hits, and committed
 * Issue #22 impacts.
 *
 * <p>Unauthorized observers receive {@link ShieldShipProjection#omitted()}: no region rows, no
 * hit, no impact, no frequency. Owners and allies receive charge/enabled/collapsed, the
 * server-classified last hit, and — when a {@link ShieldPowerSystem} is supplied — the last
 * committed impact's region/severity, never the attacker's frequency or exact energy. A
 * client-claimed region never appears here because it never reaches the system.
 */
public final class ShieldProjector {

    /**
     * Projects one ship's shield state for an observer, without impact detail.
     *
     * @param system the authoritative banks
     * @param ship the ship
     * @param relation the observer's relationship
     * @return the projection
     */
    public ShieldShipProjection project(ShieldSystem system, ShipKey ship, ObserverRelation relation) {
        return project(system, Optional.empty(), ship, relation);
    }

    /**
     * Projects one ship's shield state for an observer, including the last committed Issue #22
     * impact.
     *
     * @param system the authoritative banks
     * @param power the authoritative shield power/impact system
     * @param ship the ship
     * @param relation the observer's relationship
     * @return the projection
     */
    public ShieldShipProjection project(
            ShieldSystem system, ShieldPowerSystem power, ShipKey ship, ObserverRelation relation) {
        return project(system, Optional.of(Objects.requireNonNull(power, "power")), ship, relation);
    }

    private ShieldShipProjection project(
            ShieldSystem system,
            Optional<ShieldPowerSystem> power,
            ShipKey ship,
            ObserverRelation relation) {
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
        Optional<ShieldImpactProjection> impact = power
                .flatMap(active -> active.lastImpact(ship))
                .map(ShieldProjector::impactProjection);
        return new ShieldShipProjection(regions, hit, impact);
    }

    private static ShieldHitProjection hitProjection(ShieldHitResult hit) {
        return new ShieldHitProjection(
                hit.region(), hit.occupancy(), hit.frameVersion(), hit.sequence());
    }

    private static ShieldImpactProjection impactProjection(ShieldImpactEvent event) {
        return new ShieldImpactProjection(
                event.region(),
                event.anchor().point(),
                event.anchor().rippleRadiusCapMetres(),
                event.severity(),
                event.collapsed(),
                event.sequence());
    }
}
