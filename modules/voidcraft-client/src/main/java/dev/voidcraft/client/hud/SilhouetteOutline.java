package dev.voidcraft.client.hud;

import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The wireframe of a disclosed contact shell (ADR-0133): the edges where its exposed surface turns a corner, so a
 * flat run of plating is one outline and not a grid of cells. Pure and engine-agnostic; built once per shell a client
 * is sent, never per frame.
 *
 * <p>Coordinates are in units of half the shell's longest side, centred on the grid, with the bow along {@code -z} (the
 * same frame the class glyph it replaces uses): grid x across, grid y up, and grid z, which runs toward her bow,
 * flipped.
 */
public final class SilhouetteOutline {

    /** The most edges an outline keeps; a 32-cell shell of a real hull has a few hundred. */
    public static final int MAX_EDGES = 6000;

    private final float[] segments;

    private SilhouetteOutline(float[] segments) {
        this.segments = segments;
    }

    /** @return how many edges */
    public int edges() {
        return segments.length / 6;
    }

    /**
     * @param edge an edge, 0 to {@link #edges()}
     * @param end 0 or 1
     * @param axis 0 x, 1 y, 2 z
     * @return that end's coordinate
     */
    public float at(int edge, int end, int axis) {
        return segments[edge * 6 + end * 3 + axis];
    }

    /**
     * @param shell a disclosed shell
     * @return its outline
     */
    public static SilhouetteOutline of(HullSilhouetteProjection shell) {
        Objects.requireNonNull(shell, "shell");
        int sx = shell.sizeX();
        int sy = shell.sizeY();
        int sz = shell.sizeZ();
        // Every unit edge of every exposed face, with the set of face directions that meet along it (a bit each).
        Map<Long, Integer> normals = new HashMap<>();
        int[][] steps = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int x = 0; x < sx; x++) {
            for (int y = 0; y < sy; y++) {
                for (int z = 0; z < sz; z++) {
                    if (!shell.occupied(x, y, z)) {
                        continue;
                    }
                    for (int face = 0; face < 6; face++) {
                        int[] n = steps[face];
                        if (shell.occupied(x + n[0], y + n[1], z + n[2])) {
                            continue;
                        }
                        addFaceEdges(normals, x, y, z, face, n);
                    }
                }
            }
        }
        // The corners, as unit edges, merged along each line into one edge per straight run.
        Map<Long, java.util.TreeSet<Integer>> lines = new HashMap<>();
        for (Map.Entry<Long, Integer> entry : normals.entrySet()) {
            // A corner is where faces of different directions meet; a seam between two cells of one flat face is not.
            if (Integer.bitCount(entry.getValue()) < 2) {
                continue;
            }
            long key = entry.getKey();
            int axis = (int) (key & 3);
            int[] start = {(int) ((key >>> 2) & 63), (int) ((key >>> 8) & 63), (int) ((key >>> 14) & 63)};
            int along = start[axis];
            start[axis] = 0;
            long line = axis | ((long) start[0] << 2) | ((long) start[1] << 8) | ((long) start[2] << 14);
            lines.computeIfAbsent(line, ignored -> new java.util.TreeSet<>()).add(along);
        }
        double half = Math.max(sx, Math.max(sy, sz)) / 2.0;
        java.util.List<float[]> merged = new java.util.ArrayList<>();
        for (Map.Entry<Long, java.util.TreeSet<Integer>> entry : lines.entrySet()) {
            long line = entry.getKey();
            int axis = (int) (line & 3);
            int[] base = {(int) ((line >>> 2) & 63), (int) ((line >>> 8) & 63), (int) ((line >>> 14) & 63)};
            Integer runStart = null;
            Integer previous = null;
            for (int position : entry.getValue()) {
                if (runStart != null && position != previous + 1) {
                    merged.add(segment(base, axis, runStart, previous + 1, sx, sy, sz, half));
                    runStart = null;
                }
                if (runStart == null) {
                    runStart = position;
                }
                previous = position;
            }
            if (runStart != null) {
                merged.add(segment(base, axis, runStart, previous + 1, sx, sy, sz, half));
            }
        }
        int count = Math.min(merged.size(), MAX_EDGES);
        float[] out = new float[count * 6];
        for (int i = 0; i < count; i++) {
            System.arraycopy(merged.get(i), 0, out, i * 6, 6);
        }
        return new SilhouetteOutline(out);
    }

    /** One edge from {@code from} to {@code to} along an axis through a corner, centred, scaled, bow along -z. */
    private static float[] segment(int[] base, int axis, int from, int to, int sx, int sy, int sz, double half) {
        int[] a = base.clone();
        int[] b = base.clone();
        a[axis] = from;
        b[axis] = to;
        return new float[] {
            (float) ((a[0] - sx / 2.0) / half), (float) ((a[1] - sy / 2.0) / half), (float) (-(a[2] - sz / 2.0) / half),
            (float) ((b[0] - sx / 2.0) / half), (float) ((b[1] - sy / 2.0) / half), (float) (-(b[2] - sz / 2.0) / half),
        };
    }

    /** The four unit edges round one face of cell (x, y, z), keyed by their lower corner and axis. */
    private static void addFaceEdges(Map<Long, Integer> normals, int x, int y, int z, int face, int[] n) {
        // The face lies in the plane through the cell's corner at +1 along its normal when the normal is positive.
        int px = x + Math.max(0, n[0]);
        int py = y + Math.max(0, n[1]);
        int pz = z + Math.max(0, n[2]);
        int normalAxis = face / 2;
        int a = (normalAxis + 1) % 3;
        int b = (normalAxis + 2) % 3;
        int[] corner = {px, py, pz};
        // Edges along axis a, at offset 0 and 1 on axis b; and along b, at 0 and 1 on a.
        for (int offset = 0; offset <= 1; offset++) {
            int[] along = corner.clone();
            along[b] += offset;
            mark(normals, along, a, face);
            int[] across = corner.clone();
            across[a] += offset;
            mark(normals, across, b, face);
        }
    }

    private static void mark(Map<Long, Integer> normals, int[] start, int axis, int face) {
        long key = axis | ((long) start[0] << 2) | ((long) start[1] << 8) | ((long) start[2] << 14);
        normals.merge(key, 1 << face, (left, right) -> left | right);
    }
}
