package dev.voidcraft.domain.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.content.AppearanceTable;
import dev.voidcraft.domain.content.ContentInterest;
import dev.voidcraft.domain.content.LookTable;
import dev.voidcraft.model.celestial.BodyLook;
import dev.voidcraft.model.celestial.BodyPresentation;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.celestial.OrbitElements;
import dev.voidcraft.model.celestial.SpaceLod;
import dev.voidcraft.model.celestial.SurfaceCategory;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0126 D1 and D2 on the server: a visual radius sets the apparent size at every distance, a
 * presentation's turn comes from content and the tick alone, its sunward direction points at the
 * star, and depth ranks order the presented bodies far to near.
 */
class SpacePresentationTest {

    private static final SectorLayout LAYOUT = SectorLayout.standard();
    private static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");
    private static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");
    private static final CelestialKey LUNA = new CelestialKey("voidcraft", "sol/luna");

    private CelestialRegistry registry;
    private LookTable looks;
    private SpaceInterestManager interest;

    @BeforeEach
    void setUp() {
        registry = new CelestialRegistry(RegistryLimits.standard());
        looks = new LookTable();
        LodPolicy lod = LodPolicy.standard();
        interest = new SpaceInterestManager(registry, LAYOUT, lod, new ContentInterest(LAYOUT, lod),
                new AppearanceTable(), looks);
        registry.defineSystem(new SystemDescriptor(SOL, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 100_000L));
        registry.addBody(CelestialBody.anchored(SOL, CelestialKind.STAR, SOL, CelestialPoint.ORIGIN, 696_000_000L));
        // Earth on the +X axis at tick 0, 1,496 km out in world metres.
        registry.addBody(CelestialBody.orbiting(EARTH, CelestialKind.PLANET, SOL,
                OrbitElements.flat(SOL, 149_597_870_700L, 24_000L, 0L), 6_371_000L));
        registry.addBody(CelestialBody.orbiting(LUNA, CelestialKind.MOON, SOL,
                OrbitElements.flat(EARTH, 24_000_000_000L, 6_000L, 0L), 1_737_400L));
    }

    private static BodyLook earthLook() {
        return new BodyLook(16_000_000_000L, 2_400L, 0L, 409, SurfaceCategory.TERRAN, 0x6FB4FF, 700, 60, 450, 0, 0, 0);
    }

