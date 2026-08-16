package dev.voidcraft.contract.bridge;

import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.BridgeAlert;
import java.util.List;
import java.util.Objects;

/**
 * One observer's bridge alert view: ship-wide severity for every crew member, individual causes
 * only for the domain each alert's source maps to.
 *
 * <p>Two disclosure tiers on one record, not two records, because the ambient severity that drives
 * lighting/klaxon is crew information every station shares, while naming which reactor or network
 * caused it is role information exactly like {@link EngineeringStationProjection}. A crew member
 * with no permitted domain among the alerts present still receives the correct {@code shipLevel}
 * with an empty {@code entries}; a non-crew observer receives {@link #omitted()} entirely.
 *
 * @param available whether this observer is crew and may see the ambient level at all
 * @param shipLevel the worst level any alert carries; {@link AlertLevel#NOMINAL} when nothing is
 *     wrong or when unavailable
 * @param entries individual alerts whose source domain this observer's seat is permitted; bounded
 */
public record BridgeAlertProjection(boolean available, AlertLevel shipLevel, List<BridgeAlert> entries) {

    public BridgeAlertProjection {
        Objects.requireNonNull(shipLevel, "shipLevel");
        Objects.requireNonNull(entries, "entries");
        entries = List.copyOf(entries);
        if (!available && (shipLevel != AlertLevel.NOMINAL || !entries.isEmpty())) {
            throw new IllegalArgumentException("an omitted projection cannot carry any field");
        }
    }

    /**
     * An omitted projection: a non-crew observer receives this, not a redacted nominal reading.
     *
     * @return unavailable, nominal, no entries
     */
    public static BridgeAlertProjection omitted() {
        return new BridgeAlertProjection(false, AlertLevel.NOMINAL, List.of());
    }
}
