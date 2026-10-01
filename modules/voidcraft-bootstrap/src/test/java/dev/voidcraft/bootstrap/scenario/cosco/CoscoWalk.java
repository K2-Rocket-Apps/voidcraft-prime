package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.model.space.BlockCell;
import java.util.Arrays;

/**
 * Where a normal player can walk in the generated Cosco, found by searching the blocks themselves.
 *
 * <p>A player stands in a cell when it and the cell above are passable and the cell below is not. Air,
 * doors (they open), carpets and flowers are passable; everything else is solid, stairs and slabs
 * included — they are what a player stands on as they climb. From a standing cell a player can walk to
 * a face neighbour at the same height; step up one block onto a solid block, which needs clear air over
 * both cells, as a stair or a jump does; or walk off an edge and fall up to three blocks. There are no
 * ladders and no lifts: a place is reachable only on foot.
 */
final class CoscoWalk {

    private final CoscoRaster raster;
    private final long[] visited;
    private int[] queue = new int[1 << 20];
    private int reached;

    CoscoWalk(CoscoRaster raster) {
        this.raster = raster;
        this.visited = new long[(raster.sizeX * raster.sizeY * raster.sizeZ >>> 6) + 1];
    }

    static boolean passable(CoscoBlocks.Block block) {
        if (block == null) {
            return true;
        }
        return switch (block.role()) {
            case DOOR, COVERING, PLANT -> true;
            default -> false;
        };
    }

    boolean passableAt(int x, int y, int z) {
        return passable(raster.at(x, y, z));
    }

    boolean solidAt(int x, int y, int z) {
        CoscoBlocks.Block block = raster.at(x, y, z);
        return block != null && !passable(block);
    }

    boolean standable(int x, int y, int z) {
        return raster.inGrid(x, y, z) && raster.inGrid(x, y + 1, z) && passableAt(x, y, z)
                && passableAt(x, y + 1, z) && solidAt(x, y - 1, z);
    }

    boolean standable(BlockCell cell) {
        return standable(cell.x(), cell.y(), cell.z());
    }

    private boolean seen(int index) {
        return (visited[index >>> 6] & (1L << index)) != 0;
    }

    private void mark(int index) {
        visited[index >>> 6] |= 1L << index;
    }

    /**
     * Walks from standing cells outward and records everywhere reachable.
     *
     * @param seeds where the walk starts; each must be standable
     * @return how many standing cells were reached
     */
    int walkFrom(BlockCell... seeds) {
        Arrays.fill(visited, 0L);
        int head = 0;
        int tail = 0;
        for (BlockCell seed : seeds) {
            if (!standable(seed)) {
                throw new IllegalArgumentException("a walk cannot start at " + seed + ": nowhere to stand");
            }
            int i = raster.index(seed.x(), seed.y(), seed.z());
            if (!seen(i)) {
                mark(i);
                queue = push(queue, tail++, i);
            }
        }
        int sizeZ = raster.sizeZ;
        int sizeY = raster.sizeY;
        int[][] steps = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (head < tail) {
            int i = queue[head++];
            int z = i % sizeZ + raster.minZ;
            int rest = i / sizeZ;
            int y = rest % sizeY + raster.minY;
            int x = rest / sizeY + raster.minX;
            for (int[] s : steps) {
                int nx = x + s[0];
                int nz = z + s[1];
                // Level.
                if (standable(nx, y, nz)) {
                    tail = visit(nx, y, nz, tail);
                    continue;
                }
                // Up a step: a solid block ahead at the feet, clear air above it and over the player.
                if (solidAt(nx, y, nz) && passableAt(nx, y + 1, nz) && passableAt(nx, y + 2, nz)
                        && passableAt(x, y + 2, z)) {
                    tail = visit(nx, y + 1, nz, tail);
                    continue;
                }
                // Off an edge: fall up to three blocks through clear air.
                if (passableAt(nx, y, nz) && passableAt(nx, y + 1, nz)) {
                    for (int drop = 1; drop <= 3; drop++) {
                        if (!passableAt(nx, y - drop, nz)) {
                            break;
                        }
                        if (solidAt(nx, y - drop - 1, nz)) {
                            tail = visit(nx, y - drop, nz, tail);
                            break;
                        }
                    }
                }
            }
        }
        reached = tail;
        return tail;
    }

    private int visit(int x, int y, int z, int tail) {
        if (!raster.inGrid(x, y, z)) {
            return tail;
        }
        int i = raster.index(x, y, z);
        if (seen(i)) {
            return tail;
        }
        mark(i);
        queue = push(queue, tail, i);
        return tail + 1;
    }

    private static int[] push(int[] queue, int at, int value) {
        int[] q = queue;
        if (at >= q.length) {
            q = Arrays.copyOf(q, q.length * 2);
        }
        q[at] = value;
        return q;
    }

    /** @return whether the last walk reached a standing cell */
    boolean reached(BlockCell cell) {
        return raster.inGrid(cell.x(), cell.y(), cell.z()) && seen(raster.index(cell.x(), cell.y(), cell.z()));
    }

    /** @return how many standing cells the last walk reached */
    int reachedCount() {
        return reached;
    }

    /** @return every standing cell the last walk reached, for tests that measure over them */
    int[] reachedCells() {
        return Arrays.copyOf(queue, reached);
    }

    /** @return the cell a raster index names */
    BlockCell cellOf(int index) {
        int z = index % raster.sizeZ + raster.minZ;
        int rest = index / raster.sizeZ;
        int y = rest % raster.sizeY + raster.minY;
        int x = rest / raster.sizeY + raster.minX;
        return new BlockCell(x, y, z);
    }
}
