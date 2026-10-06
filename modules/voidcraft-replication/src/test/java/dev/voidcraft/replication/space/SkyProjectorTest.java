package dev.voidcraft.replication.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.domain.space.SectorActivity;
import dev.voidcraft.domain.space.SectorPolicy;
import dev.voidcraft.domain.space.SpaceInterestManager;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.celestial.OrbitElements;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Bounded, coalesced, omission-by-default sky replication.
 *
 * <p>The two properties worth proving are that an observer the server has not placed gets nothing
 * — a client cannot bootstrap a sky by claiming a position — and that a settled observer stops
 * costing bandwidth without ever going permanently stale.
 */
class SkyProjectorTest {

    private static final SectorLayout LAYOUT = SectorLayout.standard();
    private static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");
    private static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");
    private static final ActorKey WATCHER = new ActorKey(1);
    private static final ActorKey SECOND = new ActorKey(2);
    private static final WorldPoint STANDPOINT = new WorldPoint(200_000, 0, 0);

    private CelestialRegistry registry;
    private SectorActivity activity;
    private SkyProjector projector;

    @BeforeEach
    void setUp() {
        registry = new CelestialRegistry(RegistryLimits.standard());
        registry.defineSystem(
                new SystemDescriptor(SOL, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 100_000L));
        registry.addBody(CelestialBody.anchored(
                SOL, CelestialKind.STAR, SOL, CelestialPoint.ORIGIN, 696_000_000L));
        registry.addBody(CelestialBody.orbiting(EARTH, CelestialKind.PLANET, SOL,
                OrbitElements.flat(SOL, 149_597_870_700L, 24_000L, 0L), 6_371_000L));
        activity = new SectorActivity(LAYOUT, SectorPolicy.standard());
        projector = new SkyProjector(
                registry, activity,
                new SpaceInterestManager(registry, LAYOUT, LodPolicy.standard()),
                20L);
    }

    @Test
    @DisplayName("an observer the server has not placed receives an omitted projection")
    void unplacedObserverIsOmitted() {
        SkyProjection projection =
                projector.project(WATCHER, STANDPOINT, 1, 0L).orElseThrow();
        assertFalse(projection.available());
        assertEquals(List.of(), projection.bodies());
        assertEquals(0L, projection.revision());
        assertEquals(0, projector.trackedObservers());
    }

    @Test
    @DisplayName("a placed observer receives the sky once, then nothing until the bucket turns")
    void coalescing() {
        // Each observer's bucket is offset by its own phase, so the first turn after tick 0 comes
        // at (interval - phase), and every interval after that.
        long turn = 20L - SkyProjector.phaseOf(WATCHER, 20L);
        activity.placeObserver(WATCHER, STANDPOINT, new TickStamp(0));
        assertTrue(projector.project(WATCHER, STANDPOINT, 1, 0L).orElseThrow().available());
        if (turn > 1) {
            assertEquals(Optional.empty(), projector.project(WATCHER, STANDPOINT, 1, turn - 1));
        }
        assertTrue(projector.project(WATCHER, STANDPOINT, 1, turn).isPresent(),
                "a moving sky must refresh when the interval elapses");
        assertEquals(Optional.empty(), projector.project(WATCHER, STANDPOINT, 1, turn + 19));
        assertTrue(projector.project(WATCHER, STANDPOINT, 1, turn + 20).isPresent());
    }

    @Test
    @DisplayName("refreshes are staggered: a crowd is not all re-sent on the same tick")
    void refreshesAreStaggered() {
        // A review found the bucket was global — floorDiv(tick, interval) — so every observer on
        // the server refreshed on the same tick, a burst ADR-0003 D5's burst factor exists to bound.
        List<ActorKey> crowd = new java.util.ArrayList<>();
        for (int i = 0; i < 200; i++) {
            ActorKey observer = new ActorKey(1_000 + i);
            crowd.add(observer);
            activity.placeObserver(observer, STANDPOINT, new TickStamp(0));
            projector.project(observer, STANDPOINT, 1, 0L);
        }
        java.util.Map<ActorKey, Integer> refreshes = new java.util.HashMap<>();
        int busiestTick = 0;
        for (long tick = 1; tick <= 20; tick++) {
            int sent = 0;
            for (ActorKey observer : crowd) {
                if (projector.project(observer, STANDPOINT, 1, tick).isPresent()) {
                    sent++;
                    refreshes.merge(observer, 1, Integer::sum);
                }
            }
            busiestTick = Math.max(busiestTick, sent);
        }
        assertEquals(200, refreshes.size(), "every observer refreshes once per interval");
        assertTrue(refreshes.values().stream().allMatch(count -> count == 1));
        assertTrue(busiestTick <= 40, "busiest tick re-sent " + busiestTick + " of 200 skies");
    }

