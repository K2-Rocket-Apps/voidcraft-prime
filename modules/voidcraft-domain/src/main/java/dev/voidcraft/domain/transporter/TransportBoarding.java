package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;

/**
 * Whether a transport may land on a ship that is not friendly to the installation's (ADR-0152 Amendment 9, plan
 * section 11.1): the server's rules for that pair, and whether the landing's room is disclosed to the boarders. Asked
 * only when the two ships are not friendly; a friendly transport never reads it.
 */
public interface TransportBoarding {

    /** No boarding at all. */
    TransportBoarding NONE = new TransportBoarding() {
        @Override
        public boolean allows(ShipKey from, ShipKey to) {
            return false;
        }

        @Override
        public boolean disclosed(ShipKey from, ShipKey to, BlockCell floor) {
            return false;
        }
    };

    /**
     * @param from the installation's ship
     * @param to the ship to be boarded
     * @return whether the rules let one board the other now
     */
    boolean allows(ShipKey from, ShipKey to);

    /**
     * @param from the installation's ship
     * @param to the ship to be boarded
     * @param floor a landing's floor cell, in her model space
     * @return whether the landing's room is known to the boarders
     */
    boolean disclosed(ShipKey from, ShipKey to, BlockCell floor);
}
