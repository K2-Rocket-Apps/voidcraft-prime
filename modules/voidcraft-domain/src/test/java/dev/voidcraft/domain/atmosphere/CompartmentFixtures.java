package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.CellWrite;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic layout builders for the canonical and pathological fixtures Issue #27 names.
 *
 * <p>Every method returns plain writes so the same layout can drive the grid, any engine, and
 * the oracle. Interiors are never written: air is the default, which is exactly the semantics
 * under test.
 */
final class CompartmentFixtures {

    private CompartmentFixtures() {
    }

    /**
     * The shell of a box: walls stored, interior left as air.
     *
     * @param min the outer box's minimum cell
     * @param sx outer size along x, at least 3
     * @param sy outer size along y, at least 3
     * @param sz outer size along z, at least 3
     * @param wall the wall state
     * @return the wall writes
     */
    static List<CellWrite> hollowBox(BlockCell min, int sx, int sy, int sz, CellState wall) {
        if (sx < 3 || sy < 3 || sz < 3) {
            throw new IllegalArgumentException("a hollow box needs outer size 3");
        }
        List<CellWrite> writes = new ArrayList<>();
        for (int x = 0; x < sx; x++) {
            for (int y = 0; y < sy; y++) {
                for (int z = 0; z < sz; z++) {
                    boolean shell = x == 0 || x == sx - 1
                            || y == 0 || y == sy - 1
                            || z == 0 || z == sz - 1;
                    if (shell) {
                        writes.add(new CellWrite(min.offset(x, y, z), wall));
                    }
                }
            }
        }
        return writes;
    }

    /**
     * A corridor: a hollow box of 4x4 cross-section.
     *
     * @param min the outer box's minimum cell
     * @param length outer length along x
     * @return the wall writes
     */
    static List<CellWrite> longCorridor(BlockCell min, int length) {
        return hollowBox(min, length, 4, 4, CellState.SOLID);
    }

    /**
     * A lattice of rooms separated by single-thickness walls, one closed door centred in every
     * internal wall. With pitch 4 each room's interior is 3x3x3.
     *
     * @param min the lattice's minimum cell
     * @param nx rooms along x
     * @param ny rooms along y
     * @param nz rooms along z
     * @return the writes
     */
    static List<CellWrite> roomGrid(BlockCell min, int nx, int ny, int nz) {
        int pitch = 4;
        int sx = nx * pitch + 1;
        int sy = ny * pitch + 1;
        int sz = nz * pitch + 1;
        List<CellWrite> writes = new ArrayList<>();
        for (int x = 0; x < sx; x++) {
            for (int y = 0; y < sy; y++) {
                for (int z = 0; z < sz; z++) {
                    boolean wall = x % pitch == 0 || y % pitch == 0 || z % pitch == 0;
                    if (wall) {
                        writes.add(new CellWrite(min.offset(x, y, z), CellState.SOLID));
                    }
                }
            }
        }
        int centre = pitch / 2;
        for (int i = 1; i < nx; i++) {
            for (int j = 0; j < ny; j++) {
                for (int k = 0; k < nz; k++) {
                    writes.add(new CellWrite(
                            min.offset(i * pitch, j * pitch + centre, k * pitch + centre),
                            CellState.DOOR_CLOSED));
                }
            }
        }
        for (int i = 0; i < nx; i++) {
            for (int j = 1; j < ny; j++) {
                for (int k = 0; k < nz; k++) {
                    writes.add(new CellWrite(
                            min.offset(i * pitch + centre, j * pitch, k * pitch + centre),
                            CellState.DOOR_CLOSED));
                }
            }
        }
        for (int i = 0; i < nx; i++) {
            for (int j = 0; j < ny; j++) {
                for (int k = 1; k < nz; k++) {
                    writes.add(new CellWrite(
                            min.offset(i * pitch + centre, j * pitch + centre, k * pitch),
                            CellState.DOOR_CLOSED));
                }
            }
        }
        return writes;
    }

    /**
     * Concentric hollow shells: nested cavities with no connections at all.
     *
     * @param min the outermost box's minimum cell
     * @param layers shells, at least one
     * @return the writes
     */
    static List<CellWrite> nestedShells(BlockCell min, int layers) {
        List<CellWrite> writes = new ArrayList<>();
        int size = layers * 4 + 3;
        for (int layer = 0; layer < layers; layer++) {
            int offset = layer * 2;
            writes.addAll(hollowBox(
                    min.offset(offset, offset, offset),
                    size - 4 * layer, size - 4 * layer, size - 4 * layer,
                    CellState.SOLID));
        }
        return writes;
    }

    /**
     * A sealed hull whose interior is a 3D checkerboard: every air cell is isolated, which is the
     * many-tiny-compartments stress shape.
     *
     * @param min the outer box's minimum cell
     * @param size outer edge length, at least 5 and odd so the pattern seals
     * @return the writes
     */
    static List<CellWrite> checkerboard(BlockCell min, int size) {
        if (size < 5 || size % 2 == 0) {
            throw new IllegalArgumentException("checkerboard size must be odd and at least 5");
        }
        List<CellWrite> writes = new ArrayList<>();
        for (int x = 0; x < size; x++) {
            for (int y = 0; y < size; y++) {
                for (int z = 0; z < size; z++) {
                    boolean shell = x == 0 || x == size - 1
                            || y == 0 || y == size - 1
                            || z == 0 || z == size - 1;
                    boolean solid = shell || (x + y + z) % 2 == 0;
                    if (solid) {
                        writes.add(new CellWrite(min.offset(x, y, z), CellState.SOLID));
                    }
                }
            }
        }
        return writes;
    }

    /**
     * How many isolated air cells {@link #checkerboard(BlockCell, int)} leaves.
     *
     * @param size the outer edge length
     * @return the expected compartment count
     */
    static int checkerboardCompartments(int size) {
        int count = 0;
        for (int x = 1; x < size - 1; x++) {
            for (int y = 1; y < size - 1; y++) {
                for (int z = 1; z < size - 1; z++) {
                    if ((x + y + z) % 2 != 0) {
                        count++;
                    }
                }
            }
        }
        return count;
    }
}
