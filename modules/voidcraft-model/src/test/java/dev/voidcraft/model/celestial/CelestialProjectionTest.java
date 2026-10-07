package dev.voidcraft.model.celestial;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CelestialProjectionTest {

    private static final CelestialKey KEY = new CelestialKey("voidcraft", "sol/earth");
    private static final WorldVector UP = new WorldVector(0, 1, 0);

    @Test
    @DisplayName("the five-argument constructor gives the default appearance")
    void defaultAppearance() {
        CelestialProjection projection =
                new CelestialProjection(KEY, CelestialKind.PLANET, UP, 1.0e-3, SpaceLod.SHELL);
        assertEquals(SkyAppearance.DEFAULT, projection.appearance());
    }

    @Test
    @DisplayName("the six-argument constructor keeps the appearance it was given")
    void explicitAppearance() {
        CelestialProjection projection = new CelestialProjection(
                KEY, CelestialKind.PLANET, UP, 1.0e-3, SpaceLod.SHELL, SkyAppearance.OCEAN_BLUE);
        assertEquals(SkyAppearance.OCEAN_BLUE, projection.appearance());
    }

    @Test
    @DisplayName("a null appearance is refused")
    void nullAppearance() {
        assertThrows(NullPointerException.class, () -> new CelestialProjection(
                KEY, CelestialKind.PLANET, UP, 1.0e-3, SpaceLod.SHELL, null));
    }

    @Test
    @DisplayName("the existing invariants still hold: a unit direction and a positive finite angle")
    void invariantsUnchanged() {
        assertThrows(IllegalArgumentException.class, () -> new CelestialProjection(
                KEY, CelestialKind.PLANET, new WorldVector(0, 2, 0), 1.0e-3, SpaceLod.SHELL,
                SkyAppearance.DEFAULT));
        assertThrows(IllegalArgumentException.class, () -> new CelestialProjection(
                KEY, CelestialKind.PLANET, UP, 0.0, SpaceLod.SHELL, SkyAppearance.DEFAULT));
        assertThrows(IllegalArgumentException.class, () -> new CelestialProjection(
                KEY, CelestialKind.PLANET, UP, Double.NaN, SpaceLod.SHELL, SkyAppearance.DEFAULT));
    }
}