    @Test
    @DisplayName("an observer that changes sector is refreshed inside the same bucket")
    void movingObserverIsNotStale() {
        // A review found the earlier key: revision and bucket only, so a ship that crossed five
        // sectors mid-bucket kept the sky of where it had been for a whole refresh interval.
        activity.placeObserver(WATCHER, STANDPOINT, new TickStamp(0));
        assertTrue(projector.project(WATCHER, STANDPOINT, 1, 0L).isPresent());
        assertEquals(Optional.empty(), projector.project(WATCHER, STANDPOINT, 1, 1L));

        WorldPoint elsewhere = new WorldPoint(5_200_000, 0, 0);
        activity.placeObserver(WATCHER, elsewhere, new TickStamp(1));
        assertEquals(Optional.empty(), projector.project(WATCHER, elsewhere, 1, 1L),
                "a sector change inside the resend gap waits for it");
        assertTrue(projector.project(WATCHER, elsewhere, 1, SkyProjector.MIN_RESEND_GAP_TICKS).isPresent(),
                "a five-sector move is answered within the gap, not at the next refresh");
    }

    @Test
    @DisplayName("an observer jittering across a sector boundary is sent at most one sky per resend gap")
    void boundaryJitterIsBounded() {
        // A review found a player sitting on a 1,000 km boundary re-sent the whole sky every tick.
        WorldPoint west = new WorldPoint(499_999, 0, 0);
        WorldPoint east = new WorldPoint(500_001, 0, 0);
        int sent = 0;
        for (long tick = 0; tick < 200; tick++) {
            WorldPoint at = tick % 2 == 0 ? west : east;
            activity.placeObserver(WATCHER, at, new TickStamp(tick));
            if (projector.project(WATCHER, at, 1, tick).isPresent()) {
                sent++;
            }
        }
        assertTrue(sent <= 200 / SkyProjector.MIN_RESEND_GAP_TICKS + 1, sent + " skies in 200 ticks");
    }

    @Test
    @DisplayName("a narrowed interest radius is answered, not coalesced away")
    void radiusChangeIsNotStale() {
        activity.placeObserver(WATCHER, STANDPOINT, new TickStamp(0));
        assertTrue(projector.project(WATCHER, STANDPOINT, 2, 0L).isPresent());
        assertEquals(Optional.empty(), projector.project(WATCHER, STANDPOINT, 2, 1L));
        assertTrue(projector.project(WATCHER, STANDPOINT, 1, SkyProjector.MIN_RESEND_GAP_TICKS).isPresent(),
                "a narrowed radius is answered within the resend gap");
    }

    @Test
    @DisplayName("a registry change forces a projection inside the same bucket")
    void revisionForcesRefresh() {
        activity.placeObserver(WATCHER, STANDPOINT, new TickStamp(0));
        projector.project(WATCHER, STANDPOINT, 1, 0L);
        assertEquals(Optional.empty(), projector.project(WATCHER, STANDPOINT, 1, 1L));
        registry.addBody(CelestialBody.anchored(
                new CelestialKey("voidcraft", "sol/beacon"), CelestialKind.WAYPOINT, SOL,
                new CelestialPoint(1_000_000_000L, 0, 0), 100_000_000L));
        SkyProjection refreshed =
                projector.project(WATCHER, STANDPOINT, 1, 2L).orElseThrow();
        assertEquals(registry.revision(), refreshed.revision());
    }

    @Test
    @DisplayName("coalescing is per observer, so a second client is not starved by the first")
    void perObserver() {
        activity.placeObserver(WATCHER, STANDPOINT, new TickStamp(0));
        activity.placeObserver(SECOND, STANDPOINT, new TickStamp(0));
        assertTrue(projector.project(WATCHER, STANDPOINT, 1, 0L).isPresent());
        assertTrue(projector.project(SECOND, STANDPOINT, 1, 0L).isPresent());
        assertEquals(2, projector.trackedObservers());
    }

    @Test
    @DisplayName("a disconnect drops the coalescing state so a reconnect gets a full sky")
    void reconnect() {
        activity.placeObserver(WATCHER, STANDPOINT, new TickStamp(0));
        projector.project(WATCHER, STANDPOINT, 1, 0L);
        projector.forget(WATCHER);
        assertEquals(0, projector.trackedObservers());
        assertTrue(projector.project(WATCHER, STANDPOINT, 1, 1L).orElseThrow().available());
    }

    @Test
    @DisplayName("an observer removed from the record stops receiving a sky at all")
    void removedObserver() {
        activity.placeObserver(WATCHER, STANDPOINT, new TickStamp(0));
        projector.project(WATCHER, STANDPOINT, 1, 0L);
        activity.removeObserver(WATCHER, new TickStamp(1));
        assertFalse(projector.project(WATCHER, STANDPOINT, 1, 1L).orElseThrow().available());
    }

    @Test
    @DisplayName("a position outside the envelope yields an omission, not a partial sky")
    void outsideEnvelope() {
        activity.placeObserver(WATCHER, STANDPOINT, new TickStamp(0));
        assertFalse(projector
                .project(WATCHER, new WorldPoint(20_000_000, 0, 0), 1, 0L)
                .orElseThrow().available());
    }

