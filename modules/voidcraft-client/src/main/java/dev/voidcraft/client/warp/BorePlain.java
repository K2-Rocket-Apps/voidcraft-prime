package dev.voidcraft.client.warp;

/**
 * Boreshot without its shader, for a shader pack or a card that refuses it: the same barrel of blocks round the ship,
 * with the same heights, rows and colours, as a bounded number of plain coloured quads. It has no gloss, no ore, no
 * cracks and no tracers.
 */
public final class BorePlain {

    /** The most quads one picture is made of. */
    public static final int MOST_QUADS = 1000;

    /** Where the quads go, in the order they are to be drawn: what lies behind comes first. */
    public interface Sink {

        /**
         * @param corners four corners, x right, y up, z ahead of the ship, in cells; only lent
         * @param colours four times red, green, blue, cover, 0 to 1, cover not multiplied in; only lent
         */
        void quad(float[] corners, float[] colours);
    }

    /** @param frame what the conductor says; @param to where the quads go; @return how many there were */
    public int build(WarpConductor.Frame frame, Sink to) {
        return 0;
    }
}
