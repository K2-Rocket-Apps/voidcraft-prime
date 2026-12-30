package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.firecontrol.BankFamily;
import org.junit.jupiter.api.Test;

class TacticalMixTest {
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
