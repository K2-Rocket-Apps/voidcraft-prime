package dev.voidcraft.application.scenario;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Optional;

/**
 * How a scenario stage creates, names and deletes physics-engine ships.
 *
 * <p>Split out of {@link ScenarioStage} because it is the part that is physics-engine knowledge: the
 * composition root supplies it from the Valkyrien Skies adapter, and the Fabric stage that does
 * everything else never names an engine type.
 */
public interface ScenarioShipFactory {

    /**
     * Assembles a ship from a small plate.
     *
     * @param dimension the dimension
     * @param centreX the plate's centre x
     * @param centreY the plate's layer
     * @param centreZ the plate's centre z
     * @return the engine's ticket
     * @throws ScenarioStageException when no ship was created
     */
    ScenarioStage.PlateTicket spawnPlate(DimensionKey dimension, int centreX, int centreY, int centreZ);

    /**
     * @param ticket an engine ticket
     * @return the active Voidcraft ship it became, once discovery has promoted it
     */
    Optional<ShipKey> shipOf(ScenarioStage.PlateTicket ticket);

    /**
     * @param ship a ship
     * @param name a lower-case slug
     * @return whether the engine accepted it
     */
    boolean nameShip(ShipKey ship, String name);

    /**
     * @param ship a ship
     * @return whether the engine reports it gone
     */
    boolean deleteShip(ShipKey ship);

    /**
     * @param dimension the dimension
     * @param chunkX a chunk x
     * @param chunkZ a chunk z
     * @return whether the chunk is shipyard space
     */
    boolean isShipyardChunk(DimensionKey dimension, int chunkX, int chunkZ);
}
