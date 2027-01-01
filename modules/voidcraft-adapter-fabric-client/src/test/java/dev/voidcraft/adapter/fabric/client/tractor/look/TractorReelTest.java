package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.tractor.look.TractorReel.Beat;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorReel.Told;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorShots.Shot;
import dev.voidcraft.model.tractor.TractorMode;
import org.junit.jupiter.api.Test;

/** Who cuts from shot to shot: the server's beats, never a clock of its own. */
class TractorReelTest {

    private static final Told NOTHING = new Told(null, 0, 0.0);
    private static final Told HELD = new Told(TractorMode.HOLD, 1, 0.1);

    @Test
    void theTowLineIsCutAsTheFilmIs() {
        TractorReel reel = new TractorReel(true);
        assertEquals(Shot.ADRIFT, reel.at(0.0, NOTHING).shot());
        reel.beat(Beat.CHARGE, 5.0);
        assertEquals(Shot.CHARGE, reel.at(5.0, NOTHING).shot());
        assertEquals(Shot.CHARGE, reel.at(9.0, NOTHING).shot(), "it waits for the beam, however long it charges");
        reel.beat(Beat.LATCH, 9.1);
        assertEquals(Shot.FIRE, reel.at(9.1, HELD).shot());
        assertEquals(Shot.HOLD, reel.at(9.1 + 4.6, HELD).shot());
        reel.beat(Beat.STRAIN, 18.0);
        assertEquals(Shot.SURGE, reel.at(18.0, new Told(TractorMode.HOLD, 1, 0.9)).shot());
        reel.beat(Beat.SNAP, 20.0);
        assertEquals(Shot.SNAP, reel.at(20.0, NOTHING).shot());
        reel.beat(Beat.SYNC_LATCH, 23.0);
        assertEquals(Shot.SECOND, reel.at(23.0, new Told(TractorMode.HOLD, 2, 0.1)).shot());
        assertEquals(Shot.BRAID, reel.at(24.8, new Told(TractorMode.HOLD, 2, 0.1)).shot());
        assertEquals(Shot.REEL, reel.at(40.0, new Told(TractorMode.PULL, 2, 0.1)).shot());
        assertEquals(Shot.TOW, reel.at(60.0, new Told(TractorMode.TOW, 2, 0.1)).shot());
        reel.beat(Beat.RELEASE, 70.0);
        assertEquals(Shot.RELEASE, reel.at(70.0, NOTHING).shot());
        assertEquals(Shot.END, reel.at(74.1, NOTHING).shot());
    }

    @Test
    void aShotAgesFromItsOwnCut() {
        TractorReel reel = new TractorReel(true);
        reel.at(3.0, NOTHING);
        reel.beat(Beat.CHARGE, 8.0);
        assertEquals(0.0, reel.at(8.0, NOTHING).age(), 1e-9);
        assertEquals(1.5, reel.at(9.5, NOTHING).age(), 1e-9);
    }

    @Test
    void nothingCutsInBeforeAShotHasHadASecond() {
        TractorReel reel = new TractorReel(false);
        reel.beat(Beat.CHARGE, 10.0);
        reel.at(10.0, NOTHING);
        reel.beat(Beat.SNAP, 10.4);
        assertEquals(Shot.CHARGE, reel.at(10.4, NOTHING).shot());
        assertEquals(Shot.CHARGE, reel.at(10.9, NOTHING).shot());
        assertEquals(Shot.SNAP, reel.at(11.05, NOTHING).shot());
    }

    @Test
    void aLighterOneWaitsAndIsThenLeftOut() {
        TractorReel reel = new TractorReel(false);
        reel.beat(Beat.SNAP, 10.0);
        reel.at(10.0, NOTHING);
        reel.beat(Beat.RELEASE, 10.2);
        assertEquals(Shot.SNAP, reel.at(11.5, NOTHING).shot(), "a release does not cut into her tearing loose");
        assertNull(reel.at(12.5, NOTHING), "and by the end of it the release is old news");
        TractorReel soon = new TractorReel(false);
        soon.beat(Beat.SNAP, 10.0);
        soon.at(10.0, NOTHING);
        soon.beat(Beat.RELEASE, 11.0);
        assertEquals(Shot.RELEASE, soon.at(12.1, NOTHING).shot());
    }

