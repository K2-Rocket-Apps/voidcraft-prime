package dev.voidcraft.domain.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.environment.EnvironmentTuning;
import dev.voidcraft.model.environment.EnvironmentWorlds;
import dev.voidcraft.model.environment.ShipEnvironmentBook;
import dev.voidcraft.model.environment.ShipThermalState;
import dev.voidcraft.model.environment.StellarCatalog;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ENV-F3 and F4: on a world the air sets the temperature, and speed through it heats the hull. */
class AtmosphereHeatingTest {

    private final EnvironmentTuning tuning = EnvironmentTuning.defaults();
    private final EnvironmentWorlds worlds = new EnvironmentWorlds(
            Map.of(EnvironmentSourcesTest.PLANET,
                    new EnvironmentWorlds.Planet(EnvironmentSourcesTest.PLANET, 0L, 700, 5.0, Optional.empty())),
            Map.of(), new EnvironmentWorlds.Reentry(100.0, 8.0), EnvironmentWorlds.EMPTY.cooling());

    @Test
    @DisplayName("parked on a world she settles to its air; fast through it she heats; a world without data is comfort")
    void airAndSpeed() {
        assertEquals(5.0, settle(0.0, Optional.of(EnvironmentSourcesTest.PLANET)), 0.1);
        assertEquals(5.0, settle(100.0, Optional.of(EnvironmentSourcesTest.PLANET)), 0.1);
        // Twice the threshold in air of density 700: 0.7 * 8 = 5.6 solar constants, 9 degrees each.
        assertEquals(5.0 + 5.6 * 9.0, settle(200.0, Optional.of(EnvironmentSourcesTest.PLANET)), 0.1);
        assertEquals(tuning.comfortCelsius(), settle(200.0, Optional.empty()), 0.1);
    }

    private double settle(double speed, Optional<dev.voidcraft.model.celestial.CelestialKey> surface) {
        EnvironmentRuntime runtime = new EnvironmentRuntime(new ShipEnvironmentBook(), tuning,
                StellarCatalog.builtIn(), false, dev.voidcraft.model.environment.ExposureAttenuator.NONE, worlds);
        ShipKey ship = new ShipKey(1);
        var pose = new EnvironmentRuntime.ShipPose(ship, 0, 100, 0, false).onSurface(surface, speed);
        for (long tick = 20; tick <= 12_000; tick += 20) {
            runtime.tick(List.of(pose), EnvironmentSourcesTest.registry(), tick, tick, EnvironmentSourcesTest.LAYOUT);
        }
        ShipThermalState state = runtime.book().state(ship, tuning);
        return state.hullCelsius();
    }
}
