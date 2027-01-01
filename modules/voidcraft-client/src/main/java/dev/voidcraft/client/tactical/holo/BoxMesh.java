package dev.voidcraft.client.tactical.holo;

import java.util.Objects;

/**
 * A blocky hull as the Tactical holo console draws one (ADR-0135 Amendment 3): the outward faces of an occupancy
 * grid, or of a handful of boxes, centred and scaled so its longest side is two units.
 *
 * <p>A contact's mesh is built from the shell the server disclosed (ADR-0134) and the seat's own ship's from the
 * blocks her client already holds; the weapon holograms are a few boxes each. Every face is an axis-aligned quad
 * with one of six normals, so a renderer culls, sorts and lights them without a matrix per vertex.
 */
public final class BoxMesh {

    /** The six face normals, in the order {@link #normal} indexes them. */
    private static final int[][] NORMALS = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    /** Each face's four corners, as offsets of -1 or +1 on each axis, wound the same way for every normal. */
    private static final int[][][] CORNERS = {
        {{1, -1, -1}, {1, 1, -1}, {1, 1, 1}, {1, -1, 1}},
        {{-1, -1, 1}, {-1, 1, 1}, {-1, 1, -1}, {-1, -1, -1}},
        {{-1, 1, -1}, {-1, 1, 1}, {1, 1, 1}, {1, 1, -1}},
        {{-1, -1, 1}, {-1, -1, -1}, {1, -1, -1}, {1, -1, 1}},
        {{-1, -1, 1}, {1, -1, 1}, {1, 1, 1}, {-1, 1, 1}},
        {{1, -1, -1}, {-1, -1, -1}, {-1, 1, -1}, {1, 1, -1}}};

    /** The most faces one mesh keeps; a grid that would make more is sampled coarser until it fits. */
    public static final int MAX_FACES = 4_000;

    /** Whether a cell of a grid is solid. */
    @FunctionalInterface
    public interface Occupancy {

        /**
         * @param x the cell
         * @param y the cell
         * @param z the cell
         * @return whether it is solid; cells outside the grid are never asked for
         */
        boolean at(int x, int y, int z);
    }

    private final float[] vertices;
    private final byte[] normals;
    private final byte[] outlines;
    private final int faces;
    private final double radius;
    private final double lowest;
    private final double highest;

    private BoxMesh(float[] vertices, byte[] normals, byte[] outlines, int faces) {
        this.vertices = vertices;
        this.normals = normals;
        this.outlines = outlines;
        this.faces = faces;
        double far = 0.0;
        double low = Double.MAX_VALUE;
        double high = -Double.MAX_VALUE;
        for (int i = 0; i < faces * 12; i += 3) {
            far = Math.max(far, Math.sqrt(vertices[i] * vertices[i] + vertices[i + 1] * vertices[i + 1]
                    + vertices[i + 2] * vertices[i + 2]));
            low = Math.min(low, vertices[i + 1]);
            high = Math.max(high, vertices[i + 1]);
        }
        this.radius = far;
        this.lowest = faces == 0 ? 0.0 : low;
        this.highest = faces == 0 ? 0.0 : high;
    }

    /**
     * The outward faces of a grid, sampled no finer than asked.
     *
     * @param sizeX the grid's cells along x, positive
     * @param sizeY along y
     * @param sizeZ along z
     * @param grid which cells are solid
     * @param longest the most cells the mesh keeps along its longest side; a larger grid is sampled in blocks, a
     *     block solid when any of its cells is
     * @return the mesh, empty when no cell is solid
     */
    public static BoxMesh ofGrid(int sizeX, int sizeY, int sizeZ, Occupancy grid, int longest) {
        return limitedGrid(sizeX, sizeY, sizeZ, grid, longest, MAX_FACES);
    }

    /** A single Tactical close-up has a separate bounded face budget. Miniatures retain their ordinary limit. */
    public static BoxMesh closeUp(int sizeX, int sizeY, int sizeZ, Occupancy grid) {
        return limitedGrid(sizeX, sizeY, sizeZ, grid, 160, 32_000);
    }

