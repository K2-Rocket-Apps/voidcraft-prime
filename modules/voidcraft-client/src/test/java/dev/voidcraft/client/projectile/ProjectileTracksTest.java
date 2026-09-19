package dev.voidcraft.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The client-side track store's bounding and forgetting policy — the half of Issue #26's
 * presentation pipeline that is unit-testable without a game running, exactly as {@code
 * ShieldImpactEffectsTest} is for the shield equivalent — and, since Issue #152, the interpolation
 * policy a renderer draws from: two authoritative samples per round, a bounded extrapolation past a
 * silent sender, a bounded correction toward a snapshot that disagrees with where the round was
 * drawn, and an exact snap to a committed causal moment.
 *
 * <p>The timing cases are deterministic on purpose. The server snapshots each round every {@link
 * ProjectileTracks#EXPECTED_CADENCE_TICKS} ticks, so a client tick clock driven by hand here
 * reproduces steady, early, late, out-of-order, and silent arrivals exactly, with no real clock.
 */
class ProjectileTracksTest {

    private static final long CADENCE = ProjectileTracks.EXPECTED_CADENCE_TICKS;

    /** A straight torpedo at 2 m/tick along +x: what a steady stream of snapshots describes. */
    private static final float SPEED = 2.0f;

    private static void snapshotAt(ProjectileTracks tracks, long id, long tick, double x) {
        assertTrue(tracks.observeSnapshot(id, x, 0, 0, SPEED, 0f, 0f, tick));
    }

    private static ProjectilePose sample(ProjectileTracks tracks, long id, long tick, double partial) {
        ProjectilePose pose = new ProjectilePose();
        assertTrue(tracks.sample(id, tick, partial, pose), "a known round must sample");
        return pose;
    }

    /**
     * Samples one round at every quarter tick over a range and returns the x positions in order,
     * which is what a renderer would draw frame after frame at four frames a tick.
     */
    private static List<Double> drawnX(ProjectileTracks tracks, long id, long fromTick, long toTick) {
        List<Double> xs = new ArrayList<>();
        for (long tick = fromTick; tick < toTick; tick++) {
            for (int quarter = 0; quarter < 4; quarter++) {
                xs.add(sample(tracks, id, tick, quarter / 4.0).worldX());
            }
        }
        return xs;
    }

    /** Every per-frame step must be forward and no larger than the bound: no hop, no reversal. */
    private static void assertSmooth(List<Double> xs, double maxStepPerFrame, String why) {
        for (int i = 1; i < xs.size(); i++) {
            double step = xs.get(i) - xs.get(i - 1);
            assertTrue(step >= -1e-9, why + ": frame " + i + " moved backwards by " + (-step));
            assertTrue(step <= maxStepPerFrame + 1e-9,
                    why + ": frame " + i + " hopped " + step + " > " + maxStepPerFrame);
        }
    }

    @Test
    @DisplayName("a snapshot is remembered as the round's latest known trajectory")
    void snapshotIsRemembered() {
        ProjectileTracks tracks = new ProjectileTracks();

        assertTrue(tracks.observeSnapshot(7L, 10.5, -3.0, 42.25, 1.5f, 0.0f, -2.5f, 100L));

        ProjectileTracks.Track track = tracks.track(7L).orElseThrow();
        assertEquals(7L, track.projectileVisualId());
        assertEquals(10.5, track.worldX());
        assertEquals(-3.0, track.worldY());
        assertEquals(42.25, track.worldZ());
        assertEquals(1.5f, track.velocityX());
        assertEquals(0.0f, track.velocityY());
        assertEquals(-2.5f, track.velocityZ());
        assertEquals(100L, track.latest().arrivalTick());
        assertTrue(track.previous().isEmpty(), "one sample is not yet a pair");
        assertEquals(1, tracks.trackCount());
    }

    @Test
    @DisplayName("a later snapshot keeps the earlier one as the previous sample, and no more than that")
    void laterSnapshotKeepsExactlyOnePreviousSample() {
        ProjectileTracks tracks = new ProjectileTracks();
        tracks.observeSnapshot(7L, 0, 0, 0, 0f, 0f, 0f, 0L);
        tracks.observeSnapshot(7L, 5, 0, 0, 1f, 0f, 0f, 4L);
        tracks.observeSnapshot(7L, 9, 0, 0, 1f, 0f, 0f, 8L);

        assertEquals(1, tracks.trackCount());
        ProjectileTracks.Track track = tracks.track(7L).orElseThrow();
        assertEquals(9.0, track.worldX());
        assertEquals(8L, track.latest().arrivalTick());
        ProjectileTracks.Sample previous = track.previous().orElseThrow();
        assertEquals(5.0, previous.worldX(), "the previous sample is the one before the latest");
        assertEquals(4L, previous.arrivalTick());
    }

    @Test
    @DisplayName("a causal event is remembered and pins the round's track to where it happened")
    void causalEventIsRememberedAndPinsTheTrack() {
        ProjectileTracks tracks = new ProjectileTracks();
        tracks.observeSnapshot(7L, 0, 0, 0, 3f, 0f, 0f, 0L);

        assertTrue(tracks.observeEvent(7L, 1, 90.0, 1.0, 2.0));

        List<ProjectileTracks.CausalEvent> events = tracks.recentEvents();
        assertEquals(1, events.size());
        assertEquals(7L, events.get(0).projectileVisualId());
        assertEquals(1, events.get(0).eventKindOrdinal());
        assertEquals(90.0, events.get(0).worldX());
        ProjectileTracks.Track track = tracks.track(7L).orElseThrow();
        assertEquals(90.0, track.worldX(),
                "the causal moment's own position is the last thing known about the round");
        assertEquals(3f, track.velocityX(), "an event carries no velocity, so the last one survives");
        assertTrue(track.pinned(), "a committed moment's position wins over any interpolation");
    }

    @Test
    @DisplayName("forgetting a round drops its track but keeps the causal event that ended it")
    void forgettingDropsTheTrackNotTheEvent() {
        ProjectileTracks tracks = new ProjectileTracks();
        tracks.observeSnapshot(7L, 0, 0, 0, 3f, 0f, 0f, 0L);
        tracks.observeEvent(7L, 1, 90.0, 0.0, 0.0);

        tracks.forget(7L);

        assertEquals(Optional.empty(), tracks.track(7L));
        assertEquals(0, tracks.trackCount());
        assertFalse(tracks.sample(7L, 50L, 0.0, new ProjectilePose()),
                "a forgotten round must not be drawn from a stale track");
        assertEquals(1, tracks.recentEvents().size(),
                "a client that saw the impact must still remember the impact happened");
    }

    @Test
    @DisplayName("an event for a round no track exists for is still remembered")
    void eventForAnUnknownRoundIsStillRemembered() {
        ProjectileTracks tracks = new ProjectileTracks();

        assertTrue(tracks.observeEvent(99L, 0, 1.0, 2.0, 3.0));

        assertEquals(1, tracks.recentEvents().size());
        assertEquals(0, tracks.trackCount(),
                "an event must not fabricate a trajectory the server never sent a snapshot for");
    }

    @Test
    @DisplayName("the track set is capped, dropping the least recently updated round")
    void trackSetIsCappedAtItsDeclaredBound() {
        ProjectileTracks tracks = new ProjectileTracks();
        for (long id = 1; id <= ProjectileTracks.MAX_TRACKS + 25; id++) {
            tracks.observeSnapshot(id, id, 0, 0, 0f, 0f, 0f, id);
        }

        assertEquals(ProjectileTracks.MAX_TRACKS, tracks.trackCount());
        assertTrue(tracks.track(1L).isEmpty(), "the oldest round must be the one evicted");
        assertTrue(tracks.track(ProjectileTracks.MAX_TRACKS + 25L).isPresent(),
                "the newest round must survive");
    }

    @Test
    @DisplayName("a round still being snapshotted outlives one whose sender went silent")
    void recentlyUpdatedTrackSurvivesEvictionAheadOfASilentOne() {
        ProjectileTracks tracks = new ProjectileTracks();
        tracks.observeSnapshot(1L, 0, 0, 0, 0f, 0f, 0f, 0L);
        tracks.observeSnapshot(2L, 0, 0, 0, 0f, 0f, 0f, 0L);
        // Round 1 keeps being updated; round 2 goes silent.
        for (long id = 3; id <= ProjectileTracks.MAX_TRACKS + 1; id++) {
            tracks.observeSnapshot(1L, id, 0, 0, 0f, 0f, 0f, id);
            tracks.observeSnapshot(id, 0, 0, 0, 0f, 0f, 0f, id);
        }

        assertEquals(ProjectileTracks.MAX_TRACKS, tracks.trackCount());
        assertTrue(tracks.track(1L).isPresent(), "a round still being snapshotted must not be evicted");
        assertTrue(tracks.track(2L).isEmpty(), "the silent round is the one that goes");
    }

    @Test
    @DisplayName("drawing a round every frame does not protect it from eviction: only a snapshot does")
    void samplingDoesNotCountAsAnUpdateForEviction() {
        ProjectileTracks tracks = new ProjectileTracks();
        tracks.observeSnapshot(1L, 0, 0, 0, 0f, 0f, 0f, 0L);
        tracks.observeSnapshot(2L, 0, 0, 0, 0f, 0f, 0f, 1L);
        ProjectilePose pose = new ProjectilePose();
        for (long id = 3; id <= ProjectileTracks.MAX_TRACKS + 1; id++) {
            // A renderer reads round 1 every frame while round 2 is the one the server keeps updating.
            tracks.sample(1L, id, 0.5, pose);
            tracks.observeSnapshot(2L, id, 0, 0, 0f, 0f, 0f, id);
            tracks.observeSnapshot(id, 0, 0, 0, 0f, 0f, 0f, id);
        }

        assertTrue(tracks.track(1L).isEmpty(), "the round the server went silent on is the one evicted");
        assertTrue(tracks.track(2L).isPresent());
    }

    @Test
    @DisplayName("the causal event ring is capped, oldest dropped first")
    void causalEventRingIsCapped() {
        ProjectileTracks tracks = new ProjectileTracks();
        for (long id = 1; id <= ProjectileTracks.MAX_RECENT_EVENTS + 10; id++) {
            tracks.observeEvent(id, 1, id, 0, 0);
        }

        List<ProjectileTracks.CausalEvent> events = tracks.recentEvents();
        assertEquals(ProjectileTracks.MAX_RECENT_EVENTS, events.size());
        assertEquals(11L, events.get(0).projectileVisualId(), "the oldest events must be the ones dropped");
        assertEquals(
                ProjectileTracks.MAX_RECENT_EVENTS + 10L,
                events.get(events.size() - 1).projectileVisualId());
    }

    @Test
    @DisplayName("a non-finite coordinate is refused rather than stored")
    void nonFiniteCoordinatesAreRefused() {
        ProjectileTracks tracks = new ProjectileTracks();

        assertFalse(tracks.observeSnapshot(1L, Double.NaN, 0, 0, 0f, 0f, 0f, 0L));
        assertFalse(tracks.observeSnapshot(2L, 0, 0, 0, Float.POSITIVE_INFINITY, 0f, 0f, 0L));
        assertFalse(tracks.observeEvent(3L, 1, 0, Double.NEGATIVE_INFINITY, 0));

        assertEquals(0, tracks.trackCount());
        assertTrue(tracks.recentEvents().isEmpty());
    }

    @Test
    @DisplayName("clear drops every track and every remembered event, so no stale track survives a reconnect")
    void clearDropsEverything() {
        ProjectileTracks tracks = new ProjectileTracks();
        tracks.observeSnapshot(1L, 0, 0, 0, 0f, 0f, 0f, 0L);
        tracks.observeSnapshot(1L, 8, 0, 0, 2f, 0f, 0f, 4L);
        tracks.observeEvent(1L, 0, 0, 0, 0);

        tracks.clear();

        assertEquals(0, tracks.trackCount());
        assertTrue(tracks.tracks().isEmpty());
        assertTrue(tracks.recentEvents().isEmpty());
        assertFalse(tracks.sample(1L, 4L, 0.0, new ProjectilePose()),
                "nothing may be drawn from a track that predates the reconnect");
    }

    @Nested
    @DisplayName("interpolation")
    class Interpolation {

        /**
         * A jittered arrival may legitimately draw a little faster or slower than the round's own
         * speed while the correction is absorbed; twice a frame's travel is well below anything
         * that reads as a step at four frames a tick, and a raw 4-tick hop would be sixteen times.
         */
        private static final double JITTER_STEP_BOUND = 2.0 * SPEED / 4.0;

        @Test
        @DisplayName("a steady cadence draws a torpedo at its exact speed with no stepping")
        void steadyCadenceDrawsAtConstantSpeed() {
            ProjectileTracks tracks = new ProjectileTracks();
            // Snapshots every CADENCE ticks, each CADENCE * SPEED further along: a straight torpedo.
            for (int n = 0; n <= 10; n++) {
                snapshotAt(tracks, 1L, n * CADENCE, n * CADENCE * SPEED);
            }

            // Draw the interval between the ninth and tenth arrivals, four frames a tick.
            List<Double> xs = drawnX(tracks, 1L, 10 * CADENCE, 11 * CADENCE);

            double perFrame = SPEED / 4.0;
            for (int i = 1; i < xs.size(); i++) {
                assertEquals(perFrame, xs.get(i) - xs.get(i - 1), 1e-9,
                        "every frame must advance by exactly the same distance");
            }
            // The segment starts at the previous sample and would reach the latest at the next arrival.
            assertEquals(9 * CADENCE * SPEED, xs.get(0), 1e-9);
            assertEquals(10 * CADENCE * SPEED, sample(tracks, 1L, 11 * CADENCE, 0.0).worldX(), 1e-9);
        }

        @Test
        @DisplayName("the drawn position is continuous across a snapshot arrival at the steady cadence")
        void arrivalIsContinuousAtTheSteadyCadence() {
            ProjectileTracks tracks = new ProjectileTracks();
            snapshotAt(tracks, 1L, 0, 0);
            snapshotAt(tracks, 1L, CADENCE, CADENCE * SPEED);
            double justBefore = sample(tracks, 1L, 2 * CADENCE - 1, 0.75).worldX();

            snapshotAt(tracks, 1L, 2 * CADENCE, 2 * CADENCE * SPEED);

            double justAfter = sample(tracks, 1L, 2 * CADENCE, 0.0).worldX();
            assertEquals(SPEED / 4.0, justAfter - justBefore, 1e-9,
                    "the frame straddling an arrival must advance like any other");
        }

        @Test
        @DisplayName("a partial tick of one is the same moment as the next tick's partial tick of zero")
        void partialTickOfOneIsTheNextTick() {
            ProjectileTracks tracks = new ProjectileTracks();
            snapshotAt(tracks, 1L, 0, 0);
            snapshotAt(tracks, 1L, CADENCE, CADENCE * SPEED);

            for (long tick = CADENCE; tick < 3 * CADENCE; tick++) {
                assertEquals(sample(tracks, 1L, tick + 1, 0.0).worldX(), sample(tracks, 1L, tick, 1.0).worldX(), 1e-9);
            }
        }

        @Test
        @DisplayName("an early arrival, by one to three ticks, is absorbed rather than drawn as a hop")
        void earlyArrivalIsSmooth() {
            for (long early = 1; early < CADENCE; early++) {
                ProjectileTracks tracks = new ProjectileTracks();
                snapshotAt(tracks, 1L, 0, 0);
                snapshotAt(tracks, 1L, CADENCE, CADENCE * SPEED);
                List<Double> xs = drawnX(tracks, 1L, CADENCE, 2 * CADENCE - early);
                // The third snapshot lands early; the server still moved the round a full cadence.
                snapshotAt(tracks, 1L, 2 * CADENCE - early, 2 * CADENCE * SPEED);
                xs.addAll(drawnX(tracks, 1L, 2 * CADENCE - early, 3 * CADENCE));
                // The fourth is back on the server's own cadence.
                snapshotAt(tracks, 1L, 3 * CADENCE, 3 * CADENCE * SPEED);
                xs.addAll(drawnX(tracks, 1L, 3 * CADENCE, 4 * CADENCE));

                assertSmooth(xs, JITTER_STEP_BOUND, early + " ticks early");
                assertEquals(3 * CADENCE * SPEED, sample(tracks, 1L, 4 * CADENCE, 0.0).worldX(), 1e-9,
                        early + " ticks early: back on the authoritative segment one cadence later");
            }
        }

        @Test
        @DisplayName("a late arrival, by one tick to past the extrapolation bound, never draws a hop or a reversal")
        void lateArrivalIsSmooth() {
            for (long late : List.of(1L, 3L, 5L, 9L, 11L, 13L)) {
                ProjectileTracks tracks = new ProjectileTracks();
                snapshotAt(tracks, 1L, 0, 0);
                snapshotAt(tracks, 1L, CADENCE, CADENCE * SPEED);
                List<Double> xs = drawnX(tracks, 1L, CADENCE, 2 * CADENCE + late);
                // The third snapshot lands late.
                snapshotAt(tracks, 1L, 2 * CADENCE + late, 2 * CADENCE * SPEED);
                xs.addAll(drawnX(tracks, 1L, 2 * CADENCE + late, 3 * CADENCE + late));
                // The fourth is back on the server's own cadence.
                snapshotAt(tracks, 1L, 3 * CADENCE + late, 3 * CADENCE * SPEED);
                xs.addAll(drawnX(tracks, 1L, 3 * CADENCE + late, 6 * CADENCE + late));

                assertSmooth(xs, JITTER_STEP_BOUND, late + " ticks late");
                assertTrue(xs.get(xs.size() - 1) > xs.get(0), late + " ticks late: the round still made progress");
            }
        }

        @Test
        @DisplayName("a round drawn past where a late sample puts it holds still until the truth catches up")
        void lateArrivalHoldsRatherThanReversing() {
            for (long late : List.of(5L, 9L)) {
                ProjectileTracks tracks = new ProjectileTracks();
                snapshotAt(tracks, 1L, 0, 0);
                snapshotAt(tracks, 1L, CADENCE, CADENCE * SPEED);
                long arrival = 2 * CADENCE + late;
                // The round has been extrapolated past where the late sample's segment ends...
                long extrapolated = Math.min(late, ProjectileTracks.MAX_EXTRAPOLATION_TICKS);
                double drawnBefore = sample(tracks, 1L, arrival, 0.0).worldX();
                assertEquals(CADENCE * SPEED + extrapolated * SPEED, drawnBefore, 1e-9);

                snapshotAt(tracks, 1L, arrival, 2 * CADENCE * SPEED);

                // ...so the window stretches to exactly the ticks the segment needs to reach it.
                ProjectileTracks.Track track = tracks.track(1L).orElseThrow();
                assertEquals(extrapolated, track.correctionTicks(), 1e-9, late + " ticks late");
                for (long tick = arrival; tick < arrival + extrapolated; tick++) {
                    assertEquals(drawnBefore, sample(tracks, 1L, tick, 0.5).worldX(), 1e-9,
                            late + " ticks late: held, not reversed");
                }
                assertTrue(sample(tracks, 1L, arrival + extrapolated + 1, 0.0).worldX() > drawnBefore,
                        late + " ticks late: moving again once the truth has caught up");
            }
        }

        @Test
        @DisplayName("a sample stamped earlier than the latest one is ignored rather than applied")
        void outOfOrderSampleIsIgnored() {
            ProjectileTracks tracks = new ProjectileTracks();
            snapshotAt(tracks, 1L, 0, 0);
            snapshotAt(tracks, 1L, CADENCE, CADENCE * SPEED);

            assertFalse(tracks.observeSnapshot(1L, -100.0, 0, 0, SPEED, 0f, 0f, CADENCE - 1),
                    "a stale sample must be refused");

            ProjectileTracks.Track track = tracks.track(1L).orElseThrow();
            assertEquals(CADENCE * SPEED, track.worldX(), "the latest sample is untouched");
            assertEquals(0.0, track.previous().orElseThrow().worldX(), "and so is the previous one");
        }

        @Test
        @DisplayName("a burst of samples applied in one tick catches up smoothly and lands on the newest")
        void sameTickBurstCatchesUpSmoothly() {
            ProjectileTracks tracks = new ProjectileTracks();
            snapshotAt(tracks, 1L, 0, 0);
            snapshotAt(tracks, 1L, CADENCE, CADENCE * SPEED);
            long burstTick = 2 * CADENCE;
            for (int n = 2; n <= 4; n++) {
                snapshotAt(tracks, 1L, burstTick, n * CADENCE * SPEED);
            }

            List<Double> xs = drawnX(tracks, 1L, burstTick, burstTick + CADENCE);

            assertEquals(CADENCE * SPEED, xs.get(0), 1e-9, "no snap at the burst: drawn where it was");
            assertSmooth(xs, 3.0 * SPEED / 4.0, "a three-sample burst catches up at three times the speed");
            assertEquals(4 * CADENCE * SPEED, sample(tracks, 1L, burstTick + CADENCE, 0.0).worldX(), 1e-9,
                    "and is drawn exactly on the newest sample one cadence later");
        }

        @Test
        @DisplayName("a disagreement wider than the snap bound snaps to the new segment instead of sliding")
        void wideDisagreementSnaps() {
            ProjectileTracks tracks = new ProjectileTracks();
            snapshotAt(tracks, 1L, 0, 0);
            snapshotAt(tracks, 1L, CADENCE, CADENCE * SPEED);
            long burstTick = 2 * CADENCE;
            double bound = ProjectileTracks.SNAP_CORRECTION_CADENCES * CADENCE * SPEED;
            for (int n = 2; n <= 12; n++) {
                snapshotAt(tracks, 1L, burstTick, n * CADENCE * SPEED);
                // Every sample in the burst: the drawn round never lags the segment start by more
                // than the snap bound, whatever it lagged by before this sample landed.
                double previous = tracks.track(1L).orElseThrow().previous().orElseThrow().worldX();
                double drawn = sample(tracks, 1L, burstTick, 0.0).worldX();
                assertTrue(previous - drawn <= bound + 1e-9,
                        "after sample " + n + " the round is drawn " + (previous - drawn) + " behind the segment");
                assertTrue(previous - drawn >= 0.0, "and never ahead of it");
            }

            List<Double> xs = drawnX(tracks, 1L, burstTick, burstTick + CADENCE);
            assertSmooth(xs, (ProjectileTracks.SNAP_CORRECTION_CADENCES + 1) * SPEED / 4.0,
                    "the catch-up is at most one cadence of travel per cadence beyond the round's own speed");
            assertEquals(12 * CADENCE * SPEED, sample(tracks, 1L, burstTick + CADENCE, 0.0).worldX(), 1e-9,
                    "and it lands exactly on the newest sample one cadence later");
        }

        @Test
        @DisplayName("a guidance direction change converges within the correction window instead of snapping")
        void directionChangeConvergesWithinTheWindow() {
            ProjectileTracks tracks = new ProjectileTracks();
            snapshotAt(tracks, 1L, 0, 0);
            snapshotAt(tracks, 1L, CADENCE, CADENCE * SPEED);
            // The next snapshot is late, so the round has been extrapolated straight along +x...
            long lateTick = 2 * CADENCE + 2;
            ProjectilePose beforeTurn = sample(tracks, 1L, lateTick, 0.0);
            assertEquals(CADENCE * SPEED + 2 * SPEED, beforeTurn.worldX(), 1e-9);
            assertEquals(0.0, beforeTurn.worldZ(), 1e-9);
            // ...but the server says it turned: it is now well off to +z with a +z velocity.
            double turnedZ = 6.0;
            assertTrue(tracks.observeSnapshot(1L, 2 * CADENCE * SPEED, 0, turnedZ, 0f, 0f, SPEED, lateTick));

            ProjectilePose atArrival = sample(tracks, 1L, lateTick, 0.0);
            assertEquals(beforeTurn.worldX(), atArrival.worldX(), 1e-9, "no snap on arrival, in x");
            assertEquals(beforeTurn.worldZ(), atArrival.worldZ(), 1e-9, "no snap on arrival, in z");

            double previousZ = atArrival.worldZ();
            for (long tick = lateTick; tick < lateTick + ProjectileTracks.CORRECTION_WINDOW_TICKS; tick++) {
                for (int quarter = 0; quarter < 4; quarter++) {
                    double z = sample(tracks, 1L, tick, quarter / 4.0).worldZ();
                    assertTrue(z >= previousZ - 1e-9, "the correction must move monotonically toward the truth");
                    previousZ = z;
                }
            }
            // Once the window has elapsed the drawn position lies exactly on the authoritative segment.
            long converged = lateTick + ProjectileTracks.CORRECTION_WINDOW_TICKS;
            ProjectilePose after = sample(tracks, 1L, converged, 0.0);
            assertEquals(2 * CADENCE * SPEED, after.worldX(), 1e-9);
            assertEquals(turnedZ, after.worldZ(), 1e-9,
                    "after the window the round is drawn where the server says it is");
            assertEquals(1.0, after.headingZ(), 1e-6, "and it points the way the server says it is going");
        }

        @Test
        @DisplayName("a silent sender stops the round after the bounded extrapolation window, then drops it")
        void silentSenderStopsTheRoundThenDropsIt() {
            ProjectileTracks tracks = new ProjectileTracks();
            snapshotAt(tracks, 1L, 0, 0);
            snapshotAt(tracks, 1L, CADENCE, CADENCE * SPEED);

            long stopTick = CADENCE + CADENCE + ProjectileTracks.MAX_EXTRAPOLATION_TICKS;
            double stopped = sample(tracks, 1L, stopTick, 0.0).worldX();
            assertEquals(CADENCE * SPEED + ProjectileTracks.MAX_EXTRAPOLATION_TICKS * SPEED, stopped, 1e-9,
                    "extrapolation runs from the latest sample for exactly the bounded window");
            long staleTick = CADENCE + ProjectileTracks.STALE_AFTER_TICKS;
            for (long tick = stopTick; tick < staleTick; tick++) {
                assertEquals(stopped, sample(tracks, 1L, tick, 0.5).worldX(), 1e-9,
                        "a round whose sender went silent must hold, not drift");
            }
            assertFalse(tracks.sample(1L, staleTick, 0.0, new ProjectilePose()),
                    "and once stale it is no longer drawn at all");
            assertTrue(tracks.track(1L).orElseThrow().expired(staleTick));
            tracks.expire(staleTick);
            assertEquals(0, tracks.trackCount(), "expire drops the stale track");
        }

        @Test
        @DisplayName("expire keeps every round whose sender is still talking")
        void expireKeepsLiveRounds() {
            ProjectileTracks tracks = new ProjectileTracks();
            snapshotAt(tracks, 1L, 0, 0);
            snapshotAt(tracks, 2L, ProjectileTracks.STALE_AFTER_TICKS - 1, 0);

            tracks.expire(ProjectileTracks.STALE_AFTER_TICKS);

            assertTrue(tracks.track(1L).isEmpty());
            assertTrue(tracks.track(2L).isPresent());
        }

        @Test
        @DisplayName("regression: one sample and 200 ticks of silence, and the position stops moving")
        void oneSampleAndTwoHundredTicksOfSilenceStops() {
            ProjectileTracks tracks = new ProjectileTracks();
            snapshotAt(tracks, 1L, 0, 0);
            ProjectilePose pose = new ProjectilePose();

            assertTrue(tracks.sample(1L, 0, 0.0, pose));
            double last = pose.worldX();
            boolean stopped = false;
            boolean gone = false;
            for (long tick = 1; tick <= 200; tick++) {
                if (!tracks.sample(1L, tick, 0.0, pose)) {
                    assertTrue(stopped, "a round is dropped only after it has stopped");
                    gone = true;
                    continue;
                }
                assertFalse(gone, "once gone, gone for good");
                double x = pose.worldX();
                assertTrue(x >= last - 1e-9, "never backwards");
                if (stopped) {
                    assertEquals(last, x, 1e-9, "once stopped, stopped for good");
                } else if (x == last) {
                    stopped = true;
                }
                last = x;
            }
            assertTrue(stopped, "200 ticks of silence must have stopped the round");
            assertTrue(gone, "and dropped it");
            assertTrue(last <= (CADENCE + ProjectileTracks.MAX_EXTRAPOLATION_TICKS) * SPEED + 1e-9,
                    "it may not have travelled further than the bounded window allows");
        }

        @Test
        @DisplayName("a sample arriving after the round was held resumes from the new sample rather than sliding")
        void sampleAfterAHoldResumesFromTheNewSample() {
            ProjectileTracks tracks = new ProjectileTracks();
            snapshotAt(tracks, 1L, 0, 0);
            snapshotAt(tracks, 1L, CADENCE, CADENCE * SPEED);
            long silence = ProjectileTracks.STALE_AFTER_TICKS - 2;
            long resumeTick = CADENCE + silence;
            double held = sample(tracks, 1L, resumeTick, 0.0).worldX();
            // The server kept flying the round the whole time.
            double serverX = CADENCE * SPEED + silence * SPEED;

            snapshotAt(tracks, 1L, resumeTick, serverX);

            ProjectileTracks.Track track = tracks.track(1L).orElseThrow();
            assertTrue(track.previous().isEmpty(), "a previous sample from before the hold describes nothing");
            List<Double> xs = drawnX(tracks, 1L, resumeTick, resumeTick + 2 * CADENCE);
            assertEquals(serverX - CADENCE * SPEED, xs.get(0), 1e-9,
                    "drawn one cadence behind the new sample, as a mid-flight entry is");
            assertTrue(xs.get(0) > held, "the snap is forward, onto the new segment");
            assertSmooth(xs, SPEED / 4.0 + 1e-9, "and from there it flies at its own speed");
        }

        @Test
        @DisplayName("a round entering interest mid-flight is drawn from velocity extrapolation until a second sample")
        void singleSampleDrawsFromVelocity() {
            ProjectileTracks tracks = new ProjectileTracks();
            snapshotAt(tracks, 1L, 100, 50.0);

            List<Double> xs = drawnX(tracks, 1L, 100, 100 + CADENCE);
            double perFrame = SPEED / 4.0;
            for (int i = 1; i < xs.size(); i++) {
                assertEquals(perFrame, xs.get(i) - xs.get(i - 1), 1e-9,
                        "a lone sample still moves at the server's stated velocity");
            }
            ProjectilePose pose = sample(tracks, 1L, 100, 0.0);
            assertEquals(50.0 - CADENCE * SPEED, pose.worldX(), 1e-9, "drawn one cadence behind the sample");
            assertEquals(1.0, pose.headingX(), 1e-6, "and pointing along its velocity");
            assertEquals(0.0, pose.headingY(), 1e-6);
            assertEquals(0.0, pose.headingZ(), 1e-6);
        }

        @Test
        @DisplayName("the second sample after a mid-flight entry continues the motion without a stall or a hop")
        void secondSampleAfterEntryIsSmooth() {
            ProjectileTracks tracks = new ProjectileTracks();
            snapshotAt(tracks, 1L, 100, 50.0);
            List<Double> xs = drawnX(tracks, 1L, 100, 100 + CADENCE);
            snapshotAt(tracks, 1L, 100 + CADENCE, 50.0 + CADENCE * SPEED);
            xs.addAll(drawnX(tracks, 1L, 100 + CADENCE, 100 + 2 * CADENCE));

            double perFrame = SPEED / 4.0;
            for (int i = 1; i < xs.size(); i++) {
                assertEquals(perFrame, xs.get(i) - xs.get(i - 1), 1e-9,
                        "frame " + i + " must advance like every other across the first pair");
            }
        }

        @Test
        @DisplayName("snapshots arriving every tick, faster than the cadence, never reverse or run away")
        void everyTickArrivalsStayBounded() {
            ProjectileTracks tracks = new ProjectileTracks();
            List<Double> xs = new ArrayList<>();
            for (long tick = 0; tick < 200; tick++) {
                snapshotAt(tracks, 1L, tick, tick * SPEED);
                xs.addAll(drawnX(tracks, 1L, tick, tick + 1));
            }

            assertSmooth(xs, JITTER_STEP_BOUND, "every-tick arrivals");
            double lag = 199 * SPEED - xs.get(xs.size() - 1);
            assertTrue(lag >= 0.0 && lag <= 2 * CADENCE * SPEED + 1e-9,
                    "the drawn round trails the latest sample by a bounded amount, got " + lag);
        }

        @Test
        @DisplayName("a terminal event snaps the round exactly to the authoritative position, whatever the clock says")
        void terminalEventSnapsExactly() {
            ProjectileTracks tracks = new ProjectileTracks();
            snapshotAt(tracks, 1L, 0, 0);
            snapshotAt(tracks, 1L, CADENCE, CADENCE * SPEED);
            ProjectilePose beforeEvent = sample(tracks, 1L, CADENCE + 1, 0.5);
            assertEquals(1.5 * SPEED, beforeEvent.worldX(), 1e-9,
                    "the round was still being drawn short of the impact");

            tracks.observeEvent(1L, 1, 12.0, 3.0, -4.0);

            for (long tick = 0; tick <= 3 * CADENCE + ProjectileTracks.MAX_EXTRAPOLATION_TICKS; tick++) {
                ProjectilePose pose = sample(tracks, 1L, tick, 0.5);
                assertEquals(12.0, pose.worldX(), "an explosion happens where the server says it happened");
                assertEquals(3.0, pose.worldY());
                assertEquals(-4.0, pose.worldZ());
            }
            assertEquals(1.0, sample(tracks, 1L, CADENCE, 0.0).headingX(), 1e-6,
                    "the last known heading survives the snap");
        }

        @Test
        @DisplayName("a snapshot after a non-terminal event resumes interpolation from the pinned position")
        void snapshotAfterAPinResumesFromThePin() {
            ProjectileTracks tracks = new ProjectileTracks();
            snapshotAt(tracks, 1L, 0, 0);
            tracks.observeEvent(1L, 0, 4.0, 0.0, 0.0);

            snapshotAt(tracks, 1L, CADENCE, 4.0 + CADENCE * SPEED);

            ProjectileTracks.Track track = tracks.track(1L).orElseThrow();
            assertFalse(track.pinned());
            assertEquals(4.0, sample(tracks, 1L, CADENCE, 0.0).worldX(), 1e-9,
                    "the segment starts where the round was pinned");
            assertEquals(4.0 + CADENCE * SPEED, sample(tracks, 1L, 2 * CADENCE, 0.0).worldX(), 1e-9);
        }

        @Test
        @DisplayName("the heading turns smoothly between the two samples' velocities")
        void headingInterpolatesBetweenSamples() {
            ProjectileTracks tracks = new ProjectileTracks();
            tracks.observeSnapshot(1L, 0, 0, 0, 2f, 0f, 0f, 0L);
            tracks.observeSnapshot(1L, 8, 0, 0, 0f, 0f, 2f, CADENCE);

            ProjectilePose start = sample(tracks, 1L, CADENCE, 0.0);
            ProjectilePose middle = sample(tracks, 1L, CADENCE + CADENCE / 2, 0.0);
            ProjectilePose end = sample(tracks, 1L, 2 * CADENCE, 0.0);

            assertEquals(1.0, start.headingX(), 1e-6);
            assertEquals(Math.sqrt(0.5), middle.headingX(), 1e-6, "halfway, the nose is halfway round");
            assertEquals(Math.sqrt(0.5), middle.headingZ(), 1e-6);
            assertEquals(1.0, end.headingZ(), 1e-6);
            assertEquals(1.0, length(middle), 1e-9, "the heading is always a unit vector");
        }

        @Test
        @DisplayName("a velocity reversal keeps the heading a unit vector through the cancellation")
        void velocityReversalKeepsAUnitHeading() {
            ProjectileTracks tracks = new ProjectileTracks();
            tracks.observeSnapshot(1L, 0, 0, 0, SPEED, 0f, 0f, 0L);
            tracks.observeSnapshot(1L, CADENCE * SPEED, 0, 0, -SPEED, 0f, 0f, CADENCE);

            List<Double> xs = drawnX(tracks, 1L, CADENCE, 2 * CADENCE);
            assertSmooth(xs, SPEED / 4.0 + 1e-9, "the position still walks the segment");
            for (long tick = CADENCE; tick < 2 * CADENCE; tick++) {
                for (int quarter = 0; quarter < 4; quarter++) {
                    ProjectilePose pose = sample(tracks, 1L, tick, quarter / 4.0);
                    assertEquals(1.0, length(pose), 1e-9, "unit heading at every frame");
                    assertEquals(0.0, pose.headingY(), 1e-9);
                    assertEquals(0.0, pose.headingZ(), 1e-9);
                }
            }
            assertEquals(1.0, sample(tracks, 1L, CADENCE, 0.5).headingX(), 1e-6, "starts pointing the old way");
            assertEquals(-1.0, sample(tracks, 1L, 2 * CADENCE, 0.0).headingX(), 1e-6, "ends pointing the new way");
        }

        @Test
        @DisplayName("a round with no velocity keeps its own last heading, never the previous round's")
        void zeroVelocityKeepsItsOwnHeading() {
            ProjectileTracks tracks = new ProjectileTracks();
            tracks.observeSnapshot(1L, 0, 0, 0, 0f, 3f, 0f, 0L);
            tracks.observeSnapshot(2L, 1, 2, 3, 0f, 0f, 0f, 0L);
            tracks.observeSnapshot(3L, 0, 0, 0, SPEED, 0f, 0f, 0L);
            tracks.observeSnapshot(3L, CADENCE * SPEED, 0, 0, 0f, 0f, 0f, CADENCE);
            ProjectilePose pose = new ProjectilePose();

            assertTrue(tracks.sample(1L, 0, 0.0, pose));
            assertEquals(1.0, pose.headingY(), 1e-9, "the pose now carries round 1's heading");
            assertTrue(tracks.sample(2L, 0, 0.0, pose));
            assertEquals(1.0, pose.headingZ(), 1e-9, "a round that never had a velocity points the default way");
            assertEquals(0.0, pose.headingY(), 1e-9, "not the way the last round sampled into this pose pointed");
            assertEquals(1.0, pose.worldX(), 1e-9, "and a round with no velocity stays where it was reported");
            assertTrue(tracks.sample(3L, 2 * CADENCE + 1, 0.0, pose));
            assertEquals(1.0, pose.headingX(), 1e-9, "a round that stopped keeps pointing the way it last flew");
        }

        @Test
        @DisplayName("a sample before the latest arrival is clamped to the arrival, never extrapolated backwards")
        void samplingBeforeArrivalClamps() {
            ProjectileTracks tracks = new ProjectileTracks();
            snapshotAt(tracks, 1L, 0, 0);
            snapshotAt(tracks, 1L, CADENCE, CADENCE * SPEED);

            assertEquals(sample(tracks, 1L, CADENCE, 0.0).worldX(), sample(tracks, 1L, 0, 0.0).worldX(), 1e-9);
        }

        @Test
        @DisplayName("an unknown round does not sample and leaves the pose untouched")
        void unknownRoundDoesNotSample() {
            ProjectileTracks tracks = new ProjectileTracks();
            tracks.observeSnapshot(1L, 7, 8, 9, 0f, 3f, 0f, 0L);
            ProjectilePose pose = new ProjectilePose();
            assertTrue(tracks.sample(1L, 0, 0.0, pose));

            assertFalse(tracks.sample(42L, 0, 0.0, pose));

            assertEquals(7.0, pose.worldX());
            assertEquals(8.0 - CADENCE * 3.0, pose.worldY(), 1e-9);
            assertEquals(1.0, pose.headingY(), 1e-9);
        }

        @Test
        @DisplayName("a partial tick outside [0, 1] is refused, as the shield store refuses it")
        void partialTickIsValidated() {
            ProjectileTracks tracks = new ProjectileTracks();
            snapshotAt(tracks, 1L, 0, 0);
            ProjectilePose pose = new ProjectilePose();

            assertThrows(IllegalArgumentException.class, () -> tracks.sample(1L, 0, -0.1, pose));
            assertThrows(IllegalArgumentException.class, () -> tracks.sample(1L, 0, 1.1, pose));
            assertThrows(IllegalArgumentException.class, () -> tracks.sample(1L, 0, Double.NaN, pose));
            assertThrows(IllegalArgumentException.class, () -> tracks.sample(42L, 0, 1.1, pose),
                    "an unknown round does not make a bad partial tick acceptable");
        }

        @Test
        @DisplayName("every track can be visited in place, so a renderer needs no per-frame list")
        void tracksCanBeVisitedWithoutCopying() {
            ProjectileTracks tracks = new ProjectileTracks();
            snapshotAt(tracks, 1L, 0, 0);
            snapshotAt(tracks, 2L, 0, 10);
            List<Long> visited = new ArrayList<>();

            tracks.forEachTrack(track -> visited.add(track.projectileVisualId()));

            assertEquals(List.of(1L, 2L), visited);
        }

        private static double length(ProjectilePose pose) {
            return Math.sqrt(pose.headingX() * pose.headingX()
                    + pose.headingY() * pose.headingY() + pose.headingZ() * pose.headingZ());
        }
    }

    /**
     * Issue #153's munition identity: a round learns which family it is once, from the moment that
     * opened its flight, and keeps it for the life of the track a renderer draws from.
     *
     * <p>The ordinals here are raw on purpose. This store holds whatever the wire module handed it,
     * exactly as it does an event kind's ordinal, and never looks a family up — so these cases use
     * bare numbers rather than a {@code MunitionKind} this module may not name.
     */
    @Nested
    @DisplayName("munition identity")
    class MunitionIdentity {

        private static final int TORPEDO = 0;
        private static final int MISSILE = 1;
        private static final int LAUNCH = 0;
        private static final int IMPACT = 1;

        private static int kindOf(ProjectileTracks tracks, long id) {
            return tracks.track(id).orElseThrow().munitionKindOrdinal();
        }

        @Test
        @DisplayName("a launch before the round's first snapshot names the track that snapshot creates")
        void identityLearnedBeforeTheFirstSnapshotSurvivesToTheTrack() {
            ProjectileTracks tracks = new ProjectileTracks();

            assertTrue(tracks.observeEvent(1L, LAUNCH, TORPEDO, 0, 0, 0));
            snapshotAt(tracks, 1L, 0, 0);

            assertEquals(TORPEDO, kindOf(tracks, 1L),
                    "the cadence is staggered, so the launch almost always lands first");
        }

        @Test
        @DisplayName("a launch after the round's first snapshot still names the live track")
        void identityLearnedAfterTheFirstSnapshotReachesTheLiveTrack() {
            ProjectileTracks tracks = new ProjectileTracks();
            snapshotAt(tracks, 1L, 0, 0);

            assertTrue(tracks.observeEvent(1L, LAUNCH, MISSILE, 0, 0, 0));

            assertEquals(MISSILE, kindOf(tracks, 1L));
        }

        @Test
        @DisplayName("a round nothing named carries the unknown sentinel rather than a guess")
        void anUnnamedRoundIsExplicitlyUnknown() {
            ProjectileTracks tracks = new ProjectileTracks();

            snapshotAt(tracks, 1L, 0, 0);

            assertEquals(ProjectileTracks.UNKNOWN_MUNITION_KIND, kindOf(tracks, 1L));
        }

        @Test
        @DisplayName("identity is learned once: a later naming cannot re-label a round")
        void identityIsLearnedOnce() {
            ProjectileTracks tracks = new ProjectileTracks();
            assertTrue(tracks.observeEvent(1L, LAUNCH, TORPEDO, 0, 0, 0));
            snapshotAt(tracks, 1L, 0, 0);

            assertTrue(tracks.observeEvent(1L, LAUNCH, MISSILE, 0, 0, 0));

            assertEquals(TORPEDO, kindOf(tracks, 1L));
        }

        @Test
        @DisplayName("a moment that names no family leaves the one already learned alone")
        void anUnnamedMomentDoesNotUnlearnAFamily() {
            ProjectileTracks tracks = new ProjectileTracks();
            assertTrue(tracks.observeEvent(1L, LAUNCH, TORPEDO, 0, 0, 0));
            snapshotAt(tracks, 1L, 0, 0);

            assertTrue(tracks.observeEvent(1L, IMPACT, 5, 0, 0));

            assertEquals(TORPEDO, kindOf(tracks, 1L), "a pin must not cost a round its identity");
        }

        @Test
        @DisplayName("identity lasts the whole flight, snapshot after snapshot")
        void identityLastsTheWholeFlight() {
            ProjectileTracks tracks = new ProjectileTracks();
            assertTrue(tracks.observeEvent(1L, LAUNCH, TORPEDO, 0, 0, 0));

            for (long tick = 0; tick <= CADENCE * 8; tick += CADENCE) {
                snapshotAt(tracks, 1L, tick, SPEED * tick);
                assertEquals(TORPEDO, kindOf(tracks, 1L),
                        "a renderer must know what it is drawing at tick " + tick + ", not only at launch");
            }
        }

        @Test
        @DisplayName("a round that went silent and came back is still the family it was")
        void identitySurvivesAGapInTheStream() {
            ProjectileTracks tracks = new ProjectileTracks();
            assertTrue(tracks.observeEvent(1L, LAUNCH, TORPEDO, 0, 0, 0));
            snapshotAt(tracks, 1L, 0, 0);

            // Far enough after the last sample that the track is replaced outright rather than
            // continued — the one path that builds a fresh track for a round already known.
            snapshotAt(tracks, 1L, ProjectileTracks.STALE_AFTER_TICKS + CADENCE, 500.0);

            assertEquals(TORPEDO, kindOf(tracks, 1L),
                    "a gap in the stream is not a reason to forget what the round is");
        }

        @Test
        @DisplayName("forgetting a round forgets a family learned for it, even before its first snapshot")
        void forgettingDropsAPendingFamily() {
            ProjectileTracks tracks = new ProjectileTracks();
            assertTrue(tracks.observeEvent(1L, LAUNCH, TORPEDO, 0, 0, 0));

            tracks.forget(1L);
            snapshotAt(tracks, 1L, 0, 0);

            assertEquals(ProjectileTracks.UNKNOWN_MUNITION_KIND, kindOf(tracks, 1L),
                    "the server may re-mint this id for another round");
        }

        @Test
        @DisplayName("clearing drops a family learned for a round whose first snapshot never came")
        void clearingDropsAPendingFamily() {
            ProjectileTracks tracks = new ProjectileTracks();
            assertTrue(tracks.observeEvent(1L, LAUNCH, TORPEDO, 0, 0, 0));

            tracks.clear();
            snapshotAt(tracks, 1L, 0, 0);

            assertEquals(ProjectileTracks.UNKNOWN_MUNITION_KIND, kindOf(tracks, 1L),
                    "a reconnecting client must not inherit identities from the connection before");
        }

        @Test
        @DisplayName("families learned for rounds that never arrive are bounded like the tracks are")
        void pendingFamiliesAreBounded() {
            ProjectileTracks tracks = new ProjectileTracks();
            long overflowing = ProjectileTracks.MAX_TRACKS + 1;
            for (long id = 0; id < overflowing; id++) {
                assertTrue(tracks.observeEvent(id, LAUNCH, TORPEDO, 0, 0, 0));
            }

            snapshotAt(tracks, 0L, 0, 0);
            snapshotAt(tracks, overflowing - 1, 0, 0);

            assertEquals(ProjectileTracks.UNKNOWN_MUNITION_KIND, kindOf(tracks, 0L),
                    "the oldest launch nobody ever snapshotted is what gives way at the cap");
            assertEquals(TORPEDO, kindOf(tracks, overflowing - 1),
                    "the most recent launch is still known");
        }

        @Test
        @DisplayName("expire prunes tracks only: a parked family outlives a silence and is still true")
        void aParkedFamilyIsNotAgedOutByExpire() {
            ProjectileTracks tracks = new ProjectileTracks();
            assertTrue(tracks.observeEvent(1L, LAUNCH, TORPEDO, 0, 0, 0));

            // A round whose launch this client saw and whose snapshots never came: there is no
            // track to age, so there is nothing for expire to measure staleness against.
            for (long tick = 1; tick <= ProjectileTracks.STALE_AFTER_TICKS * 4; tick++) {
                tracks.expire(tick);
            }
            snapshotAt(tracks, 1L, ProjectileTracks.STALE_AFTER_TICKS * 4, 0);

            assertEquals(TORPEDO, kindOf(tracks, 1L),
                    "a visual id never repeats in a server's lifetime, so this is the same round "
                            + "re-entering interest and its family is still true");
        }

        @Test
        @DisplayName("expiring a tracked round drops the family with the track, not before")
        void expiringATrackedRoundDropsItsFamilyWithTheTrack() {
            ProjectileTracks tracks = new ProjectileTracks();
            assertTrue(tracks.observeEvent(1L, LAUNCH, TORPEDO, 0, 0, 0));
            snapshotAt(tracks, 1L, 0, 0);
            assertEquals(TORPEDO, kindOf(tracks, 1L));

            tracks.expire(ProjectileTracks.STALE_AFTER_TICKS);

            assertTrue(tracks.track(1L).isEmpty(), "the stale track itself is pruned");
            snapshotAt(tracks, 1L, ProjectileTracks.STALE_AFTER_TICKS, 0);
            assertEquals(ProjectileTracks.UNKNOWN_MUNITION_KIND, kindOf(tracks, 1L),
                    "the family went with the track: it was adopted once and is not re-parked");
        }

        @Test
        @DisplayName("a negative ordinal names no family and is not remembered as one")
        void theUnknownSentinelIsNeverStoredAsAFamily() {
            ProjectileTracks tracks = new ProjectileTracks();

            assertTrue(tracks.observeEvent(
                    1L, LAUNCH, ProjectileTracks.UNKNOWN_MUNITION_KIND, 0, 0, 0));
            snapshotAt(tracks, 1L, 0, 0);

            assertEquals(ProjectileTracks.UNKNOWN_MUNITION_KIND, kindOf(tracks, 1L));
        }

        @Test
        @DisplayName("a refused moment learns nothing, so a malformed launch cannot label a round")
        void aRefusedMomentLearnsNothing() {
            ProjectileTracks tracks = new ProjectileTracks();

            assertFalse(tracks.observeEvent(1L, LAUNCH, TORPEDO, Double.NaN, 0, 0));
            snapshotAt(tracks, 1L, 0, 0);

            assertEquals(ProjectileTracks.UNKNOWN_MUNITION_KIND, kindOf(tracks, 1L));
        }
    }
}
