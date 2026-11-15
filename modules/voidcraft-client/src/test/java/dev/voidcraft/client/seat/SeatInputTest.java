package dev.voidcraft.client.seat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The seat's input decisions (ADR-0130 D6), without a client. */
class SeatInputTest {

    @Test
    @DisplayName("held keys become ship-local axis bytes: port is +X, up +Y, forward +Z, yaw to port +")
    void composition() {
        StickComposer.Keys keys =
                new StickComposer.Keys(true, false, true, false, false, true, true, false, false, true, true, false);
        // Pitch up is the bow rising: a negative turn about +X, as the Helm console's PITCH_UP.
        assertArrayEquals(new int[] {127, -127, 127, -127, -127, -127}, StickComposer.compose(keys));
        assertArrayEquals(new int[] {0, 0, 0, 0, 0, 0}, StickComposer.compose(StickComposer.Keys.NONE));
    }

    @Test
    @DisplayName("in the seat the keys fly: W bow down, S bow up, A/D yaw, Q/E roll, Space/Ctrl lift, no thrust")
    void seatLayout() {
        boolean[] noHelm = new boolean[7];
        assertArrayEquals(new int[] {0, 0, 0, 127, 0, 0},
                StickComposer.compose(StickComposer.Keys.seat(true, false, false, false, false, false, false, false,
                        noHelm)), "forward pushes the stick: the bow goes down, the opposite of the Helm's PITCH_UP");
        assertArrayEquals(new int[] {0, 0, 0, -127, 0, 0},
                StickComposer.compose(StickComposer.Keys.seat(false, true, false, false, false, false, false, false,
                        noHelm)), "back pulls it: the bow comes up");
        assertArrayEquals(new int[] {0, 0, 0, 0, 127, 0},
                StickComposer.compose(StickComposer.Keys.seat(false, false, true, false, false, false, false, false,
                        noHelm)), "left yaws to port");
        assertArrayEquals(new int[] {0, 0, 0, 0, 0, -127},
                StickComposer.compose(StickComposer.Keys.seat(false, false, false, false, true, false, false, false,
                        noHelm)), "Q rolls to port");
        assertArrayEquals(new int[] {0, 127, 0, 0, 0, 0},
                StickComposer.compose(StickComposer.Keys.seat(false, false, false, false, false, false, true, false,
                        noHelm)), "Space lifts her");
        assertArrayEquals(new int[] {0, -127, 0, 0, 0, 0},
                StickComposer.compose(StickComposer.Keys.seat(false, false, false, false, false, false, false, true,
                        noHelm)), "Ctrl lowers her");
        boolean[] helmPitchUp = {false, false, true, false, false, false, false};
        assertArrayEquals(new int[] {0, 0, 0, 0, 0, 0},
                StickComposer.compose(StickComposer.Keys.seat(true, false, false, false, false, false, false, false,
                        helmPitchUp)), "W and the Helm's pitch-up arrow cancel");
    }

    @Test
    @DisplayName("the reticle picks the contact nearest the line of sight, inside its cone only")
    void reticle() {
        List<ReticlePicker.Candidate> contacts = List.of(
                new ReticlePicker.Candidate(7, 0.0, 0.0, -100.0),
                new ReticlePicker.Candidate(9, 10.0, 0.0, -100.0),
                new ReticlePicker.Candidate(11, 100.0, 0.0, 0.0));
        assertEquals(OptionalLong.of(7), ReticlePicker.nearest(0.0, 0.0, -1.0, contacts));
        assertEquals(OptionalLong.of(9), ReticlePicker.nearest(0.1, 0.0, -1.0, contacts));
        assertEquals(OptionalLong.empty(), ReticlePicker.nearest(0.0, 1.0, 0.0, contacts), "nothing overhead");
        assertEquals(OptionalLong.empty(), ReticlePicker.nearest(0.0, 0.0, 0.0, contacts));
    }

    @Test
    @DisplayName("a placed contact under the reticle wins over a bearing sector the reticle is inside")
    void placedBeforeBearing() {
        // The sector's candidate is drawn at the look itself (cosine 1), the placed one 3 degrees off it.
        ReticlePicker.Candidate sector = new ReticlePicker.Candidate(21, 0.0, 0.0, -1.0, false);
        ReticlePicker.Candidate placed = new ReticlePicker.Candidate(7, Math.tan(Math.toRadians(3.0)), 0.0, -1.0);
        assertEquals(OptionalLong.of(7), ReticlePicker.nearest(0.0, 0.0, -1.0, List.of(sector, placed)));
        assertEquals(OptionalLong.of(21), ReticlePicker.nearest(0.0, 0.0, -1.0, List.of(sector)),
                "with nothing placed in the cone, the sector is picked");
        ReticlePicker.Candidate wide = new ReticlePicker.Candidate(7, 1.0, 0.0, 0.0);
        assertEquals(OptionalLong.of(21), ReticlePicker.nearest(0.0, 0.0, -1.0, List.of(sector, wide)),
                "a placed contact outside the cone does not take it");
    }

    @Test
    @DisplayName("a hold fires once when complete; a short press is a tap, not a hold")
    void holds() {
        HoldTimer timer = new HoldTimer(3);
        assertFalse(timer.tick(true));
        assertFalse(timer.tick(true));
        assertTrue(timer.tick(true));
        assertFalse(timer.tick(true), "only once per hold");
        assertFalse(timer.tick(false));
        assertFalse(timer.tapped(), "a completed hold is not a tap");
        timer.tick(true);
        timer.tick(false);
        assertTrue(timer.tapped());
    }

    @Test
    void aTapEntirelyBetweenTicksSurvivesButACompletedHoldNeverRetakes() {
        HoldTimer timer = new HoldTimer(3);
        assertFalse(timer.tick(false, true));
        assertTrue(timer.tapped(), "the queued key press survives a slow render frame");
        timer.tick(false, false);
        assertFalse(timer.tapped(), "the tap fires once");
        timer.tick(true, true);
        timer.tick(true, false);
        assertTrue(timer.tick(true, true));
        timer.tick(false, true);
        assertFalse(timer.tapped(), "key repeat from a completed release cannot retake the controls");
    }

    @Test
    @DisplayName("the number keys choose a mode; others keep the current one")
    void modes() {
        assertEquals(SeatMode.POWER, SeatMode.FLIGHT.orSlot(2));
        assertEquals(SeatMode.COMBAT, SeatMode.COMBAT.orSlot(7));
    }
}