    private static BoxMesh limitedGrid(int sizeX, int sizeY, int sizeZ, Occupancy grid, int longest, int cap) {
        Objects.requireNonNull(grid, "grid");
        if (sizeX < 1 || sizeY < 1 || sizeZ < 1 || longest < 1) {
            throw new IllegalArgumentException("a grid and its sampling need positive sizes");
        }
        int step = Math.max(1, (int) Math.ceil(Math.max(sizeX, Math.max(sizeY, sizeZ)) / (double) longest));
        while (true) {
            BoxMesh mesh = sample(sizeX, sizeY, sizeZ, grid, step, cap);
            if (mesh != null) {
                return mesh;
            }
            step++;
        }
    }

    /**
     * Marks every empty cell that no path of empty cells joins to the outside as solid: a disclosed shell is hollow,
     * and drawn as it is every wall would show its inner side through the outer one.
     */
    private static void fillInside(boolean[] solid, int nx, int ny, int nz) {
        boolean[] outside = new boolean[solid.length];
        int[] queue = new int[solid.length];
        int head = 0;
        int tail = 0;
        for (int x = 0; x < nx; x++) {
            for (int y = 0; y < ny; y++) {
                for (int z = 0; z < nz; z++) {
                    boolean edge = x == 0 || y == 0 || z == 0 || x == nx - 1 || y == ny - 1 || z == nz - 1;
                    int index = (x * ny + y) * nz + z;
                    if (edge && !solid[index]) {
                        outside[index] = true;
                        queue[tail++] = index;
                    }
                }
            }
        }
        while (head < tail) {
            int index = queue[head++];
            int z = index % nz;
            int y = index / nz % ny;
            int x = index / nz / ny;
            for (int[] normal : NORMALS) {
                int ax = x + normal[0];
                int ay = y + normal[1];
                int az = z + normal[2];
                if (ax < 0 || ay < 0 || az < 0 || ax >= nx || ay >= ny || az >= nz) {
                    continue;
                }
                int next = (ax * ny + ay) * nz + az;
                if (!solid[next] && !outside[next]) {
                    outside[next] = true;
                    queue[tail++] = next;
                }
            }
        }
        for (int index = 0; index < solid.length; index++) {
            solid[index] |= !outside[index];
        }
    }

    private static BoxMesh sample(int sizeX, int sizeY, int sizeZ, Occupancy grid, int step, int cap) {
        int nx = (sizeX + step - 1) / step;
        int ny = (sizeY + step - 1) / step;
        int nz = (sizeZ + step - 1) / step;
        boolean[] solid = new boolean[nx * ny * nz];
        for (int x = 0; x < sizeX; x++) {
            for (int y = 0; y < sizeY; y++) {
                for (int z = 0; z < sizeZ; z++) {
                    if (grid.at(x, y, z)) {
                        solid[((x / step) * ny + y / step) * nz + z / step] = true;
                    }
                }
            }
        }
        fillInside(solid, nx, ny, nz);
        int count = 0;
        for (int x = 0; x < nx; x++) {
            for (int y = 0; y < ny; y++) {
                for (int z = 0; z < nz; z++) {
                    if (!solid[(x * ny + y) * nz + z]) {
                        continue;
                    }
                    for (int[] normal : NORMALS) {
                        if (!solidAt(solid, nx, ny, nz, x + normal[0], y + normal[1], z + normal[2])) {
                            count++;
                        }
                    }
                }
            }
        }
        if (count > cap) {
            return null;
        }
        float[] vertices = new float[count * 12];
        byte[] normals = new byte[count];
        byte[] outlines = new byte[count];
        double scale = 2.0 / Math.max(nx, Math.max(ny, nz));
        int face = 0;
        for (int x = 0; x < nx; x++) {
            for (int y = 0; y < ny; y++) {
                for (int z = 0; z < nz; z++) {
                    if (!solid[(x * ny + y) * nz + z]) {
                        continue;
                    }
                    for (int n = 0; n < 6; n++) {
                        int[] normal = NORMALS[n];
                        if (solidAt(solid, nx, ny, nz, x + normal[0], y + normal[1], z + normal[2])) {
                            continue;
                        }
                        put(vertices, face, n, (x + 0.5 - nx / 2.0) * scale, (y + 0.5 - ny / 2.0) * scale,
                                (z + 0.5 - nz / 2.0) * scale, scale / 2.0, scale / 2.0, scale / 2.0);
                        // An edge is drawn only where the surface turns: not between two faces of one flat wall.
                        int mask = 0;
                        for (int corner = 0; corner < 4; corner++) {
                            int[] a = CORNERS[n][corner];
                            int[] b = CORNERS[n][(corner + 1) % 4];
                            int tx = (a[0] + b[0]) / 2 - normal[0];
                            int ty = (a[1] + b[1]) / 2 - normal[1];
                            int tz = (a[2] + b[2]) / 2 - normal[2];
                            boolean flat = solidAt(solid, nx, ny, nz, x + tx, y + ty, z + tz)
                                    && !solidAt(solid, nx, ny, nz, x + tx + normal[0], y + ty + normal[1],
                                            z + tz + normal[2]);
                            if (!flat) {
                                mask |= 1 << corner;
                            }
                        }
                        outlines[face] = (byte) mask;
                        normals[face++] = (byte) n;
                    }
                }
            }
        }
        return new BoxMesh(vertices, normals, outlines, count);
    }

