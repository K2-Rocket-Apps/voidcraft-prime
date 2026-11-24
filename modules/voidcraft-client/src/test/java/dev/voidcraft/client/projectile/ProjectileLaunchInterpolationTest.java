package dev.voidcraft.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectileMotionMath;
import dev.voidcraft.model.projectile.ProjectilePhase;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Real production flight tuning and acceleration, for every phase of the first periodic snapshot. */
class ProjectileLaunchInterpolationTest {

    private static final long CLOCK = 1_000_000L;
    private static final int LAUNCH = 0;
    private static final int FAMILY = 3;
    private static final WorldPoint MUZZLE = new WorldPoint(10, 630.5, -30);

    @ParameterizedTest(name = "{0}, first snapshot at step {2}")
    @MethodSource("flights")
    void firstSnapshotNeverInventsTravelBehindTheKnownLaunch(
            String name, ProjectileTuning tuning, int firstStep) {
        long key = 1000 + Math.floorMod(-CLOCK - firstStep, ProjectileTracks.EXPECTED_CADENCE_TICKS);
        assertEquals(0L, Math.floorMod(CLOCK + firstStep + key, ProjectileTracks.EXPECTED_CADENCE_TICKS));
        ProjectileTracks tracks = launched(key, MUZZLE, CLOCK);
        double initialSpeed = tuning.propulsion().maxSpeedMetresPerTick()
                / (ProjectileTuning.flakGrade(tuning).isPresent() ? 1.0 : 4.0);
        ProjectileState round = new ProjectileState(new ProjectileKey(key), new ShipKey(1), new ComponentKey(1),
                tuning, Optional.empty(), MUZZLE, new WorldVector(0, initialSpeed, 0), 0,
                LockQuality.NONE, ProjectilePhase.IN_FLIGHT, new TickStamp(CLOCK), 1L);
        for (int step = 1; step <= firstStep; step++) {
            round = ProjectileMotionMath.integrate(round, Optional.empty(), 1);
        }
        assertTrue(tracks.observeSnapshot(key, round.position().x(), round.position().y(), round.position().z(),
                (float) round.velocity().x(), (float) round.velocity().y(), (float) round.velocity().z(),
                CLOCK + firstStep));
        ProjectilePose pose = new ProjectilePose();
        for (int quarter = 0; quarter <= 16; quarter++) {
            assertTrue(tracks.sample(key, CLOCK + firstStep + quarter / 4, (quarter % 4) / 4.0, pose));
            assertTrue(pose.worldY() >= MUZZLE.y(), name + " drew behind its birth position");
            assertTrue(pose.worldY() <= round.position().y() + 1e-9, name + " left the known first segment");
        }
        assertEquals(round.position().y(), pose.worldY(), 1e-9);
    }

    private static Stream<Arguments> flights() {
        List<Arguments> cases = new ArrayList<>();
        for (int step = 1; step <= 4; step++) {
            for (ComponentGrade grade : ComponentGrade.values()) {
                cases.add(Arguments.of("Nullstar " + grade, ProjectileTuning.nullstarUnguided(grade), step));
                cases.add(Arguments.of("Flak " + grade, ProjectileTuning.flak(grade, 100), step));
            }
            cases.add(Arguments.of("Torpedo", ProjectileTuning.torpedoDefaults(), step));
            cases.add(Arguments.of("Heavy torpedo", ProjectileTuning.heavyTorpedoDefaults(), step));
            cases.add(Arguments.of("Missile", ProjectileTuning.missileDefaults(), step));
        }
        return cases.stream();
    }

    @Test
    void sameTickLaunchAndSnapshotStartsAtTheAuthoritativeMuzzle() {
        ProjectileTracks tracks = launched(1, MUZZLE, CLOCK);
        tracks.observeSnapshot(1, 10, 632, -30, 0, 1.5f, 0, CLOCK);
        ProjectilePose pose = new ProjectilePose();
        assertTrue(tracks.sample(1, CLOCK, 0, pose));
        assertEquals(MUZZLE.y(), pose.worldY());
    }

