package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import org.junit.jupiter.api.Test;

class TacticalSegmentTest {
    @Test
    void onlyCompletedOrdersHoldTheShotInsetOpenForFourSeconds() {
        assertEquals(Math.exp(-.9), BridgeTactical.insetStep(1, .1, false, false, -1), 1e-9);
        assertEquals(0, BridgeTactical.insetStep(1, .1, true, false, -1));
        assertEquals(1, BridgeTactical.insetStep(0, .1, true, true, -1));
        assertEquals(1, BridgeTactical.insetStep(1, .1, false, false, 3999));
        assertEquals(Math.exp(-.9), BridgeTactical.insetStep(1, .1, false, false, 4000), 1e-9);
    }

    @Test
    void anUnresolvedSlotCanBridgeOnlyAShortGapOnTheSameDisclosedCell() {
        var cell = new dev.voidcraft.model.sensor.DisclosedValue.Vector(2, 3, 4, 1);
        var parts = java.util.List.of(new TargetDesk.Part(0,
                dev.voidcraft.model.sensor.SubsystemClass.POWER_PLANT, 0, cell));
        assertTrue(TacticalMarks.canBridge(cell, parts, 200, true));
        assertFalse(TacticalMarks.canBridge(cell, parts, 350, true));
        assertFalse(TacticalMarks.canBridge(cell, parts, 200, false));
        assertFalse(TacticalMarks.canBridge(cell, java.util.List.of(), 200, true));
    }

    @Test
    void keepTheLastConfirmedAnchorWhileTheServerMovesOffADeadCell() {
        assertTrue(TacticalMarks.keepPin(0, 21, 21, true));
        assertFalse(TacticalMarks.keepPin(0, 21, 20, true));
        assertFalse(TacticalMarks.keepPin(0, 21, 21, false));
        assertFalse(TacticalMarks.keepPin(0, 21, -1, true));
        assertTrue(TacticalMarks.keepPin(100, 20, 21, true));
    }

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