    private static boolean solidAt(boolean[] solid, int nx, int ny, int nz, int x, int y, int z) {
        return x >= 0 && y >= 0 && z >= 0 && x < nx && y < ny && z < nz && solid[(x * ny + y) * nz + z];
    }

    /**
     * A mesh of whole boxes, each drawn with all six faces: the weapon holograms and the class glyph.
     *
     * @param boxes each box as {@code {centreX, centreY, centreZ, sizeX, sizeY, sizeZ}}, in the mesh's own units
     * @return the mesh, not rescaled
     */
    public static BoxMesh ofBoxes(double[][] boxes) {
        Objects.requireNonNull(boxes, "boxes");
        float[] vertices = new float[boxes.length * 72];
        byte[] normals = new byte[boxes.length * 6];
        byte[] outlines = new byte[boxes.length * 6];
        java.util.Arrays.fill(outlines, (byte) 15);
        int face = 0;
        for (double[] box : boxes) {
            if (box.length != 6) {
                throw new IllegalArgumentException("a box is a centre and a size, six numbers");
            }
            for (int n = 0; n < 6; n++) {
                put(vertices, face, n, box[0], box[1], box[2], box[3] / 2.0, box[4] / 2.0, box[5] / 2.0);
                normals[face++] = (byte) n;
            }
        }
        return new BoxMesh(vertices, normals, outlines, face);
    }

    private static void put(float[] vertices, int face, int n, double cx, double cy, double cz, double hx, double hy,
            double hz) {
        for (int corner = 0; corner < 4; corner++) {
            int[] offset = CORNERS[n][corner];
            int at = face * 12 + corner * 3;
            vertices[at] = (float) (cx + offset[0] * hx);
            vertices[at + 1] = (float) (cy + offset[1] * hy);
            vertices[at + 2] = (float) (cz + offset[2] * hz);
        }
    }

    /** @return how many faces the mesh has */
    public int faces() {
        return faces;
    }

    /**
     * @param face the face
     * @param corner one of its four corners
     * @param axis 0, 1 or 2
     * @return that coordinate
     */
    public float at(int face, int corner, int axis) {
        return vertices[face * 12 + corner * 3 + axis];
    }

    /**
     * @param face the face
     * @return which of the six normals it has: +X, -X, +Y, -Y, +Z, -Z
     */
    public int normal(int face) {
        return normals[face];
    }

    /**
     * @param face the face
     * @param corner one of its four corners
     * @return whether the edge from that corner to the next is one where the surface turns, and so is drawn
     */
    public boolean outlined(int face, int corner) {
        return (outlines[face] >> corner & 1) != 0;
    }

    /**
     * @param normal a normal's index
     * @param axis 0, 1 or 2
     * @return that component: -1, 0 or 1
     */
    public static int normalComponent(int normal, int axis) {
        return NORMALS[normal][axis];
    }

    /**
     * @param face the face
     * @param axis 0, 1 or 2
     * @return the face's centre on that axis
     */
    public double centre(int face, int axis) {
        int at = face * 12 + axis;
        return (vertices[at] + vertices[at + 3] + vertices[at + 6] + vertices[at + 9]) / 4.0;
    }

    /** @return how far the farthest corner is from the mesh's origin */
    public double radius() {
        return radius;
    }

    /** @return the lowest corner's height */
    public double lowest() {
        return lowest;
    }

    /** @return the highest corner's height */
    public double highest() {
        return highest;
    }
}
