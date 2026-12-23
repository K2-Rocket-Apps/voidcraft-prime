package dev.voidcraft.engine.body;

/**
 * 16 x 16 x 16 cells of one body. A cell with material 0 is empty. The arrays for wear and depth are only made when a
 * cell of the section is first damaged, so a whole hull costs two bytes a cell.
 */
final class CellSection {

    static final int CELLS = 16 * 16 * 16;

    final short[] material;
    float[] wear;
    byte[] depth;
    int count;

    CellSection() {
        this.material = new short[CELLS];
    }

    private CellSection(CellSection from) {
        this.material = from.material.clone();
        this.wear = from.wear == null ? null : from.wear.clone();
        this.depth = from.depth == null ? null : from.depth.clone();
        this.count = from.count;
    }

    CellSection copy() {
        return new CellSection(this);
    }

    /** The place of a cell in its section: y first, then z, then x. This is also the order cells are worked in. */
    static int index(int x, int y, int z) {
        return (y & 15) << 8 | (z & 15) << 4 | x & 15;
    }

    /** The number of the section that holds a cell. A cell number may be anything from -1,048,576 to 1,048,575. */
    static long key(int x, int y, int z) {
        return keyPart(y) << 34 | keyPart(z) << 17 | keyPart(x);
    }

    private static long keyPart(int cell) {
        int section = (cell >> 4) + (1 << 16);
        if (section < 0 || section >= 1 << 17) {
            throw new IllegalArgumentException("cell number " + cell + " is out of range");
        }
        return section;
    }

    static int firstX(long key) {
        return ((int) (key & 0x1FFFF) - (1 << 16)) << 4;
    }

    static int firstZ(long key) {
        return ((int) (key >> 17 & 0x1FFFF) - (1 << 16)) << 4;
    }

    static int firstY(long key) {
        return ((int) (key >> 34) - (1 << 16)) << 4;
    }

    void put(int index, int row) {
        if (material[index] == 0) {
            count++;
        }
        material[index] = (short) row;
        if (wear != null) {
            wear[index] = 0.0f;
            depth[index] = 0;
        }
    }

    void clear(int index) {
        material[index] = 0;
        count--;
        if (wear != null) {
            wear[index] = 0.0f;
            depth[index] = 0;
        }
    }

    void damage(int index, float newWear, byte newDepth) {
        if (wear == null) {
            wear = new float[CELLS];
            depth = new byte[CELLS];
        }
        wear[index] = newWear;
        depth[index] = newDepth;
    }
}
