package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** The shapes a warp is drawn with from outside: the cage's blocks, and a box and a square for its light. */
class OutsideCubesTest {

    private record Corner(double x, double y, double z, int number, int face) { }

    private static List<Corner> cage(boolean fine) {
        List<Corner> corners = new ArrayList<>();
        OutsideCubes.cage(fine, (x, y, z, number, face) -> corners.add(new Corner(x, y, z, number, face)));
        return corners;
    }

    /** The outward side of a face, as its corners run round. */
    private static double[] side(Corner a, Corner b, Corner c) {
        double ux = b.x - a.x;
        double uy = b.y - a.y;
        double uz = b.z - a.z;
        double vx = c.x - b.x;
        double vy = c.y - b.y;
        double vz = c.z - b.z;
        return new double[] {uy * vz - uz * vy, uz * vx - ux * vz, ux * vy - uy * vx};
    }

    /** Checks one box, and whether it is seen from outside or from within. */
    private static void box(List<Corner> corners, double low, int seen) {
        assertEquals(24, corners.size());
        for (int face = 0; face < 6; face++) {
            List<Corner> four = corners.subList(face * 4, face * 4 + 4);
            double[] side = side(four.get(0), four.get(1), four.get(2));
            for (int axis = 0; axis < 3; axis++) {
                double sign = axis != face / 2 ? 0 : (face & 1) == 0 ? -1 : 1;
                assertEquals(sign * seen, Math.signum(side[axis]), 0, "face " + face);
            }
            for (Corner corner : four) {
                assertEquals(face, corner.face);
                double at = face / 2 == 0 ? corner.x : face / 2 == 1 ? corner.y : corner.z;
                assertEquals((face & 1) == 0 ? low : 1, at, 0, "it is on its own side");
            }
            assertEquals(4, four.stream().distinct().count());
        }
    }

    @Test
    void theCageIsEveryBlockOnceAsABoxSeenFromOutside() {
        List<Corner> corners = cage(true);
        assertEquals(1_792, OutsideCubes.blocks(true), "the prototype's own number");
        assertEquals(1_792 * 24, corners.size());
        for (int block = 0; block < 1_792; block++) {
            List<Corner> box = corners.subList(block * 24, block * 24 + 24);
            box(box, -1, 1);
            int number = block;
            assertTrue(box.stream().allMatch(corner -> corner.number == number));
        }
    }

    @Test
    void theCoarseCageHasLessThanHalfOfItAndEveryCollarStill() {
        List<Corner> corners = cage(false);
        assertEquals(OutsideCubes.blocks(false) * 24, corners.size());
        assertTrue(corners.size() < 1_792 * 24 / 2);
        TreeMap<Integer, Integer> batches = new TreeMap<>();
        for (int i = 0; i < corners.size(); i += 24) {
            batches.merge(corners.get(i).number / 128, 1, Integer::sum);
        }
        assertEquals(14, batches.size());
        for (int ring = 0; ring < 11; ring++) {
            assertEquals(60, batches.get(ring), "its inner layer is whole");
        }
    }

    @Test
    void theLightsBoxIsSeenFromWithinAndTheSquareLiesAcrossTheAxis() {
        List<Corner> corners = new ArrayList<>();
        OutsideCubes.inside((x, y, z, number, face) -> corners.add(new Corner(x, y, z, number, face)));
        box(corners, 0, -1);
        corners.clear();
        OutsideCubes.square((x, y, z, number, face) -> corners.add(new Corner(x, y, z, number, face)));
        assertEquals(4, corners.stream().distinct().count());
        assertTrue(corners.stream().allMatch(c -> c.z == 0 && (c.x == 0 || c.x == 1) && (c.y == 0 || c.y == 1)));
        assertEquals(1, side(corners.get(0), corners.get(1), corners.get(2))[2], 0);
    }
}
