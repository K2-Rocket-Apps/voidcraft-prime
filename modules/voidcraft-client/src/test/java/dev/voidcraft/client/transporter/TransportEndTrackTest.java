package dev.voidcraft.client.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.WorldPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** An end's place between the server's updates (#1114). */
class TransportEndTrackTest {

    @Test
    @DisplayName("the first place is held, and the next is reached smoothly over the gap between updates")
    void betweenUpdates() {
        TransportEndTrack track = new TransportEndTrack(new WorldPoint(0, 64, 0), 100);
        assertEquals(new WorldPoint(0, 64, 0), track.at(100, 0.5f));
        track.heard(new WorldPoint(2, 64, 0), 102);
        assertEquals(0.0, track.at(102, 0.0f).x(), 1e-9, "it starts from where it was drawn");
        assertEquals(0.5, track.at(102, 0.5f).x(), 1e-9);
        assertEquals(1.0, track.at(103, 0.0f).x(), 1e-9);
        assertEquals(2.0, track.at(104, 0.0f).x(), 1e-9, "and is there by the next update");
        assertEquals(2.0, track.at(110, 0.9f).x(), 1e-9, "never past it");
    }

    @Test
    @DisplayName("an update that comes early starts from where the end is drawn, so nothing jumps")
    void anEarlyUpdateDoesNotJump() {
        TransportEndTrack track = new TransportEndTrack(new WorldPoint(0, 64, 0), 100);
        track.heard(new WorldPoint(2, 64, 0), 102);
        double before = track.at(103, 0.0f).x();
        track.heard(new WorldPoint(4, 64, 0), 103);
        assertEquals(before, track.at(103, 0.0f).x(), 1e-9);
        double previous = before;
        for (int tick = 103; tick < 108; tick++) {
            for (float partial = 0.0f; partial < 1.0f; partial += 0.25f) {
                double now = track.at(tick, partial).x();
                assertTrue(now >= previous - 1e-9 && now - previous <= 0.5 + 1e-9, "at " + tick + "+" + partial);
                previous = now;
            }
        }
        assertEquals(4.0, previous, 1e-9);
    }

    @Test
    @DisplayName("a place far from the last, a jump or a warp, is taken at once")
    void aFarPlaceSnaps() {
        TransportEndTrack track = new TransportEndTrack(new WorldPoint(0, 64, 0), 100);
        track.heard(new WorldPoint(500, 64, 0), 102);
        assertEquals(500.0, track.at(102, 0.0f).x(), 1e-9);
        assertEquals(102, track.heardAt());
    }
}
