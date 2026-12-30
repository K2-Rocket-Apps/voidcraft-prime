package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import org.junit.jupiter.api.Test;

class TacticalSegmentTest {
    @Test
    void firingContractsFromTheSelectionAndHoldingReturnsToIt() {
        var frame = new TacticalMarks.LockFrame();
        frame.follow(100, 120, 70, 40, .02, false);
        assertEquals(100, frame.x());
        frame.follow(200, 20, 10, 10, .02, false);
        assertEquals(107.0564, frame.x(), 1e-6);
        assertEquals(112.9436, frame.y(), 1e-6);
        assertEquals(66.03136, frame.width(), 1e-6);
        assertEquals(38.01568, frame.height(), 1e-6);
        for (int i = 0; i < 50; i++) {
            frame.follow(100, 120, 70, 40, .02, false);
        }
        assertEquals(100, frame.x(), .001);
        assertEquals(70, frame.width(), .001);
    }

    @Test
    void reducedMotionAndLostDisclosureNeverCarryOverTheOldFrame() {
        var frame = new TacticalMarks.LockFrame();
        frame.follow(100, 120, 70, 40, .02, false);
        frame.follow(200, 20, 10, 10, .02, true);
        assertEquals(200, frame.x());
        assertEquals(10, frame.width());
        frame.clear();
        frame.follow(300, 150, 60, 25, .02, false);
        assertEquals(300, frame.x());
        assertEquals(25, frame.height());
    }

    @Test
    void controlGroupsUseTheDeskDelayAndCubicEase() {
        assertEquals(0, BridgeGlass.rowProgress(.03, 0), 1e-9);
        assertEquals(.875, BridgeGlass.rowProgress(.18, 0), 1e-9);
        assertEquals(.875, BridgeGlass.rowProgress(.225, 1), 1e-9);
        assertEquals(0, BridgeGlass.rowProgress(.15, 3), 1e-9);
        assertEquals(1, BridgeGlass.rowProgress(.465, 3), 1e-9);
        assertEquals(1, BridgeGlass.rowProgress(1, 3));
    }

    @Test
    void pageSweepOnlyRunsInsideTheTransitionAndRespectsBothAccessibilityOptions() {
        assertEquals(-1, BridgeGlass.sweepProgress(-.01, false, false));
        assertEquals(0, BridgeGlass.sweepProgress(0, false, false));
        assertEquals(.5, BridgeGlass.sweepProgress(.19, false, false), 1e-9);
        assertEquals(-1, BridgeGlass.sweepProgress(.38, false, false));
        assertEquals(-1, BridgeGlass.sweepProgress(.19, true, false));
        assertEquals(-1, BridgeGlass.sweepProgress(.19, false, true));
    }

    @Test
    void segmentsKeepIndependentSpringStateAndSnapUnderReducedMotion() {
        var keys = new BridgeGlass.KeyMotion();
        var policy = new Box(0, 0, 120, 21);
        var spread = new Box(126, 0, 120, 21);
        keys.begin(100);
        assertEquals(0, keys.slide(policy, false, false));
        assertEquals(1, keys.slide(spread, true, false));
        keys.begin(120);
        assertEquals(.0813, keys.slide(policy, true, false), 1e-9);
        assertEquals(1, keys.slide(spread, true, false));
        keys.begin(140);
        assertEquals(0, keys.slide(policy, false, true));
        keys.begin(160);
        assertEquals(0, keys.slide(policy, false, false));
        assertEquals(0, keys.slide(spread, false, false));
    }
}
