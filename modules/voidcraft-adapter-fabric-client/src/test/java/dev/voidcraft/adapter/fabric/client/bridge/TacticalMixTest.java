package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.firecontrol.BankFamily;
import org.junit.jupiter.api.Test;

class TacticalMixTest {
    @Test
    void shieldCueWaitsForTheRequestedStateAndCannotReplayOnASeatChange() {
        var mix = new TacticalMix();
        assertEquals(TacticalMix.ShieldChange.NONE, mix.observeShields(0, true, 0));
        mix.expectPower(false, 100);
        assertEquals(TacticalMix.ShieldChange.NONE, mix.observeShields(150, true, 0));
        assertEquals(TacticalMix.ShieldChange.LOWER, mix.observeShields(200, false, 0));
        assertEquals(TacticalMix.ShieldChange.NONE, mix.observeShields(250, false, 0));
        mix.expectPower(true, 300);
        assertEquals(TacticalMix.ShieldChange.RAISE, mix.observeShields(400, true, 0));
        mix.expectBoost(2, 500);
        assertEquals(TacticalMix.ShieldChange.NONE, mix.observeShields(550, true, 1 << 3));
        assertEquals(TacticalMix.ShieldChange.BOOST, mix.observeShields(600, true, 1 << 2));
        mix.expectBoost(3, 650);
        assertEquals(TacticalMix.ShieldChange.NONE, mix.observeShields(1700, true, 1 << 3));
        mix.expectPower(false, 1800);
        mix.reset();
        assertEquals(TacticalMix.ShieldChange.NONE, mix.observeShields(1850, false, 0));
    }

    @Test
    void sameCueWaitsForItsGapWithoutMutingAnUnrelatedHitOrSelection() {
        var mix = new TacticalMix();
        assertTrue(mix.ready("shielddown", 0));
        mix.voice("shielddown", 0, 1, 1, .5, 0);
        assertFalse(mix.ready("shielddown", 499));
        assertTrue(mix.ready("hullhit", 1));
        assertTrue(mix.ready("shielddown", 500));
        mix.voice("pickship", 100, 1, 1, .5, 0);
        assertFalse(mix.ready("pickship", 149));
        assertTrue(mix.ready("pickship", 150));
        mix.voice("lock", 150, 1, 1, .5, 0);
        assertFalse(mix.ready("lock", 1649));
        assertTrue(mix.ready("lock", 1650));
        mix.reset();
        assertTrue(mix.ready("lock", 151));
    }

    @Test
    void familiesUseTheDemoPitchWithNeutralVariation() {
        assertEquals(.9f, TacticalMix.pitch(BankFamily.PHASER));
        assertEquals(.62f, TacticalMix.pitch(BankFamily.SPINAL));
        assertEquals(1.15f, TacticalMix.pitch(BankFamily.BEAM));
        assertEquals(1f, TacticalMix.pitch(BankFamily.LAUNCHER));
        assertEquals(1f, TacticalMix.pitch(null));
        var mix = new TacticalMix();
        assertEquals(.94f, mix.voice("beam", 0, 1, 1, 0, 0).pitch());
        assertEquals(1.08f, mix.voice("hullhit", 0, 1, 1, 1, 0).pitch());
    }

    @Test
    void repeatedShotsDecayIndependentlyAndRecoverWithTimeOrSeatChange() {
        var mix = new TacticalMix();
        assertEquals(1, mix.voice("beam", 0, 1, 1, .5, 0).gain(), .00001);
        assertEquals(1 / (1 + .45 / Math.E), mix.voice("beam", 4000, 1, 1, .5, 0).gain(), .00001);
        assertEquals(.82, mix.voice("torp", 4000, 1, 1, .5, 1).gain(), .00001);
        for (int i = 0; i < 16; i++) {
            mix.voice("beam", 4000, 1, 1, .5, 0);
        }
        assertEquals(.3, mix.voice("beam", 4000, 1, 1, .5, 0).gain(), .00001);
        assertEquals(1, mix.voice("beam", 64000, 1, 1, .5, 0).gain(), .00001);
        mix.reset();
        assertEquals(1, mix.voice("beam", 64001, 1, 1, .5, 0).gain(), .00001);
    }
}