    @Test
    @DisplayName("the truncation count reaches the client, so a bounded list is not read as whole")
    void truncationIsDisclosed() {
        for (int index = 0; index < 12; index++) {
            registry.addBody(CelestialBody.anchored(
                    new CelestialKey("voidcraft", "sol/rock" + index), CelestialKind.FIELD, SOL,
                    new CelestialPoint(1_000_000_000L + index * 1_000_000L, 0, 0),
                    50_000_000L));
        }
        SkyProjector capped = new SkyProjector(
                registry, activity,
                new SpaceInterestManager(
                        registry, LAYOUT, new LodPolicy(2.0e-5, 1.0e-3, 2.0e-2, 3)),
                20L);
        activity.placeObserver(WATCHER, STANDPOINT, new TickStamp(0));
        SkyProjection projection =
                capped.project(WATCHER, STANDPOINT, 1, 0L).orElseThrow();
        assertEquals(3, projection.bodies().size());
        assertTrue(projection.truncated() > 0);
    }

    @Test
    @DisplayName("an omitted projection cannot be built carrying data")
    void omissionCarriesNothing() {
        assertThrows(IllegalArgumentException.class,
                () -> new SkyProjection(false, 7L, List.of(), 0));
        assertThrows(IllegalArgumentException.class,
                () -> new SkyProjection(false, 0L, List.of(), 3));
    }

    @Test
    @DisplayName("a non-positive refresh interval is refused where the projector is built")
    void refreshIntervalRange() {
        assertThrows(IllegalArgumentException.class, () -> new SkyProjector(
                registry, activity,
                new SpaceInterestManager(registry, LAYOUT, LodPolicy.standard()), 0L));
    }

    @Nested
    @DisplayName("movement and content revision (ADR-0109 D5, provisional values)")
    class MovementAndContent {

        private static final long LONG_INTERVAL = 1_000L;
        private final AtomicLong contentRevision = new AtomicLong();
        private ActorKey observer;
        private SkyProjector slow;

        @BeforeEach
        void place() {
            // A long refresh interval keeps the bucket from turning, so only movement, the minimum
            // gap and the content revision can cause a resend; and an observer whose phase leaves
            // at least 500 ticks in its bucket, so the ticks below are all in one bucket.
            long key = 1;
            while (SkyProjector.phaseOf(new ActorKey(key), LONG_INTERVAL) > LONG_INTERVAL - 500) {
                key++;
            }
            observer = new ActorKey(key);
            slow = new SkyProjector(registry, activity,
                    new SpaceInterestManager(registry, LAYOUT, LodPolicy.standard()), LONG_INTERVAL,
                    contentRevision::get);
            activity.placeObserver(observer, STANDPOINT, new TickStamp(0));
            assertTrue(slow.project(observer, STANDPOINT, 1, 0L).orElseThrow().available());
        }

        private WorldPoint east(double metres) {
            return new WorldPoint(STANDPOINT.x() + metres, STANDPOINT.y(), STANDPOINT.z());
        }

        @Test
        @DisplayName("the move threshold is 32 metres")
        void thresholdValue() {
            assertEquals(32.0, SkyProjector.MOVE_RESEND_METRES);
        }

        @Test
        @DisplayName("31 m is not enough to resend and 33 m is, once the minimum gap has passed")
        void thirtyOneVersusThirtyThree() {
            assertEquals(Optional.empty(), slow.project(observer, east(31), 1, 20L));
            assertTrue(slow.project(observer, east(33), 1, 21L).isPresent());
        }

        @Test
        @DisplayName("the minimum gap still holds against movement: a 100 m jump at tick 5 waits until tick 10")
        void gapStillHolds() {
            assertEquals(Optional.empty(), slow.project(observer, east(100), 1, 5L));
            assertEquals(Optional.empty(), slow.project(observer, east(100), 1, 9L));
            assertTrue(slow.project(observer, east(100), 1, 10L).isPresent());
        }

        @Test
        @DisplayName("movement is measured from the last send, so a slow drift is still caught")
        void measuredFromTheLastSend() {
            assertEquals(Optional.empty(), slow.project(observer, east(20), 1, 20L));
            assertTrue(slow.project(observer, east(40), 1, 40L).isPresent(),
                    "40 m from the last send must resend even though no single step was 32 m");
            assertEquals(Optional.empty(), slow.project(observer, east(60), 1, 60L),
                    "20 m from the new last send is not enough");
        }

        @Test
        @DisplayName("a changed content revision forces a resend at once")
        void contentRevisionResends() {
            assertEquals(Optional.empty(), slow.project(observer, STANDPOINT, 1, 20L));
            contentRevision.incrementAndGet();
            assertTrue(slow.project(observer, STANDPOINT, 1, 21L).isPresent());
            assertEquals(Optional.empty(), slow.project(observer, STANDPOINT, 1, 42L));
        }

        @Test
        @DisplayName("a content revision change inside the minimum gap is still not suppressed")
        void contentRevisionBeatsTheGap() {
            contentRevision.incrementAndGet();
            assertTrue(slow.project(observer, STANDPOINT, 1, 2L).isPresent());
        }
    }
}
