package dev.voidcraft.adapter.fabric.client.shield;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.joml.Vector3d;

/** The Plasma shield's shapes, worked out once, as plain numbers. */
final class PlasmaMeshes {

    /** Cells along one edge of the skin's cube. */
    static final int SKIN = 64;
    /** Arcs a hit can have at once, and how many pieces each is drawn in. */
    static final int FLARES = 24;
    static final int FLARE_PIECES = 36;
    /** Sparks of a hit, not counting its glare. */
    static final int SPARKS = 80;

    /** The corners of a square as two triangles. */
    private static final int[][] SQUARE = {{-1, -1}, {1, -1}, {1, 1}, {-1, -1}, {1, 1}, {-1, 1}};

    private PlasmaMeshes() {
    }

    /**
     * One corner of a plate.
     *
     * @param at the corner, a direction
     * @param inward how far in from the plate's rim it is, 0 to 1
     * @param chance the plate's own number, 0 to 1
     * @param middle the plate's middle, a direction
     */
    record Corner(Vector3d at, float inward, float chance, Vector3d middle) {
    }

    /** A ball as a cube blown up, so its triangles are of one size and none crowd at a pole. Triangles, x y z each. */
    static float[] skin() {
        float[] out = new float[6 * SKIN * SKIN * 18];
        int n = 0;
        for (int face = 0; face < 6; face++) {
            for (int j = 0; j < SKIN; j++) {
                for (int i = 0; i < SKIN; i++) {
                    for (int[] corner : SQUARE) {
                        double u = Math.tan((-1 + 2.0 * (i + (corner[0] + 1) / 2) / SKIN) * Math.PI / 4);
                        double v = Math.tan((-1 + 2.0 * (j + (corner[1] + 1) / 2) / SKIN) * Math.PI / 4);
                        double[] p = new double[3];
                        p[face % 3] = face < 3 ? 1 : -1;
                        p[(face + 1) % 3] = u;
                        p[(face + 2) % 3] = v;
                        double length = Math.sqrt(1 + u * u + v * v);
                        for (double each : p) {
                            out[n++] = (float) (each / length);
                        }
                    }
                }
            }
        }
        return out;
    }

    /** Strips: x along an arc from 0 to 1, y across it, z which arc. */
    static float[] flares() {
        float[] out = new float[FLARES * FLARE_PIECES * 18];
        int n = 0;
        for (int arc = 0; arc < FLARES; arc++) {
            for (int piece = 0; piece < FLARE_PIECES; piece++) {
                for (int[] corner : SQUARE) {
                    out[n++] = (piece + (corner[0] + 1) / 2) / (float) FLARE_PIECES;
                    out[n++] = corner[1];
                    out[n++] = arc;
                }
            }
        }
        return out;
    }

    /** Squares: x and y a corner, z which one; 0 is the glare. */
    static float[] sparks() {
        float[] out = new float[(SPARKS + 1) * 18];
        int n = 0;
        for (int spark = 0; spark <= SPARKS; spark++) {
            for (int[] corner : SQUARE) {
                out[n++] = corner[0];
                out[n++] = corner[1];
                out[n++] = spark;
            }
        }
        return out;
    }

    /**
     * A ball broken into uneven plates that fit each other exactly: the cells round the points of a shaken ball, each
     * broken again from a point off its middle. The same every time. Triangles, three corners each.
     */
    static List<Corner> plates() {
        List<Vector3d> points = new ArrayList<>();
        List<int[]> faces = ball(points);
        Random random = new Random(7);
        for (Vector3d point : points) {
            point.add((random.nextDouble() - 0.5) * 0.26, (random.nextDouble() - 0.5) * 0.26,
                    (random.nextDouble() - 0.5) * 0.26).normalize();
        }
        List<List<Vector3d>> cells = new ArrayList<>();
        points.forEach(point -> cells.add(new ArrayList<>()));
        for (int[] face : faces) {
            Vector3d middle = new Vector3d(points.get(face[0])).add(points.get(face[1])).add(points.get(face[2]))
                    .normalize();
            for (int point : face) {
                cells.get(point).add(middle);
            }
        }
        List<Corner> out = new ArrayList<>();
        for (List<Vector3d> cell : cells) {
            breakUp(cell, random, out);
        }
        return out;
    }

