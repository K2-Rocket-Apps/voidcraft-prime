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
    private static ShaderInstance plasma;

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

    /** Called on render thread, driven by world time rather than the wall clock. */
    public static void use(float seconds) {
        ShaderInstance shader = plasma;
        if (shader == null) {
            throw new IllegalStateException("plasma shield shader not registered");
        }
        shader.safeGetUniform("Time").set(seconds);
        RenderSystem.setShader(() -> shader);
    }
}