    @Test
    void onlyBeatsArePicturedWhenItIsNotTheWholeMovie() {
        TractorReel reel = new TractorReel(false);
        assertNull(reel.at(0.0, HELD));
        reel.beat(Beat.LATCH, 5.0);
        assertEquals(Shot.FIRE, reel.at(5.0, HELD).shot());
        assertNull(reel.at(8.1, HELD));
        reel.beat(Beat.LATCH, 9.0);
        assertNull(reel.at(9.0, HELD), "the same picture is not shown twice in 8 seconds");
        reel.beat(Beat.LATCH, 14.0);
        assertEquals(Shot.FIRE, reel.at(14.0, HELD).shot());
    }

    /** He may press = in the middle of any tow, and it goes on for as long as the tow does. */
    @Test
    void aLongTowIsNeverOneStillPicture() {
        for (TractorMode mode : TractorMode.values()) {
            TractorReel reel = new TractorReel(true);
            Shot last = null;
            double since = 0.0;
            int cuts = 0;
            for (double t = 0.0; t < 90.0; t += 0.05) {
                TractorReel.Now now = reel.at(t, new Told(mode, 1, 0.1));
                if (now.shot() != last) {
                    assertTrue(last == null || t - since > 4.0, mode + " cuts after " + (t - since));
                    since = t;
                    last = now.shot();
                    cuts++;
                }
            }
            assertTrue(cuts >= 5, mode + " has " + cuts);
        }
    }

    @Test
    void aBraidNeedsTwoBeamsAndAPushHasItsOwnShots() {
        TractorReel one = new TractorReel(true);
        TractorReel push = new TractorReel(true);
        for (double t = 0.0; t < 90.0; t += 0.25) {
            assertNotEquals(Shot.BRAID, one.at(t, HELD).shot());
            Shot shot = push.at(t, new Told(TractorMode.PUSH, 1, 0.1)).shot();
            assertTrue(shot == Shot.PUSHING || shot == Shot.PUSH_FAR || shot == Shot.PUSH_ORDER, shot.name());
        }
        push.beat(Beat.PUSHED_CLEAR, 100.0);
        assertEquals(Shot.LET_GO, push.at(100.0, NOTHING).shot());
        assertEquals(Shot.DRIFTING, push.at(105.0, NOTHING).shot());
    }

    @Test
    void ofTwoThingsAtOnceTheHeavierIsShown() {
        TractorReel reel = new TractorReel(false);
        reel.beat(Beat.SNAP, 10.0);
        reel.beat(Beat.RELEASE, 10.1);
        assertEquals(Shot.SNAP, reel.at(10.1, NOTHING).shot(), "she tore loose, whatever else ended with it");
    }

    @Test
    void theLivePictureStaysOnHerFightForAsLongAsSheFights() {
        TractorReel reel = new TractorReel(false);
        reel.beat(Beat.STRAIN, 10.0);
        assertEquals(Shot.SURGE, reel.at(10.0, new Told(TractorMode.HOLD, 1, 0.6)).shot());
        assertEquals(Shot.SURGE, reel.at(17.0, new Told(TractorMode.HOLD, 1, 0.9)).shot());
        assertNull(reel.at(17.1, new Told(TractorMode.HOLD, 1, 0.3)), "she gave up");
    }

    @Test
    void aNewOrderDoesNotCutAwayAShotThatHasOnlyJustComeOn() {
        TractorReel reel = new TractorReel(true);
        reel.beat(Beat.LATCH, 1.0);
        reel.at(1.0, HELD);
        assertEquals(Shot.HOLD, reel.at(5.6, HELD).shot());
        assertEquals(Shot.HOLD, reel.at(7.0, new Told(TractorMode.TOW, 1, 0.1)).shot());
        assertEquals(Shot.TOW, reel.at(9.9, new Told(TractorMode.TOW, 1, 0.1)).shot());
    }

