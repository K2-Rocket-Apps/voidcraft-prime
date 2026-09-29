package dev.voidcraft.adapter.vs.client.particle;

/**
 * ADR-0085 D1: how many blocks of a ship Valkyrien Skies may sample for ambient particles in one
 * client tick.
 *
 * <p>Vanilla's {@code ClientLevel.animateTick} samples 667 random positions around the player at
 * each of two radii every client tick, to let blocks such as torches and campfires emit their
 * ambient particles. Valkyrien Skies 2.4.11 repeats that for every ship near the player. It samples
 * the part of the ship's shipyard box that the player's surroundings map onto, and scales the count
 * with that box's volume (668 per 32³ and 668 per 16³). But it applies those rates to boxes of
 * ±32 and ±16 blocks, which are 64 and 32 blocks wide, so a player whose surroundings lie wholly
 * inside a hull is sampled at eight times vanilla's rate. A hull turned off the world's axes maps
 * the player's box onto a larger shipyard box, up to about five times the volume, so the rate grows
 * further while the ship rolls, pitches or yaws.
 *
 * <p>Measured on the USS Cosco (1.18 million blocks): about 10,700 samples a tick, each a chunk
 * lookup, a block-state read and a particle check. That was a third of the client's render-thread
 * time at her Tactical console ({@code verification/cosco-lag}). This bound keeps each of those
 * calls at vanilla's own count, so ship blocks emit their particles at vanilla's rate and no faster.
 * A ship that overlaps the player's surroundings less than that is sampled exactly as before.
 */
public final class ShipAnimateTickBudget {

    /** Samples one ambient-particle pass may take: vanilla's 667, rounded as Valkyrien Skies rounds it. */
    public static final int MAX_SAMPLES = 668;

    private ShipAnimateTickBudget() {
    }

    /**
     * The sampling density to use for one pass over a shipyard box.
     *
     * @param volume the number of cells in the box Valkyrien Skies samples
     * @param density the samples per cell Valkyrien Skies asked for
     * @return {@code density} when the pass takes at most {@link #MAX_SAMPLES} samples, otherwise the
     *     density that takes exactly that many
     */
    public static double density(long volume, double density) {
        if (volume <= 0 || !(density > 0) || volume * density <= MAX_SAMPLES) {
            return density;
        }
        return MAX_SAMPLES / (double) volume;
    }

    /**
     * The number of cells in an inclusive integer box, as Valkyrien Skies counts them, without
     * overflowing.
     *
     * @return the cell count, or 0 for an empty or inverted box
     */
    public static long volume(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        long x = (long) maxX - minX + 1;
        long y = (long) maxY - minY + 1;
        long z = (long) maxZ - minZ + 1;
        if (x <= 0 || y <= 0 || z <= 0) {
            return 0;
        }
        double product = (double) x * y * z;
        return product >= Long.MAX_VALUE ? Long.MAX_VALUE : x * y * z;
    }
}
