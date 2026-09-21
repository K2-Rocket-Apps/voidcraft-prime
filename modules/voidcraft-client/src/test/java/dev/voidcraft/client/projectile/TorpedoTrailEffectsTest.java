package dev.voidcraft.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.projectile.TorpedoTrailStyle;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Mirrors {@code WeaponTracerEffectsTest}'s coverage for the store the trail feature is modelled on:
 * cap enforcement, eviction order, independent lifetime pruning, and clear — plus the cases specific
 * to a trail: per-round emission cadence, distance-based level of detail, the global budget holding
 * at the maximum live-track count, and framerate independence.
 */
class TorpedoTrailEffectsTest {

    private static final double NEAR = 10.0;
    private static final double REDUCED = TorpedoTrailStyle.REDUCED_BEYOND_METRES + 1.0;
    private static final double CULLED = TorpedoTrailStyle.MAX_DRAW_RANGE_METRES;
    // The store no longer reads this off the style itself: the caller passes it, mirroring how
    // ProjectileClientState passes ProjectileBroadcast.INTEREST_RADIUS_METRES in production.
    private static final double CULL_BEYOND = TorpedoTrailStyle.MAX_DRAW_RANGE_METRES;

    @Test
    @DisplayName("a freshly emitted point is visible at the tick it was emitted")
    void freshPointIsVisible() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects(64);

        assertTrue(trails.observeTick(1L, 0, 1.0, 2.0, 3.0, NEAR, CULL_BEYOND, 10L));

