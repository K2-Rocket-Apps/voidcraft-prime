package dev.voidcraft.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A punch-through's explosion waits for the jet to reach the hull, past the round's own explosion's tick. */
class PunchThroughSoundsTest {

    @Test
    @DisplayName("it is heard when the jet reaches the hull: never in the tick the round's own explosion takes")
    void heardWhenTheJetArrives() {
        assertEquals(1, PunchThroughSounds.delayTicks(3.0), "a small ship's: the very next tick");
        assertEquals(1, PunchThroughSounds.delayTicks(0.0), "never the same tick");
        assertEquals(3, PunchThroughSounds.delayTicks(135.0), "0.15 s at 900 m/s");
        assertEquals(4, PunchThroughSounds.delayTicks(5_000.0), "a giant's is held to 0.22 s");
        assertEquals(1, PunchThroughSounds.delayTicks(Double.NaN), "an unreadable distance is at once");
    }

    @Test
    @DisplayName("each one is played once, at its hull point, with its share, and then forgotten")
    void playedOnce() {
        PunchThroughSounds sounds = new PunchThroughSounds();
        sounds.queue(9L, 7.5, 8.5, 7.5, 0.75, 100L, 1);
        sounds.queue(8L, 1.5, 2.5, 3.5, 0.25, 100L, 3);

        List<PunchThroughSounds.Due> played = new ArrayList<>();
        sounds.due(100L, played::add);
        assertTrue(played.isEmpty(), "not in the tick it was told");
        sounds.due(101L, played::add);
        assertEquals(List.of(new PunchThroughSounds.Due(9L, 7.5, 8.5, 7.5, 0.75)), played);
        played.clear();
        sounds.due(102L, played::add);
        assertTrue(played.isEmpty(), "the second waits its three ticks");
        sounds.due(103L, played::add);
        assertEquals(List.of(new PunchThroughSounds.Due(8L, 1.5, 2.5, 3.5, 0.25)), played);
        played.clear();
        sounds.due(200L, played::add);
        assertTrue(played.isEmpty(), "each once");
    }

    @Test
    @DisplayName("at most eight wait at once, and a reconnect forgets them")
    void boundedAndCleared() {
        PunchThroughSounds sounds = new PunchThroughSounds();
        for (int i = 0; i < 9; i++) {
            sounds.queue(i, 0, 0, 0, 1.0, 100L, 1);
        }
        List<PunchThroughSounds.Due> played = new ArrayList<>();
        sounds.due(101L, played::add);
        assertEquals(8, played.size());
        assertEquals(1L, played.get(0).ship(), "the oldest gave way");

        sounds.queue(9L, 0, 0, 0, 1.0, 100L, 1);
        sounds.clear();
        played.clear();
        sounds.due(101L, played::add);
        assertTrue(played.isEmpty());
    }
}
