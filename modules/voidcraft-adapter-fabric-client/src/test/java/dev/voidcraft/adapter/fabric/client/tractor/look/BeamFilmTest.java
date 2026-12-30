package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.tractor.look.BeamFilm.Piece;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** One beam's life against the numbers of the approved film (tractor handoff, tb-film.js and tb-modes.js). */
class BeamFilmTest {

    private static final double NEAR = 1e-4;

    private static Piece held(double age, double strain, TractorMode mode) {
        List<Piece> pieces = BeamFilm.pieces(mode, age, -1.0, false, strain);
        assertEquals(1, pieces.size());
        return pieces.get(0);
    }

    @Test
    void itReachesOutInFourTenthsOfASecondAndFlaresAsItLands() {
        assertEquals(0.0, held(0.0, 0.0, TractorMode.HOLD).to(), NEAR);
        assertEquals(0.40613, held(0.21, 0.0, TractorMode.HOLD).to(), NEAR);
        assertEquals(1.0, held(0.42, 0.0, TractorMode.HOLD).to(), NEAR);
        assertEquals(1.0, held(0.21, 0.0, TractorMode.HOLD).front(), NEAR);
        assertEquals(0.04, held(0.5, 0.0, TractorMode.HOLD).front(), NEAR);
        assertEquals(2.6, held(0.42, 0.0, TractorMode.HOLD).power(), NEAR);
        assertEquals(1.0 + 1.6 * Math.exp(-3.2), held(1.42, 0.0, TractorMode.HOLD).power(), NEAR);
        assertEquals(1.0, held(20.0, 0.0, TractorMode.HOLD).power(), NEAR);
    }

    @Test
    void whichWayItRunsSaysWhatItDoes() {
        assertEquals(0.35, held(9.0, 0.0, TractorMode.HOLD).way(), NEAR);
        assertEquals(-1.3, held(9.0, 0.0, TractorMode.PULL).way(), NEAR);
        assertEquals(1.8, held(9.0, 0.0, TractorMode.PUSH).way(), NEAR);
        assertEquals(0.2, held(9.0, 0.0, TractorMode.TOW).way(), NEAR);
        assertEquals(-1.1, held(9.0, 0.0, TractorMode.DOCK).way(), NEAR);
    }

    @Test
    void itBowsWithTheSquareOfTheStrain() {
        assertEquals(0.0, held(9.0, 0.0, TractorMode.HOLD).bow(), NEAR);
        assertEquals(0.0125, held(9.0, 0.5, TractorMode.HOLD).bow(), NEAR);
        assertEquals(0.05, held(9.0, 1.0, TractorMode.HOLD).bow(), NEAR);
    }

    @Test
    void lettingGoDrawsItBackToTheEmitter() {
        Piece half = BeamFilm.pieces(TractorMode.TOW, 30.0, 0.36, false, 0.0).get(0);
        assertEquals(0.0, half.from(), NEAR);
        assertEquals(0.5, half.to(), NEAR);
        assertEquals(1.0, half.power(), NEAR);
        assertEquals(1.2, half.front(), NEAR);
        assertTrue(BeamFilm.pieces(TractorMode.TOW, 30.0, 0.73, false, 0.0).isEmpty());
    }

    @Test
    void lettingGoOfAPushSendsTheRestOfItAfterHer() {
        Piece half = BeamFilm.pieces(TractorMode.PUSH, 30.0, 0.35, false, 0.0).get(0);
        assertEquals(0.5, half.from(), NEAR);
        assertEquals(1.0, half.to(), NEAR);
        assertEquals(0.7, half.power(), NEAR);
        assertTrue(BeamFilm.pieces(TractorMode.PUSH, 30.0, 0.71, false, 0.0).isEmpty());
    }

    @Test
    void aSnapTearsItInTheMiddleAndEachHalfWhipsHome() {
        List<Piece> torn = BeamFilm.pieces(TractorMode.HOLD, 30.0, 0.275, true, 0.8);
        assertEquals(2, torn.size());
        assertEquals(0.0, torn.get(0).from(), NEAR);
        assertEquals(0.25, torn.get(0).to(), NEAR);
        assertEquals(0.75, torn.get(1).from(), NEAR);
        assertEquals(1.0, torn.get(1).to(), NEAR);
        for (Piece piece : torn) {
            assertEquals(1.0, piece.strain(), NEAR);
            assertEquals(1.12, piece.power(), NEAR);
            assertEquals(3.0, piece.front(), NEAR);
            assertEquals(0.06, piece.bow(), NEAR);
        }
        assertTrue(BeamFilm.pieces(TractorMode.HOLD, 30.0, 0.56, true, 0.8).isEmpty());
    }

    /** The film's beam is for a 4 m emitter and a 60 m hull; on a skiff it would be wider than she is. */
    @Test
    void itIsNoWiderThanWhatItHolds() {
        assertEquals(1.9, BeamFilm.Width.of(1.0, 90.0, 60.0).emitter(), NEAR);
        assertEquals(7.6, BeamFilm.Width.of(1.0, 90.0, 60.0).grip(), NEAR);
        BeamFilm.Width skiff = BeamFilm.Width.of(1.0, 40.0, 8.0);
        assertTrue(skiff.grip() <= 4.0 && skiff.grip() >= skiff.emitter() * 0.5, skiff.toString());
        BeamFilm.Width near = BeamFilm.Width.of(1.0, 6.0, 60.0);
        assertTrue(near.grip() <= 3.0 && near.emitter() <= 1.9, near.toString());
        assertEquals(0.95, BeamFilm.Width.of(0.5, 90.0, 60.0).emitter(), NEAR);
        assertTrue(BeamFilm.Width.of(1.0, 0.2, 0.0).grip() > 0.0);
    }

    /** Two beams that fill the view may cost 1.5 ms and twelve 3 ms: the more there are, the fewer looks each takes. */
    @Test
    void manyBeamsTakeFewerLooksEach() {
        assertEquals(26, BeamFilm.looks(1, 10.0));
        assertEquals(21, BeamFilm.looks(2, 10.0));
        assertTrue(BeamFilm.looks(12, 10.0) >= 8 && 12 * BeamFilm.looks(12, 10.0) <= 12 * 9);
        assertTrue(BeamFilm.looks(1, 300.0) < BeamFilm.looks(1, 10.0));
        for (int beams = 1; beams < 12; beams++) {
            assertTrue(BeamFilm.looks(beams + 1, 10.0) <= BeamFilm.looks(beams, 10.0));
        }
    }
}
