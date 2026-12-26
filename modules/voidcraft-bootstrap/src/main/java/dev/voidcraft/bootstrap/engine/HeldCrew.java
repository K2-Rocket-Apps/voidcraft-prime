package dev.voidcraft.bootstrap.engine;

import dev.voidcraft.domain.gravity.CrewFooting;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Optional;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** The crew an artificial gravity field holds (ADR-0079), as the engine asks and tells about them. Server thread. */
public interface HeldCrew {

    /**
     * Which ship's field holds a player, the dying and those who have left but are not saved yet included.
     *
     * @param player a player
     * @return the ship and where on her they stand, empty when no field holds them
     */
    Optional<CrewFooting> carrying(ServerPlayer player);

    /**
     * The engine has moved its ships for this tick, and with them everybody it carries itself: the server's copy of
     * every held player goes where their ship now has them.
     *
     * @param server the server
     */
    void shipsMoved(MinecraftServer server);

    /**
     * A player who was saved aboard a ship has been loaded and stands on her again.
     *
     * @param player the player, being loaded
     * @param ship the ship's engine id
     * @param feet their feet in her frame
     */
    void returned(ServerPlayer player, long ship, ModelPoint feet);
}
