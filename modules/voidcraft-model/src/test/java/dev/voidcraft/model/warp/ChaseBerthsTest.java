package dev.voidcraft.model.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The Movie's places and beats for a chase, checked against what its own code gives. */
class ChaseBerthsTest {

    private static final double[] ENDEAVOUR = {26, 14, 64};
    private static final double[] COSCO = {60, 74, 400};
    private static final double[] RUNABOUT = {9, 6, 14};

    /**
     * The approach the films are told is as long as the lane has time for: the Movie's 17 s when it has, shorter when
     * not, never under the film's last 6 s (close astern at the Movie's 11 s, touching at 13, leaning on the wall from
     * 4 s before the tear, the last of five 4.9 s before), and never under the 5 s her joins are locked ahead.
     */
    @Test
    void theApproachIsAsLongAsThereIsTimeFor() {
        assertEquals(340, ChaseBerths.approach(1_000));
        assertEquals(340, ChaseBerths.approach(340));
        assertEquals(200, ChaseBerths.approach(200));
        assertEquals(ChaseBerths.APPROACH_FLOOR_TICKS, ChaseBerths.approach(10));
        assertEquals(ChaseBerths.APPROACH_FLOOR_TICKS, ChaseBerths.approach(-500));
        assertEquals(120, ChaseBerths.APPROACH_FLOOR_TICKS);
        for (Warp.Kind kind : Warp.Kind.values()) {
            double lastLeans = 4.0 + ChaseBerths.delay(kind, ChaseBerths.MOST - 1) / 2;
            assertTrue(ChaseBerths.APPROACH_FLOOR_TICKS / 20.0 > lastLeans, kind + ": the lean is seen whole");
        }
    }

    @Test
    void theyBreakInOneAfterAnotherAsInTheMovie() {
        int[][] ticks = {{0, 9, 16, 24, 31}, {0, 7, 13, 19, 25}, {0, 11, 19, 29, 37}};
        for (Warp.Kind kind : List.of(Warp.Kind.NORMAL, Warp.Kind.TRANSWARP, Warp.Kind.RIPTIDE)) {
            for (int n = 0; n < ChaseBerths.MOST; n++) {
                assertEquals(ticks[kind.ordinal()][n], ChaseBerths.beat(kind, n), kind + " " + n);
            }
        }
    }

    @Test
    void theMoviesOwnFiveEachGetTheirBerth() {
        Set<Integer> berths = new HashSet<>(List.of(ChaseBerths.of(0, 0), ChaseBerths.of(1, 0), ChaseBerths.of(2, 0),
                ChaseBerths.of(0, 1), ChaseBerths.of(0, 2)));
        assertEquals(Set.of(0, 1, 2, 3, 4), berths);
        assertEquals(0, ChaseBerths.of(0, 0), "the first comes in on her quarter");
    }

    @Test
    void oneAloneFliesWhereTheMovieHasHer() {
        // stageInv by hand for two Endeavours: La 64, L 90, R = (13+83.2+9, max(7+44.8, 41.4), 45+67.2+16.2).
        double[] r = ChaseBerths.bubble(ENDEAVOUR, ChaseBerths.length(ENDEAVOUR), 1);
        assertArrayEquals(new double[] {105.2, 51.8, 128.4}, r, 1e-9);
        assertArrayEquals(new double[] {105.2 * 0.56, 51.8 * 0.2, -128.4 * 0.3},
                ChaseBerths.rest(Warp.Kind.NORMAL, 0, ENDEAVOUR, 64, 1), 1e-9);
    }

    @Test
    void aHoleIsInTheWallAndTheTunnelHasOne() {
        double[] r = ChaseBerths.bubble(ENDEAVOUR, 64, 5);
        for (int n = 0; n < ChaseBerths.MOST; n++) {
            double[] h = ChaseBerths.hole(Warp.Kind.NORMAL, n, ENDEAVOUR, 64, 5, ENDEAVOUR);
            assertEquals(1, Math.pow(h[0] / r[0], 2) + Math.pow(h[1] / r[1], 2) + Math.pow(h[2] / r[2], 2), 1e-9);
            assertArrayEquals(ChaseBerths.hole(Warp.Kind.TRANSWARP, 0, ENDEAVOUR, 64, 5, ENDEAVOUR),
                    ChaseBerths.hole(Warp.Kind.TRANSWARP, n, ENDEAVOUR, 64, 5, ENDEAVOUR), 1e-9, "all by the one hole");
        }
    }

    @Test
    void nobodyIsPutInAnybodyWhateverTheirSizes() {
        for (Warp.Kind kind : Warp.Kind.values()) {
            for (double[] host : List.of(ENDEAVOUR, COSCO, RUNABOUT)) {
                for (double[] guest : List.of(ENDEAVOUR, COSCO, RUNABOUT)) {
                    List<double[][]> there = new ArrayList<>();
                    there.add(new double[][] {{0, 0, 0}, host});
                    for (int n = 0; n < ChaseBerths.MOST; n++) {
                        double[] rest = ChaseBerths.rest(kind, n, host, ChaseBerths.length(guest), ChaseBerths.MOST);
                        double[] at = ChaseBerths.clear(rest, guest, there);
                        for (double[][] other : there) {
                            assertTrue(apart(at, guest, other), kind + " berth " + n);
                        }
                        there.add(new double[][] {at, guest});
                    }
                }
            }
        }
    }

    @Test
    void fiveOfOneSizeNeedNoRoomMade() {
        for (Warp.Kind kind : Warp.Kind.values()) {
            List<double[][]> there = new ArrayList<>();
            there.add(new double[][] {{0, 0, 0}, ENDEAVOUR});
            for (int n = 0; n < ChaseBerths.MOST; n++) {
                double[] rest = ChaseBerths.rest(kind, n, ENDEAVOUR, 64, ChaseBerths.MOST);
                assertArrayEquals(rest, ChaseBerths.clear(rest, ENDEAVOUR, there), 1e-9, kind + " berth " + n);
                there.add(new double[][] {rest, ENDEAVOUR});
            }
        }
    }

    private static boolean apart(double[] at, double[] size, double[][] other) {
        for (int a = 0; a < 3; a++) {
            if (Math.abs(at[a] - other[0][a]) >= (size[a] + other[1][a]) / 2 + ChaseBerths.ROOM) {
                return true;
            }
        }
        return false;
    }
}
