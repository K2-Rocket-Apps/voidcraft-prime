package dev.voidcraft.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The client-side track store's bounding and forgetting policy — the half of Issue #26's
 * presentation pipeline that is unit-testable without a game running, exactly as {@code
 * ShieldImpactEffectsTest} is for the shield equivalent.
 */
class ProjectileTracksTest {

    @Test
    @DisplayName("a snapshot is remembered as the round's latest known trajectory")
    void snapshotIsRemembered() {
        ProjectileTracks tracks = new ProjectileTracks();

        assertTrue(tracks.observeSnapshot(7L, 10.5, -3.0, 42.25, 1.5f, 0.0f, -2.5f));

        ProjectileTracks.Track track = tracks.track(7L).orElseThrow();
        assertEquals(7L, track.projectileVisualId());
        assertEquals(10.5, track.worldX());
        assertEquals(-3.0, track.worldY());
        assertEquals(42.25, track.worldZ());
        assertEquals(1.5f, track.velocityX());
        assertEquals(0.0f, track.velocityY());
        assertEquals(-2.5f, track.velocityZ());
        assertEquals(1, tracks.trackCount());
    }

    @Test
    @DisplayName("a later snapshot replaces the earlier one rather than accumulating")
    void laterSnapshotReplacesTheEarlierOne() {
        ProjectileTracks tracks = new ProjectileTracks();
        tracks.observeSnapshot(7L, 0, 0, 0, 0f, 0f, 0f);
        tracks.observeSnapshot(7L, 5, 0, 0, 1f, 0f, 0f);

        assertEquals(1, tracks.trackCount());
        assertEquals(5.0, tracks.track(7L).orElseThrow().worldX());
    }

    @Test
    @DisplayName("a causal event is remembered and moves the round's track to where it happened")
    void causalEventIsRememberedAndMovesTheTrack() {
        ProjectileTracks tracks = new ProjectileTracks();
        tracks.observeSnapshot(7L, 0, 0, 0, 3f, 0f, 0f);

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
    }

    @Test
    @DisplayName("forgetting a round drops its track but keeps the causal event that ended it")
    void forgettingDropsTheTrackNotTheEvent() {
        ProjectileTracks tracks = new ProjectileTracks();
        tracks.observeSnapshot(7L, 0, 0, 0, 3f, 0f, 0f);
        tracks.observeEvent(7L, 1, 90.0, 0.0, 0.0);

        tracks.forget(7L);

        assertEquals(Optional.empty(), tracks.track(7L));
        assertEquals(0, tracks.trackCount());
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
    @DisplayName("the track set is capped, dropping the least recently touched round")
    void trackSetIsCappedAtItsDeclaredBound() {
        ProjectileTracks tracks = new ProjectileTracks();
        for (long id = 1; id <= ProjectileTracks.MAX_TRACKS + 25; id++) {
            tracks.observeSnapshot(id, id, 0, 0, 0f, 0f, 0f);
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
        tracks.observeSnapshot(1L, 0, 0, 0, 0f, 0f, 0f);
        tracks.observeSnapshot(2L, 0, 0, 0, 0f, 0f, 0f);
        // Round 1 keeps being updated; round 2 goes silent.
        for (long id = 3; id <= ProjectileTracks.MAX_TRACKS + 1; id++) {
            tracks.observeSnapshot(1L, id, 0, 0, 0f, 0f, 0f);
            tracks.observeSnapshot(id, 0, 0, 0, 0f, 0f, 0f);
        }

        assertEquals(ProjectileTracks.MAX_TRACKS, tracks.trackCount());
        assertTrue(tracks.track(1L).isPresent(), "a round still being snapshotted must not be evicted");
        assertTrue(tracks.track(2L).isEmpty(), "the silent round is the one that goes");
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

        assertFalse(tracks.observeSnapshot(1L, Double.NaN, 0, 0, 0f, 0f, 0f));
        assertFalse(tracks.observeSnapshot(2L, 0, 0, 0, Float.POSITIVE_INFINITY, 0f, 0f));
        assertFalse(tracks.observeEvent(3L, 1, 0, Double.NEGATIVE_INFINITY, 0));

        assertEquals(0, tracks.trackCount());
        assertTrue(tracks.recentEvents().isEmpty());
    }

    @Test
    @DisplayName("clear drops every track and every remembered event")
    void clearDropsEverything() {
        ProjectileTracks tracks = new ProjectileTracks();
        tracks.observeSnapshot(1L, 0, 0, 0, 0f, 0f, 0f);
        tracks.observeEvent(1L, 0, 0, 0, 0);

        tracks.clear();

        assertEquals(0, tracks.trackCount());
        assertTrue(tracks.recentEvents().isEmpty());
    }
}
