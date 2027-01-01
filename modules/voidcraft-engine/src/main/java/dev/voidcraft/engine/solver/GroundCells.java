package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.body.CellGrid;
import dev.voidcraft.engine.body.CellSection;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.ground.GroundState;
import dev.voidcraft.model.space.BlockCell;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * The ground as one step sees it: the source, which is frozen for the step, with what crashes did to it since. The
 * source is asked for blocks of 4 x 4 x 4 cells, and only where a body comes near.
 */
final class GroundCells implements CellGrid {

    /**
     * What crashes did to one ground cell. The source may still show it as whole.
     *
     * @param others the columns of other bodies that worked on this same cell, without a second loss
     * @param by     the number of the body that did it last
     * @param packed how many cells right above it the same crash had broken or packed when it did this
     */
    record Damage(boolean gone, double wear, CellDepth depth, long by, int packed, Map<Long, Integer> others) {
        Damage {
            others = Map.copyOf(others);
        }

        Damage(boolean gone, double wear, CellDepth depth, long by, int packed) {
            this(gone, wear, depth, by, packed, Map.of());
        }

        boolean supports(Set<Long> bodies) {
            return bodies.contains(by) || !others.isEmpty() && !Collections.disjoint(bodies, others.keySet());
        }

        int column(Set<Long> bodies) {
            int height = bodies.contains(by) ? packed + 1 : 0;
            if (!others.isEmpty()) {
                for (var entry : others.entrySet()) {
                    if (bodies.contains(entry.getKey())) {
                        height = Math.max(height, entry.getValue() + 1);
                    }
                }
            }
            return height;
        }
    }

    private final GroundSource source;
    private final Materials materials;
    /** The numbers of the bodies that crash into it together. */
    private final Set<Long> group;
    private final Map<BlockCell, Damage> kept;
    private final Map<BlockCell, Damage> earlier;
    private final Map<BlockCell, Damage> changed = new HashMap<>();
    private final Map<Long, Part> parts = new HashMap<>();
    /** Whether only the cells nobody knows yet count, each as if it were solid. */
    private final boolean onlyUnknown;
    private boolean sawUnknown;
    private GroundCells unknown;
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

    /**
     * @param kept  what earlier steps did to the ground; it is only read here
     * @param group the numbers of the bodies that crash into it together
     */
    GroundCells(GroundSource source, Materials materials, Map<BlockCell, Damage> kept, Set<Long> group) {
        this(source, materials, kept, group, Map.of(), false);
    }

    /** Earlier writes in physical group order are read only by a retry. */
    GroundCells(GroundSource source, Materials materials, Map<BlockCell, Damage> kept, Set<Long> group,
            Map<BlockCell, Damage> earlier) {
        this(source, materials, kept, group, earlier, false);
    }

    private GroundCells(GroundSource source, Materials materials, Map<BlockCell, Damage> kept, Set<Long> group,
            Map<BlockCell, Damage> earlier, boolean onlyUnknown) {
        this.earlier = earlier;
        this.onlyUnknown = onlyUnknown;
        this.source = source;
        this.materials = materials;
        this.kept = kept;
        this.group = group;
    }

    /** Whether a cell nobody knows yet was seen near the bodies. */
    boolean sawUnknown() {
        return sawUnknown;
    }

