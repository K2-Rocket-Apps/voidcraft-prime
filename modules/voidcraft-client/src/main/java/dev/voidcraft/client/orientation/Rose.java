package dev.voidcraft.client.orientation;

/**
 * One cell of the orientation rose, named by the block's own axes.
 *
 * <p>South is the top of the dialog because a ship's bow is {@code +Z} and the rose is drawn with
 * the bow up. East is the left cell because port is {@code +X}, the helmsman's left when she faces
 * the bow. On the ground the same cells are named by the compass, and the cells do not move.
 */
public enum Rose {
    /** {@code +Z}: bow, or south. Above the block. */
    SOUTH,
    /** {@code -Z}: stern, or north. Below the block. */
    NORTH,
    /** {@code +X}: port, or east. Left of the block. */
    EAST,
    /** {@code -X}: starboard, or west. Right of the block. */
    WEST,
    /** {@code +Y}: dorsal, or up. Above port. */
    UP,
    /** {@code -Y}: ventral, or down. Below port. */
    DOWN
}
