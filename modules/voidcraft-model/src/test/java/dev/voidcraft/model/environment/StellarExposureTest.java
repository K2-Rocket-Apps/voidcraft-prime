package dev.voidcraft.model.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StellarExposureTest {

    private static final double AU = StellarFlux.ASTRONOMICAL_UNIT_METRES;
    private static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");

    @Test
    @DisplayName("the solar constant is the luminosity spread over a sphere of one astronomical unit")
    void solarConstantMatchesTheLuminosity() {
        double constant = StellarFlux.SOLAR_CONSTANT_WATTS_PER_SQUARE_METRE;
        assertTrue(constant > 1360.0 && constant < 1362.0, "solar constant was " + constant);
        assertEquals(1.0, StellarFlux.solarMultiples(1.0, AU), 1.0e-12);
        assertEquals(constant, StellarFlux.wattsPerSquareMetre(1.0, AU), 1.0e-6);
        assertEquals(0.25, StellarFlux.solarMultiples(1.0, 2.0 * AU), 1.0e-12);
    }

    @Test
    @DisplayName("flux inside a star stays at the photosphere")
    void insideThePhotosphereUsesTheSurface() {
        double surface = StellarFlux.exposureDistanceMetres(696_000_000L, 0.0);
        assertEquals(696_000_000.0, surface);
        double multiples = StellarFlux.solarMultiples(1.0, surface);
        assertTrue(multiples > 40_000.0 && multiples < 50_000.0, "surface multiples were " + multiples);
        assertEquals(surface, StellarFlux.exposureDistanceMetres(696_000_000L, 100.0));
    }

    @Test
    @DisplayName("the four built-in stars are different at one astronomical unit")
    void builtInStarsDiffer() {
        StellarCatalog catalog = StellarCatalog.builtIn();
        assertEquals(4, catalog.size());
        double sol = multiples(catalog, "sol", AU);
        double centauri = multiples(catalog, "centauri", AU);
        double barnard = multiples(catalog, "barnard", AU);
        double vael = multiples(catalog, "vael", AU);
        assertEquals(1.0, sol, 1.0e-12);
        assertEquals(0.093, centauri, 1.0e-12);
        assertEquals(0.012, barnard, 1.0e-12);
        assertEquals(2.4, vael, 1.0e-12);
        assertTrue(catalog.resolve(new CelestialKey("voidcraft", "vael"), 1L).radiationIndexPermille()
                > catalog.resolve(SOL, 1L).radiationIndexPermille());
        assertEquals(SpectralClass.M, catalog.resolve(new CelestialKey("voidcraft", "barnard"), 1L).spectral());
    }

    @Test
    @DisplayName("an unknown star of Sol's radius is one solar luminosity")
    void unknownStarFollowsItsRadius() {
        StellarProfile twin = StellarCatalog.builtIn().resolve(new CelestialKey("voidcraft", "other"), 696_000_000L);
        assertEquals(StellarProfile.ONE_SOLAR, twin.luminosityMicroSolar());
        StellarProfile half = StellarCatalog.unknownStar(new CelestialKey("voidcraft", "half"), 348_000_000L);
        assertEquals(250_000, half.luminosityMicroSolar(), 1);
    }

    @Test
    @DisplayName("Earth's packed orbit is warm and Mercury's warns unless shields are up")
    void packedOrbits() {
        EnvironmentTuning tuning = EnvironmentTuning.defaults();
        ShipThermalState rested = ShipThermalState.comfortable(tuning);
        EnvironmentTick earth = hold(rested, 1.0, 1_000, EnvironmentProtection.NONE, 600.0, tuning);
        assertEquals(29.0, earth.thermal().hullCelsius(), 0.05);
        assertEquals(ThermalBand.WARM, earth.hullBand());
        assertTrue(earth.interiorBand() == ThermalBand.WARM || earth.interiorBand() == ThermalBand.NOMINAL);

        double mercury = StellarFlux.solarMultiples(1.0, 57_909_050_000.0);
        EnvironmentTick bare = hold(rested, mercury, 1_000, EnvironmentProtection.NONE, 600.0, tuning);
        assertTrue(bare.thermal().hullCelsius() > tuning.warningCelsius());
        assertTrue(bare.thermal().hullCelsius() < tuning.strainCelsius());
        assertEquals(ThermalBand.WARNING, bare.hullBand());

        // Issue #1055: what a shield stops is what its faces actually absorbed; a face that took 85% holds the line.
        EnvironmentProtection shields = new EnvironmentProtection(850, 850);
        EnvironmentTick held = hold(rested, mercury, 1_000, shields, 600.0, tuning);
        assertTrue(
                held.thermal().hullCelsius() < tuning.warningCelsius(),
                "shielded hull " + held.thermal().hullCelsius());
    }

    @Test
    @DisplayName("a ship sheds heat back toward comfort after she leaves")
    void coolingAfterDeparture() {
        EnvironmentTuning tuning = EnvironmentTuning.defaults();
        ShipThermalState hot = ShipThermalState.atCelsius(120.0, 90.0);
        EnvironmentTick cooled = hold(hot, 0.0, 1_000, EnvironmentProtection.NONE, 400.0, tuning);
        assertEquals(tuning.comfortCelsius(), cooled.thermal().hullCelsius(), 0.2);
        assertEquals(tuning.comfortCelsius(), cooled.thermal().interiorCelsius(), 0.5);
        assertEquals(ThermalBand.NOMINAL, cooled.hullBand());
    }

    @Test
    @DisplayName("zero elapsed time changes nothing and the forecast names when warning arrives")
    void forecastAndZeroStep() {
        EnvironmentTuning tuning = EnvironmentTuning.defaults();
        ShipThermalState rested = ShipThermalState.comfortable(tuning);
        EnvironmentTick same = EnvironmentTick.integrate(
                rested, CrewDoseState.NONE, 8.0, 1_000, EnvironmentProtection.NONE, 400, 0.0, tuning);
        assertEquals(rested, same.thermal());
        assertEquals(CrewDoseState.NONE, same.dose());
        double target = ShipThermalMath.equilibriumCelsius(8.0, 0, tuning);
        assertTrue(ShipThermalMath.secondsUntilCelsius(20.0, target, tuning.warningCelsius(), 40.0).isPresent());
        assertTrue(ShipThermalMath.secondsUntilCelsius(20.0, 21.0, tuning.warningCelsius(), 40.0).isEmpty());
        assertEquals(0.0, ShipThermalMath.secondsUntilCelsius(80.0, 90.0, 75.0, 40.0).orElseThrow());
    }

    @Test
    @DisplayName("hull and shields cut dose, and a close approach is acute before the integral fills")
    void dose() {
        EnvironmentTuning tuning = EnvironmentTuning.defaults();
        ShipThermalState rested = ShipThermalState.comfortable(tuning);
        EnvironmentTick earth = hold(rested, 1.0, 1_000, EnvironmentProtection.NONE, 600.0, tuning);
        assertEquals(12.0, earth.doseRateNanoGrayPerSecond(), 1.0e-9);
        assertEquals(RadiationBand.CLEAR, earth.radiationBand());
        assertTrue(earth.dose().accumulatedNanoGray() < tuning.noticeDoseNanoGray());

        EnvironmentProtection shields = new EnvironmentProtection(850, 700);
        EnvironmentTick shielded = hold(rested, 1.0, 1_000, shields, 600.0, tuning);
        assertEquals(earth.doseRateNanoGrayPerSecond() * 0.3, shielded.doseRateNanoGrayPerSecond(), 1.0e-9);

        double close = StellarFlux.solarMultiples(1.0, 0.07 * AU);
        EnvironmentTick acute = hold(rested, close, 1_000, EnvironmentProtection.NONE, 1.0, tuning);
        assertEquals(RadiationBand.ACUTE, acute.radiationBand());
        assertTrue(acute.dose().accumulatedNanoGray() < tuning.noticeDoseNanoGray());
        EnvironmentTick shieldedClose = hold(rested, close, 1_000, shields, 1.0, tuning);
        assertFalse(shieldedClose.radiationBand() == RadiationBand.ACUTE);
    }

    @Test
    @DisplayName("Vael doses harder than Sol at the same bolometric flux")
    void radiationIndex() {
        EnvironmentTuning tuning = EnvironmentTuning.defaults();
        double sol = CrewDoseMath.rateNanoGrayPerSecond(2.4, 1_000, 0, 0, tuning);
        double vael = CrewDoseMath.rateNanoGrayPerSecond(2.4, 2_500, 0, 0, tuning);
        assertEquals(sol * 2.5, vael, 1.0e-9);
    }

    @Test
    @DisplayName("the config refuses an unknown key and a newer version, and a missing file is the defaults")
    void config() {
        assertEquals(
                EnvironmentTuning.defaults().degreesPerSolar(),
                EnvironmentTuningParser.parse(Map.of()).degreesPerSolar());
        assertFalse(EnvironmentTuningParser.parse(Map.of("enabled", "false")).enabled());
        assertThrows(IllegalArgumentException.class, () -> EnvironmentTuningParser.parse(Map.of("flux", "1")));
        assertThrows(IllegalArgumentException.class, () -> EnvironmentTuningParser.parse(Map.of("version", "3")));
        assertThrows(IllegalArgumentException.class, () -> EnvironmentTuningParser.parse(Map.of("warm_celsius", "10")));
        EnvironmentTuning defaults = EnvironmentTuning.defaults();
        assertThrows(IllegalArgumentException.class, () -> new EnvironmentTuning(
                true, 9, 20, 40, 25, 10, 75, 100, 140, 2000, 400, 20, 5, 4, 3, 2000, 20, 8, 100, 1200, true,
                defaults.thermalEnergyPerCellSolarSecond(), defaults.ionizingEnergyPerCellSolarSecond(),
                defaults.exposureWindowSeconds(), defaults.raysPerSample(), defaults.radiationHalvingCost(),
                defaults.roomEnergyPerDegree(), defaults.surveyReadsPerTick()));
    }

    @Test
    @DisplayName("a ship at Earth's packed distance from Sol sees one solar constant")
    void worldDistanceBecomesRegistryFlux() {
        StellarCatalog catalog = StellarCatalog.builtIn();
        double earthWorld = StellarFlux.ASTRONOMICAL_UNIT_METRES / 100_000.0;
        StellarExposure.StarSight sol = new StellarExposure.StarSight(
                SOL, 696_000_000L, 0.0, 0.0, 0.0, 100_000L);
        StellarExposure earth = StellarExposure.sample(earthWorld, 0.0, 0.0, java.util.List.of(sol), catalog);
        assertEquals(1.0, earth.solarMultiples(), 1.0e-9);
        assertEquals(1_000, earth.radiationIndexPermille());
        assertEquals(SOL, earth.nearest().orElseThrow());
        StellarExposure none = StellarExposure.sample(0.0, 0.0, 0.0, java.util.List.of(), catalog);
        assertEquals(0.0, none.solarMultiples());
        assertTrue(none.nearest().isEmpty());
    }

    @Test
    @DisplayName("issue #1055: a schema 1 file still loads; its retired shortcut keys are named and ignored")
    void schemaOneLoads() {
        Map<String, String> legacy = Map.of("version", "1", "hull_energy", "30", "shield_thermal_permille", "850",
                "strikes_per_interval", "1", "comfort_celsius", "18");
        EnvironmentTuning parsed = EnvironmentTuningParser.parse(legacy);
        assertEquals(18.0, parsed.comfortCelsius());
        assertEquals(java.util.List.of("hull_energy", "shield_thermal_permille", "strikes_per_interval"),
                EnvironmentTuningParser.retiredKeys(legacy));
        assertThrows(IllegalArgumentException.class,
                () -> EnvironmentTuningParser.parse(Map.of("version", "2", "hull_energy", "30")));
    }

    @Test
    @DisplayName("integrating 64 ships for 200 seconds stays inside a generous budget")
    void budget() {
        EnvironmentTuning tuning = EnvironmentTuning.defaults();
        ShipThermalState rested = ShipThermalState.comfortable(tuning);
        long started = System.nanoTime();
        ShipThermalState last = rested;
        for (int ship = 0; ship < 64; ship++) {
            ShipThermalState cursor = rested;
            for (int step = 0; step < 200; step++) {
                cursor = EnvironmentTick.integrate(
                        cursor, CrewDoseState.NONE, 6.7, 1_000, EnvironmentProtection.NONE, 400, 1.0, tuning)
                        .thermal();
            }
            last = cursor;
        }
        long elapsedMicros = (System.nanoTime() - started) / 1_000L;
        assertTrue(last.hullCelsius() > 70.0, "hull settled at " + last.hullCelsius());
        assertTrue(
                elapsedMicros < 500_000L,
                "64 ships x 200 one-second steps took " + elapsedMicros + " us");
    }

    private static double multiples(StellarCatalog catalog, String path, double distance) {
        StellarProfile profile = catalog.resolve(new CelestialKey("voidcraft", path), 1L);
        return StellarFlux.solarMultiples(profile.luminositySolar(), distance);
    }

    private static EnvironmentTick hold(
            ShipThermalState thermal,
            double solarMultiples,
            int radiationIndex,
            EnvironmentProtection protection,
            double seconds,
            EnvironmentTuning tuning) {
        return EnvironmentTick.integrate(
                thermal, CrewDoseState.NONE, solarMultiples, radiationIndex, protection, 400, seconds, tuning);
    }
}