    @Test
    void whatWasSaidIsNotSaidAgainWhileTheBeamDoesTheSame() {
        TractorReel reel = new TractorReel(true);
        Told push = new Told(TractorMode.PUSH, 1, 0.1);
        reel.beat(Beat.LATCH, 0.0);
        java.util.Map<Shot, Integer> said = new java.util.EnumMap<>(Shot.class);
        Shot before = null;
        for (double t = 0.0; t < 60.0; t += 0.05) {
            Shot shot = reel.at(t, t < 12.0 ? HELD : push).shot();
            if (shot != before && !reel.saidBefore()) {
                said.merge(shot, 1, Integer::sum);
            }
            before = shot;
        }
        assertEquals(java.util.Map.of(Shot.FIRE, 1, Shot.HOLD, 1, Shot.DIES, 1, Shot.PUSH_ORDER, 1, Shot.PUSHING, 1,
                Shot.PUSH_FAR, 1), said);
    }

    @Test
    void aBeatAndANewOrderAreAlwaysSaid() {
        TractorReel reel = new TractorReel(true);
        reel.beat(Beat.LATCH, 0.0);
        reel.at(0.0, HELD);
        reel.at(5.0, HELD);
        reel.at(20.0, new Told(TractorMode.PULL, 1, 0.1));
        assertEquals(Shot.HOLD, reel.at(40.0, HELD).shot());
        assertEquals(false, reel.saidBefore(), "she is held again after a reel");
        reel.beat(Beat.LATCH, 50.0);
        assertEquals(Shot.FIRE, reel.at(50.0, HELD).shot());
        assertEquals(false, reel.saidBefore(), "a second latch is news");
    }

    @Test
    void aBeamLetGoIsNoLongerCalledLatched() {
        TractorReel reel = new TractorReel(true);
        reel.beat(Beat.LATCH, 0.0);
        assertEquals(Shot.FIRE, reel.at(0.0, NOTHING).shot(), "the word may come a moment before the beam");
        assertEquals(Shot.FIRE, reel.at(0.9, HELD).shot());
        reel.beat(Beat.RELEASE, 1.4);
        assertEquals(Shot.RELEASE, reel.at(1.5, NOTHING).shot());
    }

    @Test
    void wordsAreReadAgainAfterANewOrderOrABeat() {
        TractorReel reel = new TractorReel(true);
        Told pull = new Told(TractorMode.PULL, 1, 0.1);
        reel.beat(Beat.LATCH, 0.0);
        for (double t = 0.0; t < 14.0; t += 0.1) {
            reel.at(t, HELD);
        }
        assertEquals(Shot.REEL, reel.at(20.0, pull).shot());
        assertEquals(Shot.HOLD, reel.at(27.1, pull).shot());
        assertEquals(false, reel.saidBefore(), "shown under the hold, not since she is reeled in");
        for (double t = 27.2; t < 60.0; t += 0.1) {
            reel.at(t, pull);
        }
        assertEquals(true, reel.saidBefore());
        reel.beat(Beat.STRAIN, 60.0);
        assertEquals(Shot.SURGE, reel.at(60.0, pull).shot());
        reel.at(62.6, pull);
        assertEquals(false, reel.saidBefore(), "the first shot after a beat");
    }

    @Test
    void aBeamLetGoIsNotCalledLatchedWhateverComesNext() {
        TractorReel reel = new TractorReel(true);
        reel.beat(Beat.LATCH, 0.0);
        reel.at(0.0, HELD);
        reel.beat(Beat.RELEASE, 0.5);
        reel.beat(Beat.CHARGE, 0.8);
        assertEquals(Shot.CHARGE, reel.at(1.1, NOTHING).shot());
    }

    /** Two beams caught her 1.1 s after the first had snapped, and the card went on saying the link was lost. */
    @Test
    void theLinkIsLostOnlyUntilABeamHasCaughtHerAnew() {
        TractorReel reel = new TractorReel(true);
        reel.beat(Beat.LATCH, 10.0);
        reel.at(10.0, HELD);
        reel.beat(Beat.SNAP, 20.0);
        assertEquals(Shot.SNAP, reel.at(20.0, HELD).shot());
        assertTrue(reel.lost(20.5, 10.5), "one of two let go: the other has held since before");
        reel.beat(Beat.SYNC_LATCH, 21.1);
        assertEquals(Shot.SNAP, reel.at(21.2, HELD).shot(), "the break is still the picture");
        assertFalse(reel.lost(21.2, 0.1), "but she is held again");
        assertEquals(Shot.SECOND, reel.at(22.0, HELD).shot());
        assertFalse(reel.lost(22.0, 10.0), "past the break nothing is lost");
    }
}
