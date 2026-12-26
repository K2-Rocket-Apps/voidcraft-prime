package dev.voidcraft.bootstrap.engine;

import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Optional;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;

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
     * Every active ship a player could be said to be aboard, the one {@link #shipCarrying} names first. Aboard is one
     * ship, but a field reaches past the ship a player is closest to: somebody on a capital's deck beside a parked
     * shuttle is aboard the shuttle by that rule, and in the capital's gravity.
     *
     * @param player the player
     * @return the ships' keys, the smallest hull first; empty when the player is aboard no active ship
     */
    List<ShipKey> shipsCarrying(ServerPlayer player);

    /**
     * The mobs coupled to a ship, which feel what she does: those standing on her deck or riding something that does,
     * and those in her seats. A mob on the ground beside a landed hull, or in the air near her, is not one.
     *
     * @param ship the ship
     * @return the living mobs aboard, empty for a ship that is not active and loaded
     */
    List<Mob> mobsAboard(ShipKey ship);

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
