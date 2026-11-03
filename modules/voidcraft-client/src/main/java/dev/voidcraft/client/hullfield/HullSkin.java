package dev.voidcraft.client.hullfield;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * One ship's exterior skin, as this client draws ADR-0148's effects on it: every face of her hull that meets the air
 * outside her, its block's map colour, and, for each emitter, how far along her surface it lies from that emitter.
 *
 * <p>Built off the render thread from a {@link Snapshot} copied on it, and immutable once built. "Outside" is the air
 * a flood fill from the box around her reaches, so her rooms' walls and floors are not skin; a {@link Snapshot#sealed}
 * cell (a breach field) stops the fill as hull does, as the server's shell counts it, but is not skin itself, so a
 * sealed hole never lights up the room behind it. Surface distance is
 * measured over her exterior cells (26-connected), from the exterior cell nearest each emitter, so the polarization
 * spread follows her hull round corners rather than cutting through her.
 */
public final class HullSkin {

    /** The most faces one skin keeps; a larger hull keeps the first ones scanned and says it was cut. */
    public static final int MAX_FACES = 60_000;

    /** A surface distance beyond any emitter's reach. */
    public static final float UNREACHED = Float.MAX_VALUE;

    /** The six face directions, in the order {@link #direction} indexes them. */
    public static final int[][] DIRECTIONS = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1},
    };

    /**
     * The blocks a skin is built from, copied on the render thread.
     *
     * @param minX the box's least x
     * @param minY the box's least y
     * @param minZ the box's least z
     * @param sizeX the box's size in x
     * @param sizeY the box's size in y
     * @param sizeZ the box's size in z
     * @param solid whether each cell is hull, in x-fastest order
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

        boolean inside(int x, int y, int z) {
            return x >= minX && y >= minY && z >= minZ && x < minX + sizeX && y < minY + sizeY && z < minZ + sizeZ;
        }

        boolean solidAt(int x, int y, int z) {
            return inside(x, y, z) && solid[index(x, y, z)];
        }

        boolean closedAt(int x, int y, int z) {
            if (!inside(x, y, z)) {
                return false;
            }
            int index = index(x, y, z);
            return solid[index] || sealed[index];
        }
    }

    private final int[] x;
    private final int[] y;
    private final int[] z;
    private final byte[] direction;
    private final int[] colour;
    /** {@code distances[emitter][face]}. */
    private final float[][] distances;
    private final int count;
    private final boolean cut;

    private HullSkin(int[] x, int[] y, int[] z, byte[] direction, int[] colour, float[][] distances, int count,
            boolean cut) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.direction = direction;
        this.colour = colour;
        this.distances = distances;
        this.count = count;
        this.cut = cut;
    }

    /**
     * Builds a skin.
     *
     * @param snapshot the blocks
     * @param emitters each emitter's cell, as {x, y, z}
     * @return the skin
     */
    public static HullSkin build(Snapshot snapshot, List<int[]> emitters) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(emitters, "emitters");
        // Outside air: a flood fill over the box grown by one, from its corner.
        int gx = snapshot.sizeX() + 2;
        int gy = snapshot.sizeY() + 2;
        int gz = snapshot.sizeZ() + 2;
        boolean[] outside = new boolean[gx * gy * gz];
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        queue.add(new int[] {0, 0, 0});
        outside[0] = true;
        while (!queue.isEmpty()) {
            int[] at = queue.poll();
            for (int[] d : DIRECTIONS) {
                int nx = at[0] + d[0];
                int ny = at[1] + d[1];
                int nz = at[2] + d[2];
                if (nx < 0 || ny < 0 || nz < 0 || nx >= gx || ny >= gy || nz >= gz) {
                    continue;
                }
                int index = nx + gx * (ny + gy * nz);
                if (outside[index]) {
                    continue;
                }
                if (snapshot.closedAt(nx - 1 + snapshot.minX(), ny - 1 + snapshot.minY(), nz - 1 + snapshot.minZ())) {
                    continue;
                }
                outside[index] = true;
                queue.add(new int[] {nx, ny, nz});
            }
        }
        // Exterior faces, and the exterior cells they belong to.
        int[] fx = new int[1024];
        int[] fy = new int[1024];
        int[] fz = new int[1024];
        byte[] fd = new byte[1024];
        int[] fc = new int[1024];
        int faces = 0;
        boolean cut = false;
        int cellCount = snapshot.solid().length;
        int[] cellOfIndex = new int[cellCount];
        Arrays.fill(cellOfIndex, -1);
        int[] exteriorCells = new int[256];
        int exterior = 0;
        for (int cz = 0; cz < snapshot.sizeZ() && !cut; cz++) {
            for (int cy = 0; cy < snapshot.sizeY() && !cut; cy++) {
                for (int cx = 0; cx < snapshot.sizeX(); cx++) {
                    int index = cx + snapshot.sizeX() * (cy + snapshot.sizeY() * cz);
                    if (!snapshot.solid()[index]) {
                        continue;
                    }
                    boolean any = false;
                    for (int d = 0; d < 6; d++) {
                        int[] dir = DIRECTIONS[d];
                        int ox = cx + 1 + dir[0];
                        int oy = cy + 1 + dir[1];
                        int oz = cz + 1 + dir[2];
                        if (!outside[ox + gx * (oy + gy * oz)]) {
                            continue;
                        }
                        if (faces == MAX_FACES) {
                            cut = true;
                            break;
                        }
                        if (faces == fx.length) {
                            int grown = fx.length * 2;
                            fx = Arrays.copyOf(fx, grown);
                            fy = Arrays.copyOf(fy, grown);
                            fz = Arrays.copyOf(fz, grown);
                            fd = Arrays.copyOf(fd, grown);
                            fc = Arrays.copyOf(fc, grown);
                        }
                        fx[faces] = cx + snapshot.minX();
                        fy[faces] = cy + snapshot.minY();
                        fz[faces] = cz + snapshot.minZ();
                        fd[faces] = (byte) d;
                        fc[faces] = snapshot.colour()[index];
                        faces++;
                        any = true;
                    }
                    if (any) {
                        if (exterior == exteriorCells.length) {
                            exteriorCells = Arrays.copyOf(exteriorCells, exterior * 2);
                        }
                        cellOfIndex[index] = exterior;
                        exteriorCells[exterior++] = index;
                    }
                    if (cut) {
                        break;
                    }
                }
            }
        }
        // Surface distance from each emitter over the exterior cells, 26-connected.
        float[][] distances = new float[emitters.size()][];
        for (int e = 0; e < emitters.size(); e++) {
            int[] emitter = emitters.get(e);
            float[] cellDistance = new float[exterior];
            Arrays.fill(cellDistance, UNREACHED);
            int nearest = -1;
            double best = Double.MAX_VALUE;
            for (int c = 0; c < exterior; c++) {
                int index = exteriorCells[c];
                double d = euclid(snapshot, index, emitter);
                if (d < best) {
                    best = d;
                    nearest = c;
                }
            }
            if (nearest >= 0) {
                // A Dijkstra over unit and diagonal steps: small enough per ship, and exact along her surface.
                java.util.PriorityQueue<float[]> open = new java.util.PriorityQueue<>((a, b) -> Float.compare(a[1],
                        b[1]));
                cellDistance[nearest] = (float) best;
                open.add(new float[] {nearest, (float) best});
                while (!open.isEmpty()) {
                    float[] at = open.poll();
                    int c = (int) at[0];
                    if (at[1] > cellDistance[c]) {
                        continue;
                    }
                    int index = exteriorCells[c];
                    int cx = index % snapshot.sizeX();
                    int cy = (index / snapshot.sizeX()) % snapshot.sizeY();
                    int cz = index / (snapshot.sizeX() * snapshot.sizeY());
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {
                            for (int dz = -1; dz <= 1; dz++) {
                                if (dx == 0 && dy == 0 && dz == 0) {
                                    continue;
                                }
                                int nx = cx + dx;
                                int ny = cy + dy;
                                int nz = cz + dz;
                                if (nx < 0 || ny < 0 || nz < 0 || nx >= snapshot.sizeX() || ny >= snapshot.sizeY()
                                        || nz >= snapshot.sizeZ()) {
                                    continue;
                                }
                                int neighbour = cellOfIndex[nx + snapshot.sizeX() * (ny + snapshot.sizeY() * nz)];
                                if (neighbour < 0) {
                                    continue;
                                }
                                float step = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                                float through = at[1] + step;
                                if (through < cellDistance[neighbour]) {
                                    cellDistance[neighbour] = through;
                                    open.add(new float[] {neighbour, through});
                                }
                            }
                        }
                    }
                }
            }
            float[] faceDistance = new float[faces];
            for (int f = 0; f < faces; f++) {
                int cell = cellOfIndex[snapshot.index(fx[f], fy[f], fz[f])];
                faceDistance[f] = cell < 0 ? UNREACHED : cellDistance[cell];
            }
            distances[e] = faceDistance;
        }
        return new HullSkin(Arrays.copyOf(fx, faces), Arrays.copyOf(fy, faces), Arrays.copyOf(fz, faces),
                Arrays.copyOf(fd, faces), Arrays.copyOf(fc, faces), distances, faces, cut);
    }

    private static double euclid(Snapshot snapshot, int index, int[] cell) {
        int cx = index % snapshot.sizeX() + snapshot.minX();
        int cy = (index / snapshot.sizeX()) % snapshot.sizeY() + snapshot.minY();
        int cz = index / (snapshot.sizeX() * snapshot.sizeY()) + snapshot.minZ();
        double dx = cx - cell[0];
        double dy = cy - cell[1];
        double dz = cz - cell[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** @return how many faces */
    public int size() {
        return count;
    }

    /** @return whether the hull had more faces than {@link #MAX_FACES} */
    public boolean cut() {
        return cut;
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
     * @return its block's map colour, 0xRRGGBB
     */
    public int colour(int face) {
        return colour[face];
    }

    /** @return how many emitters the distances are for */
    public int emitters() {
        return distances.length;
    }

    /**
     * @param emitter an emitter, in the order the skin was built with
     * @param face a face
     * @return its surface distance from that emitter, {@link #UNREACHED} when not connected
     */
    public float distance(int emitter, int face) {
        return distances[emitter][face];
    }
}
