package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.client.tractor.TractorBeamEffects.Beam;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorBeamPhase;
import dev.voidcraft.model.tractor.TractorBeamSample;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import java.util.Optional;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Which beams the picture, the movie and the console's live picture may know of. */
class TractorLookTest {

    private static final Object WORLD = "one";

    private static Beam beam(long source, long target) {
        return new Beam(source, new TractorBeamSample(new ModelPoint(source, 0.0, 0.0), target,
                new ModelPoint(1.0, 2.0, 3.0), TractorMode.HOLD, 0, TractorBeamPhase.HELD), 1.0, false);
    }

    @AfterEach
    void nothingHidden() {
        ClientShips.engine().hideShips(ship -> false, () -> false);
        TractorLook.begin("none", 0.0, List.of());
    }

    @Test
    void aBeamFromOrToAShipHiddenFromThisPlayerIsKnownToNoOneHere() {
        ClientShips.engine().hideShips(ship -> ship == 7L, () -> true);
        TractorLook.begin(WORLD, 10.0, List.of(beam(7L, 1L), beam(2L, 7L), beam(3L, 4L)));
        assertEquals(List.of(3L), TractorLook.lives().stream().map(BeamLives.Life::source).toList());
    }

    @Test
    void theMovieOfAShipThatGoesDarkIsOver() {
        TractorFilm film = new TractorFilm();
        assertFalse(film.hidden(), "it is about nothing yet");
        TractorLook.begin(WORLD, 10.0, List.of(beam(7L, 1L)));
        film.follow(TractorCameraKeeper.pair(TractorLook.lives(), 7L, 1L));
        assertFalse(film.hidden());
        ClientShips.engine().hideShips(ship -> ship == 1L, () -> true);
        assertTrue(film.hidden());
        ClientShips.engine().hideShips(ship -> ship == 7L, () -> true);
        assertTrue(film.hidden());
    }

    /** With the plain ribbons nothing of the look is drawn, and the movie still has to know when a beam is over. */
    @Test
    void beamsAgeAndEndWithoutBeingDrawn() {
        TractorLook.begin(WORLD, 10.0, List.of(beam(3L, 4L)));
        TractorLook.begin(WORLD, 10.5, List.of(beam(3L, 4L)));
        assertEquals(0.5, TractorLook.lives().get(0).age(), 1e-9);
        TractorLook.begin(WORLD, 10.6, List.of());
        assertEquals(0.0, TractorLook.lives().get(0).ended(), 1e-9);
        TractorLook.begin(WORLD, 10.7 + BeamSparks.LASTS, List.of());
        assertTrue(TractorLook.lives().isEmpty());
    }

    @Test
    void anotherWorldBeginsWithNothingOfTheLast() {
        TractorLook.begin(WORLD, 10.0, List.of(beam(3L, 4L)));
        TractorLook.begin("two", 10.05, List.of());
        assertTrue(TractorLook.lives().isEmpty());
    }

    /** The approved film: a let go beam fades from how bright it was, and a torn one's halves are not twins. */
    @Test
    void lettingGoStartsAsBrightAsItHeld() {
        double held = BeamFilm.pieces(TractorMode.HOLD, 0.6, -1.0, false, 0.0).get(0).power();
        double left = BeamFilm.pieces(TractorMode.HOLD, 0.6, 0.0, false, 0.0).get(0).power();
        assertEquals(held * 1.3, left, 1e-9);
        assertEquals(1.3, BeamFilm.pieces(TractorMode.HOLD, 30.0, 0.0, false, 0.0).get(0).power(), 1e-6);
    }

    /**
     * A beam whose emitter's metal is not drawn in this view (it is over 256 m off, or its block not in a drawn
     * section) was still sized for the 4 blocks a standard emitter used to be drawn: up to four times as wide as the
     * same beam a moment later, when the emitter came into the view.
     */
    @Test
    void anEmitterNotDrawnInThisViewIsAsWideAsOneThatIs() {
        EmitterViews.Root drawn = new EmitterViews.Root(new Vector3d(), 0.3, EmitterRoom.WIDTH);
        assertEquals(EmitterRoom.WIDTH, TractorLook.emitterWidth(Optional.of(drawn)));
        assertEquals(EmitterRoom.WIDTH, TractorLook.emitterWidth(Optional.empty()), "not drawn in this view");
        assertEquals(BeamFilm.Width.of(TractorLook.emitterWidth(Optional.of(drawn)) / 4.0, 90.0, 60.0),
                BeamFilm.Width.of(TractorLook.emitterWidth(Optional.empty()) / 4.0, 90.0, 60.0));
    }
}
