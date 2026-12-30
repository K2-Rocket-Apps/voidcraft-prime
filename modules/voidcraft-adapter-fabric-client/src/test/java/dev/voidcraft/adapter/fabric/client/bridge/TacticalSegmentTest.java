package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import org.junit.jupiter.api.Test;

class TacticalSegmentTest {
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
