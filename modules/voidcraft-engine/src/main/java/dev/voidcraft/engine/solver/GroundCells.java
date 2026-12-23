package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.body.CellGrid;
import dev.voidcraft.engine.body.CellSection;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.ground.GroundState;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.model.space.BlockCell;
import java.util.HashMap;
import java.util.Map;

/**
 * The ground as one step sees it: the source, which is frozen for the step, with what crashes did to it since. The
 * source is asked for blocks of 4 x 4 x 4 cells, and only where a body comes near.
 */
final class GroundCells implements CellGrid {

    /**
     * What crashes did to one ground cell. The source may still show it as whole.
     *
     * @param by the number of the body that did it last
     */
    record Damage(boolean gone, double wear, CellDepth depth, long by) {
    }

    private final GroundSource source;
    private final MaterialTable table;
    private final Map<BlockCell, Damage> kept;
    private final Map<BlockCell, Damage> changed = new HashMap<>();
    private final Map<Long, Part> parts = new HashMap<>();
    private Part last;
    private int lastX = Integer.MIN_VALUE;
    private int lastY;
    private int lastZ;

    /** One section, filled block by block. */
    private static final class Part {

        final CellSection cells = CellSection.empty();
        /** One bit for each block of 4 x 4 x 4 cells the source was asked for. */
        long asked;
    }

    /** @param kept what earlier steps did to the ground; it is only read here */
    GroundCells(GroundSource source, MaterialTable table, Map<BlockCell, Damage> kept) {
        this.source = source;
        this.table = table;
        this.kept = kept;
    }

    /** Whether there can be anything solid in a section. */
    boolean maybe(int sectionX, int sectionY, int sectionZ) {
        return source.maybeSolid(sectionX, sectionY, sectionZ);
    }

    @Override
    public CellSection section(int sectionX, int sectionY, int sectionZ) {
        return part(sectionX, sectionY, sectionZ).cells;
    }

    private Part part(int sectionX, int sectionY, int sectionZ) {
        if (sectionX != lastX || sectionY != lastY || sectionZ != lastZ) {
            long key = (sectionX & 0x3FFFFFL) << 42 | (sectionZ & 0x3FFFFFL) << 20 | sectionY & 0xFFFFFL;
            last = parts.computeIfAbsent(key, missing -> new Part());
            lastX = sectionX;
            lastY = sectionY;
            lastZ = sectionZ;
        }
        return last;
    }

    /** Asks the source for every cell of this box, both corners included, that was not asked for yet. */
    @Override
    public void need(int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int y = y0 >> 2; y <= y1 >> 2; y++) {
            for (int z = z0 >> 2; z <= z1 >> 2; z++) {
                for (int x = x0 >> 2; x <= x1 >> 2; x++) {
                    Part part = part(x >> 2, y >> 2, z >> 2);
                    long bit = 1L << ((y & 3) << 4 | (z & 3) << 2 | x & 3);
                    if ((part.asked & bit) == 0) {
                        part.asked |= bit;
                        ask(part, x << 2, y << 2, z << 2);
                    }
                }
            }
        }
    }

    private void ask(Part part, int x0, int y0, int z0) {
        for (int y = y0; y < y0 + 4; y++) {
            for (int z = z0; z < z0 + 4; z++) {
                for (int x = x0; x < x0 + 4; x++) {
                    GroundState state = source.state(x, y, z);
                    if (state != GroundState.BREAKABLE && state != GroundState.RIGID) {
                        continue;
                    }
                    Damage damage = damage(new BlockCell(x, y, z));
                    if (damage == null || !damage.gone()) {
                        int material = source.material(x, y, z);
                        int index = CellSection.index(x, y, z);
                        part.cells.set(index, material, table.row(material).touches());
                        if (damage != null) {
                            part.cells.damage(index, damage.wear(), damage.depth().packed());
                        }
                    }
                }
            }
        }
    }

    /** Whether a cell is solid now. */
    boolean there(BlockCell cell) {
        need(cell.x(), cell.y(), cell.z(), cell.x(), cell.y(), cell.z());
        return solid(cell.x(), cell.y(), cell.z());
    }

    private Damage damage(BlockCell cell) {
        Damage now = changed.get(cell);
        return now != null ? now : kept.get(cell);
    }

    /** What earlier steps did to a cell, or null. */
    Damage before(BlockCell cell) {
        return kept.get(cell);
    }

    boolean rigid(int x, int y, int z) {
        return source.state(x, y, z) == GroundState.RIGID;
    }

    void damage(int x, int y, int z, double wear, int depth, long by) {
        part(x >> 4, y >> 4, z >> 4).cells.damage(CellSection.index(x, y, z), wear, (byte) depth);
        changed.put(new BlockCell(x, y, z), new Damage(false, wear, CellDepth.unpacked((byte) depth), by));
    }

    void remove(int x, int y, int z, long by) {
        part(x >> 4, y >> 4, z >> 4).cells.set(CellSection.index(x, y, z), 0, false);
        changed.put(new BlockCell(x, y, z), new Damage(true, 1.0, CellDepth.NONE, by));
    }

    /** What this step did to the ground. */
    Map<BlockCell, Damage> changed() {
        return changed;
    }
}
