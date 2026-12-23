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
import dev.voidcraft.model.environment.EnvironmentReport;
import dev.voidcraft.model.environment.EnvironmentSwitch;
import dev.voidcraft.model.environment.EnvironmentTick;
import dev.voidcraft.model.environment.EnvironmentTuning;
import dev.voidcraft.model.environment.EnvironmentTuningParser;
import dev.voidcraft.model.environment.ShipEnvironmentBook;
import dev.voidcraft.model.environment.ShipThermalMath;
import dev.voidcraft.model.environment.ShipThermalState;
import dev.voidcraft.model.environment.StellarCatalog;
import dev.voidcraft.model.environment.StellarExposure;
import dev.voidcraft.model.environment.StellarFlux;
import dev.voidcraft.model.environment.ThermalBand;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EnvironmentRuntimeTest {

    private static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");
    private static final SectorLayout LAYOUT = SectorLayout.standard();
    private static final EnvironmentTuning TUNING = EnvironmentTuning.defaults();

    @Test
    @DisplayName("a ship at Earth's packed orbit warms, and one outside space sheds")
    void spaceWarmsAndElsewhereSheds() {
        CelestialRegistry registry = sol();
        WorldPoint star = registry.worldPositionOf(SOL, 0L, LAYOUT).orElseThrow();
        double orbit = StellarFlux.ASTRONOMICAL_UNIT_METRES / 100_000.0;
        ShipKey hotShip = new ShipKey(1);
        ShipKey cold = new ShipKey(2);
        EnvironmentRuntime runtime = new EnvironmentRuntime(
                new ShipEnvironmentBook(), TUNING, StellarCatalog.builtIn(), false);
        EnvironmentRuntime.ShipPose inSpace = new EnvironmentRuntime.ShipPose(
                hotShip, star.x() + orbit, star.y(), star.z(), true);
        EnvironmentRuntime.ShipPose elsewhere = new EnvironmentRuntime.ShipPose(cold, 0, 0, 0, false);
        EnvironmentTick warmed = null;
        int interval = TUNING.sampleIntervalTicks();
        for (int tick = interval; tick <= 120 * interval; tick += interval) {
            for (EnvironmentTick taken : runtime.tick(List.of(inSpace, elsewhere), registry, tick, 0L, LAYOUT)) {
                if (taken.thermal() == runtime.book().state(hotShip, TUNING)) {
                    warmed = taken;
                }
            }
        }
        assertTrue(warmed.solarMultiples() > 0.99 && warmed.solarMultiples() < 1.01);
        assertEquals(ThermalBand.WARM, ThermalBand.of(warmed.thermal().hullCelsius(), TUNING));
        assertEquals(TUNING.comfortCelsius(), runtime.book().state(cold, TUNING).hullCelsius(), 0.05);
        String report = EnvironmentReport.text(
                hotShip,
                warmed.thermal(),
                warmed.dose(),
                warmed.doseRateNanoGrayPerSecond(),
                new StellarExposure(
                        warmed.solarMultiples(), 1_000, java.util.Optional.of(SOL), orbit * 100_000.0),
                dev.voidcraft.model.environment.EnvironmentProtection.NONE,
                TUNING);
        assertTrue(report.contains("band=WARM"));
        assertTrue(report.contains("nearest=voidcraft:sol"));
    }

    @Test
    @DisplayName("the kill switch and a disabled file sample nothing")
    void idle() {
        CelestialRegistry registry = sol();
        ShipKey ship = new ShipKey(3);
        EnvironmentRuntime killed = new EnvironmentRuntime(
                new ShipEnvironmentBook(), TUNING, StellarCatalog.builtIn(), EnvironmentSwitch.killed("off"));
        assertEquals(List.of(), killed.tick(List.of(pose(ship)), registry, 20, 0L, LAYOUT));
        assertEquals(TUNING.comfortCelsius(), killed.book().state(ship, TUNING).hullCelsius(), 0.01);
        EnvironmentTuning disabled = EnvironmentTuningParser.parse(Map.of("enabled", "false"));
        EnvironmentRuntime off = new EnvironmentRuntime(
                new ShipEnvironmentBook(), disabled, StellarCatalog.builtIn(), false);
        assertEquals(List.of(), off.tick(List.of(pose(ship)), registry, 20, 0L, LAYOUT));
    }

    @Test
    @DisplayName("heat follows simulation time, so a slowed simulation heats slowly")
    void heatFollowsSimulationTime() {
        CelestialRegistry registry = sol();
        WorldPoint star = registry.worldPositionOf(SOL, 0L, LAYOUT).orElseThrow();
        ShipKey ship = new ShipKey(4);
        EnvironmentRuntime runtime = new EnvironmentRuntime(
                new ShipEnvironmentBook(), TUNING, StellarCatalog.builtIn(), false);
        var pose = new EnvironmentRuntime.ShipPose(ship, star.x() + 50_000.0, star.y(), star.z(), true);
        runtime.tick(List.of(pose), registry, 20L, 100_000L, LAYOUT);
        runtime.tick(List.of(pose), registry, 40L, 200_000L, LAYOUT);
        double solar = runtime.book().solarMultiples(ship);
        var two = ShipThermalMath.advance(ShipThermalState.comfortable(TUNING), solar, 0, 2.0, TUNING);
        assertEquals(two.hullCelsius(), runtime.book().state(ship, TUNING).hullCelsius(), 0.05);
    }

    @Test
    @DisplayName("a ship that left the active set integrates one interval on her return, not the gap")
    void absenceIsNotExposure() {
        CelestialRegistry registry = sol();
        WorldPoint star = registry.worldPositionOf(SOL, 0L, LAYOUT).orElseThrow();
        ShipKey ship = new ShipKey(5);
        EnvironmentRuntime runtime = new EnvironmentRuntime(
                new ShipEnvironmentBook(), TUNING, StellarCatalog.builtIn(), false);
        var near = new EnvironmentRuntime.ShipPose(ship, star.x() + 50_000.0, star.y(), star.z(), true);
        runtime.tick(List.of(near), registry, 20L, 20L, LAYOUT);
        ShipThermalState first = runtime.book().state(ship, TUNING);
        runtime.tick(List.of(), registry, 40L, 40L, LAYOUT);
        runtime.tick(List.of(near), registry, 100_000L, 100_000L, LAYOUT);
        var expected = ShipThermalMath.advance(first, runtime.book().solarMultiples(ship), 0, 1.0, TUNING);
        assertEquals(expected.hullCelsius(), runtime.book().state(ship, TUNING).hullCelsius(), 0.05);
    }

    private static EnvironmentRuntime.ShipPose pose(ShipKey ship) {
        return new EnvironmentRuntime.ShipPose(ship, 0, 0, 0, true);
    }

    private static CelestialRegistry sol() {
        CelestialRegistry registry = new CelestialRegistry(RegistryLimits.standard());
        registry.defineSystem(new SystemDescriptor(SOL, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 100_000L));
        registry.addBody(CelestialBody.anchored(
                SOL, CelestialKind.STAR, SOL, CelestialPoint.ORIGIN, 696_000_000L));
        return registry;
    }
}
