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
import dev.voidcraft.model.environment.EnvironmentWorlds;
import dev.voidcraft.model.environment.FlareStatus;
import dev.voidcraft.model.environment.SolarFlare;
import dev.voidcraft.model.environment.StellarCatalog;
import dev.voidcraft.model.environment.StellarExposure;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ENV-F: flares, belts and shadows are part of the one sample, over the same starlight. */
class EnvironmentSourcesTest {

    static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");
    static final CelestialKey PLANET = new CelestialKey("voidcraft", "sol/test");
    static final SectorLayout LAYOUT = SectorLayout.standard();
    private static final double AU_WORLD = 1_495_978.707;

    @Test
    @DisplayName("a flare brightens its star and multiplies its radiation, and is warned first")
    void flares() {
        EnvironmentWorlds worlds = worlds(Map.of(),
                Map.of(SOL, new SolarFlare(SOL, 10_000, 9_000, 400, 600, 1_500, 4_000)));
        StellarExposure quiet = sample(AU_WORLD, 0, 0, 100, worlds);
        StellarExposure warned = sample(AU_WORLD, 0, 0, 700, worlds);
        StellarExposure peak = sample(AU_WORLD, 0, 0, 1_300, worlds);
        assertEquals(1.0, quiet.solarMultiples(), 1.0e-6);
        assertEquals(Optional.empty(), quiet.context().flare());
        assertEquals(FlareStatus.Stage.WARNING, warned.context().flare().orElseThrow().stage());
        assertEquals(1.0, warned.solarMultiples(), 1.0e-6);
        assertEquals(1.5, peak.solarMultiples(), 1.0e-3);
        assertEquals(4_000, peak.radiationIndexPermille());
        assertEquals(-1.0, peak.context().towardX(), 1.0e-9);
    }

    static StellarExposure sample(double x, double y, double z, long tick, EnvironmentWorlds worlds) {
        return StellarField.exposure(x, y, z, registry(), tick, LAYOUT, StellarCatalog.builtIn(), worlds);
    }

    static EnvironmentWorlds worlds(Map<CelestialKey, EnvironmentWorlds.Planet> planets,
            Map<CelestialKey, SolarFlare> flares) {
        return new EnvironmentWorlds(planets, flares, EnvironmentWorlds.EMPTY.reentry(),
                EnvironmentWorlds.EMPTY.cooling());
    }

    /** Sol at the origin and a planet 1e10 m out along +x, fixed so the tests' geometry is exact. */
    static CelestialRegistry registry() {
        CelestialRegistry registry = new CelestialRegistry(RegistryLimits.standard());
        registry.defineSystem(new SystemDescriptor(SOL, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 100_000L));
        registry.addBody(CelestialBody.anchored(SOL, CelestialKind.STAR, SOL, CelestialPoint.ORIGIN, 696_000_000L));
        registry.addBody(CelestialBody.anchored(PLANET, CelestialKind.PLANET, SOL,
                new CelestialPoint(10_000_000_000L, 0L, 0L), 6_000_000L));
        return registry;
    }
}
