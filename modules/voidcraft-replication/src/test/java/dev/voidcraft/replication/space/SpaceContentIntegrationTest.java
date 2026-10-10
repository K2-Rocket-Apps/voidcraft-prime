package dev.voidcraft.replication.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.domain.space.SectorPolicy;
import dev.voidcraft.domain.space.ShipRelocationPort;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentTuning;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.CuratedObject;
import dev.voidcraft.model.content.DiscRegion;
import dev.voidcraft.model.content.Distribution;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Issue #38 acceptance, in process: a moving observer, two observers, a restart, a reconnect and a
 * region change, all against the real service, and none of them ever told about an object twice or
 * given a different answer for the same place.
 */
class SpaceContentIntegrationTest {

    private static final CelestialKey ROCK = new CelestialKey("voidcraft", "rock");
    private static final CelestialKey CRADLE = new CelestialKey("voidcraft", "cradle");
    private static final CelestialKey BELT = new CelestialKey("voidcraft", "belt");
    private static final SpaceSkyService.ObjectsPin PIN =
            new SpaceSkyService.ObjectsPin(42L, ObjectGeneration.G1, true);
    private static final ActorKey PILOT = new ActorKey(11);
    private static final ActorKey WATCHER = new ActorKey(12);

    private static TickStamp at(long tick) {
        return new TickStamp(tick);
    }

    private static ContentContents pack(int plannedCellCache) {
        ContentType rock = new ContentType(ROCK, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000,
                OptionalLong.empty());
        ContentLimits limits = TestLimits.of(256, 1_024, 2_048, 4_096, 100_000L, 64, plannedCellCache, 4_096);
        return new ContentContents(List.of(SolSeed.SYSTEM), List.of(SolSeed.SUN, SolSeed.EARTH),
                Map.of(SolSeed.EARTH.key(), SkyAppearance.OCEAN_BLUE), List.of(rock),
                List.of(new DiscRegion(CRADLE, 150_000, 0, 3_000), new DiscRegion(BELT, 3_600_000, 0, 25_000)),
                List.of(new Distribution(new CelestialKey("voidcraft", "cradle_rocks"), CRADLE, ROCK, 500, 2, 11L),
                        new Distribution(new CelestialKey("voidcraft", "belt_rocks"), BELT, ROCK, 350, 4, 21L)),
                List.of(new CuratedObject(new CelestialKey("voidcraft", "first_rock"), ROCK, 150_300, 128, -200, 24)),
                ContentTuning.none(), limits);
    }

    private static SpaceSkyService started(SpaceContents saved, int plannedCellCache) {
        SpaceSkyService service = new SpaceSkyService(SectorLayout.standard(), SectorPolicy.standard(),
                LodPolicy.standard(), RegistryLimits.standard(), SpaceSkyService.REFRESH_INTERVAL_TICKS,
                SpaceSkyService.INTEREST_RADIUS_SECTORS, ShipRelocationPort.unsupported());
        service.boot(Optional.ofNullable(saved), at(0));
        service.applyContent(pack(plannedCellCache), PIN, List.of(), List.of(), List.of(), at(0));
        return service;
    }

    private static SpaceSkyService started() {
        return started(null, 8_192);
    }

    private static Set<CelestialKey> keysOf(SkyProjection sky, CelestialKind kind) {
        return sky.bodies().stream().filter(body -> body.kind() == kind).map(CelestialProjection::key)
                .collect(Collectors.toSet());
    }

    private static void assertSound(SkyProjection sky) {
        Set<CelestialKey> seen = new HashSet<>();
        for (CelestialProjection body : sky.bodies()) {
            assertTrue(seen.add(body.key()), "an object was told about twice: " + body.key());
            assertEquals(1.0, body.direction().length(), CelestialProjection.UNIT_TOLERANCE);
            assertTrue(body.angularRadiusRadians() > 0 && Double.isFinite(body.angularRadiusRadians()));
        }
        assertTrue(sky.bodies().size() <= 64, "over the per-observer cap");
    }

    @Nested
    @DisplayName("a moving observer")
    class Moving {

