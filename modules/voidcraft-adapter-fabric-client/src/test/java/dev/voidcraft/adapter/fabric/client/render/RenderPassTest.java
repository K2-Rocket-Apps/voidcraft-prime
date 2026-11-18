package dev.voidcraft.adapter.fabric.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import com.mojang.blaze3d.pipeline.RenderTarget;
import org.junit.jupiter.api.Test;

class RenderPassTest {
    @Test
    void effectsUsePictureViewportRatherThanPooledCapacity() {
        RenderTarget target = new RenderTarget(true) { };
        target.width = 3840;
        target.height = 2160;
        target.viewWidth = 1280;
        target.viewHeight = 720;
        RenderPass.enterSecondary(target);
        try {
            assertEquals(720, RenderPass.viewportHeightPixels());
            assertEquals(RenderPass.Kind.SECONDARY, RenderPass.kind());
        } finally {
            RenderPass.exitSecondary();
        }
        assertEquals(RenderPass.Kind.MAIN, RenderPass.kind());
    }
}
