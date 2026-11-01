package dev.voidcraft.model.appearance;

/**
 * A block's position inside its chunk column, packed into one int: x and z in the low byte, the world y above them.
 *
 * <p>The y keeps its sign, so every build height Minecraft allows (and the taller {@code voidcraft:space}) packs
 * without an offset.
 */
public final class ChunkCellKey {

    private ChunkCellKey() {
    }

    /**
     * @param x the block's world x (only its low four bits are kept)
     * @param y the block's world y
     * @param z the block's world z (only its low four bits are kept)
     * @return the packed key
     */
    public static int of(int x, int y, int z) {
        if (y < -(1 << 23) || y >= (1 << 23)) {
            throw new IllegalArgumentException("y " + y + " is out of range");
        }
        return (y << 8) | ((z & 15) << 4) | (x & 15);
    }

    /**
     * @param key a packed key
     * @return the x inside the chunk, 0..15
     */
    public static int localX(int key) {
        return key & 15;
    }

    /**
     * @param key a packed key
     * @return the z inside the chunk, 0..15
     */
    public static int localZ(int key) {
        return (key >> 4) & 15;
    }

    /**
     * @param key a packed key
     * @return the world y
     */
    public static int y(int key) {
        return key >> 8;
    }
}
