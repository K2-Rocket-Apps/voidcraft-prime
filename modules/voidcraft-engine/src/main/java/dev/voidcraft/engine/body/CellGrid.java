package dev.voidcraft.engine.body;

/** Something made of cells: a body, or the ground. */
public interface CellGrid {

    /** The section with this number (a cell's number divided by 16), or null when it has no cells. */
    CellSection section(int sectionX, int sectionY, int sectionZ);

    /** Says that the cells of this box will be asked for, both corners included. The ground reads its source then. */
    default void need(int x0, int y0, int z0, int x1, int y1, int z1) {
    }

    /** Whether a cell is there and can be touched. */
    default boolean solid(int x, int y, int z) {
        CellSection section = section(x >> 4, y >> 4, z >> 4);
        return section != null && (section.solid((y & 15) << 4 | z & 15) >> (x & 15) & 1) != 0;
    }

    /** The number of a cell's row in the material table, or 0 for an empty cell. */
    default int materialAt(int x, int y, int z) {
        CellSection section = section(x >> 4, y >> 4, z >> 4);
        return section == null ? 0 : section.material(CellSection.index(x, y, z));
    }

    /** The share of a cell's breaking work that is used up, 0 to 1. */
    default double wearAt(int x, int y, int z) {
        CellSection section = section(x >> 4, y >> 4, z >> 4);
        return section == null ? 0.0 : section.wear(CellSection.index(x, y, z));
    }

    /** Which face of a cell is pushed in and how far. */
    default CellDepth depthAt(int x, int y, int z) {
        CellSection section = section(x >> 4, y >> 4, z >> 4);
        return section == null ? CellDepth.NONE
                : CellDepth.unpacked((byte) section.depth(CellSection.index(x, y, z)));
    }
}
