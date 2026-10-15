package dev.voidcraft.domain.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.model.celestial.BodyLook;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.OrbitElements;
import dev.voidcraft.model.celestial.SurfaceCategory;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.content.DiscRegion;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.WorldPoint;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0126 D1: a drawn body never reaches another body, its moon, its parent, or a place content is built. */
class VisualClearanceTest {

    private static final SectorLayout LAYOUT = SectorLayout.standard();
    private static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");
    private static final CelestialKey VENUS = new CelestialKey("voidcraft", "sol/venus");
    private static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");
    private static final CelestialKey LUNA = new CelestialKey("voidcraft", "sol/luna");

    private CelestialRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new CelestialRegistry(RegistryLimits.standard());
        registry.defineSystem(new SystemDescriptor(SOL, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 100_000L));
        registry.addBody(CelestialBody.anchored(SOL, CelestialKind.STAR, SOL, CelestialPoint.ORIGIN, 696_000_000L));
        registry.addBody(CelestialBody.orbiting(VENUS, CelestialKind.PLANET, SOL,
                OrbitElements.flat(SOL, 108_208_000_000L, 14_756L, 0L), 6_051_800L));
        registry.addBody(CelestialBody.orbiting(EARTH, CelestialKind.PLANET, SOL,
                OrbitElements.flat(SOL, 149_597_870_700L, 24_000L, 0L), 6_371_000L));
    }

    /** A moon of Earth 400 km out, clear of Earth's own corners: only the test about moons has one. */
    private void withLuna() {
        registry.addBody(CelestialBody.orbiting(LUNA, CelestialKind.MOON, SOL,
                OrbitElements.flat(EARTH, 40_000_000_000L, 6_000L, 0L), 1_737_400L));
    }

    private static BodyLook sized(long visualRadiusMetres) {
        return sized(visualRadiusMetres, 60);
    }

    private static BodyLook sized(long visualRadiusMetres, int airPermille) {
        return new BodyLook(visualRadiusMetres, 0L, 0L, 0, SurfaceCategory.TERRAN, 0x6FB4FF, 700, airPermille, 0, 0, 0,
                0);
    }

    private VisualClearance.Admission admit(Map<CelestialKey, BodyLook> looks, List<DiscRegion> regions,
            List<VisualClearance.KeepClear> extra) {
        return VisualClearance.admit(looks, registry, LAYOUT, regions, List.of(), extra);
    }

    @Test
    @DisplayName("the default pack's sizes are admitted: Earth 145 km with 4% air, Venus 82 km with 3%")
    void defaultSizesAreClear() {
        Map<CelestialKey, BodyLook> looks = new LinkedHashMap<>();
        looks.put(VENUS, sized(8_200_000_000L, 30));
        looks.put(EARTH, sized(14_500_000_000L, 40));
        VisualClearance.Admission admission = admit(looks, List.of(new DiscRegion(new CelestialKey("voidcraft",
                "cradle"), 150_000, 0, 3_000)), List.of(new VisualClearance.KeepClear("the match arena",
                new WorldPoint(40_000.5, 128, 40_000.5), 400)));
        assertEquals(2, admission.looks().size(), admission.refusals().toString());
        assertTrue(admission.refusals().isEmpty());
    }

    @Test
    @DisplayName("a moon too big for its orbit is refused naming its planet; a planet over its moon names the moon")
    void moonAndPlanet() {
        // Only the Sun, Earth and the moon: a moon 400 km from Earth also sweeps across Venus's orbit, which is a
        // different refusal from the one this test is about.
        registry = new CelestialRegistry(RegistryLimits.standard());
        registry.defineSystem(new SystemDescriptor(SOL, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 100_000L));
        registry.addBody(CelestialBody.anchored(SOL, CelestialKind.STAR, SOL, CelestialPoint.ORIGIN, 696_000_000L));
        registry.addBody(CelestialBody.orbiting(EARTH, CelestialKind.PLANET, SOL,
                OrbitElements.flat(SOL, 149_597_870_700L, 24_000L, 0L), 6_371_000L));
        withLuna();
        Map<CelestialKey, BodyLook> looks = new LinkedHashMap<>();
        looks.put(EARTH, sized(16_000_000_000L));
        looks.put(LUNA, sized(9_000_000_000L));
        VisualClearance.Admission admission = admit(looks, List.of(), List.of());
        assertTrue(admission.looks().containsKey(EARTH));
        assertTrue(!admission.looks().containsKey(LUNA));
        assertEquals(SpaceFaultCode.VISUAL_OVERLAP, admission.refusals().get(0).code());
        assertTrue(admission.refusals().get(0).detail().contains("sol/earth"), admission.refusals().get(0).detail());

        VisualClearance.Admission swallowed = admit(Map.of(EARTH, sized(23_000_000_000L)), List.of(), List.of());
        assertTrue(swallowed.looks().isEmpty());
        assertTrue(swallowed.refusals().get(0).detail().contains("its moon voidcraft:sol/luna"),
                swallowed.refusals().get(0).detail());
    }

    @Test
    @DisplayName("two planets whose drawn orbits touch are refused: the later look is dropped, naming the first")
    void planetsWhoseOrbitsTouch() {
        Map<CelestialKey, BodyLook> looks = new LinkedHashMap<>();
        // Venus at 150 km reaches 275 km with its corners and air; Earth at 250 km reaches 459 km, and their orbits
        // are 414 km apart.
        looks.put(VENUS, sized(15_000_000_000L));
        looks.put(EARTH, sized(25_000_000_000L));
        VisualClearance.Admission admission = admit(looks, List.of(), List.of());
        assertTrue(admission.looks().containsKey(VENUS));
        assertTrue(!admission.looks().containsKey(EARTH));
        assertTrue(admission.refusals().get(0).detail().contains("sol/venus"), admission.refusals().get(0).detail());
    }

    @Test
    @DisplayName("a body whose drawn orbit crosses a content region, or the match arena, is refused")
    void contentAndArenaStayClear() {
        DiscRegion field = new DiscRegion(new CelestialKey("voidcraft", "field"), 1_400_000, 0, 50_000);
        VisualClearance.Admission admission = admit(Map.of(EARTH, sized(16_000_000_000L)), List.of(field), List.of());
        assertTrue(admission.looks().isEmpty());
        assertTrue(admission.refusals().get(0).detail().contains("region voidcraft:field"));
        VisualClearance.Admission arena = admit(Map.of(EARTH, sized(16_000_000_000L)), List.of(),
                List.of(new VisualClearance.KeepClear("the match arena", new WorldPoint(1_500_000, 0, 0), 400)));
        assertTrue(arena.refusals().get(0).detail().contains("the match arena"));
    }

    @Test
    @DisplayName("the judging order is the registry's, not the map's: one look is refused whatever order it came in")
    void deterministicOrder() {
        Map<CelestialKey, BodyLook> venusFirst = new LinkedHashMap<>();
        venusFirst.put(VENUS, sized(15_000_000_000L));
        venusFirst.put(EARTH, sized(25_000_000_000L));
        Map<CelestialKey, BodyLook> earthFirst = new LinkedHashMap<>();
        earthFirst.put(EARTH, sized(25_000_000_000L));
        earthFirst.put(VENUS, sized(15_000_000_000L));
        assertEquals(admit(venusFirst, List.of(), List.of()).looks().keySet(),
                admit(earthFirst, List.of(), List.of()).looks().keySet());
        assertEquals(admit(venusFirst, List.of(), List.of()).looks().keySet(),
                admit(Map.copyOf(earthFirst), List.of(), List.of()).looks().keySet());
    }

    @Test
    @DisplayName("a turning cube's corners count: two bodies clear by their inscribed radii can still be refused")
    void cornersCount() {
        // Venus 100 km and Earth 160 km, both with 6% air: 106 + 170 = 276 km by their inscribed radii, inside the
        // 414 km between their orbits; by their corners, 184 + 294 = 478 km, which is not.
        Map<CelestialKey, BodyLook> looks = new LinkedHashMap<>();
        looks.put(VENUS, sized(10_000_000_000L));
        looks.put(EARTH, sized(16_000_000_000L));
        VisualClearance.Admission admission = admit(looks, List.of(), List.of());
        assertTrue(admission.looks().containsKey(VENUS));
        assertTrue(!admission.looks().containsKey(EARTH), admission.toString());
    }

    @Test
    @DisplayName("a moon's moon, and two moons of one planet, are judged about the body they share, and admitted clear")
    void nestedAndSiblingMoons() {
        // Only the Sun and Earth: Earth's moons sweep far round the Sun and would cross Venus's orbit.
        registry = new CelestialRegistry(RegistryLimits.standard());
        registry.defineSystem(new SystemDescriptor(SOL, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 100_000L));
        registry.addBody(CelestialBody.anchored(SOL, CelestialKind.STAR, SOL, CelestialPoint.ORIGIN, 696_000_000L));
        registry.addBody(CelestialBody.orbiting(EARTH, CelestialKind.PLANET, SOL,
                OrbitElements.flat(SOL, 149_597_870_700L, 24_000L, 0L), 6_371_000L));
        withLuna();
        CelestialKey inner = new CelestialKey("voidcraft", "sol/inner");
        registry.addBody(CelestialBody.orbiting(inner, CelestialKind.MOON, SOL,
                OrbitElements.flat(EARTH, 10_000_000_000L, 2_000L, 0L), 100_000L));
        CelestialKey moonlet = new CelestialKey("voidcraft", "sol/luna/moonlet");
        registry.addBody(CelestialBody.orbiting(moonlet, CelestialKind.MOON, SOL,
                OrbitElements.flat(LUNA, 1_000_000_000L, 500L, 0L), 100_000L));
        Map<CelestialKey, BodyLook> looks = new LinkedHashMap<>();
        looks.put(EARTH, sized(1_000_000_000L));
        looks.put(LUNA, sized(200_000_000L));
        looks.put(inner, sized(200_000_000L));
        looks.put(moonlet, sized(100_000_000L));
        VisualClearance.Admission admission = admit(looks, List.of(), List.of());
        // Earth 10 km, its moons 100 km and 400 km out, Luna's moonlet 10 km from Luna: all clear of each other.
        assertEquals(4, admission.looks().size(), admission.refusals().toString());

        // The inner moon grown to 300 km sweeps into Luna's orbit about Earth: refused, naming Luna.
        looks.put(inner, sized(30_000_000_000L));
        VisualClearance.Admission crowded = admit(looks, List.of(), List.of());
        assertTrue(!crowded.looks().containsKey(inner), crowded.toString());
    }

    @Test
    @DisplayName("a moon whose sweep reaches its grandparent star is refused, naming the star")
    void grandparent() {
        registry.addBody(CelestialBody.orbiting(new CelestialKey("voidcraft", "sol/vulcan"), CelestialKind.PLANET, SOL,
                OrbitElements.flat(SOL, 3_000_000_000L, 4_000L, 0L), 1_000_000L));
        CelestialKey moonlet = new CelestialKey("voidcraft", "sol/vulcan/moonlet");
        registry.addBody(CelestialBody.orbiting(moonlet, CelestialKind.MOON, SOL,
                OrbitElements.flat(new CelestialKey("voidcraft", "sol/vulcan"), 2_000_000_000L, 1_000L, 0L), 100_000L));
        // The moonlet sweeps 10 to 50 km from the Sun; drawn 8 km across, it reaches the Sun's 7 km.
        VisualClearance.Admission admission = admit(Map.of(moonlet, sized(400_000_000L)), List.of(), List.of());
        assertTrue(admission.looks().isEmpty(), admission.toString());
        assertTrue(admission.refusals().get(0).detail().contains("ancestor voidcraft:sol"),
                admission.refusals().get(0).detail());
    }
}
