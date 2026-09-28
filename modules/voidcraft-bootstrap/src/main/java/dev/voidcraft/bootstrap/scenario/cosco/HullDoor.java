package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;

/**
 * A large door in the hull — the shuttle bay's, a hangar's: a field of blast doors set into the skin
 * over an opening, with the shell behind them cut away so the doors open straight onto the space
 * inside.
 *
 * <p>Along each line through the opening the outermost hull cell becomes a door, and the shell cells
 * behind it are cleared up to the interior — but only cells none of whose faces touch open space, so
 * however the hull curves the doors remain the only thing between the bay and vacuum.
 */
final class HullDoor implements CoscoFeature {

    private final String name;
    private final List<BlockCell> doors = new ArrayList<>();
    private final List<BlockCell> cleared = new ArrayList<>();
    private final BlockRegion box;

    /**
     * A door.
     *
     * @param layout the plan, for probing the hull
     * @param name its name
     * @param out the way out through it
     * @param a0 the opening's first cell across (x for a door facing north or south, else z)
     * @param a1 its last cell across
     * @param y0 its lowest row
     * @param y1 its highest row
     * @param start where each probe starts, outside the hull (z, or x)
     */
    HullDoor(CoscoLayout layout, String name, BlockFacing out, int a0, int a1, int y0, int y1, int start) {
        this.name = name;
        boolean acrossX = out.stepZ() != 0;
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (int a = Math.min(a0, a1); a <= Math.max(a0, a1); a++) {
            for (int y = y0; y <= y1; y++) {
                BlockCell cell = acrossX ? new BlockCell(a, y, start) : new BlockCell(start, y, a);
                int guard = 0;
                while (!layout.inside(cell.x(), cell.y(), cell.z()) && guard++ < 64) {
                    cell = cell.offset(-out.stepX(), 0, -out.stepZ());
                }
                if (guard >= 64) {
                    continue;
                }
                doors.add(cell);
                BlockCell next = cell.offset(-out.stepX(), 0, -out.stepZ());
                while (layout.inside(next.x(), next.y(), next.z()) && !layout.interiorAt(next.x(), next.y(), next.z())
                        && !touchesOutside(layout, next)) {
                    cleared.add(next);
                    next = next.offset(-out.stepX(), 0, -out.stepZ());
                }
                for (BlockCell c : List.of(cell, next)) {
                    minX = Math.min(minX, c.x());
                    minY = Math.min(minY, c.y());
                    minZ = Math.min(minZ, c.z());
                    maxX = Math.max(maxX, c.x());
                    maxY = Math.max(maxY, c.y());
                    maxZ = Math.max(maxZ, c.z());
                }
            }
        }
        if (doors.isEmpty()) {
            throw new IllegalStateException(name + ": no hull to set a door in");
        }
        this.box = BlockRegion.between(new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ));
    }

    private static boolean touchesOutside(CoscoLayout layout, BlockCell cell) {
        for (BlockFacing f : BlockFacing.values()) {
            if (!layout.inside(cell.x() + f.stepX(), cell.y() + f.stepY(), cell.z() + f.stepZ())) {
                return true;
            }
        }
        return false;
    }

    String name() {
        return name;
    }

    List<BlockCell> doors() {
        return doors;
    }

    @Override
    public BlockRegion box() {
        return box;
    }

    @Override
    public Phase phase() {
        return Phase.HULL;
    }

    @Override
    public void paint(SectionCanvas c) {
        if (!c.meets(box)) {
            return;
        }
        for (BlockCell cell : doors) {
            if (c.contains(cell.x(), cell.y(), cell.z())) {
                c.set(cell.x(), cell.y(), cell.z(), CoscoBlocks.Block.BLAST_DOOR);
                c.mark(cell.x(), cell.y(), cell.z(), SectionCanvas.MARK_EXEMPT);
            }
        }
        for (BlockCell cell : cleared) {
            if (c.contains(cell.x(), cell.y(), cell.z())) {
                c.clear(cell.x(), cell.y(), cell.z());
                c.mark(cell.x(), cell.y(), cell.z(), SectionCanvas.MARK_EXEMPT);
            }
        }
    }
}
