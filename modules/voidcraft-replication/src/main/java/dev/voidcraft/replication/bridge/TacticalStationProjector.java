package dev.voidcraft.replication.bridge;

import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldPowerView;
import dev.voidcraft.model.shield.ShieldQuadrantStatus;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Builds Tactical's own station projection: every shield region's commanded and live state,
 * scoped to an observer seated in a role {@code SHIELDS}-permitted.
 *
 * <p>Reads the same committed {@link ShieldBankSnapshot} {@code ShieldSystem} already publishes;
 * never steps the system. {@code shieldsPermitted} is supplied by the caller, matching {@link
 * EngineeringStationProjector#project}'s shape.
 *
 * <p>Issue #162 adds each region's power feed, read from the same tick's committed
 * {@link ShieldPowerView}: whether the region's emitters asked for watts and whether they got them.
 * That is the allocation fact a Tactical operator acts on — a region that is enabled and starved
 * is not protecting anything — without the watt figures and shed reasons that are Engineering's
 * {@code POWER}-domain detail.
 *
 * <p>ADR-0060 D13 adds the bank's bubble colour, read from the same committed snapshot, so the seat
 * that commands it sees the current setting.
 */
public final class TacticalStationProjector {

    /**
     * Projects one ship's Tactical station detail for one observer.
     *
     * @param shields the authoritative shield system
     * @param power the publishing tick's committed shield power picture for this ship, if any
     * @param ship the ship
     * @param shieldsPermitted whether this observer's seated role is granted the SHIELDS domain
     * @return the projection, omitted when not entitled or the ship has no shield banks
     */
    public TacticalStationProjection project(
            ShieldSystem shields, Optional<ShieldPowerView> power, ShipKey ship, boolean shieldsPermitted) {
        Objects.requireNonNull(shields, "shields");
        Objects.requireNonNull(power, "power");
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
            Optional<ShieldQuadrantStatus> status = power.flatMap(view -> view.region(region.region()));
            int demand = status.map(ShieldQuadrantStatus::demandWatts).orElse(0);
            int delivered = status.map(ShieldQuadrantStatus::deliveredWatts).orElse(0);
            PowerShedReason shed = status.map(ShieldQuadrantStatus::worstShed).orElse(PowerShedReason.NONE);
            PowerFeed feed = feedOf(demand, delivered, shed);
            rows.add(new TacticalStationProjection.ShieldRegionRow(
                    region.region(),
                    Math.max(0, chargePermille),
                    region.enabled(),
                    region.collapsed(),
                    region.overchargeTargetPermille(),
                    region.targetFrequencyDeciGhz(),
                    region.reinforcementPermille(),
                    feed,
                    feedPermilleOf(feed, demand, delivered)));
        }
        return TacticalStationProjection.of(rows, banks.colour());
    }

    /**
     * The region's feed, in the same vocabulary the armament report uses for a mount.
     *
     * <p>{@link PowerFeed#UNFED} means a wiring problem — no network could carry the load — so it is
     * reserved for a region the allocation shed as {@link PowerShedReason#ISOLATED}. A region shed to
     * zero for priority or link capacity is {@link PowerFeed#SHORT}, exactly as a mount with a
     * zero-served share is: that is Engineering's allocation, not a cut conduit.
     */
    static PowerFeed feedOf(int demandWatts, int deliveredWatts, PowerShedReason shed) {
        if (demandWatts <= 0) {
            return PowerFeed.IDLE;
        }
        if (deliveredWatts >= demandWatts) {
            return PowerFeed.FED;
        }
        return deliveredWatts <= 0 && shed == PowerShedReason.ISOLATED ? PowerFeed.UNFED : PowerFeed.SHORT;
    }

    /** Delivered over demanded, floored onto the display step so a jittering share is not a packet. */
    static int feedPermilleOf(PowerFeed feed, int demandWatts, int deliveredWatts) {
        return switch (feed) {
            case IDLE, UNFED -> 0;
            case FED -> 1000;
            case SHORT -> {
                int step = TacticalReadinessProjection.DISPLAY_STEP_PERMILLE;
                long permille = (long) deliveredWatts * 1000 / demandWatts;
                yield (int) Math.min(1000 - step, permille / step * step);
            }
        };
    }
}