    private CelestialProjection find(List<CelestialProjection> sky, CelestialKey key) {
        return sky.stream().filter(projection -> projection.key().equals(key)).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("without a look Earth is its true size: a sub-pixel impostor from the Cradle")
    void trueRadiusWithoutALook() {
        CelestialProjection earth = find(interest.project(new WorldPoint(150_000, 0, 0), 1, 0L).orElseThrow()
                .bodies(), EARTH);
        assertEquals(Math.atan2(63.71, 1_495_978.707 - 150_000), earth.angularRadiusRadians(), 1.0e-9);
        assertEquals(SpaceLod.IMPOSTOR, earth.lod());
    }

    @Test
    @DisplayName("a visual radius sets the apparent size by perspective alone, at every distance")
    void visualRadiusAtEveryDistance() {
        looks.replace(Map.of(EARTH, earthLook()));
        double earthX = 1_495_978.707;
        for (double distance : new double[] {1_345_978.707, 640_000, 320_000, 208_000}) {
            CelestialProjection earth = find(interest.project(new WorldPoint(earthX - distance, 0, 0), 1, 0L)
                    .orElseThrow().bodies(), EARTH);
            assertEquals(Math.atan2(160_000.0, distance), earth.angularRadiusRadians(), 1.0e-9,
                    "at " + distance + " m");
        }
        CelestialProjection fromCradle = find(interest.project(new WorldPoint(150_000, 0, 0), 1, 0L).orElseThrow()
                .bodies(), EARTH);
        assertEquals(SpaceLod.NEAR_FIELD, fromCradle.lod());
        assertTrue(Math.toDegrees(2.0 * fromCradle.angularRadiusRadians()) > 10.0, "Earth is massive from the Cradle");
    }

    @Test
    @DisplayName("stars, planets and moons carry a presentation; its turn is a phase at game tick zero and a rate")
    void presentationAndSpin() {
        looks.replace(Map.of(EARTH, earthLook()));
        BodyPresentation at0 = find(interest.project(new WorldPoint(150_000, 0, 0), 1, 0L).orElseThrow().bodies(),
                EARTH).presentation().orElseThrow();
        BodyPresentation at600 = find(interest.project(new WorldPoint(150_000, 0, 0), 1, 600L).orElseThrow()
                .bodies(), EARTH).presentation().orElseThrow();
        assertEquals(SurfaceCategory.TERRAN, at0.category());
        assertEquals(0.0, at0.spinAngleRadians(), 1.0e-12);
        assertEquals(at0.spinAngleRadians(), at600.spinAngleRadians(), 1.0e-12,
                "the same phase in every sky: the client turns the body by its own game time");
        looks.replace(Map.of(EARTH, new BodyLook(16_000_000_000L, 2_400L, 600L, 409, SurfaceCategory.TERRAN, 0x6FB4FF,
                700, 60, 450, 0, 0, 0)));
        BodyPresentation phased = find(interest.project(new WorldPoint(150_000, 0, 0), 1, 0L).orElseThrow().bodies(),
                EARTH).presentation().orElseThrow();
        assertEquals(Math.PI / 2.0, phased.spinAngleRadians(), 1.0e-9, "a phase of 600 in 2,400 ticks: a quarter turn");
        looks.replace(Map.of(EARTH, earthLook()));
        assertEquals(2.0 * Math.PI / 2_400.0, at0.spinRadiansPerTick(), 1.0e-12);
        assertEquals(Math.cos(0.409), at0.spinAxis().y(), 1.0e-9);
        assertEquals(1.0, at0.spinAxis().length(), 1.0e-9);
        assertEquals(179, at0.atmosphereDensity());
        assertTrue(find(interest.project(new WorldPoint(150_000, 0, 0), 1, 0L).orElseThrow().bodies(), SOL)
                .presentation().orElseThrow().sunward().isEmpty(), "a star has no star to face");
    }

    @Test
    @DisplayName("sunward points from the body to its star, whatever the observer's position")
    void sunwardPointsAtTheStar() {
        looks.replace(Map.of(EARTH, earthLook()));
        for (WorldPoint observer : List.of(new WorldPoint(150_000, 0, 0), new WorldPoint(1_200_000, 0, 300_000))) {
            BodyPresentation earth = find(interest.project(observer, 1, 0L).orElseThrow().bodies(), EARTH)
                    .presentation().orElseThrow();
            assertEquals(-1.0, earth.sunward().orElseThrow().x(), 1.0e-9);
            assertEquals(0.0, earth.sunward().orElseThrow().z(), 1.0e-9);
        }
    }

    @Test
    @DisplayName("depth ranks run from the farthest presented body (0) to the nearest")
    void depthRanks() {
        looks.replace(Map.of(EARTH, earthLook()));
        // Just off Earth toward the Sun: the Moon (on the far side) is beyond Earth, and the Sun is farthest.
        List<CelestialProjection> sky = interest.project(new WorldPoint(1_495_978.707 - 400_000, 0, 0), 1, 0L)
                .orElseThrow().bodies();
        int sun = find(sky, SOL).presentation().orElseThrow().depthRank();
        int earth = find(sky, EARTH).presentation().orElseThrow().depthRank();
        int luna = find(sky, LUNA).presentation().orElseThrow().depthRank();
        assertEquals(0, sun);
        assertTrue(luna < earth, "the moon behind Earth is drawn before it");
    }

    @Test
    @DisplayName("a ring whose edges are closer than the wire's step still projects, outer edge beyond the inner")
    void closeRingEdges() {
        looks.replace(Map.of(EARTH, new BodyLook(16_000_000_000L, 0L, 0L, 0, SurfaceCategory.GAS_GIANT, 0, 0, 0, 0,
                1_300, 1_310, 0xC8B08A)));
        BodyPresentation earth = find(interest.project(new WorldPoint(150_000, 0, 0), 1, 0L).orElseThrow().bodies(),
                EARTH).presentation().orElseThrow();
        assertTrue(earth.ringOuter() > earth.ringInner());
    }

    @Test
    @DisplayName("more presented bodies than the cap: the star keeps its presentation, the smallest lose theirs")
    void presentationCapKeepsTheStar() {
        for (int i = 0; i < 9; i++) {
            registry.addBody(CelestialBody.orbiting(new CelestialKey("voidcraft", "sol/p" + i), CelestialKind.PLANET,
                    SOL, OrbitElements.flat(SOL, 30_000_000_000L + i * 1_000_000_000L, 24_000L, 0L),
                    2_000_000_000L));
        }
        List<CelestialProjection> sky = interest.project(new WorldPoint(150_000, 0, 0), 1, 0L).orElseThrow()
                .bodies();
        assertEquals(BodyPresentation.MAX_PER_SKY,
                sky.stream().filter(projection -> projection.presentation().isPresent()).count());
        assertTrue(find(sky, SOL).presentation().isPresent(), "the star always keeps its presentation");
    }
}
