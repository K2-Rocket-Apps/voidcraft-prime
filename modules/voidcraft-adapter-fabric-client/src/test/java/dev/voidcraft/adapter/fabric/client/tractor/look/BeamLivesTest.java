package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.tractor.TractorBeamEffects.Beam;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorBeamPhase;
import dev.voidcraft.model.tractor.TractorBeamSample;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** How long each beam has been there, kept from one frame to the next. */
class BeamLivesTest {

    private static Beam beam(int slot, TractorMode mode, int band, TractorBeamPhase phase, boolean ending) {
        return new Beam(7L, new TractorBeamSample(new ModelPoint(slot, 0.0, 0.0), 9L, new ModelPoint(1.0, 2.0, 3.0),
                mode, band, phase), ending ? 0.5 : 1.0, ending);
    }

    private static Beam held(int slot, int band) {
        return beam(slot, TractorMode.HOLD, band, TractorBeamPhase.HELD, false);
    }

    @Test
    void aBeamsAgeRunsFromWhenItWasFirstThere() {
        BeamLives lives = new BeamLives();
        assertEquals(0.0, lives.now(100.0, List.of(held(1, 0))).get(0).age(), 1e-9);
        assertEquals(0.5, lives.now(100.5, List.of(held(1, 0))).get(0).age(), 1e-9);
    }

    @Test
    void aChangeOfModeOrGripIsStillTheSameBeam() {
        BeamLives lives = new BeamLives();
        lives.now(100.0, List.of(held(1, 0)));
        BeamLives.Life life = lives.now(100.8, List.of(beam(1, TractorMode.TOW, 0, TractorBeamPhase.HELD, false)))
                .get(0);
        assertEquals(0.8, life.age(), 1e-9);
        assertEquals(TractorMode.TOW, life.sample().mode());
    }

    /** The server's four bands are far apart: the colour runs from one to the next, it does not jump. */
    @Test
    void strainRisesSmoothlyFromBandToBand() {
        BeamLives lives = new BeamLives();
        lives.now(100.0, List.of(held(1, 0)));
        double last = lives.now(100.05, List.of(held(1, 0))).get(0).strain();
        for (int i = 2; i < 80; i++) {
            double strain = lives.now(100.0 + i * 0.05, List.of(held(1, 3))).get(0).strain();
            assertTrue(strain >= last && strain - last < 0.2, "step " + i + ": " + last + " to " + strain);
            last = strain;
        }
        assertEquals(0.95, last, 0.02);
    }

    @Test
    void aBrokenBeamGoesOnUntilItsSparksAreOut() {
        BeamLives lives = new BeamLives();
        lives.now(100.0, List.of(held(1, 3)));
        BeamLives.Life torn = lives.now(101.0,
                List.of(beam(1, TractorMode.HOLD, 3, TractorBeamPhase.BROKEN, true))).get(0);
        assertTrue(torn.snapped());
        assertEquals(0.0, torn.ended(), 1e-9);
        // The store lets go of it after 0.3 s, before the film does.
        assertEquals(0.4, lives.now(101.4, List.of()).get(0).ended(), 1e-9);
        assertEquals(1, lives.now(102.3, List.of()).size());
        assertTrue(lives.now(101.0 + BeamSparks.LASTS + 0.01, List.of()).isEmpty());
    }

    @Test
    void aReleasedBeamIsNotASnappedOne() {
        BeamLives lives = new BeamLives();
        lives.now(100.0, List.of(held(1, 0)));
        assertFalse(lives.now(101.0, List.of(beam(1, TractorMode.HOLD, 0, TractorBeamPhase.RELEASED, true))).get(0)
                .snapped());
        assertEquals(1, lives.now(101.6, List.of()).size());
        assertTrue(lives.now(101.0 + BeamSparks.LASTS + 0.01, List.of()).isEmpty());
    }

    /** A late packet lets a held beam fade; when the next one comes it is still held, and does not fire again. */
    @Test
    void aBeamThatComesBackGoesOn() {
        BeamLives lives = new BeamLives();
        lives.now(100.0, List.of(held(1, 0)));
        lives.now(103.0, List.of(beam(1, TractorMode.HOLD, 0, TractorBeamPhase.HELD, true)));
        BeamLives.Life life = lives.now(103.2, List.of(held(1, 0))).get(0);
        assertEquals(3.2, life.age(), 1e-9);
        assertTrue(life.ended() < 0.0);
    }

    /** Engaged again after it was let go, it fires again. */
    @Test
    void aNewLatchAfterAReleaseFiresAnew() {
        BeamLives lives = new BeamLives();
        lives.now(100.0, List.of(held(1, 0)));
        lives.now(103.0, List.of(beam(1, TractorMode.HOLD, 0, TractorBeamPhase.RELEASED, true)));
        BeamLives.Life life = lives.now(103.2, List.of(held(1, 0))).get(0);
        assertEquals(0.0, life.age(), 1e-9);
    }

    @Test
    void nothingIsKeptAcrossAGapOrAClockThatRanBack() {
        BeamLives lives = new BeamLives();
        lives.now(100.0, List.of(held(1, 0), held(2, 0)));
        assertTrue(lives.now(110.0, List.of()).isEmpty());
        lives.now(110.1, List.of(held(1, 0)));
        assertEquals(0.0, lives.now(3.0, List.of(held(1, 0))).get(0).age(), 1e-9);
    }
}
