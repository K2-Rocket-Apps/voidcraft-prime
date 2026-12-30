package dev.voidcraft.contract.sensor;

import dev.voidcraft.model.sensor.ContactToken;
import java.util.BitSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One contact's exterior shape, as one observer is told it (ADR-0134): an exterior-only voxel shell on a small grid
 * whose longest axis is the resolution the observer's scan earned, 16 at BETTER, 32 at DEEP or a bounded Tactical exterior.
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
 * @param markers normalised positions only for subsystem cells already disclosed in the same DEEP report
 * @param shell the shell cells, bit {@code (x * sizeY + y) * sizeZ + z}
 */
public record HullSilhouetteProjection(ContactToken contact, int sizeX, int sizeY, int sizeZ, BitSet shell,
        List<Marker> markers) {

    /** A DEEP report holds at most sixteen exact subsystem cells. */
    public static final int MAX_MARKERS = 16;

    /** A disclosed model cell and its centre in the shell mesh, where the longest side spans two units. */
    public record Marker(int cellX, int cellY, int cellZ, float x, float y, float z) {
        public Marker {
            if (!(Math.abs(x) <= 1 && Math.abs(y) <= 1 && Math.abs(z) <= 1)) {
                throw new IllegalArgumentException("marker is outside the shell grid");
            }
        }

        private boolean matches(long x, long y, long z) {
            return cellX == x && cellY == y && cellZ == z;
        }
    }

    public HullSilhouetteProjection(ContactToken contact, int sizeX, int sizeY, int sizeZ, BitSet shell) {
        this(contact, sizeX, sizeY, sizeZ, shell, List.of());
    }

    /** Look up a cell from the current report. A delayed shell cannot silently reuse an inventory index. */
    public Optional<Marker> marker(long x, long y, long z) {
        return markers.stream().filter(point -> point.matches(x, y, z)).findFirst();
    }

    /** The finest grid any observer is sent. */
    public static final int MAX_RESOLUTION = 100;
    public static final int MAX_DETAIL_CELLS = 160_000;

    static void requireGrid(int x, int y, int z) {
        requireSize(x, "sizeX");
        requireSize(y, "sizeY");
        requireSize(z, "sizeZ");
        int longest = Math.max(x, Math.max(y, z));
        if (longest > 32 && (longest != MAX_RESOLUTION || x * y * z > MAX_DETAIL_CELLS)) {
            throw new IllegalArgumentException("invalid tactical exterior grid");
        }
    }

    public HullSilhouetteProjection {
        Objects.requireNonNull(contact, "contact");
        requireGrid(sizeX, sizeY, sizeZ);
        Objects.requireNonNull(shell, "shell");
        if (shell.length() > sizeX * sizeY * sizeZ) {
            throw new IllegalArgumentException("shell bit " + (shell.length() - 1) + " is outside the grid");
        }
        shell = (BitSet) shell.clone();
        if (markers.size() > MAX_MARKERS) {
            throw new IllegalArgumentException("too many shell markers");
        }
        markers = List.copyOf(markers);
        for (int i = 0; i < markers.size(); i++) {
            Marker point = markers.get(i);
            for (int j = 0; j < i; j++) {
                if (markers.get(j).matches(point.cellX(), point.cellY(), point.cellZ())) {
                    throw new IllegalArgumentException("duplicate marker cell");
                }
            }
        }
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
