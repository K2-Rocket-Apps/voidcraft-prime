package dev.voidcraft.adapter.fabric.client.shield;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Smooth animated energy membrane used only in Plasma mode.
 * Standard Minecraft 1.20.1 GLSL 150 core shader; no external shader mod required.
 * A shader reload failure falls back to the legacy shield renderer.
 */
public final class ShieldPlasmaShaders {
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/shield-plasma");
    private static volatile ShaderInstance plasma;

    private ShieldPlasmaShaders() { }

    public static void register() {
        CoreShaderRegistrationCallback.EVENT.register(context -> {
            plasma = null;
            try {
                context.register(new ResourceLocation("voidcraft", "shield_plasma"),
                        DefaultVertexFormat.POSITION_TEX_COLOR, shader -> plasma = shader);
            } catch (Exception | LinkageError failure) {
                LOGGER.error("Plasma shield shader unavailable; reverting to legacy shield rendering", failure);
            }
        });
    }

    public static boolean loaded() {
        return plasma != null;
    }

    /**
     * Binds Plasma on the render thread, with simulation time rather than wall-clock time.
     * Any runtime uniform/program failure disables Plasma until the next resource reload.
     *
     * @return true when the material was bound, false when the caller must use vanilla
     */
    public static boolean use(float seconds) {
        ShaderInstance shader = plasma;
        if (shader == null) {
            return false;
        }
        try {
            shader.safeGetUniform("Time").set(seconds);
            RenderSystem.setShader(() -> shader);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            plasma = null;
            LOGGER.error("Plasma shield shader failed at draw time; using Legacy until reload", failure);
            return false;
        }
    }
}
