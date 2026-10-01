package dev.voidcraft.bootstrap.scenario;

/**
 * How much empty world a scenario needs, relative to its arena origin.
 *
 * <p>The origin is the centre cell of the first ship's plate; x and z extents are in blocks either
 * side of it, and {@link #height} is the air the scenario needs above the pad layer. The survey
 * finds an origin where that whole box is above the world surface, so nothing anybody built can be
 * inside it.
 *
 * @param minDx lowest x offset, usually negative
 * @param maxDx highest x offset
 * @param minDz lowest z offset
 * @param maxDz highest z offset
 * @param height blocks of air needed above the pad layer
 */
public record ArenaPlan(int minDx, int maxDx, int minDz, int maxDz, int height) {

    /**
     * The most blocks an arena may span on either horizontal axis: room for a capital hull of
     * several hundred metres and the ships laid round it. The survey force-loads an arena in slices
     * ({@link ScenarioBuild#forceLoadSliced}), and the stage's own total cap still bounds it.
     */
    public static final int MAX_SPAN = 1_536;

    /** The most air an arena may ask for above its pad layer: a capital hull's full height. */
    public static final int MAX_HEIGHT = 320;

    public ArenaPlan {
        if (minDx > 0 || maxDx < 0 || minDz > 0 || maxDz < 0) {
            throw new IllegalArgumentException("an arena must contain its own origin");
        }
        if (maxDx - minDx > MAX_SPAN || maxDz - minDz > MAX_SPAN) {
            throw new IllegalArgumentException("an arena may span at most " + MAX_SPAN + " blocks");
        }
        if (height < 8 || height > MAX_HEIGHT) {
            throw new IllegalArgumentException("arena height must be 8.." + MAX_HEIGHT + ", got " + height);
        }
    }

    /** @return the x span in blocks */
    public int spanX() {
        return maxDx - minDx + 1;
    }

    /** @return the z span in blocks */
    public int spanZ() {
        return maxDz - minDz + 1;
    }
}
