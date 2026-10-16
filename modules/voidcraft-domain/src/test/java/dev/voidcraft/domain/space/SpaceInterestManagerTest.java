package dev.voidcraft.domain.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.content.AppearanceTable;
import dev.voidcraft.domain.content.ContentCatalog;
import dev.voidcraft.domain.content.ContentInterest;
import dev.voidcraft.domain.content.ObjectPlanner;
import dev.voidcraft.domain.content.PlannedCells;
import dev.voidcraft.domain.content.TestLimits;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentTuning;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.DiscRegion;
import dev.voidcraft.model.content.Distribution;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.celestial.OrbitElements;
import dev.voidcraft.model.celestial.SpaceLod;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.WorldPoint;
import java.lang.reflect.RecordComponent;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Locale;
import java.util.OptionalLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Per-observer interest: bounded, ordered, direction-only, and blind to systems outside the
 * observer's sector neighbourhood.
 *
 * <p>The last of those is what makes the whole architecture affordable. A registry with hundreds
 * of systems in it costs an observer nothing for the ones anchored elsewhere, and the
 * {@code issue-37-interest} line this class prints is the measurement the verification record
 * quotes.
 */
class SpaceInterestManagerTest {

    private static final SectorLayout LAYOUT = SectorLayout.standard();
    private static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");
    private static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");
    private static final CelestialKey FAR = new CelestialKey("voidcraft", "far");

    private CelestialRegistry registry;
    private SpaceInterestManager interest;

    @BeforeEach
    void setUp() {
        registry = new CelestialRegistry(RegistryLimits.standard());
        interest = new SpaceInterestManager(registry, LAYOUT, LodPolicy.standard());
        registry.defineSystem(
                new SystemDescriptor(SOL, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 100_000L));
        registry.addBody(CelestialBody.anchored(
                SOL, CelestialKind.STAR, SOL, CelestialPoint.ORIGIN, 696_000_000L));
        registry.addBody(CelestialBody.orbiting(EARTH, CelestialKind.PLANET, SOL,
                OrbitElements.flat(SOL, 149_597_870_700L, 24_000L, 0L), 6_371_000L));
    }

    @Nested
    @DisplayName("projection")
    class Projection {

        @Test
        @DisplayName("an observer near the star sees it as near-field geometry")
        void nearFieldStar() {
            List<CelestialProjection> sky = interest
                    .project(new WorldPoint(100_000, 0, 0), 1, 0L).orElseThrow().bodies();
            CelestialProjection star = sky.stream()
                    .filter(projection -> projection.key().equals(SOL))
                    .findFirst().orElseThrow();
            assertEquals(SpaceLod.NEAR_FIELD, star.lod());
            assertEquals(CelestialKind.STAR, star.kind());
            assertEquals(0.0695, star.angularRadiusRadians(), 1.0e-4);
            assertEquals(-1.0, star.direction().x(), 1.0e-12);
            assertEquals(0.0, star.direction().y(), 1.0e-12);
            assertEquals(0.0, star.direction().z(), 1.0e-12);
        }

        @Test
        @DisplayName("a planet an au away is an impostor, and the ladder is size-driven")
        void impostorPlanet() {
            CelestialProjection earth = interest
                    .project(new WorldPoint(0, 0, 0), 1, 0L).orElseThrow().bodies().stream()
                    .filter(projection -> projection.key().equals(EARTH))
                    .findFirst().orElseThrow();
            assertEquals(SpaceLod.IMPOSTOR, earth.lod());
            assertEquals(4.26e-5, earth.angularRadiusRadians(), 1.0e-6);
        }

        @Test
        @DisplayName("a projection carries neither a registry coordinate nor a distance")
        void noRegistryCoordinates() {
            // A review pointed out that a direction plus a distance is a position in polar form,
            // because the client knows where it is. Both are pinned here: no CelestialPoint, and
            // no double field that could hold a range.
            List<String> components =
                    java.util.Arrays.stream(CelestialProjection.class.getRecordComponents())
                            .map(RecordComponent::getName)
                            .toList();
            // Issue #38 added `appearance`, an enum naming a look. It is not a position or a range,
            // so the rule this pins still holds; the list is edited to name it, never loosened.
            // ADR-0126 added `presentation`: a look and a turn, with no position or range in it
            // (SkyProjectionCodecTest.presentationIsNotPositional pins that record's own components).
            assertEquals(List.of("key", "kind", "direction", "angularRadiusRadians", "lod", "appearance",
                    "presentation"),
                    components);
            for (RecordComponent component : CelestialProjection.class.getRecordComponents()) {
                assertFalse(CelestialPoint.class.isAssignableFrom(component.getType()),
                        "a client must never receive a registry position: " + component.getName());
                assertFalse(component.getType() == double.class && !component.getName().equals("angularRadiusRadians"),
                        "no double other than the angular radius: " + component.getName());
            }
        }

