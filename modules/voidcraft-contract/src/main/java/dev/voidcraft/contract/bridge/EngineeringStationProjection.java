package dev.voidcraft.contract.bridge;

import java.util.List;
import java.util.Objects;

/**
 * Engineering's own station display: per-reactor and per-network detail no ordinary ship
 * observer receives.
 *
 * <p>Gated by role, not merely by ship relation (ADR-0018 D-026's role-information half): only an
 * observer seated at a station whose permission table grants {@code POWER} receives node and
 * network identities here. An owner or ally who is not crewing Engineering receives
 * {@link dev.voidcraft.contract.power.ReactorShipProjection}'s ship-wide aggregate instead, never
 * this. {@link #omitted()} is what everyone else — including a Helm-seated crew member — receives.
 *
 * @param present whether this observer is entitled
 * @param reactors bounded per-reactor detail
 * @param networks bounded per-network detail
 * @param queuedTripCount overload trips queued for this tick's cascade budget
 */
public record EngineeringStationProjection(
        boolean present,
        List<ReactorNodeProjection> reactors,
        List<PowerNetworkDetailProjection> networks,
        int queuedTripCount) {

    /** The most reactor or network rows one projection carries. */
    public static final int MAX_ROWS = 64;

    public EngineeringStationProjection {
        Objects.requireNonNull(reactors, "reactors");
        Objects.requireNonNull(networks, "networks");
        reactors = List.copyOf(reactors);
        networks = List.copyOf(networks);
        if (reactors.size() > MAX_ROWS || networks.size() > MAX_ROWS) {
            throw new IllegalArgumentException("projection rows must not exceed " + MAX_ROWS);
        }
        if (!present && (!reactors.isEmpty() || !networks.isEmpty() || queuedTripCount != 0)) {
            throw new IllegalArgumentException("an omitted projection cannot carry any field");
        }
        if (queuedTripCount < 0) {
            throw new IllegalArgumentException("queued trip count must not be negative");
        }
    }

    /**
     * An omitted projection: an unentitled observer receives this, not redacted rows.
     *
     * @return no reactors, no networks
     */
    public static EngineeringStationProjection omitted() {
        return new EngineeringStationProjection(false, List.of(), List.of(), 0);
    }
}
