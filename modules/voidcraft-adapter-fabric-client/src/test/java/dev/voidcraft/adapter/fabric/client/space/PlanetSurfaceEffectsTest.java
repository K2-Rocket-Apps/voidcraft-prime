package dev.voidcraft.adapter.fabric.client.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.appearance.VanillaRegistries;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Luna and Mars have none of Earth's clouds or sunrise colours, and Mars keeps its dust. */
class PlanetSurfaceEffectsTest {

    @BeforeAll
    static void bootstrap() {
        VanillaRegistries.bootstrap();
    }

    private final DimensionSpecialEffects earth = new DimensionSpecialEffects.OverworldEffects();
    private final DimensionSpecialEffects planet = new PlanetSurfaceEffects();

    @Test
    @DisplayName("no clouds")
    void noClouds() {
        assertTrue(Float.isNaN(planet.getCloudHeight()), "clouds are drawn at y " + planet.getCloudHeight());
    }

    @Test
    @DisplayName("no orange fan at any sunrise or sunset")
    void noSunriseColours() {
        for (float timeOfDay = 0; timeOfDay < 1; timeOfDay += 0.01f) {
            assertNull(planet.getSunriseColor(timeOfDay, 0), "a sunrise colour at time of day " + timeOfDay);
        }
    }

    @Test
    @DisplayName("fog, light and the sun's own drawing are as before, so Mars keeps its tan dust haze")
    void theRestIsUnchanged() {
        Vec3 dust = Vec3.fromRGB24(13_804_668);
        for (float brightness = 0; brightness <= 1; brightness += 0.25f) {
            assertEquals(earth.getBrightnessDependentFogColor(dust, brightness),
                    planet.getBrightnessDependentFogColor(dust, brightness));
        }
        assertEquals(earth.skyType(), planet.skyType());
        assertEquals(earth.hasGround(), planet.hasGround());
        assertEquals(earth.forceBrightLightmap(), planet.forceBrightLightmap());
        assertEquals(earth.constantAmbientLight(), planet.constantAmbientLight());
        assertEquals(earth.isFoggyAt(0, 0), planet.isFoggyAt(0, 0));
    }
}
