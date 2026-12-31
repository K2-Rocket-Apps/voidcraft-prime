package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.tractor.look.BeamLives.Life;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorCameraKeeper.Close;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorCameraKeeper.Pair;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorShots.Angle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorBeamPhase;
import dev.voidcraft.model.tractor.TractorBeamSample;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** When the tractor movie opens on =, whose beam it watches and when it closes by itself. */
class TractorCameraKeyTest {

    private static final double NEAR = 20.0;

    private static Life beam(long source, double emitter, long target, double age, double ended) {
        TractorBeamSample sample = new TractorBeamSample(new ModelPoint(emitter, 0.0, 0.0), target,
                new ModelPoint(0.0, 0.0, 0.0), TractorMode.HOLD, 0, TractorBeamPhase.HELD);
        return new Life(source, sample, 0.0, age, ended, ended < 0.0 ? -1.0 : 1.0, false, 0.0);
    }

    private static Optional<Pair> pick(List<Life> lives, long aboard, double away) {
        return TractorCameraKeeper.pick(lives, aboard, life -> away);
    }

    @Test
    void equalsOpensAndClosesTheTractorCamera() {
        TractorCameraKeeper keeper = new TractorCameraKeeper();
        assertFalse(keeper.isOpen());
        keeper.open(1.0);
        assertTrue(keeper.isOpen());
        keeper.close();
        assertFalse(keeper.isOpen());
        assertEquals(Optional.empty(), keeper.tick(2.0, true, true, false, false, false),
                "a closed one does not close");
    }

    @Test
    void aWarpAlwaysWinsTheKey() {
        TractorCameraKeeper keeper = new TractorCameraKeeper();
        keeper.open(1.0);
        assertEquals(Optional.empty(), keeper.tick(1.1, false, false, false, true, true));
        assertEquals(Optional.of(Close.WARP), keeper.tick(1.2, true, false, false, true, true));
        assertFalse(keeper.isOpen());
    }

    @Test
    void aHurtBringsThemBack() {
        TractorCameraKeeper keeper = new TractorCameraKeeper();
        keeper.open(1.0);
        assertEquals(Optional.of(Close.HURT), keeper.tick(1.1, false, true, false, true, true));
    }

    @Test
    void theLastShotIsSeenOutBeforeItCloses() {
        TractorCameraKeeper keeper = new TractorCameraKeeper();
        keeper.open(1.0);
        assertEquals(Optional.empty(), keeper.tick(5.0, false, false, false, true, true));
        double release = TractorShots.Shot.RELEASE.seconds() + TractorShots.Shot.END.seconds();
        assertEquals(Optional.empty(), keeper.tick(5.0 + release - 0.1, false, false, false, false, true));
        assertEquals(Optional.of(Close.OVER), keeper.tick(5.0 + release + 1.1, false, false, false, false, true));
    }

    @Test
    void aShipGoneForAFrameDoesNotCloseItAndOneGoneForGoodDoes() {
        TractorCameraKeeper keeper = new TractorCameraKeeper();
        keeper.open(1.0);
        assertEquals(Optional.empty(), keeper.tick(2.0, false, false, false, true, false));
        assertEquals(Optional.empty(), keeper.tick(3.0, false, false, false, true, true));
        assertEquals(Optional.empty(), keeper.tick(4.0, false, false, false, true, false));
        assertEquals(Optional.empty(), keeper.tick(8.9, false, false, false, true, false));
        assertEquals(Optional.of(Close.LOST), keeper.tick(9.1, false, false, false, true, false));
    }

    /** Another world, or a ship hidden from this viewer now, is not a ship that will be back in a moment. */
    @Test
    void whatCannotComeBackClosesItAtOnce() {
        TractorCameraKeeper keeper = new TractorCameraKeeper();
        keeper.open(1.0);
        assertEquals(Optional.of(Close.LOST), keeper.tick(1.1, false, false, true, true, true));
        assertFalse(keeper.isOpen());
    }

