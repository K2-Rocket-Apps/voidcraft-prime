package dev.voidcraft.application.scenario;

import dev.voidcraft.model.hull.HoldOwner;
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
     * Keeps the named ship's blocks available to a build or scan.
     *
     * @param ship the owner of the coordinates
     * @param box the rectangle in that ship's storage
     * @return a load to release when the caller is done
     */
    ShipLoad keepLoaded(ShipKey ship, ShipLoad.Box box);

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
     * @param owner the subsystem changing its own hold
     * @param still whether the engine holds her still (not moved by gravity, contact or thrust)
     * @return whether the engine still had her
     */
    boolean holdStill(ShipKey ship, HoldOwner owner, boolean still);

    /**
     * Deletes an engine ship by its unique engine id.
     *
     * @param engineShipId the engine's id for the ship
     * @return whether the engine no longer has it
     */
    boolean deleteShip(long engineShipId);

    /**
     * Turns a ship about the vertical, where she stands, through the engine's own supported command (Issue #315).
     *
     * @param ship a ship
     * @param yawDegrees the right-handed rotation about world {@code +Y}, in degrees
     * @return whether the engine still had her to turn
     */
    default boolean turnShip(ShipKey ship, double yawDegrees) {
        return false;
    }

    /**
     * Every engine ship whose name begins with a prefix, loaded or not, by engine id (Issue #315's crash sweep).
     *
     * @param prefix a name prefix, never blank
     * @return their engine ids
     */
    default java.util.List<Long> shipsNamedWithPrefix(String prefix) {
        return java.util.List.of();
    }

    /**
     * @param engineShipId the engine's id for a ship
     * @return her shipyard claim, or empty when the engine no longer has her
     */
    default Optional<ScenarioStage.ShipyardClaim> shipyardOf(long engineShipId) {
        return Optional.empty();
    }

    /**
     * @param claim a shipyard claim
     * @return whether a ship the engine holds now, loaded or not, has that claim
     */
    default boolean claimInUse(ScenarioStage.ShipyardClaim claim) {
        return false;
    }

    /** @return how many ships the engine holds, loaded or not; -1 when it does not say */
    default int engineShipCount() {
        return -1;
    }

    /**
     * Describes the first engine ship whose world bounds reach into a volume, of any owner.
     *
     * @param dimension the dimension
     * @param minX lowest block x
     * @param minY lowest block y
     * @param minZ lowest block z
     * @param maxX highest block x, inclusive
     * @param maxY highest block y, inclusive
     * @param maxZ highest block z, inclusive
     * @return the ship and where it is, or empty when none does
     */
    Optional<String> shipIntersecting(DimensionKey dimension, int minX, int minY, int minZ, int maxX, int maxY,
            int maxZ);

    /**
     * @param dimension the dimension
     * @param chunkX a chunk x
     * @param chunkZ a chunk z
     * @return whether the chunk is shipyard space
     */
    boolean isShipyardChunk(DimensionKey dimension, int chunkX, int chunkZ);
}
