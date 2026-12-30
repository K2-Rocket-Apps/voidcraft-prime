package dev.voidcraft.adapter.fabric.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.audio.CombatCue;
import org.junit.jupiter.api.Test;

class TacticalAudioTest {
    @Test
    void hullDamageStaysBelowTheStationCues() {
        for (var cue : java.util.List.of(CombatCue.INTERNAL_EXPLOSION, CombatCue.INTERNAL_EXPLOSION_MUFFLED,
                CombatCue.STRUCTURAL_GROAN)) {
            float gain = CombatAudioClient.tableGain(cue);
            assertTrue(gain > 0 && gain <= .1f, cue.name());
        }
    }

    @Test
    void onlyBridgeTacticalPresentsTheThreeWarningsWithoutAnAlarm() {
        for (var cue : CombatCue.values()) {
            assertFalse(CombatAudioClient.visualAlert(false, cue), cue.name());
            boolean warning = cue == CombatCue.ALERT_CRITICAL || cue == CombatCue.ALERT_WARNING
                    || cue == CombatCue.ALERT_CAUTION;
            assertEquals(warning, CombatAudioClient.visualAlert(true, cue), cue.name());
        }
    }
}
