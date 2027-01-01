package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.tractor.look.TractorShots.Shot;
import dev.voidcraft.client.tractor.TractorBeamEffects.Beam;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorBeamPhase;
import dev.voidcraft.model.tractor.TractorBeamSample;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The words of a break, from the beams as they are kept: their clock is at 100 where the film's is at 10. */
class TractorBreakTest {

    private final BeamLives beams = new BeamLives();
    private final TractorBreak words = new TractorBreak();

    private static Beam beam(int slot, boolean torn) {
        return new Beam(7L, new TractorBeamSample(new ModelPoint(slot, 0.0, 0.0), 9L, new ModelPoint(1.0, 2.0, 3.0),
                TractorMode.TOW, 0, torn ? TractorBeamPhase.BROKEN : TractorBeamPhase.HELD), torn ? 0.5 : 1.0, torn);
    }

    private boolean lost(Shot shot, double film, double clock, Beam... now) {
        words.frame(shot, beams.now(clock, List.of(now)), 7L, 9L, film);
        return words.lost();
    }

    /** A group sheds one beam at a time: she is not lost while another still holds her, only once the last has gone. */
    @Test
    void sheIsNotLostWhileAnotherBeamHoldsHer() {
        assertFalse(lost(Shot.TOW, 10.0, 100.0, beam(1, false)));
        assertFalse(lost(Shot.TOW, 19.0, 109.0, beam(1, false), beam(2, false)));
        assertFalse(lost(Shot.SNAP, 20.0, 110.0, beam(1, true), beam(2, false)));
        assertFalse(lost(Shot.ALARM, 20.5, 110.5, beam(2, false)));
        assertTrue(lost(Shot.SNAP, 21.0, 111.0, beam(2, true)), "the last one goes");
        assertTrue(lost(Shot.ALARM, 23.1, 111.6), "2 s went by and the beams' clock ran half of one");
        assertFalse(lost(Shot.TOW, 24.0, 112.5), "past the break it is not said");
    }

    /** Two beams caught her 1.1 s after the first had snapped, and the card went on saying the link was lost. */
    @Test
    void sheIsHeldAgainOnceABeamCatchesHerAnew() {
        lost(Shot.TOW, 10.0, 100.0, beam(1, false));
        assertTrue(lost(Shot.SNAP, 20.0, 110.0, beam(1, true)), "none holds her");
        assertTrue(lost(Shot.SNAP, 20.9, 110.9), "none yet");
        assertFalse(lost(Shot.SNAP, 21.1, 111.1, beam(2, false), beam(3, false)));
        assertFalse(lost(Shot.ALARM, 22.1, 112.1, beam(2, false), beam(3, false)));
    }

    @Test
    void theSameEmitterMayCatchHerAnew() {
        lost(Shot.TOW, 10.0, 100.0, beam(1, false));
        assertTrue(lost(Shot.SNAP, 20.0, 110.0, beam(1, true)));
        assertFalse(lost(Shot.SNAP, 20.5, 110.5, beam(1, false)));
    }

    @Test
    void theTitleMakesWayFromTheFirstTroubleUntilTheMovieOpensAnew() {
        lost(Shot.TOW, 10.0, 100.0, beam(1, false));
        assertTrue(words.trouble(10.0) < 0.0);
        lost(Shot.SURGE, 12.0, 102.0, beam(1, false));
        lost(Shot.SNAP, 13.0, 103.0, beam(1, true));
        assertEquals(1.5, words.trouble(13.5), 1e-9);
        words.rewind();
        assertTrue(words.trouble(14.0) < 0.0);
    }
}