    @Test
    void angleKeysStepTheViews() {
        assertEquals(Angle.SIDE, Angle.FILM.next(1));
        assertEquals(Angle.BOTH, Angle.FILM.next(-1));
        assertEquals(Angle.FILM, Angle.BOTH.next(1));
    }

    @Test
    void itWatchesHisOwnShipsBeamBeforeANearerOne() {
        Life other = beam(7L, 1.0, 8L, 9.0, -1.0);
        Life mine = beam(1L, 1.0, 2L, 3.0, -1.0);
        assertEquals(mine, pick(List.of(other, mine), 1L, NEAR).orElseThrow().lead());
        assertEquals(mine, pick(List.of(other, mine), 2L, NEAR).orElseThrow().lead(), "or the one that holds him");
    }

    @Test
    void withNoneOfHisOwnItWatchesOneNearbyAndNoneFarOff() {
        Life other = beam(7L, 1.0, 8L, 9.0, -1.0);
        assertEquals(other, pick(List.of(other), -1L, NEAR).orElseThrow().lead());
        assertTrue(pick(List.of(other), -1L, 900.0).isEmpty());
        assertTrue(pick(List.of(beam(7L, 1.0, 8L, 9.0, 0.3)), -1L, NEAR).isEmpty(), "one that is over is no movie");
        assertTrue(pick(List.of(), 1L, NEAR).isEmpty());
    }

    @Test
    void theOldestLeadsAndTheNextOnTheSameHullIsTheSecond() {
        Life first = beam(1L, 5.0, 2L, 9.0, -1.0);
        Life second = beam(1L, 6.0, 2L, 4.0, -1.0);
        Life elsewhere = beam(1L, 7.0, 3L, 6.0, -1.0);
        Pair pair = pick(List.of(second, elsewhere, first), 1L, NEAR).orElseThrow();
        assertEquals(first, pair.lead());
        assertEquals(second, pair.second());
        assertEquals(2, pair.beams());
    }

    /** What shakes the camera, as the film has it: the strain, the landing and most of all the tear. */
    @Test
    void theCameraFeelsTheBeam() {
        assertEquals(0.5, TractorCameraKeeper.shakes(20.0, -1.0, false, 1.0), 1e-6);
        assertEquals(1.2, TractorCameraKeeper.shakes(0.42, -1.0, false, 0.0), 1e-6);
        assertEquals(1.6, TractorCameraKeeper.shakes(20.0, 0.0, true, 0.0), 1e-6);
        assertEquals(0.0, TractorCameraKeeper.shakes(0.2, -1.0, false, 0.0), 1e-6);
        assertEquals(0.0, TractorCameraKeeper.shakes(20.0, 0.1, false, 0.0), 1e-6, "letting go is gentle");
    }

    /** An emitter that still charges has no beam to pick: what the server says of it is all there is to open on. */
    @Test
    void whoStandsBesideTheShipsCanWatchAnEmitterCharge() {
        double never = Double.POSITIVE_INFINITY;
        assertTrue(TractorCameraKeeper.follows(true, 9000.0, false, 1.0), "their own ship's, however large she is");
        assertTrue(TractorCameraKeeper.follows(false, 60.0, false, never), "one nearby, with nothing else going on");
        assertTrue(TractorCameraKeeper.follows(false, 60.0, true, 1.0), "the next beat of the one followed");
        assertFalse(TractorCameraKeeper.follows(false, 60.0, false, 1.0),
                "another tow never takes the film from the one followed, their own or not");
        assertTrue(TractorCameraKeeper.follows(false, 60.0, false, 11.0), "the one followed is long over");
        assertFalse(TractorCameraKeeper.follows(false, 600.0, true, never), "too far off to be watched");
        assertFalse(TractorCameraKeeper.follows(false, Double.NaN, true, never), "a ship that cannot be found");
    }

    @Test
    void hurtComesBeforeAWarp() {
        TractorCameraKeeper keeper = new TractorCameraKeeper();
        keeper.open(1.0);
        assertEquals(Optional.of(Close.HURT), keeper.tick(1.1, true, true, false, true, true),
                "a viewer under fire gets their own eyes back, not another film");
    }
}
