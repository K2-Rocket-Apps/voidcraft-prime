package dev.voidcraft.domain.farhull;

import dev.voidcraft.model.farhull.FarHullLevel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;

/**
 * Turns a sealed hull grid into up to three levels of greedy-merged outer surface (Issue #999). Pure, and runs on a
 * worker: it reads only the {@link FarHullGrid.Sealed} it is given, which no other thread writes.
 *
 * <p><b>Outer surface only.</b> A six-connected flood of empty cells from a one-cell border marks what is outside the
 * hull. A face is emitted only where a solid cell meets an outside cell, so a room, a corridor or a sealed void
 * produces nothing; an interior is never part of a level. An open hangar or a window gap that reaches inside is
 * outside, and the walls it shows are drawn, exactly as an eye from outside sees them.
 *
 * <p><b>Levels.</b> L0 is the grid; L1 and L2 halve it, a coarse cell solid when any of its eight children is. Its
 * light is a sample, as a grid cell's is ({@link FarHullGrid}): of the children an eye outside could see (solid, beside
 * an outside cell of their own level; all of them when none is), the one with the least sample key decides. It keeps
 * that key, so a coarse cell's key is the least of every block under it, and it is lit when that child is, with that
 * child's colour; otherwise its colour is the commonest unlit colour among those children. So the share of the outside
 * that glows stays about what it was at L0, level after level: rows of small windows thin out to scattered lit cells
 * rather than becoming a sheet, a solid glowing part stays lit, and a lamp behind the plating does not light a coarse
 * cell over it. A level over {@link FarHullLevel#MAX_QUADS} is left out, and the next coarser one serves.
 */
public final class FarHullMesher {

    private FarHullMesher() {
    }

    /**
     * @param grid the sealed grid
     * @return the levels that fit, finest first; empty when the grid holds nothing
     */
    public static List<FarHullLevel> mesh(FarHullGrid.Sealed grid) {
        Objects.requireNonNull(grid, "grid");
        List<FarHullLevel> levels = new ArrayList<>(3);
        if (grid.palette().length < 2 || grid.solidBlocks() == 0) {
            return levels;
        }
        int[] colours = Arrays.copyOfRange(grid.palette(), 1, grid.palette().length);
        byte[] cells = grid.cells();
        char[] keys = grid.keys();
        int sx = grid.sizeX();
        int sy = grid.sizeY();
        int sz = grid.sizeZ();
        for (int level = 0; level <= 2; level++) {
            checkInterrupted();
            float cellSize = grid.cellBlocks() * (float) (1 << level);
            BitSet outside = outside(cells, sx, sy, sz);
            int[] quads = surface(cells, outside, sx, sy, sz);
            if (quads != null) {
                levels.add(new FarHullLevel(level, grid.origin(), cellSize, sx, sy, sz, colours, quads));
            }
            if (level < 2) {
                int nx = (sx + 1) / 2;
                int ny = (sy + 1) / 2;
                int nz = (sz + 1) / 2;
                byte[] nextCells = new byte[nx * ny * nz];
                char[] nextKeys = new char[nextCells.length];
                halve(cells, keys, outside, sx, sy, sz, nx, ny, nz, grid.palette(), nextCells, nextKeys);
                cells = nextCells;
                keys = nextKeys;
                sx = nx;
                sy = ny;
                sz = nz;
            }
        }
        return levels;
    }

    private static void checkInterrupted() {
        if (Thread.currentThread().isInterrupted()) {
            throw new CancellationException("far hull meshing was cancelled");
        }
    }

    /** @return the quads of one level's outer surface, or null when they exceed the cap */
    static int[] surface(byte[] cells, int sx, int sy, int sz) {
        return surface(cells, outside(cells, sx, sy, sz), sx, sy, sz);
    }

    private static int[] surface(byte[] cells, BitSet outside, int sx, int sy, int sz) {
        int[] sizes = {sx, sy, sz};
        int py = sy + 2;
        int pz = sz + 2;
        int[] out = new int[256];
        int count = 0;
        int[] pos = new int[3];
        for (int face = 0; face < 6; face++) {
            int a = face / 2;
            int step = (face & 1) == 1 ? 1 : -1;
            int u = (a + 1) % 3;
            int v = (a + 2) % 3;
            int su = sizes[u];
            int sv = sizes[v];
            int[] mask = new int[su * sv];
            for (int c = 0; c < sizes[a]; c++) {
                checkInterrupted();
                boolean any = false;
                for (int i = 0; i < su; i++) {
                    for (int j = 0; j < sv; j++) {
                        pos[a] = c;
                        pos[u] = i;
                        pos[v] = j;
                        int colour = cells[(pos[0] * sy + pos[1]) * sz + pos[2]];
                        int value = 0;
                        if (colour != 0) {
                            pos[a] = c + step;
                            int padded = ((pos[0] + 1) * py + pos[1] + 1) * pz + pos[2] + 1;
                            if (outside.get(padded)) {
                                value = colour;
                                any = true;
                            }
                        }
                        mask[i * sv + j] = value;
                    }
                }
                if (!any) {
                    continue;
                }
                int plane = step > 0 ? c + 1 : c;
                for (int i = 0; i < su; i++) {
                    for (int j = 0; j < sv; j++) {
                        int colour = mask[i * sv + j];
                        if (colour == 0) {
                            continue;
                        }
                        int h = 1;
                        while (j + h < sv && mask[i * sv + j + h] == colour) {
                            h++;
                        }
                        int w = 1;
                        grow:
                        while (i + w < su) {
                            for (int k = 0; k < h; k++) {
                                if (mask[(i + w) * sv + j + k] != colour) {
                                    break grow;
                                }
                            }
                            w++;
                        }
                        for (int di = 0; di < w; di++) {
                            Arrays.fill(mask, (i + di) * sv + j, (i + di) * sv + j + h, 0);
                        }
                        if (count == FarHullLevel.MAX_QUADS) {
                            return null;
                        }
                        if (2 * count + 2 > out.length) {
                            out = Arrays.copyOf(out, out.length * 2);
                        }
                        out[2 * count] = FarHullLevel.packA(face, plane, i, j);
                        out[2 * count + 1] = FarHullLevel.packB(w, h, colour - 1);
                        count++;
                    }
                }
            }
        }
        return Arrays.copyOf(out, 2 * count);
    }

