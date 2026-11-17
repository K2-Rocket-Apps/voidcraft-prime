package dev.voidcraft.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.audio.CombatCue;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SoundSetTest {

    @Test
    @DisplayName("the recorded set plays every cue through its own event")
    void theRecordedSetRedirectsNothing() {
        for (CombatCue cue : CombatCue.values()) {
            assertEquals(Optional.empty(), SoundSet.RECORDED.eventPath(cue), cue.toString());
        }
    }

    @Test
    @DisplayName("the classic set redirects exactly the cues that keep an old sample, to classic. and the cue's path")
    void theClassicSetRedirectsOnlyReplacedCues() {
        for (CombatCue cue : CombatCue.values()) {
            Optional<String> path = SoundSet.CLASSIC.eventPath(cue);
            assertEquals(SoundSet.classicSamples().contains(cue), path.isPresent(), cue.toString());
            path.ifPresent(found -> assertEquals("classic." + cue.eventPath(), found));
        }
        assertEquals("classic.combat.flak_fire_capital", SoundSet.classicPath(CombatCue.FLAK_FIRE_CAPITAL));
    }

    @Test
    @DisplayName("shield cues are the same in both sets, and no loop or new cue claims a classic sample")
    void shieldsAndNewCuesHaveNoClassicSample() {
        assertFalse(SoundSet.classicSamples().contains(CombatCue.SHIELD_IMPACT));
        assertFalse(SoundSet.classicSamples().contains(CombatCue.SHIELD_COLLAPSE));
        assertFalse(SoundSet.classicSamples().contains(CombatCue.NULLSTAR_DETONATION));
        assertFalse(SoundSet.classicSamples().contains(CombatCue.HULL_IMPACT_HEAVY));
        for (CombatCue cue : SoundSet.classicSamples()) {
            assertFalse(cue.looping(), cue + " is a loop; a loop's sound instance is not redirected");
        }
        assertThrows(IllegalArgumentException.class, () -> SoundSet.classicPath(CombatCue.SHIELD_IMPACT));
        assertTrue(SoundSet.classicSamples().contains(CombatCue.PHASER_FIRE));
    }
}
