package dev.voidcraft.client.seat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;

class FighterMouseTest {
    @Test
    void directMouseUsesMinecraftLookScaleAndNeverRetainsCursorDisplacement() {
        FighterMouse mouse = new FighterMouse();
        mouse.beginFrame(0);
        mouse.consume(1);
        mouse.add(6, -4);
        mouse.beginFrame(50_000_000L);
        FighterMouse.Axes axes = mouse.consume(1);
        assertEquals(6 * 0.15, -axes.yaw() / 127.0 * 90 * 0.05, 0.02);
        assertEquals(-4 * 0.15, axes.pitch() / 127.0 * 90 * 0.05, 0.02);
        mouse.beginFrame(100_000_000L);
        assertEquals(new FighterMouse.Axes(0, 0), mouse.consume(1), "no position stick or queued target turn");
    }

    @Test
    void theSameMouseSpeedProducesTheSameDemandAtDifferentSampleIntervals() {
        for (long elapsed : new long[] {16_666_667L, 33_333_333L, 50_000_000L, 66_666_667L, 100_000_000L}) {
            FighterMouse mouse = new FighterMouse();
            mouse.beginFrame(0);
            mouse.consume(1);
            mouse.add(400.0 * elapsed / 1e9, 200.0 * elapsed / 1e9);
            mouse.beginFrame(elapsed);
            assertEquals(new FighterMouse.Axes(42, -85), mouse.consume(1), "sample interval " + elapsed);
            assertEquals(new FighterMouse.Axes(42, -85), mouse.consume(1), "catch-up tick retains normalized rate");
        }
    }

    @Test
    void resumingAfterFocusResetDoesNotDiluteNewMotionByTheTimeSpentPaused() {
        FighterMouse mouse = new FighterMouse();
        mouse.beginFrame(0);
        mouse.consume(1);
        mouse.beginFrame(10_000_000_000L);
        mouse.reset();
        mouse.add(20, 10);
        mouse.beginFrame(10_050_000_000L);
        assertEquals(new FighterMouse.Axes(42, -85), mouse.consume(1));
    }

    @Test
    void catchUpTicksCannotReplaceTheFramesMouseDemandWithNeutral() {
        FighterMouse mouse = new FighterMouse();
        mouse.add(20, 10);
        FighterMouse.Axes first = mouse.consume(1);
        assertEquals(first, mouse.consume(1));
        assertEquals(first, mouse.consume(1));
        mouse.beginFrame(50_000_000L);
        assertEquals(new FighterMouse.Axes(0, 0), mouse.consume(1));
    }

    @Test
    void lateMouseEventsWaitForTheNextFrameAndAreConsumedOnlyOnce() {
        FighterMouse mouse = new FighterMouse();
        mouse.add(20, 10);
        FighterMouse.Axes first = mouse.consume(1);
        mouse.add(-10, -20);
        assertEquals(first, mouse.consume(1));
        mouse.beginFrame(50_000_000L);
        assertEquals(new FighterMouse.Axes(-85, 42), mouse.consume(1));
        mouse.beginFrame(50_000_000L);
        assertEquals(new FighterMouse.Axes(0, 0), mouse.consume(1));
    }

    @Test
    void focusResetClearsAnAlreadyConsumedFrameImmediately() {
        FighterMouse mouse = new FighterMouse();
        mouse.add(20, 10);
        mouse.consume(1);
        mouse.reset();
        assertEquals(new FighterMouse.Axes(0, 0), mouse.consume(1));
    }

    @Test
    void rightMouseYawsStarboardAndDownMousePitchesDown() {
        FighterMouse mouse = new FighterMouse();
        mouse.add(20, 10);
        FighterMouse.Axes axes = mouse.consume(1.0);
        assertEquals(-85, axes.yaw());
        assertEquals(42, axes.pitch());
        mouse.beginFrame(50_000_000L);
        assertEquals(new FighterMouse.Axes(0, 0), mouse.consume(1.0));
    }

    @Test
    void framePartitionDoesNotChangeTickDemand() {
        FighterMouse one = new FighterMouse();
        FighterMouse many = new FighterMouse();
        one.add(-16, -12);
        for (int frame = 0; frame < 8; frame++) {
            many.beginFrame((frame + 1) * 6_250_000L);
            many.add(-2, -1.5);
        }
        assertEquals(one.consume(0.75), many.consume(0.75));
    }

    @Test
    void resetDiscardsLookAndFocusChangesAndBoundsExtremeInput() {
        FighterMouse mouse = new FighterMouse();
        mouse.add(10000, -10000);
        assertEquals(new FighterMouse.Axes(-127, -127), mouse.consume(4));
        mouse.add(20, 20);
        mouse.reset();
        mouse.add(Double.NaN, Double.POSITIVE_INFINITY);
        assertEquals(new FighterMouse.Axes(0, 0), mouse.consume(1));
    }

    @Test
    void sensitivityIsBoundedAndFinite() {
        assertEquals(1.0, FighterMouse.sensitivity(Double.NaN));
        assertEquals(0.1, FighterMouse.sensitivity(-1));
        assertEquals(4.0, FighterMouse.sensitivity(100));
    }
}
