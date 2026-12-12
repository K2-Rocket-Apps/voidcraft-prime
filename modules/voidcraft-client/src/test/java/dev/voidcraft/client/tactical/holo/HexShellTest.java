package dev.voidcraft.client.tactical.holo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0135 Amendment 3: the shield's hex-cell sphere, and which face each cell lies on. */
class HexShellTest {

    @Test
    @DisplayName("the cells are twelve pentagons and the rest hexagons: 42, 162 and 642 of them")
    void cellCounts() {
        int[] expected = {12, 42, 162, 642};
        for (int subdivisions = 0; subdivisions < expected.length; subdivisions++) {
            List<HexShell.Cell> cells = HexShell.cells(subdivisions);
            assertEquals(expected[subdivisions], cells.size());
            long pentagons = cells.stream().filter(cell -> cell.corners().length == 5).count();
            assertEquals(12, pentagons);
            if (subdivisions > 0) {
                assertTrue(cells.stream().allMatch(cell -> cell.corners().length == 5 || cell.corners().length == 6));
            }
        }
    }

    @Test
    @DisplayName("every cell and corner lies on the unit sphere, and a cell's corners surround its direction")
    void onTheSphere() {
        for (HexShell.Cell cell : HexShell.cells(2)) {
            assertEquals(1.0, length(cell.direction()), 1.0e-9);
            double[] sum = new double[3];
            for (double[] corner : cell.corners()) {
                assertEquals(1.0, length(corner), 1.0e-9);
                double along = corner[0] * cell.direction()[0] + corner[1] * cell.direction()[1]
                        + corner[2] * cell.direction()[2];
                assertTrue(along > 0.9, "a corner is close to its cell");
                for (int axis = 0; axis < 3; axis++) {
                    sum[axis] += corner[axis];
                }
            }
            double mean = length(sum);
            assertTrue((sum[0] * cell.direction()[0] + sum[1] * cell.direction()[1] + sum[2] * cell.direction()[2])
                    / mean > 0.999, "the corners' middle is the cell's own direction");
        }
    }

    @Test
    @DisplayName("a face is the dominant axis, in ShieldRegion's order: forward, aft, port, starboard, dorsal, ventral")
    void faces() {
        assertEquals(0, HexShell.faceOf(0.1, 0.2, 0.9));
        assertEquals(1, HexShell.faceOf(0.1, 0.2, -0.9));
        assertEquals(2, HexShell.faceOf(0.9, 0.2, 0.1));
        assertEquals(3, HexShell.faceOf(-0.9, 0.2, 0.1));
        assertEquals(4, HexShell.faceOf(0.1, 0.9, 0.2));
        assertEquals(5, HexShell.faceOf(0.1, -0.9, 0.2));
        int[] count = new int[6];
        for (HexShell.Cell cell : HexShell.cells(3)) {
            assertEquals(HexShell.faceOf(cell.direction()[0], cell.direction()[1], cell.direction()[2]), cell.face());
            count[cell.face()]++;
        }
        for (int face = 0; face < 6; face++) {
            assertTrue(count[face] > 80, "every face has its share of the 642 cells");
        }
    }

    @Test
    @DisplayName("the cells are built once and shared; a subdivision outside 0..4 is refused")
    void sharedAndBounded() {
        assertSame(HexShell.cells(2), HexShell.cells(2));
        assertThrows(IllegalArgumentException.class, () -> HexShell.cells(5));
        assertThrows(IllegalArgumentException.class, () -> HexShell.cells(-1));
    }

    private static double length(double[] v) {
        return Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
    }
}
