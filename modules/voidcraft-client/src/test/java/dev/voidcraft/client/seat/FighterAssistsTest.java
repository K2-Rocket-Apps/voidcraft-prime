package dev.voidcraft.client.seat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.helm.PilotControlStyle;
import org.junit.jupiter.api.Test;

class FighterAssistsTest {
    @Test
    void everyComparisonChairIncludingNumberTwoLeavesNormalPreferencesUnchanged() {
        FighterPreferences saved = new FighterPreferences(1.6, true, true);
        for (PilotControlStyle style : PilotControlStyle.values()) {
            FighterAssists seat = new FighterAssists(style, true, saved);
            boolean angular = seat.stabilization();
            boolean linear = seat.damping();
            assertSame(saved, seat.toggleStabilization(saved), style + " must not change normal angular settings");
            assertSame(saved, seat.toggleDamping(saved), style + " must not change normal linear settings");
            assertEquals(!angular, seat.stabilization());
            assertEquals(!linear, seat.damping());
        }
    }

    @Test
    void normalDirectMouselookStillSavesAssistChangesAndReentryRestoresThem() {
        FighterPreferences saved = FighterPreferences.DEFAULT;
        FighterAssists seat = new FighterAssists(PilotControlStyle.DIRECT_MOUSELOOK, false, saved);
        saved = seat.toggleDamping(saved);
        assertFalse(saved.velocityDamping());
        assertTrue(saved.stabilization());
        saved = seat.toggleStabilization(saved);
        assertFalse(saved.stabilization());
        FighterAssists again = new FighterAssists(PilotControlStyle.DIRECT_MOUSELOOK, false, saved);
        assertFalse(again.stabilization());
        assertFalse(again.damping());
    }

    @Test
    void acroStartsUnassistedAndOtherComparisonChairsResetIndependently() {
        FighterAssists acro = new FighterAssists(PilotControlStyle.ACRO_DRIFT, true, FighterPreferences.DEFAULT);
        assertFalse(acro.stabilization());
        assertFalse(acro.damping());
        FighterAssists drone = new FighterAssists(PilotControlStyle.DRONE_ASSIST, true, FighterPreferences.DEFAULT);
        assertTrue(drone.stabilization());
        assertTrue(drone.damping());
    }
}
