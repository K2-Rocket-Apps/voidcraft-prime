package dev.voidcraft.client.hullfield;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * One ship's exterior skin, as this client draws ADR-0148's effects on it: every face of her hull that meets the air
 * outside her, its block's map colour, and the emitters whose reach decides which of those faces polarization lights.
 *
 * <p>Built off the render thread from a {@link Snapshot} copied on it, and immutable once built. "Outside" is the air
 * a flood fill from the box around her reaches, so her rooms' walls and floors are not skin; a {@link Snapshot#sealed}
 * cell (a breach field) stops the fill as hull does, as the server's shell counts it, but is not skin itself, so a
 * sealed hole never lights up the room behind it.
 *
 * <p><b>Issue #600.</b> Every face of the hull is kept: there is no face cap that could stop a scan part-way along a
 * capital hull, so the skin is the whole exterior or (for a box larger than {@link #MAX_CELLS}) no skin at all.
 * Coverage and spread follow the server's own rule ({@code HullFieldSystem#reached}): a cell is lit by an emitter when
 * it lies within that emitter's {@linkplain Emitter#radius() reach} (centre to centre) and the emitter's front, which
 * moves at the server's spread speed, has passed {@link #distance(int, int) its distance} from the emitter's cell. So
 * what is drawn polarized is what the server counts covered and energised, no more and no less.
 */
public final class HullSkin {

    /** The largest box a skin is built for: the same bound as the server's block-resolution shell. */
    public static final long MAX_CELLS = 8_000_000L;

    /** A surface distance beyond any emitter's reach. */
    public static final float UNREACHED = Float.MAX_VALUE;

    /** A reach that covers every face: an emitter given no radius. */
    public static final int UNLIMITED = Integer.MAX_VALUE;

    /** The six face directions, in the order {@link #direction} indexes them. */
    public static final int[][] DIRECTIONS = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1},
    };

    /**
     * One emitter, as the server describes it.
     *
     * @param x its cell's x
     * @param y its cell's y
     * @param z its cell's z
     * @param radius its reach in blocks, centre to centre ({@link #UNLIMITED} for none)
     */
    public record Emitter(int x, int y, int z, int radius) {

        public Emitter {
            if (radius < 0) {
                throw new IllegalArgumentException("negative radius");
            }
        }

        /**
         * @param cell {x, y, z}, or {x, y, z, radius}
         * @return the emitter
         */
        public static Emitter of(int[] cell) {
            Objects.requireNonNull(cell, "cell");
            return new Emitter(cell[0], cell[1], cell[2], cell.length > 3 ? cell[3] : UNLIMITED);
        }
    }

    /**
     * The blocks a skin is built from, copied on the render thread.
     *
     * @param minX the box's least x
     * @param minY the box's least y
     * @param minZ the box's least z
     * @param sizeX the box's size in x
     * @param sizeY the box's size in y
     * @param sizeZ the box's size in z
     * @param solid whether each cell is hull (any block but air, as the server's shell counts it), in x-fastest order
     * @param colour each cell's map colour, as 0xRRGGBB
     * @param sealed whether each cell is shut without being hull (a breach field): outside air does not pass it
     */
    public record Snapshot(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ, boolean[] solid,
            int[] colour, boolean[] sealed) {

        public Snapshot {
            Objects.requireNonNull(solid, "solid");
            Objects.requireNonNull(colour, "colour");
            Objects.requireNonNull(sealed, "sealed");
            if (sizeX < 1 || sizeY < 1 || sizeZ < 1 || (long) sizeX * sizeY * sizeZ != solid.length
                    || colour.length != solid.length || sealed.length != solid.length) {
                throw new IllegalArgumentException("snapshot sizes disagree");
            }
        }

        /**
         * A snapshot with nothing sealed.
         *
         * @param minX the box's least x
         * @param minY the box's least y
         * @param minZ the box's least z
         * @param sizeX the box's size in x
         * @param sizeY the box's size in y
         * @param sizeZ the box's size in z
         * @param solid whether each cell is hull
         * @param colour each cell's map colour
         */
        public Snapshot(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ, boolean[] solid,
                int[] colour) {
            this(minX, minY, minZ, sizeX, sizeY, sizeZ, solid, colour, new boolean[solid.length]);
        }

        int index(int x, int y, int z) {
            return (x - minX) + sizeX * ((y - minY) + sizeY * (z - minZ));
        }
    }

    private final int[] x;
    private final int[] y;
    private final int[] z;
    private final byte[] direction;
    private final byte[] beside;
    private final int[] colour;
    private final Emitter[] emitters;
    private final int count;
    private final int minX;
    private final int minY;
    private final int minZ;
    private final int maxZ;
    private final int faceZMin;
    private final int faceZMax;

    private HullSkin(int[] x, int[] y, int[] z, byte[] direction, byte[] beside, int[] colour,
            Emitter[] emitters, int count, Snapshot snapshot) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.direction = direction;
        this.beside = beside;
        this.colour = colour;
        this.emitters = emitters;
        this.count = count;
        this.minX = snapshot.minX();
        this.minY = snapshot.minY();
        this.minZ = snapshot.minZ();
        this.maxZ = snapshot.minZ() + snapshot.sizeZ() - 1;
        int low = Integer.MAX_VALUE;
        int high = Integer.MIN_VALUE;
        for (int face = 0; face < count; face++) {
            low = Math.min(low, z[face]);
            high = Math.max(high, z[face]);
        }
        this.faceZMin = count == 0 ? 0 : low;
        this.faceZMax = count == 0 ? 0 : high;
    }

    /**
     * Builds a skin.
     *
     * @param snapshot the blocks
     * @param emitters each emitter's cell, as {x, y, z} (reaching every face) or {x, y, z, radius}
     * @return the skin
     */
    public static HullSkin build(Snapshot snapshot, List<int[]> emitters) {
        Objects.requireNonNull(emitters, "emitters");
        Emitter[] list = new Emitter[emitters.size()];
        for (int e = 0; e < list.length; e++) {
            list[e] = Emitter.of(emitters.get(e));
        }
        return build(snapshot, list);
    }

    /**
     * Builds a skin.
     *
     * @param snapshot the blocks
     * @param emitters the emitters, in the order the state names them
     * @return the skin
     */
    public static HullSkin build(Snapshot snapshot, Emitter[] emitters) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(emitters, "emitters");
        int sx = snapshot.sizeX();
        int sy = snapshot.sizeY();
        int sz = snapshot.sizeZ();
        boolean[] solid = snapshot.solid();
        boolean[] sealed = snapshot.sealed();
        // Outside air: a flood fill over the box grown by one, seeded from every cell of that one-cell rim (which is
        // outside by construction), with a flat int queue: no allocation a cell.
        int gx = sx + 2;
        int gy = sy + 2;
        int gz = sz + 2;
        int grown = gx * gy * gz;
        boolean[] outside = new boolean[grown];
        int[] queue = new int[grown];
        int tail = 0;
        for (int cz = 0; cz < gz; cz++) {
            for (int cy = 0; cy < gy; cy++) {
                for (int cx = 0; cx < gx; cx++) {
                    if (cx == 0 || cy == 0 || cz == 0 || cx == gx - 1 || cy == gy - 1 || cz == gz - 1) {
                        int index = cx + gx * (cy + gy * cz);
                        outside[index] = true;
                        queue[tail++] = index;
                    }
                }
            }
        }
        int strideY = gx;
        int strideZ = gx * gy;
        for (int head = 0; head < tail; head++) {
            int index = queue[head];
            int cx = index % gx;
            int cy = (index / gx) % gy;
            int cz = index / strideZ;
            for (int d = 0; d < 6; d++) {
                int nx = cx + DIRECTIONS[d][0];
                int ny = cy + DIRECTIONS[d][1];
                int nz = cz + DIRECTIONS[d][2];
                if (nx < 1 || ny < 1 || nz < 1 || nx > sx || ny > sy || nz > sz) {
                    // The rim is already outside; nothing lies beyond it.
                    continue;
                }
                int next = nx + strideY * ny + strideZ * nz;
                if (outside[next]) {
                    continue;
                }
                int cell = (nx - 1) + sx * ((ny - 1) + sy * (nz - 1));
                if (solid[cell] || sealed[cell]) {
                    continue;
                }
                outside[next] = true;
                queue[tail++] = next;
            }
        }
        // Exterior faces: every face of a hull cell that opens onto that outside air. Every one is kept.
        int capacity = 1024;
        int[] fx = new int[capacity];
        int[] fy = new int[capacity];
        int[] fz = new int[capacity];
        byte[] fd = new byte[capacity];
        byte[] fb = new byte[capacity];
        int[] fc = new int[capacity];
        int faces = 0;
        for (int cz = 0; cz < sz; cz++) {
            for (int cy = 0; cy < sy; cy++) {
                for (int cx = 0; cx < sx; cx++) {
                    int index = cx + sx * (cy + sy * cz);
                    if (!solid[index]) {
                        continue;
                    }
                    int grownIndex = (cx + 1) + strideY * (cy + 1) + strideZ * (cz + 1);
                    byte beside = beside(snapshot, cx, cy, cz);
                    for (int d = 0; d < 6; d++) {
                        int[] dir = DIRECTIONS[d];
                        if (!outside[grownIndex + dir[0] + strideY * dir[1] + strideZ * dir[2]]) {
                            continue;
                        }
                        if (faces == fx.length) {
                            int larger = fx.length * 2;
                            fx = Arrays.copyOf(fx, larger);
                            fy = Arrays.copyOf(fy, larger);
                            fz = Arrays.copyOf(fz, larger);
                            fd = Arrays.copyOf(fd, larger);
                            fb = Arrays.copyOf(fb, larger);
                            fc = Arrays.copyOf(fc, larger);
                        }
                        fx[faces] = cx + snapshot.minX();
                        fy[faces] = cy + snapshot.minY();
                        fz[faces] = cz + snapshot.minZ();
                        fd[faces] = (byte) d;
                        fb[faces] = beside;
                        fc[faces] = snapshot.colour()[index];
                        faces++;
                    }
                }
            }
        }
        return new HullSkin(Arrays.copyOf(fx, faces), Arrays.copyOf(fy, faces), Arrays.copyOf(fz, faces),
                Arrays.copyOf(fd, faces), Arrays.copyOf(fb, faces), Arrays.copyOf(fc, faces), emitters.clone(),
                faces, snapshot);
    }

    /** Which of a cell's six neighbours are hull; the cell's place is counted from the box's corner. */
    private static byte beside(Snapshot snapshot, int cx, int cy, int cz) {
        int bits = 0;
        for (int d = 0; d < 6; d++) {
            int nx = cx + DIRECTIONS[d][0];
            int ny = cy + DIRECTIONS[d][1];
            int nz = cz + DIRECTIONS[d][2];
            if (nx >= 0 && ny >= 0 && nz >= 0 && nx < snapshot.sizeX() && ny < snapshot.sizeY()
                    && nz < snapshot.sizeZ()
                    && snapshot.solid()[nx + snapshot.sizeX() * (ny + snapshot.sizeY() * nz)]) {
                bits |= 1 << d;
            }
        }
        return (byte) bits;
    }

    /** @return how many faces */
    public int size() {
        return count;
    }

    /**
     * Whether the hull had more faces than were kept. Since Issue #600 a skin keeps every face, so this is always
     * false; it remains so a caller written against the old contract still reads correctly.
     *
     * @return false
     */
    public boolean cut() {
        return false;
    }

    /**
     * @param face a face
     * @return its cell's x
     */
    public int x(int face) {
        return x[face];
    }

    /**
     * @param face a face
     * @return its cell's y
     */
    public int y(int face) {
        return y[face];
    }

    /**
     * @param face a face
     * @return its cell's z
     */
    public int z(int face) {
        return z[face];
    }

    /**
     * @param face a face
     * @return its direction, an index into {@link #DIRECTIONS}
     */
    public int direction(int face) {
        return direction[face];
    }

    /**
     * @param face a face
     * @return which of its cell's neighbours are hull: a bit each, in the order of {@link #DIRECTIONS}
     */
    public int beside(int face) {
        return beside[face];
    }

    /**
     * @param face a face
     * @return its block's map colour, 0xRRGGBB
     */
    public int colour(int face) {
        return colour[face];
    }

    /** @return how many emitters the skin was built with */
    public int emitters() {
        return emitters.length;
    }

    /**
     * @param emitter an emitter, in the order the skin was built with
     * @return that emitter
     */
    public Emitter emitter(int emitter) {
        return emitters[emitter];
    }

    /**
     * How far a face's cell lies from an emitter's cell, centre to centre, as the server measures it for both coverage
     * and the spreading front.
     *
     * @param emitter an emitter, in the order the skin was built with
     * @param face a face
     * @return that distance, {@link #UNREACHED} when the cell lies beyond the emitter's reach
     */
    public float distance(int emitter, int face) {
        return distance(emitters[emitter], face);
    }

    /**
     * How far a face's cell lies from any emitter's cell (not only those the skin was built with), as the server
     * measures it: so a renderer can follow the emitters the latest state names without rebuilding the skin.
     *
     * @param source the emitter
     * @param face a face
     * @return that distance, {@link #UNREACHED} when the cell lies beyond the emitter's reach
     */
    public float distance(Emitter source, int face) {
        return distance(source, x[face], y[face], z[face]);
    }

    /**
     * The server's own rule ({@code ExteriorShell#within}, {@code HullFieldSystem#reached}): centre to centre, a cell
     * exactly on the radius covered.
     *
     * @param source the emitter
     * @param cx a cell's x
     * @param cy a cell's y
     * @param cz a cell's z
     * @return the distance, {@link #UNREACHED} beyond the emitter's reach
     */
    public static float distance(Emitter source, int cx, int cy, int cz) {
        long dx = (long) cx - source.x();
        long dy = (long) cy - source.y();
        long dz = (long) cz - source.z();
        long squared = dx * dx + dy * dy + dz * dz;
        if (source.radius() != UNLIMITED && squared > (long) source.radius() * source.radius()) {
            return UNREACHED;
        }
        return (float) Math.sqrt((double) squared);
    }

    /**
     * Which of a snapshot box's six one-cell faces hold a hull block (-x, +x, -y, +y, -z, +z). A renderer reads her
     * client box padded by a cell, so that pad must be open space: a block there means the box is short of her
     * (Valkyrien Skies' client box can lag her blocks), and a skin built from it would slice her open, letting the
     * outside into her rooms through the cut and leaving the far part of her unskinned (Issue #600).
     *
     * @param solid whether each cell is hull, x fastest
     * @param sizeX the box's size in x
     * @param sizeY the box's size in y
     * @param sizeZ the box's size in z
     * @return one flag a side
     */
    public static boolean[] padHolds(boolean[] solid, int sizeX, int sizeY, int sizeZ) {
        boolean[] holds = new boolean[6];
        for (int z = 0; z < sizeZ; z++) {
            for (int y = 0; y < sizeY; y++) {
                int row = sizeX * (y + sizeY * z);
                holds[0] |= solid[row];
                holds[1] |= solid[row + sizeX - 1];
                if (y == 0 || y == sizeY - 1 || z == 0 || z == sizeZ - 1) {
                    for (int x = 0; x < sizeX; x++) {
                        if (solid[row + x]) {
                            holds[2] |= y == 0;
                            holds[3] |= y == sizeY - 1;
                            holds[4] |= z == 0;
                            holds[5] |= z == sizeZ - 1;
                        }
                    }
                }
            }
        }
        return holds;
    }

    /** @return the box's least x: the origin a renderer's local coordinates are measured from */
    public int originX() {
        return minX;
    }

    /** @return the box's least y */
    public int originY() {
        return minY;
    }

    /** @return the box's least z */
    public int originZ() {
        return minZ;
    }

    /** @return the box's greatest z */
    public int boxMaxZ() {
        return maxZ;
    }

    /** @return the least z of any face's cell (0 for an empty skin) */
    public int faceMinZ() {
        return faceZMin;
    }

    /** @return the greatest z of any face's cell (0 for an empty skin) */
    public int faceMaxZ() {
        return faceZMax;
    }
}
