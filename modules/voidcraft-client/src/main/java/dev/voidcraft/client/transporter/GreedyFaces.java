package dev.voidcraft.client.transporter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Plan section 6.4's greedy meshing for the Physical hologram's primary technique (ADR-0152 Amendment 20): the faces
 * {@link AppearanceGrid#faces} finds, merged into rectangles of one appearance on one plane, so a 40-block run of
 * identical plate becomes one quad whose texture the shader tiles once a block; and, at LOD 0, the vanilla ambient
 * occlusion rule baked per corner from the 3 by 3 neighbourhood in front of each face. A face with any occluded corner
 * is never merged, so its shading stays exact. Pure, and run on the hologram's worker.
 */
public final class GreedyFaces {

    private GreedyFaces() {
    }

    /**
     * One merged face.
     *
     * @param face its direction
     * @param key the appearance it shows
     * @param x its lowest corner, blocks from the grid's origin
     * @param y its corner
     * @param z its corner
     * @param width its extent along the face's first axis, blocks (x for UP, DOWN, NORTH and SOUTH; z for WEST and
     *     EAST)
     * @param height its extent along the second (z for UP and DOWN; y otherwise)
     * @param occlusion each corner's occlusion, 0 open to 3 closed, in the order (0,0), (w,0), (w,h), (0,h) of the
     *     face's two axes
     */
    public record Merged(AppearanceGrid.Face face, int key, int x, int y, int z, int width, int height,
            int[] occlusion) {

        public Merged {
            Objects.requireNonNull(face, "face");
            occlusion = occlusion.clone();
        }

        @Override
        public int[] occlusion() {
            return occlusion.clone();
        }

        /** @return how much light each corner keeps, the vanilla factors 1.0, 0.8, 0.6 and 0.4 */
        public float[] light() {
            float[] light = new float[4];
            for (int i = 0; i < 4; i++) {
                light[i] = 1.0f - 0.2f * occlusion[i];
            }
            return light;
        }
    }

    /**
     * @param grid the grid the faces came from, for the occlusion
     * @param quads its faces at one level of detail, opaque before see-through
     * @param lod that level of detail: occlusion is baked only at 0
     * @return the merged faces, opaque before see-through as given
     */
    public static List<Merged> merge(AppearanceGrid grid, List<AppearanceGrid.Quad> quads, int lod) {
        Objects.requireNonNull(grid, "grid");
        Objects.requireNonNull(quads, "quads");
        List<Merged> opaque = new ArrayList<>();
        List<Merged> clear = new ArrayList<>();
        Map<Plane, Map<Long, AppearanceGrid.Quad>> planes = new HashMap<>();
        List<Plane> order = new ArrayList<>();
        for (AppearanceGrid.Quad quad : quads) {
            int[] occlusion = lod == 0 ? occlusion(grid, quad) : new int[4];
            boolean glass = grid.isSeeThrough(quad.key());
            if (occluded(occlusion) || grid.isModel(quad.key())) {
                // An occluded face keeps its exact shading; a model block is drawn from its own geometry.
                (glass ? clear : opaque).add(single(quad, occlusion));
                continue;
            }
            Plane plane = new Plane(quad.face(), quad.key(), quad.size(), depth(quad), glass);
            Map<Long, AppearanceGrid.Quad> cells = planes.get(plane);
            if (cells == null) {
                cells = new HashMap<>();
                planes.put(plane, cells);
                order.add(plane);
            }
            int[] uv = uv(quad);
            cells.put(pack(uv[0] / quad.size(), uv[1] / quad.size()), quad);
        }
        for (Plane plane : order) {
            List<Merged> out = plane.glass() ? clear : opaque;
            Map<Long, AppearanceGrid.Quad> cells = planes.get(plane);
            long[] sorted = cells.keySet().stream().mapToLong(Long::longValue).toArray();
            for (int i = 0; i < sorted.length; i++) {
                sorted[i] = order(sorted[i]);
            }
            java.util.Arrays.sort(sorted);
            for (long ordered : sorted) {
                // In v then u order, the first cell not yet taken starts a rectangle; it grows along u, then v.
                long first = pack((int) ordered, (int) (ordered >> 32));
                if (!cells.containsKey(first)) {
                    continue;
                }
                int u0 = unpackU(first);
                int v0 = unpackV(first);
                int width = 1;
                while (cells.containsKey(pack(u0 + width, v0))) {
                    width++;
                }
                int height = 1;
                grow:
                while (true) {
                    for (int du = 0; du < width; du++) {
                        if (!cells.containsKey(pack(u0 + du, v0 + height))) {
                            break grow;
                        }
                    }
                    height++;
                }
                AppearanceGrid.Quad corner = cells.get(first);
                for (int dv = 0; dv < height; dv++) {
                    for (int du = 0; du < width; du++) {
                        cells.remove(pack(u0 + du, v0 + dv));
                    }
                }
                int size = plane.size();
                out.add(new Merged(plane.face(), plane.key(), corner.x(), corner.y(), corner.z(), width * size,
                        height * size, new int[4]));
            }
        }
        opaque.addAll(clear);
        return opaque;
    }

    private record Plane(AppearanceGrid.Face face, int key, int size, int depth, boolean glass) {
    }

    private static Merged single(AppearanceGrid.Quad quad, int[] occlusion) {
        return new Merged(quad.face(), quad.key(), quad.x(), quad.y(), quad.z(), quad.size(), quad.size(), occlusion);
    }

    private static boolean occluded(int[] occlusion) {
        for (int value : occlusion) {
            if (value != 0) {
                return true;
            }
        }
        return false;
    }

    /** The coordinate along the face's normal that identifies its plane. */
    private static int depth(AppearanceGrid.Quad quad) {
        return switch (quad.face()) {
            case UP, DOWN -> quad.y();
            case NORTH, SOUTH -> quad.z();
            case WEST, EAST -> quad.x();
        };
    }

    /** The face's two in-plane coordinates, blocks. */
    static int[] uv(AppearanceGrid.Quad quad) {
        return switch (quad.face()) {
            case UP, DOWN -> new int[] {quad.x(), quad.z()};
            case NORTH, SOUTH -> new int[] {quad.x(), quad.y()};
            case WEST, EAST -> new int[] {quad.z(), quad.y()};
        };
    }

    /**
     * The vanilla rule at each corner of a LOD 0 face: two sides solid close it fully, else the count of its two sides
     * and its corner, read in the layer of cells the face looks into.
     */
    static int[] occlusion(AppearanceGrid grid, AppearanceGrid.Quad quad) {
        int fx = quad.x() + quad.face().dx();
        int fy = quad.y() + quad.face().dy();
        int fz = quad.z() + quad.face().dz();
        int[][] axes = switch (quad.face()) {
            case UP, DOWN -> new int[][] {{1, 0, 0}, {0, 0, 1}};
            case NORTH, SOUTH -> new int[][] {{1, 0, 0}, {0, 1, 0}};
            case WEST, EAST -> new int[][] {{0, 0, 1}, {0, 1, 0}};
        };
        int[][] corners = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
        int[] out = new int[4];
        for (int i = 0; i < 4; i++) {
            int su = corners[i][0];
            int sv = corners[i][1];
            boolean side1 = solid(grid, fx + axes[0][0] * su, fy + axes[0][1] * su, fz + axes[0][2] * su);
            boolean side2 = solid(grid, fx + axes[1][0] * sv, fy + axes[1][1] * sv, fz + axes[1][2] * sv);
            boolean corner = solid(grid, fx + axes[0][0] * su + axes[1][0] * sv, fy + axes[0][1] * su
                    + axes[1][1] * sv, fz + axes[0][2] * su + axes[1][2] * sv);
            out[i] = side1 && side2 ? 3 : (side1 ? 1 : 0) + (side2 ? 1 : 0) + (corner ? 1 : 0);
        }
        return out;
    }

    private static boolean solid(AppearanceGrid grid, int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= grid.sizeX() || y >= grid.sizeY() || z >= grid.sizeZ()) {
            return false;
        }
        int key = grid.get(x, y, z);
        return key != 0 && !grid.isSeeThrough(key);
    }

    private static long pack(int u, int v) {
        return ((long) u << 32) ^ (v & 0xFFFFFFFFL);
    }

    private static int unpackU(long packed) {
        return (int) (packed >> 32);
    }

    private static int unpackV(long packed) {
        return (int) packed;
    }

    /** v first, then u: the scan order rectangles start in. Both are at least 0, so the sort is the scan. */
    private static long order(long packed) {
        return ((long) unpackV(packed) << 32) | (unpackU(packed) & 0xFFFFFFFFL);
    }
}
