package dev.voidcraft.client.warp;

/**
 * What the warp does to the light a ship's rooms have of their own (Boreshot): it sinks, so that the bore's light at
 * the windows is what the crew see by. Worked out afresh from the conductor's frame every time and kept nowhere, so
 * when the warp is over there is nothing to put back.
 */
public final class WarpRoomLight {

    /** How much of the room's own light goes at full hold: with no lamp near, and right under one. */
    private static final float UNLIT = .72f;
    private static final float LAMPLIT = .60f;
    /** How far what is left leans to the bore's own colour. */
    private static final float LEAN = .30f;
    /** How much of the light the warp took the bore's own may give back, where no pass paints it into the rooms. */
    private static final float CARRIED = .42f;
    /** The hold a charge reaches: the lights sink a little as the walls are placed, and fail in the spin-up. */
    private static final float CHARGED = .60f;
    /** Light map rows from here up are full brightness: screens, what glows, items in a menu. */
    private static final int BRIGHT_ROWS = 14;

    private WarpRoomLight() {
    }

    /** @param frame what the conductor says; @return how far the warp has taken over her rooms, 0 to 1 */
    public static float hold(WarpConductor.Frame frame) {
        if (!frame.shown) {
            return 0;
        }
        return frame.alpha * switch (frame.stage) {
            case NONE -> 0;
            case CHARGE -> CHARGED * frame.placed;
            case SPIN -> CHARGED + (1 - CHARGED) * frame.blackout;
            case TRANSIT, EXIT -> 1;
        };
    }

    /** @param frame what the conductor says; @return how much of the sky the bore has shut out, 0 to 1 */
    public static float shut(WarpConductor.Frame frame) {
        if (!frame.shown) {
            return 0;
        }
        return frame.alpha * switch (frame.stage) {
            case NONE -> 0;
            case CHARGE -> frame.placed * frame.placed;
            case SPIN, TRANSIT, EXIT -> 1;
        };
    }

    /** @param frame what the conductor says; @return the share of a room's own light that is left, by lamp light */
    public static float left(WarpConductor.Frame frame, int block) {
        return 1 - hold(frame) * (UNLIT + (LAMPLIT - UNLIT) * block / 15);
    }

    /**
     * @param frame what the conductor says
     * @param block the lamp light it is for, 0 to 15
     * @param painted how much of the bore's light a pass of its own paints, 0 to 1
     * @return the share of a room's own light that is on the map, over the three colours
     */
    public static float left(WarpConductor.Frame frame, int block, float painted) {
        float left = left(frame, block);
        float carried = 0;
        for (int channel = 0; channel < 3; channel++) {
            carried += carried(frame, left, channel) / 3;
        }
        return left + carried * (1 - painted);
    }

    /** What the map carries of the bore's own light where no pass paints it. */
    private static float carried(WarpConductor.Frame frame, float left, int channel) {
        float light = Math.min(1, .6f * frame.roomAhead[channel] + .4f * frame.roomAbeam[channel]);
        return (1 - left) * CARRIED * (float) Math.sqrt(Math.max(0, light));
    }

    /**
     * One texel of the game's light map.
     *
     * @param colour the game's own answer: alpha, blue, green, red
     * @param block the lamp light it is for, 0 to 15
     * @param sky the sky light it is for, 0 to 15
     * @param frame what the conductor says
     * @param painted whether the bore's light is drawn into her rooms by a pass of its own
     * @return the colour to use; the very same number when the warp has no hold
     */
    public static int texel(int colour, int block, int sky, WarpConductor.Frame frame, boolean painted) {
        float hold = sky >= BRIGHT_ROWS ? 0 : hold(frame);
        if (hold <= 0) {
            return colour;
        }
        float left = left(frame, block);
        float strongest = Math.max(1e-3f, Math.max(frame.abeam[0], Math.max(frame.abeam[1], frame.abeam[2])));
        float lean = painted ? hold * LEAN * (1 - block / 30f) : 0;
        int answer = colour & 0xFF000000;
        for (int channel = 0; channel < 3; channel++) {
            // The bore's colour as the screen shows it, and never darker than half: a room stays a room.
            float own = .5f + .5f * (float) Math.sqrt(frame.abeam[channel] / strongest);
            float share = left * (1 + (own - 1) * lean);
            if (!painted) {
                share += carried(frame, left, channel);
            }
            float value = (colour >>> channel * 8 & 255) * share;
            answer |= Math.min(255, Math.max(0, Math.round(value))) << channel * 8;
        }
        return answer;
    }
}