        List<TorpedoTrailEffects.Point> live = trails.points(10L);
        assertEquals(1, live.size());
        assertEquals(1L, live.get(0).projectileVisualId());
        assertEquals(1.0, live.get(0).worldX());
        assertEquals(2.0, live.get(0).worldY());
        assertEquals(3.0, live.get(0).worldZ());
    }

    @Test
    @DisplayName("a round may not emit again before its own cadence has elapsed")
    void cadenceGatesEmission() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects(64);
        long interval = TorpedoTrailStyle.EMISSION_INTERVAL_TICKS;

        assertTrue(trails.observeTick(1L, 0, 0.0, 0.0, 0.0, NEAR, CULL_BEYOND, 0L));
        assertFalse(trails.observeTick(1L, 0, 1.0, 0.0, 0.0, NEAR, CULL_BEYOND, interval - 1),
                "too soon since the last point");
        assertTrue(trails.observeTick(1L, 0, 1.0, 0.0, 0.0, NEAR, CULL_BEYOND, interval),
                "exactly one cadence later is due");

        assertEquals(2, trails.points(interval).size());
    }

    @Test
    @DisplayName("a point expires after its own lifetime")
    void pointExpiresAfterItsLifetime() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects(64);
        long life = TorpedoTrailStyle.POINT_LIFETIME_TICKS;

        trails.observeTick(1L, 0, 0.0, 0.0, 0.0, NEAR, CULL_BEYOND, 10L);

        assertEquals(1, trails.points(10L + life - 1).size(), "still inside its lifetime");
        assertEquals(0, trails.points(10L + life).size(), "expired exactly at its lifetime");
    }

    @Test
    @DisplayName("a short-lived reduced-detail point behind a longer-lived full-detail one is still pruned")
    void mixedLifetimesArePrunedIndependently() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects(64);
        // Round 1 is near (full detail, the longer lifetime) and emits first, so it sits at the
        // head of the queue; round 2 is past the reduced threshold and emits right after, so its
        // shorter-lived point is the younger entry. A prune that stopped at the first unexpired
        // head would check round 1, find it still alive, and leak round 2's already-expired point.
        trails.observeTick(1L, 0, 0.0, 0.0, 0.0, NEAR, CULL_BEYOND, 0L);
        trails.observeTick(2L, 0, 0.0, 0.0, 0.0, REDUCED, CULL_BEYOND, 0L);
        long whenReducedHasGone = TorpedoTrailStyle.REDUCED_POINT_LIFETIME_TICKS;
        assertTrue(whenReducedHasGone < TorpedoTrailStyle.POINT_LIFETIME_TICKS,
                "fixture only holds while the full-detail point outlives the reduced one");

        List<TorpedoTrailEffects.Point> live = trails.points(whenReducedHasGone);

        assertEquals(1, live.size());
        assertEquals(1L, live.get(0).projectileVisualId(), "only round 1's point may remain");
    }

    @Test
    @DisplayName("accepting past the global cap evicts the oldest point, whichever round it belongs to")
    void acceptingPastTheCapEvictsOldest() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects(2);

        trails.observeTick(1L, 0, 0.0, 0.0, 0.0, NEAR, CULL_BEYOND, 0L);
        trails.observeTick(2L, 0, 0.0, 0.0, 0.0, NEAR, CULL_BEYOND, 0L);
        trails.observeTick(3L, 0, 0.0, 0.0, 0.0, NEAR, CULL_BEYOND, 0L);

        List<TorpedoTrailEffects.Point> live = trails.points(0L);
        assertEquals(2, live.size());
        assertEquals(2L, live.get(0).projectileVisualId(), "the oldest (round 1) must have been evicted");
        assertEquals(3L, live.get(1).projectileVisualId());
    }

    @Test
    @DisplayName("a storm of emission never drives the live set past the cap")
    void sustainedEmissionStaysInsideTheCap() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects();

        for (long tick = 0; tick < 5000; tick++) {
            for (long round = 0; round < 50; round++) {
                trails.observeTick(round, 0, tick, 0.0, 0.0, NEAR, CULL_BEYOND, tick);
            }
        }

        assertEquals(TorpedoTrailStyle.MAX_ACTIVE_POINTS, trails.activeCount(5000L));
        assertEquals(TorpedoTrailStyle.MAX_ACTIVE_POINTS, trails.points(5000L).size(),
                "the live list and the count must agree after a storm of emission");
    }

    @Test
    @DisplayName("the global budget holds even with the maximum number of live tracks emitting at once")
    void globalBudgetHoldsAtMaxTracks() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects();
        int maxTracks = 256; // ProjectileTracks.MAX_TRACKS, mirrored here to keep this module's
                              // trail store independently testable without depending on the client
                              // module's own live-track cap.
        int peak = 0;

        for (long tick = 0; tick < 200; tick++) {
            for (long round = 0; round < maxTracks; round++) {
                trails.observeTick(round, 0, tick, 0.0, 0.0, NEAR, CULL_BEYOND, tick);
            }
            peak = Math.max(peak, trails.activeCount(tick));
            assertTrue(trails.activeCount(tick) <= TorpedoTrailStyle.MAX_ACTIVE_POINTS,
                    "the global cap must hold whatever the engagement size, tick " + tick);
        }

        assertEquals(TorpedoTrailStyle.MAX_ACTIVE_POINTS, peak,
                "256 rounds emitting every tick saturates the shared budget rather than merely "
                        + "approaching it");
    }

    @Test
    @DisplayName("emission depends only on ticks elapsed, never on how often a frame reads the store")
    void emissionIsFramerateIndependent() {
        TorpedoTrailEffects thirtyFps = new TorpedoTrailEffects(64);
        TorpedoTrailEffects oneFortyFourFps = new TorpedoTrailEffects(64);

        for (long tick = 0; tick < 100; tick++) {
            thirtyFps.observeTick(1L, 0, tick, 0.0, 0.0, NEAR, CULL_BEYOND, tick);
            oneFortyFourFps.observeTick(1L, 0, tick, 0.0, 0.0, NEAR, CULL_BEYOND, tick);
            // A "frame" only ever reads the store; reading it a different number of times per tick
            // must not change what ticking emitted. Thirty fps at twenty ticks per second reads
            // roughly 1.5 times per tick; one-forty-four reads roughly 7.2 times per tick.
            for (int frame = 0; frame < 2; frame++) {
                thirtyFps.points(tick);
            }
            for (int frame = 0; frame < 7; frame++) {
                oneFortyFourFps.points(tick);
            }
        }

        assertEquals(thirtyFps.points(99L), oneFortyFourFps.points(99L),
                "the two clients must have laid down exactly the same trail");
    }

    @Test
    @DisplayName("a terminal event stops further emission but leaves the existing points to fade")
    void stopEmittingLeavesExistingPointsToFade() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects(64);
        trails.observeTick(1L, 0, 0.0, 0.0, 0.0, NEAR, CULL_BEYOND, 0L);

        trails.stopEmitting(1L);

        long interval = TorpedoTrailStyle.EMISSION_INTERVAL_TICKS;
        assertFalse(trails.observeTick(1L, 0, 5.0, 0.0, 0.0, NEAR, CULL_BEYOND, interval),
                "a round that was told to stop must not grow its trail further");
        assertEquals(1, trails.points(interval).size(), "the point already laid down is untouched");

        long life = TorpedoTrailStyle.POINT_LIFETIME_TICKS;
        assertEquals(0, trails.points(life).size(), "it still fades out on its own lifetime");
    }

    @Test
    @DisplayName("nothing is emitted past the draw range")
    void nothingEmittedPastDrawRange() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects(64);

        assertFalse(trails.observeTick(1L, 0, 0.0, 0.0, 0.0, CULLED, CULL_BEYOND, 0L));
        assertFalse(trails.observeTick(1L, 0, 0.0, 0.0, 0.0, CULLED * 2, CULL_BEYOND, 0L));

        assertEquals(0, trails.activeCount(0L));
    }

    @Test
    @DisplayName("past the reduced-detail threshold a point takes the shorter, throttled timing")
    void reducedDetailUsesTheThrottledTiming() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects(64);

        trails.observeTick(1L, 0, 0.0, 0.0, 0.0, REDUCED, CULL_BEYOND, 0L);

        TorpedoTrailEffects.Point point = trails.points(0L).get(0);
        assertEquals(TorpedoTrailStyle.REDUCED_POINT_LIFETIME_TICKS, point.lifetimeTicks());
    }

    @Test
    @DisplayName("emission gates a distant round by the throttled interval, not the full-detail one")
    void reducedDetailUsesTheThrottledInterval() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects(64);
        long fullInterval = TorpedoTrailStyle.EMISSION_INTERVAL_TICKS;
        long reducedInterval = TorpedoTrailStyle.REDUCED_EMISSION_INTERVAL_TICKS;

        trails.observeTick(1L, 0, 0.0, 0.0, 0.0, REDUCED, CULL_BEYOND, 0L);

        assertFalse(trails.observeTick(1L, 0, 1.0, 0.0, 0.0, REDUCED, CULL_BEYOND, fullInterval),
                "the full-detail interval alone must not be enough this far out");
        assertTrue(trails.observeTick(1L, 0, 1.0, 0.0, 0.0, REDUCED, CULL_BEYOND, reducedInterval));
    }

    @Test
    @DisplayName("points grouped by round preserve each round's own emission order")
    void pointsByRoundGroupsAndPreservesOrder() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects(64);
        long interval = TorpedoTrailStyle.EMISSION_INTERVAL_TICKS;
        trails.observeTick(1L, 0, 0.0, 0.0, 0.0, NEAR, CULL_BEYOND, 0L);
        trails.observeTick(2L, 0, 100.0, 0.0, 0.0, NEAR, CULL_BEYOND, 0L);
        trails.observeTick(1L, 0, 1.0, 0.0, 0.0, NEAR, CULL_BEYOND, interval);

        Map<Long, List<TorpedoTrailEffects.Point>> byRound = trails.pointsByRound(interval);

        assertEquals(2, byRound.size());
        assertEquals(List.of(0.0, 1.0),
                byRound.get(1L).stream().map(TorpedoTrailEffects.Point::worldX).toList());
        assertEquals(1, byRound.get(2L).size());
    }

    @Test
    @DisplayName("remainingFraction is 1 at emission and reaches 0 exactly at expiry")
    void remainingFractionDecaysToZero() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects(64);
        trails.observeTick(1L, 0, 0.0, 0.0, 0.0, NEAR, CULL_BEYOND, 0L);
        long life = TorpedoTrailStyle.POINT_LIFETIME_TICKS;

        TorpedoTrailEffects.Point point = trails.points(0L).get(0);

        assertEquals(1.0, point.remainingFraction(0L, 0.0));
        assertEquals(0.5, point.remainingFraction(life / 2, 0.0), 1.0e-9);
        assertEquals(0.0, point.remainingFraction(life, 0.0));
    }

    @Test
    @DisplayName("a non-finite position is refused")
    void nonFinitePositionIsRefused() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects(64);

        assertFalse(trails.observeTick(1L, 0, Double.NaN, 0.0, 0.0, NEAR, CULL_BEYOND, 0L));
        assertEquals(0, trails.activeCount(0L));
    }

    @Test
    @DisplayName("clear drops every point and every round's emission cadence")
    void clearDropsEverything() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects(64);
        trails.observeTick(1L, 0, 0.0, 0.0, 0.0, NEAR, CULL_BEYOND, 0L);

        trails.clear();

        assertEquals(0, trails.points(0L).size());
        assertEquals(0, trails.activeCount(0L));
        assertTrue(trails.observeTick(1L, 0, 0.0, 0.0, 0.0, NEAR, CULL_BEYOND, 0L),
                "a cleared round's cadence must not still gate emission at the same tick");
    }

    @Test
    @DisplayName("the shipped default cap matches the style's own budget")
    void shippedDefaultCapMatchesTheStyle() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects();

        for (long round = 0; round < TorpedoTrailStyle.MAX_ACTIVE_POINTS + 50; round++) {
            trails.observeTick(round, 0, 0.0, 0.0, 0.0, NEAR, CULL_BEYOND, 0L);
        }

        assertEquals(TorpedoTrailStyle.MAX_ACTIVE_POINTS, trails.activeCount(0L));
    }

    @Test
    @DisplayName("a non-positive cap is refused")
    void nonPositiveCapIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new TorpedoTrailEffects(0));
        assertThrows(IllegalArgumentException.class, () -> new TorpedoTrailEffects(-1));
    }
}
