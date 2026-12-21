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
 * world has not been given. So the world chunks under her world bound, stretched {@value #LOOKAHEAD_SECONDS} s
 * along her velocity and padded by {@value #WORLD_MARGIN_CHUNKS} chunk, are ticketed too, up to
 * {@value #MAX_WORLD_CHUNKS} of them, whether she is moving or at rest. Over that cap the look-ahead is shortened until
 * it fits, never the chunks under her own bound (Issue #513: the footprint used to be refused whole and every ticket
 * she held given back, so a capital hull on a diagonal at 250 m/s lost the chunks she was flying over). At first they
 * were ticketed only while she moved, and live run 6 found the hole in that: the Cosco braked to rest out past the
 * arena's force-loaded chunks, the world half dropped, the engine stopped integrating her, and a hull that cannot move
 * never counts as moving again, so no maneuver after it moved her at all.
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

    /**
     * The most world chunks one ship's footprint may ticket with its look-ahead. Over it the look-ahead is shortened
     * ({@link #fittedFootprint}); the chunks under her own bound are ticketed whatever their count.
     */
    static final int MAX_WORLD_CHUNKS = 4_096;

    /**
     * The most world chunks the chunks under one hull's own bound may be and still be ticketed: four times the cap. A
     * bound larger than that is not a hull Voidcraft builds (the Cosco's is under a thousand chunks at any heading) but
     * a broken one, and ticketing it would be millions of tickets a tick; it is refused, as every footprint over the
     * cap once was.
     */
    static final int MAX_REQUIRED_WORLD_CHUNKS = 4 * MAX_WORLD_CHUNKS;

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
        return worldFootprint(minX, minZ, maxX, maxZ, velocityX, velocityZ, LOOKAHEAD_SECONDS);
    }

    /**
     * The same rectangle with a given look-ahead.
     *
     * @param minX world bound, lowest x
     * @param minZ world bound, lowest z
     * @param maxX world bound, highest x
     * @param maxZ world bound, highest z
     * @param velocityX her velocity along x, m/s
     * @param velocityZ her velocity along z, m/s
     * @param seconds how far ahead, in seconds of her velocity
     * @return the rectangle
     */
    static ChunkRect worldFootprint(double minX, double minZ, double maxX, double maxZ, double velocityX,
            double velocityZ, double seconds) {
        double aheadX = velocityX * seconds;
        double aheadZ = velocityZ * seconds;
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
     * A footprint that fits the cap.
     *
     * @param rect the chunks to ticket
     * @param lookaheadSeconds how far ahead it reaches, in seconds of her velocity
     * @param overBudget whether the full look-ahead did not fit, so it was shortened (or, for a hull whose own bound
     *     is over the cap, dropped)
     * @param refused whether even her own bound is over {@link #MAX_REQUIRED_WORLD_CHUNKS}, so nothing is ticketed
     */
    record Fitted(ChunkRect rect, double lookaheadSeconds, boolean overBudget, boolean refused) {
    }

    /**
     * Issue #513: the footprint to ticket. The chunks under her bound are always in it; the look-ahead is the longest,
     * up to {@link #LOOKAHEAD_SECONDS}, that keeps the whole within {@link #MAX_WORLD_CHUNKS}, found to a sixty-fourth
     * of the full look-ahead. A hull whose own bound is over the cap is given that bound and no look-ahead: what she
     * stands in is required, and the count is still bounded by her own size.
     *
     * @param minX world bound, lowest x
     * @param minZ world bound, lowest z
     * @param maxX world bound, highest x
     * @param maxZ world bound, highest z
     * @param velocityX her velocity along x, m/s
     * @param velocityZ her velocity along z, m/s
     * @return the footprint
     */
    static Fitted fittedFootprint(
            double minX, double minZ, double maxX, double maxZ, double velocityX, double velocityZ) {
        ChunkRect full = worldFootprint(minX, minZ, maxX, maxZ, velocityX, velocityZ, LOOKAHEAD_SECONDS);
        if (full.count() <= MAX_WORLD_CHUNKS) {
            return new Fitted(full, LOOKAHEAD_SECONDS, false, false);
        }
        ChunkRect under = worldFootprint(minX, minZ, maxX, maxZ, velocityX, velocityZ, 0.0);
        if (under.count() > MAX_WORLD_CHUNKS) {
            return new Fitted(under, 0.0, true, under.count() > MAX_REQUIRED_WORLD_CHUNKS);
        }
        double low = 0.0;
        double high = LOOKAHEAD_SECONDS;
        ChunkRect best = under;
        for (int step = 0; step < 6; step++) {
            double middle = (low + high) / 2.0;
            ChunkRect candidate = worldFootprint(minX, minZ, maxX, maxZ, velocityX, velocityZ, middle);
            if (candidate.count() <= MAX_WORLD_CHUNKS) {
                low = middle;
                best = candidate;
            } else {
                high = middle;
            }
        }
        return new Fitted(best, low, true, false);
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
        return renewsWithin(chunkX, chunkZ, tick, 1);
    }

    // The age of the most recent scheduled renewal is in [0, period).
    static boolean renewsWithin(int chunkX, int chunkZ, long tick, int elapsed) {
        int phase = Math.floorMod(chunkX * 7 + chunkZ * 13, RENEW_PERIOD_TICKS);
        return Math.floorMod(tick - phase, RENEW_PERIOD_TICKS) < elapsed;
    }
}
