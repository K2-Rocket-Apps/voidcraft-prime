package dev.voidcraft.client.tactical.holo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The hex-cell sphere a shield is drawn as (ADR-0135 Amendment 3): the dual of a subdivided icosahedron, twelve
 * pentagons and the rest hexagons, each cell knowing which of a ship's six faces it lies on.
 *
 * <p>The face is the dominant axis of the cell's own direction, in {@code ShieldRegion}'s order: forward
 * ({@code +Z}), aft, port ({@code +X}), starboard, dorsal ({@code +Y}), ventral.
 */
public final class HexShell {

    /** One cell: its outward direction, its corners on the unit sphere in order round it, and its face. */
    public record Cell(double[] direction, double[][] corners, int face, double jitter) {
    }

    private static final Map<Integer, List<Cell>> CACHE = new HashMap<>();

    private HexShell() {
    }

    /**
     * @param subdivisions how many times the icosahedron is split, 0 to 4; 2 gives 162 cells, 3 gives 642
     * @return the cells, shared and never changed
     */
    public static synchronized List<Cell> cells(int subdivisions) {
        if (subdivisions < 0 || subdivisions > 4) {
            throw new IllegalArgumentException("subdivisions must be 0 to 4, got " + subdivisions);
        }
        return CACHE.computeIfAbsent(subdivisions, HexShell::build);
    }

    /**
     * @param x a direction
     * @param y a direction
     * @param z a direction
     * @return the face it points through: 0 forward, 1 aft, 2 port, 3 starboard, 4 dorsal, 5 ventral
     */
    public static int faceOf(double x, double y, double z) {
        double ax = Math.abs(x);
        double ay = Math.abs(y);
        double az = Math.abs(z);
        if (az >= ax && az >= ay) {
            return z > 0 ? 0 : 1;
        }
        if (ax >= ay) {
            return x > 0 ? 2 : 3;
        }
        return y > 0 ? 4 : 5;
    }

    private static List<Cell> build(int subdivisions) {
        double t = (1.0 + Math.sqrt(5.0)) / 2.0;
        List<double[]> vertices = new ArrayList<>();
        for (double[] v : new double[][] {{-1, t, 0}, {1, t, 0}, {-1, -t, 0}, {1, -t, 0}, {0, -1, t}, {0, 1, t},
            {0, -1, -t}, {0, 1, -t}, {t, 0, -1}, {t, 0, 1}, {-t, 0, -1}, {-t, 0, 1}}) {
            vertices.add(unit(v[0], v[1], v[2]));
        }
        List<int[]> faces = new ArrayList<>(Arrays.asList(new int[][] {{0, 11, 5}, {0, 5, 1}, {0, 1, 7}, {0, 7, 10},
            {0, 10, 11}, {1, 5, 9}, {5, 11, 4}, {11, 10, 2}, {10, 7, 6}, {7, 1, 8}, {3, 9, 4}, {3, 4, 2}, {3, 2, 6},
            {3, 6, 8}, {3, 8, 9}, {4, 9, 5}, {2, 4, 11}, {6, 2, 10}, {8, 6, 7}, {9, 8, 1}}));
        for (int pass = 0; pass < subdivisions; pass++) {
            Map<Long, Integer> middles = new HashMap<>();
            List<int[]> split = new ArrayList<>(faces.size() * 4);
            for (int[] face : faces) {
                int ab = middle(vertices, middles, face[0], face[1]);
                int bc = middle(vertices, middles, face[1], face[2]);
                int ca = middle(vertices, middles, face[2], face[0]);
                split.add(new int[] {face[0], ab, ca});
                split.add(new int[] {face[1], bc, ab});
                split.add(new int[] {face[2], ca, bc});
                split.add(new int[] {ab, bc, ca});
            }
            faces = split;
        }
        double[][] centroids = new double[faces.size()][];
        List<List<Integer>> around = new ArrayList<>();
        for (int i = 0; i < vertices.size(); i++) {
            around.add(new ArrayList<>());
        }
        for (int i = 0; i < faces.size(); i++) {
            int[] face = faces.get(i);
            double[] a = vertices.get(face[0]);
            double[] b = vertices.get(face[1]);
            double[] c = vertices.get(face[2]);
            centroids[i] = unit(a[0] + b[0] + c[0], a[1] + b[1] + c[1], a[2] + b[2] + c[2]);
            for (int vertex : face) {
                around.get(vertex).add(i);
            }
        }
        List<Cell> cells = new ArrayList<>(vertices.size());
        long seed = 7;
        for (int i = 0; i < vertices.size(); i++) {
            double[] v = vertices.get(i);
            double[] a = Math.abs(v[1]) < 0.9 ? cross(v, new double[] {0, 1, 0}) : cross(v, new double[] {1, 0, 0});
            double[] u = unit(a[0], a[1], a[2]);
            double[] w = cross(v, u);
            List<Integer> ring = around.get(i);
            ring.sort((p, q) -> Double.compare(angle(centroids[p], u, w), angle(centroids[q], u, w)));
            double[][] corners = new double[ring.size()][];
            for (int k = 0; k < corners.length; k++) {
                corners[k] = centroids[ring.get(k)];
            }
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            cells.add(new Cell(v, corners, faceOf(v[0], v[1], v[2]), ((seed >>> 33) % 1000) / 1000.0));
        }
        return List.copyOf(cells);
    }

    private static int middle(List<double[]> vertices, Map<Long, Integer> middles, int a, int b) {
        long key = a < b ? ((long) a << 32) | b : ((long) b << 32) | a;
        Integer known = middles.get(key);
        if (known != null) {
            return known;
        }
        double[] p = vertices.get(a);
        double[] q = vertices.get(b);
        vertices.add(unit(p[0] + q[0], p[1] + q[1], p[2] + q[2]));
        middles.put(key, vertices.size() - 1);
        return vertices.size() - 1;
    }

    private static double angle(double[] point, double[] u, double[] w) {
        return Math.atan2(point[0] * w[0] + point[1] * w[1] + point[2] * w[2],
                point[0] * u[0] + point[1] * u[1] + point[2] * u[2]);
    }

    private static double[] cross(double[] a, double[] b) {
        return new double[] {a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static double[] unit(double x, double y, double z) {
        double length = Math.sqrt(x * x + y * y + z * z);
        return new double[] {x / length, y / length, z / length};
    }
}
