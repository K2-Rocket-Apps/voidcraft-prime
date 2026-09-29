package dev.voidcraft.adapter.vs;

/**
 * What Valkyrien Skies' physics has to have loaded for a ship to keep moving, kept loaded whether or not a
 * player is near her (Issue #279).
 *
 * <p><b>Why a ship froze a kilometre out.</b> Valkyrien Skies 2.4.11 adds a chunk to its physics world, and
 * keeps it there, only while the chunk holds a ticket <i>at its own position</i> and is ticking
 * ({@code MixinServerLevel.postTick}: {@code getTickets().containsKey(pos)} and a ticking chunk future); a
 * chunk that loses both for a hundred ticks is deleted from the physics world. Her own blocks are voxels in
 * shipyard chunks, and a ship any of whose voxel chunks is missing is not "fully loaded", which the engine
 * answers by holding the ship where she is ({@code ShipData.areVoxelsFullyLoaded}, the load freeze) while her
 * velocity is kept and her forces are still applied: exactly what the live tour logged. The engine itself
 * tickets her shipyard chunks one by one only while a player is within {@code shipLoadDistance} of her
 * position and drops them past {@code shipUnloadDistance} (128 m and 196 m by default; the Cosco is 523 m
 * long, so a player in her nacelles can already be past it). {@link VsShipAdapter}'s block-residency ticket
 * keeps the same chunks loaded for Voidcraft's own reads, but as one region ticket at the centre chunk, which
 * the engine's per-position check does not count. So this puts one ticket at every shipyard chunk her blocks
 * are in.
 *
 * <p>The world she flies through is the second half. The engine's terrain is the same per-position rule over
 * world chunks, and a hull that leaves the ground a player has loaded is flying through terrain the physics
 * world has not been given. So while she is moving, the world chunks under her world bound, stretched
 * {@value #LOOKAHEAD_SECONDS} s along her velocity and padded by {@value #WORLD_MARGIN_CHUNKS} chunk, are
 * ticketed too, up to {@value #MAX_WORLD_CHUNKS} of them; a hull at rest far from every player is left to
 * the engine's own rules.
 *
 * <p>Each chunk's ticket lapses {@value #TICKET_LIFESPAN_TICKS} ticks after its last renewal, and is renewed
 * once every {@value #RENEW_PERIOD_TICKS} ticks, spread over the period by the chunk's position, so a
 * thousand-chunk footprint costs about fifty ticket renewals a tick rather than a thousand. A chunk that is
 * new to the footprint is ticketed on the tick it enters it.
 */
final class ShipPhysicsResidency {

    /** Chunks of padding round her world bound. */
    static final int WORLD_MARGIN_CHUNKS = 1;

    /** How far ahead along her velocity the world footprint reaches, in seconds. */
    static final double LOOKAHEAD_SECONDS = 3.0;

    /** How often each chunk's ticket is renewed. */
    static final int RENEW_PERIOD_TICKS = 20;

    /** How long a ticket survives its last renewal: three periods. */
    static final int TICKET_LIFESPAN_TICKS = 3 * RENEW_PERIOD_TICKS;

    /** The most world chunks one ship's footprint may ticket; a larger one is refused, not truncated. */
    static final int MAX_WORLD_CHUNKS = 4_096;

    /** Below this speed, and turning slower than {@link #TURNING_RADIANS_PER_SECOND}, a hull is at rest. */
    static final double MOVING_METRES_PER_SECOND = 0.25;

    /** See {@link #MOVING_METRES_PER_SECOND}. */
    static final double TURNING_RADIANS_PER_SECOND = 0.005;

    private ShipPhysicsResidency() {
    }

    /**
     * An inclusive rectangle of chunk columns.
     *
     * @param minX lowest chunk x
     * @param minZ lowest chunk z
     * @param maxX highest chunk x
     * @param maxZ highest chunk z
     */
    record ChunkRect(int minX, int minZ, int maxX, int maxZ) {

        /** @return how many chunk columns it holds */
        long count() {
            return (long) (maxX - minX + 1) * (maxZ - minZ + 1);
        }

        /** @return whether it holds a chunk column */
        boolean contains(int chunkX, int chunkZ) {
            return chunkX >= minX && chunkX <= maxX && chunkZ >= minZ && chunkZ <= maxZ;
        }
    }

    /**
     * Whether a hull is moving enough that the world ahead of her must be loaded for the physics world.
     *
     * @param speed her speed, m/s
     * @param turnRate the magnitude of her angular velocity, rad/s
     * @return true when she is moving or turning
     */
    static boolean moving(double speed, double turnRate) {
        return speed > MOVING_METRES_PER_SECOND || turnRate > TURNING_RADIANS_PER_SECOND;
    }

    /**
     * The world chunk columns a hull spans now or will within {@link #LOOKAHEAD_SECONDS}: her world bound,
     * stretched along her horizontal velocity (only forward: where she was is behind her), padded by
     * {@link #WORLD_MARGIN_CHUNKS}.
     *
     * @param minX world bound, lowest x
     * @param minZ world bound, lowest z
     * @param maxX world bound, highest x
     * @param maxZ world bound, highest z
     * @param velocityX her velocity along x, m/s
     * @param velocityZ her velocity along z, m/s
     * @return the rectangle
     */
    static ChunkRect worldFootprint(
            double minX, double minZ, double maxX, double maxZ, double velocityX, double velocityZ) {
        double aheadX = velocityX * LOOKAHEAD_SECONDS;
        double aheadZ = velocityZ * LOOKAHEAD_SECONDS;
        double lowX = Math.min(minX, minX + aheadX);
        double highX = Math.max(maxX, maxX + aheadX);
        double lowZ = Math.min(minZ, minZ + aheadZ);
        double highZ = Math.max(maxZ, maxZ + aheadZ);
        return new ChunkRect(
                (int) Math.floor(lowX / 16.0) - WORLD_MARGIN_CHUNKS,
                (int) Math.floor(lowZ / 16.0) - WORLD_MARGIN_CHUNKS,
                (int) Math.floor(highX / 16.0) + WORLD_MARGIN_CHUNKS,
                (int) Math.floor(highZ / 16.0) + WORLD_MARGIN_CHUNKS);
    }

    /**
     * Whether a chunk's ticket is renewed on this tick: once in every {@link #RENEW_PERIOD_TICKS}, on a tick
     * its position picks, so a footprint's renewals are spread over the period.
     *
     * @param chunkX the chunk's x
     * @param chunkZ the chunk's z
     * @param tick the server tick
     * @return true on this chunk's tick of the period
     */
    static boolean renewsOn(int chunkX, int chunkZ, long tick) {
        int phase = Math.floorMod(chunkX * 7 + chunkZ * 13, RENEW_PERIOD_TICKS);
        return Math.floorMod(tick, RENEW_PERIOD_TICKS) == phase;
    }
}
