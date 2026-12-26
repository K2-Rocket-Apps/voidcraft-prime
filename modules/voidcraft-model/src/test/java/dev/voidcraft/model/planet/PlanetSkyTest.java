package dev.voidcraft.model.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.space.DimensionKey;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Earth's moon belongs to Earth's sky, and the Sun is smaller from further out. */
class PlanetSkyTest {

    @Test
    @DisplayName("no planet surface has Earth's moon over it")
    void noEarthMoon() {
        for (PlanetProfile planet : PlanetProfiles.all()) {
            assertEquals(0.0, PlanetSky.moonScale(planet.surface()), planet.id());
        }
    }

    @Test
    @DisplayName("the Sun is two thirds the size over Mars, and the same over Luna, which is as far out as Earth")
    void sun() {
        assertEquals(1 / 1.524, PlanetSky.sunScale(PlanetProfiles.MARS.surface()), 1.0e-3);
        assertEquals(1.0, PlanetSky.sunScale(PlanetProfiles.LUNA.surface()));
    }

    @Test
    @DisplayName("every other world keeps the sun and moon Minecraft gives it")
    void otherWorlds() {
        for (DimensionKey other : new DimensionKey[] {new DimensionKey("minecraft", "overworld"),
                new DimensionKey("minecraft", "the_end"), new DimensionKey("somemod", "mars")}) {
            assertEquals(1.0, PlanetSky.sunScale(other), other.toString());
            assertEquals(1.0, PlanetSky.moonScale(other), other.toString());
        }
    }
}
