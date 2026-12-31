package dev.voidcraft.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.audio.CombatCue;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CueRateLimiterTest {

    @Test
    @DisplayName("a cue is refused past its per-tick budget and allowed again next tick")
    void perTickBudget() {
        CueRateLimiter limiter = new CueRateLimiter();
        CombatCue cue = CombatCue.BEAM_IMPACT;
        int perTick = CombatCueProfile.oneShot(cue).maxPerTick();
        for (int play = 0; play < perTick; play++) {
            assertTrue(limiter.tryAcquire(cue, 10), "play " + play + " is inside the budget");
        }
        assertFalse(limiter.tryAcquire(cue, 10), "one more in the same tick is over budget");
        assertTrue(limiter.tryAcquire(cue, 11), "the budget renews next tick");
    }

    @Test
    @DisplayName("a cue is refused while its concurrent voices are still sounding, and freed as they end")
    void concurrentVoiceCap() {
        CueRateLimiter limiter = new CueRateLimiter();
        CombatCue cue = CombatCue.EXPLOSION;
        CombatCueProfile profile = CombatCueProfile.oneShot(cue);
        for (int voice = 0; voice < profile.maxConcurrent(); voice++) {
            assertTrue(limiter.tryAcquire(cue, voice), "voice " + voice);
        }
        assertFalse(limiter.tryAcquire(cue, profile.maxConcurrent()), "every voice is still sounding");
        long firstEnds = profile.maxDurationTicks();
        assertTrue(limiter.tryAcquire(cue, firstEnds), "the first voice has finished, so its slot is free");
    }

    @Test
    @DisplayName("cues never starve each other: one cue at its cap leaves every other cue untouched")
    void cuesAreIndependent() {
        CueRateLimiter limiter = new CueRateLimiter();
        for (int attempt = 0; attempt < 100; attempt++) {
            limiter.tryAcquire(CombatCue.BEAM_DISCHARGE, 5);
        }
        assertTrue(limiter.tryAcquire(CombatCue.SHIELD_COLLAPSE, 5),
                "a saturated discharge cue must not stop a shield collapse from being heard");
    }

    @Test
    @DisplayName("an engine loop is not a one-shot and the limiter refuses to budget it")
    void loopsAreNotBudgeted() {
        for (CombatCue loop : List.of(CombatCue.ENGINE_MAIN_LOOP, CombatCue.ENGINE_MANEUVER_LOOP,
                CombatCue.ENGINE_LIFT_LOOP, CombatCue.ENGINE_THRUSTER_LOOP)) {
            assertThrows(IllegalArgumentException.class, () -> new CueRateLimiter().tryAcquire(loop, 0));
            assertThrows(IllegalArgumentException.class, () -> CombatCueProfile.oneShot(loop));
        }
    }

    @Test
    @DisplayName("reset forgets every voice, as a reconnect must")
    void resetForgetsVoices() {
        CueRateLimiter limiter = new CueRateLimiter();
        CombatCue cue = CombatCue.EXPLOSION;
        for (int voice = 0; voice < 20; voice++) {
            limiter.tryAcquire(cue, voice);
        }
        limiter.reset();
        assertEquals(0, limiter.concurrent(cue, 0));
        assertTrue(limiter.tryAcquire(cue, 0));
    }

    /**
     * The Issue #168 acceptance measurement: a rapid-fire source demanding sixty plays per tick of
     * every one-shot at once must never make more than the profile budget sound together.
     */
    @Test
    @DisplayName("sustained fire of sixty plays per tick holds concurrency at the budget (measured peak)")
    void sustainedFireHoldsConcurrencyAtTheBudget() {
        CueRateLimiter limiter = new CueRateLimiter();
        Map<CombatCue, List<long[]>> accepted = new EnumMap<>(CombatCue.class);
        int demandPerTick = 60;
        int ticks = 400;
        int demanded = 0;
        int admitted = 0;
        for (long tick = 0; tick < ticks; tick++) {
            for (CombatCue cue : CombatCue.values()) {
                if (cue.looping()) {
                    continue;
                }
                for (int attempt = 0; attempt < demandPerTick; attempt++) {
                    demanded++;
                    if (limiter.tryAcquire(cue, tick)) {
                        admitted++;
                        accepted.computeIfAbsent(cue, key -> new ArrayList<>())
                                .add(new long[] {tick, tick + CombatCueProfile.oneShot(cue).maxDurationTicks()});
                    }
                }
            }
        }
        int peakTotal = 0;
        int budgetTotal = 0;
        for (CombatCue cue : CombatCue.values()) {
            if (!cue.looping()) {
                budgetTotal += CombatCueProfile.oneShot(cue).maxConcurrent();
            }
        }
        for (long tick = 0; tick < ticks; tick++) {
            int total = 0;
            for (Map.Entry<CombatCue, List<long[]>> entry : accepted.entrySet()) {
                int cueConcurrent = 0;
                for (long[] voice : entry.getValue()) {
                    if (voice[0] <= tick && tick < voice[1]) {
                        cueConcurrent++;
                    }
                }
                assertTrue(cueConcurrent <= CombatCueProfile.oneShot(entry.getKey()).maxConcurrent(),
                        entry.getKey() + " had " + cueConcurrent + " voices at tick " + tick);
                total += cueConcurrent;
            }
            peakTotal = Math.max(peakTotal, total);
        }
        System.out.println("combat-audio rate-limit measurement: demanded=" + demanded
                + " admitted=" + admitted + " peakConcurrentOneShots=" + peakTotal
                + " budget=" + budgetTotal);
        assertTrue(peakTotal <= budgetTotal);
        assertTrue(admitted < demanded / 10, "the limiter must refuse the overwhelming majority of a flood");
        assertTrue(admitted > 0);
    }
}
