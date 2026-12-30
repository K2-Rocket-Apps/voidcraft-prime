package dev.voidcraft.adapter.fabric.client.render;

import com.mojang.blaze3d.platform.GlStateManager;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.lwjgl.opengl.GL11;

/** The noise our own light is made of, one picture for every shader that wants it. Render thread only. */
public final class EvenNoise {

    private static DynamicTexture noise;

    private EvenNoise() {
    }

    /** Even noise, the green the red of 37 across and 17 down: two layers of a solid noise in one look. */
    public static int id() {
        if (noise == null) {
            java.util.Random random = new java.util.Random(5);
            byte[] red = new byte[256 * 256];
            random.nextBytes(red);
            noise = new DynamicTexture(256, 256, false);
            for (int y = 0; y < 256; y++) {
                for (int x = 0; x < 256; x++) {
                    int next = red[(y - 17 & 255) * 256 + (x - 37 & 255)] & 255;
                    noise.getPixels().setPixelRGBA(x, y, 0xFF000000 | next << 8 | red[y * 256 + x] & 255);
                }
            }
            noise.upload();
            noise.setFilter(true, false);
            GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
            GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
        }
        return noise.getId();
    }
}
