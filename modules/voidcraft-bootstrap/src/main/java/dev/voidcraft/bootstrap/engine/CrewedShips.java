package dev.voidcraft.bootstrap.engine;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;
import net.minecraft.server.level.ServerPlayer;

/** The Ship API plus which players are aboard which ship. Server thread only. */
public interface CrewedShips extends ShipApi {

    /**
     * The active ship a player is aboard. It must be the ship that player's own client would name: alerts, consoles and
     * the crew's field are all addressed by it.
     *
     * @param player the player
     * @return the ship's key, empty when the player is aboard no active ship
     */
    Optional<ShipKey> shipCarrying(ServerPlayer player);

    /**
     * The active ship whose seat a player rides: a seat is certain, whatever the player's body overlaps (ADR-0148).
     *
     * @param player the player
     * @return the ship's key, empty when the player rides no seat on an active ship
     */
    Optional<ShipKey> shipMountedBy(ServerPlayer player);

    /**
     * Whether a player's box, moved a margin in any of the six world directions, touches a ship's blocks (ADR-0107 D6).
     *
     * @param player the player
     * @param margin how close counts as touching, metres
     * @return whether they touch any ship's blocks
     */
    boolean touchesShip(ServerPlayer player, double margin);

    /**
     * Whether the player stands inside a ship that is not active yet, one still loading or being assembled, so that a
     * crew member is not taken to be in vacuum for the seconds a hull takes to load after a login (ADR-0107 D2).
     *
     * @param player the player
     * @return whether a ship on its way to active holds them
     */
    boolean insidePendingShip(ServerPlayer player);
}
