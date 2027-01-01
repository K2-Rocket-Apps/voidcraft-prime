package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.State;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The Movie's sounds aboard: one bed and one drop-out a trip. */
class WarpTrackTest {

    @Test
    void shipNumbersAboveFortyBitsStillHaveIndependentArrivalSounds() {
        WarpTrack track = new WarpTrack();
        assertTrue(track.startsBed(7, 1, Warp.Kind.NORMAL, State.IDLE, State.TRANSIT, 1, false));
        assertTrue(track.nearsDropOut(1));
        assertTrue(track.startsBed((1L << 40) + 7, 1, Warp.Kind.NORMAL, State.IDLE, State.TRANSIT, 1, false));
        assertTrue(track.nearsDropOut(1));
    }

    @Test
    void aCrewChangeStopsItsAlarmAndDropOutExactlyOnce() {
        WarpCrewSounds<String> sounds = new WarpCrewSounds<>();
        var stopped = new java.util.ArrayList<String>();
        sounds.heard("old", name -> true, stopped::add);
        sounds.heard("alarm", name -> false, stopped::add);
        sounds.heard("arrival", name -> true, stopped::add);
        sounds.clear(stopped::add);
        sounds.clear(stopped::add);
        assertEquals(java.util.List.of("alarm", "arrival"), stopped);
    }

    /** Plays a trip as the client does: a record every {@code every} ticks, a sound tick every tick. */
    private static int[] trip(WarpTrack track, long request, int ticks, int every) {
        int beds = 0;
        int drops = 0;
        boolean playing = false;
        State before = State.ENGAGING;
        for (int left = ticks; left > 0; left--) {
            if ((ticks - left) % every == 0) {
                if (track.startsBed(request, Warp.Kind.NORMAL, before, State.TRANSIT, left / 20.0, playing)) {
                    beds++;
                    playing = true;
                }
                before = State.TRANSIT;
            }
            if (playing && track.nearsDropOut(left / 20.0)) {
                drops++;
                playing = false;
            }
        }
        if (track.leavesUnheard(before, State.ARRIVING)) {
            drops++;
        }
        return new int[] {beds, drops};
    }

    @Test
    @DisplayName("one ship's exit sounds once, however often her record comes")
    void oneDropOut() {
        for (int every : new int[] {1, 2, 5, 10, 20}) {
            int[] heard = trip(new WarpTrack(), 1, 187, every);
            assertEquals(1, heard[0], "beds, a record every " + every + " ticks");
            assertEquals(1, heard[1], "drop-outs, a record every " + every + " ticks");
        }
    }

    @Test
    @DisplayName("the next trip has its own")
    void everyTrip() {
        WarpTrack track = new WarpTrack();
        trip(track, 1, 187, 5);
        int[] heard = trip(track, 2, 300, 5);
        assertEquals(1, heard[0]);
        assertEquals(1, heard[1]);
    }

    @Test
    @DisplayName("a drop-out nobody saw coming sounds as she leaves, once")
    void early() {
        WarpTrack track = new WarpTrack();
        assertTrue(track.startsBed(1, Warp.Kind.NORMAL, State.ENGAGING, State.TRANSIT, 20, false));
        assertFalse(track.nearsDropOut(Double.NaN));
        assertTrue(track.leavesUnheard(State.TRANSIT, State.DROPPING_OUT));
        assertFalse(track.leavesUnheard(State.DROPPING_OUT, State.COOLDOWN));
    }

    @Test
    @DisplayName("a player the warp was taken from and given back to does not hear the same exit again")
    void givenBack() {
        WarpTrack track = new WarpTrack();
        assertTrue(track.startsBed(2, Warp.Kind.NORMAL, State.ENGAGING, State.TRANSIT, 5, false));
        assertTrue(track.nearsDropOut(1.5));
        // The picture forgot her, so her next record is a change from idle, late in the same trip.
        assertFalse(track.startsBed(2, Warp.Kind.NORMAL, State.IDLE, State.TRANSIT, 0.4, false));
        assertFalse(track.nearsDropOut(0.3));
        assertFalse(track.leavesUnheard(State.TRANSIT, State.ARRIVING));
        assertTrue(track.startsBed(3, Warp.Kind.NORMAL, State.IDLE, State.TRANSIT, 5, false));
    }

    @Test
    @DisplayName("an arrival put off brings the bed back, and its exit sounds when it does come")
    void putOff() {
        WarpTrack track = new WarpTrack();
        assertTrue(track.startsBed(1, Warp.Kind.NORMAL, State.ENGAGING, State.TRANSIT, 5, false));
        assertTrue(track.nearsDropOut(1.5));
        assertFalse(track.startsBed(1, Warp.Kind.NORMAL, State.TRANSIT, State.TRANSIT, 1.2, false));
        assertTrue(track.startsBed(1, Warp.Kind.NORMAL, State.TRANSIT, State.TRANSIT, 9, false));
        assertTrue(track.nearsDropOut(1.5));
    }

    @Test
    @DisplayName("transwarp's way out is heard from its first crack")
    void transwarpLead() {
        WarpTrack track = new WarpTrack();
        assertTrue(track.startsBed(1, Warp.Kind.TRANSWARP, State.ENGAGING, State.TRANSIT, 20, false));
        assertFalse(track.nearsDropOut(3.1));
        assertTrue(track.nearsDropOut(3.0));
        assertFalse(track.nearsDropOut(1.6));
        assertFalse(track.startsBed(1, Warp.Kind.TRANSWARP, State.TRANSIT, State.TRANSIT, 2.5, false));
    }
}
