package dev.voidcraft.client.warp;

import dev.voidcraft.model.space.BlockRegion;
import java.util.Arrays;

/**
 * How much of what is outside each cell round the viewer sees (Boreshot): the bore's light comes in at her windows and
 * fades into her rooms.
 *
 * <p>A box of {@link #WIDE} by {@link #HIGH} by {@link #LONG} of her own cells is read a few floors a tick. A cell is
 * outside when it has a clear line to the box's edge in four or more of the six directions: a room, even one with
 * windows on three sides, has not. Outside is full light. Two lights then spread inwards from cell to open cell, one
 * from ahead that keeps on aft and one from abeam that goes every way, losing some at each step and more at walls. The
 * work is spread over about twenty ticks and the finished volume stands until the next one is whole. Client thread
 * only; every array is made once.
 */
public final class WindowLight {

    /** The volume, in cells: across, up, and along her. */
    public static final int WIDE = 48;
    public static final int HIGH = 24;
    public static final int LONG = 48;
    /** The volume as one picture: its {@link #HIGH} floors side by side, so many to a row. */
    public static final int FLOORS_ACROSS = 6;
    public static final int ATLAS_WIDE = WIDE * FLOORS_ACROSS;
    public static final int ATLAS_HIGH = LONG * (HIGH / FLOORS_ACROSS);
    /** The most cells looked at in one step. */
    public static final int LOOKS = 6912;

    /** What a cell is to light. */
    public static final int SOLID = 0;
    public static final int PARTIAL = 1;
    public static final int OPEN = 2;
    /** A wall to light that gives off light from ahead: a viewscreen with a picture on it. */
    public static final int SCREEN = 3;
    /** A screen's light beside a window's in its place. */
    private static final float GLASS = .8f;

    private static final int CELLS = WIDE * HIGH * LONG;
    /** One cell on, across, along her and up, in the arrays. */
    private static final int ACROSS = 1;
    private static final int ALONG = WIDE;
    private static final int UP = WIDE * LONG;
    /** Clear lines a cell needs to count as outside. */
    private static final int CLEAR_LINES = 4;
    private static final int PASSES = 16;
    private static final int PASSES_A_STEP = 2;
    /** Steps between a finished volume and the next look at her blocks, when nobody has moved far. */
    private static final int REST = 40;
    /** How far the viewer may get from the middle before the volume follows. */
    private static final int STRAY = 8;
    private static final int STRAY_UP = 4;
    /** How far from her the viewer may be and still be looked for: a chase view stands off, a jump throws further. */
    private static final int ABOUT_HER = 512;
    /** What a wall gives back of the light on it. */
    private static final float WALL = .45f;
    /** What is left of the light after each cell. */
    private static final float KEEP = .97f;

    /** Her blocks, in her own cells. */
    @FunctionalInterface
    public interface Cells {

        /**
         * @return {@link #SOLID}; {@link #OPEN} for air and glass; {@link #PARTIAL} for what is lit but in the way;
         *     {@link #SCREEN} for a viewscreen that shows the way ahead
         */
        int at(int x, int y, int z);
    }

    private final byte[] kind = new byte[CELLS];
    private final byte[] lines = new byte[CELLS];
    private final float[] fromAhead = new float[CELLS];
    private final float[] fromAbeam = new float[CELLS];
    private final int[] atlas = new int[ATLAS_WIDE * ATLAS_HIGH];
    private int readX;
    private int readY;
    private int readZ;
    private int cornerX;
    private int cornerY;
    private int cornerZ;
    private boolean ready;
    /** How far the volume being made has got: cells read, then passes done; negative while resting. */
    private int read;
    private int passes;
    private int resting;

