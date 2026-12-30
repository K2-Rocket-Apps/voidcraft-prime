package dev.voidcraft.adapter.fabric.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import dev.voidcraft.model.audio.CombatCue;
import org.junit.jupiter.api.Test;

class TacticalAudioTest {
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
