package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.warp.TranswarpMotion;
import dev.voidcraft.client.warp.WarpShots;
import org.junit.jupiter.api.Test;

/** How much nearer the Warp camera stands to a big ship, and that standing nearer does not turn it off her. */
class WarpCameraCloserTest {

    @Test
    void smallShipsAreWatchedFromTheMoviesDistance() {
        assertEquals(1.0, WarpCamera.closer(0), 1e-12);
        assertEquals(1.0, WarpCamera.closer(30), 1e-12);
        assertEquals(1.0, WarpCamera.closer(150), 1e-12);
    }

    @Test
    void theBiggestFromNearer() {
        assertEquals(0.62, WarpCamera.closer(450), 1e-12);
        assertEquals(0.62, WarpCamera.closer(523), 1e-12);
        assertEquals(0.62, WarpCamera.closer(1e6), 1e-12);
        assertEquals(0.81, WarpCamera.closer(300), 1e-12, "half way: the smooth step's middle");
    }

    @Test
    void itFallsSmoothlyAndNeverRises() {
        double last = 2;
        for (double la = 0; la <= 600; la += 0.5) {
            double c = WarpCamera.closer(la);
            assertTrue(c <= last + 1e-15, "at " + la);
            assertTrue(c >= 0.62 - 1e-12 && c <= 1 + 1e-12, "at " + la);
            last = c;
        }
    }

    /** Whatever a held angle does while she goes to the hole, it looks the way it was held. */
    @Test
    void aHeldAngleNeverSwings() {
        for (double la : new double[] {30, 523}) {
            for (WarpShots.Angle angle : new WarpShots.Angle[] {WarpShots.Angle.SIDE, WarpShots.Angle.ABOVE}) {
                WarpShots.Shot plain = WarpShots.held(angle, la);
                double wanted = Math.atan2(-plain.eye()[2], -plain.eye()[0]);
                for (double k = -5; k <= 1; k += 0.1) {
                    WarpShots.Shot shot = WarpCamera.held(angle, WarpShots.Flock.alone(la), TranswarpMotion.HOLE_AHEAD,
                            k, Double.NaN);
                    double got = Math.atan2(shot.at()[2] - shot.eye()[2], shot.at()[0] - shot.eye()[0]);
                    assertEquals(0, Math.IEEEremainder(got - wanted, 2 * Math.PI), 1e-9, angle + " at " + k);
                }
            }
        }
    }

    /** Near her while she is alone; as far as the angle needs once the hole has to fit in with her. */
    @Test
    void aHeldAngleStandsBackForTheHole() {
        double la = 523;
        double through = TranswarpMotion.HOLE_AHEAD;
        WarpShots.Flock alone = WarpShots.Flock.alone(la);
        double full = WarpShots.held(WarpShots.Angle.SIDE, la).eye()[0];
        assertEquals(0.62 * full, WarpCamera.held(WarpShots.Angle.SIDE, alone, through, -5, Double.NaN).eye()[0], 1e-6);
        assertEquals(full * WarpShots.back(WarpShots.Angle.SIDE, through, 0, Double.NaN),
                WarpCamera.held(WarpShots.Angle.SIDE, alone, through, 0, Double.NaN).eye()[0], 1e-6);
        assertEquals(0.62 * full, WarpCamera.held(WarpShots.Angle.SIDE, alone, 0, 0, Double.NaN).eye()[0], 1e-6,
                "a warp has no hole");
    }
}
