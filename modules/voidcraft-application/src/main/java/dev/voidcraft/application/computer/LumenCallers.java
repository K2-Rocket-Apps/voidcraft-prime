package dev.voidcraft.application.computer;

import dev.voidcraft.contract.computer.LumenConsole;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;

/**
 * Resolves who is asking and who is aboard, from server state only (ADR-0136 D4, D9). The composition root implements
 * it over the station protocol, Valkyrien Skies' carried-player answer and the match roster; nothing here reads a
 * packet.
 */
@CalledOn(ThreadRole.GAME)
public interface LumenCallers {

    /**
     * The caller, as the server sees them now. It opens nothing: a ship's computer seat that is not open yet is simply
     * not part of the answer.
     *
     * @param actor the authenticated player
     * @return the caller
     */
    LumenCaller resolve(ActorKey actor);

    /**
     * Readies the ship's computer for a caller who is about to use it (ADR-0141 D1): opens her computer seat if she is
     * a ship they crew, her computer works and she has a station for it to sit at, so the catalog and the call that
     * follow see what that seat can reach. A caller aboard nothing is left alone.
     *
     * @param actor the authenticated player
     * @param tick the tick
     */
    default void prepare(ActorKey actor, TickStamp tick) {
    }

    /**
     * Who has each console's controls, as the caller's ship's computer sees them (ADR-0141 D3), for the catalog.
     *
     * @param caller the resolved caller
     * @return one row per console role the computer could work through, empty when it has no seat
     */
    default List<LumenConsole> consoles(LumenCaller caller) {
        return List.of();
    }

    /**
     * Every online player a ship carries or seats now: who a shipwide announcement reaches.
     *
     * @param ship the ship
     * @return the players, at most a few hundred
     */
    List<ActorKey> aboard(ShipKey ship);
}
