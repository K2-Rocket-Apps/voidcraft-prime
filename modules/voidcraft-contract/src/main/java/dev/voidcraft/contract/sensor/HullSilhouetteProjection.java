package dev.voidcraft.contract.sensor;

import dev.voidcraft.model.sensor.ContactToken;
import java.util.BitSet;
import java.util.Objects;

/**
 * One contact's exterior shape, as one observer is told it (ADR-0134): an exterior-only voxel shell on a small grid
 * whose longest axis is the resolution the observer's scan earned, 16 cells at {@code BETTER} and 32 at {@code DEEP}.
 *
 * <p>Named by the observer's own contact token, like every per-observer fact (ADR-0031 D9). It carries no scale, no
 * position and no orientation: how big the contact is stays its size band's to say, where it is its estimate's, and
 * which way it points is not disclosed at all yet. The grid's axes are the contact's own (x across, y up, z along its
 * length); a client draws it pointing along the contact's believed course.
 *
 * @param contact the observer's token for the contact
 * @param sizeX cells across
 * @param sizeY cells up
 * @param sizeZ cells along
 * @param shell the shell cells, bit {@code (x * sizeY + y) * sizeZ + z}
 */
public record HullSilhouetteProjection(ContactToken contact, int sizeX, int sizeY, int sizeZ, BitSet shell) {

    /** The finest grid any observer is sent. */
    public static final int MAX_RESOLUTION = 32;

    public HullSilhouetteProjection {
        Objects.requireNonNull(contact, "contact");
        requireSize(sizeX, "sizeX");
        requireSize(sizeY, "sizeY");
        requireSize(sizeZ, "sizeZ");
        Objects.requireNonNull(shell, "shell");
        if (shell.length() > sizeX * sizeY * sizeZ) {
            throw new IllegalArgumentException("shell bit " + (shell.length() - 1) + " is outside the grid");
        }
        shell = (BitSet) shell.clone();
    }

    private static void requireSize(int size, String name) {
        if (size < 1 || size > MAX_RESOLUTION) {
            throw new IllegalArgumentException(name + " must be 1 to " + MAX_RESOLUTION + ": " + size);
        }
    }

    /** @return the shell, a copy */
    @Override
    public BitSet shell() {
        return (BitSet) shell.clone();
    }

    /** @return cells along the longest axis */
    public int resolution() {
        return Math.max(sizeX, Math.max(sizeY, sizeZ));
    }

    /**
     * @param x a cell
     * @param y a cell
     * @param z a cell
     * @return whether it is in the shell; false outside the grid
     */
    public boolean occupied(int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ) {
            return false;
        }
        return shell.get((x * sizeY + y) * sizeZ + z);
    }
}