        @Test
        @DisplayName("every direction is a unit vector pointing from the observer at the body")
        void directionsAreUnit() {
            WorldPoint observer = new WorldPoint(50_000, 7_000, -3_000);
            for (CelestialProjection projection
                    : interest.project(observer, 1, 250L).orElseThrow().bodies()) {
                assertEquals(1.0, projection.direction().length(), 1.0e-12);
            }
        }

        @Test
        @DisplayName("the order is largest first and stable, so truncation keeps what matters")
        void ordering() {
            List<CelestialProjection> sky = interest
                    .project(new WorldPoint(100_000, 0, 0), 1, 0L).orElseThrow().bodies();
            for (int index = 1; index < sky.size(); index++) {
                assertTrue(sky.get(index - 1).angularRadiusRadians()
                                >= sky.get(index).angularRadiusRadians(),
                        "not sorted by apparent size");
            }
            assertEquals(sky, interest.project(new WorldPoint(100_000, 0, 0), 1, 0L)
                    .orElseThrow().bodies());
        }

        @Test
        @DisplayName("a body too small to see is omitted rather than sent at zero size")
        void belowTheVisibilityFloor() {
            registry.addBody(CelestialBody.anchored(
                    new CelestialKey("voidcraft", "sol/pebble"), CelestialKind.WAYPOINT, SOL,
                    new CelestialPoint(50_000_000_000L, 0, 0), 1_000L));
            assertTrue(interest.project(WorldPoint.ORIGIN, 1, 0L).orElseThrow().bodies().stream()
                    .noneMatch(projection -> projection.key().path().endsWith("pebble")));
        }
    }

    @Nested
    @DisplayName("bounds")
    class Bounds {

        @Test
        @DisplayName("a system anchored outside the neighbourhood costs the observer nothing")
        void neighbourhoodExcludesDistantSystems() {
            registry.defineSystem(new SystemDescriptor(
                    FAR, new CelestialPoint(2_000_000_000_000_000L, 0, 0),
                    new SectorIndex(5, 0, 0), 100_000L));
            registry.addBody(CelestialBody.anchored(FAR, CelestialKind.STAR, FAR,
                    new CelestialPoint(2_000_000_000_000_000L, 0, 0), 696_000_000L));
            List<CelestialProjection> sky =
                    interest.project(WorldPoint.ORIGIN, 2, 0L).orElseThrow().bodies();
            assertTrue(sky.stream().noneMatch(projection -> projection.key().equals(FAR)),
                    "sector (5,0,0) is four sectors away and radius two does not reach it");
        }

        @Test
        @DisplayName("the projection is truncated to the policy cap, keeping the largest")
        void capped() {
            LodPolicy small = new LodPolicy(2.0e-5, 1.0e-3, 2.0e-2, 4);
            SpaceInterestManager capped = new SpaceInterestManager(registry, LAYOUT, small);
            for (int index = 0; index < 40; index++) {
                registry.addBody(CelestialBody.anchored(
                        new CelestialKey("voidcraft", "sol/rock" + index),
                        CelestialKind.FIELD, SOL,
                        new CelestialPoint(1_000_000_000L + index * 1_000_000L, 0, 0),
                        50_000_000L));
            }
            InterestSet sky = capped.project(WorldPoint.ORIGIN, 1, 0L).orElseThrow();
            assertEquals(4, sky.size());
            List<CelestialProjection> uncapped =
                    interest.project(WorldPoint.ORIGIN, 1, 0L).orElseThrow().bodies();
            assertTrue(uncapped.size() > 4);
            assertEquals(uncapped.subList(0, 4), sky.bodies(),
                    "the cap must keep the largest four, not the first four found");
            assertEquals(uncapped.size() - 4, sky.truncated(),
                    "the observer is told how many were dropped");
        }

