package dev.voidcraft.adapter.fabric.client.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PlasmaMeshesTest {

    private static double area(Vector3d a, Vector3d b, Vector3d c) {
        return new Vector3d(b).sub(a).cross(new Vector3d(c).sub(a)).length() / 2;
    }

    /**
     * Welds corners closer than {@code within} into one point, and counts how many triangles share each edge. A
     * triangle is three corners in a row.
     */
    private static final class Edges {
        private final double within;
        private final List<Vector3d> points = new ArrayList<>();
        private final Map<List<Long>, List<Integer>> grid = new HashMap<>();
        private final Map<Long, Integer> shared = new HashMap<>();
        private int triangles;

        Edges(double within) {
            this.within = within;
        }

        private int weld(Vector3d at) {
            long x = Math.round(at.x / (4 * within));
            long y = Math.round(at.y / (4 * within));
            long z = Math.round(at.z / (4 * within));
            for (long dx = -1; dx <= 1; dx++) {
                for (long dy = -1; dy <= 1; dy++) {
                    for (long dz = -1; dz <= 1; dz++) {
                        for (int index : grid.getOrDefault(List.of(x + dx, y + dy, z + dz), List.of())) {
                            if (points.get(index).distance(at) <= within) {
                                return index;
                            }
                        }
                    }
                }
            }
            points.add(new Vector3d(at));
            grid.computeIfAbsent(List.of(x, y, z), cell -> new ArrayList<>()).add(points.size() - 1);
            return points.size() - 1;
        }

        void triangle(Vector3d a, Vector3d b, Vector3d c) {
            int[] corner = {weld(a), weld(b), weld(c)};
            assertTrue(corner[0] != corner[1] && corner[1] != corner[2] && corner[2] != corner[0],
                    "a triangle with two corners in one place: " + a + " " + b + " " + c);
            for (int i = 0; i < 3; i++) {
                int one = Math.min(corner[i], corner[(i + 1) % 3]);
                int other = Math.max(corner[i], corner[(i + 1) % 3]);
                shared.merge((long) one << 32 | other, 1, Integer::sum);
            }
            triangles++;
        }

        /**
         * A closed surface with no hole and no flap: every edge is shared by exactly two triangles. And it is one
         * ball, not a ball with a handle or two balls: V - E + F = 2.
         */
        void assertClosedBall() {
            Map<Integer, Integer> byCount = new HashMap<>();
            shared.values().forEach(count -> byCount.merge(count, 1, Integer::sum));
            assertEquals(Map.of(2, shared.size()), byCount,
                    "edges by how many triangles share them (1 is a hole's rim, 3 or more an overlap)");
            assertEquals(2, points.size() - shared.size() + triangles, "Euler characteristic: V "
                    + points.size() + ", E " + shared.size() + ", F " + triangles);
        }
    }

    @Test
    @DisplayName("the plates fit together into the whole ball: no hole, no overlap")
    void platesCoverTheBall() {
        List<PlasmaMeshes.Corner> corners = PlasmaMeshes.plates();
        assertEquals(0, corners.size() % 3);
        double all = 0;
        for (int i = 0; i < corners.size(); i += 3) {
            all += area(corners.get(i).at(), corners.get(i + 1).at(), corners.get(i + 2).at());
        }
        assertEquals(4 * Math.PI, all, 0.35, "flat plates measure a little under the ball");
    }

    @Test
    @DisplayName("the plates meet edge to edge: every edge is shared by exactly two triangles, and they make one ball")
    void platesMeetEdgeToEdge() {
        List<PlasmaMeshes.Corner> corners = PlasmaMeshes.plates();
        // Plates share their corners exactly: a rim corner is one face's middle, the same for every plate round it.
        Edges edges = new Edges(1.0e-9);
        for (int i = 0; i < corners.size(); i += 3) {
            edges.triangle(corners.get(i).at(), corners.get(i + 1).at(), corners.get(i + 2).at());
        }
        edges.assertClosedBall();
    }

    @Test
    @DisplayName("some hundreds of plates, each corner on the ball, each with a rim and a middle")
    void platesAreWhole() {
        List<PlasmaMeshes.Corner> corners = PlasmaMeshes.plates();
        long plates = corners.stream().map(PlasmaMeshes.Corner::middle).distinct().count();
        assertTrue(plates > 250 && plates < 700, "plates: " + plates);
        for (PlasmaMeshes.Corner corner : corners) {
            assertEquals(1.0, corner.at().length(), 1.0e-6);
            assertEquals(corner.inward() == 1.0f, corner.at().equals(corner.middle()));
        }
    }

    @Test
    @DisplayName("the skin is a closed ball of even triangles")
    void skinIsABall() {
        float[] skin = PlasmaMeshes.skin();
        double all = 0;
        double least = Double.MAX_VALUE;
        double most = 0;
        for (int i = 0; i < skin.length; i += 9) {
            Vector3d a = new Vector3d(skin[i], skin[i + 1], skin[i + 2]);
            Vector3d b = new Vector3d(skin[i + 3], skin[i + 4], skin[i + 5]);
            Vector3d c = new Vector3d(skin[i + 6], skin[i + 7], skin[i + 8]);
            assertEquals(1.0, a.length(), 1.0e-5);
            double one = area(a, b, c);
            all += one;
            least = Math.min(least, one);
            most = Math.max(most, one);
        }
        assertEquals(4 * Math.PI, all, 0.02);
        assertTrue(most < 2.5 * least, "no triangle is much larger than another");
    }

    @Test
    @DisplayName("the skin is closed: every edge is shared by exactly two triangles, the cube's seams too")
    void skinIsClosed() {
        float[] skin = PlasmaMeshes.skin();
        assertEquals(0, skin.length % 9);
        // A corner on a seam is worked out on each of its faces, so two of them can differ in the last bit of a float;
        // corners that are distinct are a few hundredths apart.
        Edges edges = new Edges(1.0e-5);
        for (int i = 0; i < skin.length; i += 9) {
            edges.triangle(new Vector3d(skin[i], skin[i + 1], skin[i + 2]),
                    new Vector3d(skin[i + 3], skin[i + 4], skin[i + 5]),
                    new Vector3d(skin[i + 6], skin[i + 7], skin[i + 8]));
        }
        edges.assertClosedBall();
        assertEquals(6 * PlasmaMeshes.SKIN * PlasmaMeshes.SKIN + 2, edges.points.size(), "a cube's grid of corners");
    }
}
