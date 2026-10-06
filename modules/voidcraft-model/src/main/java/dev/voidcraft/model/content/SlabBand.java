package dev.voidcraft.model.content;

/**
 * The vertical extent in which block-built content can exist (ADR-0109 D4, D7).
 *
 * <p>{@code voidcraft:space} is 384 m tall, from {@code min_y} -64, although the sector lattice is
 * three dimensional. Every block-form class lives in this slab, so every region of one is a flat
 * horizontal disc in its plane, and a client can draw one exactly from a direction and an angle.
 * The values mirror {@code data/voidcraft/dimension_type/space.json}.
 */
public final class SlabBand {

    /** The lowest block {@code y} of the dimension. */
    public static final int MIN_Y = -64;

    /** The dimension's height in blocks. */
    public static final int HEIGHT = 384;

    /** One past the highest block {@code y}. */
    public static final int MAX_Y_EXCLUSIVE = MIN_Y + HEIGHT;

    /** The slab's middle: the plane every region's disc is drawn in. */
    public static final int CENTRE_Y = MIN_Y + HEIGHT / 2;

    /** The clear metres kept between an object's surface and the slab's top and bottom. */
    public static final int EDGE_MARGIN_METRES = 4;

    private SlabBand() {
    }
}
