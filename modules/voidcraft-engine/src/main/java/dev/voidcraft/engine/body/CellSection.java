package dev.voidcraft.engine.body;

/**
 * 16 x 16 x 16 cells of one body or of the ground. A cell with material 0 is empty. The arrays for wear and depth are
 * only made when a cell of the section is first damaged, so a whole hull costs little more than two bytes a cell.
 *
 * <p>Several copies of a body may share a section. Only its owner may write to it; see {@link EngineBody#fork()}.
 */
public final class CellSection {

    /** How many cells a section has. */
    public static final int CELLS = 16 * 16 * 16;

    final short[] material;
    /** One bit for each cell that can be touched, a row along x at y and z in {@code solid[y << 4 | z]}. */
    private final char[] solid;
    private float[] wear;
    private byte[] depth;
    int count;
    Object owner;

    CellSection() {
        this.material = new short[CELLS];
        this.solid = new char[256];
    }

    private CellSection(CellSection from) {
        this.material = from.material.clone();
        this.solid = from.solid.clone();
        this.wear = from.wear == null ? null : from.wear.clone();
        this.depth = from.depth == null ? null : from.depth.clone();
        this.count = from.count;
    }

    /** A section without cells that belongs to nobody. */
    public static CellSection empty() {
        return new CellSection();
    }

    CellSection copy() {
        return new CellSection(this);
    }

    /** The place of a cell in its section: y first, then z, then x. This is also the order cells are worked in. */
    public static int index(int x, int y, int z) {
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

    /** The number of a cell's row in the material table, or 0. */
    public int material(int index) {
        return material[index] & 0xFFFF;
    }

    /** The cells of a row along x that can be touched, one bit each; the row is {@code y << 4 | z}. */
    public int solid(int row) {
        return solid[row];
    }

    /** The share of a cell's breaking work that is used up, 0 to 1. */
    public double wear(int index) {
        return wear == null ? 0.0 : wear[index];
    }

    /** How far a cell is pushed in, as {@link CellDepth#packed()} gives it. */
    public int depth(int index) {
        return depth == null ? 0 : depth[index];
    }

    void put(int index, int row, boolean touches) {
        if (material[index] == 0) {
            count++;
        }
        material[index] = (short) row;
        touch(index, touches);
        if (wear != null) {
            wear[index] = 0.0f;
            depth[index] = 0;
        }
    }

    void touch(int index, boolean touches) {
        int bit = 1 << (index & 15);
        solid[index >> 4] = (char) (touches ? solid[index >> 4] | bit : solid[index >> 4] & ~bit);
    }

    void clear(int index) {
        material[index] = 0;
        touch(index, false);
        count--;
        if (wear != null) {
            wear[index] = 0.0f;
            depth[index] = 0;
        }
    }

    /** Puts a cell in, or takes it away when the row is 0. */
    public void set(int index, int row, boolean touches) {
        if (row != 0) {
            put(index, row, touches);
        } else if (material[index] != 0) {
            clear(index);
        }
    }

    /** Sets both damage numbers of a cell that is there. */
    public void damage(int index, double newWear, byte newDepth) {
        if (wear == null) {
            wear = new float[CELLS];
            depth = new byte[CELLS];
        }
        wear[index] = (float) newWear;
        depth[index] = newDepth;
    }
}
