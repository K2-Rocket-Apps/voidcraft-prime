package dev.voidcraft.domain.match;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Set;

/**
 * Hears a match take and release control of ships (spec section 4.4): {@code MatchRuntime} assigns sides at STAGING
 * and clears them at RESETTING, and a listener acts on the same tick, so work a match forbids stops when control is
 * taken, not on some later poll.
 */
public interface MatchSideListener {

    /**
     * A match took a ship.
     *
     * @param ship the ship now on a side
     */
    void onShipSided(ShipKey ship);

    /**
     * A match let its ships go.
     *
     * @param released the ships that held a side
     */
    void onSidesCleared(Set<ShipKey> released);
}
