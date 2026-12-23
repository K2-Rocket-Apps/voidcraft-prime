package dev.voidcraft.model.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BeltDoseTest {

    @Test
    @DisplayName("belt particles reach the crew through the shields and the hull like starlight does")
    void shieldedBeltDose() {
        EnvironmentTuning tuning = EnvironmentTuning.defaults();
        ShipEnvironmentBook book = new ShipEnvironmentBook();
        ShipKey ship = new ShipKey(3);
        var context = new ExposureContext(2_500.0, Optional.empty(), 0, 0.0, 0.0, 0.0, OptionalDouble.empty());
        book.sample(ship, 20L, new StellarExposure(0.0, 0, Optional.empty(), 0.0, Optional.empty(), context),
                new EnvironmentProtection(0, 700), tuning);
        EnvironmentReadout readout = EnvironmentReadout.of(book.reading(ship).orElseThrow(), tuning);
        assertEquals(2_500.0, readout.externalNanoGrayPerSecond(), 1.0e-9);
        assertEquals(2_500.0 * 0.3 * 0.6, readout.crewNanoGrayPerSecond(), 1.0e-9);
    }
}
