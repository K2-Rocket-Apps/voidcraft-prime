package dev.voidcraft.adapter.fabric.client.seat.holo;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.mojang.blaze3d.pipeline.RenderTarget;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import org.junit.jupiter.api.Test;

class SeatCameraIntegrationTest {
    @Test
    void secondaryPassDoesNotReadContextOrReplaceTheMainHudScene() throws Exception {
        Method render = SeatHoloRenderer.class.getDeclaredMethod("render", WorldRenderContext.class);
        render.setAccessible(true);
        Field scene = SeatHoloRenderer.class.getDeclaredField("hudScene");
        scene.setAccessible(true);
        Object previous = scene.get(null);
        var mainScene = new SeatHoloRenderer.HudScene(null, null, null, Optional.empty(), new double[9]);
        scene.set(null, mainScene);
        // RenderTarget's base constructor allocates no GPU buffers.
        RenderPass.enterSecondary(new RenderTarget(false) { });
        try {
            assertDoesNotThrow(() -> render.invoke(null, new Object[] {null}),
                    "a secondary render must return before touching context, GPU state, or the main HUD scene");
            assertSame(mainScene, scene.get(null));
        } finally {
            RenderPass.exitSecondary();
            scene.set(null, previous);
        }
    }
}
