package dev.voidcraft.domain.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.environment.StellarCatalog;
import dev.voidcraft.model.environment.StellarExposure;
import dev.voidcraft.model.environment.StellarFlux;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StellarFieldTest {

    private static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");
    private static final SectorLayout LAYOUT = SectorLayout.standard();

    @Test
    @DisplayName("Earth's packed distance from Sol is one solar constant, and a planet adds nothing")
    void earthOrbit() {
        CelestialRegistry registry = new CelestialRegistry(RegistryLimits.standard());
        registry.defineSystem(new SystemDescriptor(SOL, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 100_000L));
        registry.addBody(CelestialBody.anchored(
                SOL, CelestialKind.STAR, SOL, CelestialPoint.ORIGIN, 696_000_000L));
        registry.addBody(CelestialBody.anchored(
                new CelestialKey("voidcraft", "sol/earth"),
                CelestialKind.PLANET,
                SOL,
                new CelestialPoint(149_597_870_700L, 0L, 0L),
                6_371_000L));
        WorldPoint star = registry.worldPositionOf(SOL, 0L, LAYOUT).orElseThrow();
        double orbit = StellarFlux.ASTRONOMICAL_UNIT_METRES / 100_000.0;
        StellarExposure earth = StellarField.exposure(
                star.x() + orbit, star.y(), star.z(), registry, 0L, LAYOUT, StellarCatalog.builtIn());
        assertEquals(1.0, earth.solarMultiples(), 1.0e-6);
        assertEquals(SOL, earth.nearest().orElseThrow());
        StellarExposure onStar = StellarField.exposure(
                star.x(), star.y(), star.z(), registry, 0L, LAYOUT, StellarCatalog.builtIn());
        assertTrue(onStar.solarMultiples() > 40_000.0);
    }
}
