package dev.voidcraft.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.audio.CombatCue;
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

    @Test
    @DisplayName("each carried hit of a six-torpedo salvo, fired as the ambush fires it, is heard at her hull")
    void aSalvoIsNeverSilent() {
        // The ambush's raiders each launch at most every 20 ticks (AmbushScenario), so six torpedoes land on the
        // Warden in three pairs, the second raider's at any offset. Each carried hit is told in one tick: the round's
        // own explosion on the bubble and the punch-through, and its hull impact in that tick or the next. The
        // budgets are the real ones: the explosion one a tick and three voices of 48 ticks, the hull's knock its own.
        for (int offset = 0; offset < 20; offset++) {
            for (int lag = 0; lag <= 1; lag++) {
                int[] heardAtHull = salvo(offset, lag);
                for (int hit = 0; hit < heardAtHull.length; hit++) {
                    assertTrue(heardAtHull[hit] >= 1, "hit " + hit + " was silent at her hull, raider B "
                            + offset + " ticks behind, the hull impact " + lag + " tick(s) after: "
                            + java.util.Arrays.toString(heardAtHull));
                }
            }
        }
    }

    @Test
    @DisplayName("a knock beside a waiting explosion is given up if it plays, and plays if it is refused or pushed out")
    void aHeldKnockPlaysUnlessTheExplosionDoes() {
        PunchThroughSounds sounds = new PunchThroughSounds();
        List<String> knocked = new ArrayList<>();
        sounds.queue(9L, 7.5, 8.5, 7.5, 0.75, 100L, 1);
        sounds.queue(9L, 40.5, 8.5, 7.5, 0.75, 100L, 1);
        assertTrue(sounds.knock(9L, 8.5, 8.5, 9.5, 100L, () -> knocked.add("played")), "held on the first");
        assertTrue(sounds.knock(9L, 41.5, 8.5, 7.5, 100L, () -> knocked.add("refused")), "held on the second");
        assertFalse(sounds.knock(8L, 7.5, 8.5, 7.5, 100L, () -> knocked.add("x")), "another ship plays it now");
        assertFalse(sounds.knock(9L, 7.5, 8.5, 30.5, 100L, () -> knocked.add("x")), "a far cell plays it now");

        sounds.due(101L, due -> due.x() < 20.0);
        assertEquals(List.of("refused"), knocked, "only the refused one's knock played");
        assertTrue(sounds.knock(9L, 7.5, 8.5, 7.5, 102L, () -> knocked.add("late")), "a late knock gives way");
        assertFalse(sounds.knock(9L, 40.5, 8.5, 7.5, 102L, () -> knocked.add("late")),
                "but not to one that was refused");

        knocked.clear();
        sounds.queue(9L, 0.5, 0.5, 0.5, 1.0, 200L, 1);
        sounds.knock(9L, 0.5, 0.5, 0.5, 200L, () -> knocked.add("pushed out"));
        for (int i = 1; i <= PunchThroughSounds.MOST; i++) {
            sounds.queue(9L, 100.0 * i, 0.5, 0.5, 1.0, 200L, 1);
        }
        assertEquals(List.of("pushed out"), knocked, "its explosion will never play, so its knock did");
    }

    private static int[] salvo(int offset, int lag) {
        CueRateLimiter limiter = new CueRateLimiter();
        PunchThroughSounds sounds = new PunchThroughSounds();
        long[] lands = {0, offset, 20, 20 + offset, 40, 40 + offset};
        double[] metres = {6.0, 135.0, 6.0, 60.0, 6.0, 135.0};
        int[] heard = new int[lands.length];
        long[] now = {0};
        for (long tick = 0; tick < 200; tick++) {
            now[0] = tick;
            for (int hit = 0; hit < lands.length; hit++) {
                double x = 20.0 * hit;
                if (lands[hit] == tick) {
                    limiter.tryAcquire(CombatCue.EXPLOSION, tick);
                    sounds.queue(9L, x, 8.5, 7.5, 0.75, tick, PunchThroughSounds.delayTicks(metres[hit]));
                }
                if (lands[hit] + lag == tick) {
                    int which = hit;
                    Runnable knock = () -> {
                        if (limiter.tryAcquire(CombatCue.HULL_IMPACT_HEAVY, now[0])) {
                            heard[which]++;
                        }
                    };
                    if (!sounds.knock(9L, x + 1.0, 8.5, 7.5, tick, knock)) {
                        knock.run();
                    }
                }
            }
            sounds.due(tick, due -> {
                boolean played = limiter.tryAcquire(CombatCue.EXPLOSION, now[0]);
                if (played) {
                    heard[(int) Math.round(due.x() / 20.0)]++;
                }
                return played;
            });
        }
        return heard;
    }
}
