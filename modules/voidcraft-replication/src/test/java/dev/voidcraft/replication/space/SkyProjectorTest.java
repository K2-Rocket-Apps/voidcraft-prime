package dev.voidcraft.replication.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.contract.space.SkyProjectionCodec;
import dev.voidcraft.domain.content.AppearanceTable;
import dev.voidcraft.domain.content.ContentCatalog;
import dev.voidcraft.domain.content.ContentInterest;
import dev.voidcraft.domain.content.Visibility;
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
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentTuning;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.CuratedObject;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.OptionalLong;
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
                projector.project(WATCHER, STANDPOINT, 1, 0L, Visibility.NONE).orElseThrow();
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
        assertTrue(projector.project(WATCHER, STANDPOINT, 1, 0L, Visibility.NONE).orElseThrow().available());
        if (turn > 1) {
            assertEquals(Optional.empty(), projector.project(WATCHER, STANDPOINT, 1, turn - 1, Visibility.NONE));
        }
        assertTrue(projector.project(WATCHER, STANDPOINT, 1, turn, Visibility.NONE).isPresent(),
                "a moving sky must refresh when the interval elapses");
        assertEquals(Optional.empty(), projector.project(WATCHER, STANDPOINT, 1, turn + 19, Visibility.NONE));
        assertTrue(projector.project(WATCHER, STANDPOINT, 1, turn + 20, Visibility.NONE).isPresent());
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
            projector.project(observer, STANDPOINT, 1, 0L, Visibility.NONE);
        }
        java.util.Map<ActorKey, Integer> refreshes = new java.util.HashMap<>();
        int busiestTick = 0;
        for (long tick = 1; tick <= 20; tick++) {
            int sent = 0;
            for (ActorKey observer : crowd) {
                if (projector.project(observer, STANDPOINT, 1, tick, Visibility.NONE).isPresent()) {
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
        assertTrue(projector.project(WATCHER, STANDPOINT, 1, 0L, Visibility.NONE).isPresent());
        assertEquals(Optional.empty(), projector.project(WATCHER, STANDPOINT, 1, 1L, Visibility.NONE));

        WorldPoint elsewhere = new WorldPoint(5_200_000, 0, 0);
        activity.placeObserver(WATCHER, elsewhere, new TickStamp(1));
        assertEquals(Optional.empty(), projector.project(WATCHER, elsewhere, 1, 1L, Visibility.NONE),
                "a sector change inside the resend gap waits for it");
        assertTrue(projector.project(WATCHER, elsewhere, 1, SkyProjector.MIN_RESEND_GAP_TICKS,
                Visibility.NONE).isPresent(),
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
            if (projector.project(WATCHER, at, 1, tick, Visibility.NONE).isPresent()) {
                sent++;
            }
        }
        assertTrue(sent <= 200 / SkyProjector.MIN_RESEND_GAP_TICKS + 1, sent + " skies in 200 ticks");
    }

    @Test
    @DisplayName("a narrowed interest radius is answered, not coalesced away")
    void radiusChangeIsNotStale() {
        activity.placeObserver(WATCHER, STANDPOINT, new TickStamp(0));
        assertTrue(projector.project(WATCHER, STANDPOINT, 2, 0L, Visibility.NONE).isPresent());
        assertEquals(Optional.empty(), projector.project(WATCHER, STANDPOINT, 2, 1L, Visibility.NONE));
        assertTrue(projector.project(WATCHER, STANDPOINT, 1, SkyProjector.MIN_RESEND_GAP_TICKS,
                Visibility.NONE).isPresent(),
                "a narrowed radius is answered within the resend gap");
    }

    @Test
    @DisplayName("a registry change forces a projection inside the same bucket")
    void revisionForcesRefresh() {
        activity.placeObserver(WATCHER, STANDPOINT, new TickStamp(0));
        projector.project(WATCHER, STANDPOINT, 1, 0L, Visibility.NONE);
        assertEquals(Optional.empty(), projector.project(WATCHER, STANDPOINT, 1, 1L, Visibility.NONE));
        registry.addBody(CelestialBody.anchored(
                new CelestialKey("voidcraft", "sol/beacon"), CelestialKind.WAYPOINT, SOL,
                new CelestialPoint(1_000_000_000L, 0, 0), 100_000_000L));
        SkyProjection refreshed =
                projector.project(WATCHER, STANDPOINT, 1, 2L, Visibility.NONE).orElseThrow();
        assertEquals(registry.revision(), refreshed.revision());
    }

    @Test
    @DisplayName("coalescing is per observer, so a second client is not starved by the first")
    void perObserver() {
        activity.placeObserver(WATCHER, STANDPOINT, new TickStamp(0));
        activity.placeObserver(SECOND, STANDPOINT, new TickStamp(0));
        assertTrue(projector.project(WATCHER, STANDPOINT, 1, 0L, Visibility.NONE).isPresent());
        assertTrue(projector.project(SECOND, STANDPOINT, 1, 0L, Visibility.NONE).isPresent());
        assertEquals(2, projector.trackedObservers());
    }

    @Test
    @DisplayName("a disconnect drops the coalescing state so a reconnect gets a full sky")
    void reconnect() {
        activity.placeObserver(WATCHER, STANDPOINT, new TickStamp(0));
        projector.project(WATCHER, STANDPOINT, 1, 0L, Visibility.NONE);
        projector.forget(WATCHER);
        assertEquals(0, projector.trackedObservers());
        assertTrue(projector.project(WATCHER, STANDPOINT, 1, 1L, Visibility.NONE).orElseThrow().available());
    }

    @Test
    @DisplayName("an observer removed from the record stops receiving a sky at all")
    void removedObserver() {
        activity.placeObserver(WATCHER, STANDPOINT, new TickStamp(0));
        projector.project(WATCHER, STANDPOINT, 1, 0L, Visibility.NONE);
        activity.removeObserver(WATCHER, new TickStamp(1));
        assertFalse(projector.project(WATCHER, STANDPOINT, 1, 1L, Visibility.NONE).orElseThrow().available());
    }

    @Test
    @DisplayName("a position outside the envelope yields an omission, not a partial sky")
    void outsideEnvelope() {
        activity.placeObserver(WATCHER, STANDPOINT, new TickStamp(0));
        assertFalse(projector
                .project(WATCHER, new WorldPoint(20_000_000, 0, 0), 1, 0L, Visibility.NONE)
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
                capped.project(WATCHER, STANDPOINT, 1, 0L, Visibility.NONE).orElseThrow();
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
            assertTrue(slow.project(observer, STANDPOINT, 1, 0L, Visibility.NONE).orElseThrow().available());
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
            assertEquals(Optional.empty(), slow.project(observer, east(31), 1, 20L, Visibility.NONE));
            assertTrue(slow.project(observer, east(33), 1, 21L, Visibility.NONE).isPresent());
        }

        @Test
        @DisplayName("the minimum gap still holds against movement: a 100 m jump at tick 5 waits until tick 10")
        void gapStillHolds() {
            assertEquals(Optional.empty(), slow.project(observer, east(100), 1, 5L, Visibility.NONE));
            assertEquals(Optional.empty(), slow.project(observer, east(100), 1, 9L, Visibility.NONE));
            assertTrue(slow.project(observer, east(100), 1, 10L, Visibility.NONE).isPresent());
        }

        @Test
        @DisplayName("movement is measured from the last send, so a slow drift is still caught")
        void measuredFromTheLastSend() {
            assertEquals(Optional.empty(), slow.project(observer, east(20), 1, 20L, Visibility.NONE));
            assertTrue(slow.project(observer, east(40), 1, 40L, Visibility.NONE).isPresent(),
                    "40 m from the last send must resend even though no single step was 32 m");
            assertEquals(Optional.empty(), slow.project(observer, east(60), 1, 60L, Visibility.NONE),
                    "20 m from the new last send is not enough");
        }

        @Test
        @DisplayName("a changed content revision forces a resend at once")
        void contentRevisionResends() {
            assertEquals(Optional.empty(), slow.project(observer, STANDPOINT, 1, 20L, Visibility.NONE));
            contentRevision.incrementAndGet();
            assertTrue(slow.project(observer, STANDPOINT, 1, 21L, Visibility.NONE).isPresent());
            assertEquals(Optional.empty(), slow.project(observer, STANDPOINT, 1, 42L, Visibility.NONE));
        }

        @Test
        @DisplayName("a content revision change inside the minimum gap is still not suppressed")
        void contentRevisionBeatsTheGap() {
            contentRevision.incrementAndGet();
            assertTrue(slow.project(observer, STANDPOINT, 1, 2L, Visibility.NONE).isPresent());
        }
    }

    @Nested
    @DisplayName("a discovery is urgent (ADR-0109 D9)")
    class Discovery {

        private static final long LONG_INTERVAL = 1_000L;

        /** A visibility the test moves by hand: a discovery is a bump of the version. */
        private final class Hand implements Visibility {

            long version;
            Optional<ShipKey> aboard = Optional.empty();

            @Override
            public boolean discovered(CelestialKey object) {
                return false;
            }

            @Override
            public Optional<ShipKey> aboard() {
                return aboard;
            }

            @Override
            public long version() {
                return version;
            }
        }

        private final Hand hand = new Hand();
        private final AtomicLong contentRevision = new AtomicLong();
        private ActorKey observer;
        private SkyProjector slow;
        private SkyProjector heavy;

        /** A projector over a sky of 64 rocks with the longest keys: one send drains the whole byte budget. */
        private SkyProjector heavyProjector() {
            List<CuratedObject> rocks = new java.util.ArrayList<>();
            CelestialKey type = new CelestialKey("voidcraft", "rock");
            for (int i = 0; i < 64; i++) {
                rocks.add(new CuratedObject(new CelestialKey("n".repeat(64), String.format("%064d", i)), type,
                        200_000 + 300 + i * 20, 128, 0, 10));
            }
            ContentContents contents = new ContentContents(List.of(), List.of(), java.util.Map.of(),
                    List.of(new ContentType(type, ContentClass.ASTEROID, 1, 40, SkyAppearance.ROCK_DARK, 4_000,
                            OptionalLong.empty())),
                    List.of(), List.of(), rocks, ContentTuning.none(), ContentLimits.standard());
            ContentCatalog catalog = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1).catalog();
            ContentInterest content = new ContentInterest(LAYOUT, LodPolicy.standard());
            content.install(catalog, Optional.empty());
            return new SkyProjector(registry, activity, new SpaceInterestManager(registry, LAYOUT,
                    LodPolicy.standard(), content, new AppearanceTable()), LONG_INTERVAL,
                    () -> contentRevision.get() + content.coalescingRevision());
        }

        @BeforeEach
        void place() {
            long key = 1;
            while (SkyProjector.phaseOf(new ActorKey(key), LONG_INTERVAL) > LONG_INTERVAL - 500) {
                key++;
            }
            observer = new ActorKey(key);
            slow = new SkyProjector(registry, activity,
                    new SpaceInterestManager(registry, LAYOUT, LodPolicy.standard()), LONG_INTERVAL);
            heavy = heavyProjector();
            activity.placeObserver(observer, STANDPOINT, new TickStamp(0));
        }

        private int bytes(Optional<SkyProjection> sky) {
            return SkyProjectionCodec.encodedBytes(sky.orElseThrow());
        }

        @Test
        @DisplayName("a visibility change two ticks after the last sky is sent at once, and an unchanged one is not")
        void insideTheGap() {
            assertTrue(slow.project(observer, STANDPOINT, 1, 0L, hand).isPresent());
            assertEquals(Optional.empty(), slow.project(observer, STANDPOINT, 1, 2L, hand));
            hand.version = 1;
            assertTrue(slow.project(observer, STANDPOINT, 1, 3L, hand).isPresent(),
                    "a discovery does not wait for the 10-tick gap");
            assertEquals(Optional.empty(), slow.project(observer, STANDPOINT, 1, 4L, hand), "and only once");
        }

        @Test
        @DisplayName("a visibility change in the middle of a refresh bucket is sent at once, not at the turn")
        void inTheMiddleOfABucket() {
            assertTrue(slow.project(observer, STANDPOINT, 1, 0L, hand).isPresent());
            assertEquals(Optional.empty(), slow.project(observer, STANDPOINT, 1, 300L, hand));
            hand.version = 1;
            assertTrue(slow.project(observer, STANDPOINT, 1, 301L, hand).isPresent());
        }

        @Test
        @DisplayName("a visibility change is sent while the byte budget is empty, where an ordinary change waits")
        void whileTheBudgetIsEmpty() {
            int first = bytes(heavy.project(observer, STANDPOINT, 1, 0L, hand));
            assertTrue(first > 9_000, "the sky should be nearly the worst case, was " + first);
            contentRevision.incrementAndGet();
            assertEquals(Optional.empty(), heavy.project(observer, STANDPOINT, 1, 12L, hand),
                    "an ordinary change is deferred: the bucket cannot pay for another sky like the last");
            hand.version = 1;
            assertTrue(heavy.project(observer, STANDPOINT, 1, 12L, hand).isPresent(),
                    "a discovery is not held back by the budget");
            contentRevision.incrementAndGet();
            assertEquals(Optional.empty(), heavy.project(observer, STANDPOINT, 1, 13L, hand),
                    "the discovery was charged, so the next ordinary sky waits for the bucket to refill");
            assertEquals(Optional.empty(), heavy.project(observer, STANDPOINT, 1, 50L, hand));
            long sent = -1;
            for (long tick = 51; tick <= 200 && sent < 0; tick++) {
                if (heavy.project(observer, STANDPOINT, 1, tick, hand).isPresent()) {
                    sent = tick;
                }
            }
            assertTrue(sent > 50 && sent <= 120, "the deferred sky is sent once the bucket has refilled: " + sent);
        }

        @Test
        @DisplayName("a discovery made in the first sky back from another dimension is sent at once too, while the "
                + "kept byte budget is empty, and is charged (review minor 4)")
        void firstSkyBackIsUrgent() {
            int first = bytes(heavy.project(observer, STANDPOINT, 1, 0L, hand));
            assertTrue(first > 9_000);
            heavy.forget(observer);
            contentRevision.incrementAndGet();
            assertEquals(Optional.empty(), heavy.project(observer, STANDPOINT, 1, 12L, hand),
                    "no discovery, so the first sky back waits for the budget it kept");
            hand.version = 1;
            assertTrue(heavy.project(observer, STANDPOINT, 1, 12L, hand).isPresent(),
                    "a discovery new to the observer does not");
            contentRevision.incrementAndGet();
            assertEquals(Optional.empty(), heavy.project(observer, STANDPOINT, 1, 13L, hand),
                    "and it was charged");
        }

        @Test
        @DisplayName("a discovery made before the observer's first sky ever, or already seen, is not urgent")
        void notUrgentWithoutNews() {
            hand.version = 3;
            assertTrue(heavy.project(observer, STANDPOINT, 1, 0L, hand).isPresent(), "the first sky is full anyway");
            heavy.forget(observer);
            contentRevision.incrementAndGet();
            assertEquals(Optional.empty(), heavy.project(observer, STANDPOINT, 1, 12L, hand),
                    "version 3 was already in the sky they were last sent");
        }

        @Test
        @DisplayName("a change of the ship an observer is aboard is an ordinary change: the gap holds")
        void aboardIsNotUrgent() {
            assertTrue(slow.project(observer, STANDPOINT, 1, 0L, hand).isPresent());
            hand.aboard = Optional.of(new ShipKey(7));
            assertEquals(Optional.empty(), slow.project(observer, STANDPOINT, 1, 2L, hand));
            assertEquals(Optional.empty(), slow.project(observer, STANDPOINT, 1, 9L, hand));
            assertTrue(slow.project(observer, STANDPOINT, 1, 10L, hand).isPresent());
            assertEquals(Optional.empty(), slow.project(observer, STANDPOINT, 1, 11L, hand));
            hand.aboard = Optional.empty();
            assertTrue(slow.project(observer, STANDPOINT, 1, 25L, hand).isPresent(), "and stepping off is one too");
        }

        @Test
        @DisplayName("another observer's discovery is not this observer's change")
        void perObserver() {
            ActorKey other = new ActorKey(observer.value() + 1);
            activity.placeObserver(other, STANDPOINT, new TickStamp(0));
            Hand otherHand = new Hand();
            assertTrue(slow.project(observer, STANDPOINT, 1, 0L, hand).isPresent());
            assertTrue(slow.project(other, STANDPOINT, 1, 0L, otherHand).isPresent());
            otherHand.version = 1;
            assertEquals(Optional.empty(), slow.project(observer, STANDPOINT, 1, 20L, hand));
            assertTrue(slow.project(other, STANDPOINT, 1, 20L, otherHand).isPresent());
        }

        @Test
        @DisplayName("an observer who moves through a worst-case sky for two minutes and makes three discoveries stays "
                + "within two bursts plus the rate plus one burst a discovery")
        void byteBoundWithDiscoveries() {
            long total = 0;
            int sent = 0;
            long ticks = 2_400;
            for (long tick = 0; tick <= ticks; tick++) {
                if (tick == 300 || tick == 900 || tick == 1_500) {
                    hand.version++;
                }
                WorldPoint at = new WorldPoint(STANDPOINT.x() + tick * 5.0, STANDPOINT.y(), STANDPOINT.z());
                Optional<SkyProjection> sky = heavy.project(observer, at, 1, tick, hand);
                if (sky.isPresent()) {
                    total += SkyProjectionCodec.encodedBytes(sky.get());
                    sent++;
                }
            }
            double bound = 2 * SkyProjector.BURST_BYTES + SkyProjector.SKY_BYTES_PER_TICK * ticks
                    + 3 * SkyProjector.BURST_BYTES;
            assertTrue(sent >= 4, "it did send, " + sent);
            assertTrue(total <= bound, total + " bytes against a bound of " + bound);
        }
    }
}
