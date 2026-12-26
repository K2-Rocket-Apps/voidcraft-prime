package dev.voidcraft.bootstrap.engine;

import dev.voidcraft.domain.gravity.CrewFooting;
import dev.voidcraft.domain.gravity.PlayerInteractionPose;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.Optional;
import java.util.function.BiFunction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

/**
 * How the engine carries a player who stands on a moving hull, and where it takes a held player's feet to be. Server
 * thread only.
 */
public interface CrewCarry {

    /**
     * Forgets which ship an entity last stood on. An engine that carries an entity by its ship's movement since the
     * last tick would otherwise throw it by the whole jump when the ship is moved in one step, so whoever places an
     * entity calls this before and after, and for a few ticks more.
     *
     * @param entity the entity just placed, or about to be
     */
    void forgetCarrier(Entity entity);

    /**
     * The ship the engine itself carries a player with, because they stand on her deck or stood on it a moment ago.
     * Nobody a field holds: those are {@link HeldCrew}'s.
     *
     * @param player a player
     * @return the ship and where on her they stand, as their own client last said; empty when no ship carries them
     */
    Optional<CrewFooting> carriedBy(ServerPlayer player);

    /**
     * Installs where a player the server holds aboard has their feet, asked afresh on every reach check.
     *
     * @param source the held player's pose in a ship's frame
     */
    void setPlayerInteractionPoses(BiFunction<ServerPlayer, ShipHandle, PlayerInteractionPose> source);
}
