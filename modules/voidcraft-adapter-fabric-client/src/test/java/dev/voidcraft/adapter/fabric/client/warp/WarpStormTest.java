package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.warp.RiptideMotion;
import dev.voidcraft.client.warp.TranswarpMotion;
import dev.voidcraft.client.warp.TurbulenceMotion;
import dev.voidcraft.client.warp.WarpMotion;
import dev.voidcraft.client.warp.WarpShots;
import java.lang.reflect.Field;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * What {@link WarpStorm} does to her pose, the Warp camera and the crew's sky, from the turbulence the crew were told
 * of: nothing outside it, nothing that moves while motion is reduced. No GL: only the parts that draw nothing.
 */
class WarpStormTest {

    private static final long SEED = 12345;
    private static final double[][] AXES = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}};

    @AfterEach
    void putBack() throws ReflectiveOperationException {
        settings(AccessibilityConfig.defaults());
        // A turbulence told long ago: over.
        WarpClient.visuals().warned(System.nanoTime() - 1_000_000_000_000L, 0);
    }

    /** The settings, without saving them where a player's would be. */
    private static void settings(AccessibilityConfig config) throws ReflectiveOperationException {
        Field current = AccessibilityHolder.class.getDeclaredField("current");
        current.setAccessible(true);
        current.set(null, config);
    }

    private static void reduced(boolean motion, boolean flash) throws ReflectiveOperationException {
        settings(new AccessibilityConfig(motion, flash, false, 1.0, false, true));
    }

    /** @return a clock {@code q} seconds after the turbulence's first blow */
    private static long at(double q) {
        long now = System.nanoTime();
        WarpClient.visuals().warned(now - (long) ((TurbulenceMotion.WARNING + q) * 1e9), SEED);
        return now;
    }

    private static WarpShots.Shot shot() {
        return new WarpShots.Shot(new double[] {100, 20, -150}, new double[] {0, 0, 30}, 0.05);
    }

    @Test
    void outsideItNothingIsTouched() {
        long now = at(TurbulenceMotion.END + 1);
        WarpMotion.Pose p = WarpMotion.underWay(3, false);
        assertSame(TurbulenceMotion.Frame.NONE, WarpStorm.frame(now));
        assertSame(p, WarpStorm.thrown(p, now));
        assertEquals(0, WarpStorm.glare(now), 0);
        assertEquals(0, WarpStorm.rush(now), 0);
        assertSame(AXES, WarpStorm.lean(AXES, now));
        WarpShots.Shot s = shot();
        WarpStorm.shake(s, 60, now);
        assertArrayEquals(shot().eye(), s.eye(), 0);
        assertArrayEquals(shot().at(), s.at(), 0);
    }

    @Test
    void sheIsThrownByIt() {
        long now = at(0.3);
        WarpMotion.Pose p = WarpMotion.underWay(3, false);
        WarpMotion.Pose thrown = WarpStorm.thrown(p, now);
        TurbulenceMotion.Frame f = WarpStorm.frame(now);
        assertNotEquals(0, f.along(), 1e-6);
        assertEquals(p.along() + f.along(), thrown.along(), 1e-12);
        assertEquals(p.right() + f.right(), thrown.right(), 1e-12);
        assertEquals(p.up() + f.up(), thrown.up(), 1e-12);
        assertEquals(p.stretch(), thrown.stretch(), 0, "a blow does not stretch her");
    }

    @Test
    void reducedMotionSheIsNotThrownAndTheCameraDoesNotShake() throws ReflectiveOperationException {
        reduced(true, false);
        for (double q = -2; q < TurbulenceMotion.END; q += 0.05) {
            long now = at(q);
            WarpMotion.Pose p = WarpMotion.underWay(3, true);
            WarpMotion.Pose thrown = WarpStorm.thrown(p, now);
            assertEquals(p.along(), thrown.along(), 1e-12, "at " + q);
            assertEquals(p.right(), thrown.right(), 1e-12, "at " + q);
            assertEquals(p.up(), thrown.up(), 1e-12, "at " + q);
            TranswarpMotion.Pose tp = new TranswarpMotion.Pose(0.1, 0.2, 0.3, 1, true, 0.05, 0, 1);
            TranswarpMotion.Pose tt = WarpStorm.thrown(tp, now);
            assertEquals(tp.roll(), tt.roll(), 1e-12, "at " + q);
            assertEquals(tp.right(), tt.right(), 1e-12, "at " + q);
            RiptideMotion.Pose rp = new RiptideMotion.Pose(0.1, 0.2, 0.3, 1, true, 0.05, 1, 1, 1);
            RiptideMotion.Pose rt = WarpStorm.thrown(rp, now);
            assertEquals(rp.roll(), rt.roll(), 1e-12, "at " + q);
            assertEquals(rp.up(), rt.up(), 1e-12, "at " + q);
            WarpShots.Shot s = shot();
            WarpStorm.shake(s, 300, now);
            assertArrayEquals(shot().eye(), s.eye(), 0, "at " + q);
            assertArrayEquals(shot().at(), s.at(), 0, "at " + q);
            double[][] lean = WarpStorm.lean(AXES, now);
            for (int a = 0; a < 3; a++) {
                assertArrayEquals(AXES[a], lean[a], 1e-12, "the crew's sky does not heel over, at " + q);
            }
        }
    }

    /** Breaking out of it widens the Warp camera's view: a zoom, which reduced motion leaves out. */
    @Test
    void reducedMotionTheViewDoesNotWiden() throws ReflectiveOperationException {
        reduced(true, false);
        for (double q = TurbulenceMotion.CLEAR - 0.2; q < TurbulenceMotion.END; q += 0.05) {
            assertEquals(0, WarpStorm.rush(at(q)), 0, "at " + q);
        }
    }

    @Test
    void theShakeIsAsBigAsSheIs() {
        long now = at(0.2);
        WarpShots.Shot small = shot();
        WarpShots.Shot big = shot();
        WarpStorm.shake(small, 60, now);
        WarpStorm.shake(big, 600, now);
        double moved = Math.abs(small.eye()[0] - shot().eye()[0]) + Math.abs(small.at()[1] - shot().at()[1]);
        assertTrue(moved > 0, "a blow shakes the camera");
        for (int a = 0; a < 2; a++) {
            assertEquals(10 * (small.eye()[a] - shot().eye()[a]), big.eye()[a] - shot().eye()[a], 1e-9);
            assertEquals(10 * (small.at()[a] - shot().at()[a]), big.at()[a] - shot().at()[a], 1e-9);
        }
        assertEquals(shot().eye()[2], big.eye()[2], 0, "along her, the shake leaves the eye");
    }

    @Test
    void reducedFlashDimsTheBlows() throws ReflectiveOperationException {
        long now = at(0.05);
        double full = WarpStorm.glare(now);
        assertTrue(full > 0.05, "the first blow lights the picture");
        reduced(false, true);
        assertEquals(full * 0.3, WarpStorm.glare(now), 1e-9);
    }
}
