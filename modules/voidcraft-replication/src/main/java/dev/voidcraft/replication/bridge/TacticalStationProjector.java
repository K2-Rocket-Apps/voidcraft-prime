package dev.voidcraft.replication.bridge;

import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Builds Tactical's own station projection: every shield region's commanded and live state,
 * scoped to an observer seated in a role {@code SHIELDS}-permitted.
 *
 * <p>Reads the same committed {@link ShieldBankSnapshot} {@code ShieldSystem} already publishes;
 * never steps the system. {@code shieldsPermitted} is supplied by the caller, matching {@link
 * EngineeringStationProjector#project}'s shape.
 */
public final class TacticalStationProjector {

    /**
     * Projects one ship's Tactical station detail for one observer.
     *
     * @param shields the authoritative shield system
     * @param ship the ship
     * @param shieldsPermitted whether this observer's seated role is granted the SHIELDS domain
     * @return the projection, omitted when not entitled or the ship has no shield banks
     */
    public TacticalStationProjection project(ShieldSystem shields, ShipKey ship, boolean shieldsPermitted) {
        Objects.requireNonNull(shields, "shields");
        Objects.requireNonNull(ship, "ship");
        if (!shieldsPermitted) {
            return TacticalStationProjection.omitted();
        }
        var snapshot = shields.snapshot(ship).value();
        if (snapshot.isEmpty()) {
            return TacticalStationProjection.omitted();
        }
        ShieldBankSnapshot banks = snapshot.get();
        List<TacticalStationProjection.ShieldRegionRow> rows = new ArrayList<>();
        for (ShieldRegionState region : banks.regionList()) {
            int chargePermille = region.capacity() > 0
                    ? (int) Math.round(region.charge() / region.capacity() * 1000.0)
                    : 0;
            rows.add(new TacticalStationProjection.ShieldRegionRow(
                    region.region(),
                    Math.max(0, chargePermille),
                    region.enabled(),
                    region.collapsed(),
                    region.overchargeTargetPermille(),
                    region.targetFrequencyDeciGhz(),
                    region.reinforcementPermille()));
        }
        return new TacticalStationProjection(true, rows);
    }
}
