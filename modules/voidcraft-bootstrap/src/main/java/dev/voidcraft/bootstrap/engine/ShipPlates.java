package dev.voidcraft.bootstrap.engine;

import dev.voidcraft.domain.vessel.ShipPlatePlan;
import dev.voidcraft.domain.vessel.ShipPlateSpawn;
import dev.voidcraft.model.space.DimensionKey;
import java.util.List;
import java.util.Optional;

/**
 * Ships started from a stone plate the engine assembles, and the few things only the engine can do to one: scenarios,
 * matches and {@code /voidcraftdev ship} all build on it. A plate has only the engine's id until the ordinary
 * reconciliation discovers her a tick or two later. Server thread only.
 */
public interface ShipPlates {

    /**
     * Where the engine keeps a ship's blocks, in whole chunk columns, both ends included.
     *
     * @param dimension the level whose save holds them
     * @param minChunkX lowest chunk x
     * @param minChunkZ lowest chunk z
     * @param maxChunkX highest chunk x
     * @param maxChunkZ highest chunk z
     */
    record Claim(DimensionKey dimension, int minChunkX, int minChunkZ, int maxChunkX, int maxChunkZ) {
    }

    /**
     * Builds a plate at a planned site and assembles it into a ship.
     *
     * @param dimension the dimension to build in
     * @param plan where the plate goes
     * @return what was created
     * @throws dev.voidcraft.domain.vessel.ShipPlateException when the site is unusable or no ship was created
     */
    ShipPlateSpawn spawn(DimensionKey dimension, ShipPlatePlan plan);

    /**
     * @param engineShipId the engine's ship id
     * @param name the label to find her by later, lower case with dashes
     * @return whether the engine still had that ship
     */
    boolean name(long engineShipId, String name);

    /**
     * @param prefix the label prefix, never blank
     * @return the engine ids of every ship whose label starts with it
     */
    List<Long> shipsNamedWithPrefix(String prefix);

    /**
     * @param engineShipId the engine's ship id
     * @param still whether to hold her still
     * @return whether the engine still had that ship
     */
    boolean holdStill(long engineShipId, boolean still);

    /**
     * Turns a ship about the vertical where she stands.
     *
     * @param engineShipId the engine's ship id
     * @param yawDegrees the right-handed rotation about world {@code +Y} to give her
     * @return whether she is still in her own dimension and faces within a degree of it
     */
    boolean turn(long engineShipId, double yawDegrees);

    /**
     * @param engineShipId the engine's ship id
     * @return whether the ship is gone afterwards
     */
    boolean delete(long engineShipId);

    /** @return how many ships the engine holds, loaded or not */
    int shipCount();

    /**
     * @param engineShipId the engine's ship id
     * @return where her blocks are kept; empty when the engine no longer has her or her level is not loaded
     */
    Optional<Claim> claimOf(long engineShipId);

    /**
     * @param minChunkX a claim's lowest chunk x
     * @param minChunkZ a claim's lowest chunk z
     * @return whether any ship, loaded or not, has the claim starting there
     */
    boolean claimInUse(int minChunkX, int minChunkZ);

    /**
     * Describes the first ship of any owner whose world bounds reach into a box of blocks, both ends included.
     *
     * @param dimension the dimension
     * @param minX lowest block x
     * @param minY lowest block y
     * @param minZ lowest block z
     * @param maxX highest block x
     * @param maxY highest block y
     * @param maxZ highest block z
     * @return the ship's id, label and world bounds, or empty when none reaches in
     */
    Optional<String> shipIntersecting(DimensionKey dimension, int minX, int minY, int minZ, int maxX, int maxY,
            int maxZ);

    /**
     * @param dimension the dimension
     * @param chunkX the chunk x
     * @param chunkZ the chunk z
     * @return whether the engine keeps ship blocks there, so nothing may be built by hand; true also for a dimension
     *     that is not loaded
     */
    boolean isShipyardChunk(DimensionKey dimension, int chunkX, int chunkZ);
}
