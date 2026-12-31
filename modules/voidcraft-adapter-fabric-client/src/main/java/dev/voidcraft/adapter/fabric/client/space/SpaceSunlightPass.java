package dev.voidcraft.adapter.fabric.client.space;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.fabric.client.warp.WarpSunlight;
import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.client.space.SunVisibility;
import dev.voidcraft.model.space.WorldVector;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lights what is built of blocks in space from the star the sky shows (ADR-0126 D6).
 *
 * <p>After the world is drawn and before the hand, the frame's colour and depth are copied to a target of
 * this pass's own, and one full-screen draw of {@code voidcraft:space_sunlight} writes the frame back lit:
 * a warm key light on faces toward the star, a cool shade on faces away. The star's direction, colour and
 * the fraction of it a planet leaves uncovered all come from the sky the server already sent
 * ({@link SunVisibility}); nothing new is asked of it.
 *
 * <p>It runs only in the space dimension, only in the main render (a viewscreen's nested picture is left
 * alone), never under a shader pack, and not at all with {@code -Dvoidcraft.space.sunlight=off}. A failure
 * is logged once and the frame is left as it was drawn.
 */
public final class SpaceSunlightPass {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/space-sky");

    /** Inside this, in blocks, the pass does nothing: the room around the camera keeps its own light. */
    private static final float NEAR_START = 7.0f;
    private static final float NEAR_END = 14.0f;

    /** Beyond this, in blocks, the pass does nothing; it fades out from {@link #FAR_START}. */
    public static final float FAR_END = 640.0f;
    /** Where the pass starts to fade out, as {@code space_sunlight.fsh} has it. */
    public static final float FAR_START = 0.7f * FAR_END;

    private static RenderTarget copy;
    private static boolean failedOnce;
    private static boolean failing;

    private SpaceSunlightPass() {
    }

    /** @return whether the pass will light the main view of the space dimension in this frame */
    public static boolean lights() {
        return !failing && SpaceVisualSettings.sunlight() && SpaceShaders.sunlight().isPresent() && sun().isPresent();
    }

    private static Optional<SunVisibility.Sunlight> sun() {
        return SunVisibility.of(SkyProjectionClientState.current(), AccessibilityHolder.get().colorSafePalette());
    }

    /** Registers the pass. Called once at client start. */
    public static void registerAll() {
        WorldRenderEvents.LAST.register(SpaceSunlightPass::render);
    }

    private static void render(WorldRenderContext context) {
        if (context.world() == null || !context.world().dimension().equals(SpaceDimension.LEVEL)
                || RenderPass.secondary() || !SpaceVisualSettings.sunlight()) {
            return;
        }
        Optional<ShaderInstance> shader = SpaceShaders.sunlight();
        if (shader.isEmpty()) {
            return;
        }
        Optional<SunVisibility.Sunlight> sun = sun();
        if (sun.isEmpty()) {
            return;
        }
        try {
            apply(context, shader.get(), sun.get());
            failing = false;
        } catch (RuntimeException failure) {
            failing = true;
            if (!failedOnce) {
                failedOnce = true;
                LOGGER.warn("The space sunlight pass failed; this is said once and the frame is left unlit", failure);
            }
        }
    }

    private static void apply(WorldRenderContext context, ShaderInstance shader, SunVisibility.Sunlight sun) {
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        if (copy == null || copy.width != main.width || copy.height != main.height) {
            if (copy != null) {
                copy.destroyBuffers();
            }
            copy = new TextureTarget(main.width, main.height, true, Minecraft.ON_OSX);
        }
        // Copy colour and depth, so the pass reads one target and writes another.
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, copy.frameBufferId);
        GL30.glBlitFramebuffer(0, 0, main.width, main.height, 0, 0, copy.width, copy.height,
                GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
        main.bindWrite(true);

        Matrix4f view = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(context.matrixStack().last().pose());
        WorldVector toSun = sun.direction();
        Vector3f sunView = view.transformDirection(new Vector3f((float) toSun.x(), (float) toSun.y(),
                (float) toSun.z())).normalize();
        int rgb = sun.rgb();
        shader.safeGetUniform("InverseProjection").set(new Matrix4f(context.projectionMatrix()).invert());
        shader.safeGetUniform("SunView").set(sunView.x, sunView.y, sunView.z);
        shader.safeGetUniform("SunColor").set(0.55f + 0.45f * ((rgb >> 16) & 0xFF) / 255.0f,
                0.55f + 0.45f * ((rgb >> 8) & 0xFF) / 255.0f, 0.55f + 0.45f * (rgb & 0xFF) / 255.0f);
        shader.safeGetUniform("Params").set((float) sun.visible(), NEAR_START, NEAR_END, FAR_END);
        shader.safeGetUniform("ScreenSize").set((float) main.width, (float) main.height);

        WarpSunlight.set(shader, view);

        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableBlend();
        // A failure part way must not leave depth off for the hand and whatever else is drawn after the world.
        try {
            RenderSystem.setShader(() -> shader);
            RenderSystem.setShaderTexture(0, copy.getColorTextureId());
            RenderSystem.setShaderTexture(1, copy.getDepthTextureId());
            Tesselator tesselator = Tesselator.getInstance();
            BufferBuilder buffer = tesselator.getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
            buffer.vertex(-1.0f, -1.0f, 0.0f).endVertex();
            buffer.vertex(1.0f, -1.0f, 0.0f).endVertex();
            buffer.vertex(1.0f, 1.0f, 0.0f).endVertex();
            buffer.vertex(-1.0f, 1.0f, 0.0f).endVertex();
            tesselator.end();
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.defaultBlendFunc();
        }
    }
}