    /**
     * One tick's work for a viewer who is somewhere about her. For a tick after a jump her hull is at the new place
     * and the view still at the old one, millions of blocks off her: that tick does nothing.
     *
     * @param cells her blocks
     * @param hull the box her blocks fill
     * @param x where the viewer is, in her cells
     * @param y where the viewer is, in her cells
     * @param z where the viewer is, in her cells
     * @return whether a new volume was finished in this step
     */
    public boolean step(Cells cells, BlockRegion hull, double x, double y, double z) {
        boolean here = x > hull.min().x() - ABOUT_HER && x < hull.max().x() + ABOUT_HER
                && y > hull.min().y() - ABOUT_HER && y < hull.max().y() + ABOUT_HER
                && z > hull.min().z() - ABOUT_HER && z < hull.max().z() + ABOUT_HER;
        return here && step(cells, (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
    }

    /**
     * One tick's work.
     *
     * @param cells her blocks
     * @param x the viewer's cell
     * @param y the viewer's cell
     * @param z the viewer's cell
     * @return whether a new volume was finished in this step
     */
    public boolean step(Cells cells, int x, int y, int z) {
        if (resting > 0) {
            boolean strayed = Math.abs(x - cornerX - WIDE / 2) > STRAY || Math.abs(z - cornerZ - LONG / 2) > STRAY
                    || Math.abs(y - cornerY - HIGH / 2) > STRAY_UP;
            resting = strayed ? 0 : resting - 1;
            if (resting > 0) {
                return false;
            }
        }
        if (read == 0) {
            readX = x - WIDE / 2;
            readY = y - HIGH / 2;
            readZ = z - LONG / 2;
        }
        if (read < CELLS) {
            int until = Math.min(CELLS, read + LOOKS);
            for (int i = read; i < until; i++) {
                kind[i] = (byte) cells.at(readX + i % WIDE, readY + i / UP, readZ + i / WIDE % LONG);
            }
            read = until;
            return false;
        }
        if (passes == 0) {
            clearLines();
            for (int i = 0; i < CELLS; i++) {
                float light = outside(i) ? 1 : 0;
                fromAhead[i] = light;
                fromAbeam[i] = light;
            }
        }
        if (passes < PASSES) {
            for (int i = 0; i < PASSES_A_STEP; i++) {
                spread(passes++);
            }
            return false;
        }
        finish();
        read = 0;
        passes = 0;
        resting = REST;
        return true;
    }

    /** Marks, for every open cell, the directions in which nothing stands between it and the box's edge. */
    private void clearLines() {
        Arrays.fill(lines, (byte) 0);
        for (int y = 0; y < HIGH; y++) {
            for (int z = 0; z < LONG; z++) {
                for (int x = 0; x < WIDE; x++) {
                    int i = x + z * ALONG + y * UP;
                    line(i, x == 0, -ACROSS, 0);
                    line(i, z == 0, -ALONG, 1);
                    line(i, y == 0, -UP, 2);
                    int j = CELLS - 1 - i;
                    line(j, x == 0, ACROSS, 3);
                    line(j, z == 0, ALONG, 4);
                    line(j, y == 0, UP, 5);
                }
            }
        }
    }

    private void line(int i, boolean edge, int back, int bit) {
        if (kind[i] == OPEN && (edge || (lines[i + back] >> bit & 1) != 0)) {
            lines[i] |= (byte) (1 << bit);
        }
    }

    private boolean outside(int i) {
        return Integer.bitCount(lines[i] & 63) >= CLEAR_LINES;
    }

    /** One pass over every open cell inside her, every other one from the far end, so that light runs both ways. */
    private void spread(int pass) {
        boolean back = (pass & 1) == 0;
        for (int n = 0; n < CELLS; n++) {
            int i = back ? CELLS - 1 - n : n;
            if (kind[i] != OPEN || outside(i)) {
                continue;
            }
            int x = i % WIDE;
            int z = i / WIDE % LONG;
            int y = i / UP;
            float mine = fromAhead[i];
            float ahead = z == LONG - 1 ? mine : flow(fromAhead, i + ALONG, mine, 1);
            float aside = (x == 0 ? mine : flow(fromAhead, i - ACROSS, mine, .35f))
                    + (x == WIDE - 1 ? mine : flow(fromAhead, i + ACROSS, mine, .35f))
                    + (y == 0 ? mine : flow(fromAhead, i - UP, mine, .35f))
                    + (y == HIGH - 1 ? mine : flow(fromAhead, i + UP, mine, .35f));
            float behind = z == 0 ? mine : flow(fromAhead, i - ALONG, mine, 0);
            fromAhead[i] = KEEP * (.52f * ahead + .11f * aside + .04f * behind);

            mine = fromAbeam[i];
            float round = (x == 0 ? mine : flow(fromAbeam, i - ACROSS, mine, 1))
                    + (x == WIDE - 1 ? mine : flow(fromAbeam, i + ACROSS, mine, 1))
                    + (y == 0 ? mine : flow(fromAbeam, i - UP, mine, 1))
                    + (y == HIGH - 1 ? mine : flow(fromAbeam, i + UP, mine, 1));
            float ends = (z == LONG - 1 ? mine : flow(fromAbeam, i + ALONG, mine, .25f))
                    + (z == 0 ? mine : flow(fromAbeam, i - ALONG, mine, 1));
            // The brightest neighbour counts for more than the rest: light runs in a line, not like heat.
            float most = Math.max(side(i, x > 0, -ACROSS), side(i, x < WIDE - 1, ACROSS));
            fromAbeam[i] = KEEP * (.55f * (round + ends) / 6 + .42f * most);
        }
    }

    /** What comes from a neighbour: its light, a share of it straight from outside, some of our own off a wall. */
    private float flow(float[] light, int from, float mine, float straightIn) {
        if (kind[from] == SCREEN && light == fromAhead) {
            return GLASS * straightIn;
        }
        if (kind[from] != OPEN) {
            return WALL * mine;
        }
        return outside(from) ? straightIn : light[from];
    }

    private float side(int i, boolean there, int step) {
        return there && kind[i + step] == OPEN ? fromAbeam[i + step] : 0;
    }

    /** Lights what stands in the way from the darkest air beside it, then packs the whole for the graphics card. */
    private void finish() {
        cornerX = readX;
        cornerY = readY;
        cornerZ = readZ;
        ready = true;
        for (int y = 0; y < HIGH; y++) {
            for (int z = 0; z < LONG; z++) {
                int to = (y / FLOORS_ACROSS * LONG + z) * ATLAS_WIDE + y % FLOORS_ACROSS * WIDE;
                for (int x = 0; x < WIDE; x++) {
                    int i = x + z * ALONG + y * UP;
                    float ahead = fromAhead[i];
                    float abeam = fromAbeam[i];
                    if (kind[i] == PARTIAL) {
                        ahead = beside(fromAhead, i, x, y, z);
                        abeam = beside(fromAbeam, i, x, y, z);
                    }
                    atlas[to + x] = 0xFF000000 | (outside(i) ? 255 : 0) << 16 | packed(abeam) << 8 | packed(ahead);
                }
            }
        }
    }

    /** A door between a dark room and the open is dark: the least of what lies beside it, not the most. */
    private float beside(float[] light, int i, int x, int y, int z) {
        float least = 2;
        least = x == 0 || kind[i - ACROSS] != OPEN ? least : Math.min(least, light[i - ACROSS]);
        least = x == WIDE - 1 || kind[i + ACROSS] != OPEN ? least : Math.min(least, light[i + ACROSS]);
        least = z == 0 || kind[i - ALONG] != OPEN ? least : Math.min(least, light[i - ALONG]);
        least = z == LONG - 1 || kind[i + ALONG] != OPEN ? least : Math.min(least, light[i + ALONG]);
        least = y == 0 || kind[i - UP] != OPEN ? least : Math.min(least, light[i - UP]);
        least = y == HIGH - 1 || kind[i + UP] != OPEN ? least : Math.min(least, light[i + UP]);
        return least > 1 ? 0 : least;
    }

    /** As a square root, so that the dim end is not a staircase. */
    private static int packed(float light) {
        return Math.round((float) Math.sqrt(Math.min(1, Math.max(0, light))) * 255);
    }

    /** @return whether there is a volume to read */
    public boolean ready() {
        return ready;
    }

    /** @return the finished volume's first cell, across */
    public int cornerX() {
        return cornerX;
    }

    /** @return the finished volume's lowest cell */
    public int cornerY() {
        return cornerY;
    }

    /** @return the finished volume's first cell, along her */
    public int cornerZ() {
        return cornerZ;
    }

    /** @return the finished volume, a colour a cell as the graphics card wants it (alpha, blue, green, red) */
    public int[] atlas() {
        return atlas;
    }

    /** @return how much light from ahead reaches a cell, 0 to 1 */
    public float ahead(int x, int y, int z) {
        float root = (cell(x, y, z) & 255) / 255f;
        return root * root;
    }

    /** @return how much light from abeam reaches a cell, 0 to 1 */
    public float abeam(int x, int y, int z) {
        float root = (cell(x, y, z) >>> 8 & 255) / 255f;
        return root * root;
    }

    /** @return whether a cell is outside her */
    public boolean outside(int x, int y, int z) {
        return (cell(x, y, z) >>> 16 & 255) != 0;
    }

    private int cell(int x, int y, int z) {
        int right = x - cornerX;
        int up = y - cornerY;
        int along = z - cornerZ;
        if (!ready || right < 0 || right >= WIDE || up < 0 || up >= HIGH || along < 0 || along >= LONG) {
            return 0;
        }
        return atlas[(up / FLOORS_ACROSS * LONG + along) * ATLAS_WIDE + up % FLOORS_ACROSS * WIDE + right];
    }

    /** Lets the volume go: another ship, another world. */
    public void forget() {
        ready = false;
        read = 0;
        passes = 0;
        resting = 0;
    }
}
