package dev.voidcraft.domain.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import java.util.Locale;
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
            assertEquals(List.of("key", "kind", "direction", "angularRadiusRadians", "lod", "appearance"),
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
}
