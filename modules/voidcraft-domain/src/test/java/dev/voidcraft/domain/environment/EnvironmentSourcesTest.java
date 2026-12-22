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

    private static final EnvironmentWorlds.Planet BELTED = new EnvironmentWorlds.Planet(PLANET, 100_000_000L, 0, 0.0,
            Optional.of(new EnvironmentWorlds.Belt(100_000_000L, 300_000_000L, 2_500)));

    @Test
    @DisplayName("a planet's belt irradiates its shell, most in the middle, and nothing elsewhere")
    void belts() {
        EnvironmentWorlds worlds = worlds(Map.of(PLANET, BELTED), Map.of());
        // The planet is 100,000 m out; its belt is 1,000 to 3,000 world metres around it.
        assertEquals(2_500.0, sample(100_000, 2_000, 0, 0, worlds).context().beltNanoGrayPerSecond(), 1.0e-6);
        double edge = sample(100_000, 1_200, 0, 0, worlds).context().beltNanoGrayPerSecond();
        assertTrue(edge > 0.0 && edge < 2_500.0, "eases in: " + edge);
        assertEquals(0.0, sample(100_000, 3_100, 0, 0, worlds).context().beltNanoGrayPerSecond());
        assertEquals(0.0, sample(100_000, 500, 0, 0, worlds).context().beltNanoGrayPerSecond());
    }

    @Test
    @DisplayName("a planet's disc shades the ship behind it, with a soft edge, and only behind it")
    void shadows() {
        EnvironmentWorlds worlds = worlds(Map.of(PLANET, BELTED), Map.of());
        StellarExposure behind = sample(110_000, 0, 0, 0, worlds);
        assertEquals(0.0, behind.solarMultiples(), 1.0e-9);
        assertEquals(1_000, behind.context().shadowPermille());
        // The sun-to-ship line passes 955 m from the planet's centre: inside the soft edge (900 to 1,000 m).
        StellarExposure edge = sample(110_000, 1_050, 0, 0, worlds);
        assertTrue(edge.context().shadowPermille() > 0 && edge.context().shadowPermille() < 1_000,
                "penumbra: " + edge.context().shadowPermille());
        assertEquals(0, sample(110_000, 2_000, 0, 0, worlds).context().shadowPermille());
        assertEquals(0, sample(90_000, 0, 0, 0, worlds).context().shadowPermille(), "in front of it");
    }

    @Test
    @DisplayName("a flare on a faint distant star is not this ship's flare")
    void distantFlareIsNotOurs() {
        var flaring = new dev.voidcraft.model.environment.FlareStatus(
                SOL, FlareStatus.Stage.ACTIVE, 100L, 1_500, 4_000);
        var far = new StellarExposure.StarSight(SOL, 696_000_000L, 1.0e9, 0, 0, 100_000L, 1.5, 4.0,
                Optional.of(flaring));
        var near = new StellarExposure.StarSight(new CelestialKey("voidcraft", "centauri"), 600_000_000L,
                50_000, 0, 0, 100_000L);
        StellarExposure sample = StellarExposure.sample(0, 0, 0, java.util.List.of(far, near),
                StellarCatalog.builtIn());
        assertEquals(Optional.empty(), sample.context().flare());
    }

    @Test
    @DisplayName("the shadow is how much of the star is covered, flare or no flare")
    void shadowDuringAFlare() {
        EnvironmentWorlds worlds = worlds(Map.of(PLANET, BELTED),
                Map.of(SOL, new SolarFlare(SOL, 10_000, 9_000, 400, 600, 1_500, 4_000)));
        int quiet = sample(110_000, 1_045, 0, 100, worlds).context().shadowPermille();
        assertEquals(500, quiet, 15);
        assertEquals(quiet, sample(110_000, 1_045, 0, 1_300, worlds).context().shadowPermille());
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
