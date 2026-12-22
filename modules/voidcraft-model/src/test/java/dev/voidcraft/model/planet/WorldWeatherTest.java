package dev.voidcraft.model.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.helm.DimensionGravity;
import dev.voidcraft.model.space.DimensionKey;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** It rains on Earth, up to the clouds; never in space, on Luna or on Mars. */
class WorldWeatherTest {

    private static final DimensionKey EARTH = new DimensionKey("minecraft", "overworld");
    private static final int EARTH_TOP = 320;

    @Test
    @DisplayName("space, Luna and Mars have no weather at any height; every other world keeps its own")
    void worldsWithoutWeather() {
        assertFalse(WorldWeather.hasWeather(DimensionGravity.SPACE), "space has no air, so no weather");
        assertEquals(0.0, WorldWeather.strength(DimensionGravity.SPACE, 128, 640));
        for (PlanetProfile planet : PlanetProfiles.all()) {
            assertFalse(WorldWeather.hasWeather(planet.surface()), planet.id() + " has no weather");
            assertEquals(0.0, WorldWeather.strength(planet.surface(), 80, planet.minY() + planet.height()),
                    planet.id());
        }
        assertTrue(WorldWeather.hasWeather(EARTH));
        assertTrue(WorldWeather.hasWeather(new DimensionKey("minecraft", "the_nether")));
        assertTrue(WorldWeather.hasWeather(new DimensionKey("somemod", "rainy_world")));
    }

    @Test
    @DisplayName("over Earth it thins out from y 300 and is gone from y 400 up")
    void thinsOutWithHeight() {
        assertEquals(1.0, WorldWeather.strength(EARTH, -64, EARTH_TOP));
        assertEquals(1.0, WorldWeather.strength(EARTH, 250, EARTH_TOP));
        assertEquals(1.0, WorldWeather.strength(EARTH, 300, EARTH_TOP));
        assertEquals(0.5, WorldWeather.strength(EARTH, 350, EARTH_TOP), 1.0e-9);
        assertEquals(0.0, WorldWeather.strength(EARTH, 400, EARTH_TOP));
        assertEquals(0.0, WorldWeather.strength(EARTH, 500, EARTH_TOP));
        assertEquals(0.0, WorldWeather.strength(EARTH, 5_000, EARTH_TOP));
        double before = 1.0;
        for (double y = 290; y <= 410; y += 0.5) {
            double now = WorldWeather.strength(EARTH, y, EARTH_TOP);
            assertTrue(now <= before, "it never comes back with height, y " + y);
            assertTrue(before - now <= 0.01, "and never in a visible step, y " + y);
            before = now;
        }
    }

    @Test
    @DisplayName("a world built taller keeps its weather over its own mountains")
    void tallerWorlds() {
        assertEquals(1.0, WorldWeather.strength(EARTH, 600, 640));
        assertEquals(0.0, WorldWeather.strength(EARTH, 720, 640));
    }
}
