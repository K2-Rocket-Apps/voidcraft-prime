package dev.voidcraft.client.warp;

/**
 * The game's 16 by 16 light map as a warp leaves it (Boreshot): how dark her rooms' own light is, texel by texel.
 *
 * <p>Where a pass of its own paints the bore's light into her rooms ({@link WindowLight}), her walls are drawn darker,
 * so that the pass is what lights them. The pass can only do that once it has worked out where the light gets to, a
 * second or more after a player joins her or turns their graphics up: until then her walls keep the light the map
 * carries for those without the pass, and then go over to the other in {@link #FADE_TICKS}.
 *
 * <p>The pass lights only what is drawn before it: her walls. Crew, the player's own hand, glass and whatever else
 * comes after keep the light the map carries, or they would stand in the lit room as black shapes. So there are two
 * maps while the pass is on: {@link #walls} until it has run, {@link #rest} from then to the next picture.
 *
 * <p>Asked for each texel as the game writes the map, once a tick; it makes no object. Not thread safe.
 */
public final class WarpLightMap {

    /** How long the pass takes to come in, ticks. */
    public static final int FADE_TICKS = 10;
    private static final int SIDE = 16;

    private final int[] walls = new int[SIDE * SIDE];
    private final int[] rest = new int[SIDE * SIDE];
    private int ticks;
    private float share;

    /**
     * One client tick.
     *
     * @param wanted whether the pass is to be drawn, with this player's graphics
     * @param ready whether it knows where the light gets to
     */
    public void tick(boolean wanted, boolean ready) {
        ticks = wanted && ready ? Math.min(FADE_TICKS, ticks + 1) : 0;
    }

    /**
     * One texel, as the game writes its map from the first (no light at all) to the last.
     *
     * @param block the lamp light it is for, 0 to 15
     * @param sky the sky light it is for, 0 to 15
     * @param colour the game's own answer: alpha, blue, green, red
     * @param frame what the conductor says
     * @return the colour to write, {@link #rest}'s; the very same number when the warp has no hold
     */
    public int texel(int block, int sky, int colour, WarpConductor.Frame frame) {
        if (block == 0 && sky == 0) {
            float t = ticks / (float) FADE_TICKS;
            share = t * t * (3 - 2 * t);
        }
        int carried = WarpRoomLight.texel(colour, block, sky, frame, false);
        int wall = share <= 0 ? carried
                : mix(carried, WarpRoomLight.texel(colour, block, sky, frame, true), share);
        walls[sky * SIDE + block] = wall;
        rest[sky * SIDE + block] = carried;
        return carried;
    }

    /** @return what her walls are drawn by, in the player's own picture: the lamp light's row by row of the sky's */
    public int[] walls() {
        return walls;
    }

    /** @return what everything else is drawn by; the same as {@link #walls} while {@link #share} is 0 */
    public int[] rest() {
        return rest;
    }

    /** @return how much of its light the pass is to paint, 0 to 1, for the map the game wrote last */
    public float share() {
        return share;
    }

    private static int mix(int from, int to, float share) {
        int answer = from & 0xFF000000;
        for (int shift = 0; shift < 24; shift += 8) {
            int start = from >>> shift & 255;
            answer |= Math.round(start + ((to >>> shift & 255) - start) * share) << shift;
        }
        return answer;
    }
}
