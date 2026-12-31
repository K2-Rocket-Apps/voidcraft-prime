package dev.voidcraft.domain.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.environment.SolarFlare;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan 8.7 (ADR-0184 D5): a solar system scanner sees the next flare coming further ahead than the warning does. */
class FlareForecastTest {

    // Erupts every 24,000 ticks for 1,200, warned 600 ahead; starts at tick 24,000 (phase 0).
    private static final SolarFlare FLARE = new SolarFlare(new CelestialKey("voidcraft", "sol"), 24_000, 0, 600,
            1_200, 3_000, 5_000);

    @Test
    @DisplayName("the next eruption within the horizon is forecast with the ticks until it starts")
    void withinHorizon() {
        assertEquals(Optional.of(new FlareForecast(FLARE.star(), 6_000, false)),
                FlareForecast.of(FLARE, 18_000, 6_000));
        assertEquals(Optional.empty(), FlareForecast.of(FLARE, 17_999, 6_000), "one tick too far ahead");
    }

    @Test
    @DisplayName("an eruption under way is reported as active, with the ticks it has left")
    void active() {
        assertEquals(Optional.of(new FlareForecast(FLARE.star(), 1_000, true)), FlareForecast.of(FLARE, 200, 6_000));
    }

    @Test
    @DisplayName("no horizon forecasts nothing ahead")
    void noHorizon() {
        assertEquals(Optional.empty(), FlareForecast.of(FLARE, 18_000, 0));
    }
}