        @Test
        @DisplayName("an observer outside the envelope has no sky")
        void observerOutsideEnvelope() {
            assertEquals(SpaceFaultCode.OUTSIDE_ENVELOPE,
                    interest.project(new WorldPoint(20_000_000, 0, 0), 1, 0L)
                            .fault().orElseThrow().code());
        }

        @Test
        @DisplayName("a radius past the layout's cap is refused rather than expanded")
        void radiusRefused() {
            assertEquals(SpaceFaultCode.RADIUS_TOO_LARGE,
                    interest.project(WorldPoint.ORIGIN, 3, 0L).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("interest cost is measured and published for the record")
        void measuredInterestCost() {
            // Spread across many far sectors rather than piling into one, so what the index
            // removes is a realistic scan rather than 200 misses on a single key.
            for (int index = 0; index < 200; index++) {
                registry.defineSystem(new SystemDescriptor(
                        new CelestialKey("voidcraft", "bulk" + index),
                        new CelestialPoint(1_000_000_000_000L * (index + 1), 0, 0),
                        new SectorIndex(4 + index % 3, -6 + index % 13, -6 + (index / 3) % 13),
                        100_000L));
                registry.addBody(CelestialBody.anchored(
                        new CelestialKey("voidcraft", "bulk" + index), CelestialKind.STAR,
                        new CelestialKey("voidcraft", "bulk" + index),
                        new CelestialPoint(1_000_000_000_000L * (index + 1), 0, 0),
                        696_000_000L));
            }
            WorldPoint observer = new WorldPoint(100_000, 0, 0);
            int visible = interest.project(observer, 2, 0L).orElseThrow().size();

            // Warm up, then take percentiles over individual calls rather than one mean. A review
            // ran the earlier single-mean version four times and got 89-210 us, which is why there
            // is no timing assertion here and why the record quotes a distribution: this container
            // is not reference hardware, and ADR-0003's absolute gates are blocked on there being
            // some.
            for (int index = 0; index < 500; index++) {
                interest.project(observer, 2, index);
            }
            int iterations = 2_000;
            long[] samples = new long[iterations];
            for (int index = 0; index < iterations; index++) {
                long start = System.nanoTime();
                interest.project(observer, 2, index);
                samples[index] = System.nanoTime() - start;
            }
            java.util.Arrays.sort(samples);
            System.out.printf(Locale.ROOT,
                    "issue-37-interest registryBodies=%d registrySystems=%d radius=2 "
                            + "projected=%d minUs=%d p50Us=%d p95Us=%d maxUs=%d%n",
                    registry.bodyCount(), registry.systemCount(), visible,
                    samples[0] / 1_000L, samples[iterations / 2] / 1_000L,
                    samples[(int) (iterations * 0.95)] / 1_000L,
                    samples[iterations - 1] / 1_000L);
            assertEquals(2, visible,
                    "200 systems anchored elsewhere must add nothing to the interest set");
        }
    }

    @Nested
    @DisplayName("with content")
    class WithContent {

        private final CelestialKey rockType = new CelestialKey("voidcraft", "rock");
        private final CelestialKey cradle = new CelestialKey("voidcraft", "cradle");

        private SpaceInterestManager managerWith(int densityMilli, int slots, ContentLimits limits) {
            ContentType type = new ContentType(rockType, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000,
                    OptionalLong.empty());
            ContentContents contents = new ContentContents(List.of(), List.of(), Map.of(), List.of(type),
                    List.of(new DiscRegion(cradle, 150_000, 0, 3_000)),
                    List.of(new Distribution(new CelestialKey("voidcraft", "cradle_rocks"), cradle, rockType,
                            densityMilli, slots, 11L)),
                    List.of(), ContentTuning.none(), limits);
            ContentCatalog catalog = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1).catalog();
            ContentInterest content = new ContentInterest(LAYOUT, LodPolicy.standard());
            content.install(catalog, Optional.of(new PlannedCells(
                    ObjectPlanner.create(42L, ObjectGeneration.G1, catalog).orElseThrow(), 4_096)));
            AppearanceTable table = new AppearanceTable();
            table.replace(Map.of(EARTH, SkyAppearance.OCEAN_BLUE));
            return new SpaceInterestManager(registry, LAYOUT, LodPolicy.standard(), content, table);
        }

        @Test
        @DisplayName("celestial and content entries are merged and sorted by apparent size, then key")
        void mergedAndSorted() {
            SpaceInterestManager manager = managerWith(50, 1, ContentLimits.standard());
            InterestSet set = manager.project(new WorldPoint(150_000, 128, 0), 2, 0L).orElseThrow();
            List<CelestialProjection> bodies = set.bodies();
            assertTrue(bodies.stream().anyMatch(body -> body.kind() == CelestialKind.ASTEROID));
            assertEquals(SOL, bodies.get(0).key(), "the Sun is by far the largest thing in this sky");
            for (int i = 1; i < bodies.size(); i++) {
                CelestialProjection previous = bodies.get(i - 1);
                CelestialProjection current = bodies.get(i);
                assertTrue(previous.angularRadiusRadians() >= current.angularRadiusRadians());
                if (previous.angularRadiusRadians() == current.angularRadiusRadians()) {
                    assertTrue(previous.key().toString().compareTo(current.key().toString()) < 0);
                }
            }
            CelestialProjection earth = bodies.stream().filter(body -> body.key().equals(EARTH)).findFirst()
                    .orElseThrow();
            assertEquals(SkyAppearance.OCEAN_BLUE, earth.appearance());
            assertEquals(SkyAppearance.STAR_YELLOW, bodies.get(0).appearance());
            assertEquals(0, set.truncated());
        }

        @Test
        @DisplayName("the catalog's projectedPerObserver caps the list and the rest is counted as truncated")
        void truncatedAtTheCatalogLimit() {
            ContentLimits five = TestLimits.of(256, 1_024, 2_048, 4_096, 100_000L, 5, 8_192, 4_096);
            InterestSet capped = managerWith(2_000, 2, five)
                    .project(new WorldPoint(150_000, 128, 0), 2, 0L).orElseThrow();
            InterestSet roomy = managerWith(2_000, 2, ContentLimits.standard())
                    .project(new WorldPoint(150_000, 128, 0), 2, 0L).orElseThrow();
            assertEquals(5, capped.bodies().size());
            assertEquals(roomy.bodies().subList(0, 5), capped.bodies());
            assertEquals(roomy.bodies().size() + roomy.truncated() - 5, capped.truncated());
            assertTrue(capped.truncated() > 0);
        }

        @Test
        @DisplayName("a policy cap below the catalog's limit still caps the list: the lower of the two wins")
        void policyCapStillApplies() {
            // The catalog's projectedPerObserver can no longer exceed the standard policy's 64 (a review
            // found a larger setting did nothing), so the lower-policy direction is the one to prove.
            LodPolicy tight = new LodPolicy(2.0e-5, 1.0e-3, 2.0e-2, 10);
            ContentType type = new ContentType(rockType, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000,
                    OptionalLong.empty());
            ContentContents contents = new ContentContents(List.of(), List.of(), Map.of(), List.of(type),
                    List.of(new DiscRegion(cradle, 150_000, 0, 3_000)),
                    List.of(new Distribution(new CelestialKey("voidcraft", "cradle_rocks"), cradle, rockType,
                            2_000, 2, 11L)),
                    List.of(), ContentTuning.none(), ContentLimits.standard());
            ContentCatalog catalog = ContentCatalog.admit(contents, LAYOUT, SlabBand.G1).catalog();
            ContentInterest content = new ContentInterest(LAYOUT, tight);
            content.install(catalog, Optional.of(new PlannedCells(
                    ObjectPlanner.create(42L, ObjectGeneration.G1, catalog).orElseThrow(), 4_096)));
            SpaceInterestManager manager = new SpaceInterestManager(registry, LAYOUT, tight, content,
                    new AppearanceTable());
            InterestSet set = manager.project(new WorldPoint(150_000, 128, 0), 2, 0L).orElseThrow();
            assertEquals(10, set.bodies().size());
            assertTrue(set.truncated() > 0);
        }

        @Test
        @DisplayName("with no content installed the sky is the celestial sky, with each body's default look")
        void noContentIsUnchanged() {
            InterestSet set = interest.project(new WorldPoint(100_000, 0, 0), 1, 0L).orElseThrow();
            assertEquals(List.of(SOL, EARTH), set.bodies().stream().map(CelestialProjection::key).toList());
            assertEquals(SkyAppearance.STAR_YELLOW, set.bodies().get(0).appearance());
            assertEquals(SkyAppearance.ROCKY_GREY, set.bodies().get(1).appearance());
        }
    }
}
