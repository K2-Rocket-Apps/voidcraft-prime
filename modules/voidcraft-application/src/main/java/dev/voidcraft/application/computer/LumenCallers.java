package dev.voidcraft.application.computer;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.List;

/**
 * Resolves who is asking and who is aboard, from server state only (ADR-0136 D4, D9). The composition root implements
 * it over the station protocol, Valkyrien Skies' carried-player answer and the match roster; nothing here reads a
 * packet.
 */
@CalledOn(ThreadRole.GAME)
public interface LumenCallers {

    /**
     * The caller, as the server sees them now.
     *
     * @param actor the authenticated player
     * @return the caller
     */
    LumenCaller resolve(ActorKey actor);

    /**
     * Every online player a ship carries or seats now: who a shipwide announcement reaches.
     *
     * @param ship the ship
     * @return the players, at most a few hundred
     */
    List<ActorKey> aboard(ShipKey ship);
}