    /** @return the padded cells reachable from the border through empty cells */
    static BitSet outside(byte[] cells, int sx, int sy, int sz) {
        int px = sx + 2;
        int py = sy + 2;
        int pz = sz + 2;
        int volume = px * py * pz;
        BitSet seen = new BitSet(volume);
        int[] queue = new int[volume];
        int head = 0;
        int tail = 0;
        queue[tail++] = 0;
        seen.set(0);
        while (head < tail) {
            if ((head & 0xffff) == 0) {
                checkInterrupted();
            }
            int at = queue[head++];
            int x = at / (py * pz);
            int y = at / pz % py;
            int z = at % pz;
            for (int n = 0; n < 6; n++) {
                int nx = x + (n == 0 ? -1 : n == 1 ? 1 : 0);
                int ny = y + (n == 2 ? -1 : n == 3 ? 1 : 0);
                int nz = z + (n == 4 ? -1 : n == 5 ? 1 : 0);
                if (nx < 0 || ny < 0 || nz < 0 || nx >= px || ny >= py || nz >= pz) {
                    continue;
                }
                int next = (nx * py + ny) * pz + nz;
                if (seen.get(next)) {
                    continue;
                }
                boolean inside = nx >= 1 && ny >= 1 && nz >= 1 && nx <= sx && ny <= sy && nz <= sz;
                if (inside && cells[((nx - 1) * sy + ny - 1) * sz + nz - 1] != 0) {
                    continue;
                }
                seen.set(next);
                queue[tail++] = next;
            }
        }
        return seen;
    }

    /**
     * One level coarser: a cell is solid when any child is, and is decided by the least-keyed child an eye outside
     * could see (see the class comment).
     *
     * @param outside this level's padded outside cells, from {@link #outside}
     */
    static void halve(byte[] cells, char[] keys, BitSet outside, int sx, int sy, int sz, int nx, int ny, int nz,
            int[] palette, byte[] nextCells, char[] nextKeys) {
        int py = sy + 2;
        int pz = sz + 2;
        int[] colour = new int[8];
        int[] key = new int[8];
        boolean[] seen = new boolean[8];
        for (int x = 0; x < nx; x++) {
            checkInterrupted();
            for (int y = 0; y < ny; y++) {
                for (int z = 0; z < nz; z++) {
                    int n = 0;
                    boolean anySeen = false;
                    for (int dx = 0; dx < 2; dx++) {
                        for (int dy = 0; dy < 2; dy++) {
                            for (int dz = 0; dz < 2; dz++) {
                                int cx = 2 * x + dx;
                                int cy = 2 * y + dy;
                                int cz = 2 * z + dz;
                                if (cx >= sx || cy >= sy || cz >= sz) {
                                    continue;
                                }
                                int at = (cx * sy + cy) * sz + cz;
                                if (cells[at] == 0) {
                                    continue;
                                }
                                colour[n] = cells[at];
                                key[n] = keys[at];
                                seen[n] = seenFromOutside(outside, cx, cy, cz, py, pz);
                                anySeen |= seen[n];
                                n++;
                            }
                        }
                    }
                    if (n == 0) {
                        continue;
                    }
                    int best = -1;
                    for (int i = 0; i < n; i++) {
                        if (anySeen && !seen[i]) {
                            continue;
                        }
                        if (best < 0 || key[i] < key[best] || key[i] == key[best] && colour[i] > colour[best]) {
                            best = i;
                        }
                    }
                    int chosen = colour[best];
                    if ((palette[chosen] & FarHullLevel.LIT) == 0) {
                        chosen = commonestUnlit(colour, seen, n, anySeen, palette);
                    }
                    int parent = (x * ny + y) * nz + z;
                    nextCells[parent] = (byte) chosen;
                    nextKeys[parent] = (char) key[best];
                }
            }
        }
    }

    /** @return whether a solid cell touches an outside cell of its own level */
    private static boolean seenFromOutside(BitSet outside, int x, int y, int z, int py, int pz) {
        int px = x + 1;
        int qy = y + 1;
        int qz = z + 1;
        return outside.get(((px - 1) * py + qy) * pz + qz) || outside.get(((px + 1) * py + qy) * pz + qz)
                || outside.get((px * py + qy - 1) * pz + qz) || outside.get((px * py + qy + 1) * pz + qz)
                || outside.get((px * py + qy) * pz + qz - 1) || outside.get((px * py + qy) * pz + qz + 1);
    }

    /** @return the commonest unlit colour among the candidate children, the lower index on a tie */
    private static int commonestUnlit(int[] colour, boolean[] seen, int n, boolean anySeen, int[] palette) {
        int best = 0;
        int bestCount = 0;
        for (int i = 0; i < n; i++) {
            if (anySeen && !seen[i] || (palette[colour[i]] & FarHullLevel.LIT) != 0) {
                continue;
            }
            int count = 0;
            for (int j = 0; j < n; j++) {
                if (colour[j] == colour[i] && (!anySeen || seen[j])) {
                    count++;
                }
            }
            if (count > bestCount || count == bestCount && colour[i] < best) {
                best = colour[i];
                bestCount = count;
            }
        }
        return best;
    }
}
