package dev.voidcraft.adapter.fabric.client.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import org.joml.Vector3f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The sun far hulls are lit by outside space is the one vanilla draws in the sky. */
class FarHullSunTest {

    /** Where vanilla's LevelRenderer.renderSky puts the sun: up, turned as it turns the sky, in the world. */
    private static Vector3f vanilla(float timeOfDay) {
        PoseStack sky = new PoseStack();
        sky.mulPose(Axis.YP.rotationDegrees(-90.0f));
        sky.mulPose(Axis.XP.rotationDegrees(timeOfDay * 360.0f));
        return sky.last().pose().transformDirection(new Vector3f(0f, 1f, 0f));
    }

    @ParameterizedTest
    @ValueSource(floats = {0f, 0.25f, 0.5f, 0.75f, 0.1f, 0.9f})
    @DisplayName("the sun of the day is where vanilla draws it: noon overhead, setting west, midnight under,"
            + " rising east")
    void whereVanillaDrawsIt(float timeOfDay) {
        FarHullRenderer.Sun sun = FarHullPass.daySun(timeOfDay, true, 0f, 0.8f);
        Vector3f expected = vanilla(timeOfDay);
        assertEquals(expected.x, sun.direction().x, 1e-5f, "x");
        assertEquals(expected.y, sun.direction().y, 1e-5f, "y");
        assertEquals(expected.z, sun.direction().z, 1e-5f, "z");
        assertEquals(1f, sun.direction().length(), 1e-5f);
        assertEquals(0.8f, sun.day(), 0f, "the day is the sky's own brightness");
    }

    @Test
    @DisplayName("it shows by day, half at the horizon's edge, not at all below it, and less in rain")
    void howMuchShows() {
        assertEquals(1f, FarHullPass.daySun(0f, true, 0f, 1f).visible(), 1e-6f);
        assertEquals(0.4f, FarHullPass.daySun(0.25f, true, 0f, 0.6f).visible(), 1e-5f);
        assertEquals(0.4f, FarHullPass.daySun(0.75f, true, 0f, 0.6f).visible(), 1e-5f);
        assertEquals(0f, FarHullPass.daySun(0.5f, true, 0f, 0.2f).visible(), 1e-6f);
        assertEquals(0.25f, FarHullPass.daySun(0f, true, 0.75f, 0.9f).visible(), 1e-6f);
        assertTrue(FarHullPass.daySun(0.3f, true, 0f, 0.5f).visible() < 1f);
    }

    @Test
    @DisplayName("the End and the Nether have no sun in their sky: none shows, and it lights from nowhere")
    void aSkyWithNoSun() {
        // Vanilla's EndEffects declare SkyType.END and NetherEffects SkyType.NONE. Making them here would need the
        // registries, and the server's Bootstrap is not the client module's to touch.
        assertFalse(FarHullPass.hasSun(DimensionSpecialEffects.SkyType.END), "the End");
        assertFalse(FarHullPass.hasSun(DimensionSpecialEffects.SkyType.NONE), "the Nether");
        assertTrue(FarHullPass.hasSun(DimensionSpecialEffects.SkyType.NORMAL), "the overworld, Luna and Mars");
        // The End stands still at noon, where a sun would be overhead at full strength.
        FarHullRenderer.Sun end = FarHullPass.daySun(0f, false, 0f, 1f);
        assertEquals(0f, end.visible());
        assertEquals(0f, end.direction().length(), "no direction to light from: zero, which the shader takes");
        assertEquals(1f, end.day());
        FarHullRenderer.Sun nether = FarHullPass.daySun(0.5f, false, 0f, 0.2f);
        assertEquals(0f, nether.visible());
        assertEquals(0f, nether.direction().length());
    }
}
