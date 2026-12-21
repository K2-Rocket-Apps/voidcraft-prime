package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class ShipWeatherTest {
    @Test
    void invalidOccludedColumnNeverBecomesAShipLocalWeatherSample() {
        for (int bottom : new int[] {-64, 0, -512}) {
            assertTrue(ShipWeather.occluded(0, bottom - 1, 0, bottom));
        }
    }

    @Test
    void validWorldAndShipyardColumnsKeepNormalWeather() {
        assertFalse(ShipWeather.occluded(0, -64, 0, -64));
        assertFalse(ShipWeather.occluded(0, -65, 0, -128));
        assertFalse(ShipWeather.occluded(-28669952, 130, 12290073, -64));
        assertFalse(ShipWeather.occluded(1, -65, 0, -64));
        assertFalse(ShipWeather.occluded(0, -65, -1, -64));
    }
}