    @Test
    void lateLaunchLearnsFamilyWithoutRewindingAnExistingFlight() {
        ProjectileTracks tracks = new ProjectileTracks();
        tracks.observeSnapshot(1, 100, 0, 0, 2, 0, 0, CLOCK);
        ProjectilePose before = new ProjectilePose();
        tracks.sample(1, CLOCK, 0, before);
        assertTrue(tracks.observeLaunch(1, LAUNCH, FAMILY, 0, 0, 0, CLOCK));
        ProjectilePose after = new ProjectilePose();
        tracks.sample(1, CLOCK, 0, after);
        assertEquals(before.worldX(), after.worldX());
        assertFalse(tracks.track(1).orElseThrow().pinned());
        assertEquals(FAMILY, tracks.track(1).orElseThrow().munitionKindOrdinal());
    }

    @Test
    void aLaterGuidanceTurnCanCrossTheBirthPosition() {
        ProjectileTracks tracks = launched(1, WorldPoint.ORIGIN, CLOCK);
        tracks.observeSnapshot(1, 2, 0, 0, 1, 0, 0, CLOCK + 1);
        tracks.observeSnapshot(1, -2, 0, 0, -1, 0, 0, CLOCK + 5);
        ProjectilePose pose = new ProjectilePose();
        assertTrue(tracks.sample(1, CLOCK + 9, 0, pose));
        assertEquals(-2, pose.worldX(), 1e-9, "the birth anchor is not a lifetime spatial clamp");
        assertFalse(tracks.observeSnapshot(1, 99, 0, 0, 1, 0, 0, CLOCK + 2));
    }

    @Test
    void staleBirthAnchorExpiresButKnownFamilySurvivesMidFlightReentry() {
        for (boolean runExpiry : new boolean[] {false, true}) {
            ProjectileTracks tracks = launched(1, WorldPoint.ORIGIN, CLOCK);
            long later = CLOCK + ProjectileTracks.STALE_AFTER_TICKS;
            if (runExpiry) {
                tracks.expire(later);
            }
            tracks.observeSnapshot(1, 100, 0, 0, 2, 0, 0, later);
            ProjectilePose pose = new ProjectilePose();
            assertTrue(tracks.sample(1, later, 0, pose));
            assertEquals(92, pose.worldX(), "mid-flight entry uses the bounded velocity fallback");
            assertEquals(FAMILY, tracks.track(1).orElseThrow().munitionKindOrdinal());
        }
    }

    @Test
    void pendingBirthAnchorsAreBoundedAndClearWithTheirLifecycle() {
        ProjectileTracks tracks = new ProjectileTracks();
        for (long key = 1; key <= ProjectileTracks.MAX_TRACKS + 1; key++) {
            tracks.observeLaunch(key, LAUNCH, FAMILY, 0, 0, 0, CLOCK);
        }
        tracks.observeSnapshot(1, 1, 0, 0, 1, 0, 0, CLOCK + 1);
        ProjectilePose pose = new ProjectilePose();
        tracks.sample(1, CLOCK + 1, 0, pose);
        assertEquals(-3, pose.worldX(), "oldest birth anchor was evicted");
        long retained = ProjectileTracks.MAX_TRACKS + 1;
        tracks.observeSnapshot(retained, 1, 0, 0, 1, 0, 0, CLOCK + 1);
        tracks.sample(retained, CLOCK + 1, 0, pose);
        assertEquals(0, pose.worldX());

        for (boolean clear : new boolean[] {false, true}) {
            ProjectileTracks fresh = launched(1, WorldPoint.ORIGIN, CLOCK);
            if (clear) {
                fresh.clear();
            } else {
                fresh.forget(1);
            }
            fresh.observeSnapshot(1, 1, 0, 0, 1, 0, 0, CLOCK + 1);
            fresh.sample(1, CLOCK + 1, 0, pose);
            assertEquals(-3, pose.worldX());
            assertEquals(ProjectileTracks.UNKNOWN_MUNITION_KIND, fresh.track(1).orElseThrow().munitionKindOrdinal());
        }
    }