        @Test
        @DisplayName("flying through a region never repeats an object, and hands aggregate over to individuals")
        void flightThroughTheCradle() {
            SpaceSkyService service = started();
            int sends = 0;
            boolean sawAggregate = false;
            boolean sawIndividuals = false;
            long tick = 1;
            for (double x = 140_000; x <= 160_000; x += 40) {
                Optional<SkyProjection> sky = service.observe(PILOT, new WorldPoint(x, 128.5, 0.5), at(tick),
                        Optional.empty());
                tick += 10;
                if (sky.isEmpty()) {
                    continue;
                }
                sends++;
                assertSound(sky.get());
                sawAggregate |= sky.get().bodies().stream().anyMatch(
                        body -> body.kind() == CelestialKind.FIELD && body.key().equals(CRADLE));
                sawIndividuals |= !keysOf(sky.get(), CelestialKind.ASTEROID).isEmpty();
            }
            assertTrue(sends > 400, "a 40 m step must resend each time, but only " + sends + " were sent");
            assertTrue(sawAggregate, "the region was never seen from outside");
            assertTrue(sawIndividuals, "no rock was ever told about");
        }

        @Test
        @DisplayName("crossing a sector boundary changes the observer's sector and answers without incident")
        void crossingASectorBoundary() {
            SpaceSkyService service = started();
            service.observe(PILOT, new WorldPoint(499_000, 128.5, 0.5), at(1), Optional.empty());
            var before = service.sectorOfObserver(PILOT);
            long tick = 11;
            for (double x = 499_000; x <= 501_000; x += 100) {
                service.observe(PILOT, new WorldPoint(x, 128.5, 0.5), at(tick), Optional.empty()).ifPresent(
                        SpaceContentIntegrationTest::assertSound);
                tick += 10;
            }
            assertNotEquals(before, service.sectorOfObserver(PILOT));
        }

        @Test
        @DisplayName("rocks that stay in range keep their keys as the observer moves 40 m, past the resend threshold")
        void identityIsStableUnderSmallMoves() {
            SpaceSkyService service = started();
            Set<CelestialKey> here = keysOf(
                    service.observe(PILOT, new WorldPoint(150_000, 128.5, 0.5), at(1), Optional.empty()).orElseThrow(),
                    CelestialKind.ASTEROID);
            Set<CelestialKey> moved = keysOf(
                    service.observe(PILOT, new WorldPoint(150_040, 128.5, 0.5), at(11), Optional.empty()).orElseThrow(),
                    CelestialKind.ASTEROID);
            Set<CelestialKey> shared = new HashSet<>(here);
            shared.retainAll(moved);
            assertTrue(here.size() > 10);
            assertTrue(shared.size() >= here.size() * 0.9, shared.size() + " of " + here.size() + " kept their keys");
        }
    }

    @Nested
    @DisplayName("identity across lifecycle")
    class Lifecycle {

        @Test
        @DisplayName("a restarted server, from its own saved contents and the same pin, tells the same sky")
        void restart() {
            SpaceSkyService first = started();
            SkyProjection before = first.observe(PILOT, new WorldPoint(150_000, 128.5, 0.5), at(5),
                    Optional.empty()).orElseThrow();
            SpaceSkyService second = started(first.contents(), 8_192);
            SkyProjection after = second.observe(PILOT, new WorldPoint(150_000, 128.5, 0.5), at(5),
                    Optional.empty()).orElseThrow();
            assertEquals(before.bodies(), after.bodies());
            assertTrue(keysOf(after, CelestialKind.ASTEROID).size() > 10);
        }

        @Test
        @DisplayName("a reconnect is sent the same sky in full")
        void reconnect() {
            SpaceSkyService service = started();
            WorldPoint at = new WorldPoint(150_000, 128.5, 0.5);
            SkyProjection before = service.observe(PILOT, at, at(5), Optional.empty()).orElseThrow();
            assertEquals(Optional.empty(), service.observe(PILOT, at, at(6), Optional.empty()));
            service.leave(PILOT, at(7));
            SkyProjection after = service.observe(PILOT, at, at(5), Optional.empty()).orElseThrow();
            assertEquals(before.bodies(), after.bodies());
        }