    /** The cells nobody knows yet, and nothing else. */
    GroundCells unknown() {
        if (unknown == null) {
            unknown = new GroundCells(source, materials, Map.of(), Set.of(), Map.of(), true);
        }
        return unknown;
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
                    sawUnknown |= state == GroundState.UNKNOWN;
                    if (onlyUnknown && state == GroundState.UNKNOWN) {
                        part.cells.set(CellSection.index(x, y, z), 1, true);
                    }
                    if (onlyUnknown || state != GroundState.BREAKABLE && state != GroundState.RIGID) {
                        continue;
                    }
                    Damage damage = damage(new BlockCell(x, y, z));
                    if (damage == null || !damage.gone()) {
                        int material = source.material(x, y, z);
                        int index = CellSection.index(x, y, z);
                        part.cells.set(index, material, materials.table.row(material).touches());
                        if (damage != null) {
                            part.cells.damage(index, damage.wear(), damage.depth().packed());
                        }
                    }
                }
            }
        }
    }

    /** Whether any solid bit is set in an inclusive box clipped to a single section. */
    boolean hasSolid(int x0, int y0, int z0, int x1, int y1, int z1) {
        need(x0, y0, z0, x1, y1, z1);
        CellSection cells = section(x0 >> 4, y0 >> 4, z0 >> 4);
        int mask = ((1 << (x1 - x0 + 1)) - 1) << (x0 & 15);
        for (int y = y0; y <= y1; y++) {
            for (int z = z0; z <= z1; z++) {
                if ((cells.solid(CellSection.index(x0, y, z) >> 4) & mask) != 0) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether a cell is solid now. */
    boolean there(BlockCell cell) {
        need(cell.x(), cell.y(), cell.z(), cell.x(), cell.y(), cell.z());
        return solid(cell.x(), cell.y(), cell.z());
    }

    private Damage damage(BlockCell cell) {
        Damage now = changed.get(cell);
        return now != null ? now : before(cell);
    }

    /** What earlier steps did to a cell, or null. */
    Damage before(BlockCell cell) {
        Damage prior = earlier.isEmpty() ? null : earlier.get(cell);
        return prior != null ? prior : kept.get(cell);
    }

    boolean rigid(int x, int y, int z) {
        return source.state(x, y, z) == GroundState.RIGID;
    }

    /** How many cells right above a cell this group broke or packed. */
    int packed(int x, int y, int z) {
        Damage above = damage(new BlockCell(x, y + 1, z));
        return above == null ? 0 : above.column(group);
    }

    /**
     * What a cell holds. Rock holds the same whichever way it is pushed. Soil that is pushed down holds its row once,
     * and once more for each cell above it that this group packed into it, up to what rock holds. Both have to be torn
     * out to give way sideways. It takes soil or rubble on every side of soil and below it to do that. Where some of
     * it is missing soil only holds what its sides carry by shear.
     *
     * @param down   whether it is pushed within 45 degrees of straight down
     * @param packed how many cells above it are packed into it
     */
    Strength strength(int x, int y, int z, int row, boolean down, int packed) {
        Strength own = materials.strength[row];
        if (!soft(row)) {
            return own.bedded();
        }
        if (!down) {
            return own;
        }
        int sides = (full(x - 1, y, z) ? 1 : 0) + (full(x + 1, y, z) ? 1 : 0) + (full(x, y, z - 1) ? 1 : 0)
                + (full(x, y, z + 1) ? 1 : 0);
        boolean stands = full(x, y - 1, z);
        // A lone block that stands on something is not nothing: it takes what one side would carry.
        return sides == 4 && stands ? own.bedded().times(1.0 + packed, materials.rock.bedded())
                : own.hung(stands ? Math.max(1, sides) : sides);
    }

    /** Whether a block is soil, sand or the like: ground that holds less than rock. */
    boolean soft(int row) {
        return materials.push[row] < materials.rock.push();
    }

    /** Whether a cell is solid, or full of what this group broke there. */
    private boolean full(int x, int y, int z) {
        need(x, y, z, x, y, z);
        if (solid(x, y, z)) {
            return true;
        }
        Damage damage = damage(new BlockCell(x, y, z));
        return damage != null && damage.supports(group);
    }

    void damage(int x, int y, int z, double wear, int depth, long by) {
        CellSection cells = part(x >> 4, y >> 4, z >> 4).cells;
        int index = CellSection.index(x, y, z);
        cells.damage(index, wear, (byte) depth);
        // Record exactly what the section stores. Comparing the original double to a reloaded
        // float would report the same damage again even when a resting hull added no wear.
        BlockCell cell = new BlockCell(x, y, z);
        CellDepth dent = CellDepth.unpacked((byte) depth);
        Damage prior = before(cell);
        if (cells.wear(index) == (prior == null ? 0.0 : prior.wear())
                && dent.equals(prior == null ? CellDepth.NONE : prior.depth())) {
            changed.remove(cell);
        } else {
            record(cell, false, cells.wear(index), dent, by);
        }
    }

    void remove(int x, int y, int z, long by) {
        part(x >> 4, y >> 4, z >> 4).cells.set(CellSection.index(x, y, z), 0, false);
        record(new BlockCell(x, y, z), true, 1.0, CellDepth.NONE, by);
    }

    /** Only the final writer reports the cell. Earlier contributors still bear on their own packed column. */
    private void record(BlockCell cell, boolean gone, double wear, CellDepth depth, long by) {
        Damage prior = damage(cell);
        int height = packed(cell.x(), cell.y(), cell.z());
        Map<Long, Integer> others = prior == null ? Map.of() : prior.others();
        if (prior != null && prior.by() != by) {
            others = new HashMap<>(others);
            others.put(prior.by(), prior.packed());
            others.remove(by);
        }
        changed.put(cell, new Damage(gone, wear, depth, by, height, others));
    }

    /** What this step did to the ground. */
    Map<BlockCell, Damage> changed() {
        return changed;
    }
}