    @Test
    void terminalBeforeSnapshotHasNoBodyAndTerminalAfterSnapshotRemovesTheActualBody() {
        ProjectileTracks tracks = launched(1, MUZZLE, CLOCK);
        tracks.forget(1);
        assertFalse(tracks.sample(1, CLOCK, 0, new ProjectilePose()));

        tracks = launched(2, MUZZLE, CLOCK);
        tracks.observeSnapshot(2, 10, 638, -30, 0, 2, 0, CLOCK + 4);
        ProjectilePose pose = new ProjectilePose();
        assertTrue(tracks.sample(2, CLOCK + 5, 0, pose));
        assertTrue(pose.worldY() > MUZZLE.y(), "an actual body has emerged before the terminal event");
        tracks.observeEvent(2, 2, 10, 640, -30);
        tracks.forget(2);
        assertFalse(tracks.sample(2, CLOCK + 5, 0, pose));
    }

    @Test
    void repeatedLaunchDoesNotReplaceBirthAndNonfiniteLaunchIsRejected() {
        ProjectileTracks tracks = launched(1, WorldPoint.ORIGIN, CLOCK);
        assertTrue(tracks.observeLaunch(1, LAUNCH, FAMILY, -100, 0, 0, CLOCK + 1));
        assertFalse(tracks.observeLaunch(2, LAUNCH, FAMILY, Double.NaN, 0, 0, CLOCK));
        tracks.observeSnapshot(1, 1, 0, 0, 1, 0, 0, CLOCK + 2);
        ProjectilePose pose = new ProjectilePose();
        assertTrue(tracks.sample(1, CLOCK + 2, 0, pose));
        assertEquals(0, pose.worldX());
    }

    @Test
    void duplicateLaunchCannotRenewAnExpiredOrConsumedBirthAnchor() {
        for (boolean hadTrack : new boolean[] {false, true}) {
            ProjectileTracks tracks = launched(1, WorldPoint.ORIGIN, 100);
            if (hadTrack) {
                tracks.observeSnapshot(1, 1, 0, 0, 2, 0, 0, 101);
            }
            tracks.expire(133);
            tracks.observeLaunch(1, LAUNCH, FAMILY, 0, 0, 0, 140);
            tracks.observeSnapshot(1, 100, 0, 0, 2, 0, 0, 141);
            ProjectilePose pose = new ProjectilePose();
            assertTrue(tracks.sample(1, 141, 0, pose));
            assertEquals(92, pose.worldX(), "the duplicate does not make an old birth point fresh again");
        }
    }

    @Test
    void lateLaunchRefreshesTheExistingCausalEventEvictionOrder() {
        ProjectileTracks tracks = new ProjectileTracks();
        for (long key = 1; key <= ProjectileTracks.MAX_TRACKS; key++) {
            tracks.observeSnapshot(key, 10, 0, 0, 1, 0, 0, CLOCK);
        }
        tracks.observeLaunch(1, LAUNCH, FAMILY, 0, 0, 0, CLOCK);
        tracks.observeSnapshot(ProjectileTracks.MAX_TRACKS + 1, 10, 0, 0, 1, 0, 0, CLOCK);
        assertTrue(tracks.track(1).isPresent());
        assertTrue(tracks.track(2).isEmpty());
    }

    private static ProjectileTracks launched(long key, WorldPoint point, long tick) {
        ProjectileTracks tracks = new ProjectileTracks();
        assertTrue(tracks.observeLaunch(key, LAUNCH, FAMILY, point.x(), point.y(), point.z(), tick));
        assertEquals(0, tracks.trackCount(), "a launch flash does not create a body track");
        return tracks;
    }
}
