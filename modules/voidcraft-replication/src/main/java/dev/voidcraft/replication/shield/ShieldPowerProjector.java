package dev.voidcraft.replication.shield;

import dev.voidcraft.contract.shield.ShieldPowerProjection;
import dev.voidcraft.contract.shield.ShieldQuadrantPowerProjection;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.model.shield.ShieldFrequencyMath;
import dev.voidcraft.model.shield.ShieldPowerView;
import dev.voidcraft.model.shield.ShieldQuadrantStatus;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Builds the role-scoped shield power projection from the committed per-tick view.
 *
 * <p>Reads {@link ShieldPowerSystem#last(ShipKey)} only; never steps the system. The caller
 * supplies {@code shieldsPermitted} from the same permission table that admits shield commands,
 * so display entitlement and command entitlement cannot drift apart. Deltas coalesce on the
 * carried bank revision: {@link #project(ShieldPowerSystem, ShipKey, boolean, long)} returns an
 * empty row set when nothing changed since the acknowledged revision.
 */
public final class ShieldPowerProjector {

    /**
     * Projects one ship's shield power detail for one observer.
     *
     * @param system the authoritative shield power system
     * @param ship the ship
     * @param shieldsPermitted whether this observer's seated role is granted SHIELDS or POWER
     * @return the projection, omitted when not entitled
     */
    public ShieldPowerProjection project(
            ShieldPowerSystem system, ShipKey ship, boolean shieldsPermitted) {
        return project(system, ship, shieldsPermitted, -1L);
    }

    /**
     * Projects one ship's shield power detail, coalescing against an acknowledged revision.
     *
     * @param system the authoritative shield power system
     * @param ship the ship
     * @param shieldsPermitted whether this observer's seated role is granted SHIELDS or POWER
     * @param acknowledgedRevision the bank revision the observer last applied, or -1 for none
     * @return the projection; present with no rows when nothing changed
     */
    public ShieldPowerProjection project(
            ShieldPowerSystem system, ShipKey ship, boolean shieldsPermitted,
            long acknowledgedRevision) {
        Objects.requireNonNull(system, "system");
        Objects.requireNonNull(ship, "ship");
        if (!shieldsPermitted) {
            return ShieldPowerProjection.omitted();
        }
        Optional<ShieldPowerView> last = system.last(ship);
        if (last.isEmpty()) {
            return ShieldPowerProjection.omitted();
        }
        ShieldPowerView view = last.get();
        if (view.revision() == acknowledgedRevision) {
            return new ShieldPowerProjection(true, view.revision(), List.of());
        }
        ShieldTuning tuning = system.tuning();
        List<ShieldQuadrantPowerProjection> rows = new ArrayList<>(ShieldRegion.values().length);
        for (ShieldRegion region : ShieldRegion.values()) {
            Optional<ShieldQuadrantStatus> status = view.region(region);
            if (status.isEmpty()) {
                continue;
            }
            rows.add(row(status.get(), tuning));
        }
        return new ShieldPowerProjection(true, view.revision(), rows);
    }

    private static ShieldQuadrantPowerProjection row(
            ShieldQuadrantStatus status, ShieldTuning tuning) {
        int nominal = Math.max(1, status.nominalCapacityWattTicks());
        int chargePermille = (int) Math.min(2_000L,
                (long) Math.floor(status.state().charge()) * 1_000 / nominal);
        int overchargePermille = (int) Math.min(2_000L,
                (long) status.state().overcharge() * 1_000 / nominal);
        int heatPermille = (int) Math.min(2_000L,
                (long) status.state().heat() * 1_000 / status.collapseHeat(tuning.collapseHeat()));
        int stressPermille = (int) Math.min(2_000L,
                (long) status.state().overchargeStress() * 1_000
                        / tuning.overchargeCollapseStress());
        return new ShieldQuadrantPowerProjection(
                status.region(),
                chargePermille,
                overchargePermille,
                heatPermille,
                stressPermille,
                status.state().overchargeTargetPermille(),
                status.operationalEmitters(),
                status.demandWatts(),
                status.deliveredWatts(),
                status.worstShed(),
                status.state().enabled(),
                status.state().collapsed(),
                status.state().tripTicksRemaining() > 0,
                status.alarmLevel(),
                status.alarmCause(),
                ShieldFrequencyMath.toDeciGhz(status.state().frequency()),
                status.state().targetFrequencyDeciGhz(),
                status.state().reinforcementPermille());
    }
}
