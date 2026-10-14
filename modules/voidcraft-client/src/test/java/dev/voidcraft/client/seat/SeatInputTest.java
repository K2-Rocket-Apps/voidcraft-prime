package dev.voidcraft.client.seat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The seat's input decisions (ADR-0126 D6), without a client. */
class SeatInputTest {

    @Test
    @DisplayName("the virtual stick stays where the mouse puts it, inside its circle, with a dead zone")
    void virtualStick() {
        VirtualStick stick = new VirtualStick();
        stick.move(0.5, 0.0);
        assertEquals(0.0, stick.yawDeflection(), "a twitch inside the dead zone centres the ship");
        stick.move(100.0, 0.0);
        assertEquals(-1.0, stick.yawDeflection(), 1e-9, "the mouse moved right yaws to starboard, which is negative");
        assertEquals(1.0, stick.magnitude(), 1e-9);
        stick.move(-200.0, 0.0);
        assertEquals(1.0, stick.yawDeflection(), 1e-9, "held at the circle, never past it");
        stick.centre();
        stick.move(0.0, -VirtualStick.RADIUS_DEGREES / 2);
        assertTrue(stick.pitchDeflection() > 0.4 && stick.pitchDeflection() < 0.5,
                "half the radius up is just under half deflection, past the dead zone");
        stick.move(Double.NaN, 1.0);
        assertTrue(Double.isFinite(stick.pitchDeflection()));
    }

    @Test
    @DisplayName("held keys become ship-local axis bytes: port is +X, up +Y, forward +Z, yaw to port +")
    void composition() {
        StickComposer.Keys keys =
                new StickComposer.Keys(true, false, true, false, false, true, true, false, false, true, true, false);
        // Pitch up is the bow rising: a negative turn about +X, as the Helm console's PITCH_UP.
        assertArrayEquals(new int[] {127, -127, 127, -127, -127, -127}, StickComposer.compose(keys, null));
        assertArrayEquals(new int[] {0, 0, 0, 0, 0, 0}, StickComposer.compose(StickComposer.Keys.NONE, null));
        VirtualStick stick = new VirtualStick();
        stick.move(-1000.0, 0.0);
        assertArrayEquals(new int[] {0, 0, 0, 0, 127, 0}, StickComposer.compose(StickComposer.Keys.NONE, stick));
        StickComposer.Keys opposed =
                new StickComposer.Keys(true, true, false, false, false, false, false, false, false, true, false, false);
        stick.centre();
        stick.move(-1000.0, 0.0);
        assertArrayEquals(new int[] {0, 0, 0, 0, 0, 0}, StickComposer.compose(opposed, stick),
                "a key and the stick against each other cancel");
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
    @DisplayName("the number keys choose a mode; others keep the current one")
    void modes() {
        assertEquals(SeatMode.POWER, SeatMode.FLIGHT.orSlot(2));
        assertEquals(SeatMode.COMBAT, SeatMode.COMBAT.orSlot(7));
    }
}
