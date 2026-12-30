package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import org.junit.jupiter.api.Test;

class TacticalSegmentTest {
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
