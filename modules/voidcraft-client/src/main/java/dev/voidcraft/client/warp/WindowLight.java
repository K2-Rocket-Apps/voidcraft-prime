package dev.voidcraft.client.warp;

/**
 * How much of what is outside each cell round the viewer sees (Boreshot): the bore's light comes in at her windows and
 * fades into her rooms.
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

    /** Her blocks, in her own cells. */
    @FunctionalInterface
    public interface Cells {

        /** @return {@link #SOLID}; {@link #OPEN} for air and glass; {@link #PARTIAL} for what is lit but in the way */
        int at(int x, int y, int z);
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
        return false;
    }

    /** @return whether there is a volume to read */
    public boolean ready() {
        return false;
    }

    /** @return the finished volume's first cell, across */
    public int cornerX() {
        return 0;
    }

    /** @return the finished volume's lowest cell */
    public int cornerY() {
        return 0;
    }

    /** @return the finished volume's first cell, along her */
    public int cornerZ() {
        return 0;
    }

    /** @return the finished volume, a colour a cell as the graphics card wants it (alpha, blue, green, red) */
    public int[] atlas() {
        return new int[0];
    }

    /** @return how much light from ahead reaches a cell, 0 to 1 */
    public float ahead(int x, int y, int z) {
        return 0;
    }

    /** @return how much light from abeam reaches a cell, 0 to 1 */
    public float abeam(int x, int y, int z) {
        return 0;
    }

    /** @return whether a cell is outside her */
    public boolean outside(int x, int y, int z) {
        return false;
    }

    /** Lets the volume go: another ship, another world. */
    public void forget() {
    }
}
