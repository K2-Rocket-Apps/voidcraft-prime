package dev.voidcraft.model.environment;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.space.DimensionKey;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AirCeilingTest {

    @Test
    @DisplayName("air ends at the top of the atmosphere, so an orbiting ship is not re-entering")
    void airHasACeiling() {
        PlanetBinding earth = new PlanetBinding(new CelestialKey("voidcraft", "sol/earth"), 1,
                new DimensionKey("minecraft", "overworld"), 145_000.0, 2_000.0, 0L, 0L);
        assertTrue(earth.inAir(64.0));
        assertTrue(earth.inAir(64.0 + 2_000.0));
        assertFalse(earth.inAir(64.0 + 2_001.0));
    }
}
