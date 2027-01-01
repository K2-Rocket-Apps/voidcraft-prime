package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.warp.WarpShots.Shot;
import org.junit.jupiter.api.Test;

/** Whatever is laid anew under way leads the ship and the camera over; neither is thrown. */
class ChaseCarryTest {

    private static final long MS = 1_000_000L;

    /** Three ships told one after another, half a second apart: her road changes again before she is on the last. */
    @Test
    void oneChangeAfterAnotherNeverThrowsHer() {
        ChaseCarry carry = new ChaseCarry();
        double[][] roads = {{0, 0, 0}, {40, 0, 0}, {40, 30, 0}, {-20, 30, 10}};
        int on = 0;
        double[] before = carry.led(roads[0], 0);
        for (int f = 1; f < 400; f++) {
            long now = 5_000 * MS + f * 16 * MS;
            if (f == 40 || f == 70 || f == 100) {
                carry.changed(roads[on], roads[on + 1], now);
                on++;
            }
            double[] at = carry.led(roads[on], now);
            double step = ChaseRoad.length(ChaseRoad.less(at, before));
            assertTrue(step < 1.8, "thrown " + step + " m at frame " + f);
            before = at;
        }
        assertArrayEquals(roads[3], before, 1e-9, "and in the end she is on the last");
    }

    @Test
    void theCameraIsLedOverToo() {
        ShotCarry carry = new ShotCarry();
        Shot was = new Shot(new double[] {100, 20, -50}, new double[] {0, 5, 0}, 0.2, 1.2);
        Shot is = new Shot(new double[] {10, 60, -90}, new double[] {8, 0, 3}, -0.1, 1);
        long at = 9_000 * MS;
        carry.changed(was, is, 3, at);
        Shot first = carry.led(is, 3, at);
        assertArrayEquals(was.eye(), first.eye(), 1e-9);
        assertArrayEquals(was.at(), first.at(), 1e-9);
        assertEquals(was.roll(), first.roll(), 1e-12);
        assertEquals(was.zoom(), first.zoom(), 1e-12);
        Shot later = carry.led(is, 3, at + 2_000 * MS);
        assertArrayEquals(is.eye(), later.eye(), 1e-9);
        assertEquals(is.zoom(), later.zoom(), 1e-12);
    }

    /** A cut is a cut: nothing of the shot before it is left in the one after. */
    @Test
    void nothingIsCarriedOverACut() {
        ShotCarry carry = new ShotCarry();
        Shot was = new Shot(new double[] {100, 20, -50}, new double[] {0, 5, 0}, 0);
        Shot is = new Shot(new double[] {10, 60, -90}, new double[] {8, 0, 3}, 0);
        carry.changed(was, is, 3, 1_000 * MS);
        assertArrayEquals(is.eye(), carry.led(is, 4, 1_100 * MS).eye(), 0);
        assertArrayEquals(is.eye(), carry.led(is, 3, 1_200 * MS).eye(), 0, "nor when it cuts back");
        assertEquals(null, carry.led(null, 4, 1_300 * MS));
    }

    @Test
    void eachCutHasItsOwnNumber() {
        for (var way : dev.voidcraft.model.warp.Warp.Kind.values()) {
            int cuts = 0;
            int before = ChaseShots.cut(WarpShots.Angle.MOVIE, way, ChaseShots.Viewer.CHASED, 0);
            for (double t = 0; t < ChaseRoad.END; t += 0.05) {
                int cut = ChaseShots.cut(WarpShots.Angle.MOVIE, way, ChaseShots.Viewer.CHASED, t);
                cuts += cut == before ? 0 : 1;
                before = cut;
            }
            assertTrue(cuts >= 6, way + " cuts " + cuts);
        }
    }

    /** The Movie takes in more height when the window is narrow, so that as much is seen to the sides. */
    @Test
    void aNarrowWindowTakesInMore() {
        assertEquals(2 * Math.toDegrees(Math.atan(0.42)), WarpShots.fov(1, 16 / 9.0), 1e-9);
        assertEquals(2 * Math.toDegrees(Math.atan(0.6 / 1.25 * 1.1)), WarpShots.fov(1.1, 1.25), 1e-9);
        assertEquals(2 * Math.toDegrees(Math.atan(0.95)), WarpShots.fov(1, 0.5), 1e-9);
        assertEquals(WarpShots.fov(1), WarpShots.fov(1, 2.4), 1e-9);
    }
}
