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
        registry.addBody(CelestialBody.orbiting(LUNA, CelestialKind.MOON, SOL,
                OrbitElements.flat(EARTH, 24_000_000_000L, 6_000L, 0L), 1_737_400L));
    }

    private static BodyLook sized(long visualRadiusMetres) {
        return new BodyLook(visualRadiusMetres, 0L, 0L, 0, SurfaceCategory.TERRAN, 0x6FB4FF, 700, 60, 0, 0, 0, 0);
    }

    private VisualClearance.Admission admit(Map<CelestialKey, BodyLook> looks, List<DiscRegion> regions,
            List<VisualClearance.KeepClear> extra) {
        return VisualClearance.admit(looks, registry, LAYOUT, regions, List.of(), extra);
    }

    @Test
    @DisplayName("the default pack's sizes are admitted: Earth 160 km, Venus 100 km, Luna 30 km 240 km out")
    void defaultSizesAreClear() {
        Map<CelestialKey, BodyLook> looks = new LinkedHashMap<>();
        looks.put(VENUS, sized(10_000_000_000L));
        looks.put(EARTH, sized(16_000_000_000L));
        looks.put(LUNA, sized(3_000_000_000L));
        VisualClearance.Admission admission = admit(looks, List.of(new DiscRegion(new CelestialKey("voidcraft",
                "cradle"), 150_000, 0, 3_000)), List.of(new VisualClearance.KeepClear("the match arena",
                new WorldPoint(40_000.5, 128, 40_000.5), 400)));
        assertEquals(3, admission.looks().size(), admission.refusals().toString());
        assertTrue(admission.refusals().isEmpty());
    }

    @Test
    @DisplayName("a moon too big for its orbit is refused naming its planet; a planet over its moon names the moon")
    void moonAndPlanet() {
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
        // Venus at 150 km stays clear of the Moon's sweep round the Sun; Earth at 250 km reaches into Venus's.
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
}
