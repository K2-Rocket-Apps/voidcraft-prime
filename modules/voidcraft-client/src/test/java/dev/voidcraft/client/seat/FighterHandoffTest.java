package dev.voidcraft.client.seat;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FighterHandoffTest {
    @Test
    void computerOrderYieldsBeforeStatusArrivesAndHeldKeysCannotRetake() {
        FighterHandoff handoff = new FighterHandoff();
        assertTrue(handoff.manual(false, 1, false));
        handoff.computerOrder(1);
        assertFalse(handoff.manual(false, 1, false));
        assertFalse(handoff.manual(true, 1, false));
        assertFalse(handoff.manual(true, 0, false));
        assertTrue(handoff.manual(true, 1, false));
        assertTrue(handoff.manual(true, 1, false));
        assertTrue(handoff.manual(false, 0, false));
    }

    @Test
    void generatedDroneRollAndAimErrorNeverCountAsPhysicalInput() {
        FighterHandoff handoff = new FighterHandoff();
        assertFalse(handoff.manual(true, 0, false));
        for (int tick = 0; tick < 40; tick++) {
            assertFalse(handoff.manual(true, 0, false));
        }
        assertTrue(handoff.manual(true, 0, true));
        // Keep a short physical swipe alive until the server echoes the takeover.
        assertTrue(handoff.manual(true, 0, false));
        assertTrue(handoff.manual(false, 0, false));
        assertFalse(handoff.manual(true, 0, false));
    }

    @Test
    void newOrderYieldsAgainAndResetRestoresNormalChairInput() {
        FighterHandoff handoff = new FighterHandoff();
        handoff.computerOrder(0);
        assertTrue(handoff.manual(false, 0, true));
        handoff.computerOrder(0);
        assertFalse(handoff.manual(false, 0, false));
        handoff.reset();
        assertTrue(handoff.manual(false, 0, false));
    }

    @Test
    void onlyFlightReplacingToolsInterruptManualFlight() {
        assertTrue(FighterHandoff.replacesFlight("autopilot_order"));
        assertTrue(FighterHandoff.replacesFlight("helm_all_stop"));
        assertTrue(FighterHandoff.replacesFlight("helm_emergency_stop"));
        assertFalse(FighterHandoff.replacesFlight("helm_set_throttle"));
        assertFalse(FighterHandoff.replacesFlight("helm_power_distribution"));
        assertFalse(FighterHandoff.replacesFlight("systems_overview"));
    }
}