    private static void breakUp(List<Vector3d> rim, Random random, List<Corner> out) {
        Vector3d middle = new Vector3d();
        rim.forEach(middle::add);
        middle.normalize();
        Vector3d right = new Vector3d(middle)
                .cross(Math.abs(middle.y) < 0.8 ? new Vector3d(0, 1, 0) : new Vector3d(1, 0, 0)).normalize();
        Vector3d up = new Vector3d(middle).cross(right);
        rim.sort(Comparator.comparingDouble(point -> Math.atan2(point.dot(up), point.dot(right))));
        Vector3d from = new Vector3d(middle).add(new Vector3d(right).mul((random.nextDouble() - 0.5) * 0.1))
                .add(new Vector3d(up).mul((random.nextDouble() - 0.5) * 0.1)).normalize();
        int first = random.nextInt(rim.size());
        int done = 0;
        while (done < rim.size()) {
            int take = Math.min(rim.size() - done, 1 + random.nextInt(3));
            if (rim.size() - done - take == 1) {
                take++;
            }
            List<Vector3d> plate = new ArrayList<>();
            plate.add(from);
            for (int i = 0; i <= take; i++) {
                plate.add(rim.get((first + done + i) % rim.size()));
            }
            Vector3d centre = new Vector3d();
            plate.forEach(centre::add);
            centre.normalize();
            float chance = random.nextFloat();
            for (int i = 0; i < plate.size(); i++) {
                out.add(new Corner(centre, 1, chance, centre));
                out.add(new Corner(plate.get(i), 0, chance, centre));
                out.add(new Corner(plate.get((i + 1) % plate.size()), 0, chance, centre));
            }
            done += take;
        }
    }

    /** A twenty-sided ball with every face cut in four, twice. */
    private static List<int[]> ball(List<Vector3d> points) {
        double g = (1 + Math.sqrt(5)) / 2;
        double[][] corners = {{-1, g, 0}, {1, g, 0}, {-1, -g, 0}, {1, -g, 0}, {0, -1, g}, {0, 1, g}, {0, -1, -g},
            {0, 1, -g}, {g, 0, -1}, {g, 0, 1}, {-g, 0, -1}, {-g, 0, 1}};
        for (double[] corner : corners) {
            points.add(new Vector3d(corner[0], corner[1], corner[2]).normalize());
        }
        List<int[]> faces = List.of(new int[][] {{0, 11, 5}, {0, 5, 1}, {0, 1, 7}, {0, 7, 10}, {0, 10, 11},
            {1, 5, 9}, {5, 11, 4}, {11, 10, 2}, {10, 7, 6}, {7, 1, 8}, {3, 9, 4}, {3, 4, 2}, {3, 2, 6}, {3, 6, 8},
            {3, 8, 9}, {4, 9, 5}, {2, 4, 11}, {6, 2, 10}, {8, 6, 7}, {9, 8, 1}});
        for (int cut = 0; cut < 2; cut++) {
            Map<Long, Integer> halves = new HashMap<>();
            List<int[]> finer = new ArrayList<>();
            for (int[] face : faces) {
                int[] half = new int[3];
                for (int i = 0; i < 3; i++) {
                    int a = Math.min(face[i], face[(i + 1) % 3]);
                    int b = Math.max(face[i], face[(i + 1) % 3]);
                    half[i] = halves.computeIfAbsent((long) a << 32 | b, edge -> {
                        points.add(new Vector3d(points.get(a)).add(points.get(b)).normalize());
                        return points.size() - 1;
                    });
                }
                finer.add(new int[] {face[0], half[0], half[2]});
                finer.add(new int[] {face[1], half[1], half[0]});
                finer.add(new int[] {face[2], half[2], half[1]});
                finer.add(half);
            }
            faces = finer;
        }
        return faces;
    }
}
