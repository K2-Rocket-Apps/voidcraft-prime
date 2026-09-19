package dev.voidcraft.client.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.pointdefense.PointDefenseTracerStyle;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PointDefenseTracerEffectsTest {

    /** A shipyard-scale origin: model space is not small in production. */
    private static final ModelPoint ORIGIN = new ModelPoint(-28_669_955.5, 64.5, 1_200.5);

    /** Sixty metres dead ahead of {@link #ORIGIN} along +z. */
    private static final ModelPoint TARGET = new ModelPoint(-28_669_955.5, 64.5, 1_260.5);

    private static final double TARGET_DISTANCE = 60.0;

    private static double distance(ModelPoint from, ModelPoint to) {
        return to.minus(from).length();
    }

    private static PointDefenseBurst onlyBurst(PointDefenseTracerEffects effects, long now) {
        List<PointDefenseBurst> live = effects.bursts(now);
        assertEquals(1, live.size());
        return live.get(0);
    }

    @Test
    @DisplayName("a freshly accepted burst is visible at the tick it was accepted")
    void aFreshBurstIsVisible() {
        PointDefenseTracerEffects effects = new PointDefenseTracerEffects(8);

        assertTrue(effects.accept(7L, ORIGIN, TARGET, true, 10L));

        PointDefenseBurst burst = onlyBurst(effects, 10L);
        assertEquals(7L, burst.shipId());
        assertEquals(ORIGIN, burst.origin());
        assertEquals(TARGET, burst.target());
        assertTrue(burst.hit());
        assertEquals(10L, burst.startTick());
    }

    @Test
    @DisplayName("a burst expires exactly when its own lifetime elapses")
    void aBurstExpiresAtItsLifetime() {
        PointDefenseTracerEffects effects = new PointDefenseTracerEffects(8);
        effects.accept(1L, ORIGIN, TARGET, true, 100L);
        long life = onlyBurst(effects, 100L).lifetimeTicks();

        assertEquals(1, effects.activeCount(100L + life - 1));
        assertEquals(0, effects.activeCount(100L + life));
    }

    @Test
    @DisplayName("past the cap the oldest burst is evicted first, and the store never exceeds the cap")
    void pastTheCapTheOldestIsEvictedFirst() {
        PointDefenseTracerEffects effects = new PointDefenseTracerEffects(4);

        for (long tick = 0; tick < 7; tick++) {
            effects.accept(tick, ORIGIN, TARGET, true, 50L);
        }

        List<PointDefenseBurst> live = effects.bursts(50L);
        assertEquals(4, live.size());
        assertEquals(3L, live.get(0).shipId(), "bursts 0, 1 and 2 were the oldest and are gone");
        assertEquals(6L, live.get(3).shipId());
    }

    @Test
    @DisplayName("the shipped default cap is the style's own")
    void theDefaultCapIsTheStyles() {
        PointDefenseTracerEffects effects = new PointDefenseTracerEffects();

        for (int burst = 0; burst < PointDefenseTracerStyle.MAX_ACTIVE_BURSTS * 3; burst++) {
            effects.accept(burst, ORIGIN, TARGET, true, 0L);
        }

        assertEquals(PointDefenseTracerStyle.MAX_ACTIVE_BURSTS, effects.activeCount(0L));
    }

    @Test
    @DisplayName("a shot past the drawing range, or with nowhere to aim, is refused and stores nothing")
    void anUndrawableShotIsRefused() {
        PointDefenseTracerEffects effects = new PointDefenseTracerEffects(8);
        ModelPoint tooFar = new ModelPoint(
                ORIGIN.x(), ORIGIN.y(), ORIGIN.z() + PointDefenseTracerStyle.MAX_SHOT_RANGE_METRES + 1.0);

        assertFalse(effects.accept(1L, ORIGIN, tooFar, true, 0L), "beyond any shot a mount can fire");
        assertFalse(effects.accept(1L, ORIGIN, ORIGIN, true, 0L), "a target on the muzzle has no direction");

        assertEquals(0, effects.activeCount(0L));
    }

    @Test
    @DisplayName("clear drops every burst, for a disconnect or a dimension change")
    void clearDropsEverything() {
        PointDefenseTracerEffects effects = new PointDefenseTracerEffects(8);
        effects.accept(1L, ORIGIN, TARGET, true, 0L);

        effects.clear();

        assertEquals(0, effects.activeCount(0L));
    }

    /**
     * Samples every streak head across a burst's whole life at 50 samples a tick. Fine enough that a
     * head is caught in the brief window, well under a tenth of a tick, in which it has reached the end
     * of its path and its tail is still catching up.
     */
    private static List<ModelPoint> everyHead(PointDefenseBurst burst) {
        List<ModelPoint> heads = new ArrayList<>();
        for (int step = 0; step <= burst.lifetimeTicks() * 50; step++) {
            for (PointDefenseBurst.Streak streak : burst.streaks(step / 50, (step % 50) / 50.0)) {
                heads.add(streak.head());
            }
        }
        return heads;
    }

    @Test
    @DisplayName("a hit's streaks converge on the target and never fly past it")
    void aHitsStreaksConvergeOnTheTargetAndStopThere() {
        PointDefenseTracerEffects effects = new PointDefenseTracerEffects(8);
        effects.accept(1L, ORIGIN, TARGET, true, 0L);

        double farthest = 0.0;
        double closest = Double.MAX_VALUE;
        for (ModelPoint head : everyHead(onlyBurst(effects, 0L))) {
            farthest = Math.max(farthest, distance(ORIGIN, head));
            closest = Math.min(closest, distance(TARGET, head));
        }

        assertTrue(closest <= PointDefenseTracerStyle.HIT_SPREAD_METRES + 1e-6,
                "a hit must actually arrive: its nearest streak came within " + closest
                        + " m of the target, and a hit is aimed within " + PointDefenseTracerStyle.HIT_SPREAD_METRES);
        assertTrue(farthest <= TARGET_DISTANCE + PointDefenseTracerStyle.HIT_SPREAD_METRES + 0.5,
                "a hit stops at the target, reached " + farthest);
    }

    @Test
    @DisplayName("a miss's streaks fly on past the target and never pass through it")
    void aMissStreaksFlyPastTheTarget() {
        PointDefenseTracerEffects effects = new PointDefenseTracerEffects(8);
        effects.accept(1L, ORIGIN, TARGET, false, 0L);

        double farthest = 0.0;
        double closestToTarget = Double.MAX_VALUE;
        for (ModelPoint head : everyHead(onlyBurst(effects, 0L))) {
            farthest = Math.max(farthest, distance(ORIGIN, head));
            closestToTarget = Math.min(closestToTarget, distance(TARGET, head));
        }

        assertTrue(farthest > TARGET_DISTANCE + 5.0, "a miss carries on beyond the round, reached " + farthest);
        // Every streak is aimed at least half of MISS_SPREAD off the round and a sampled head is never
        // nearer the target than the path it is on, so anything under 90% of that half is a miss drawn
        // as a graze, or a hit drawn with a miss's outcome.
        assertTrue(closestToTarget > 0.9 * 0.5 * PointDefenseTracerStyle.MISS_SPREAD_METRES,
                "a miss must visibly pass by, but came within " + closestToTarget);
    }

    @Test
    @DisplayName("a burst's streaks start one after another, not all at once")
    void streaksAreStaggered() {
        PointDefenseTracerEffects effects = new PointDefenseTracerEffects(8);
        // A long shot, so the streaks are in the air long enough for all of them to overlap; on a
        // short one the first has landed before the last has left.
        ModelPoint longShot = new ModelPoint(ORIGIN.x(), ORIGIN.y(), ORIGIN.z() + 100.0);
        effects.accept(1L, ORIGIN, longShot, true, 0L);
        PointDefenseBurst burst = onlyBurst(effects, 0L);

        assertEquals(1, burst.streaks(0L, 0.25).size(), "only the first has left the muzzle");
        assertEquals(2, burst.streaks(1L, 0.0).size(), "one tick in, the second is away and the third is not");
        assertEquals(PointDefenseTracerStyle.TRACERS_PER_BURST, maxLive(burst),
                "at some moment every streak of the burst is in the air together");
    }

    private static int maxLive(PointDefenseBurst burst) {
        int most = 0;
        for (int step = 0; step <= burst.lifetimeTicks() * 20; step++) {
            most = Math.max(most, burst.streaks(step / 20, (step % 20) / 20.0).size());
        }
        return most;
    }

    @Test
    @DisplayName("every streak is gone by the time the burst expires, however far it is aimed")
    void everyStreakIsGoneByExpiry() {
        PointDefenseTracerEffects effects = new PointDefenseTracerEffects(8);
        ModelPoint far = new ModelPoint(
                ORIGIN.x(), ORIGIN.y(), ORIGIN.z() + PointDefenseTracerStyle.MAX_SHOT_RANGE_METRES - 1.0);
        for (boolean hit : new boolean[] {true, false}) {
            effects.clear();
            effects.accept(1L, ORIGIN, far, hit, 0L);
            PointDefenseBurst burst = onlyBurst(effects, 0L);

            assertTrue(burst.streaks(burst.lifetimeTicks(), 0.0).isEmpty(),
                    "a streak still in the air when its burst is pruned would vanish mid-flight (hit=" + hit + ")");
        }
    }

    @Test
    @DisplayName("a streak is a short dash, never longer than the style says")
    void aStreakIsAShortDash() {
        PointDefenseTracerEffects effects = new PointDefenseTracerEffects(8);
        effects.accept(1L, ORIGIN, TARGET, true, 0L);
        PointDefenseBurst burst = onlyBurst(effects, 0L);

        for (int step = 0; step <= burst.lifetimeTicks() * 10; step++) {
            for (PointDefenseBurst.Streak streak : burst.streaks(step / 10, (step % 10) / 10.0)) {
                assertTrue(distance(streak.tail(), streak.head())
                        <= PointDefenseTracerStyle.STREAK_LENGTH_METRES + 1e-6);
            }
        }
    }

    @Test
    @DisplayName("the same shot draws the same streaks: nothing here is re-rolled per frame or per store")
    void theSameShotDrawsTheSameStreaks() {
        PointDefenseTracerEffects first = new PointDefenseTracerEffects(8);
        PointDefenseTracerEffects second = new PointDefenseTracerEffects(8);
        first.accept(9L, ORIGIN, TARGET, false, 30L);
        second.accept(9L, ORIGIN, TARGET, false, 30L);

        assertEquals(
                onlyBurst(first, 30L).streaks(31L, 0.5),
                onlyBurst(second, 30L).streaks(31L, 0.5));
        assertEquals(
                onlyBurst(first, 30L).streaks(31L, 0.5),
                onlyBurst(first, 30L).streaks(31L, 0.5),
                "sampled twice in one frame, a streak must not move");
    }

    @Test
    @DisplayName("the muzzle flash fades out before the burst does")
    void theMuzzleFlashFadesBeforeTheBurst() {
        PointDefenseTracerEffects effects = new PointDefenseTracerEffects(8);
        effects.accept(1L, ORIGIN, TARGET, true, 0L);
        PointDefenseBurst burst = onlyBurst(effects, 0L);

        assertEquals(1.0, burst.muzzleFlashRemaining(0L, 0.0), 1e-9);
        assertEquals(0.0, burst.muzzleFlashRemaining(PointDefenseTracerStyle.MUZZLE_FLASH_LIFETIME_TICKS, 0.0), 1e-9);
        assertTrue(PointDefenseTracerStyle.MUZZLE_FLASH_LIFETIME_TICKS < burst.lifetimeTicks());
    }
}
