package dev.voidcraft.model.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.helm.DimensionGravity;
import dev.voidcraft.model.space.DimensionKey;
import org.junit.jupiter.api.Test;

class PlanetGravityTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    @Test
    void earthsJumpIsMinecraftsUsualOneAndAQuarterBlocks() {
        assertEquals(1.2522, PlanetGravity.apex(PlanetGravity.BASE_JUMP, PlanetGravity.EARTH_TICK_GRAVITY), 1e-3);
        assertEquals(1.0, PlanetGravity.jumpScale(OVERWORLD));
        assertEquals(1.0, PlanetGravity.factor(OVERWORLD));
    }

    @Test
    void lowGravityJumpsAreCappedExactly() {
        for (PlanetProfile p : PlanetProfiles.all()) {
            double g = PlanetGravity.EARTH_TICK_GRAVITY * p.gravityFactor();
            double uncapped = PlanetGravity.apex(PlanetGravity.BASE_JUMP, g);
            assertTrue(uncapped > p.jumpCapBlocks(), p.id() + " would jump " + uncapped + " blocks unscaled");
            double scale = PlanetGravity.jumpScale(p.surface());
            double capped = PlanetGravity.apex(PlanetGravity.BASE_JUMP * scale, g);
            assertEquals(p.jumpCapBlocks(), capped, 1e-6, p.id());
        }
    }

    @Test
    void shipsAndHelmUseTheProfileGravity() {
        assertEquals(3.79, DimensionGravity.metresPerSecondSquared(PlanetProfiles.MARS.surface()), 1e-9);
        assertEquals(1.65, DimensionGravity.metresPerSecondSquared(PlanetProfiles.LUNA.surface()), 1e-9);
        assertEquals(10.0, DimensionGravity.metresPerSecondSquared(OVERWORLD), 1e-9);
        assertEquals(0.0, DimensionGravity.metresPerSecondSquared(DimensionGravity.SPACE), 1e-9);
    }

    @Test
    void neitherSurfaceIsBreathable() {
        assertFalse(PlanetProfiles.MARS.breathable());
        assertFalse(PlanetProfiles.LUNA.breathable());
        assertEquals(610, PlanetProfiles.MARS.surfacePressurePascals(), 1e-9);
    }
}
