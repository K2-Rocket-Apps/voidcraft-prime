package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class WeatherReadTest {
    @Test
    void anUnavailableProjectedHeightOrBiomeColumnDefersOnlyTheWeatherSample() {
        Set<String> reads = new HashSet<>();
        assertTrue(ShipWeather.resident(-1840, -2400, (x, z) -> reads.add(x + "/" + z)));
        assertEquals(Set.of("-116/-151", "-116/-150", "-115/-151", "-115/-150"), reads);
        for (String missing : reads) {
            assertFalse(ShipWeather.resident(-1840, -2400, (x, z) -> !missing.equals(x + "/" + z)));
        }
    }

    @Test
    void anInteriorSampleNeedsOnlyItsOwnResidentChunk() {
        assertTrue(ShipWeather.resident(-1833, -2393, (x, z) -> x == -115 && z == -150));
        assertFalse(ShipWeather.resident(-1833, -2393, (x, z) -> false));
    }
}