        @Test
        @DisplayName("moving from outside a region to inside it swaps the aggregate for individuals")
        void regionHandOff() {
            SpaceSkyService service = started();
            SkyProjection outside = service.observe(PILOT, new WorldPoint(140_000, 128.5, 0.5), at(1),
                    Optional.empty()).orElseThrow();
            assertTrue(outside.bodies().stream().anyMatch(
                    body -> body.kind() == CelestialKind.FIELD && body.key().equals(CRADLE)));
            assertEquals(Set.of(), keysOf(outside, CelestialKind.ASTEROID)
                    .stream().filter(key -> key.path().startsWith("cradle_rocks")).collect(Collectors.toSet()));
            SkyProjection inside = service.observe(PILOT, new WorldPoint(150_000, 128.5, 0.5), at(30),
                    Optional.empty()).orElseThrow();
            assertFalse(inside.bodies().stream().anyMatch(
                    body -> body.kind() == CelestialKind.FIELD && body.key().equals(CRADLE)));
            assertFalse(keysOf(inside, CelestialKind.ASTEROID).isEmpty());
        }
    }

    @Nested
    @DisplayName("two observers")
    class TwoObservers {

        @Test
        @DisplayName("a far observer is told about the region as dust but about none of its rocks")
        void farObserver() {
            SpaceSkyService service = started();
            SkyProjection near = service.observe(PILOT, new WorldPoint(150_000, 128.5, 0.5), at(1),
                    Optional.empty()).orElseThrow();
            SkyProjection far = service.observe(WATCHER, new WorldPoint(-300_000, 128.5, 0.5), at(1),
                    Optional.empty()).orElseThrow();
            assertFalse(keysOf(near, CelestialKind.ASTEROID).isEmpty());
            assertEquals(Set.of(), keysOf(far, CelestialKind.ASTEROID));
            assertTrue(far.bodies().stream().anyMatch(
                    body -> body.kind() == CelestialKind.FIELD && body.key().equals(CRADLE)));
        }

        @Test
        @DisplayName("one observer's sky is the same whether or not another is present")
        void independent() {
            SpaceSkyService alone = started();
            SpaceSkyService together = started();
            together.observe(WATCHER, new WorldPoint(3_500_000, 128.5, 0.5), at(1), Optional.empty());
            WorldPoint at = new WorldPoint(150_000, 128.5, 0.5);
            assertEquals(alone.observe(PILOT, at, at(2), Optional.empty()).orElseThrow().bodies(),
                    together.observe(PILOT, at, at(2), Optional.empty()).orElseThrow().bodies());
        }
    }

    @Nested
    @DisplayName("the planned-cell cache")
    class Cache {

        @Test
        @DisplayName("a 64-cell cache stays within 64 cells over a 1,000-step flight and answers as a roomy one does")
        void evictionIsInvisible() {
            SpaceSkyService tiny = started(null, 64);
            SpaceSkyService roomy = started(null, 8_192);
            long tick = 1;
            for (int step = 0; step < 1_000; step++) {
                WorldPoint at = new WorldPoint(147_000 + step * 6.0, 128.5, 50.0 * Math.sin(step / 40.0));
                Optional<SkyProjection> small = tiny.observe(PILOT, at, at(tick), Optional.empty());
                Optional<SkyProjection> large = roomy.observe(PILOT, at, at(tick), Optional.empty());
                tick += 10;
                assertEquals(large.map(SkyProjection::bodies), small.map(SkyProjection::bodies),
                        "eviction changed an answer at step " + step);
                assertTrue(tiny.contentStats().orElseThrow().cachedCells() <= 64);
            }
            SpaceSkyService.ContentStats stats = tiny.contentStats().orElseThrow();
            assertTrue(stats.cacheMisses() > 64, "the flight never evicted anything, so the test proved nothing");
            assertEquals(64, stats.cacheCapacity());
        }
    }
}
