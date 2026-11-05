package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.ship.ShipKey;

/**
 * Whether two ships are friendly for a transport (ADR-0152 D7): in a LIVE match, the same match side; otherwise by the
 * server's damage claims, and for a ship no claim names, by the operator's unclaimed-ship setting. One function serves
 * every transporter rule that asks.
 */
@FunctionalInterface
public interface TransportAffiliation {

    /** Every ship friendly to every other: for rigs with no sides and no claims. */
    TransportAffiliation EVERYONE = (a, b) -> true;

    /**
     * @param from the ship a transport leaves from
     * @param to the ship it arrives on
     * @return whether a voluntary transport between them is a friendly one
     */
    boolean friendly(ShipKey from, ShipKey to);
}
