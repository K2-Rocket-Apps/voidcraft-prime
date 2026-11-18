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

    @Test
    @DisplayName("the classic set keeps the shorter voice budgets its shorter samples shipped with")
    void theClassicSetKeepsItsOwnBudgets() {
        for (CombatCue cue : SoundSet.classicSamples()) {
            CombatCueProfile classic = CombatCueProfile.oneShot(cue, SoundSet.CLASSIC);
            CombatCueProfile recorded = CombatCueProfile.oneShot(cue, SoundSet.RECORDED);
            assertEquals(CombatCueProfile.oneShot(cue), recorded, cue.toString());
            assertEquals(recorded.maxConcurrent(), classic.maxConcurrent(), cue + " admits as many voices in both");
            assertEquals(recorded.maxPerTick(), classic.maxPerTick(), cue.toString());
        }
        assertEquals(9, CombatCueProfile.oneShot(CombatCue.FLAK_FIRE_LIGHT, SoundSet.CLASSIC).maxDurationTicks());
        assertEquals(14, CombatCueProfile.oneShot(CombatCue.FLAK_FIRE_LIGHT, SoundSet.RECORDED).maxDurationTicks());
        assertEquals(CombatCueProfile.oneShot(CombatCue.SHIELD_IMPACT),
                CombatCueProfile.oneShot(CombatCue.SHIELD_IMPACT, SoundSet.CLASSIC),
                "a shield cue is the same in both");
    }

    @Test
    @DisplayName("a classic voice frees its slot when the classic sample ends, not when the longer recorded one would")
    void theLimiterHoldsAClassicVoiceForTheClassicLength() {
        CombatCue cue = CombatCue.FLAK_FIRE_CAPITAL;
        int voices = CombatCueProfile.oneShot(cue).maxConcurrent();
        int classicTicks = CombatCueProfile.oneShot(cue, SoundSet.CLASSIC).maxDurationTicks();
        CueRateLimiter classic = new CueRateLimiter();
        CueRateLimiter recorded = new CueRateLimiter();
        for (int i = 0; i < voices; i++) {
            assertTrue(classic.tryAcquire(cue, i, SoundSet.CLASSIC));
            assertTrue(recorded.tryAcquire(cue, i, SoundSet.RECORDED));
        }
        assertFalse(classic.tryAcquire(cue, voices, SoundSet.CLASSIC), "full while they sound");
        assertTrue(classic.tryAcquire(cue, classicTicks, SoundSet.CLASSIC), "the first classic voice has ended");
        assertFalse(recorded.tryAcquire(cue, classicTicks, SoundSet.RECORDED), "the recorded sample is still sounding");
    }
}
