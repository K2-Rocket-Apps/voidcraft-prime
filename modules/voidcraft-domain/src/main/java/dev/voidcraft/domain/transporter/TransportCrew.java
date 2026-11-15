package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.ship.ShipKey;
import java.util.UUID;

/**
 * Whether a player is one of a ship's crew, for the communicator (ADR-0152 Amendment 8, plan section 9.1): only crew
 * may pair a communicator to her, and a holder who is no longer crew is not beamed home by it.
 */
@FunctionalInterface
public interface TransportCrew {

    /** Everyone is everyone's crew: for rigs with no claims and no match. */
    TransportCrew EVERYONE = (player, ship) -> true;

    /**
     * @param player a player
     * @param ship a ship
     * @return whether the player is her crew
     */
    boolean crew(UUID player, ShipKey ship);

    /**
     * @param player a player
     * @param ship a ship
     * @return whether the player is her crew by name, through her claim or a match side, rather than only because
     *     unclaimed ships are open to everyone; the same as {@link #crew} where there is no such distinction
     */
    default boolean namedCrew(UUID player, ShipKey ship) {
        return crew(player, ship);
    }
}
