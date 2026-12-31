package dev.voidcraft.adapter.fabric.client.navigation;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Where the star map's warp marks are drawn: a scanner reads kilometres on a map that is millions of them wide. */
class NavWarpMarksTest {
    private static final double[] SHIP = {200, 120};

    private static double far(double[] a, double[] b) {
        return Math.hypot(a[0] - b[0], a[1] - b[1]);
    }

    @Test
    void aMarkWithRoomToItselfStandsWhereItIs() {
        List<double[]> put = NavWarpMarks.places(List.of(new NavWarpMarks.Spot(300, 40, 1, 0, false)), SHIP);
        assertArrayEquals(new double[] {300, 40}, put.get(0), 1e-9);
    }

    @Test
    void oneOnTopOfHerIsMovedOutTheWayItReallyLies() {
        List<double[]> put = NavWarpMarks.places(List.of(new NavWarpMarks.Spot(200.01, 120, 1, 0, false),
                new NavWarpMarks.Spot(200, 119.99, 0, -1, false)), SHIP);
        assertArrayEquals(new double[] {200 + NavWarpMarks.CLEAR, 120}, put.get(0), 1e-6, "east of her");
        assertArrayEquals(new double[] {200, 120 - NavWarpMarks.CLEAR}, put.get(1), 1e-6, "north of her");
    }

    @Test
    void asManyAsThereCanBeAreAllToldApartAndNearHer() {
        List<NavWarpMarks.Spot> spots = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            spots.add(new NavWarpMarks.Spot(200, 120, 0.6, 0.8, false));
        }
        List<double[]> put = NavWarpMarks.places(spots, SHIP);
        for (int i = 0; i < put.size(); i++) {
            assertTrue(far(put.get(i), SHIP) >= NavWarpMarks.CLEAR - 1e-6, "off her own mark");
            assertTrue(far(put.get(i), SHIP) <= 70, "and near her: " + far(put.get(i), SHIP));
            for (int j = 0; j < i; j++) {
                assertTrue(far(put.get(i), put.get(j)) >= NavWarpMarks.APART - 1e-6, i + " and " + j);
            }
        }
    }

    @Test
    void thoseOnOneLaneStandInARowAlongIt() {
        NavWarpMarks.Spot spot = new NavWarpMarks.Spot(50, 60, 0, 1, true);
        List<double[]> put = NavWarpMarks.places(List.of(spot, spot, spot), null);
        for (int i = 0; i < 3; i++) {
            assertArrayEquals(new double[] {50, 60 + i * NavWarpMarks.APART}, put.get(i), 1e-9);
        }
    }

    @Test
    void theOneUnderTheMouseIsTheNearest() {
        List<double[]> put = List.of(new double[] {10, 10}, new double[] {22, 10});
        assertEquals(1, NavWarpMarks.hit(put, 18, 10));
        assertEquals(0, NavWarpMarks.hit(put, 9, 12));
        assertEquals(-1, NavWarpMarks.hit(put, 60, 60));
    }
}
